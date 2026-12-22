package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppointmentNotePageTest {
  @Test
  fun buildCreatesMeetingPageWithTitleDayAndEmptyBlockWhenNoteBlank() {
    var next = 0
    val out = AppointmentNotePage.build(
      pageId = "page-1",
      appointmentTitle = "ประชุมทีม",
      day = "2026-12-25",
      noteText = "   ",
      nowUtcMs = 123_456L,
      newBlockId = { "b${++next}" },
    )

    assertEquals("page-1", out.page.id)
    assertEquals(PageKind.MEETING, out.page.kind)
    assertEquals("ประชุมทีม · ศ 25 ธ.ค.", out.page.title)
    assertEquals("2026-12-25", out.page.day)
    assertNull(out.page.icon)
    assertEquals(123_456L, out.page.createdUtcMs)
    assertEquals(123_456L, out.page.updatedUtcMs)
    assertEquals(1, out.blocks.size)
    assertEquals(BlockType.TEXT, out.blocks.first().type)
    assertEquals("", out.blocks.first().text)
  }

  @Test
  fun buildWithNoteAndAttachmentsOrdersBlocksWithFractionalIndexAndCapsTitle() {
    var next = 0
    val img = BlockRecord(
      id = "img-1",
      pageId = "old",
      sort = 0.0,
      type = BlockType.IMAGE,
      text = "",
      props = """{"id":"a1"}""",
      updatedUtcMs = 0L,
    )
    val file = BlockRecord(
      id = "file-1",
      pageId = "old",
      sort = 0.0,
      type = BlockType.FILE,
      text = "agenda.pdf",
      props = """{"id":"a2"}""",
      updatedUtcMs = 0L,
    )
    val longTitle = "ก".repeat(150)
    val out = AppointmentNotePage.build(
      pageId = "page-2",
      appointmentTitle = longTitle,
      day = "2026-12-25",
      noteText = "  วาระสำคัญ\nเตรียมเอกสาร  ",
      nowUtcMs = 999L,
      attachmentBlocks = listOf(img, file),
      newBlockId = { "b${++next}" },
    )

    assertTrue(out.page.title.length <= PageRules.MAX_TITLE_CHARS)
    assertTrue(out.page.title.endsWith(" · ศ 25 ธ.ค."))
    assertEquals(3, out.blocks.size)
    assertEquals(BlockType.TEXT, out.blocks[0].type)
    assertEquals("วาระสำคัญ\nเตรียมเอกสาร", out.blocks[0].text)
    assertEquals("page-2", out.blocks[1].pageId)
    assertEquals(BlockType.IMAGE, out.blocks[1].type)
    assertEquals("page-2", out.blocks[2].pageId)
    assertEquals(BlockType.FILE, out.blocks[2].type)
    assertTrue(out.blocks[0].sort < out.blocks[1].sort)
    assertTrue(out.blocks[1].sort < out.blocks[2].sort)
  }

  @Test
  fun summarizeReturnsFirstTwoLinesCappedAndAttachmentCounts() {
    val blocks = listOf(
      BlockRecord("b1", "p1", sort = 1.0, type = BlockType.TEXT, text = "\n  บรรทัดหนึ่ง  \nบรรทัดสอง\nบรรทัดสาม", updatedUtcMs = 1L),
      BlockRecord("b2", "p1", sort = 2.0, type = BlockType.IMAGE, text = "", updatedUtcMs = 1L),
      BlockRecord("b3", "p1", sort = 3.0, type = BlockType.IMAGE, text = "", updatedUtcMs = 1L),
      BlockRecord("b4", "p1", sort = 4.0, type = BlockType.FILE, text = "doc.pdf", updatedUtcMs = 1L),
    )
    val summary = AppointmentNotePage.summarize("p1", blocks)
    assertEquals("บรรทัดหนึ่ง\nบรรทัดสอง", summary.previewText)
    assertEquals(2, summary.imageCount)
    assertEquals(1, summary.fileCount)
    assertEquals("รูป 2 · ไฟล์ 1", summary.attachmentsLabel())

    val longLine = "ข".repeat(119) + "\uD83D\uDE00" + "เพิ่มอีก"
    val capped = AppointmentNotePage.summarize(
      "p1",
      listOf(BlockRecord("b1", "p1", sort = 1.0, type = BlockType.TEXT, text = longLine, updatedUtcMs = 1L)),
    )
    assertTrue(capped.previewText!!.length <= AppointmentNotePage.MAX_PREVIEW_CHARS)
    assertFalse(capped.previewText!!.last().isHighSurrogate())
    assertNull(capped.attachmentsLabel())

    val imgOnly = AppointmentNoteSummaryUi("p1", null, imageCount = 3, fileCount = 0)
    assertEquals("รูป 3", imgOnly.attachmentsLabel())
    val fileOnly = AppointmentNoteSummaryUi("p1", null, imageCount = 0, fileCount = 2)
    assertEquals("ไฟล์ 2", fileOnly.attachmentsLabel())
  }
}
