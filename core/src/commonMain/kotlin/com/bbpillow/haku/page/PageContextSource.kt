package com.bbpillow.haku.page

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.index.SearchHitOutput
import com.bbpillow.haku.page.attachment.attachmentPromptAppendix
import com.bbpillow.haku.page.chunk.ChunkHitOutput
import com.bbpillow.haku.page.editor.PageEditorState
import com.bbpillow.haku.page.summary.SummaryMeta

/** One page rendered for an external-AI prompt (only created when `aiExternal == true`). */
data class ExternalPageContent(
  val pageId: String,
  val title: String,
  val content: String,
)

/**
 * Output of [PageContextSource.forExternal]: [pages] holds only unlocked (`aiExternal == true`) pages;
 * [lockedExcludedCount] counts locked (`aiExternal == false`) pages omitted from the prompt.
 */
data class ExternalPageContextOutput(
  val pages: List<ExternalPageContent>,
  val lockedExcludedCount: Int,
  val lockedNotice: String? = if (lockedExcludedCount > 0) "${lockedExcludedCount} หน้าถูกล็อกไว้ในเครื่อง" else null,
)

/**
 * Single choke point for assembling page content or filtering search hits for external AI.
 * Fail-closed: pages with `aiExternal == false` (the default) never leave this boundary.
 */
class PageContextSource(
  private val pages: PageRepository,
  private val unlockedPageIds: Set<String> = emptySet(),
) {
  /**
   * Returns rendered content only for [pageIds] with `aiExternal == true`, plus how many existing
   * requested pages were locked (`aiExternal == false`) and omitted.
   */
  fun forExternal(pageIds: List<String>): ExternalPageContextOutput {
    val allowed = mutableListOf<ExternalPageContent>()
    var lockedCount = 0
    for (id in pageIds.distinct()) {
      val page = pages.page(id) ?: continue
      if (!mayLeave(page)) {
        lockedCount++
        continue
      }
      val blocks = pages.blocks(id)
      val rendered = PageEditorState(pageId = page.id, title = page.title, blocks = blocks)
        .toMarkdown(includeTitle = true)
        .trim() + attachmentPromptAppendix(blocks, pages.attachments) // only reached for aiExternal pages
      allowed += ExternalPageContent(
        pageId = page.id,
        title = page.title,
        content = rendered,
      )
    }
    return ExternalPageContextOutput(
      pages = allowed,
      lockedExcludedCount = lockedCount,
    )
  }

  /**
   * Filters [hits] before external-AI prompt assembly: drops any [MemoryLevel.PAGE] hit unless its
   * indexed `aiExternal` flag is true (or its page is in [unlockedPageIds]) AND the live page in [pages]
   * satisfies [mayLeave].
   */
  fun filterExternalHits(hits: List<SearchHitOutput>): List<SearchHitOutput> =
    hits.filter { hit ->
      val mem = hit.memory ?: return@filter true
      if (mem.ref.level != MemoryLevel.PAGE) return@filter true
      (mem.aiExternal || mem.ref.group in unlockedPageIds) && (pages.page(mem.ref.group)?.let(::mayLeave) == true)
    }

  /**
   * Filters [hits] before external-AI prompt assembly: drops any chunk whose live page in [pages]
   * does not satisfy [mayLeave].
   */
  fun filterExternalChunks(hits: List<ChunkHitOutput>): List<ChunkHitOutput> =
    hits.filter { hit -> pages.page(hit.chunk.pageId)?.let(::mayLeave) == true }

  /**
   * A page may leave only when it does not hide its title and is either opened to external AI or temporarily unlocked
   * in [unlockedPageIds]. A SUMMARY page (a category summary) also needs every page it was written from to be opened
   * and still present without hiding its title: a summary carries its sources' content, so it inherits their lock (PDPA).
   * A page's own HAKU_SUMMARY block is part of the page and follows the page's lock.
   */
  fun mayLeave(page: PageRecord): Boolean {
    if (page.hideTitle) return false
    if (!page.aiExternal && page.id !in unlockedPageIds) return false
    if (page.kind != PageKind.SUMMARY) return true
    val metas = pages.blocks(page.id).filter { it.type == BlockType.HAKU_SUMMARY }.map { SummaryMeta.decode(it.props) }
    if (metas.any { it == null }) return false // unreadable source list: can't prove the sources are open, keep it in
    return metas.flatMap { it!!.sources }.all { src ->
      pages.page(src.pageId)?.let { it.aiExternal && !it.hideTitle } == true
    }
  }

}
