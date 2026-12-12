package com.bbpillow.haku.page.chunk

import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.TaskPageBridge
import com.bbpillow.haku.page.attachment.AttachmentLimits
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.page.editor.GraphemeBoundary
import com.bbpillow.haku.task.TaskRepository

/**
 * Pure KMP grapheme- and Thai-word-safe chunker for page bodies and extracted attachment text.
 * Groups page bodies by heading sections (`H1`/`H2`) packing whole blocks up to [TARGET_CHARS],
 * and splits giant blocks or attachment text into overlapping windows (~[TARGET_CHARS] chars with
 * [OVERLAP_CHARS] overlap), merging tiny trailing tails (< [MIN_TAIL_CHARS]) and capping each
 * source at [MAX_SOURCE_CHARS] / [MAX_CHUNKS_PER_SOURCE].
 */
object PageChunker {
  const val TARGET_CHARS = 700
  const val OVERLAP_CHARS = 120
  const val MIN_TAIL_CHARS = 150
  const val MAX_CHUNKS_PER_SOURCE = 400
  const val MAX_SOURCE_CHARS = AttachmentLimits.MAX_EXTRACTED_CHARS

  private const val MIN_SPLIT_CHARS = 420
  private const val MAX_WORD_SNAP_CHARS = 60
  private const val WORD_WINDOW_LOOKAHEAD = 64

  private const val FNV1A_OFFSET_BASIS = 0xcbf29ce484222325uL
  private const val FNV1A_PRIME = 0x100000001b3uL

  private val MARKDOWN_MIMES = setOf("text/markdown", "text/x-markdown")
  private val ATX_HEADING = Regex("""^\s{0,3}#{1,3}\s+\S""")
  private val FENCE_OPEN = Regex("""^\s{0,3}(`{3,}|~{3,})""")

  private data class Slice(
    val charStart: Int,
    val charEnd: Int,
    val text: String,
  )

  private data class MdSection(
    val heading: String?,
    val text: String,
  )

  private data class PendingAttachmentSlice(
    val slice: Slice,
    val sectionKey: String?,
    val heading: String?,
  )

  private data class BodySection(
    val sectionKey: String,
    val headingText: String?,
    val blockTexts: List<String>,
    val updatedUtcMs: Long,
  )

  private data class BodySlice(
    val section: BodySection,
    val charStart: Int,
    val charEnd: Int,
    val text: String,
  )

  /**
   * Produces [ChunkIndexInput] items for [page]:
   * - page body (`attachmentId = null`, skipping [BlockType.HAKU_SUMMARY], [BlockType.HAKU_PROPOSAL], and [BlockType.FILE])
   * - each attachment block with non-blank extracted text (`attachmentId = meta.attachmentId`, `sourceName = meta.name`)
   */
  fun chunkPage(
    page: PageRecord,
    blocks: List<BlockRecord>,
    categoriesById: Map<String, CategoryRecord>,
    pipeline: TextPipeline? = null,
    languageCode: String = "th",
    tasks: TaskRepository? = null,
    tzOffsetMinutes: Int = 0,
    attachmentTextProvider: (String) -> String? = { null },
  ): List<ChunkIndexInput> {
    val categoryPath = categoryPathNames(page.categoryId, categoriesById)
    val out = mutableListOf<ChunkIndexInput>()

    val bodyBlocks = blocks.filter { it.type != BlockType.HAKU_SUMMARY && it.type != BlockType.HAKU_PROPOSAL && it.type != BlockType.FILE }
    out += chunkBody(
      page = page,
      bodyBlocks = bodyBlocks,
      categoryPath = categoryPath,
      pipeline = pipeline,
      languageCode = languageCode,
      tasks = tasks,
      tzOffsetMinutes = tzOffsetMinutes,
    )

    val seenAttachments = HashSet<String>()
    for (block in blocks) {
      val meta = block.attachmentMeta() ?: continue
      if (!seenAttachments.add(meta.attachmentId)) continue
      val extracted = attachmentTextProvider(meta.attachmentId)?.takeIf { it.isNotBlank() } ?: continue
      val sourceName = meta.name.trim().ifEmpty { null }
      val header = buildHeader(page.title, categoryPath, sourceName)
      val updatedMs = maxOf(page.updatedUtcMs, block.updatedUtcMs)
      out += chunkAttachment(
        pageId = page.id,
        meta = meta,
        sourceName = sourceName,
        header = header,
        updatedUtcMs = updatedMs,
        extracted = extracted,
        pipeline = pipeline,
        languageCode = languageCode,
      )
    }

    return out
  }

  /** Computes 64-bit FNV-1a hex digest over UTF-8 bytes of [text]. */
  fun contentHash(text: String): String {
    var hash = FNV1A_OFFSET_BASIS
    for (b in text.encodeToByteArray()) {
      hash = hash xor b.toUByte().toULong()
      hash *= FNV1A_PRIME
    }
    return hash.toString(16).padStart(16, '0')
  }

  private fun chunkBody(
    page: PageRecord,
    bodyBlocks: List<BlockRecord>,
    categoryPath: List<String>,
    pipeline: TextPipeline?,
    languageCode: String,
    tasks: TaskRepository?,
    tzOffsetMinutes: Int,
  ): List<ChunkIndexInput> {
    val sections = groupBodySections(page.updatedUtcMs, bodyBlocks, tasks, tzOffsetMinutes)
    if (sections.isEmpty()) return emptyList()

    val bodySlices = mutableListOf<BodySlice>()
    var remainingBudget = MAX_SOURCE_CHARS
    for (section in sections) {
      if (remainingBudget <= 0 || bodySlices.size >= MAX_CHUNKS_PER_SOURCE) break
      val packed = packSection(section, remainingBudget, pipeline, languageCode)
      for (slice in packed) {
        if (bodySlices.size >= MAX_CHUNKS_PER_SOURCE) break
        bodySlices += slice
      }
      val sectionLen = section.blockTexts.sumOf { it.length } + (section.blockTexts.size - 1).coerceAtLeast(0)
      remainingBudget = (remainingBudget - sectionLen).coerceAtLeast(0)
    }
    if (bodySlices.isEmpty()) return emptyList()

    val baseHeader = buildHeader(page.title, categoryPath, sourceName = null)
    val total = bodySlices.size
    return bodySlices.mapIndexed { ordinal, slice ->
      val record = PageChunkRecord(
        id = "${page.id}:body:$ordinal",
        pageId = page.id,
        attachmentId = null,
        sourceName = null,
        ordinal = ordinal,
        totalChunks = total,
        charStart = slice.charStart,
        charEnd = slice.charEnd,
        text = slice.text,
        contentHash = contentHash(slice.text),
        updatedUtcMs = slice.section.updatedUtcMs,
        sectionKey = slice.section.sectionKey,
      )
      val heading = slice.section.headingText
      val extraHeading = if (heading != null && heading !in slice.text) heading else null
      val prefix = listOfNotNull(baseHeader.takeIf { it.isNotEmpty() }, extraHeading).joinToString("\n")
      ChunkIndexInput(
        chunk = record,
        ftsText = if (prefix.isEmpty()) slice.text else "$prefix\n${slice.text}",
        languageCode = languageCode,
      )
    }
  }

  private fun groupBodySections(
    pageUpdatedUtcMs: Long,
    bodyBlocks: List<BlockRecord>,
    tasks: TaskRepository?,
    tzOffsetMinutes: Int,
  ): List<BodySection> {
    val sections = mutableListOf<BodySection>()
    var curKey: String? = null
    var curHeading: String? = null
    val curTexts = mutableListOf<String>()
    var curUpdatedMs = pageUpdatedUtcMs

    fun flush() {
      val key = curKey
      if (key != null && curTexts.isNotEmpty()) {
        sections += BodySection(
          sectionKey = key,
          headingText = curHeading,
          blockTexts = curTexts.toList(),
          updatedUtcMs = curUpdatedMs,
        )
      }
      curKey = null
      curHeading = null
      curTexts.clear()
      curUpdatedMs = pageUpdatedUtcMs
    }

    for (block in bodyBlocks) {
      val text = blockBodyText(block, tasks, tzOffsetMinutes)
      if (block.type == BlockType.H1 || block.type == BlockType.H2) {
        flush()
        curKey = block.id
        curHeading = text.takeIf { it.isNotEmpty() }
        if (text.isNotEmpty()) curTexts += text
        curUpdatedMs = maxOf(pageUpdatedUtcMs, block.updatedUtcMs)
      } else {
        if (curKey == null) {
          curKey = block.id
          curUpdatedMs = pageUpdatedUtcMs
        }
        if (text.isNotEmpty()) {
          curTexts += text
          curUpdatedMs = maxOf(curUpdatedMs, block.updatedUtcMs)
        }
      }
    }
    flush()
    return sections
  }

  private fun packSection(
    section: BodySection,
    maxChars: Int,
    pipeline: TextPipeline?,
    languageCode: String,
  ): List<BodySlice> {
    val rawSection = section.blockTexts.joinToString("\n")
    val cappedLen = if (rawSection.length > maxChars) {
      graphemeEndAtOrBefore(rawSection, 0, maxChars)
    } else {
      rawSection.length
    }
    val fullSection = rawSection.substring(0, cappedLen)
    if (fullSection.isEmpty()) return emptyList()

    val slices = mutableListOf<BodySlice>()
    var bufStart = -1
    var bufEnd = -1

    fun flushBuf() {
      if (bufStart >= 0 && bufEnd > bufStart) {
        slices += BodySlice(section, bufStart, bufEnd, fullSection.substring(bufStart, bufEnd))
      }
      bufStart = -1
      bufEnd = -1
    }

    var blockOffset = 0
    for (rawBlock in section.blockTexts) {
      if (blockOffset >= fullSection.length) break
      val availEnd = minOf(fullSection.length, blockOffset + rawBlock.length)
      val blockText = fullSection.substring(blockOffset, availEnd)
      val bStart = blockOffset
      val bEnd = availEnd
      blockOffset = bEnd + 1
      if (blockText.isEmpty()) continue

      if (blockText.length > TARGET_CHARS) {
        flushBuf()
        for (s in split(blockText, pipeline, languageCode)) {
          slices += BodySlice(
            section = section,
            charStart = bStart + s.charStart,
            charEnd = bStart + s.charEnd,
            text = s.text,
          )
        }
      } else if (bufStart < 0) {
        bufStart = bStart
        bufEnd = bEnd
      } else if (bEnd - bufStart <= TARGET_CHARS) {
        bufEnd = bEnd
      } else {
        flushBuf()
        bufStart = bStart
        bufEnd = bEnd
      }
    }
    flushBuf()
    return slices
  }

  private fun chunkAttachment(
    pageId: String,
    meta: AttachmentMeta,
    sourceName: String?,
    header: String,
    updatedUtcMs: Long,
    extracted: String,
    pipeline: TextPipeline?,
    languageCode: String,
  ): List<ChunkIndexInput> {
    val mdSections = if (isMarkdownAttachment(meta)) splitMarkdownSections(extracted) else null
    val pending = if (mdSections != null) {
      buildList {
        for ((sectionIndex, sec) in mdSections.withIndex()) {
          if (size >= MAX_CHUNKS_PER_SOURCE) break
          val sectionKey = "md:$sectionIndex"
          for (slice in split(sec.text, pipeline, languageCode)) {
            if (size >= MAX_CHUNKS_PER_SOURCE) break
            add(PendingAttachmentSlice(slice = slice, sectionKey = sectionKey, heading = sec.heading))
          }
        }
      }
    } else {
      split(extracted, pipeline, languageCode).map { PendingAttachmentSlice(slice = it, sectionKey = null, heading = null) }
    }
    if (pending.isEmpty()) return emptyList()
    val total = pending.size
    return pending.mapIndexed { ordinal, item ->
      val slice = item.slice
      val record = PageChunkRecord(
        id = "$pageId:att:${meta.attachmentId}:$ordinal",
        pageId = pageId,
        attachmentId = meta.attachmentId,
        sourceName = sourceName,
        ordinal = ordinal,
        totalChunks = total,
        charStart = slice.charStart,
        charEnd = slice.charEnd,
        text = slice.text,
        contentHash = contentHash(slice.text),
        updatedUtcMs = updatedUtcMs,
        sectionKey = item.sectionKey,
      )
      val extraHeading = item.heading?.takeIf { it.isNotEmpty() && it !in slice.text }
      val prefix = listOfNotNull(header.takeIf { it.isNotEmpty() }, extraHeading).joinToString("\n")
      ChunkIndexInput(
        chunk = record,
        ftsText = if (prefix.isEmpty()) slice.text else "$prefix\n${slice.text}",
        languageCode = languageCode,
      )
    }
  }

  private fun isMarkdownAttachment(meta: AttachmentMeta): Boolean {
    val mime = meta.mime.substringBefore(';').trim().lowercase()
    return meta.name.endsWith(".md", ignoreCase = true) ||
      meta.name.endsWith(".markdown", ignoreCase = true) ||
      mime in MARKDOWN_MIMES
  }

  private fun splitMarkdownSections(rawText: String): List<MdSection>? {
    val capped = if (rawText.length > MAX_SOURCE_CHARS) {
      rawText.substring(0, graphemeEndAtOrBefore(rawText, 0, MAX_SOURCE_CHARS))
    } else {
      rawText
    }.replace("\r\n", "\n").replace('\r', '\n')

    val sections = mutableListOf<MdSection>()
    var sawHeading = false
    var curHeading: String? = null
    val curLines = mutableListOf<String>()
    var fenceChar: Char? = null
    var fenceLen = 0

    fun flush() {
      val text = curLines.joinToString("\n").trim()
      if (text.isNotEmpty()) {
        sections += MdSection(heading = curHeading, text = text)
      }
      curLines.clear()
    }

    for (line in capped.split('\n')) {
      if (fenceChar != null) {
        curLines += line
        if (isClosingFence(line, fenceChar!!, fenceLen)) {
          fenceChar = null
          fenceLen = 0
        }
        continue
      }

      val fence = openingFence(line)
      if (fence != null) {
        fenceChar = fence.first
        fenceLen = fence.second
        curLines += line
        continue
      }

      if (ATX_HEADING.containsMatchIn(line)) {
        flush()
        sawHeading = true
        curHeading = line.trim()
        curLines += line
      } else {
        curLines += line
      }
    }
    flush()
    return if (sawHeading) sections else null
  }

  private fun openingFence(line: String): Pair<Char, Int>? {
    val m = FENCE_OPEN.find(line) ?: return null
    val marker = m.groupValues[1]
    val ch = marker[0]
    val rest = line.substring(m.range.last + 1)
    if (ch == '`' && '`' in rest) return null
    return ch to marker.length
  }

  private fun isClosingFence(line: String, fenceChar: Char, fenceLen: Int): Boolean {
    val trimmedStart = line.trimStart()
    if (line.length - trimmedStart.length > 3) return false
    val trimmed = trimmedStart.trimEnd()
    return trimmed.length >= fenceLen && trimmed.all { it == fenceChar }
  }

  private fun split(
    rawText: String,
    pipeline: TextPipeline?,
    languageCode: String,
  ): List<Slice> {
    val capped = if (rawText.length > MAX_SOURCE_CHARS) {
      rawText.substring(0, graphemeEndAtOrBefore(rawText, 0, MAX_SOURCE_CHARS))
    } else {
      rawText
    }
    val source = capped.trim()
    if (source.isEmpty()) return emptyList()
    if (source.length <= TARGET_CHARS) {
      return listOf(Slice(0, source.length, source))
    }

    val slices = mutableListOf<Slice>()
    var start = 0
    while (start < source.length && slices.size < MAX_CHUNKS_PER_SOURCE) {
      val remainingFromStart = source.length - start
      var end = if (remainingFromStart <= TARGET_CHARS) {
        source.length
      } else {
        val maxEnd = graphemeEndAtOrBefore(source, start, TARGET_CHARS)
        if (maxEnd >= source.length) {
          source.length
        } else {
          val minEnd = minOf(maxEnd, start + MIN_SPLIT_CHARS)
          val candidate = findSplitEnd(source, start, minEnd, maxEnd, pipeline, languageCode)
          if (source.length - candidate < MIN_TAIL_CHARS) source.length else candidate
        }
      }

      var charEnd = trimEndWhitespace(source, start, end)
      if (charEnd < source.length && source.length - charEnd < MIN_TAIL_CHARS) {
        end = source.length
        charEnd = source.length
      }

      slices += Slice(charStart = start, charEnd = charEnd, text = source.substring(start, charEnd))
      if (end >= source.length || slices.size >= MAX_CHUNKS_PER_SOURCE) break

      val rawNext = maxOf(start + 1, charEnd - OVERLAP_CHARS)
      start = snapOverlapStart(
        source = source,
        prevStart = start,
        rawNext = rawNext,
        prevEnd = charEnd,
        pipeline = pipeline,
        languageCode = languageCode,
      )
    }

    if (slices.size >= 2 && slices.last().text.length < MIN_TAIL_CHARS) {
      val last = slices.removeAt(slices.lastIndex)
      val prev = slices.removeAt(slices.lastIndex)
      slices += Slice(
        charStart = prev.charStart,
        charEnd = last.charEnd,
        text = source.substring(prev.charStart, last.charEnd),
      )
    }

    return slices
  }

  private fun findSplitEnd(
    text: String,
    start: Int,
    minEnd: Int,
    maxEnd: Int,
    pipeline: TextPipeline?,
    languageCode: String,
  ): Int {
    val paraIdx = text.lastIndexOf("\n\n", maxEnd - 2)
    if (paraIdx >= minEnd) return paraIdx

    val lineIdx = text.lastIndexOf('\n', maxEnd - 1)
    if (lineIdx >= minEnd) return lineIdx

    for (i in (maxEnd - 1) downTo minEnd) {
      val c = text[i]
      if (c == ' ' || c == '\t') return i
      if (isSentenceEnd(text, i)) {
        val after = GraphemeBoundary.nextGraphemeEnd(text, i)
        if (after in minEnd..maxEnd) return after
      }
    }

    if (pipeline != null) {
      val windowEnd = minOf(text.length, maxEnd + WORD_WINDOW_LOOKAHEAD)
      val wordEnd = pipeline.wordEnds(text.substring(start, windowEnd), languageCode)
        .asSequence()
        .map { start + it }
        .filter { it in minEnd..maxEnd && !splitsSurrogatePair(text, it) }
        .maxOrNull()
      if (wordEnd != null) return wordEnd
    }

    return maxEnd
  }

  private fun splitsSurrogatePair(text: String, index: Int): Boolean =
    index in 1 until text.length && text[index].isLowSurrogate() && text[index - 1].isHighSurrogate()

  private fun isSentenceEnd(text: String, index: Int): Boolean = when (text[index]) {
    '!', '?', 'ฯ', '。' -> true
    '.' -> index + 1 >= text.length || text[index + 1].isWhitespace()
    else -> false
  }

  private fun trimEndWhitespace(text: String, start: Int, end: Int): Int {
    var pos = end
    while (pos > start && text[pos - 1].isWhitespace()) pos--
    return if (pos > start) pos else end
  }

  /**
   * Snaps [rawNext] forward to a grapheme boundary (walking from [prevStart] in O(TARGET_CHARS) steps)
   * and snaps to a word boundary (via [pipeline] when present, else whitespace) so overlap never begins
   * mid-word while guaranteeing `prevStart < result < prevEnd`.
   */
  private fun snapOverlapStart(
    source: String,
    prevStart: Int,
    rawNext: Int,
    prevEnd: Int,
    pipeline: TextPipeline?,
    languageCode: String,
  ): Int {
    var graphemePos = prevStart
    while (graphemePos < rawNext) {
      val next = GraphemeBoundary.nextGraphemeEnd(source, graphemePos)
      if (next <= graphemePos) break
      graphemePos = next
    }
    if (graphemePos >= prevEnd) {
      return minOf(rawNext, prevEnd - 1).coerceAtLeast(prevStart + 1)
    }

    if (pipeline != null) {
      val windowEnd = minOf(source.length, prevEnd + WORD_WINDOW_LOOKAHEAD)
      val ends = pipeline.wordEnds(source.substring(prevStart, windowEnd), languageCode)
        .map { prevStart + it }
      val forwardLimit = minOf(prevEnd, graphemePos + MAX_WORD_SNAP_CHARS)
      var wordPos = ends.firstOrNull { it in graphemePos until forwardLimit && !splitsSurrogatePair(source, it) }
        ?: ends.lastOrNull { it in (prevStart + 1) until graphemePos && !splitsSurrogatePair(source, it) }
        ?: graphemePos
      while (wordPos < prevEnd && source[wordPos].isWhitespace()) {
        wordPos++
      }
      if (wordPos in (prevStart + 1) until prevEnd) return wordPos
    }

    var wordPos = graphemePos
    if (wordPos > prevStart && !source[wordPos - 1].isWhitespace() && !source[wordPos].isWhitespace()) {
      val limit = minOf(prevEnd, wordPos + MAX_WORD_SNAP_CHARS)
      var ws = wordPos
      while (ws < limit && !source[ws].isWhitespace()) ws++
      if (ws < limit) {
        wordPos = ws
      }
    }
    while (wordPos < prevEnd && source[wordPos].isWhitespace()) {
      wordPos++
    }
    return if (wordPos in (prevStart + 1) until prevEnd) wordPos else graphemePos
  }

  private fun graphemeEndAtOrBefore(text: String, start: Int, maxChars: Int): Int {
    val limit = minOf(text.length, start + maxChars)
    if (limit >= text.length) return text.length
    var pos = start
    while (pos < limit) {
      val next = GraphemeBoundary.nextGraphemeEnd(text, pos)
      if (next > limit) break
      pos = next
    }
    return if (pos > start) pos else GraphemeBoundary.nextGraphemeEnd(text, start)
  }

  private fun blockBodyText(
    block: BlockRecord,
    tasks: TaskRepository?,
    tzOffsetMinutes: Int,
  ): String {
    val task = block.taskId?.let { tasks?.find(it) }
    val baseText = if (task != null) {
      val facts = listOfNotNull(
        task.assigneeName?.let { "ผู้รับ: $it" },
        TaskPageBridge.dueLabel(task, tzOffsetMinutes)?.let { "กำหนด: $it" },
        "สถานะ: ${task.status.thai}",
      )
      "${block.text.trim()} (${facts.joinToString(" · ")})".trim()
    } else {
      block.text.trim()
    }
    val lines = mutableListOf<String>()
    if (baseText.isNotEmpty()) lines += baseText
    val meta = block.attachmentMeta()
    if (meta != null) {
      val caption = meta.caption?.trim().orEmpty()
      if (caption.isNotEmpty() && caption != baseText) lines += caption
      if (baseText.isEmpty() && meta.name.isNotBlank()) lines += meta.name.trim()
    }
    return lines.joinToString("\n")
  }

  private fun buildHeader(title: String, categoryPath: List<String>, sourceName: String?): String =
    buildList {
      val cleanTitle = title.trim()
      if (cleanTitle.isNotEmpty()) add(cleanTitle)
      if (categoryPath.isNotEmpty()) add(categoryPath.joinToString(" "))
      val cleanSource = sourceName?.trim().orEmpty()
      if (cleanSource.isNotEmpty()) add(cleanSource)
    }.joinToString(" · ")

  private fun categoryPathNames(
    categoryId: String?,
    categoriesById: Map<String, CategoryRecord>,
  ): List<String> {
    if (categoryId == null) return emptyList()
    val names = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    var curId: String? = categoryId
    while (curId != null && seen.add(curId)) {
      val cat = categoriesById[curId] ?: break
      names += cat.name.trim()
      curId = cat.parentId
    }
    return names.filter { it.isNotEmpty() }.asReversed()
  }
}
