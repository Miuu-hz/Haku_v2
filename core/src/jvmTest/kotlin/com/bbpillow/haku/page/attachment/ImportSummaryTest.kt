package com.bbpillow.haku.page.attachment

import com.bbpillow.haku.page.PageRules
import kotlin.test.Test
import kotlin.test.assertEquals

class ImportSummaryTest {
  @Test fun titleFromFileNameHandlesThaiAndMultiDotAndNoExt() {
    assertEquals("สรุปประชุมไตรมาส", titleFromFileName("สรุปประชุมไตรมาส.pdf"))
    assertEquals("a.b", titleFromFileName("a.b.pdf"))
    assertEquals("README", titleFromFileName("README"))
  }

  @Test fun titleFromFileNameHandlesDotfilesBlankAndLongNames() {
    assertEquals("ไฟล์", titleFromFileName(".gitignore"))
    assertEquals("ไฟล์", titleFromFileName(""))
    assertEquals("ไฟล์", titleFromFileName("   "))
    assertEquals("ไฟล์", titleFromFileName("   .txt"))

    val longName = "${"ก".repeat(PageRules.MAX_TITLE_CHARS + 20)}.docx"
    val titled = titleFromFileName(longName)
    assertEquals(PageRules.MAX_TITLE_CHARS, titled.length)
    assertEquals("ก".repeat(PageRules.MAX_TITLE_CHARS), titled)
  }

  @Test fun titleFromFileNameDoesNotSplitSurrogatePairAtCap() {
    val prefix = "a".repeat(PageRules.MAX_TITLE_CHARS - 1)
    val emoji = "\uD83D\uDE00"
    assertEquals(prefix, titleFromFileName("$prefix$emoji.txt"))
  }

  @Test fun formatImportToastFormatsAddedAndPartialFailureSummaries() {
    assertEquals("เพิ่ม 3 ไฟล์", formatImportToast(BatchImportOutput(added = 3, tooLarge = 0, unreadable = 0, notSaved = 0)))
    assertEquals(
      "เพิ่ม 3 ไฟล์ · ข้าม 1 (ใหญ่เกิน 20 MB)",
      formatImportToast(BatchImportOutput(added = 3, tooLarge = 1, unreadable = 0, notSaved = 0)),
    )
    assertEquals(
      "เพิ่ม 2 ไฟล์ · เปิดไม่ได้ 1",
      formatImportToast(BatchImportOutput(added = 2, tooLarge = 0, unreadable = 1, notSaved = 0)),
    )
    assertEquals(
      "เพิ่ม 2 ไฟล์ · ข้าม 1 (ใหญ่เกิน 20 MB) · บันทึกไม่สำเร็จ 1",
      formatImportToast(BatchImportOutput(added = 2, tooLarge = 1, unreadable = 0, notSaved = 1)),
    )
  }

  @Test fun formatImportToastFormatsAllFailedAndEmptyBatches() {
    assertEquals("ไฟล์ใหญ่เกิน 20 MB", formatImportToast(BatchImportOutput(added = 0, tooLarge = 1, unreadable = 0, notSaved = 0)))
    assertEquals("เปิดไฟล์นี้ไม่ได้", formatImportToast(BatchImportOutput(added = 0, tooLarge = 0, unreadable = 1, notSaved = 0)))
    assertEquals("เปิดไม่ได้ 3 ไฟล์", formatImportToast(BatchImportOutput(added = 0, tooLarge = 0, unreadable = 3, notSaved = 0)))
    assertEquals("แนบไฟล์ไม่สำเร็จ ลองอีกครั้ง", formatImportToast(BatchImportOutput(added = 0, tooLarge = 0, unreadable = 0, notSaved = 2)))
    assertEquals("แนบไฟล์ไม่สำเร็จ ลองอีกครั้ง", formatImportToast(BatchImportOutput(added = 0, tooLarge = 1, unreadable = 1, notSaved = 1)))
    assertEquals("ไม่ได้เพิ่มไฟล์", formatImportToast(BatchImportOutput(added = 0, tooLarge = 0, unreadable = 0, notSaved = 0)))
  }
}
