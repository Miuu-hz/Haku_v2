package com.bbpillow.haku.page

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.skill.ToolSource
import com.bbpillow.haku.surface.chat.AppointmentProposal
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import com.bbpillow.haku.surface.chat.ChatCitation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NotesFallbackTest {
  private val cite = ChatCitation(
    label = "[1]",
    day = null,
    text = "รหัสตู้",
    atEpochMs = 0L,
    source = MemoryRef(MemoryLevel.PAGE, "p-1", ""),
  )

  private fun answer(
    text: String,
    question: String = "รหัสตู้ ZZ-E2E คืออะไร",
    citations: List<ChatCitation> = emptyList(),
    source: ChatAnswerSource = ChatAnswerSource.GENERAL,
    actionId: String? = null,
    appointment: AppointmentProposal? = null,
    stopped: Boolean = false,
    toolSource: ToolSource? = null,
  ) = ChatAnswerOutput(
    question = question,
    text = text,
    citations = citations,
    source = source,
    appointment = appointment,
    actionId = actionId,
    stopped = stopped,
    toolSource = toolSource,
  )

  @Test fun shouldTryTrueForGeneralUnsureAnswerWithNoCitations() {
    val markers = listOf("ไม่แน่ใจ", "ไม่ทราบ", "ไม่มีข้อมูล", "ไม่พบ", "ไม่มีบันทึก", "ไม่รู้")
    for (marker in markers) {
      assertTrue(NotesFallback.shouldTry("รหัสตู้ ZZ-E2E คืออะไร", answer("ขออภัย ฉัน$marker")))
    }
  }

  @Test fun shouldTryFalseForConfidentAnswer() {
    assertFalse(NotesFallback.shouldTry("กรุงเทพอยู่ภาคไหน", answer("กรุงเทพอยู่ภาคกลาง")))
  }

  @Test fun shouldTryFalseWhenCitationsNonEmpty() {
    assertFalse(NotesFallback.shouldTry("รหัสตู้ ZZ-E2E คืออะไร", answer("ไม่แน่ใจ", citations = listOf(cite))))
  }

  @Test fun shouldTryFalseWhenActionIdSet() {
    assertFalse(NotesFallback.shouldTry("รหัสตู้ ZZ-E2E คืออะไร", answer("ไม่แน่ใจ", actionId = "act-1")))
  }

  @Test fun shouldTryFalseWhenAppointmentSet() {
    val proposal = AppointmentProposal("นัดหมอ", 0L, 1L, "จ 1 ม.ค.", "10:00–11:00")
    assertFalse(NotesFallback.shouldTry("นัดหมอ", answer("ไม่แน่ใจ", appointment = proposal)))
  }

  @Test fun shouldTryFalseWhenToolSourceSet() {
    val tool = ToolSource("svc|tool|", "svc", 0L, 1L, false)
    assertFalse(NotesFallback.shouldTry("ยอดขายวันนี้", answer("ไม่มีข้อมูล", toolSource = tool)))
  }

  @Test fun shouldTryFalseWhenStopped() {
    assertFalse(NotesFallback.shouldTry("รหัสตู้ ZZ-E2E คืออะไร", answer("ไม่แน่ใจ", stopped = true)))
  }

  @Test fun shouldTryFalseForMentionQuestion() {
    assertFalse(NotesFallback.shouldTry("@ai รหัสตู้ ZZ-E2E คืออะไร", answer("ไม่แน่ใจ")))
    assertFalse(NotesFallback.shouldTry("  @ai รหัสตู้ ZZ-E2E คืออะไร", answer("ไม่แน่ใจ")))
  }

  @Test fun pickReturnsNotesWhenCitedAndRealText() {
    val original = answer("ไม่แน่ใจ")
    val notes = answer("รหัสตู้คือ 4829 [1]", citations = listOf(cite), source = ChatAnswerSource.MODEL)
    assertEquals(notes, NotesFallback.pick(original, notes))
  }

  @Test fun pickReturnsOriginalWhenNotesNull() {
    val original = answer("ไม่แน่ใจ")
    assertEquals(original, NotesFallback.pick(original, null))
  }

  @Test fun pickReturnsOriginalWhenNotesCitationsEmpty() {
    val original = answer("ไม่แน่ใจ")
    val notes = answer("รหัสตู้คือ 4829", citations = emptyList(), source = ChatAnswerSource.MODEL)
    assertEquals(original, NotesFallback.pick(original, notes))
  }

  @Test fun pickReturnsOriginalWhenNotesSayNoDataEvenWithCitations() {
    val original = answer("ไม่แน่ใจ")
    val noData = answer("ไม่มีข้อมูลเรื่องนี้ในหมวด โน้ตทั้งหมด", citations = listOf(cite), source = ChatAnswerSource.MODEL)
    val overviewNoData = answer("  ยังไม่มีข้อมูลในหมวด โน้ตทั้งหมด", citations = listOf(cite), source = ChatAnswerSource.MODEL)
    val midNoData = answer("จากหน้านี้ ไม่มีข้อมูลเรื่องนี้ [1]", citations = listOf(cite), source = ChatAnswerSource.MODEL)
    assertEquals(original, NotesFallback.pick(original, noData))
    assertEquals(original, NotesFallback.pick(original, overviewNoData))
    assertEquals(original, NotesFallback.pick(original, midNoData))
  }

  @Test fun pickKeepsOriginalWhenTheNotesAnswerSaysItFoundNothing() {
    val original = ChatAnswerOutput("q", "ไม่แน่ใจค่ะ", emptyList(), ChatAnswerSource.GENERAL)
    for (t in listOf("ตอบจากเอกสารไม่ได้ในรอบนี้ แตะที่มาด้านล่างเพื่ออ่านเอง", "ฉันไม่พบข้อมูลคำตอบสำหรับคำถามนี้ในหมวด โน้ตทั้งหมด")) {
      assertSame(original, NotesFallback.pick(original, ChatAnswerOutput("q", t, listOf(cite), ChatAnswerSource.MODEL)))
    }
  }
}
