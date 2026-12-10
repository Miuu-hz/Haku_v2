package com.bbpillow.haku.voice

import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.editor.GraphemeBoundary
import kotlin.coroutines.cancellation.CancellationException

/** Progress milestones emitted by [MeetingPipeline.run]. */
sealed interface MeetingProgressEvent {
  data object Chunking : MeetingProgressEvent
  data class Transcribing(val done: Int, val total: Int) : MeetingProgressEvent
  data object Summarizing : MeetingProgressEvent
}

/** Failure reasons returned by [MeetingPipeline.run] when no page draft can be produced. */
enum class MeetingFailureReason {
  ALL_CLIPS_FAILED,
}

/** Random-access 16-bit mono PCM source for bounded-heap chunking and per-clip reads. */
interface PcmSampleSource {
  val sampleCount: Long
  /** Reads up to [maxSamples] samples starting at [startSample]; returns empty at EOF. */
  suspend fun read(startSample: Long, maxSamples: Int): ShortArray
}

class ArrayPcmSampleSource(private val samples: ShortArray) : PcmSampleSource {
  override val sampleCount: Long get() = samples.size.toLong()

  override suspend fun read(startSample: Long, maxSamples: Int): ShortArray {
    if (maxSamples <= 0 || startSample < 0L || startSample >= samples.size.toLong()) return ShortArray(0)
    val start = startSample.toInt()
    val end = minOf(samples.size.toLong(), startSample + maxSamples.toLong()).toInt()
    return samples.copyOfRange(start, end)
  }
}

/** Input audio and metadata for processing one recorded meeting into a [PageKind.MEETING] draft. */
class MeetingPipelineInput(
  val source: PcmSampleSource,
  val sampleRate: Int = Wav.SAMPLE_RATE,
  val startedUtcMs: Long,
  val tzOffsetMinutes: Int,
  val pageId: String,
  val categoryId: String? = null,
  val createdUtcMs: Long = startedUtcMs,
  val segmentSamples: Int = MeetingPipeline.DEFAULT_SEGMENT_SAMPLES,
) {
  constructor(
    samples: ShortArray,
    sampleRate: Int = Wav.SAMPLE_RATE,
    startedUtcMs: Long,
    tzOffsetMinutes: Int,
    pageId: String,
    categoryId: String? = null,
    createdUtcMs: Long = startedUtcMs,
    segmentSamples: Int = MeetingPipeline.DEFAULT_SEGMENT_SAMPLES,
  ) : this(
    source = ArrayPcmSampleSource(samples),
    sampleRate = sampleRate,
    startedUtcMs = startedUtcMs,
    tzOffsetMinutes = tzOffsetMinutes,
    pageId = pageId,
    categoryId = categoryId,
    createdUtcMs = createdUtcMs,
    segmentSamples = segmentSamples,
  )
}

/** Outcome of [MeetingPipeline.run]. */
sealed interface MeetingPipelineOutput {
  data object NoSpeech : MeetingPipelineOutput
  data class Failed(val reason: MeetingFailureReason) : MeetingPipelineOutput
  data class SavedDraft(
    val page: PageRecord,
    val blocks: List<BlockRecord>,
    val totalClips: Int,
    val failedClips: Int,
  ) : MeetingPipelineOutput
}

/**
 * Pure KMP meeting pipeline: silence-aware chunking -> WAV encoding -> clip transcription ->
 * topic & summary generation via [TranscriptRefiner] (`correct = false`) -> [MeetingPageBuilder].
 *
 * [onBeforeTranscribe] runs after [SilenceChunker.split] and only when speech spans exist, so the
 * caller can load a multi-GB audio model after chunking buffers become GC-eligible.
 */
class MeetingPipeline(
  private val transcribe: suspend (ByteArray) -> String,
  private val generateText: suspend (String) -> String,
  private val newBlockId: () -> String,
  private val onBeforeTranscribe: suspend () -> Unit = {},
) {
  private data class GlobalSpan(val startSample: Long, val endSample: Long)

  suspend fun run(
    input: MeetingPipelineInput,
    onProgress: (MeetingProgressEvent) -> Unit = {},
  ): MeetingPipelineOutput {
    require(input.segmentSamples > 0) { "segmentSamples must be > 0" }
    onProgress(MeetingProgressEvent.Chunking)

    var nextReadPos = 0L
    var windowGlobalStart = 0L
    var carry = ShortArray(0)
    val speechSpans = mutableListOf<GlobalSpan>()

    while (true) {
      val chunk = input.source.read(nextReadPos, input.segmentSamples)
      if (chunk.isEmpty()) {
        if (carry.isNotEmpty()) {
          val tailSpans = SilenceChunker.split(carry, input.sampleRate, maxSec = MAX_CLIP_SEC)
          for (sp in tailSpans) {
            if (!sp.silent) {
              speechSpans += GlobalSpan(windowGlobalStart + sp.start, windowGlobalStart + sp.end)
            }
          }
        }
        break
      }
      nextReadPos += chunk.size
      val window = if (carry.isEmpty()) {
        chunk
      } else {
        ShortArray(carry.size + chunk.size).also {
          carry.copyInto(it)
          chunk.copyInto(it, carry.size)
        }
      }
      val spans = SilenceChunker.split(window, input.sampleRate, maxSec = MAX_CLIP_SEC)
      if (spans.size >= 2) {
        for (i in 0 until spans.lastIndex) {
          val sp = spans[i]
          if (!sp.silent) {
            speechSpans += GlobalSpan(windowGlobalStart + sp.start, windowGlobalStart + sp.end)
          }
        }
        val tail = spans.last()
        carry = window.copyOfRange(tail.start, window.size)
        windowGlobalStart += tail.start
      } else {
        carry = window
      }
    }
    carry = ShortArray(0)
    if (speechSpans.isEmpty()) return MeetingPipelineOutput.NoSpeech

    onBeforeTranscribe()
    onProgress(MeetingProgressEvent.Transcribing(0, speechSpans.size))

    val rawClips = ArrayList<String>(speechSpans.size)
    var failedClips = 0
    for ((idx, span) in speechSpans.withIndex()) {
      val clipLen = (span.endSample - span.startSample).toInt()
      val clipSamples = input.source.read(span.startSample, clipLen)
      if (clipSamples.isEmpty()) {
        failedClips++
        rawClips += ""
        onProgress(MeetingProgressEvent.Transcribing(idx + 1, speechSpans.size))
        continue
      }
      val wav = Wav.encode(clipSamples, input.sampleRate)
      val raw = try {
        transcribe(wav)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        failedClips++
        ""
      }
      if (raw.isNotEmpty() && TranscriptCleaner.isRefusal(raw)) {
        failedClips++
        rawClips += ""
      } else {
        rawClips += TranscriptCleaner.clean(raw)
      }
      onProgress(MeetingProgressEvent.Transcribing(idx + 1, speechSpans.size))
    }

    if (failedClips == speechSpans.size) {
      return MeetingPipelineOutput.Failed(MeetingFailureReason.ALL_CLIPS_FAILED)
    }

    onProgress(MeetingProgressEvent.Summarizing)
    val refined = TranscriptRefiner(generateText).refine(
      clips = rawClips,
      glossary = emptyList(),
      correct = false,
    )
    if (refined.cleaned.all { it.isEmpty() }) {
      return if (failedClips > 0) {
        MeetingPipelineOutput.Failed(MeetingFailureReason.ALL_CLIPS_FAILED)
      } else {
        MeetingPipelineOutput.NoSpeech
      }
    }

    val (page, blocks) = MeetingPageBuilder.build(
      pageId = input.pageId,
      categoryId = input.categoryId,
      topic = refined.topic,
      summary = refined.summary,
      cleanedClips = refined.cleaned,
      startedUtcMs = input.startedUtcMs,
      createdUtcMs = input.createdUtcMs,
      tzOffsetMinutes = input.tzOffsetMinutes,
      newBlockId = newBlockId,
    )
    return MeetingPipelineOutput.SavedDraft(
      page = page,
      blocks = blocks,
      totalClips = speechSpans.size,
      failedClips = failedClips,
    )
  }

  companion object {
    const val SAMPLE_RATE = 16000
    const val MAX_CLIP_SEC = 12.0
    const val DEFAULT_SEGMENT_SAMPLES = 120 * SAMPLE_RATE
    const val TRANSCRIBE_PROMPT =
      "ถอดเสียงพูดภาษาไทยในไฟล์เสียงนี้เป็นข้อความ ตอบเฉพาะข้อความที่ได้ยิน ไม่ต้องอธิบาย"
    const val TEMPERATURE = 0.1
    const val MIN_TOKENS = 2048
    const val TRANSCRIPT_BLOCK_TARGET_CHARS = 1500
  }
}

/** Builds validated [PageKind.MEETING] pages and blocks from PCM16 audio and refined transcripts. */
object MeetingPageBuilder {
  private const val MIN_MS = 60_000L
  private val WHITESPACE = Regex("\\s+")
  private val INLINE_CONTEXT = Regex(
    """(?:[\s*·|\-–—]+)?(?:บริบท|context)\s*[:：]""",
    RegexOption.IGNORE_CASE,
  )
  private val LEADING_PREFIX = Regex("""^[\s#*_\-•>]+""")
  private val LEADING_LABEL = Regex(
    """^(?:หัวข้อการประชุม|หัวข้อ|ชื่อเรื่อง|เรื่อง|topic|title|subject)\s*[:：]\s*""",
    RegexOption.IGNORE_CASE,
  )

  /** Decodes [byteCount] little-endian 16-bit PCM bytes into [dest] at [destOffset]. Returns samples written. */
  fun decodePcm16LeInto(bytes: ByteArray, byteCount: Int, dest: ShortArray, destOffset: Int): Int {
    val safeBytes = byteCount.coerceIn(0, bytes.size)
    val count = safeBytes / 2
    for (i in 0 until count) {
      val p = i * 2
      val lo = bytes[p].toInt() and 0xFF
      val hi = bytes[p + 1].toInt() shl 8
      dest[destOffset + i] = (lo or hi).toShort()
    }
    return count
  }

  /** Decodes little-endian 16-bit signed PCM bytes into mono samples, ignoring a trailing odd byte. */
  fun decodePcm16Le(bytes: ByteArray): ShortArray {
    val out = ShortArray(bytes.size / 2)
    decodePcm16LeInto(bytes, bytes.size, out, 0)
    return out
  }

  /** Formats `"ประชุม <Thai short date> <HH:mm>"` using local time (`startedUtcMs + tzOffsetMinutes`). */
  fun fallbackTitle(startedUtcMs: Long, tzOffsetMinutes: Int): String {
    val localMs = startedUtcMs + tzOffsetMinutes * MIN_MS
    val iso = MemoryFormat.formatUtc(localMs)
    val day = iso.substringBefore('T')
    val hhmm = iso.substringAfter('T').substring(0, 5)
    return "ประชุม ${ThaiDateFormat.shortDate(day)} $hhmm"
  }

  /** Takes the first non-blank line, strips context/labels/markdown/quotes, truncates at [GraphemeBoundary], or falls back. */
  fun sanitizeTitle(rawTopic: String, startedUtcMs: Long, tzOffsetMinutes: Int): String {
    val firstLine = rawTopic.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    if (firstLine.isEmpty()) return fallbackTitle(startedUtcMs, tzOffsetMinutes)

    val beforeContext = INLINE_CONTEXT.find(firstLine)
      ?.let { firstLine.substring(0, it.range.first) }
      ?: firstLine

    var current = stripPrefixesAndLabels(beforeContext)
    var prev: String
    do {
      prev = current
      current = current
        .replace("**", "")
        .replace("__", "")
        .replace("`", "")
        .trim()
      current = stripMatchingOuterQuotes(current).trim()
      current = stripPrefixesAndLabels(current)
    } while (current != prev)

    val collapsed = current.replace(WHITESPACE, " ").trim()
    if (collapsed.isEmpty()) return fallbackTitle(startedUtcMs, tzOffsetMinutes)
    val truncated = truncateAtGrapheme(collapsed, PageRules.MAX_TITLE_CHARS)
    return truncated.ifEmpty { fallbackTitle(startedUtcMs, tzOffsetMinutes) }
  }

  private fun stripPrefixesAndLabels(text: String): String {
    var current = text
    while (true) {
      val afterPrefix = LEADING_PREFIX.replace(current, "")
      val afterLabel = LEADING_LABEL.replace(afterPrefix, "")
      if (afterLabel == current) return current.trim()
      current = afterLabel
    }
  }

  private fun stripMatchingOuterQuotes(text: String): String {
    if (text.length < 2) return text
    val first = text.first()
    val last = text.last()
    val isPair = (first == '"' && last == '"') ||
      (first == '\'' && last == '\'') ||
      (first == '“' && last == '”') ||
      (first == '‘' && last == '’')
    return if (isPair) text.substring(1, text.length - 1) else text
  }

  /** Builds a [PageKind.MEETING] page and ordered [BlockRecord]s complying with [PageRules]. */
  fun build(
    pageId: String,
    categoryId: String?,
    topic: String,
    summary: String,
    cleanedClips: List<String>,
    startedUtcMs: Long,
    createdUtcMs: Long,
    tzOffsetMinutes: Int,
    newBlockId: () -> String,
  ): Pair<PageRecord, List<BlockRecord>> {
    val page = PageRecord(
      id = pageId,
      kind = PageKind.MEETING,
      categoryId = categoryId,
      title = sanitizeTitle(topic, startedUtcMs, tzOffsetMinutes),
      aiExternal = false,
      createdUtcMs = createdUtcMs,
      updatedUtcMs = createdUtcMs,
    )

    val rawBlocks = mutableListOf<BlockRecord>()
    fun addBlock(type: BlockType, text: String) {
      rawBlocks += BlockRecord(
        id = newBlockId(),
        pageId = pageId,
        sort = 0.0,
        type = type,
        text = text,
        updatedUtcMs = createdUtcMs,
      )
    }

    if (summary.isNotBlank()) {
      val lines = summary.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
      if (lines.isNotEmpty()) {
        addBlock(BlockType.H2, "สรุป")
        for (line in lines) {
          for (chunk in splitAtBoundary(line, PageRules.MAX_BLOCK_TEXT_CHARS)) {
            addBlock(BlockType.TEXT, chunk)
          }
        }
      }
    }

    addBlock(BlockType.H2, "ถอดความ")
    val pieces = cleanedClips
      .asSequence()
      .filter { it.isNotBlank() }
      .flatMap { splitAtBoundary(it, PageRules.MAX_BLOCK_TEXT_CHARS).asSequence() }
      .toList()

    val buf = StringBuilder()
    for (piece in pieces) {
      val needed = if (buf.isEmpty()) piece.length else buf.length + 1 + piece.length
      if (buf.isNotEmpty() && needed > MeetingPipeline.TRANSCRIPT_BLOCK_TARGET_CHARS) {
        addBlock(BlockType.TEXT, buf.toString())
        buf.clear()
      }
      if (buf.isNotEmpty()) buf.append(' ')
      buf.append(piece)
    }
    if (buf.isNotEmpty()) {
      addBlock(BlockType.TEXT, buf.toString())
    }

    val capped = if (rawBlocks.size > PageRules.MAX_BLOCKS_PER_PAGE) {
      rawBlocks.take(PageRules.MAX_BLOCKS_PER_PAGE)
    } else {
      rawBlocks
    }
    val sorts = FractionalIndex.rebalance(capped.size)
    val blocks = capped.mapIndexed { idx, block -> block.copy(sort = sorts[idx]) }
    return page to blocks
  }

  private fun truncateAtGrapheme(text: String, maxChars: Int): String {
    if (text.length <= maxChars) return text
    return text.substring(0, graphemeEndAtOrBefore(text, 0, maxChars)).trimEnd()
  }

  private fun splitAtBoundary(text: String, maxChars: Int): List<String> {
    if (text.length <= maxChars) return listOf(text)
    val out = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
      val hardEnd = graphemeEndAtOrBefore(text, start, maxChars)
      val end = if (hardEnd < text.length) {
        val ws = text.lastIndexOf(' ', hardEnd - 1)
        if (ws > start + maxChars / 2) ws + 1 else hardEnd
      } else {
        hardEnd
      }
      val slice = text.substring(start, end)
      if (slice.isNotEmpty()) out += slice
      start = end
    }
    return out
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
    if (pos > start) return pos
    return if (limit - 1 > start && text[limit - 1].isHighSurrogate() && text[limit].isLowSurrogate()) {
      limit - 1
    } else {
      limit
    }
  }
}

/** Persists a [MeetingPipelineOutput.SavedDraft] into [PageRepository] and indexes it via [PageIndexer]. */
object MeetingPageSaver {
  const val DEFAULT_CATEGORY_NAME = "ประชุม"

  fun findOrCreateCategory(
    pages: PageRepository,
    name: String = DEFAULT_CATEGORY_NAME,
    nowUtcMs: Long,
    newId: () -> String,
  ): CategoryRecord {
    val targetName = name.trim()
    val topLevel = pages.childCategories(null)
    topLevel.firstOrNull { it.name.trim() == targetName }?.let { return it }

    val maxSort = topLevel.maxOfOrNull { it.sort }
    val created = CategoryRecord(
      id = newId(),
      parentId = null,
      name = targetName,
      sort = FractionalIndex.after(maxSort),
      createdUtcMs = nowUtcMs,
    )
    pages.putCategory(created)
    return created
  }

  fun save(
    pages: PageRepository,
    indexer: PageIndexer,
    draft: MeetingPipelineOutput.SavedDraft,
    categoryName: String? = DEFAULT_CATEGORY_NAME,
    nowUtcMs: Long,
    newId: () -> String,
  ): PageRecord {
    val resolvedCategoryId = draft.page.categoryId
      ?: categoryName?.takeIf { it.isNotBlank() }?.let {
        findOrCreateCategory(pages, it, nowUtcMs, newId).id
      }
    val pageToSave = if (resolvedCategoryId != draft.page.categoryId) {
      draft.page.copy(categoryId = resolvedCategoryId)
    } else {
      draft.page
    }
    pages.putPage(pageToSave)
    try {
      if (draft.blocks.isNotEmpty()) {
        pages.putBlocks(pageToSave.id, draft.blocks.map { BlockWriteOp.Upsert(it) })
      }
      indexer.reindex(pageToSave.id)
    } catch (t: Throwable) {
      runCatching { indexer.remove(pageToSave.id) }
      runCatching { pages.deletePage(pageToSave.id) }
      throw t
    }
    return pageToSave
  }
}
