package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.AttachmentStore
import com.bbpillow.haku.page.attachment.PlainTextExtractor
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.chunk.PageChunkStore
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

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

  @Test fun allPagesScopeIncludesPagesWithNoCategory() {
    business()
    page("p-loose", null, "รับจากคอม", "งบประชุม 700 บาท")
    reindex()
    val ctx = ask.context(setOf(CategoryAsk.ALL_PAGES), "งบประชุมเท่าไร")
    assertEquals("p-loose", ctx.sources.first().pageId)
    assertEquals(CategoryAsk.ALL_PAGES_LABEL, ctx.scopeLabel)
  }

  @Test fun notesFirstOnlyWhenTheQuestionNamesTheNotes() {
    business()
    reindex()
    assertTrue(ask.notesFirst("ในโน้ตของฉันเขียนอะไรไว้"), "names notes")
    assertTrue(ask.notesFirst("ฉันจดรหัสตู้ไว้ว่าอะไร"), "จด…ไว้")
    assertTrue(ask.notesFirst("ฉันจดราคา Haku Plus ไว้ว่าเท่าไร"), "จด … ไว้ across spaces (Fold5 18 Dec)")
    assertFalse(ask.notesFirst("ราคาทุนสินค้าเท่าไร"), "word overlap alone is not enough (Fold5 18 Dec)")
    assertFalse(ask.notesFirst("กรุงเทพอยู่ภาคไหน"))
    assertFalse(ask.notesFirst("เมื่อวานราคาทุนสินค้าเท่าไร"), "a day word stays with the diary")
    assertFalse(ask.notesFirst("@ai ราคาทุนสินค้าเท่าไร"), "an @ mention picks its own tool")
  }

  @Test fun notesFirstIsOffWithNoPages() {
    assertFalse(ask.notesFirst("ในโน้ตของฉันเขียนอะไรไว้"))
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
    // R1 fallback: non-empty answer with no [n] markers returns up to 3 ctx.sources in order
    val fallback = CategoryAsk.citations("ทุนสินค้า 120 บาท", ctx)
    assertEquals(listOf("p-cost", "p-ads"), fallback.map { it.source.group })
    assertEquals(listOf("[1]", "[2]"), fallback.map { it.label })
    // R2 F3: no-data answer without explicit [n] suppresses fallback citations
    assertTrue(CategoryAsk.citations("ไม่มีข้อมูลเรื่องนี้", ctx).isEmpty())
  }

  @Test fun noDataAnswersSuppressFallbackUnlessExplicitValidMarkerPresent() {
    business()
    reindex()
    val ctx = ask.context(setOf("biz"), "ราคาทุนสินค้า")
    assertTrue(ctx.sources.isNotEmpty())

    assertTrue(CategoryAsk.citations("ไม่มีข้อมูลเรื่องนี้ในหมวด ZZ-RAG", ctx).isEmpty())
    assertTrue(CategoryAsk.citations("  ยังไม่มีข้อมูล", ctx).isEmpty())

    val explicit = CategoryAsk.citations("ไม่มีข้อมูลเรื่องนี้ [1]", ctx)
    assertEquals(listOf("p-cost"), explicit.map { it.source.group })
    assertEquals(listOf("[1]"), explicit.map { it.label })
  }

  @Test fun fallbackCitationsCapAtThreeAndHandleInvalidEmptyAndSmallContexts() {
    val sources5 = (1..5).map { i -> AskSource(i, "p-$i", "หน้า $i", at + i) }
    val ctx5 = CategoryAskContext("ธุรกิจ", 5, sources5, sources5.joinToString("\n") { "[${it.n}] เนื้อหา ${it.n}" })

    // No markers -> first 3 in ctx.sources order
    val plain = CategoryAsk.citations("สรุปจากข้อมูลที่มีอยู่", ctx5)
    assertEquals(listOf("p-1", "p-2", "p-3"), plain.map { it.source.group })
    assertEquals(listOf("[1]", "[2]", "[3]"), plain.map { it.label })

    // Only invalid marker -> falls back to first 3
    val invalidOnly = CategoryAsk.citations("คำตอบ [99]", ctx5)
    assertEquals(listOf("p-1", "p-2", "p-3"), invalidOnly.map { it.source.group })

    // Valid marker + invalid marker -> keeps only valid cited sources
    val validAndInvalid = CategoryAsk.citations("อ้างอิง [4] และ [99] กับ [2] และ [4]", ctx5)
    assertEquals(listOf("p-4", "p-2"), validAndInvalid.map { it.source.group })

    // Fewer than 3 sources -> returns all in order
    val ctx2 = CategoryAskContext("ธุรกิจ", 2, sources5.take(2), "[1] a\n[2] b")
    assertEquals(listOf("p-1", "p-2"), CategoryAsk.citations("ไม่มีวงเล็บ", ctx2).map { it.source.group })

    // Empty sources -> emptyList()
    val emptyCtx = CategoryAskContext("ธุรกิจ", 0, emptyList(), "")
    assertTrue(CategoryAsk.citations("ไม่มีข้อมูล", emptyCtx).isEmpty())
  }

  @Test fun attachmentCitationsEncodeDeepLinkInBothCitedAndFallbackPathsAndRoundTripChatHistory() {
    cat("ops", "ปฏิบัติการ")
    pages.putPage(PageRecord("p-doc", PageKind.NOTE, "ops", "คู่มือ", createdUtcMs = at, updatedUtcMs = at))
    val attStore = AttachmentStore(FakeFileSystem(), "/att".toPath(), { "att-1" }, PlainTextExtractor)
    val content = "ข้อมูลทั่วไปก่อนหน้า\n".repeat(45) + "ราคาทุนสินค้า 884422 อยู่ในเอกสารแนบนี้\n" + "ภาคผนวกท้ายเล่ม\n".repeat(10)
    val saved = assertIs<SaveResult.Saved>(attStore.save("p-doc", "manual.txt", "text/plain", content.encodeToByteArray()))
    val meta = AttachmentMeta(saved.attachmentId, "manual.txt", "text/plain", content.length.toLong())
    pages.putBlocks(
      "p-doc",
      listOf(BlockWriteOp.Upsert(BlockRecord("b-file", "p-doc", sort = 1024.0, type = BlockType.FILE, text = "manual.txt", props = meta.encode(), updatedUtcMs = at))),
    )
    val chunkStore = PageChunkStore(db, pipeline)
    val pagesWithAtt = PageStore(db, attStore)
    PageIndexer(pagesWithAtt, index, chunks = chunkStore).reindex("p-doc")

    val chunkedAsk = CategoryAsk(pagesWithAtt, index, pipeline, chunks = chunkStore)
    val ctx = chunkedAsk.context(setOf("ops"), "ราคาทุนสินค้า")
    val attSrc = ctx.sources.first { it.attachmentId == "att-1" }
    assertTrue(attSrc.charStart != null && attSrc.charEnd != null && attSrc.chunkOrdinal != null)

    val expectedTarget = PageCitationTarget.Attachment(
      pageId = "p-doc",
      attachmentId = "att-1",
      charStart = attSrc.charStart!!,
      charEnd = attSrc.charEnd!!,
      chunkOrdinal = attSrc.chunkOrdinal!!,
    )

    val cited = CategoryAsk.citations("รหัสคือ 884422 [${attSrc.n}]", ctx)
    assertEquals(1, cited.size)
    assertEquals(MemoryLevel.PAGE, cited.single().source.level)
    assertEquals("p-doc", cited.single().source.group)
    assertTrue(cited.single().source.id.startsWith("att:att-1:"))
    assertEquals(expectedTarget, PageCitationRef.decode(cited.single().source))

    val fallback = CategoryAsk.citations("รหัสคือ 884422", ctx)
    assertTrue(fallback.isNotEmpty())
    assertEquals(expectedTarget, PageCitationRef.decode(fallback.first { it.source.group == "p-doc" }.source))

    // ChatHistoryStore SQLite round-trip preserves MemoryRef.id
    val history = ChatHistoryStore(db)
    history.append(
      sessionId = 1L,
      atMs = at,
      answer = ChatAnswerOutput(
        question = "รหัสตู้เซฟ",
        text = "รหัสคือ 884422 [${attSrc.n}]",
        citations = cited,
        source = ChatAnswerSource.MODEL,
      ),
    )
    val loaded = history.answers(1L).single()
    assertEquals(cited.single().source, loaded.citations.single().source)
    assertEquals(expectedTarget, PageCitationRef.decode(loaded.citations.single().source))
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

  @Test fun guardAnswerPassesFaithfulNumbersAndSuppressesInventedNumbersAndTimes() {
    val ctx = CategoryAskContext(
      scopeLabel = "ธุรกิจ",
      pageCount = 1,
      sources = listOf(AskSource(1, "p1", "ต้นทุน", at)),
      text = "[1] ต้นทุน\nราคาทุนสินค้า A 120 บาท เปิดร้าน 09:00 น.",
    )

    val ok = CategoryAsk.guardAnswer("ราคาทุน 120 บาท เปิดร้าน 09:00 น. [1]", "ราคาเท่าไร", ctx)
    assertTrue(ok.ok)
    assertEquals(emptyList(), ok.flaggedReasons)
    assertEquals("ราคาทุน 120 บาท เปิดร้าน 09:00 น. [1]", ok.text)

    val badNumber = CategoryAsk.guardAnswer("ราคาทุน 999 บาท [1]", "ราคาเท่าไร", ctx)
    assertFalse(badNumber.ok)
    assertEquals(listOf("invented-number"), badNumber.flaggedReasons)
    assertEquals(CategoryAsk.NUMBER_WARNING, badNumber.text)
    assertFalse("999" in badNumber.text)

    val badTime = CategoryAsk.guardAnswer("เปิดร้าน 14:30 น. [1]", "เปิดกี่โมง", ctx)
    assertFalse(badTime.ok)
    assertTrue("invented-time" in badTime.flaggedReasons)
    assertEquals(CategoryAsk.NUMBER_WARNING, badTime.text)
    assertFalse("14:30" in badTime.text)

    val markerOnly = CategoryAsk.guardAnswer("[1]", "ราคาเท่าไร", ctx)
    assertFalse(markerOnly.ok)
    assertEquals(listOf("marker-only"), markerOnly.flaggedReasons)
    assertEquals(CategoryAsk.MARKER_ONLY_FALLBACK, markerOnly.text)
  }
}
