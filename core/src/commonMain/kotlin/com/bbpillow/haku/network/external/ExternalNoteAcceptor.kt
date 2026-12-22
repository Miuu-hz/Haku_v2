package com.bbpillow.haku.network.external

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.editor.GraphemeBoundary

/** One pending AI-proposed note enriched with target-page availability for phone review UI. */
data class ExternalProposalViewOutput(
  val note: ExternalNoteRecord,
  val targetPageTitle: String?,
  val targetAvailable: Boolean,
)

/** Outcome of accepting a pending external note proposal on the phone. */
sealed interface ExternalProposalAcceptOutput {
  data class AppendedToPage(
    val pageId: String,
    val pageTitle: String,
    val addedBlocks: Int,
  ) : ExternalProposalAcceptOutput

  data class CreatedPage(
    val pageId: String,
    val title: String,
  ) : ExternalProposalAcceptOutput

  data object NotFound : ExternalProposalAcceptOutput
  data object TargetUnavailable : ExternalProposalAcceptOutput
  data object PageFull : ExternalProposalAcceptOutput
}

/**
 * Pure-KMP acceptor for pending [ExternalNoteRecord] rows in `ext_notes`.
 * Callers serialize calls via `AppGraph.proposalLock` and the single DB thread.
 * Re-checks project permissions, `PageKind.SUMMARY`, and [PageContextSource.mayLeave] fail-closed at accept time,
 * derives deterministic page/block ids from `note.id` so crash retries never duplicate content or overwrite
 * user edits, and never overwrites existing blocks.
 */
class ExternalNoteAcceptor(
  private val externalRepo: ExternalMemoryRepository,
  private val pages: PageRepository,
  private val pageIndexer: PageIndexer,
  private val clock: () -> Long,
) {
  fun listPending(): List<ExternalProposalViewOutput> {
    val now = clock()
    val projectsById = externalRepo.projects().associateBy { it.id }
    return externalRepo.notes().map { note ->
      val project = projectsById[note.projectId]
      val targetId = note.targetPageId
      if (targetId == null) {
        ExternalProposalViewOutput(
          note = note,
          targetPageTitle = null,
          targetAvailable = project != null && project.access == ExternalAccess.READ_PROPOSE,
        )
      } else {
        val page = pages.page(targetId)
        val projectAllows = project != null &&
          project.access == ExternalAccess.READ_PROPOSE &&
          ExternalProjectRecord.ALL_UNLOCKED in project.categories
        val available = projectAllows &&
          page != null &&
          page.kind != PageKind.SUMMARY &&
          pageContextFor(note, now).mayLeave(page)
        ExternalProposalViewOutput(
          note = note,
          targetPageTitle = page?.title?.ifBlank { CoreMemorySource.UNTITLED_PAGE },
          targetAvailable = available,
        )
      }
    }
  }

  fun accept(noteId: String): ExternalProposalAcceptOutput {
    val note = externalRepo.note(noteId) ?: return ExternalProposalAcceptOutput.NotFound
    val project = externalRepo.project(note.projectId)
      ?: return ExternalProposalAcceptOutput.TargetUnavailable
    if (project.access != ExternalAccess.READ_PROPOSE) {
      return ExternalProposalAcceptOutput.TargetUnavailable
    }

    val now = clock()
    val targetPageId = note.targetPageId
    val prefix = blockIdPrefix(note.id)

    if (targetPageId == null) {
      val pageId = standalonePageId(note.id)
      val existingPage = pages.page(pageId)
      val specs = toBlockSpecs(note.text, targetedSection = false)
      if (existingPage == null) {
        if (specs.size > PageRules.MAX_BLOCKS_PER_PAGE) {
          return ExternalProposalAcceptOutput.PageFull
        }
        val title = deriveTitle(note.text)
        val page = PageRecord(
          id = pageId,
          kind = PageKind.NOTE,
          title = title,
          aiExternal = false,
          createdUtcMs = now,
          updatedUtcMs = now,
          openedUtcMs = now,
        )
        pages.putPage(page)
        pages.putBlocks(pageId, standaloneOps(specs, prefix, pageId, now))
        pageIndexer.reindex(pageId)
        externalRepo.deleteNote(noteId)
        return ExternalProposalAcceptOutput.CreatedPage(page.id, page.title)
      }

      // putBlocks is one transaction: an empty page means the first attempt died before it; anything else is the user's now
      if (pages.blocks(pageId).isEmpty()) {
        if (specs.size > PageRules.MAX_BLOCKS_PER_PAGE) {
          return ExternalProposalAcceptOutput.PageFull
        }
        pages.putBlocks(pageId, standaloneOps(specs, prefix, pageId, now))
      }
      pageIndexer.reindex(pageId)
      externalRepo.deleteNote(noteId)
      return ExternalProposalAcceptOutput.CreatedPage(existingPage.id, existingPage.title)
    }

    if (ExternalProjectRecord.ALL_UNLOCKED !in project.categories) {
      return ExternalProposalAcceptOutput.TargetUnavailable
    }
    val targetPage = pages.page(targetPageId) ?: return ExternalProposalAcceptOutput.TargetUnavailable
    if (targetPage.kind == PageKind.SUMMARY || !pageContextFor(note, now).mayLeave(targetPage)) {
      return ExternalProposalAcceptOutput.TargetUnavailable
    }

    val existing = pages.blocks(targetPage.id)
    val alreadyCommitted = existing.any { it.id.startsWith(prefix) }
    val addedCount = if (alreadyCommitted) {
      0
    } else {
      val specs = toBlockSpecs(note.text, targetedSection = true)
      if (existing.size + specs.size > PageRules.MAX_BLOCKS_PER_PAGE) {
        return ExternalProposalAcceptOutput.PageFull
      }
      var maxSort: Double? = existing.maxOfOrNull { it.sort }
      val newBlocks = specs.mapIndexed { idx, spec ->
        val sort = FractionalIndex.after(maxSort).also { maxSort = it }
        BlockRecord(
          id = "$prefix$idx",
          pageId = targetPage.id,
          parentId = null,
          sort = sort,
          type = spec.type,
          text = spec.text,
          checked = spec.checked,
          updatedUtcMs = now,
        )
      }
      if (newBlocks.isNotEmpty()) {
        pages.putBlocks(targetPage.id, newBlocks.map { BlockWriteOp.Upsert(it) })
      }
      newBlocks.size
    }

    pages.putPage(targetPage.copy(updatedUtcMs = now))
    pageIndexer.reindex(targetPage.id)
    externalRepo.deleteNote(noteId)
    val pageTitle = targetPage.title.ifBlank { CoreMemorySource.UNTITLED_PAGE }
    return ExternalProposalAcceptOutput.AppendedToPage(targetPage.id, pageTitle, addedCount)
  }

  fun reject(noteId: String): Boolean {
    externalRepo.note(noteId) ?: return false
    externalRepo.deleteNote(noteId)
    return true
  }

  private fun pageContextFor(note: ExternalNoteRecord, now: Long): PageContextSource {
    val targetId = note.targetPageId ?: return PageContextSource(pages)
    val cloud = PcLinkSlot.byConnectionId(note.connectionId)?.cloud == true
    val titlesOn = if (!cloud) {
      true
    } else {
      try {
        externalRepo.cloudMemory().lockedTitles
      } catch (_: Exception) {
        false
      }
    }
    val unlocked = if (
      titlesOn &&
      externalRepo.activeGrant(note.connectionId, note.projectId, now, ExternalGrantRecord.SCOPE_UNLOCK_PREFIX + targetId) != null
    ) {
      setOf(targetId)
    } else {
      emptySet()
    }
    return PageContextSource(pages, unlocked)
  }

  private fun standaloneOps(specs: List<BlockSpec>, prefix: String, pageId: String, now: Long): List<BlockWriteOp> {
    val sorts = FractionalIndex.rebalance(specs.size)
    return specs.mapIndexed { idx, spec ->
      BlockWriteOp.Upsert(
        BlockRecord(
          id = "$prefix$idx",
          pageId = pageId,
          parentId = null,
          sort = sorts[idx],
          type = spec.type,
          text = spec.text,
          checked = spec.checked,
          updatedUtcMs = now,
        ),
      )
    }
  }

  private data class BlockSpec(val type: BlockType, val text: String, val checked: Boolean = false)

  private fun toBlockSpecs(rawText: String, targetedSection: Boolean): List<BlockSpec> {
    val lines = rawText
      .replace("\r\n", "\n")
      .replace('\r', '\n')
      .lineSequence()
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .toList()
    if (lines.isEmpty()) return emptyList()

    val specs = ArrayList<BlockSpec>(lines.size + 1)
    if (targetedSection) {
      specs += BlockSpec(BlockType.H2, DEFAULT_SECTION_HEADING)
    }

    for (line in lines) {
      val h1 = H1_LINE.matchEntire(line)
      val h2 = H2_LINE.matchEntire(line)
      val todo = TODO_LINE.matchEntire(line)
      val bullet = BULLET_LINE.matchEntire(line)
      if (todo != null) {
        val body = todo.groupValues[2].trim()
        val done = todo.groupValues[1].isNotBlank()
        for (chunk in splitAtBoundary(body, PageRules.MAX_BLOCK_TEXT_CHARS)) specs += BlockSpec(BlockType.TODO, chunk, done)
        continue
      }
      val (type, body) = when {
        h1 != null -> (if (targetedSection) BlockType.H2 else BlockType.H1) to h1.groupValues[1].trim()
        h2 != null -> BlockType.H2 to h2.groupValues[1].trim()
        bullet != null -> BlockType.TEXT to "• ${bullet.groupValues[1].trim()}"
        else -> BlockType.TEXT to line
      }
      if (body.isEmpty()) continue
      for (chunk in splitAtBoundary(body, PageRules.MAX_BLOCK_TEXT_CHARS)) {
        specs += BlockSpec(type, chunk)
      }
    }
    return specs
  }

  private fun deriveTitle(rawText: String): String {
    val first = rawText
      .replace("\r\n", "\n")
      .replace('\r', '\n')
      .lineSequence()
      .map { it.trim() }
      .firstOrNull { it.isNotEmpty() }
      .orEmpty()
    val stripped = LEADING_DECORATION.replace(first, "").replace(WHITESPACE, " ").trim()
    if (stripped.isEmpty()) return FALLBACK_NOTE_TITLE
    return truncateAtGrapheme(stripped, PageRules.MAX_TITLE_CHARS).ifEmpty { FALLBACK_NOTE_TITLE }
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

  private fun safeNoteId(noteId: String): String =
    noteId.replace('|', '_').replace(WHITESPACE, "_").ifBlank { "note" }

  private fun standalonePageId(noteId: String): String = "ext-page-${safeNoteId(noteId)}"

  private fun blockIdPrefix(noteId: String): String = "ext-${safeNoteId(noteId)}-"

  companion object {
    const val DEFAULT_SECTION_HEADING = "สรุปละเอียดจาก Claude"
    const val FALLBACK_NOTE_TITLE = "โน้ตจาก Haku Desktop"

    private val H1_LINE = Regex("""^#\s+(.+)$""")
    private val H2_LINE = Regex("""^#{2,6}\s+(.+)$""")
    private val TODO_LINE = Regex("""^[-*•]\s+\[([ xX])\]\s+(.+)$""")
    private val BULLET_LINE = Regex("""^[-*•]\s+(.+)$""")
    private val LEADING_DECORATION = Regex("""^[#*\-•>\s]+""")
    private val WHITESPACE = Regex("\\s+")
  }
}
