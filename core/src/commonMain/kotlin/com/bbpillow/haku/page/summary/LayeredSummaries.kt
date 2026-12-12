package com.bbpillow.haku.page.summary

import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageProperties
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.attachment.attachmentPromptAppendix
import com.bbpillow.haku.page.editor.PageEditorState

/**
 * What the nightly job should do (plan M3). Only what changed is listed.
 * [summarize] = NOTE pages whose summary is missing or stale and that fit E2B; [markPending] = long pages with no summary
 * yet (an empty PENDING block for the big AI); [markStale] = pages whose existing summary is out of date;
 * [categories] = categories whose summary page must be created or have its source list/status brought up to date.
 */
data class SummaryPlan(
  val summarize: List<String> = emptyList(),
  val markPending: List<String> = emptyList(),
  val markStale: List<String> = emptyList(),
  val categories: List<String> = emptyList(),
  val projects: List<SummaryProject> = emptyList(),
) {
  val isEmpty: Boolean get() = summarize.isEmpty() && markPending.isEmpty() && markStale.isEmpty() && categories.isEmpty() && projects.isEmpty()
}

/**
 * A project (plan M4) = an agent folder whose AGENT.md points at categories. Its summary is a [PageKind.SUMMARY] page
 * "สรุปโปรเจกต์ <name>" with no category (so it never gets mistaken for a category summary), found by the block's
 * scope `project:<id>`. [categoryIds] = the folder's resolved categories (their children count too).
 */
data class SummaryProject(val id: String, val name: String, val categoryIds: Set<String>) {
  val scope: String get() = "project:$id"

  companion object {
    /** Folders with at least one resolvable `memory: category:` path. */
    fun of(folders: List<com.bbpillow.haku.agent.AgentFolder>, categories: List<com.bbpillow.haku.page.CategoryRecord>): List<SummaryProject> =
      folders.mapNotNull { f ->
        val ids = com.bbpillow.haku.agent.AgentFormat.resolveCategories(f.agent.memory, categories).first
        if (ids.isEmpty()) null else SummaryProject(f.id, f.agent.name, ids)
      }
  }
}

enum class SummaryWrite { WRITTEN, PROPOSED, CHANGED, GONE }

/**
 * Layered summaries: a page summary is the HAKU_SUMMARY block at the top of a NOTE page; a category summary is a
 * [PageKind.SUMMARY] page in the category whose body is one HAKU_SUMMARY block. Staleness is by [PageFingerprint], not by
 * updatedUtcMs (writing a summary must not make its own source look changed). Repository calls are blocking and must run
 * on the DB thread; nothing here touches the model.
 */
class LayeredSummaries(
  private val pages: PageRepository,
  private val maxPageTokens: Int = PAGE_TOKEN_BUDGET,
) {
  /** NOTE pages of [categoryId] and all categories under it (SUMMARY pages are never sources). */
  fun sourcesOf(categoryId: String): List<PageRecord> {
    val under = PageProperties.categoryAndDescendants(categoryId, pages.categories())
    return under.flatMap { pages.pages(it) }.filter { it.kind == PageKind.NOTE }.sortedBy { it.id }
  }

  fun categorySummaryPage(categoryId: String): PageRecord? =
    pages.pages(categoryId).firstOrNull { it.kind == PageKind.SUMMARY }

  /** NOTE pages of every category of [project] and their children, each once. */
  fun sourcesOf(project: SummaryProject): List<PageRecord> =
    project.categoryIds.flatMap { sourcesOf(it) }.distinctBy { it.id }.sortedBy { it.id }

  fun projectSummaryPage(project: SummaryProject): PageRecord? = projectSummaryPage(project.id)

  fun projectSummaryPage(projectId: String): PageRecord? =
    pages.pages(null).firstOrNull { p ->
      p.kind == PageKind.SUMMARY && p.categoryId == null &&
        SummaryBlocks.summaryBlock(pages.blocks(p.id))?.let { SummaryMeta.decode(it.props) }?.scope == "project:$projectId"
    }

  fun fingerprintOf(pageId: String): String? =
    pages.page(pageId)?.let { PageFingerprint.of(it, pages.blocks(pageId)) }

  /** The text a page summary is written from: the page without Haku's own blocks, plus attachment text. */
  fun sourceText(pageId: String): String? {
    val page = pages.page(pageId) ?: return null
    val blocks = pages.blocks(pageId).filter { it.type != BlockType.HAKU_SUMMARY && it.type != BlockType.HAKU_PROPOSAL }
    return PageEditorState(pageId = pageId, title = page.title, blocks = blocks).toMarkdown(includeTitle = true).trim() +
      attachmentPromptAppendix(blocks, pages.attachments)
  }

  fun fits(text: String): Boolean = TokenEstimator.estimate(text) <= maxPageTokens

  fun plan(projects: List<SummaryProject> = emptyList()): SummaryPlan {
    val summarize = mutableListOf<String>()
    val pending = mutableListOf<String>()
    val stale = mutableListOf<String>()
    val notes = pages.pages(null).filter { it.kind == PageKind.NOTE }
    val fingerprints = HashMap<String, String>()
    for (page in notes) {
      val blocks = pages.blocks(page.id)
      val fp = PageFingerprint.of(page, blocks)
      fingerprints[page.id] = fp
      val text = sourceText(page.id).orEmpty()
      if (text.removePrefix("# ${page.title}").isBlank()) continue // nothing to summarise yet
      val block = SummaryBlocks.summaryBlock(blocks)
      val meta = block?.let { SummaryMeta.decode(it.props) }
      val changed = meta == null || meta.sources.singleOrNull()?.fingerprint != fp || meta.status == SummaryStatus.STALE
      val fits = fits(text)
      when {
        block == null -> if (fits) summarize += page.id else pending += page.id
        meta?.status == SummaryStatus.PENDING && !changed -> if (fits) summarize += page.id
        !changed -> Unit
        else -> {
          if (meta?.status != SummaryStatus.STALE) stale += page.id
          if (fits && !hasCurrentDraft(blocks, block, fp)) summarize += page.id
        }
      }
    }
    return SummaryPlan(summarize, pending, stale, categoriesToUpdate(fingerprints), projectsToUpdate(projects, fingerprints))
  }

  private fun projectsToUpdate(projects: List<SummaryProject>, fingerprints: Map<String, String>): List<SummaryProject> =
    projects.filter { p ->
      val sources = sourcesOf(p).map { SummarySource(it.id, fingerprints[it.id] ?: fingerprintOf(it.id).orEmpty()) }
      val page = projectSummaryPage(p)
      if (page == null) sources.isNotEmpty()
      else SummaryBlocks.summaryBlock(pages.blocks(page.id))?.let { SummaryMeta.decode(it.props) }?.sources != sources
    }

  private fun hasCurrentDraft(blocks: List<BlockRecord>, summary: BlockRecord, fp: String): Boolean =
    blocks.any { b -> SummaryBlocks.draftOf(b)?.let { it.forBlockId == summary.id && it.sources.singleOrNull()?.fingerprint == fp } == true }

  private fun categoriesToUpdate(fingerprints: Map<String, String>): List<String> {
    val withSummary = pages.pages(null).filter { it.kind == PageKind.SUMMARY && it.categoryId != null }.associateBy { it.categoryId!! }
    val out = mutableListOf<String>()
    for (cat in pages.categories()) {
      val sources = sourcesOf(cat.id).map { SummarySource(it.id, fingerprints[it.id] ?: fingerprintOf(it.id).orEmpty()) }
      val page = withSummary[cat.id]
      if (page == null) {
        if (sources.isNotEmpty()) out += cat.id
        continue
      }
      val meta = SummaryBlocks.summaryBlock(pages.blocks(page.id))?.let { SummaryMeta.decode(it.props) }
      if (meta == null || meta.sources != sources) out += cat.id
    }
    return out
  }

  /**
   * Applies the marks of [plan]: empty PENDING blocks for long pages, STALE on out-of-date summaries, and category summary
   * pages created or brought up to date (source list current; text never touched; PENDING while no text exists, else STALE).
   */
  fun applyMarks(plan: SummaryPlan, nowUtcMs: Long, newId: () -> String) {
    for (id in plan.markPending) {
      val page = pages.page(id) ?: continue
      val fp = PageFingerprint.of(page, pages.blocks(id))
      insertSummary(id, SummaryMeta(id, SummaryWriter.EXTERNAL, SummaryStatus.PENDING, "", listOf(SummarySource(id, fp))), "", nowUtcMs, newId)
    }
    for (id in plan.markStale) setStatus(id, SummaryStatus.STALE, nowUtcMs)
    for (cat in plan.categories) updateCategory(cat, nowUtcMs, newId)
    for (project in plan.projects) updateProject(project, nowUtcMs, newId)
  }

  private fun setStatus(pageId: String, status: SummaryStatus, nowUtcMs: Long) {
    val block = SummaryBlocks.summaryBlock(pages.blocks(pageId)) ?: return
    val meta = SummaryMeta.decode(block.props) ?: return
    pages.putBlocks(pageId, listOf(BlockWriteOp.Upsert(block.copy(props = meta.copy(status = status).encode(), updatedUtcMs = nowUtcMs))))
  }

  private fun updateCategory(categoryId: String, nowUtcMs: Long, newId: () -> String) {
    val cat = pages.category(categoryId) ?: return
    val sources = sourcesOf(categoryId).map { SummarySource(it.id, fingerprintOf(it.id).orEmpty()) }
    var page = categorySummaryPage(categoryId)
    if (page == null) {
      if (sources.isEmpty()) return
      page = PageRecord(newId(), PageKind.SUMMARY, categoryId, "สรุปหมวด ${cat.name}".take(PageRules.MAX_TITLE_CHARS), createdUtcMs = nowUtcMs, updatedUtcMs = nowUtcMs)
      pages.putPage(page)
    }
    val block = SummaryBlocks.summaryBlock(pages.blocks(page.id))
    val old = block?.let { SummaryMeta.decode(it.props) }
    val hasText = old != null && old.generatedText.isNotBlank()
    val meta = SummaryMeta(categoryId, old?.writer ?: SummaryWriter.EXTERNAL, if (hasText) SummaryStatus.STALE else SummaryStatus.PENDING, old?.generatedText.orEmpty(), sources)
    if (block == null) insertSummary(page.id, meta, "", nowUtcMs, newId)
    else pages.putBlocks(page.id, listOf(BlockWriteOp.Upsert(block.copy(props = meta.encode(), updatedUtcMs = nowUtcMs))))
  }

  /** Same marks as a category summary: page created when sources exist, source list current, PENDING while no text, else STALE. */
  private fun updateProject(project: SummaryProject, nowUtcMs: Long, newId: () -> String) {
    val sources = sourcesOf(project).map { SummarySource(it.id, fingerprintOf(it.id).orEmpty()) }
    var page = projectSummaryPage(project)
    if (page == null) {
      if (sources.isEmpty()) return
      page = PageRecord(newId(), PageKind.SUMMARY, null, "สรุปโปรเจกต์ ${project.name}".take(PageRules.MAX_TITLE_CHARS), createdUtcMs = nowUtcMs, updatedUtcMs = nowUtcMs)
      pages.putPage(page)
    }
    val block = SummaryBlocks.summaryBlock(pages.blocks(page.id))
    val old = block?.let { SummaryMeta.decode(it.props) }
    val hasText = old != null && old.generatedText.isNotBlank()
    val meta = SummaryMeta(project.scope, old?.writer ?: SummaryWriter.EXTERNAL, if (hasText) SummaryStatus.STALE else SummaryStatus.PENDING, old?.generatedText.orEmpty(), sources)
    if (block == null) insertSummary(page.id, meta, "", nowUtcMs, newId)
    else pages.putBlocks(page.id, listOf(BlockWriteOp.Upsert(block.copy(props = meta.encode(), updatedUtcMs = nowUtcMs))))
  }

  /**
   * Writes [text] as the E2B summary of [pageId], only if the page still has [expectedFingerprint] (it may have been edited
   * or deleted while the model ran). A summary the user edited is not touched: the text goes into a draft block after it.
   */
  fun writePageSummary(pageId: String, expectedFingerprint: String, text: String, nowUtcMs: Long, newId: () -> String): SummaryWrite {
    val page = pages.page(pageId)?.takeIf { it.kind == PageKind.NOTE } ?: return SummaryWrite.GONE
    val fp = PageFingerprint.of(page, pages.blocks(pageId))
    if (fp != expectedFingerprint) return SummaryWrite.CHANGED
    return writeText(pageId, pageId, SummaryWriter.E2B, text, listOf(SummarySource(pageId, fp)), nowUtcMs, newId)
  }

  /** For the big AI (not built yet): same rules, for a category summary. */
  fun writeCategorySummary(categoryId: String, writer: SummaryWriter, text: String, nowUtcMs: Long, newId: () -> String): SummaryWrite {
    val page = categorySummaryPage(categoryId) ?: return SummaryWrite.GONE
    val sources = sourcesOf(categoryId).map { SummarySource(it.id, fingerprintOf(it.id).orEmpty()) }
    return writeText(page.id, categoryId, writer, text, sources, nowUtcMs, newId)
  }

  private fun writeText(holder: String, scope: String, writer: SummaryWriter, text: String, sources: List<SummarySource>, now: Long, newId: () -> String): SummaryWrite {
    val blocks = pages.blocks(holder)
    val existing = SummaryBlocks.summaryBlock(blocks)
    val meta = SummaryMeta(scope, writer, SummaryStatus.FRESH, text, sources)
    if (existing == null) {
      insertSummary(holder, meta, text, now, newId)
      return SummaryWrite.WRITTEN
    }
    if (!SummaryBlocks.isUserEdited(existing)) {
      pages.putBlocks(holder, listOf(BlockWriteOp.Upsert(existing.copy(text = text, props = meta.encode(), updatedUtcMs = now))))
      return SummaryWrite.WRITTEN
    }
    val draft = SummaryDraftMeta(existing.id, scope, writer, sources).encode()
    val old = blocks.firstOrNull { SummaryBlocks.draftOf(it)?.forBlockId == existing.id }
    val next = blocks.filter { it.sort > existing.sort && it.id != old?.id && it.parentId == null }.minOfOrNull { it.sort }
    val proposal = old?.copy(text = text, props = draft, updatedUtcMs = now)
      ?: BlockRecord(newId(), holder, sort = FractionalIndex.between(existing.sort, next), type = BlockType.HAKU_PROPOSAL, text = text, props = draft, updatedUtcMs = now)
    val keepStatus = SummaryMeta.decode(existing.props)?.let { existing.copy(props = it.copy(status = SummaryStatus.STALE).encode(), updatedUtcMs = now) }
    pages.putBlocks(holder, listOfNotNull(keepStatus?.let { BlockWriteOp.Upsert(it) }, BlockWriteOp.Upsert(proposal)))
    return SummaryWrite.PROPOSED
  }

  private fun insertSummary(holder: String, meta: SummaryMeta, text: String, now: Long, newId: () -> String) {
    val top = pages.blocks(holder).filter { it.parentId == null }.minOfOrNull { it.sort }
    val block = BlockRecord(newId(), holder, sort = FractionalIndex.before(top), type = BlockType.HAKU_SUMMARY, text = text, props = meta.encode(), updatedUtcMs = now)
    pages.putBlocks(holder, listOf(BlockWriteOp.Upsert(block)))
  }

  companion object {
    /** A page whose text is over this many [TokenEstimator] tokens is left to the big AI (E2B reads ~1,500 tokens well). */
    const val PAGE_TOKEN_BUDGET = 1_500
  }
}
