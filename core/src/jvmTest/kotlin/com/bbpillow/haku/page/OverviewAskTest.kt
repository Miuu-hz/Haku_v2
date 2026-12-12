package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.agent.AgentFolder
import com.bbpillow.haku.agent.AgentFormat
import com.bbpillow.haku.agent.AgentMemory
import com.bbpillow.haku.agent.AgentRecord
import com.bbpillow.haku.page.summary.LayeredSummaries
import com.bbpillow.haku.page.summary.SummaryBlocks
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummaryProject
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewAskTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val pages = PageStore(db)
  private val layered = LayeredSummaries(pages)
  private val overview = OverviewAsk(pages, layered)
  private val at = 1_790_121_600_000L
  private var ids = 0
  private val newId: () -> String = { "n${++ids}" }

  @AfterTest fun close() = db.close()

  private fun cat(id: String, name: String, parent: String? = null) =
    pages.putCategory(CategoryRecord(id, parentId = parent, name = name, sort = 1024.0, createdUtcMs = at))

  private fun note(id: String, category: String?, body: String, external: Boolean = false, updated: Long = at) {
    pages.putPage(PageRecord(id, PageKind.NOTE, category, "หน้า $id", aiExternal = external, createdUtcMs = at, updatedUtcMs = updated))
    pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("$id-b", id, sort = 1024.0, type = BlockType.TEXT, text = body, updatedUtcMs = updated))))
  }

  private fun summarize(pageId: String, text: String, status: SummaryStatus = SummaryStatus.FRESH) {
    val meta = SummaryMeta(pageId, SummaryWriter.E2B, status, text, emptyList())
    pages.putBlocks(pageId, listOf(BlockWriteOp.Upsert(BlockRecord("$pageId-s", pageId, sort = 10.0, type = BlockType.HAKU_SUMMARY, text = text, props = meta.encode(), updatedUtcMs = at))))
  }

  private fun setup() {
    cat("biz", "ธุรกิจ"); cat("mkt", "การตลาด", "biz"); cat("life", "ชีวิต")
    note("a", "biz", "เนื้อหา a"); note("b", "mkt", "เนื้อหา b"); note("c", "life", "เนื้อหาชีวิต")
  }

  private val folder = AgentFolder("f1", AgentRecord("ร้านกาแฟ", "d", memory = listOf(AgentMemory.Category(listOf("ธุรกิจ")))))

  // --- folder scope ---

  @Test fun `a folder category path resolves case and space tolerant and reports a missing path`() {
    setup()
    val memory = listOf(AgentMemory.Category(listOf("ธุรกิจ", "การ ตลาด")), AgentMemory.Category(listOf("ธุรกิจ", "การตลาด2")))
    val (ids, missing) = AgentFormat.resolveCategories(memory, pages.categories())
    assertEquals(setOf("mkt"), ids)
    assertEquals(listOf("ธุรกิจ/การตลาด2"), missing)
    assertEquals("ไม่พบหมวด ธุรกิจ/การตลาด2", AgentFormat.missingNotice(missing))
    assertNull(AgentFormat.missingNotice(emptyList()))
    assertEquals(setOf("biz"), AgentFormat.resolveCategories(folder.agent.memory, pages.categories()).first)
  }

  // --- overview context ---

  @Test fun `context goes project then category then page summaries, fresh before stale, pending skipped`() {
    setup()
    val project = SummaryProject("f1", "ร้านกาแฟ", setOf("biz"))
    layered.applyMarks(layered.plan(listOf(project)), at, newId)
    val projectPage = layered.projectSummaryPage(project)!!
    val catPage = layered.categorySummaryPage("biz")!!
    fun fill(page: PageRecord, text: String, status: SummaryStatus) {
      val b = SummaryBlocks.summaryBlock(pages.blocks(page.id))!!
      val m = SummaryMeta.decode(b.props)!!.copy(status = status, generatedText = text)
      pages.putBlocks(page.id, listOf(BlockWriteOp.Upsert(b.copy(text = text, props = m.encode()))))
    }
    fill(projectPage, "ภาพรวมโปรเจกต์", SummaryStatus.FRESH)
    fill(catPage, "ภาพรวมหมวด", SummaryStatus.STALE)
    summarize("a", "สรุป a เก่า", SummaryStatus.STALE)
    summarize("b", "สรุป b สด")
    note("d", "biz", "d"); summarize("d", "", SummaryStatus.PENDING)
    val ctx = overview.context(setOf("biz"), "f1")
    assertFalse(ctx.fallbackToPages)
    assertFalse(ctx.needsBigSummary)
    assertNull(ctx.notice)
    assertEquals(listOf(projectPage.id, catPage.id, "b", "a"), ctx.ask.sources.map { it.pageId })
    assertTrue(ctx.ask.text.indexOf("[1] สรุปโปรเจกต์") == 0)
    assertTrue("(อาจเก่า): ภาพรวมหมวด" in ctx.ask.text && "(อาจเก่า): สรุป a เก่า" in ctx.ask.text && "(อาจเก่า): สรุป b" !in ctx.ask.text)
    assertFalse("สรุป c" in ctx.ask.text)
  }

  @Test fun `context is cut to the budget`() {
    setup()
    summarize("a", "ก".repeat(400)); summarize("b", "ข".repeat(400))
    val ctx = overview.context(setOf("biz"), null, budgetTokens = 300)
    assertEquals(1, ctx.ask.sources.size)
    assertTrue(com.bbpillow.haku.language.TokenEstimator.estimate(ctx.ask.text) <= 300)
  }

  @Test fun `all big summaries pending gives the notice and needsBigSummary`() {
    setup()
    layered.applyMarks(layered.plan(listOf(SummaryProject("f1", "ร้านกาแฟ", setOf("biz")))), at, newId)
    summarize("a", "สรุป a")
    val ctx = overview.context(setOf("biz"), "f1")
    assertFalse(ctx.fallbackToPages)
    assertTrue(ctx.needsBigSummary)
    assertEquals(OverviewAsk.BIG_MISSING_NOTICE, ctx.notice)
    assertEquals(listOf("a"), ctx.ask.sources.map { it.pageId })
    assertTrue(OverviewAsk.withNotice(ctx, "คำตอบ [1]").startsWith(OverviewAsk.BIG_MISSING_NOTICE + "\n"))
    assertEquals("a", CategoryAsk.citations("ได้ [1]", ctx.ask).single().source.group)
  }

  @Test fun `no summaries at all falls back to the page path`() {
    setup()
    val ctx = overview.context(setOf("biz"), null)
    assertTrue(ctx.fallbackToPages)
    assertFalse(ctx.needsBigSummary)
    assertEquals(0, ctx.ask.sources.size)
  }

  @Test fun `summaries outside the chosen scope are not read`() {
    setup()
    summarize("c", "สรุปชีวิต")
    assertTrue(overview.context(setOf("biz"), null).fallbackToPages)
  }

  @Test fun `mixed context puts pages first then fills with summaries within the budget`() {
    setup()
    summarize("a", "สรุป a"); summarize("b", "สรุป b", SummaryStatus.STALE)
    val pageCtx = CategoryAskContext("ธุรกิจ", 2, listOf(AskSource(1, "a", "หน้า a", at)), "[1] เนื้อหา a")
    val ctx = overview.mixed(pageCtx, setOf("biz"), null, budgetTokens = 2_000)
    assertFalse(ctx.fallbackToPages)
    assertFalse(ctx.needsBigSummary && ctx.notice != null && pageCtx.sources.isNotEmpty())
    assertNull(ctx.notice) // pages were found, so no big-summary notice
    assertEquals(listOf("a", "b"), ctx.ask.sources.map { it.pageId }) // a is not repeated as a summary
    assertEquals(listOf(1, 2), ctx.ask.sources.map { it.n })
    assertTrue(ctx.ask.text.startsWith("[1] เนื้อหา a"))
    assertTrue("[2] สรุปหน้า หน้า b (อาจเก่า): สรุป b" in ctx.ask.text)
    val tight = overview.mixed(pageCtx, setOf("biz"), null, budgetTokens = com.bbpillow.haku.language.TokenEstimator.estimate(pageCtx.text) + 5)
    assertEquals(listOf("a"), tight.ask.sources.map { it.pageId })
  }

  @Test fun `mixed with no pages and no summaries falls back, with only page summaries gives the notice`() {
    setup()
    val empty = CategoryAskContext("ธุรกิจ", 0, emptyList(), "")
    assertTrue(overview.mixed(empty, setOf("biz")).fallbackToPages)
    summarize("a", "สรุป a")
    val ctx = overview.mixed(empty, setOf("biz"))
    assertTrue(ctx.needsBigSummary)
    assertEquals(OverviewAsk.BIG_MISSING_NOTICE, ctx.notice)
  }

  // --- project summary ---

  @Test fun `project summary sources are the union of its categories and children, created once`() {
    setup()
    cat("x", "อื่น"); note("e", "x", "เนื้อหา e")
    val project = SummaryProject("f1", "ร้านกาแฟ", setOf("biz", "mkt", "x"))
    val plan = layered.plan(listOf(project))
    assertEquals(listOf(project), plan.projects)
    layered.applyMarks(plan, at, newId)
    val page = assertNotNull(layered.projectSummaryPage(project))
    assertEquals("สรุปโปรเจกต์ ร้านกาแฟ", page.title)
    assertNull(page.categoryId)
    val meta = SummaryMeta.decode(SummaryBlocks.summaryBlock(pages.blocks(page.id))!!.props)!!
    assertEquals(SummaryStatus.PENDING, meta.status)
    assertEquals(setOf("a", "b", "e"), meta.sources.map { it.pageId }.toSet())
    assertEquals(3, meta.sources.size)
    assertTrue(layered.plan(listOf(project)).projects.isEmpty()) // up to date: nothing to do tomorrow
    note("f", "mkt", "ใหม่") // a new source page makes the list out of date again
    assertEquals(listOf(project), layered.plan(listOf(project)).projects)
  }

  @Test fun `a project summary stays out of forExternal while any source is locked`() {
    setup()
    pages.putPage(pages.page("a")!!.copy(aiExternal = true)) // b stays locked
    val project = SummaryProject("f1", "ร้านกาแฟ", setOf("biz"))
    layered.applyMarks(layered.plan(listOf(project)), at, newId)
    val page = layered.projectSummaryPage(project)!!
    pages.putPage(page.copy(aiExternal = true))
    assertTrue(PageContextSource(pages).forExternal(listOf(page.id)).pages.isEmpty())
    pages.putPage(pages.page("b")!!.copy(aiExternal = true))
    assertEquals(listOf(page.id), PageContextSource(pages).forExternal(listOf(page.id)).pages.map { it.pageId })
  }

  @Test fun `SummaryProject of keeps only folders with a resolvable category`() {
    setup()
    val none = AgentFolder("f2", AgentRecord("ว่าง", "d"))
    val gone = AgentFolder("f3", AgentRecord("หาย", "d", memory = listOf(AgentMemory.Category(listOf("ไม่มี")))))
    assertEquals(listOf("f1"), SummaryProject.of(listOf(folder, none, gone), pages.categories()).map { it.id })
  }
}
