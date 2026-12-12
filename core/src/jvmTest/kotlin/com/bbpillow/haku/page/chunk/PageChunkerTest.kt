package com.bbpillow.haku.page.chunk

import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.TaskPageBridge
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageChunkerTest {
  private val at = 1_790_121_600_000L

  private fun page(
    id: String = "p1",
    categoryId: String? = null,
    title: String = "บันทึกงาน",
  ) = PageRecord(
    id = id,
    categoryId = categoryId,
    title = title,
    createdUtcMs = at,
    updatedUtcMs = at,
  )

  @Test fun shortSingleChunkPageIncludesHeaderAndCategoryPath() {
    val cats = mapOf(
      "c1" to CategoryRecord("c1", name = "งาน", sort = 1.0, createdUtcMs = at),
      "c2" to CategoryRecord("c2", parentId = "c1", name = "โปรเจกต์", sort = 2.0, createdUtcMs = at),
    )
    val blocks = listOf(
      BlockRecord("b1", "p1", sort = 1.0, type = BlockType.H1, text = "สรุปการประชุม", updatedUtcMs = at),
      BlockRecord("b2", "p1", sort = 2.0, type = BlockType.TEXT, text = "ส่งมอบงานวันศุกร์", updatedUtcMs = at + 10),
    )

    val out = PageChunker.chunkPage(page(categoryId = "c2"), blocks, cats)

    assertEquals(1, out.size)
    val item = out.single()
    assertNull(item.chunk.attachmentId)
    assertNull(item.chunk.sourceName)
    assertEquals(0, item.chunk.ordinal)
    assertEquals(1, item.chunk.totalChunks)
    assertEquals(0, item.chunk.charStart)
    assertEquals("สรุปการประชุม\nส่งมอบงานวันศุกร์", item.chunk.text)
    assertEquals(item.chunk.text.length, item.chunk.charEnd)
    assertEquals(at + 10, item.chunk.updatedUtcMs)
    assertTrue(item.ftsText.startsWith("บันทึกงาน · งาน โปรเจกต์\n"))
    assertTrue("ส่งมอบงานวันศุกร์" in item.ftsText)
  }

  @Test fun attachmentUpTo200kCharsIsCappedCleanlyWithOverlapContinuity() {
    val meta = AttachmentMeta("att-1", "manual.txt", "text/plain", 220_000L)
    val blocks = listOf(
      BlockRecord("f1", "p1", sort = 1.0, type = BlockType.FILE, text = "manual.txt", props = meta.encode(), updatedUtcMs = at),
    )
    val longProse = "ข้อกำหนดทางเทคนิคและการทดสอบระบบสารสนเทศ ".repeat(5_000) // > 200k chars

    val proseChunks = PageChunker.chunkPage(page(), blocks, emptyMap()) { longProse }
      .filter { it.chunk.attachmentId == "att-1" }

    assertTrue(proseChunks.isNotEmpty())
    assertTrue(proseChunks.size <= PageChunker.MAX_CHUNKS_PER_SOURCE, "size=${proseChunks.size}")
    assertEquals(proseChunks.size, proseChunks.first().chunk.totalChunks)
    assertTrue("manual.txt" in proseChunks.first().ftsText)
    proseChunks.forEachIndexed { idx, input ->
      assertEquals(idx, input.chunk.ordinal)
      assertEquals(proseChunks.size, input.chunk.totalChunks)
      assertEquals("att-1", input.chunk.attachmentId)
      assertEquals("manual.txt", input.chunk.sourceName)
      assertTrue(input.chunk.charEnd <= PageChunker.MAX_SOURCE_CHARS)
      if (idx > 0) {
        assertTrue(
          input.chunk.charStart < proseChunks[idx - 1].chunk.charEnd,
          "expected overlap at $idx: ${input.chunk.charStart} < ${proseChunks[idx - 1].chunk.charEnd}",
        )
      }
    }

    // Adversarial text with frequent \n\n around 430 chars (>400 breaks across 200k chars)
    val denseBreaks = ("a".repeat(428) + "\n\n").repeat(500)
    val cappedChunks = PageChunker.chunkPage(page(), blocks, emptyMap()) { denseBreaks }
      .filter { it.chunk.attachmentId == "att-1" }
    assertTrue(cappedChunks.size <= PageChunker.MAX_CHUNKS_PER_SOURCE)
    assertEquals(cappedChunks.size, cappedChunks.last().chunk.totalChunks)
  }

  @Test fun thaiCombiningMarksAndEmojiAreNeverSplitAtBoundaries() {
    val meta = AttachmentMeta("att-g", "emoji.txt", "text/plain", 10_000L)
    val blocks = listOf(
      BlockRecord("f1", "p1", sort = 1.0, type = BlockType.FILE, props = meta.encode(), updatedUtcMs = at),
    )

    // "ก่ำ" = 3 code units (consonant + tone mark + sara am)
    val thaiText = "ก่ำ".repeat(600)
    val thaiChunks = PageChunker.chunkPage(page(), blocks, emptyMap()) { thaiText }
      .filter { it.chunk.attachmentId == "att-g" }
    assertTrue(thaiChunks.size >= 2)
    for (input in thaiChunks) {
      val t = input.chunk.text
      assertEquals('ก', t.first(), "chunk started mid-cluster: ${t.take(10)}")
      assertEquals('ำ', t.last(), "chunk ended mid-cluster: ${t.takeLast(10)}")
    }

    // ZWJ family emoji (11 UTF-16 code units each) and regional indicator flag (4 code units each)
    val familyEmoji = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"
    val familyText = familyEmoji.repeat(150)
    val familyChunks = PageChunker.chunkPage(page(), blocks, emptyMap()) { familyText }
      .filter { it.chunk.attachmentId == "att-g" }
    assertTrue(familyChunks.size >= 2)
    for (input in familyChunks) {
      val t = input.chunk.text
      assertFalse(t.first().isLowSurrogate())
      assertFalse(t.last().isHighSurrogate())
      assertTrue(t.startsWith(familyEmoji), "family ZWJ split at start")
      assertTrue(t.endsWith(familyEmoji), "family ZWJ split at end")
    }

    val thaiFlag = "\uD83C\uDDF9\uD83C\uDDED"
    val flagChunks = PageChunker.chunkPage(page(), blocks, emptyMap()) { thaiFlag.repeat(500) }
      .filter { it.chunk.attachmentId == "att-g" }
    assertTrue(flagChunks.size >= 2)
    for (input in flagChunks) {
      val t = input.chunk.text
      assertTrue(t.startsWith(thaiFlag), "flag pair split at start")
      assertTrue(t.endsWith(thaiFlag), "flag pair split at end")
    }
  }

  @Test fun tailMergingAbsorbsShortTrailingTailUnder150Chars() {
    val shortTailBlocks = listOf(
      BlockRecord("b1", "p1", sort = 1.0, type = BlockType.TEXT, text = "x".repeat(780), updatedUtcMs = at),
    )
    val merged = PageChunker.chunkPage(page(), shortTailBlocks, emptyMap())
    assertEquals(1, merged.size)
    assertEquals(780, merged.single().chunk.text.length)

    val longTailBlocks = listOf(
      BlockRecord("b1", "p1", sort = 1.0, type = BlockType.TEXT, text = "x".repeat(950), updatedUtcMs = at),
    )
    val split = PageChunker.chunkPage(page(), longTailBlocks, emptyMap())
    assertEquals(2, split.size)
    assertTrue(split[1].chunk.charStart < split[0].chunk.charEnd)
  }

  @Test fun contentHashIsStableAndHakuSummaryAndProposalAreExcluded() {
    val blocks = listOf(
      BlockRecord("s1", "p1", sort = 1.0, type = BlockType.HAKU_SUMMARY, text = "สรุปโดยเอไอที่ห้ามทำดัชนี", updatedUtcMs = at),
      BlockRecord("pr1", "p1", sort = 2.0, type = BlockType.HAKU_PROPOSAL, text = "งานเสนอที่ยังไม่รับ", updatedUtcMs = at),
      BlockRecord("b1", "p1", sort = 3.0, type = BlockType.TEXT, text = "เนื้อหาจริงของผู้ใช้", updatedUtcMs = at),
    )

    val first = PageChunker.chunkPage(page(), blocks, emptyMap())
    val second = PageChunker.chunkPage(page(), blocks, emptyMap())

    assertEquals(1, first.size)
    assertEquals("เนื้อหาจริงของผู้ใช้", first.single().chunk.text)
    assertFalse("สรุปโดยเอไอที่ห้ามทำดัชนี" in first.single().ftsText)
    assertFalse("งานเสนอที่ยังไม่รับ" in first.single().ftsText)
    assertEquals(16, first.single().chunk.contentHash.length)
    assertEquals(first.single().chunk.contentHash, second.single().chunk.contentHash)

    val modified = PageChunker.chunkPage(
      page(),
      blocks.dropLast(1) + BlockRecord("b1", "p1", sort = 3.0, type = BlockType.TEXT, text = "เนื้อหาจริงของผู้ใช้!", updatedUtcMs = at),
      emptyMap(),
    )
    assertNotEquals(first.single().chunk.contentHash, modified.single().chunk.contentHash)
  }

  @Test fun unspacedThaiSplitsStrictlyAtWordBoundariesAtEndAndOverlapStart() {
    val dict = setOf("กาแฟ", "คั่วเข้ม", "ร้าน", "อร่อย", "ดี")
    val pipeline = TextPipeline(DictionarySegmenter(dict))
    val unit = "ร้านกาแฟคั่วเข้มอร่อยดี" // 23 chars; 700 falls mid-"คั่วเข้ม" (698..706), 698-120=578 falls mid-"ร้าน" (575..579)
    val unspaced = unit.repeat(80)
    val blocks = listOf(
      BlockRecord("b1", "p1", sort = 1.0, type = BlockType.TEXT, text = unspaced, updatedUtcMs = at),
    )

    val chunks = PageChunker.chunkPage(page(), blocks, emptyMap(), pipeline = pipeline)

    assertTrue(chunks.size >= 3, "expected >=3 chunks, got ${chunks.size}")
    val validBoundaries = pipeline.wordEnds(unspaced, "th").toSet() + 0
    chunks.forEachIndexed { idx, input ->
      val c = input.chunk
      assertTrue(c.charStart in validBoundaries, "chunk $idx started mid-word at ${c.charStart}")
      assertTrue(c.charEnd in validBoundaries, "chunk $idx ended mid-word at ${c.charEnd}")
      assertEquals(unspaced.substring(c.charStart, c.charEnd), c.text)
      assertTrue(dict.any { c.text.startsWith(it) }, "chunk $idx starts mid-word: ${c.text.take(12)}")
      assertTrue(dict.any { c.text.endsWith(it) }, "chunk $idx ends mid-word: ${c.text.takeLast(12)}")
      if (idx > 0) {
        assertTrue(c.charStart < chunks[idx - 1].chunk.charEnd, "expected overlap at $idx")
      }
    }
  }

  @Test fun headingsCreateDistinctSectionKeysAndBlocksBeforeHeadingShareFirstBlockId() {
    val blocks = listOf(
      BlockRecord("b0", "p1", sort = 1.0, type = BlockType.TEXT, text = "บทนำย่อหน้าแรก", updatedUtcMs = at),
      BlockRecord("b0b", "p1", sort = 2.0, type = BlockType.TEXT, text = "บทนำย่อหน้าสอง", updatedUtcMs = at),
      BlockRecord("h1", "p1", sort = 3.0, type = BlockType.H1, text = "หัวข้อที่หนึ่ง", updatedUtcMs = at),
      BlockRecord("b1", "p1", sort = 4.0, type = BlockType.TEXT, text = "เนื้อหาส่วนหนึ่ง", updatedUtcMs = at),
      BlockRecord("h2", "p1", sort = 5.0, type = BlockType.H2, text = "หัวข้อที่สอง", updatedUtcMs = at),
      BlockRecord("b2", "p1", sort = 6.0, type = BlockType.TEXT, text = "เนื้อหาส่วนสอง", updatedUtcMs = at),
    )

    val chunks = PageChunker.chunkPage(page(), blocks, emptyMap())

    assertEquals(3, chunks.size)
    assertEquals(listOf("b0", "h1", "h2"), chunks.map { it.chunk.sectionKey })
    assertEquals(listOf(0, 1, 2), chunks.map { it.chunk.ordinal })
    assertTrue(chunks.all { it.chunk.totalChunks == 3 })
    assertEquals("บทนำย่อหน้าแรก\nบทนำย่อหน้าสอง", chunks[0].chunk.text)
    assertEquals("หัวข้อที่หนึ่ง\nเนื้อหาส่วนหนึ่ง", chunks[1].chunk.text)
    assertEquals("หัวข้อที่สอง\nเนื้อหาส่วนสอง", chunks[2].chunk.text)
  }

  @Test fun longSectionPacksOnBlockBoundariesWhileGiantBlockSplitsWithOverlapAndExactOffsets() {
    val h1 = BlockRecord("h1", "p1", sort = 1.0, type = BlockType.H1, text = "สรุปรายงานประจำปี", updatedUtcMs = at)
    val b1 = BlockRecord("b1", "p1", sort = 2.0, type = BlockType.TEXT, text = "ก".repeat(400), updatedUtcMs = at)
    val b2 = BlockRecord("b2", "p1", sort = 3.0, type = BlockType.TEXT, text = "ข".repeat(400), updatedUtcMs = at)
    val b3 = BlockRecord("b3", "p1", sort = 4.0, type = BlockType.TEXT, text = "ค".repeat(400), updatedUtcMs = at)
    val b4 = BlockRecord("b4", "p1", sort = 5.0, type = BlockType.TEXT, text = "ง".repeat(400), updatedUtcMs = at)

    val h2 = BlockRecord("h2", "p1", sort = 6.0, type = BlockType.H2, text = "ภาคผนวกข้อมูลดิบ", updatedUtcMs = at)
    val giantText = "ส่วนเนื้อหายาวต่อเนื่อง ".repeat(75).trim()
    assertTrue(giantText.length > 1_500)
    val giant = BlockRecord("g1", "p1", sort = 7.0, type = BlockType.TEXT, text = giantText, updatedUtcMs = at)

    val chunks = PageChunker.chunkPage(page(), listOf(h1, b1, b2, b3, b4, h2, giant), emptyMap())

    val sec1Chunks = chunks.filter { it.chunk.sectionKey == "h1" }
    assertEquals(4, sec1Chunks.size)
    assertEquals("สรุปรายงานประจำปี\n" + "ก".repeat(400), sec1Chunks[0].chunk.text)
    assertEquals("ข".repeat(400), sec1Chunks[1].chunk.text)
    assertEquals("ค".repeat(400), sec1Chunks[2].chunk.text)
    assertEquals("ง".repeat(400), sec1Chunks[3].chunk.text)
    val sec1Full = listOf(h1, b1, b2, b3, b4).joinToString("\n") { it.text }
    assertEquals(sec1Full, stitchSection(sec1Chunks.map { it.chunk }))

    val sec2Chunks = chunks.filter { it.chunk.sectionKey == "h2" }
    assertTrue(sec2Chunks.size >= 4) // heading chunk + >=3 giant block slices
    val giantSlices = sec2Chunks.drop(1)
    assertTrue(giantSlices.size >= 3)
    for (i in 1 until giantSlices.size) {
      assertTrue(giantSlices[i].chunk.charStart < giantSlices[i - 1].chunk.charEnd)
    }
    val sec2Full = listOf(h2, giant).joinToString("\n") { it.text }
    for (item in sec2Chunks) {
      assertEquals(sec2Full.substring(item.chunk.charStart, item.chunk.charEnd), item.chunk.text)
    }
    assertEquals(sec2Full, stitchSection(sec2Chunks.map { it.chunk }))
  }

  @Test fun headerWithTitleCategoryPathAndSourceNameAppearsInEveryFtsText() {
    val cats = mapOf(
      "c1" to CategoryRecord("c1", name = "งาน", sort = 1.0, createdUtcMs = at),
      "c2" to CategoryRecord("c2", parentId = "c1", name = "บัญชี", sort = 2.0, createdUtcMs = at),
    )
    val meta = AttachmentMeta("att-h", "ledger.pdf", "application/pdf", 5_000L)
    val blocks = listOf(
      BlockRecord("h1", "p1", sort = 1.0, type = BlockType.H1, text = "หัวข้อหลัก", updatedUtcMs = at),
      BlockRecord("b1", "p1", sort = 2.0, type = BlockType.TEXT, text = "รายละเอียดรายรับรายจ่าย ".repeat(80).trim(), updatedUtcMs = at),
      BlockRecord("f1", "p1", sort = 3.0, type = BlockType.FILE, text = "ledger.pdf", props = meta.encode(), updatedUtcMs = at),
    )
    val attText = "ข้อมูลเอกสารแนบทางบัญชี ".repeat(80).trim()

    val chunks = PageChunker.chunkPage(page(categoryId = "c2", title = "รายงานประจำเดือน"), blocks, cats) { attText }
    val bodyChunks = chunks.filter { it.chunk.attachmentId == null }
    val attChunks = chunks.filter { it.chunk.attachmentId == "att-h" }

    assertTrue(bodyChunks.size >= 3)
    assertTrue(attChunks.size >= 2)
    for (item in bodyChunks) {
      assertTrue("รายงานประจำเดือน" in item.ftsText)
      assertTrue("งาน บัญชี" in item.ftsText)
      assertTrue("หัวข้อหลัก" in item.ftsText)
    }
    for (item in attChunks) {
      assertNull(item.chunk.sectionKey)
      assertTrue("รายงานประจำเดือน" in item.ftsText)
      assertTrue("งาน บัญชี" in item.ftsText)
      assertTrue("ledger.pdf" in item.ftsText)
    }
  }

  @Test fun linkedTodoBlockIncludesTaskAssigneeDueAndStatusInChunkAndFtsText() {
    val tz = 7 * 60
    val dueMs = at + 2 * 86_400_000L
    val task = TaskRecord(
      id = "t-1",
      title = "ส่งใบเสนอราคา",
      dueUtcMs = dueMs,
      important = false,
      createdUtcMs = at,
      status = TaskStatus.WAITING_REPLY,
      hasDueTime = false,
      assigneeName = "น้องบี",
    )
    val fakeTasks = object : TaskRepository {
      override fun all() = listOf(task)
      override fun find(id: String) = if (id == task.id) task else null
      override fun put(record: TaskRecord) {}
      override fun delete(id: String) {}
      override fun deleteDoneBefore(cutoffUtcMs: Long) = 0
      override fun clear() {}
    }
    val blocks = listOf(
      BlockRecord("b1", "p1", sort = 1.0, type = BlockType.TODO, text = "ส่งใบเสนอราคา", taskId = "t-1", updatedUtcMs = at),
    )

    val out = PageChunker.chunkPage(page(), blocks, emptyMap(), tasks = fakeTasks, tzOffsetMinutes = tz)
    val item = out.single()
    val expectedDue = TaskPageBridge.dueLabel(task, tz)!!
    assertTrue("ผู้รับ: น้องบี" in item.chunk.text, item.chunk.text)
    assertTrue("กำหนด: $expectedDue" in item.chunk.text, item.chunk.text)
    assertTrue("สถานะ: รอตอบ" in item.chunk.text, item.chunk.text)
    assertTrue("ผู้รับ: น้องบี" in item.ftsText, item.ftsText)
    assertTrue("กำหนด: $expectedDue" in item.ftsText, item.ftsText)
    assertTrue("สถานะ: รอตอบ" in item.ftsText, item.ftsText)
  }

  @Test fun markdownAttachmentSplitsByHeadingsIgnoresFencedCodeAndIncludesHeadingInSubchunkFts() {
    val meta = AttachmentMeta("att-md", "plan.md", "text/markdown", 5_000L)
    val blocks = listOf(
      BlockRecord("f1", "p1", sort = 1.0, type = BlockType.FILE, text = "plan.md", props = meta.encode(), updatedUtcMs = at),
    )
    val longBody = "รายละเอียดการออกแบบระบบงานค้นหาเอกสาร. ".repeat(30).trim()
    val md = """
      # ภาพรวมแผนงาน
      สรุปสั้นของแผนงาน
      ```bash
      # comment inside fenced code is not a heading
      ## also ignored inside fence
      ```
      เนื้อหาหลังโค้ดยังอยู่ในส่วนแรก

      ## หัวข้อย่อยสำคัญ
      $longBody

      ### ขั้นตอนย่อยสุดท้าย
      ปิดงานเรียบร้อย
    """.trimIndent()

    val chunks = PageChunker.chunkPage(page(), blocks, emptyMap()) { md }
      .filter { it.chunk.attachmentId == "att-md" }

    val sectionKeys = chunks.map { it.chunk.sectionKey }.distinct()
    assertEquals(listOf("md:0", "md:1", "md:2"), sectionKeys)
    assertEquals((0 until chunks.size).toList(), chunks.map { it.chunk.ordinal })
    assertTrue(chunks.all { it.chunk.totalChunks == chunks.size })

    val sec0 = chunks.filter { it.chunk.sectionKey == "md:0" }
    assertEquals(1, sec0.size)
    assertTrue("# comment inside fenced code is not a heading" in sec0.single().chunk.text)
    assertTrue("เนื้อหาหลังโค้ดยังอยู่ในส่วนแรก" in sec0.single().chunk.text)

    val sec1 = chunks.filter { it.chunk.sectionKey == "md:1" }
    assertTrue(sec1.size >= 2, "expected multi-chunk section 1, got ${sec1.size}")
    for (item in sec1) {
      assertTrue("## หัวข้อย่อยสำคัญ" in item.ftsText, "heading missing from ftsText: ${item.ftsText.take(120)}")
    }
    assertFalse("## หัวข้อย่อยสำคัญ" in sec1.last().chunk.text)
  }

  private fun stitchSection(chunks: List<PageChunkRecord>): String = buildString {
    chunks.forEachIndexed { idx, c ->
      if (idx == 0) {
        append(c.text)
      } else {
        val prev = chunks[idx - 1]
        if (c.charStart < prev.charEnd) {
          val overlap = (prev.charEnd - c.charStart).coerceAtMost(c.text.length)
          append(c.text.substring(overlap))
        } else {
          append('\n').append(c.text)
        }
      }
    }
  }
}
