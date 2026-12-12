package com.bbpillow.haku.page.summary

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageStore
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModel
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.ModelConfig
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest

private class ScriptedModel(private val replies: MutableList<String>) : LocalModel {
  var calls = 0
  override suspend fun load(config: ModelConfig) {}
  override fun generate(input: GenerateInput): Flow<String> = flow {
    calls++
    emit(replies.removeFirstOrNull() ?: "")
  }
  override fun cancel() {}
  override suspend fun unload() {}
}

class LayeredSummariesTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val pages = PageStore(db)
  private val layered = LayeredSummaries(pages)
  private val at = 1_790_121_600_000L
  private var ids = 0
  private val newId: () -> String = { "n${++ids}" }

  @AfterTest fun close() = db.close()

  private fun cat(id: String, parent: String? = null) =
    pages.putCategory(CategoryRecord(id, parentId = parent, name = "หมวด $id", sort = 1024.0, createdUtcMs = at))

  private fun note(id: String, category: String?, body: String, external: Boolean = false, kind: PageKind = PageKind.NOTE) {
    pages.putPage(PageRecord(id, kind, category, "หน้า $id", aiExternal = external, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("$id-b", id, sort = 1024.0, type = BlockType.TEXT, text = body, updatedUtcMs = at))))
  }

  private fun edit(id: String, body: String) =
    pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("$id-b", id, sort = 1024.0, type = BlockType.TEXT, text = body, updatedUtcMs = at + 1))))

  private fun summaryOf(pageId: String) = SummaryBlocks.summaryBlock(pages.blocks(pageId))
  private fun fp(id: String) = layered.fingerprintOf(id)!!

  private fun summarizeAll(): SummaryRunReport = kotlinx.coroutines.runBlocking {
    val model = ScriptedModel(MutableList(10) { "สรุปสั้น ๆ ของหน้านี้" })
    SummaryRun(layered, PageSummarizer(LocalModelClient(model))).run(20, { at }, newId)
  }

  // --- fingerprint ---

  @Test fun `fingerprint ignores summary and proposal blocks and every timestamp`() {
    note("a", null, "ราคา 100 บาท")
    val before = fp("a")
    pages.putBlocks("a", listOf(
      BlockWriteOp.Upsert(BlockRecord("s", "a", sort = 10.0, type = BlockType.HAKU_SUMMARY, text = "สรุป", props = "{}", updatedUtcMs = at + 5)),
      BlockWriteOp.Upsert(BlockRecord("p", "a", sort = 20.0, type = BlockType.HAKU_PROPOSAL, text = "ร่าง", updatedUtcMs = at + 6)),
    ))
    pages.putPage(pages.page("a")!!.copy(updatedUtcMs = at + 999))
    assertEquals(before, fp("a"))
  }

  @Test fun `fingerprint changes when text title or a checkbox changes`() {
    note("a", null, "ราคา 100 บาท")
    val base = fp("a")
    edit("a", "ราคา 120 บาท")
    assertTrue(fp("a") != base)
    val afterEdit = fp("a")
    pages.putPage(pages.page("a")!!.copy(title = "ชื่อใหม่"))
    assertTrue(fp("a") != afterEdit)
  }

  // --- planner, staleness, partial regen ---

  @Test fun `planner lists a note with no summary and skips non-note pages`() {
    note("a", null, "ราคา 100 บาท")
    note("t", null, "งานหนึ่ง", kind = PageKind.TASK)
    assertEquals(listOf("a"), layered.plan().summarize)
  }

  @Test fun `after summarising nothing is planned until a source changes`() {
    cat("c")
    note("a", "c", "ราคา 100 บาท")
    note("b", "c", "ส่งของวันจันทร์")
    val first = summarizeAll()
    assertEquals(2, first.written)
    assertTrue(layered.plan().isEmpty, "a second run must have nothing to do: ${layered.plan()}")
  }

  @Test fun `editing a source makes its page summary and the category summary stale and plans only that page`() {
    cat("c")
    note("a", "c", "ราคา 100 บาท")
    note("b", "c", "ส่งของวันจันทร์")
    summarizeAll()
    layered.writeCategorySummary("c", SummaryWriter.EXTERNAL, "สรุปหมวดจาก AI ตัวใหญ่", at, newId)
    assertTrue(layered.plan().isEmpty)

    edit("a", "ราคา 120 บาท")
    val plan = layered.plan()

    assertEquals(listOf("a"), plan.summarize, "b is unchanged and must not be redone")
    assertEquals(listOf("a"), plan.markStale)
    assertEquals(listOf("c"), plan.categories)
    layered.applyMarks(plan, at, newId)
    assertEquals(SummaryStatus.STALE, SummaryMeta.decode(summaryOf("a")!!.props)!!.status)
    assertEquals(SummaryStatus.FRESH, SummaryMeta.decode(summaryOf("b")!!.props)!!.status)
    val catMeta = SummaryMeta.decode(summaryOf(layered.categorySummaryPage("c")!!.id)!!.props)!!
    assertEquals(SummaryStatus.STALE, catMeta.status)
    assertEquals("สรุปหมวดจาก AI ตัวใหญ่", catMeta.generatedText, "marking must keep the old text")
    assertEquals(fp("a"), catMeta.sources.first { it.pageId == "a" }.fingerprint)
  }

  @Test fun `category summary is created PENDING with its source list and sub-category pages count`() {
    cat("c"); cat("d", parent = "c")
    note("a", "c", "ราคา 100 บาท")
    note("b", "d", "ส่งของวันจันทร์")
    layered.applyMarks(layered.plan(), at, newId)
    val page = layered.categorySummaryPage("c")!!
    assertEquals(PageKind.SUMMARY, page.kind)
    assertEquals("สรุปหมวด หมวด c", page.title)
    val meta = SummaryMeta.decode(summaryOf(page.id)!!.props)!!
    assertEquals(SummaryStatus.PENDING, meta.status)
    assertEquals(setOf("a", "b"), meta.sources.map { it.pageId }.toSet())
    assertEquals(listOf("b"), layered.categorySummaryPage("d")!!.let { layered.sourcesOf("d").map { s -> s.id } })
  }

  @Test fun `deleting a source page marks the category summary stale and drops it from the source list`() {
    cat("c")
    note("a", "c", "ราคา 100 บาท")
    note("b", "c", "ส่งของวันจันทร์")
    layered.applyMarks(layered.plan(), at, newId)
    layered.writeCategorySummary("c", SummaryWriter.DESKTOP, "สรุป", at, newId)
    pages.deletePage("b")

    val plan = layered.plan()
    layered.applyMarks(plan, at, newId)

    assertEquals(listOf("c"), plan.categories)
    val meta = SummaryMeta.decode(summaryOf(layered.categorySummaryPage("c")!!.id)!!.props)!!
    assertEquals(SummaryStatus.STALE, meta.status)
    assertEquals(listOf("a"), meta.sources.map { it.pageId })
  }

  @Test fun `a long page gets a PENDING block and is not sent to E2B`() = runTest {
    note("long", null, "ข้อความยาวมาก ".repeat(300))
    val model = ScriptedModel(mutableListOf("ไม่ควรถูกเรียก"))
    val report = SummaryRun(layered, PageSummarizer(LocalModelClient(model))).run(20, { at }, newId)
    assertEquals(0, model.calls)
    assertEquals(0, report.written)
    val meta = SummaryMeta.decode(summaryOf("long")!!.props)!!
    assertEquals(SummaryStatus.PENDING, meta.status)
    assertEquals(listOf("รอสรุป"), SummaryBlocks.chips(summaryOf("long")!!))
    assertTrue(layered.plan().isEmpty, "PENDING long page must not be re-listed every night")
  }

  @Test fun `the nightly run writes at most the limit`() = runTest {
    repeat(5) { note("p$it", null, "เนื้อหา $it") }
    val model = ScriptedModel(MutableList(5) { "สรุปสั้น ๆ" })
    val report = SummaryRun(layered, PageSummarizer(LocalModelClient(model))).run(2, { at }, newId)
    assertEquals(2, report.written)
    assertEquals(3, layered.plan().summarize.size)
  }

  @Test fun `a page edited while the model ran gets no summary of the old content`() {
    note("a", null, "ราคา 100 บาท")
    val oldFp = fp("a")
    edit("a", "ราคา 120 บาท")
    assertEquals(SummaryWrite.CHANGED, layered.writePageSummary("a", oldFp, "สรุปเก่า", at, newId))
    assertNull(summaryOf("a"))
    pages.deletePage("a")
    assertEquals(SummaryWrite.GONE, layered.writePageSummary("a", oldFp, "สรุปเก่า", at, newId))
  }

  // --- user edits ---

  @Test fun `a summary the user edited is not overwritten and a draft block follows it`() {
    note("a", null, "ราคา 100 บาท")
    layered.writePageSummary("a", fp("a"), "สรุปของ Haku", at, newId)
    val block = summaryOf("a")!!
    pages.putBlocks("a", listOf(BlockWriteOp.Upsert(block.copy(text = "ฉันเขียนเอง"))))
    assertEquals(listOf("แก้โดยคุณ"), SummaryBlocks.chips(summaryOf("a")!!))

    edit("a", "ราคา 120 บาท")
    assertEquals(SummaryWrite.PROPOSED, layered.writePageSummary("a", fp("a"), "สรุปใหม่ของ Haku", at, newId))

    val blocks = pages.blocks("a")
    assertEquals("ฉันเขียนเอง", summaryOf("a")!!.text)
    val order = blocks.map { it.type }
    assertEquals(BlockType.HAKU_PROPOSAL, order[order.indexOf(BlockType.HAKU_SUMMARY) + 1], "draft sits directly after the summary")
    val draft = blocks.first { it.type == BlockType.HAKU_PROPOSAL }
    assertEquals("สรุปใหม่ของ Haku", draft.text)
    assertTrue(SummaryBlocks.isSummaryDraft(draft))
    assertTrue("เก่า" in SummaryBlocks.chips(summaryOf("a")!!))

    // a second proposal for the same change reuses the block; the planner does not ask E2B again for it
    layered.writePageSummary("a", fp("a"), "สรุปใหม่อีกที", at, newId)
    assertEquals(1, pages.blocks("a").count { it.type == BlockType.HAKU_PROPOSAL })
    assertTrue(layered.plan().summarize.isEmpty())
  }

  @Test fun `accepting the draft replaces the text and clears the edited label, dismissing keeps the user text`() {
    note("a", null, "ราคา 100 บาท")
    layered.writePageSummary("a", fp("a"), "สรุปของ Haku", at, newId)
    pages.putBlocks("a", listOf(BlockWriteOp.Upsert(summaryOf("a")!!.copy(text = "ฉันเขียนเอง"))))
    edit("a", "ราคา 120 บาท")
    layered.writePageSummary("a", fp("a"), "สรุปใหม่", at, newId)
    val blocks = pages.blocks("a")
    val draftId = blocks.first { it.type == BlockType.HAKU_PROPOSAL }.id

    val accepted = SummaryBlocks.accept(blocks, draftId, at)!!
    assertEquals(0, accepted.count { it.type == BlockType.HAKU_PROPOSAL })
    val s = accepted.first { it.type == BlockType.HAKU_SUMMARY }
    assertEquals("สรุปใหม่", s.text)
    assertEquals(listOf("สรุปโดย Haku"), SummaryBlocks.chips(s))

    val dismissed = SummaryBlocks.dismiss(blocks, draftId, at)!!
    val d = dismissed.first { it.type == BlockType.HAKU_SUMMARY }
    assertEquals("ฉันเขียนเอง", d.text)
    assertEquals(SummaryStatus.FRESH, SummaryMeta.decode(d.props)!!.status)
    assertEquals(fp("a"), SummaryMeta.decode(d.props)!!.sources.single().fingerprint)
  }

  // --- lock inheritance ---

  @Test fun `a locked source keeps the category summary out of forExternal even when the summary page is opened`() {
    cat("c")
    note("open", "c", "เนื้อหาเปิด", external = true)
    note("locked", "c", "ความลับ", external = false)
    layered.applyMarks(layered.plan(), at, newId)
    val summaryPage = layered.categorySummaryPage("c")!!
    layered.writeCategorySummary("c", SummaryWriter.EXTERNAL, "สรุปที่มีความลับ", at, newId)
    pages.putPage(summaryPage.copy(aiExternal = true))

    val out = PageContextSource(pages).forExternal(listOf(summaryPage.id, "open"))

    assertEquals(listOf("open"), out.pages.map { it.pageId })
    assertEquals(1, out.lockedExcludedCount)
    // opening the last locked source lets it through
    pages.putPage(pages.page("locked")!!.copy(aiExternal = true))
    assertEquals(setOf(summaryPage.id, "open"), PageContextSource(pages).forExternal(listOf(summaryPage.id, "open")).pages.map { it.pageId }.toSet())
  }

  @Test fun `a category summary whose source was deleted stays out of forExternal`() {
    cat("c")
    note("a", "c", "ข้อมูล", external = true)
    layered.applyMarks(layered.plan(), at, newId)
    val sp = layered.categorySummaryPage("c")!!
    pages.putPage(sp.copy(aiExternal = true))
    pages.deletePage("a")
    assertTrue(PageContextSource(pages).forExternal(listOf(sp.id)).pages.isEmpty())
  }

  @Test fun `a category summary with an unreadable source list stays out of forExternal`() {
    cat("c")
    note("a", "c", "ข้อมูล", external = true)
    layered.applyMarks(layered.plan(), at, newId)
    val sp = layered.categorySummaryPage("c")!!
    pages.putPage(sp.copy(aiExternal = true))
    val block = pages.blocks(sp.id).first { it.type == BlockType.HAKU_SUMMARY }
    pages.putBlocks(sp.id, listOf(BlockWriteOp.Upsert(block.copy(props = "{broken"))))

    val out = PageContextSource(pages).forExternal(listOf(sp.id))

    assertTrue(out.pages.isEmpty())
  }

  @Test fun `a page's own summary block follows the page lock`() {
    note("a", null, "ข้อมูลลับ", external = false)
    layered.writePageSummary("a", fp("a"), "สรุปลับ", at, newId)
    assertTrue(PageContextSource(pages).forExternal(listOf("a")).pages.isEmpty())
    pages.putPage(pages.page("a")!!.copy(aiExternal = true))
    val out = PageContextSource(pages).forExternal(listOf("a")).pages.single()
    assertTrue("สรุปลับ" in out.content)
  }

  @Test fun `summary pages are never a source of a category summary`() {
    cat("c")
    note("a", "c", "ข้อมูล")
    layered.applyMarks(layered.plan(), at, newId)
    assertEquals(listOf("a"), layered.sourcesOf("c").map { it.id })
  }

  // --- E2B writer ---

  @Test fun `the invented number guard rejects a figure that is not in the page`() = runTest {
    val out = PageSummarizer(LocalModelClient(ScriptedModel(mutableListOf("ราคาทุน 150 บาท")))).summarize("ราคาทุน 120 บาท")
    assertNull(out.text)
    assertEquals(listOf("invented-number"), out.rejectedReasons)
  }

  @Test fun `a summary using only numbers from the page, in Thai digits too, is accepted`() = runTest {
    val out = PageSummarizer(LocalModelClient(ScriptedModel(mutableListOf("ราคาทุน ๑๒๐ บาท")))).summarize("ราคาทุน 120 บาท")
    assertEquals("ราคาทุน ๑๒๐ บาท", out.text)
  }

  @Test fun `empty too long and prompt echo are rejected`() {
    val src = "เนื้อหา"
    assertEquals(listOf("empty"), PageSummarizer.validate("  ", src))
    assertTrue("too-long" in PageSummarizer.validate("ก".repeat(PageSummarizer.MAX_CHARS + 1), src))
    val echo = PageSummarizer.prompt(src).lines().first().removePrefix("- ")
    assertTrue("echo-prompt" in PageSummarizer.validate(echo, src))
    assertNotNull(PageSummarizer.prompt(src).takeIf { src in it })
  }

  @Test fun `a rejected answer writes nothing`() = runTest {
    note("a", null, "ราคาทุน 120 บาท")
    val report = SummaryRun(layered, PageSummarizer(LocalModelClient(ScriptedModel(mutableListOf("ราคาทุน 999 บาท"))))).run(20, { at }, newId)
    assertEquals(0, report.written)
    assertEquals(listOf("invented-number"), report.rejected)
    assertNull(summaryOf("a"))
  }

  // --- JSON ---

  @Test fun `meta survives text with quotes newlines and braces`() {
    val meta = SummaryMeta("s", SummaryWriter.E2B, SummaryStatus.FRESH, "บรรทัด \"หนึ่ง\"\nสอง {x} \\ ", listOf(SummarySource("p\"1", "ab12")))
    assertEquals(meta, SummaryMeta.decode(meta.encode()))
  }
}
