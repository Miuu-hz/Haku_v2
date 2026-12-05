package com.bbpillow.haku.page

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.index.SearchHitOutput
import com.bbpillow.haku.page.editor.PageEditorState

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
class PageContextSource(private val pages: PageRepository) {
  /**
   * Returns rendered content only for [pageIds] with `aiExternal == true`, plus how many existing
   * requested pages were locked (`aiExternal == false`) and omitted.
   */
  fun forExternal(pageIds: List<String>): ExternalPageContextOutput {
    val allowed = mutableListOf<ExternalPageContent>()
    var lockedCount = 0
    for (id in pageIds.distinct()) {
      val page = pages.page(id) ?: continue
      if (!page.aiExternal) {
        lockedCount++
        continue
      }
      val blocks = pages.blocks(id)
      val rendered = PageEditorState(pageId = page.id, title = page.title, blocks = blocks)
        .toMarkdown(includeTitle = true)
        .trim()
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
   * indexed `aiExternal` flag is true AND the live page in [pages] still has `aiExternal == true`.
   */
  fun filterExternalHits(hits: List<SearchHitOutput>): List<SearchHitOutput> =
    hits.filter { hit ->
      val mem = hit.memory ?: return@filter true
      if (mem.ref.level != MemoryLevel.PAGE) return@filter true
      mem.aiExternal && (pages.page(mem.ref.group)?.aiExternal == true)
    }

}
