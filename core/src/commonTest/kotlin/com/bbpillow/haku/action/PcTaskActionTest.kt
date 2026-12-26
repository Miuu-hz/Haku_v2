package com.bbpillow.haku.action

import com.bbpillow.haku.network.external.A2aFileRef
import com.bbpillow.haku.network.external.A2aTaskMode
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import com.bbpillow.haku.network.external.PcSectionTurn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PcTaskActionTest {
  private fun task(state: A2aTaskState, error: String? = null, preview: String = "", chars: Int = 0) =
    A2aTaskSummaryRecord(taskId = "t1", state = state, title = "ร่างอีเมล", createdAtMs = 0, errorMessage = error, preview = preview, outputChars = chars)

  @Test
  fun nothingIsSentBeforeTheCardIsConfirmedAndARetryKeepsTheSameTaskId() = runTest {
    val sent = mutableListOf<A2aTaskStartInput>()
    var error: String? = "คอมออฟไลน์"
    val gate = DefaultActionGate(listOf(PcTaskActionHandler { sent += it; error }), {}, { 0L }, { "p${sent.size}" })
    val request = PcTaskArgs.toRequest("สรุปไฟล์", "PC บ้าน", "c-1")

    val card = assertIs<ActionDecision.AwaitingUser>(gate.submit(request)).proposal
    assertTrue(sent.isEmpty())
    assertEquals("สรุปไฟล์", card.request.detail) // the exact text, not a summary

    assertEquals(ActionStatus.FAILED, gate.confirm(card.id)?.status)
    error = null
    assertEquals(ActionStatus.DONE, gate.confirm(card.id)?.status)
    assertEquals(listOf("c-1", "c-1"), sent.map { it.clientTaskId })
    assertEquals(A2aTaskMode.THINK, sent.last().mode)
  }

  @Test
  fun aContinuedTaskSaysSoOnTheCardAndPassesTheEarlierId() = runTest {
    val earlier = "a".repeat(32)
    val fresh = PcTaskArgs.toRequest("ต่อเลย", "PC บ้าน", "c-1")
    val next = PcTaskArgs.toRequest("ต่อเลย", "PC บ้าน", "c-2", earlier)
    assertEquals("ต่อเลย", next.detail)
    assertEquals("คุยต่อกับคอม · PC บ้าน", next.title)
    assertTrue("เรื่องใหม่" in next.warning.orEmpty())
    assertTrue(fresh.dedupeKey != next.dedupeKey)

    val sent = mutableListOf<A2aTaskStartInput>()
    val handler = PcTaskActionHandler { sent += it; null }
    handler.run(fresh.arguments)
    handler.run(next.arguments)
    assertEquals(listOf(null, earlier), sent.map { it.continueTaskId })
  }

  @Test
  fun blankPromptIsRefused() = runTest {
    val handler = PcTaskActionHandler { error("must not start") }
    assertFalse(handler.run(mapOf(PcTaskArgs.KEY_PROMPT to " ", PcTaskArgs.KEY_CLIENT_TASK_ID to "c")).ok)
  }

  @Test
  fun followWaitsThroughMissesThenReturnsTheFullText() = runTest {
    val polls = ArrayDeque(listOf(null, task(A2aTaskState.RUNNING), task(A2aTaskState.WAITING_APPROVAL), task(A2aTaskState.DONE)))
    val text = PcTaskFollow.await("t1", { polls.removeFirst() }, { "เรียนคุณเอ" })
    assertEquals("**ผลจากคอม · ร่างอีเมล**\n\nเรียนคุณเอ", text)
  }

  @Test
  fun aTaskThePcForgotEndsAtOnceAndAsksForNoResult() = runTest {
    val text = PcTaskFollow.await("t1", { PcTaskFollow.unknownToPc(it).copy(title = "ร่างอีเมล") }, { error("nothing to read") })
    assertTrue(text.startsWith("**งานบนคอมไม่สำเร็จ · ร่างอีเมล**") && "สั่งใหม่" in text)
  }

  @Test
  fun followGivesUpWhenThePcNeverAnswers() = runTest {
    assertEquals(PcTaskFollow.LOST_MESSAGE, PcTaskFollow.await("t1", { null }, { null }))
  }

  @Test
  fun aFailureSaysWhyAndACutResultSaysWhereTheRestIs() {
    assertTrue("หมดโควตา" in PcTaskFollow.message(task(A2aTaskState.FAILED, error = "หมดโควตา"), null))
    assertTrue("หน้างานบนคอม" in PcTaskFollow.message(task(A2aTaskState.DONE, preview = "ต้น", chars = 900), null))
  }

  @Test
  fun requestWithSectionAndFilesFormatsDetailWarningsDedupeKeyAndPassesToInput() = runTest {
    val secId = "a3f91c00112233445566778899aabbcc"
    val f1 = A2aFileRef("11".repeat(32), "bad|name\nline\r\nend.txt")
    val f2 = A2aFileRef("22".repeat(32), "photo.jpg")
    val lines = listOf("bad name line end.txt (12 KB)", "photo.jpg (300 KB)")

    val noFilesSection = PcTaskArgs.toRequest(
      prompt = "สรุปให้หน่อย",
      desktopName = "PC บ้าน",
      clientTaskId = "c-1",
      sectionId = secId,
    )
    assertEquals("สรุปให้หน่อย", noFilesSection.detail)
    assertTrue(noFilesSection.warning!!.startsWith("ข้อความด้านบนจะส่งไปให้ Claude ที่ PC บ้าน"))
    assertTrue(noFilesSection.warning!!.endsWith("คอมเก็บบทสนทนาและไฟล์ของเรื่องนี้ไว้แบบเข้ารหัสไม่เกิน 30 วันเพื่อให้คุยต่อได้ ลบเรื่องนี้แล้วคอมจะลบด้วย"))

    val withFilesFresh = PcTaskArgs.toRequest(
      prompt = "สรุปไฟล์นี้",
      desktopName = "PC บ้าน",
      clientTaskId = "c-2",
      sectionId = secId,
      files = listOf(f1, f2),
      fileLines = lines,
    )
    assertEquals("สรุปไฟล์นี้\n\nbad name line end.txt (12 KB)\nphoto.jpg (300 KB)", withFilesFresh.detail)
    assertTrue(withFilesFresh.warning!!.startsWith("ข้อความและไฟล์ด้านบนจะส่งไปให้ Claude ที่ PC บ้าน"))
    assertTrue(withFilesFresh.warning!!.endsWith("คอมเก็บบทสนทนาและไฟล์ของเรื่องนี้ไว้แบบเข้ารหัสไม่เกิน 30 วันเพื่อให้คุยต่อได้ ลบเรื่องนี้แล้วคอมจะลบด้วย"))
    assertEquals(secId, withFilesFresh.arguments[PcTaskArgs.KEY_SECTION_ID])
    assertEquals("${f1.fileId}|bad name line end.txt\n${f2.fileId}|photo.jpg", withFilesFresh.arguments[PcTaskArgs.KEY_FILES])
    assertTrue(f1.fileId in withFilesFresh.dedupeKey && f2.fileId in withFilesFresh.dedupeKey)
    assertTrue(withFilesFresh.dedupeKey != noFilesSection.dedupeKey)

    val withFilesContinue = PcTaskArgs.toRequest(
      prompt = "ดูเพิ่มอีกไฟล์",
      desktopName = "PC บ้าน",
      clientTaskId = "c-3",
      continueTaskId = "0f".repeat(16),
      sectionId = secId,
      files = listOf(f2),
      fileLines = listOf("photo.jpg"),
    )
    assertTrue(withFilesContinue.warning!!.startsWith("ข้อความและไฟล์ด้านบนจะส่งไปให้ Claude ที่ PC บ้าน"))
    assertTrue("เรื่องใหม่" in withFilesContinue.warning!!)
    assertTrue(withFilesContinue.warning!!.endsWith("คอมเก็บบทสนทนาและไฟล์ของเรื่องนี้ไว้แบบเข้ารหัสไม่เกิน 30 วันเพื่อให้คุยต่อได้ ลบเรื่องนี้แล้วคอมจะลบด้วย"))

    val sent = mutableListOf<A2aTaskStartInput>()
    val handler = PcTaskActionHandler { sent += it; null }
    assertTrue(handler.run(withFilesFresh.arguments).ok)
    val started = sent.single()
    assertEquals(secId, started.sectionId)
    assertEquals(
      listOf(A2aFileRef(f1.fileId, "bad name line end.txt"), A2aFileRef(f2.fileId, "photo.jpg")),
      started.files,
    )
  }

  @Test
  fun followMessageFormatsSyncedTurnsWithExistingHeadings() {
    val doneTurn = PcSectionTurn(
      seq = 1L,
      taskId = "t1",
      fromPc = true,
      state = A2aTaskState.DONE,
      title = "สรุปรายงาน",
      prompt = "สรุปที",
      resultText = "  ผลลัพธ์จากคอม  ",
      finishedAtMs = 100L,
    )
    assertEquals("**ผลจากคอม · สรุปรายงาน**\n\nผลลัพธ์จากคอม", PcTaskFollow.message(doneTurn))

    val stoppedTurn = doneTurn.copy(state = A2aTaskState.STOPPED, resultText = "บางส่วน", errorMessage = null)
    assertEquals("**งานบนคอมถูกหยุด · สรุปรายงาน**\n\nบางส่วน", PcTaskFollow.message(stoppedTurn))

    val failedTurn = doneTurn.copy(state = A2aTaskState.FAILED, resultText = null, errorMessage = "หมดเวลา")
    assertEquals("**งานบนคอมไม่สำเร็จ · สรุปรายงาน**\n\nหมดเวลา", PcTaskFollow.message(failedTurn))
  }
}
