package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.VectorStore
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.AttachmentStore
import com.bbpillow.haku.page.attachment.PlainTextExtractor
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.chunk.ChunkVectorRecord
import com.bbpillow.haku.page.chunk.PageChunkStore
import com.bbpillow.haku.page.summary.LayeredSummaries
import com.bbpillow.haku.page.summary.SummaryBlocks
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummaryProject
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.task.TaskStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class CategoryAskChunkTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val words = setOf(
    "รหัส", "ตู้เซฟ", "ห้อง", "เก็บ", "ลับ", "นิรภัย", "กาแฟ", "ยอดขาย", "ลูกค้า", "โฆษณา", "ภาษี",
    "ปัญหา", "ภาพรวม", "ราคา", "ทุน", "สินค้า", "ร้าน", "คู่มือ", "เอกสาร", "มาตรฐาน", "การทำงาน",
    "สลัด", "ผัก", "คั่วเข้ม", "เปิด", "ขาย", "ทุกวัน", "เมนู", "บันทึก", "สั้น", "ยาว", "ข้อมูล", "ทั่วไป",
    "สูตร", "ลาเต้เย็น", "เครื่องดื่ม", "ประจำวัน", "หัวข้อ", "บัญชี", "สำรอง", "ขั้นตอน",
    "ผู้รับ", "กำหนด", "สถานะ", "รอตอบ", "น้องบี", "ส่ง", "รายงาน",
    "เกณฑ์", "ผ่าน", "เกณฑ์ผ่าน", "ดัชนี", "ค้นคำ", "ค้น", "คำ", "แผน", "โปรเจกต์", "รายละเอียด", "แม่นยำ", "ฝัง", "เวกเตอร์",
  )
  private val pipeline = TextPipeline(DictionarySegmenter(words))
  private val index = SearchIndexStore(db, pipeline)
  private val vectors = VectorStore(db)
  private var attSeq = 0
  private val attStore = AttachmentStore(FakeFileSystem(), "/att".toPath(), { "att-${++attSeq}" }, PlainTextExtractor)
  private val pages = PageStore(db, attStore)
  private val tasks = TaskStore(db)
  private val chunkStore = PageChunkStore(db, pipeline)
  private val indexer = PageIndexer(pages, index, vectors, chunkStore, tasks = tasks, tzOffsetMinutes = 7 * 60)
  private val ask = CategoryAsk(pages, index, pipeline, tasks = tasks, chunks = chunkStore)
  private val layered = LayeredSummaries(pages)
  private val overview = OverviewAsk(pages, layered)
  private val routed = RoutedCategoryAsk(ask, overview)
  private val at = 1_790_121_600_000L
  private var ids = 0
  private val newId: () -> String = { "n${++ids}" }

  @AfterTest fun close() = db.close()

  private fun cat(id: String, name: String, parent: String? = null) =
    pages.putCategory(CategoryRecord(id, parentId = parent, name = name, sort = 1024.0, createdUtcMs = at))

  private fun note(id: String, catId: String, title: String, body: String, external: Boolean = false, updated: Long = at) {
    pages.putPage(PageRecord(id, PageKind.NOTE, catId, title, aiExternal = external, createdUtcMs = at, updatedUtcMs = updated))
    pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("$id-b", id, sort = 1024.0, type = BlockType.TEXT, text = body, updatedUtcMs = updated))))
  }

  private fun attachText(pageId: String, fileName: String, content: String, mime: String = "text/plain") {
    val saved = assertIs<SaveResult.Saved>(attStore.save(pageId, fileName, mime, content.encodeToByteArray()))
    val meta = AttachmentMeta(saved.attachmentId, fileName, mime, content.length.toLong())
    val existing = pages.blocks(pageId)
    val nextSort = (existing.maxOfOrNull { it.sort } ?: 0.0) + 1024.0
    pages.putBlocks(
      pageId,
      listOf(BlockWriteOp.Upsert(BlockRecord("$pageId-${saved.attachmentId}", pageId, sort = nextSort, type = BlockType.FILE, text = fileName, props = meta.encode(), updatedUtcMs = at))),
    )
  }

  private fun summary(pageId: String, scope: String, text: String) {
    val b = SummaryBlocks.summaryBlock(pages.blocks(pageId))
    val meta = SummaryMeta(scope, SummaryWriter.E2B, SummaryStatus.FRESH, text, b?.let { SummaryMeta.decode(it.props)?.sources }.orEmpty())
    pages.putBlocks(pageId, listOf(BlockWriteOp.Upsert(BlockRecord(b?.id ?: "$pageId-s", pageId, sort = 10.0, type = BlockType.HAKU_SUMMARY, text = text, props = meta.encode(), updatedUtcMs = at))))
  }

  @Test fun long150kAttachmentFactAt120kIsRetrievedCitedAndFitsE2bBudget() {
    cat("ops", "ปฏิบัติการ")
    note("p-manual", "ops", "คู่มือสาขา", "ข้อมูลทั่วไปประจำร้าน")

    // >120k chars of filler before the target fact, plus >30k chars after -> >150k chars (~100 pages)
    val line = "มาตรฐานการทำงานประจำวันในสำนักงานใหญ่และสาขาย่อยตามระเบียบทั่วไป.\n"
    val prefix = line.repeat(1_850) // 66 * 1_850 = 122,100 chars
    val fact = "รหัสตู้เซฟ ห้องเก็บเอกสาร คือ 849271\n"
    val suffix = line.repeat(500) // ~33,500 chars
    val fullDoc = prefix + fact + suffix
    assertTrue(prefix.length >= 120_000, "prefix len=${prefix.length}")
    assertTrue(fullDoc.length >= 150_000, "doc len=${fullDoc.length}")
    attachText("p-manual", "handbook.txt", fullDoc)

    indexer.reindex("p-manual")
    val storedChunks = chunkStore.chunksForPage("p-manual").filter { it.attachmentId != null }
    assertTrue(storedChunks.size > 150, "expected >150 chunks, got ${storedChunks.size}")

    val budget = 1_228
    val ctx = ask.context(setOf("ops"), "รหัสตู้เซฟ ห้องเก็บเอกสาร", budgetTokens = budget)
    assertTrue("849271" in ctx.text, "fact at ~120k chars must be retrieved")
    assertTrue(TokenEstimator.estimate(ctx.text) <= budget, "over budget: ${TokenEstimator.estimate(ctx.text)}")

    val prompt = CategoryAsk.prompt(ctx, "รหัสตู้เซฟคืออะไร")
    assertTrue("849271" in prompt)
    assertTrue(TokenEstimator.estimate(prompt) <= budget + 200, "full prompt over E2B budget: ${TokenEstimator.estimate(prompt)}")

    val source = ctx.sources.first { it.attachmentName == "handbook.txt" }
    val k = source.chunkOrdinal!! + 1
    val n = source.totalChunks!!
    assertTrue(k > 150 && n > 150, "expected deep chunk position, got $k/$n")
    val expectedChunkTag = "ไฟล์ handbook.txt · ช่วงที่ $k/$n"
    assertTrue(expectedChunkTag in ctx.text, "prompt header missing '$expectedChunkTag' in: ${ctx.text.take(120)}")
    assertTrue(expectedChunkTag in prompt)

    val cites = CategoryAsk.citations("รหัสคือ 849271 [${source.n}]", ctx)
    assertEquals(1, cites.size)
    assertTrue(expectedChunkTag in cites.single().text, "citation text was: ${cites.single().text}")
    assertEquals(MemoryLevel.PAGE, cites.single().source.level)
    assertEquals("p-manual", cites.single().source.group)
  }

  @Test fun attachmentHitExpandsToPrevAndNextNeighboursWithoutDuplicateOverlapAndKeepsMatchedCitation() {
    cat("ops", "ปฏิบัติการ")
    note("p-guide", "ops", "คู่มือสาขา", "เอกสารอ้างอิงทั่วไป")

    val pad = " มาตรฐานการทำงานประจำวันในสำนักงานใหญ่และสาขาย่อยตามระเบียบทั่วไป"
    val lines = (0 until 45).map { i ->
      val tag = "LINE_${i.toString().padStart(3, '0')}"
      when (i) {
        10 -> "$tag ขั้นตอนเตรียมการก่อนเปิดร้านประจำสาขาย่อยทุกเช้าตามระเบียบทั่วไปของร้าน."
        17 -> "$tag รหัสตู้เซฟ ห้องเก็บเอกสาร คือ 778899 เก็บไว้ในสมุดบันทึกประจำสาขาย่อย."
        24 -> "$tag ตู้เซฟสำรองและขั้นตอนปิดร้านประจำวันของพนักงานสาขาย่อยตามระเบียบทั่วไป."
        else -> "$tag$pad."
      }
    }
    attachText("p-guide", "guide.txt", lines.joinToString("\n"))
    indexer.reindex("p-guide")

    val attChunks = chunkStore.chunksForPage("p-guide").filter { it.attachmentId != null }
    val kIdx = attChunks.indexOfFirst { "778899" in it.text }
    assertTrue(kIdx in 1 until attChunks.lastIndex, "expected middle chunk, got $kIdx/${attChunks.size}")
    val prevChunk = attChunks[kIdx - 1]
    val matchedChunk = attChunks[kIdx]
    val nextChunk = attChunks[kIdx + 1]
    assertTrue(matchedChunk.charStart < prevChunk.charEnd, "expected overlap between k-1 and k")
    assertTrue(nextChunk.charStart < matchedChunk.charEnd, "expected overlap between k and k+1")
    assertFalse("LINE_010" in matchedChunk.text, "LINE_010 should live in k-1 only")
    assertFalse("LINE_024" in matchedChunk.text, "LINE_024 should live in k+1 only")

    val ctx = ask.context(setOf("ops"), "รหัสตู้เซฟ", budgetTokens = 2_400)
    assertTrue("778899" in ctx.text)
    assertTrue("LINE_010" in ctx.text, "k-1 context must be included")
    assertTrue("LINE_024" in ctx.text, "k+1 context must be included")

    val prevOverlap = matchedChunk.text.substring(0, prevChunk.charEnd - matchedChunk.charStart)
    val nextOverlap = nextChunk.text.substring(0, matchedChunk.charEnd - nextChunk.charStart)
    assertTrue(prevOverlap.isNotBlank() && nextOverlap.isNotBlank())
    assertEquals(1, ctx.text.split(prevOverlap).size - 1, "overlap between k-1 and k must appear once")
    assertEquals(1, ctx.text.split(nextOverlap).size - 1, "overlap between k and k+1 must appear once")

    // Both k and k+1 matched FTS ("รหัสตู้เซฟ" vs "ตู้เซฟ"), yet only one source anchored on k is emitted
    val attSources = ctx.sources.filter { it.attachmentName == "guide.txt" }
    assertEquals(1, attSources.size)
    val src = attSources.single()
    assertEquals(kIdx, src.chunkOrdinal)
    assertEquals(attChunks.size, src.totalChunks)
    val expectedTag = "ไฟล์ guide.txt · ช่วงที่ ${kIdx + 1}/${attChunks.size}"
    assertTrue(expectedTag in ctx.text)
    val cites = CategoryAsk.citations("รหัส 778899 [${src.n}]", ctx)
    assertTrue(expectedTag in cites.single().text)
  }

  @Test fun pageBodyHitExpandsToWholeHeadingSectionOnly() {
    cat("sec", "คู่มือ")
    pages.putPage(PageRecord("p-sec", PageKind.NOTE, "sec", "คู่มือสาขา", createdUtcMs = at, updatedUtcMs = at))
    val fillerA = "มาตรฐานการทำงานประจำวันทั่วไป. ".repeat(16) // ~512 chars
    val fillerB = "เอกสารทั่วไปประจำสาขาย่อย. ".repeat(18) // ~504 chars
    pages.putBlocks(
      "p-sec",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "p-sec", sort = 100.0, type = BlockType.H1, text = "หัวข้อที่หนึ่ง ข้อมูลกาแฟ", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b2", "p-sec", sort = 200.0, type = BlockType.TEXT, text = "กาแฟคั่วเข้ม รสชาติดี $fillerA", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b3", "p-sec", sort = 300.0, type = BlockType.TEXT, text = "SEC1_TAIL_MARKER $fillerB", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b4", "p-sec", sort = 400.0, type = BlockType.H1, text = "หัวข้อที่สอง บัญชีภาษี", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b5", "p-sec", sort = 500.0, type = BlockType.TEXT, text = "SEC2_EXCLUDED_MARKER", updatedUtcMs = at)),
      ),
    )
    indexer.reindex("p-sec")

    val bodyChunks = chunkStore.chunksForPage("p-sec").filter { it.attachmentId == null }
    val sec1Chunks = bodyChunks.filter { it.sectionKey == "b1" }
    assertTrue(sec1Chunks.size >= 2, "expected section 1 to span >= 2 chunks, got ${sec1Chunks.size}")
    assertTrue(bodyChunks.any { it.sectionKey == "b4" })

    val ctx = ask.context(setOf("sec"), "กาแฟคั่วเข้ม")
    assertTrue("กาแฟคั่วเข้ม" in ctx.text)
    assertTrue("SEC1_TAIL_MARKER" in ctx.text, "entire heading section 1 must be included")
    assertFalse("SEC2_EXCLUDED_MARKER" in ctx.text, "section 2 must be excluded")
    assertFalse("หัวข้อที่สอง" in ctx.text)

    val src = ctx.sources.single()
    assertNull(src.attachmentName)
    val expectedTag = "ช่วงที่ ${src.chunkOrdinal!! + 1}/${src.totalChunks}"
    assertTrue("คู่มือสาขา ($expectedTag)" in ctx.text)
    assertFalse("ไฟล์" in ctx.text)
  }

  @Test fun memoryBudgetIsRelevanceCeilingNeverPadded() {
    cat("pad", "บันทึก")
    note("p0", "pad", "สูตรร้าน", "สูตรลาเต้เย็น ชงด้วยเมล็ดคั่วเข้ม")
    val filler = "บันทึกประจำวันทั่วไปในร้านค้า. ".repeat(8)
    for (i in 1..9) {
      note("p$i", "pad", "บันทึก $i", filler, updated = at + i)
    }
    indexer.reindexAll()

    val matched = ask.context(setOf("pad"), "สูตรลาเต้เย็น", budgetTokens = 4_800)
    assertEquals(10, matched.pageCount)
    assertEquals(listOf("p0"), matched.sources.map { it.pageId })
    assertFalse("บันทึก 1" in matched.text)

    val unmatched = ask.context(setOf("pad"), "คำที่ไม่มีเลยในหมวด", budgetTokens = 4_800)
    assertEquals(10, unmatched.pageCount)
    assertTrue(unmatched.sources.isEmpty())
    assertEquals("", unmatched.text)
    assertTrue(unmatched.hits.isEmpty())
  }

  @Test fun toExternalExcludesLockedPageChunksAndNeverExpandsLockedSections() {
    cat("sec", "ความลับ")
    pages.putPage(PageRecord("p-locked", PageKind.NOTE, "sec", "ตู้เซฟลับ", aiExternal = false, createdUtcMs = at, updatedUtcMs = at))
    val lockedFiller = "มาตรฐานการทำงานประจำวันทั่วไป. ".repeat(18)
    pages.putBlocks(
      "p-locked",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("l-h1", "p-locked", sort = 100.0, type = BlockType.H1, text = "รหัสลับห้องนิรภัย", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("l-b1", "p-locked", sort = 200.0, type = BlockType.TEXT, text = "รหัสลับห้องนิรภัย 556677 $lockedFiller", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("l-b2", "p-locked", sort = 300.0, type = BlockType.TEXT, text = "LOCKED_NEIGHBOUR_SECRET $lockedFiller", updatedUtcMs = at)),
      ),
    )
    note("p-open", "sec", "ข้อมูลร้าน", "กาแฟคั่วเข้มเปิดขายทุกวัน", external = true)
    indexer.reindexAll()

    val lockedChunks = chunkStore.chunksForPage("p-locked")
    assertTrue(lockedChunks.size >= 2)
    val openChunk = chunkStore.chunksForPage("p-open").single()
    val qVec = floatArrayOf(1f, 0f)
    chunkStore.upsertVectors(
      lockedChunks.map { ChunkVectorRecord(it.id, "p-locked", "m1", floatArrayOf(1f, 0f)) } +
        ChunkVectorRecord(openChunk.id, "p-open", "m1", floatArrayOf(0.85f, 0.5267827f)),
    )

    val extCtx = ask.context(
      categoryIds = setOf("sec"),
      question = "รหัสลับห้องนิรภัย",
      toExternal = true,
      queryVector = qVec,
      embedModel = "m1",
    )
    assertEquals(listOf("p-open"), extCtx.sources.map { it.pageId })
    assertFalse("556677" in extCtx.text)
    assertFalse("LOCKED_NEIGHBOUR_SECRET" in extCtx.text)
    assertFalse("ตู้เซฟลับ" in extCtx.text)
    assertFalse("p-locked" in extCtx.hits)

    // When only a locked page exists in scope, toExternal returns empty context
    cat("only-locked", "ลับล้วน")
    note("p-only", "only-locked", "เอกสารลับ", "รหัสลับห้องนิรภัย 998877", external = false)
    indexer.reindex("p-only")
    val onlyLockedChunk = chunkStore.chunksForPage("p-only").single()
    chunkStore.upsertVectors(listOf(ChunkVectorRecord(onlyLockedChunk.id, "p-only", "m1", floatArrayOf(1f, 0f))))

    val blocked = ask.context(setOf("only-locked"), "รหัสลับห้องนิรภัย", toExternal = true, queryVector = qVec, embedModel = "m1")
    assertEquals(0, blocked.pageCount)
    assertTrue(blocked.sources.isEmpty())
    assertEquals("", blocked.text)

    // Live lock toggle without reindex still blocks external export (fail-closed via PageContextSource.mayLeave)
    pages.putPage(pages.page("p-open")!!.copy(aiExternal = false, updatedUtcMs = at + 1_000L))
    val afterLock = ask.context(setOf("sec"), "กาแฟ", toExternal = true, queryVector = qVec, embedModel = "m1")
    assertTrue(afterLock.sources.isEmpty())
    assertEquals("", afterLock.text)
  }

  @Test fun routedCategoryAskWithChunkHitsAndSemanticFallbackRespectsBudgetShare() {
    cat("biz", "ธุรกิจ")
    val filler = "เอกสารมาตรฐานร้านค้าทั่วไป. ".repeat(35)
    note("p1", "biz", "หน้ายอดขาย", "ยอดขายเดือนนี้ 4821 บาท\n$filler")
    note("p2", "biz", "หน้าลูกค้า", "ลูกค้าประจำร้านกาแฟ 300 คน\n$filler")
    note("p3", "biz", "หน้าโฆษณา", "โฆษณาออนไลน์งบ 7500 บาท\n$filler")
    note("p4", "biz", "หน้าภาษี", "ภาษีมูลค่าเพิ่ม 1500 บาท\n$filler")

    val project = SummaryProject("proj", "ร้านกาแฟ", setOf("biz"))
    layered.applyMarks(layered.plan(listOf(project)), at, newId)
    listOf("p1", "p2", "p3", "p4").forEach { summary(it, it, "สรุปหน้า $it สั้น") }
    summary(layered.categorySummaryPage("biz")!!.id, "biz", "ภาพรวมธุรกิจร้านกาแฟเติบโตต่อเนื่อง")
    summary(layered.projectSummaryPage(project)!!.id, project.scope, "โปรเจกต์ร้านกาแฟโดยรวมมั่นคง")
    indexer.reindexAll()

    // OVERVIEW question hitting all 4 pages evenly -> OVERVIEW_SHARE (0.3) of 1000 = 300 tokens for chunks
    val overviewRes = routed.context("ภาพรวมยอดขายลูกค้าโฆษณาภาษี", setOf("biz"), project.id, budgetTokens = 1_000)
    assertEquals(AskLevel.OVERVIEW, overviewRes.level)
    assertTrue(overviewRes.withSummaries)
    assertTrue(overviewRes.context.ask.sources.any { it.chunkOrdinal != null })
    assertTrue(overviewRes.context.ask.sources.any { it.chunkOrdinal == null })
    val overviewChunkText = overviewRes.context.ask.text.substringBefore("[${overviewRes.context.ask.sources.first { it.chunkOrdinal == null }.n}]")
    assertTrue(TokenEstimator.estimate(overviewChunkText) <= 300 + 20, "overview chunk share exceeded 30%: ${TokenEstimator.estimate(overviewChunkText)}")
    assertTrue(TokenEstimator.estimate(overviewRes.context.ask.text) <= 1_000 + 20)

    // MIXED question hitting p1 -> MIXED_SHARE (0.6) of 1000 = 600 tokens for chunks
    val mixedRes = routed.context("ปัญหายอดขายบ้าง", setOf("biz"), project.id, budgetTokens = 1_000)
    assertEquals(AskLevel.MIXED, mixedRes.level)
    assertTrue(mixedRes.withSummaries)
    assertTrue(mixedRes.context.ask.sources.any { it.pageId == "p1" && it.chunkOrdinal != null })
    assertTrue(mixedRes.context.ask.sources.any { it.chunkOrdinal == null })
    assertTrue("4821" in mixedRes.context.ask.text)
    assertTrue(TokenEstimator.estimate(mixedRes.context.ask.text) <= 1_000 + 20)

    // Semantic-only match (0 FTS hits) populates pageHits and is NOT dropped by RoutedCategoryAsk
    val p1FirstChunk = chunkStore.chunksForPage("p1").first()
    val qVec = floatArrayOf(1f, 0f)
    chunkStore.upsertVectors(listOf(ChunkVectorRecord(p1FirstChunk.id, "p1", "m1", floatArrayOf(0.9f, 0.4358899f))))
    val semanticRes = routed.context(
      question = "ภาพรวมเครื่องดื่ม",
      categoryIds = setOf("biz"),
      projectId = project.id,
      budgetTokens = 1_000,
      queryVector = qVec,
      embedModel = "m1",
    )
    assertEquals(AskLevel.OVERVIEW, semanticRes.level)
    assertTrue(semanticRes.withSummaries)
    assertEquals(1, semanticRes.context.ask.hits["p1"])
    assertTrue(semanticRes.context.ask.sources.any { it.pageId == "p1" && it.chunkOrdinal != null })
    assertTrue(semanticRes.context.ask.sources.any { it.chunkOrdinal == null })
    assertTrue("4821" in semanticRes.context.ask.text)
  }

  @Test fun legacyPagesWithNoChunkRowsFallBackCleanlyToHakuBlocksAskContext() {
    cat("legacy", "เก่า")
    note("p-legacy", "legacy", "หน้าเก่า", "ราคาทุนสินค้า A 120 บาท")
    // Legacy indexer WITHOUT chunkStore: page_chunks remains empty
    PageIndexer(pages, index).reindexAll()
    assertEquals(0, chunkStore.count())

    val ctx = ask.context(setOf("legacy"), "ราคาทุนสินค้า")
    assertEquals(listOf("p-legacy"), ctx.sources.map { it.pageId })
    val src = ctx.sources.single()
    assertNull(src.attachmentName)
    assertNull(src.chunkOrdinal)
    assertNull(src.totalChunks)
    assertTrue("120" in ctx.text)

    val cites = CategoryAsk.citations("ทุน 120 บาท [1]", ctx)
    assertEquals(listOf("หน้าเก่า"), cites.map { it.text })
  }

  @Test fun linkedTodoInChunkedPageIsSearchableByAssigneeAndIncludesTaskFactsInContext() {
    cat("work", "งาน")
    val dueMs = at + 2 * 86_400_000L
    val task = TaskRecord(
      id = "t-ask-1",
      title = "ส่งรายงานประจำวัน",
      dueUtcMs = dueMs,
      important = false,
      createdUtcMs = at,
      status = TaskStatus.WAITING_REPLY,
      hasDueTime = false,
      assigneeName = "น้องบี",
    )
    tasks.put(task)
    pages.putPage(PageRecord("p-task", PageKind.NOTE, "work", "รายการงานทีม", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks(
      "p-task",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord("b-todo", "p-task", sort = 1024.0, type = BlockType.TODO, text = "ส่งรายงานประจำวัน", taskId = task.id, updatedUtcMs = at),
        ),
      ),
    )
    indexer.reindex("p-task")

    val ctx = ask.context(setOf("work"), "ผู้รับ น้องบี")
    assertEquals(listOf("p-task"), ctx.sources.map { it.pageId })
    assertTrue("ผู้รับ: น้องบี" in ctx.text, ctx.text)
    assertTrue("กำหนด: ${TaskPageBridge.dueLabel(task, 7 * 60)}" in ctx.text, ctx.text)
    assertTrue("สถานะ: รอตอบ" in ctx.text, ctx.text)
  }

  @Test fun long140kMarkdownPlanSplitsByHeadingsExpandsMatchedSectionWithoutBleedingAndCitesFile() {
    cat("plan", "แผนงาน")
    note("p-plan", "plan", "แผนพัฒนา", "เอกสารแผนโปรเจกต์หลัก")

    val fillerLine = "ข้อมูลมาตรฐานการทำงานประจำวันในสำนักงานใหญ่และสาขาย่อยทั่วไป.\n"
    val fillerBody = fillerLine.repeat(12) // ~816 chars per section
    val prefix = (1..170).joinToString("\n\n") { i -> "## P0.$i หัวข้อทั่วไป\n$fillerBody" }
    val p14Body = buildString {
      appendLine("## P1.4 ดัชนีค้นคำ")
      appendLine("P1.4_HEAD")
      append("การค้นคำภาษาไทยในดัชนีเอกสารแนบตามมาตรฐานงาน.\n".repeat(42))
      appendLine("เกณฑ์ผ่าน: ค้นคำภาษาไทยได้แม่นยำร้อยละร้อย P1.4_MID")
      appendLine("P1.4_TAIL")
    }
    val suffix = buildString {
      appendLine("## P1.5 ฝังเวกเตอร์")
      appendLine("P1.5_EXCLUDED_MARKER")
      appendLine(fillerBody)
      for (i in 1..15) {
        appendLine("## P2.$i หัวข้อถัดไป")
        appendLine(fillerBody)
      }
    }
    val mdDoc = "$prefix\n\n$p14Body\n\n$suffix"
    assertTrue(mdDoc.length >= 140_000, "expected >=140k chars, got ${mdDoc.length}")

    attachText("p-plan", "plan.md", mdDoc, mime = "text/markdown")
    indexer.reindex("p-plan")

    val attChunks = chunkStore.chunksForPage("p-plan").filter { it.attachmentId != null }
    // the middle chunks of the section carry no marker: count the section by its key
    val p14Key = attChunks.first { "P1.4_HEAD" in it.text }.sectionKey
    val p14Chunks = attChunks.filter { it.sectionKey == p14Key }
    assertTrue(p14Chunks.size >= 3, "expected multi-chunk P1.4 section, got ${p14Chunks.size}")
    assertTrue(p14Chunks.any { "P1.4_MID" in it.text } && p14Chunks.any { "P1.4_TAIL" in it.text }, "head, mid and tail must share one section")

    val ctx = ask.context(setOf("plan"), "เกณฑ์ผ่านของ P1.4 ดัชนีค้นคำ", budgetTokens = 1_228)
    assertTrue("P1.4_HEAD" in ctx.text, "full P1.4 heading section start missing")
    assertTrue("เกณฑ์ผ่าน" in ctx.text, "matched body missing")
    assertTrue("P1.4_TAIL" in ctx.text, "full P1.4 heading section tail missing")
    assertFalse("P1.5_EXCLUDED_MARKER" in ctx.text, "must not bleed into ## P1.5")
    assertFalse("P1.5" in ctx.text, "must not include ## P1.5")

    val source = ctx.sources.single { it.attachmentName == "plan.md" }
    val k = source.chunkOrdinal!! + 1
    val n = source.totalChunks!!
    val expectedTag = "ไฟล์ plan.md · ช่วงที่ $k/$n"
    assertTrue(expectedTag in ctx.text, "missing '$expectedTag' in: ${ctx.text.take(120)}")

    val cites = CategoryAsk.citations("เกณฑ์ผ่านคือค้นคำแม่นยำ [${source.n}]", ctx)
    assertEquals(1, cites.size)
    assertTrue(expectedTag in cites.single().text, cites.single().text)
  }
}
