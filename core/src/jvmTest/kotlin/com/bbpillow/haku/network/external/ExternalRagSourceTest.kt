package com.bbpillow.haku.network.external

import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.chunk.ChunkVectorRecord
import com.bbpillow.haku.page.editor.GraphemeBoundary
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummarySource
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalRagSourceTest {
  private val rig = ExternalRig()
  private val allScope = setOf(ExternalProjectRecord.ALL_UNLOCKED)

  @AfterTest fun close() = rig.close()

  @Test fun excludesLockedPagesFromManifestAndSourcesAndGatesCategorySummariesOnSources() {
    rig.pages.putCategory(CategoryRecord("cat-work", name = "งาน", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putCategory(CategoryRecord("cat-sub", parentId = "cat-work", name = "ย่อย", sort = 2.0, createdUtcMs = 1_000L))

    rig.pages.putPage(PageRecord("p-open-note", PageKind.NOTE, "cat-work", "โน้ตเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("p-open-note", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-open-note", sort = 1024.0, text = "ชอบดื่มกาแฟดำ", updatedUtcMs = 100L))))

    rig.pages.putPage(PageRecord("p-lock-note", PageKind.NOTE, "cat-work", "โน้ตลับสุดยอด", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putBlocks("p-lock-note", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-lock-note", sort = 1024.0, text = "รหัสลับโน้ต", updatedUtcMs = 200L))))

    rig.pages.putPage(PageRecord("p-lock-meet", PageKind.MEETING, "cat-sub", "ประชุมลับสุดยอด", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 300L))
    rig.pages.putBlocks("p-lock-meet", listOf(BlockWriteOp.Upsert(BlockRecord("b3", "p-lock-meet", sort = 1024.0, text = "ความลับประชุม", updatedUtcMs = 300L))))

    // Category summary with a locked source -> excluded
    rig.pages.putPage(PageRecord("sum-bad", PageKind.SUMMARY, "cat-work", "สรุปหมวดที่มีหน้าลับ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 400L))
    rig.pages.putBlocks(
      "sum-bad",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs1",
            pageId = "sum-bad",
            sort = 1024.0,
            type = BlockType.HAKU_SUMMARY,
            text = "ข้อความสรุปห้ามรั่ว",
            props = SummaryMeta(
              "cat-work",
              SummaryWriter.EXTERNAL,
              SummaryStatus.FRESH,
              "ข้อความสรุปห้ามรั่ว",
              listOf(SummarySource("p-open-note", "fp1"), SummarySource("p-lock-note", "fp2")),
            ).encode(),
            updatedUtcMs = 400L,
          ),
        ),
      ),
    )

    // Subcategory summary with ALL unlocked sources -> included
    rig.pages.putPage(PageRecord("p-sub-open", PageKind.NOTE, "cat-sub", "โน้ตย่อยเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 350L))
    rig.pages.putBlocks("p-sub-open", listOf(BlockWriteOp.Upsert(BlockRecord("b4", "p-sub-open", sort = 1024.0, text = "ข้อมูลย่อยเปิด", updatedUtcMs = 350L))))

    rig.pages.putPage(PageRecord("sum-good", PageKind.SUMMARY, "cat-sub", "สรุปหมวดย่อยเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 500L))
    rig.pages.putBlocks(
      "sum-good",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs2",
            pageId = "sum-good",
            sort = 1024.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุปหมวดย่อยที่ปลอดภัย",
            props = SummaryMeta(
              "cat-sub",
              SummaryWriter.EXTERNAL,
              SummaryStatus.FRESH,
              "สรุปหมวดย่อยที่ปลอดภัย",
              listOf(SummarySource("p-sub-open", "fp3")),
            ).encode(),
            updatedUtcMs = 500L,
          ),
        ),
      ),
    )

    rig.pageIndexer.reindexAll()

    val out = rig.rag.retrieve(allScope, "ภาพรวมทั้งหมด", category = "page:cat-work")!!
    assertEquals("OVERVIEW", out.level)
    assertEquals(2, out.pageCount) // p-open-note + p-sub-open
    assertEquals(2, out.lockedExcludedCount) // p-lock-note + p-lock-meet
    assertEquals(setOf("PAGE|p-open-note|page", "PAGE|p-sub-open|page"), out.manifest.map { it.itemId }.toSet())
    assertTrue(out.sources.any { it.kind == "SUMMARY" && it.itemId == "PAGE|sum-good|page" && "สรุปหมวดย่อยที่ปลอดภัย" in it.text })
    assertFalse(out.sources.any { it.itemId == "PAGE|sum-bad|page" })

    val dump = out.toString()
    assertFalse(dump.contains("โน้ตลับสุดยอด"))
    assertFalse(dump.contains("ประชุมลับสุดยอด"))
    assertFalse(dump.contains("รหัสลับโน้ต"))
    assertFalse(dump.contains("ความลับประชุม"))
    assertFalse(dump.contains("ข้อความสรุปห้ามรั่ว"))
  }

  @Test fun specificRetrievesMatchingAttachmentChunkWithMetadataAndClampsBudget() {
    rig.pages.putCategory(CategoryRecord("cat-c", name = "ร้านกาแฟ", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(PageRecord("p-att", PageKind.NOTE, "cat-c", "สูตรดริป", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    val attText = "ข้อมูลทั่วไป " + "รายละเอียดเมล็ด ".repeat(40) + " ชอบดื่มกาแฟคั่วอ่อนพิเศษ"
    val saved = rig.attachments.save("p-att", "coffee-guide.txt", "text/plain", attText.encodeToByteArray()) as SaveResult.Saved
    rig.pages.putBlocks(
      "p-att",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "p-att", sort = 1024.0, text = "บันทึกสูตรพื้นฐาน", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "b2",
            pageId = "p-att",
            sort = 2048.0,
            type = BlockType.FILE,
            text = "coffee-guide.txt",
            props = AttachmentMeta(saved.attachmentId, "coffee-guide.txt", "text/plain", attText.length.toLong()).encode(),
            updatedUtcMs = 100L,
          ),
        ),
      ),
    )
    rig.pageIndexer.reindex("p-att")

    val out = rig.rag.retrieve(allScope, "ชอบดื่มกาแฟไหม", mode = "specific", budgetTokens = 99_999)!!
    assertEquals("SPECIFIC", out.level)
    assertEquals(16_000, out.budgetTokens, "budgetTokens must clamp at MAX_BUDGET_TOKENS (16,000)")
    assertTrue(out.usedTokens <= out.budgetTokens)
    assertTrue(out.manifest.isEmpty())

    val attSource = out.sources.firstOrNull { it.attachmentId == saved.attachmentId }
    assertNotNull(attSource, "expected matching attachment chunk")
    assertEquals("PAGE|p-att|page", attSource.itemId)
    assertEquals("coffee-guide.txt", attSource.attachmentName)
    assertNotNull(attSource.chunkOrdinal)
    assertNotNull(attSource.totalChunks)
    assertNotNull(attSource.charStart)
    assertNotNull(attSource.charEnd)
    assertTrue(attSource.charEnd!! > attSource.charStart!!)
    assertTrue("กาแฟ" in attSource.text)

    // Lower clamp check (< 200 -> 200)
    val tightOut = rig.rag.retrieve(allScope, "กาแฟ", mode = "specific", budgetTokens = 50)!!
    assertEquals(200, tightOut.budgetTokens)
    assertTrue(tightOut.usedTokens <= 200)
  }

  @Test fun overviewWithFivePagesAndAttachmentsCoversEveryPageInManifestAndSources() {
    rig.pages.putCategory(CategoryRecord("cat-o", name = "โปรเจกต์", sort = 1.0, createdUtcMs = 1_000L))
    for (i in 1..5) {
      val pid = "p-ov-$i"
      rig.pages.putPage(PageRecord(pid, PageKind.NOTE, "cat-o", "หน้าสรุป $i", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = i * 100L))
      val blocks = mutableListOf(
        BlockWriteOp.Upsert(BlockRecord("b-$i", pid, sort = 1024.0, text = "เนื้อหาประจำหน้าหมายเลข $i สำหรับงานโครงการ", updatedUtcMs = i * 100L)),
      )
      if (i % 2 == 1) {
        val saved = rig.attachments.save(pid, "doc-$i.txt", "text/plain", "ข้อความไฟล์แนบ $i".encodeToByteArray()) as SaveResult.Saved
        blocks += BlockWriteOp.Upsert(
          BlockRecord(
            id = "att-$i",
            pageId = pid,
            sort = 2048.0,
            type = BlockType.FILE,
            text = "doc-$i.txt",
            props = AttachmentMeta(saved.attachmentId, "doc-$i.txt", "text/plain", 30L).encode(),
            updatedUtcMs = i * 100L,
          ),
        )
      }
      rig.pages.putBlocks(pid, blocks)
    }
    rig.pageIndexer.reindexAll()

    // Query with zero keyword hits routes to OVERVIEW automatically
    val out = rig.rag.retrieve(allScope, "ภาพรวมทั้งหมด")!!
    assertEquals("OVERVIEW", out.level)
    assertEquals(5, out.pageCount)
    assertEquals(5, out.manifest.size)
    assertEquals((1..5).map { "PAGE|p-ov-$it|page" }.toSet(), out.manifest.map { it.itemId }.toSet())
    assertEquals(listOf("doc-1.txt"), out.manifest.first { it.itemId == "PAGE|p-ov-1|page" }.attachmentNames)
    assertTrue(out.manifest.first { it.itemId == "PAGE|p-ov-2|page" }.attachmentNames.isEmpty())

    // Every unlocked page has at least 1 head chunk/summary represented in sources
    val coveredPages = out.sources.map { it.itemId }.toSet()
    for (i in 1..5) {
      assertTrue("PAGE|p-ov-$i|page" in coveredPages, "missing page p-ov-$i in overview sources")
    }
    assertEquals((1..out.sources.size).toList(), out.sources.map { it.n })
    assertTrue(out.usedTokens <= out.budgetTokens)
    assertEquals(out.sources.sumOf { TokenEstimator.estimate(it.text) }, out.usedTokens)
  }

  @Test fun warmVectorTieBreakAndFallbackWorkWhenProvidedAndFtsOnlyWorksWithoutVectors() {
    rig.pages.putCategory(CategoryRecord("cat-v", name = "ทดสอบเวกเตอร์", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(PageRecord("p-fts", PageKind.NOTE, "cat-v", "หน้าคำตรง", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("p-fts", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-fts", sort = 1024.0, text = "ชอบดื่มกาแฟตอนเช้า", updatedUtcMs = 100L))))

    rig.pages.putPage(PageRecord("p-sem", PageKind.NOTE, "cat-v", "หน้าความหมายใกล้", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putBlocks("p-sem", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-sem", sort = 1024.0, text = "เครื่องดื่มคั่วบดอุ่นๆ", updatedUtcMs = 200L))))
    rig.pageIndexer.reindexAll()

    val ftsChunk = rig.chunks.chunksForPage("p-fts").single()
    val semChunk = rig.chunks.chunksForPage("p-sem").single()
    rig.chunks.upsertVectors(
      listOf(
        ChunkVectorRecord(ftsChunk.id, "p-fts", "embed-v1", floatArrayOf(0f, 1f)),
        ChunkVectorRecord(semChunk.id, "p-sem", "embed-v1", floatArrayOf(1f, 0f)),
      ),
    )

    // FTS-only (queryVector == null) finds FTS match, not semantic-only page
    val ftsOnly = rig.rag.retrieve(allScope, "กาแฟ", mode = "specific", queryVector = null, embedModel = null)!!
    assertEquals(listOf("PAGE|p-fts|page"), ftsOnly.sources.map { it.itemId })

    // Warm vector passed -> FTS hit leads + semantic fallback also retrieved
    val withVec = rig.rag.retrieve(
      allScope,
      "กาแฟ",
      mode = "specific",
      queryVector = floatArrayOf(1f, 0f),
      embedModel = "embed-v1",
    )!!
    assertEquals(listOf("PAGE|p-fts|page", "PAGE|p-sem|page"), withVec.sources.map { it.itemId })
  }

  @Test fun scopeValidationAndMixedSummaryFill() {
    rig.pages.putCategory(CategoryRecord("cat-m", name = "ผสม", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(PageRecord("p-hit", PageKind.NOTE, "cat-m", "หน้าตรงคำ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("p-hit", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-hit", sort = 1024.0, text = "ชอบดื่มกาแฟ", updatedUtcMs = 100L))))

    rig.pages.putPage(PageRecord("p-other", PageKind.NOTE, "cat-m", "หน้ามีสรุป", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putBlocks(
      "p-other",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs",
            pageId = "p-other",
            sort = 512.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุปภาพรวมอีกเรื่อง",
            props = SummaryMeta("p-other", SummaryWriter.E2B, SummaryStatus.FRESH, "สรุปภาพรวมอีกเรื่อง", listOf(SummarySource("p-other", "fp"))).encode(),
            updatedUtcMs = 200L,
          ),
        ),
        BlockWriteOp.Upsert(BlockRecord("b2", "p-other", sort = 1024.0, text = "รายละเอียดชาเขียว", updatedUtcMs = 200L)),
      ),
    )

    rig.pages.putPage(PageRecord("p-journal", PageKind.JOURNAL, null, "บันทึกวันนี้", aiExternal = true, day = "2026-09-23", createdUtcMs = 1L, updatedUtcMs = 300L))
    rig.pages.putBlocks("p-journal", listOf(BlockWriteOp.Upsert(BlockRecord("b3", "p-journal", sort = 1024.0, text = "ดื่มกาแฟตอนบ่าย", updatedUtcMs = 300L))))
    rig.pageIndexer.reindexAll()

    val mixed = rig.rag.retrieve(allScope, "กาแฟ", category = "cat-m", mode = "mixed")!!
    assertEquals("MIXED", mixed.level)
    assertTrue(mixed.sources.any { it.itemId == "PAGE|p-hit|page" && it.kind == "NOTE" })
    assertTrue(mixed.sources.any { it.itemId == "PAGE|p-other|page" && it.kind == "SUMMARY" })

    val journalOut = rig.rag.retrieve(allScope, "กาแฟ", category = "page:journal", mode = "specific")!!
    assertEquals(listOf("PAGE|p-journal|page"), journalOut.sources.map { it.itemId })

    assertNull(rig.rag.retrieve(setOf("you"), "กาแฟ"))
    assertNull(rig.rag.retrieve(allScope, "   "))
    assertNull(rig.rag.retrieve(allScope, "กาแฟ", category = "page:missing"))
  }

  @Test fun specificOversizedThaiChunkTrimsSafelyWithinBudgetAndUpdatesCharEnd() {
    rig.pages.putCategory(CategoryRecord("cat-trim", name = "ตัดคำ", sort = 1.0, createdUtcMs = 1_000L))
    val bodyText = "ชอบดื่มกาแฟ " + "ก่ำน้ำตั้งใจ ".repeat(38) // ~506 chars (<700 -> 1 chunk), ~287 tokens (>250)
    rig.pages.putPage(PageRecord("p-over", PageKind.NOTE, "cat-trim", "หน้ายาวก่ำน้ำ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("p-over", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-over", sort = 1024.0, text = bodyText, updatedUtcMs = 100L))))
    rig.pageIndexer.reindex("p-over")

    val origChunk = rig.chunks.chunksForPage("p-over").single()
    assertTrue(TokenEstimator.estimate(origChunk.text) > 250)

    val out = rig.rag.retrieve(allScope, "ชอบดื่มกาแฟ", category = "page:cat-trim", mode = "specific", budgetTokens = 200)!!
    assertEquals(1, out.sources.size)
    val src = out.sources.single()
    assertEquals("PAGE|p-over|page", src.itemId)
    assertTrue(TokenEstimator.estimate(src.text) <= 200, "trimmed chunk exceeded 200 tokens")
    assertEquals(TokenEstimator.estimate(src.text), out.usedTokens)
    assertTrue(src.text.endsWith("…"))

    val prefix = src.text.removeSuffix("…")
    assertTrue(origChunk.text.startsWith(prefix))
    assertEquals(prefix.length, GraphemeBoundary.snapForward(origChunk.text, prefix.length), "cut split a Thai grapheme cluster")
    assertEquals(src.charStart!! + prefix.length, src.charEnd)
    assertTrue(src.charEnd!! < origChunk.charEnd)
  }

  @Test fun unchunkedFallbackInSpecificAndMixedTrimsOversizedPageSafely() {
    rig.pages.putCategory(CategoryRecord("cat-unc", name = "ยังไม่แบ่งช่วง", sort = 1.0, createdUtcMs = 1_000L))
    val longBody = "ชอบดื่มกาแฟ " + "ก่ำน้ำตั้งใจ ".repeat(40)
    rig.pages.putPage(PageRecord("p-unchunk", PageKind.NOTE, "cat-unc", "บันทึกไม่แบ่งช่วง", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("p-unchunk", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-unchunk", sort = 1024.0, text = longBody, updatedUtcMs = 100L))))
    // Index legacy FTS only without creating chunks in rig.chunks
    PageIndexer(rig.pages, rig.index).reindex("p-unchunk")
    assertTrue(rig.chunks.chunksForPage("p-unchunk").isEmpty())

    // (a) chunks == null
    val ragNoChunks = ExternalRagSource(rig.pages, rig.index, rig.pipeline, chunks = null)
    val outNoChunks = ragNoChunks.retrieve(allScope, "ชอบดื่มกาแฟ", category = "page:cat-unc", mode = "specific", budgetTokens = 200)!!
    assertEquals(1, outNoChunks.sources.size)
    val srcA = outNoChunks.sources.single()
    assertEquals("PAGE|p-unchunk|page", srcA.itemId)
    assertTrue(TokenEstimator.estimate(srcA.text) <= 200)
    assertTrue(outNoChunks.usedTokens <= 200)
    assertTrue(srcA.text.endsWith("…"))

    // (b) chunks != null with an unchunked page longer than budgetTokens in SPECIFIC and MIXED
    for (mode in listOf("specific", "mixed")) {
      val outWithChunks = rig.rag.retrieve(allScope, "ชอบดื่มกาแฟ", category = "page:cat-unc", mode = mode, budgetTokens = 200)!!
      assertEquals(1, outWithChunks.sources.size, "mode=$mode should include trimmed unchunked page")
      val srcB = outWithChunks.sources.single()
      assertEquals("PAGE|p-unchunk|page", srcB.itemId)
      assertTrue(TokenEstimator.estimate(srcB.text) <= 200)
      assertTrue(outWithChunks.usedTokens <= 200)
      assertTrue(srcB.text.endsWith("…"))
    }
  }

  @Test fun overviewUnchunkedFallbackTrimsOversizedPageWithinShare() {
    rig.pages.putCategory(CategoryRecord("cat-ov-unc", name = "ภาพรวมไม่แบ่งช่วง", sort = 1.0, createdUtcMs = 1_000L))
    val longBody = "ก่ำน้ำตั้งใจ ".repeat(45)
    rig.pages.putPage(PageRecord("p-ov-unchunk", PageKind.NOTE, "cat-ov-unc", "หน้ายาวมาก", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("p-ov-unchunk", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-ov-unchunk", sort = 1024.0, text = longBody, updatedUtcMs = 100L))))
    // Leave rig.chunks empty for p-ov-unchunk
    val out = rig.rag.retrieve(allScope, "ภาพรวมทั้งหมด", category = "page:cat-ov-unc", mode = "overview", budgetTokens = 200)!!
    assertEquals(listOf("PAGE|p-ov-unchunk|page"), out.manifest.map { it.itemId })
    assertEquals(1, out.sources.size)
    val src = out.sources.single()
    assertEquals("PAGE|p-ov-unchunk|page", src.itemId)
    assertTrue(TokenEstimator.estimate(src.text) <= 200)
    assertTrue(out.usedTokens <= 200)
    assertTrue(src.text.endsWith("…"))
    val prefix = src.text.removeSuffix("…")
    assertEquals(prefix.length, GraphemeBoundary.snapForward(prefix, prefix.length))
  }

  @Test fun overviewRound2PacksSecondaryChunksAfterRound1HeadChunks() {
    rig.pages.putCategory(CategoryRecord("cat-r2", name = "หลายช่วง", sort = 1.0, createdUtcMs = 1_000L))
    val multiChunkBody = "รายละเอียดส่วนที่สำคัญของงาน ".repeat(55) // >1,500 chars -> >=2 chunks
    rig.pages.putPage(PageRecord("p-multi-1", PageKind.NOTE, "cat-r2", "หน้าหลายช่วง", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putBlocks("p-multi-1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-multi-1", sort = 1024.0, text = multiChunkBody, updatedUtcMs = 200L))))

    rig.pages.putPage(PageRecord("p-multi-2", PageKind.NOTE, "cat-r2", "หน้าเดียว", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("p-multi-2", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-multi-2", sort = 1024.0, text = "สรุปสั้นอีกหน้า", updatedUtcMs = 100L))))
    rig.pageIndexer.reindexAll()

    assertTrue(rig.chunks.chunksForPage("p-multi-1").size >= 2)

    val out = rig.rag.retrieve(allScope, "ภาพรวมทั้งหมด", category = "page:cat-r2", mode = "overview", budgetTokens = 4_000)!!
    assertEquals(setOf("PAGE|p-multi-1|page", "PAGE|p-multi-2|page"), out.sources.take(2).map { it.itemId }.toSet())
    assertTrue(out.sources.take(2).all { it.chunkOrdinal == 0 }, "round 1 must pack ordinal 0 for every page first")
    assertTrue(out.sources.drop(2).any { it.itemId == "PAGE|p-multi-1|page" && it.chunkOrdinal == 1 }, "round 2 must pack secondary chunk")
  }

  @Test fun mixedTopsUpSkippedHitsWhenSummariesLeaveRemainingBudget() {
    rig.pages.putCategory(CategoryRecord("cat-topup", name = "เติมงบ", sort = 1.0, createdUtcMs = 1_000L))
    // budgetTokens=500 -> chunkBudget=300, maxSummary=200. Hit 1 (~192 tok) fits, Hit 2 (~190 tok) skips to skippedHits,
    // summary (~5 tok) leaves 303 tok -> top-up pass packs Hit 2.
    rig.pages.putPage(PageRecord("p-hit-1", PageKind.NOTE, "cat-topup", "หน้าแรก", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 300L))
    rig.pages.putBlocks("p-hit-1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-hit-1", sort = 1024.0, text = "ชอบดื่มกาแฟ " + "เมล็ดคั่วกลางพิเศษ ".repeat(16), updatedUtcMs = 300L))))

    rig.pages.putPage(PageRecord("p-hit-2", PageKind.NOTE, "cat-topup", "หน้าที่สอง", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putBlocks("p-hit-2", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-hit-2", sort = 1024.0, text = "กาแฟ " + "รสชาติกลมกล่อมหอมหวาน ".repeat(14), updatedUtcMs = 200L))))

    rig.pages.putPage(PageRecord("p-sum-3", PageKind.NOTE, "cat-topup", "หน้ามีสรุป", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks(
      "p-sum-3",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs",
            pageId = "p-sum-3",
            sort = 512.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุปสั้น",
            props = SummaryMeta("p-sum-3", SummaryWriter.E2B, SummaryStatus.FRESH, "สรุปสั้น", listOf(SummarySource("p-sum-3", "fp"))).encode(),
            updatedUtcMs = 100L,
          ),
        ),
        BlockWriteOp.Upsert(BlockRecord("b3", "p-sum-3", sort = 1024.0, text = "รายละเอียดชาเขียว", updatedUtcMs = 100L)),
      ),
    )
    rig.pageIndexer.reindexAll()

    val out = rig.rag.retrieve(allScope, "ชอบดื่มกาแฟ", category = "page:cat-topup", mode = "mixed", budgetTokens = 500)!!
    assertEquals("MIXED", out.level)
    assertEquals(3, out.sources.size)
    assertEquals("PAGE|p-hit-1|page", out.sources[0].itemId)
    assertEquals("PAGE|p-sum-3|page", out.sources[1].itemId)
    assertEquals("SUMMARY", out.sources[1].kind)
    assertEquals("PAGE|p-hit-2|page", out.sources[2].itemId)
    assertTrue(out.usedTokens <= 500)
  }

  @Test fun uncategorizedAndTaskScopeFiltersIsolateTheirRespectivePages() {
    rig.pages.putCategory(CategoryRecord("cat-z", name = "หมวดเฉพาะ", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(PageRecord("p-cat", PageKind.NOTE, "cat-z", "ในหมวด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("p-cat", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-cat", sort = 1024.0, text = "กาแฟในหมวด", updatedUtcMs = 100L))))

    rig.pages.putPage(PageRecord("p-uncat-note", PageKind.NOTE, null, "โน้ตไร้หมวด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putBlocks("p-uncat-note", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-uncat-note", sort = 1024.0, text = "กาแฟไร้หมวด", updatedUtcMs = 200L))))

    rig.pages.putPage(PageRecord("p-uncat-meet", PageKind.MEETING, null, "ประชุมไร้หมวด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 300L))
    rig.pages.putBlocks("p-uncat-meet", listOf(BlockWriteOp.Upsert(BlockRecord("b3", "p-uncat-meet", sort = 1024.0, text = "กาแฟประชุมไร้หมวด", updatedUtcMs = 300L))))

    rig.pages.putPage(PageRecord("p-uncat-lock", PageKind.NOTE, null, "ลับไร้หมวด", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 400L))
    rig.pages.putBlocks("p-uncat-lock", listOf(BlockWriteOp.Upsert(BlockRecord("b4", "p-uncat-lock", sort = 1024.0, text = "กาแฟลับ", updatedUtcMs = 400L))))

    rig.pages.putPage(PageRecord("p-task-open", PageKind.TASK, null, "งานเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 500L))
    rig.pages.putBlocks("p-task-open", listOf(BlockWriteOp.Upsert(BlockRecord("b5", "p-task-open", sort = 1024.0, text = "กาแฟหน้างาน", updatedUtcMs = 500L))))

    rig.pages.putPage(PageRecord("p-task-lock", PageKind.TASK, null, "งานลับ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 600L))
    rig.pages.putBlocks("p-task-lock", listOf(BlockWriteOp.Upsert(BlockRecord("b6", "p-task-lock", sort = 1024.0, text = "กาแฟงานลับ", updatedUtcMs = 600L))))

    rig.pages.putPage(PageRecord("p-journal", PageKind.JOURNAL, null, "ไดอารี", aiExternal = true, day = "2026-09-23", createdUtcMs = 1L, updatedUtcMs = 700L))
    rig.pages.putBlocks("p-journal", listOf(BlockWriteOp.Upsert(BlockRecord("b7", "p-journal", sort = 1024.0, text = "กาแฟไดอารี", updatedUtcMs = 700L))))

    rig.pageIndexer.reindexAll()

    val uncatOut = rig.rag.retrieve(allScope, "ภาพรวมทั้งหมด", category = "page:uncategorized", mode = "overview")!!
    assertEquals(2, uncatOut.pageCount)
    assertEquals(1, uncatOut.lockedExcludedCount)
    assertEquals(setOf("PAGE|p-uncat-note|page", "PAGE|p-uncat-meet|page"), uncatOut.manifest.map { it.itemId }.toSet())
    assertEquals(setOf("PAGE|p-uncat-note|page", "PAGE|p-uncat-meet|page"), uncatOut.sources.map { it.itemId }.toSet())

    val taskOut = rig.rag.retrieve(allScope, "กาแฟ", category = "page:task", mode = "specific")!!
    assertEquals(1, taskOut.pageCount)
    assertEquals(1, taskOut.lockedExcludedCount)
    assertEquals(listOf("PAGE|p-task-open|page"), taskOut.sources.map { it.itemId })
  }

  private fun putLongPage(id: String, title: String, aiExternal: Boolean, marker: String, filler: String, at: Long) {
    rig.pages.putPage(PageRecord(id, PageKind.NOTE, null, title, aiExternal = aiExternal, createdUtcMs = 1L, updatedUtcMs = at))
    val body = filler.repeat(40) + " $marker " + filler.repeat(40)
    rig.pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("b-$id", id, sort = 1024.0, text = body, updatedUtcMs = at))))
  }

  @Test fun specificPacksNeighbourChunksOfTopHitsAndNeverLeaksLockedPageText() {
    putLongPage("p-open", "เอกสารเปิด", true, "zq9marker", "รายละเอียดเปิดของงาน ", 100L)
    putLongPage("p-locked", "เอกสารล็อก", false, "zq9marker", "ความลับสุดยอดห้ามรั่ว ", 200L)
    rig.pageIndexer.reindexAll()

    val openChunks = rig.chunks.chunksForPage("p-open")
    val hit = openChunks.first { "zq9marker" in it.text }
    assertTrue(openChunks.size >= 3 && hit.ordinal in 1 until openChunks.size - 1, "fixture needs the marker in a middle chunk")

    val out = rig.rag.retrieve(allScope, "zq9marker", mode = "specific", budgetTokens = 16_000)!!
    val ordinals = out.sources.mapNotNull { it.chunkOrdinal }
    assertTrue(hit.ordinal - 1 in ordinals && hit.ordinal in ordinals && hit.ordinal + 1 in ordinals, "neighbours missing: $ordinals")
    assertEquals(ordinals.size, ordinals.distinct().size, "no duplicate chunks")
    assertTrue(out.usedTokens <= out.budgetTokens)
    assertTrue(out.sources.all { it.itemId == "PAGE|p-open|page" })
    assertFalse(out.toString().contains("ความลับสุดยอดห้ามรั่ว"))
  }

  @Test fun overviewPutsQuestionMatchingChunkFirstWithinThirtyPercentOfBudget() {
    putLongPage("p-ovm", "หน้ายาว", true, "zq9marker", "รายละเอียดเปิดของงาน ", 100L)
    rig.pageIndexer.reindexAll()
    val hit = rig.chunks.chunksForPage("p-ovm").first { "zq9marker" in it.text }
    assertTrue(hit.ordinal > 0, "fixture needs the marker beyond the head chunk")

    val out = rig.rag.retrieve(allScope, "zq9marker", mode = "overview", budgetTokens = 2_000)!!
    assertEquals("OVERVIEW", out.level)
    assertEquals(hit.ordinal, out.sources.first().chunkOrdinal)
    assertTrue(TokenEstimator.estimate(out.sources.first().text) <= 600)
    assertEquals(out.sources.map { it.chunkOrdinal }.distinct().size, out.sources.size, "no duplicate chunks")
    assertTrue(out.usedTokens <= out.budgetTokens)
  }
}
