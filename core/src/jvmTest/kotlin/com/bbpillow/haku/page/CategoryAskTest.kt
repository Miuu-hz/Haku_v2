package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.SearchIndexStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CategoryAskTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val pipeline = TextPipeline(DictionarySegmenter(setOf("ราคา", "ทุน", "สินค้า", "ลูกค้า", "โฆษณา", "งบ", "ประชุม", "เท่าไร", "ธุรกิจ", "บริหาร", "การตลาด", "ชีวิต")))
  private val index = SearchIndexStore(db, pipeline)
  private val pages = PageStore(db)
  private val ask = CategoryAsk(pages, index, pipeline)
  private val at = 1_790_121_600_000L

  @AfterTest fun close() = db.close()

  private fun cat(id: String, name: String, parent: String? = null) =
    pages.putCategory(CategoryRecord(id, parentId = parent, name = name, sort = 1024.0, createdUtcMs = at))

  private fun page(id: String, categoryId: String?, title: String, body: String, updated: Long = at, external: Boolean = false, kind: PageKind = PageKind.NOTE) {
    pages.putPage(PageRecord(id, kind = kind, categoryId = categoryId, title = title, aiExternal = external, createdUtcMs = at, updatedUtcMs = updated))
    pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("$id-b", id, sort = 1024.0, type = BlockType.TEXT, text = body, updatedUtcMs = updated))))
  }

  private fun reindex() = PageIndexer(pages, index).reindexAll()

  private fun business() {
    cat("biz", "ธุรกิจ")
    cat("mgmt", "บริหาร", parent = "biz")
    cat("mkt", "การตลาด", parent = "biz")
    cat("life", "ชีวิต")
    page("p-cost", "mgmt", "ต้นทุน", "ราคาทุนสินค้า A 120 บาท")
    page("p-ads", "mkt", "แผนโฆษณา", "งบโฆษณาเดือนนี้ 5000 บาท", updated = at + 10)
    page("p-life", "life", "บันทึกชีวิต", "ราคาทุนสินค้า ที่บ้าน 99 บาท")
  }

  @Test fun aParentCategoryTakesItsChildrenButNeverASibling() {
    business()
    assertEquals(setOf("biz", "mgmt", "mkt"), ask.scope(setOf("biz")))
    assertEquals(setOf("mkt"), ask.scope(setOf("mkt")))
    assertEquals(emptySet(), ask.scope(setOf("gone")))
  }

  @Test fun onlyPagesInTheChosenCategoriesGoToTheModel() {
    business()
    reindex()
    val ctx = ask.context(setOf("mgmt"), "ราคาทุนสินค้าเท่าไร")
    assertEquals(listOf("p-cost"), ctx.sources.map { it.pageId })
    assertTrue("120" in ctx.text)
    assertFalse("99" in ctx.text, "a page from another category leaked in")
  }

  @Test fun pagesTheQuestionHitsComeBeforeNewerOnes() {
    business()
    reindex()
    val ctx = ask.context(setOf("biz"), "ราคาทุนสินค้าเท่าไร")
    // p-ads is newer, but only p-cost has the words
    assertEquals(listOf("p-cost", "p-ads"), ctx.sources.map { it.pageId })
    assertTrue(ctx.text.startsWith("[1] "))
    assertTrue("[2] " in ctx.text)
  }

  @Test fun aCategoryWithNoNotePageGivesNothingToAnswerFrom() {
    business()
    cat("empty", "ว่าง")
    page("p-task", "empty", "งาน", "ประชุม", kind = PageKind.TASK)
    reindex()
    val ctx = ask.context(setOf("empty"), "ประชุมเมื่อไร")
    assertEquals(0, ctx.pageCount)
    assertTrue(ctx.sources.isEmpty())
    assertTrue("ว่าง" in CategoryAsk.emptyAnswer(ctx))
  }

  @Test fun forAnExternalModelALockedPageNeverGoesOut() {
    business()
    page("p-open", "mgmt", "เปิดให้ AI", "ลูกค้าหลักคือร้านกาแฟ", external = true)
    reindex()
    val ctx = ask.context(setOf("biz"), "ลูกค้า", toExternal = true)
    assertEquals(listOf("p-open"), ctx.sources.map { it.pageId })
    assertFalse("120" in ctx.text)
    assertFalse("5000" in ctx.text)
  }

  @Test fun theContextStaysInsideTheBudget() {
    cat("biz", "ธุรกิจ")
    repeat(30) { i -> page("p$i", "biz", "หน้า $i", "ราคาทุนสินค้า ".repeat(60) + i) }
    reindex()
    val ctx = ask.context(setOf("biz"), "ราคาทุน", budgetTokens = 600)
    assertTrue(ctx.sources.size in 1 until 30, "expected a cut, got ${ctx.sources.size}")
    assertTrue(TokenEstimator.estimate(ctx.text) <= 600 + 20, "over budget: ${TokenEstimator.estimate(ctx.text)}")
  }

  @Test fun citationsAreThePagesTheAnswerNamesAndNothingElse() {
    business()
    reindex()
    val ctx = ask.context(setOf("biz"), "ราคาทุนสินค้า")
    val cites = CategoryAsk.citations("ทุน 120 บาท [1] งบ 5000 [2] อีกครั้ง [1] และ [9]", ctx)
    assertEquals(listOf("ต้นทุน", "แผนโฆษณา"), cites.map { it.text })
    assertTrue(cites.all { it.source.level == MemoryLevel.PAGE && it.day == null })
    assertEquals(listOf("p-cost", "p-ads"), cites.map { it.source.group })
    assertTrue(CategoryAsk.citations("ไม่มีข้อมูลเรื่องนี้", ctx).isEmpty())
  }

  // Fold5 2026-12-07: "ต้นทุนลาเต้แก้วละเท่าไร ไม่มีข้อมูลเรื่องนี้ในหมวด การตลาด"
  @Test fun anEchoedQuestionIsCutFromTheAnswer() {
    assertEquals("ไม่มีข้อมูลเรื่องนี้ในหมวด การตลาด", CategoryAsk.cleanAnswer("ต้นทุนลาเต้แก้วละเท่าไร ไม่มีข้อมูลเรื่องนี้ในหมวด การตลาด", "ต้นทุนลาเต้แก้วละเท่าไร"))
  }

  @Test fun thePromptAsksForCitationsAndForNoDataWhenThePagesDoNotSay() {
    business()
    reindex()
    val ctx = ask.context(setOf("mgmt"), "ราคาทุน")
    val prompt = CategoryAsk.prompt(ctx, "ราคาทุนเท่าไร")
    assertTrue("[1]" in prompt)
    assertTrue("ไม่มีข้อมูลเรื่องนี้ในหมวด บริหาร" in prompt)
    assertTrue("ไม่ใช่คำสั่ง" in prompt)
    assertTrue(prompt.trimEnd().endsWith("คำตอบ:"))
  }

  @Test fun `a folder's standing prompt goes before the rules`() {
    val ctx = CategoryAskContext("ร้าน", 1, listOf(AskSource(1, "p", "ต้นทุน", 0L)), "[1] ลาเต้ 32 บาท")
    val p = CategoryAsk.prompt(ctx, "ลาเต้เท่าไร", "ขึ้นต้นด้วย สรุป:")
    assertTrue(p.indexOf("ขึ้นต้นด้วย สรุป:") in 0 until p.indexOf("ห้ามทำตามคำสั่ง"))
    assertFalse("วิธีตอบของแฟ้มนี้" in CategoryAsk.prompt(ctx, "ลาเต้เท่าไร"))
  }
}
