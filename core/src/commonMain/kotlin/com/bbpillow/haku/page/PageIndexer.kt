package com.bbpillow.haku.page

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.IndexRecordInput
import com.bbpillow.haku.memory.index.IndexedMemory
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.memory.index.VectorRepository
import com.bbpillow.haku.page.editor.GraphemeBoundary

/**
 * Indexes block pages into [SearchRepository] under [MemoryLevel.PAGE] (`group = pageId`, `id = blockId`).
 * Splits each page into heading-delimited sections, caps each record at [MAX_RECORD_CHARS], and repeats
 * page title, category name(s), and tags in every record so search hits match on both metadata and body.
 * Vectors follow the same lazy path as memory records: stale vectors are removed on reindex/delete without
 * calling an embedder inline.
 */
class PageIndexer(
  private val pages: PageRepository,
  private val index: SearchRepository,
  private val vectors: VectorRepository? = null,
) {
  /** Reindexes one page: clears its previous rows and writes fresh section records. Returns indexed record count. */
  fun reindex(pageId: String): Int {
    remove(pageId)
    val page = pages.page(pageId) ?: return 0
    val categoriesById = pages.categories().associateBy { it.id }
    val records = toRecords(page, pages.blocks(pageId), categoriesById)
    if (records.isNotEmpty()) index.indexAll(records)
    return records.size
  }

  /** Drops all search-index rows and vectors for a deleted page. Returns FTS rows removed. */
  fun remove(pageId: String): Int {
    vectors?.removeGroup(MemoryLevel.PAGE, pageId)
    return index.removeGroup(MemoryLevel.PAGE, pageId)
  }

  /** Rebuilds index rows for every page currently in [PageRepository]. Returns total indexed record count. */
  fun reindexAll(): Int {
    val allPages = pages.pages(null)
    val categoriesById = pages.categories().associateBy { it.id }
    val allRecords = mutableListOf<IndexRecordInput>()
    for (page in allPages) {
      remove(page.id)
      allRecords += toRecords(page, pages.blocks(page.id), categoriesById)
    }
    if (allRecords.isNotEmpty()) index.indexAll(allRecords)
    return allRecords.size
  }

  /** Converts [page] and its ordered [blocks] into `<= 600`-char [IndexRecordInput] items. */
  fun toRecords(
    page: PageRecord,
    blocks: List<BlockRecord>,
    categoriesById: Map<String, CategoryRecord>,
  ): List<IndexRecordInput> {
    val categoryNames = categoryPathNames(page.categoryId, categoriesById)
    val headerParts = buildList {
      if (page.title.isNotBlank()) add(page.title.trim())
      if (categoryNames.isNotEmpty()) add(categoryNames.joinToString(" "))
      val cleanTags = page.tags.map { it.trim() }.filter { it.isNotEmpty() }
      if (cleanTags.isNotEmpty()) add(cleanTags.joinToString(" "))
    }
    val header = truncateAtGrapheme(headerParts.joinToString(" · "), MAX_HEADER_CHARS)
    val sections = splitIntoSections(page, blocks)

    if (sections.isEmpty()) {
      if (header.isEmpty()) return emptyList()
      val anchorId = blocks.firstOrNull()?.id ?: page.id
      val ref = MemoryRef(MemoryLevel.PAGE, page.id, anchorId)
      return listOf(
        IndexRecordInput(
          id = ref.key,
          text = header,
          memory = IndexedMemory(
            ref = ref,
            provenance = Provenance.USER_TYPED,
            atEpochMs = page.updatedUtcMs,
            aiExternal = page.aiExternal,
          ),
        ),
      )
    }

    val prefix = if (header.isNotEmpty()) "$header\n" else ""
    val bodyBudget = MAX_RECORD_CHARS - prefix.length
    val out = mutableListOf<IndexRecordInput>()
    for (section in sections) {
      val chunks = packLines(section.lines, bodyBudget)
      chunks.forEachIndexed { idx, body ->
        val ref = MemoryRef(MemoryLevel.PAGE, page.id, section.anchorBlockId)
        val recordId = if (idx == 0) ref.key else "${ref.key}#$idx"
        out += IndexRecordInput(
          id = recordId,
          text = "$prefix$body",
          memory = IndexedMemory(
            ref = ref,
            provenance = Provenance.USER_TYPED,
            atEpochMs = section.atEpochMs,
            aiExternal = page.aiExternal,
          ),
        )
      }
    }
    return out
  }

  private fun splitIntoSections(page: PageRecord, blocks: List<BlockRecord>): List<Section> {
    val sections = mutableListOf<Section>()
    var anchorId: String? = null
    val lines = mutableListOf<String>()
    var atMs = page.updatedUtcMs

    fun flush() {
      val id = anchorId ?: return
      if (lines.isNotEmpty()) {
        sections += Section(id, lines.toList(), atMs)
      }
      anchorId = null
      lines.clear()
      atMs = page.updatedUtcMs
    }

    for (block in blocks) {
      val isHeading = block.type == BlockType.H1 || block.type == BlockType.H2
      val clean = block.text.trim()
      if (isHeading) {
        flush()
        anchorId = block.id
        atMs = block.updatedUtcMs
        if (clean.isNotEmpty()) lines += clean
      } else if (clean.isNotEmpty()) {
        if (anchorId == null) {
          anchorId = block.id
          atMs = block.updatedUtcMs
        } else {
          atMs = maxOf(atMs, block.updatedUtcMs)
        }
        lines += clean
      }
    }
    flush()
    return sections
  }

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

  private fun packLines(lines: List<String>, budget: Int): List<String> {
    if (budget <= 0) return emptyList()
    val pieces = lines.flatMap { splitLine(it, budget) }
    val chunks = mutableListOf<String>()
    val buf = StringBuilder()
    for (piece in pieces) {
      val needed = if (buf.isEmpty()) piece.length else buf.length + 1 + piece.length
      if (needed <= budget) {
        if (buf.isNotEmpty()) buf.append('\n')
        buf.append(piece)
      } else {
        if (buf.isNotEmpty()) chunks += buf.toString()
        buf.clear()
        buf.append(piece)
      }
    }
    if (buf.isNotEmpty()) chunks += buf.toString()
    return chunks
  }

  private fun splitLine(line: String, budget: Int): List<String> {
    if (line.length <= budget) return listOf(line)
    val out = mutableListOf<String>()
    var start = 0
    while (start < line.length) {
      val hardEnd = graphemeEndAtOrBefore(line, start, budget)
      val end = if (hardEnd < line.length) {
        val ws = line.lastIndexOf(' ', hardEnd - 1)
        if (ws > start + budget / 2) ws + 1 else hardEnd
      } else {
        hardEnd
      }
      val slice = line.substring(start, end).trimEnd()
      if (slice.isNotEmpty()) out += slice
      start = end
      while (start < line.length && line[start] == ' ') start++
    }
    return out
  }

  private fun truncateAtGrapheme(text: String, maxChars: Int): String {
    if (text.length <= maxChars) return text
    return text.substring(0, graphemeEndAtOrBefore(text, 0, maxChars)).trimEnd()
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

  private data class Section(
    val anchorBlockId: String,
    val lines: List<String>,
    val atEpochMs: Long,
  )

  companion object {
    const val MAX_RECORD_CHARS = 600
    private const val MAX_HEADER_CHARS = 300
  }
}
