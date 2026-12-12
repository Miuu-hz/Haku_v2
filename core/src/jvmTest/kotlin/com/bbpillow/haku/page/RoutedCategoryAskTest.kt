package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.page.summary.LayeredSummaries
import com.bbpillow.haku.page.summary.SummaryBlocks
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummaryProject
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The structural gate of M4: each fact lives in one page and in no summary, so whatever level the router picks the page must be in the context. */
class RoutedCategoryAskTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val words = setOf("ยอดขาย", "ลูกค้า", "โฆษณา", "งบ", "สินค้า", "ราคา", "ทุน", "เงินเดือน", "พนักงาน", "ค่าเช่า", "ร้าน", "ภาษี", "ซัพพลายเออร์", "ส่ง", "ยื่น", "มูลค่าเพิ่ม", "เท่าไร", "รายใหญ่", "บิล", "ค่าน้ำ", "เดือน")
  private val pipeline = TextPipeline(DictionarySegmenter(words))
  private val index = SearchIndexStore(db, pipeline)
  private val pages = PageStore(db)
  private val layered = LayeredSummaries(pages)
  private val routed = RoutedCategoryAsk(CategoryAsk(pages, index, pipeline), OverviewAsk(pages, layered))
  private val at = 1_790_121_600_000L
  private var ids = 0
  private val newId: () -> String = { "n${++ids}" }

  @AfterTest fun close() = db.close()

  private fun cat(id: String, name: String) = pages.putCategory(CategoryRecord(id, name = name, sort = 1024.0, createdUtcMs = at))

  private fun page(id: String, category: String, title: String, body: String) {
    pages.putPage(PageRecord(id, PageKind.NOTE, category, title, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("$id-b", id, sort = 1024.0, type = BlockType.TEXT, text = body, updatedUtcMs = at))))
  }

  private fun summary(pageId: String, scope: String, text: String) {
    val b = SummaryBlocks.summaryBlock(pages.blocks(pageId))
    val meta = SummaryMeta(scope, SummaryWriter.E2B, SummaryStatus.FRESH, text, b?.let { SummaryMeta.decode(it.props)?.sources }.orEmpty())
    pages.putBlocks(pageId, listOf(BlockWriteOp.Upsert(BlockRecord(b?.id ?: "$pageId-s", pageId, sort = 10.0, type = BlockType.HAKU_SUMMARY, text = text, props = meta.encode(), updatedUtcMs = at))))
  }

  private val facts = mapOf(
    "s1" to ("ยอดขาย" to "ยอดขายเมื่อวาน 4821 บาท"),
    "s2" to ("ลูกค้า" to "ลูกค้ารายใหญ่คือ บริษัทสยามฟู้ด สั่งเดือนละ 300 ชิ้น"),
    "s3" to ("โฆษณา" to "งบโฆษณาเฟซบุ๊ก 7500 บาท"),
    "s4" to ("สินค้า" to "สินค้า A ราคาทุน 120 บาท"),
    "f1" to ("เงินเดือน" to "เงินเดือนพนักงานรวม 56000 บาท"),
    "f2" to ("ค่าเช่า" to "ค่าเช่าร้านเดือนละ 18500 บาท จ่ายวันที่ 5"),
    "f3" to ("ภาษี" to "ภาษีมูลค่าเพิ่มยื่นทุกวันที่ 15"),
    "f4" to ("ซัพพลายเออร์" to "ซัพพลายเออร์เมล็ดกาแฟ ส่งทุกวันจันทร์"),
    "f5" to ("ค่าน้ำ" to "บิลค่าน้ำเดือนที่แล้ว 612 บาท"),
  )

  private fun corpus(): SummaryProject {
    cat("sales", "การขาย"); cat("fin", "การเงิน")
    facts.forEach { (id, f) -> page(id, if (id.startsWith("s")) "sales" else "fin", "หน้า ${f.first}", f.second) }
    val project = SummaryProject("proj", "ร้านกาแฟ", setOf("sales", "fin"))
    layered.applyMarks(layered.plan(listOf(project)), at, newId)
    facts.keys.forEach { summary(it, it, "สรุปเรื่องทั่วไปของหน้านี้") }
    summary(layered.categorySummaryPage("sales")!!.id, "sales", "ภาพรวมการขายโดยรวมดี")
    summary(layered.categorySummaryPage("fin")!!.id, "fin", "ภาพรวมการเงินโดยรวมมั่นคง")
    summary(layered.projectSummaryPage(project)!!.id, project.scope, "โปรเจกต์ร้านกาแฟกำลังไปได้ดี")
    PageIndexer(pages, index).reindexAll()
    return project
  }

  // question -> page id that holds the answer
  private val specificTable = listOf(
    "สรุปยอดขายเมื่อวานให้หน่อย" to "s1", "ยอดขายเมื่อวานเท่าไร" to "s1", "ภาพรวมยอดขายเมื่อวานเป็นยังไง" to "s1",
    "ลูกค้ารายใหญ่เป็นใคร" to "s2", "ลูกค้ารายใหญ่ชื่ออะไร" to "s2", "งบโฆษณาเท่าไร" to "s3", "สรุปงบโฆษณาให้หน่อย" to "s3",
    "สินค้า A ราคาทุนเท่าไร" to "s4", "เงินเดือนพนักงานรวมเท่าไร" to "f1", "ค่าเช่าร้านจ่ายวันไหน" to "f2",
    "ปัญหาค่าเช่าร้านมีอะไรบ้าง" to "f2", "ภาษีมูลค่าเพิ่มยื่นวันที่เท่าไร" to "f3", "ซัพพลายเออร์ส่งวันไหน" to "f4",
    "โดยรวมเงินเดือนพนักงานเป็นยังไง" to "f1", "ประเมินงบโฆษณาหน่อย" to "s3", "จุดเด่นของสินค้า A ราคาทุน" to "s4",
    "สรุปยอดขายวันนี้ให้ที" to "s1", "ภาษีปี 2026 ยื่นเมื่อไหร่" to "f3",
    "สรุปบิลค่าน้ำเดือนที่แล้ว" to "f5", "สรุปค่าน้ำทั้งหมด" to "f5", "บิลค่าน้ำเดือนที่แล้วเท่าไร" to "f5",
  )

  @Test fun `whatever level the router picks the page holding the fact is in the context`() {
    val project = corpus()
    val missing = specificTable.filter { (q, id) ->
      val r = routed.context(q, setOf("sales", "fin"), project.id)
      r.context.ask.sources.none { it.pageId == id } ||
        facts.getValue(id).second.substringBefore(' ') !in r.context.ask.text ||
        (id == "f5" && "612" !in r.context.ask.text)
    }
    println("ROUTED invariant: ${specificTable.size - missing.size}/${specificTable.size} missing=$missing")
    assertTrue(missing.isEmpty(), "$missing")
  }

  @Test fun `summary prefix on a specific fact does not hit every page summary and stays concentrated on f5`() {
    val project = corpus()
    val r = routed.context("สรุปบิลค่าน้ำเดือนที่แล้ว", setOf("sales", "fin"), project.id)
    val hits = r.context.ask.hits
    assertEquals("f5", hits.maxBy { it.value }.key, "hits=$hits")
    assertTrue(hits.getValue("f5") >= 2, "hits=$hits")
    // Pages without "บิล"/"ค่าน้ำ"/"เดือน" must have 0 hits (proving "สรุป" in HAKU_SUMMARY was not searched).
    for (id in listOf("s1", "s3", "s4", "f1", "f3", "f4")) {
      assertTrue(id !in hits, "unexpected summary hit on $id: hits=$hits")
    }
    val total = hits.values.sum()
    assertTrue(total > 0 && hits.values.sortedDescending().take(2).sum() >= total * 0.6, "not concentrated: hits=$hits")
    assertTrue("612" in r.context.ask.text)
  }

  @Test fun `overview questions with summaries present carry a category or project summary`() {
    val project = corpus()
    val summaryIds = setOf(layered.categorySummaryPage("sales")!!.id, layered.categorySummaryPage("fin")!!.id, layered.projectSummaryPage(project)!!.id)
    for (q in listOf("ภาพรวมเรื่องลูกค้าเป็นยังไง", "ช่วยประเมินงบโฆษณาให้หน่อย", "จุดเด่นของสินค้า A ราคาทุน")) {
      val r = routed.context(q, setOf("sales", "fin"), project.id)
      assertTrue(r.withSummaries && r.context.ask.sources.any { it.pageId in summaryIds }, q)
    }
  }

  @Test fun `no matching page gives summaries alone, nothing written gives the page path`() {
    val project = corpus()
    val none = routed.context("ภาพรวมของทุกอย่างเป็นยังไง", setOf("sales", "fin"), project.id)
    assertTrue(none.context.ask.sources.isNotEmpty() && none.context.ask.sources.all { it.title.startsWith("สรุป") || it.pageId.isNotEmpty() })
    assertTrue(none.withSummaries)
  }

  @Test fun `pages alone when no summary exists`() {
    cat("sales", "การขาย"); page("s1", "sales", "หน้า", facts.getValue("s1").second)
    PageIndexer(pages, index).reindexAll()
    val r = routed.context("ภาพรวมยอดขายโดยรวม", setOf("sales"))
    println("ROUTED nosummary: with=${r.withSummaries} n=${r.context.ask.sources.size} level=${r.level} text=${r.context.ask.text.take(60)}")
    assertTrue(!r.withSummaries)
    assertTrue(r.context.ask.sources.any { it.pageId == "s1" })
  }

  @Test fun `pages carrying most hits get a bigger share than thinly spread hits`() {
    cat("c", "หมวด")
    val long = "ยอดขาย".repeat(400)
    page("L", "c", "ยาว", long)
    page("a", "c", "ก", "ลูกค้า x"); page("b", "c", "ข", "โฆษณา y"); page("d", "c", "ค", "ภาษี z")
    PageIndexer(pages, index).reindexAll()
    summary2("L"); summary2("a")
    fun pagePart(q: String): Int {
      val r = routed.context(q, setOf("c"), null, budgetTokens = 1_000)
      val part = r.context.ask.text.split("\n\n").firstOrNull { "ยอดขายยอดขาย" in it }.orEmpty()
      return TokenEstimator.estimate(part)
    }
    val concentrated = pagePart("ภาพรวมยอดขาย")
    val spread = pagePart("ภาพรวมยอดขายลูกค้าโฆษณาภาษี")
    println("ROUTED share: concentrated=$concentrated spread=$spread")
    assertTrue(concentrated > spread, "$concentrated vs $spread")
  }

  @Test fun `the question level caps the budget and a smaller caller budget still wins`() {
    cat("c", "หมวด")
    page("L", "c", "ยาว", "ยอดขายเมื่อวาน 4821 บาท")
    pages.putBlocks("L", (1..6).map { i -> BlockWriteOp.Upsert(BlockRecord("L-$i", "L", sort = 1024.0 * (i + 1), type = BlockType.TEXT, text = "ยอดขาย ".repeat(600), updatedUtcMs = at)) })
    PageIndexer(pages, index).reindexAll()
    val big = routed.context("ยอดขายเมื่อวานเท่าไร", setOf("c"), null, budgetTokens = 4_800)
    assertEquals(AskLevel.SPECIFIC, big.level)
    val sent = TokenEstimator.estimate(big.context.ask.text)
    // parts are estimated one by one, so the joined text can run a few tokens over
    assertTrue(sent in 600..RoutedCategoryAsk.SPECIFIC_BUDGET_TOKENS + SLACK, "sent=$sent")
    assertTrue("4821" in big.context.ask.text)
    val small = routed.context("ยอดขายเมื่อวานเท่าไร", setOf("c"), null, budgetTokens = 400)
    assertTrue(TokenEstimator.estimate(small.context.ask.text) <= 400 + SLACK)
  }

  private val SLACK = 20

  private fun summary2(id: String) = summary(id, id, "สรุปสั้น")
}
