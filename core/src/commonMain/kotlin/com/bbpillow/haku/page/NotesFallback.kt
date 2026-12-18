package com.bbpillow.haku.page

import com.bbpillow.haku.surface.chat.ChatAnswerOutput

/** Falls back to all note pages when the normal answer is a "don't know" (markers from the 18 Dec Fold5 test where the general path answered "ไม่แน่ใจ" for a note fact). */
object NotesFallback {
  private val NO_ANSWER = listOf("ไม่แน่ใจ", "ไม่ทราบ", "ไม่มีข้อมูล", "ไม่พบ", "ไม่มีบันทึก", "ไม่รู้")

  /** True when [answer] is an uncited "don't know" from the 18 Dec Fold5 test markers, with no card, tool, stop, or `@` mention. */
  fun shouldTry(question: String, answer: ChatAnswerOutput): Boolean {
    if (answer.actionId != null || answer.appointment != null || answer.toolSource != null || answer.stopped) return false
    if (answer.citations.isNotEmpty()) return false
    if (question.trimStart().startsWith("@")) return false
    return NO_ANSWER.any { it in answer.text }
  }

  /** Returns [notes] only when it cites at least one page and gives a real answer rather than a no-data marker (18 Dec Fold5 test). */
  fun pick(original: ChatAnswerOutput, notes: ChatAnswerOutput?): ChatAnswerOutput {
    if (notes == null || notes.citations.isEmpty()) return original
    val trimmed = notes.text.trim()
    // a "can't find it" notes answer still carries citations (Fold5 18 Dec: "ตอบจากเอกสารไม่ได้ในรอบนี้…", "ฉันไม่พบข้อมูล…")
    if (trimmed.startsWith("ยังไม่มีข้อมูล") || NO_ANSWER.any { it in trimmed } || "ตอบจากเอกสารไม่ได้" in trimmed) {
      return original
    }
    return notes
  }
}
