package com.bbpillow.haku.page.attachment

import com.bbpillow.haku.page.PageRules

/** Outcome counts of importing multiple files into a category (one NOTE page per file). */
data class BatchImportOutput(
  val added: Int,
  val tooLarge: Int,
  val unreadable: Int,
  val notSaved: Int,
)

private const val DEFAULT_FILE_TITLE = "ไฟล์"
private const val MSG_TOO_LARGE = "ไฟล์ใหญ่เกิน 20 MB"
private const val MSG_UNREADABLE = "เปิดไฟล์นี้ไม่ได้"
private const val MSG_NOT_SAVED = "แนบไฟล์ไม่สำเร็จ ลองอีกครั้ง"

/** Builds a clean page title from [fileName] by stripping the last extension, trimming, and capping length. */
fun titleFromFileName(fileName: String): String {
  val stem = fileName.trim().substringBeforeLast('.').trim()
  val capped = stem.take(PageRules.MAX_TITLE_CHARS).trimEnd()
  val safe = if (capped.lastOrNull()?.isHighSurrogate() == true) capped.dropLast(1).trimEnd() else capped
  return safe.ifEmpty { DEFAULT_FILE_TITLE }
}

/** Formats a single Thai summary toast message for [out]. */
fun formatImportToast(out: BatchImportOutput): String {
  if (out.added > 0) {
    val parts = buildList {
      add("เพิ่ม ${out.added} ไฟล์")
      if (out.tooLarge > 0) add("ข้าม ${out.tooLarge} (ใหญ่เกิน 20 MB)")
      if (out.unreadable > 0) add("เปิดไม่ได้ ${out.unreadable}")
      if (out.notSaved > 0) add("บันทึกไม่สำเร็จ ${out.notSaved}")
    }
    return parts.joinToString(" · ")
  }
  val totalFailed = out.tooLarge + out.unreadable + out.notSaved
  return when {
    totalFailed == 0 -> "ไม่ได้เพิ่มไฟล์"
    out.tooLarge == totalFailed -> if (out.tooLarge == 1) MSG_TOO_LARGE else "$MSG_TOO_LARGE (${out.tooLarge} ไฟล์)"
    out.unreadable == totalFailed -> if (out.unreadable == 1) MSG_UNREADABLE else "เปิดไม่ได้ ${out.unreadable} ไฟล์"
    else -> MSG_NOT_SAVED
  }
}
