package com.bbpillow.haku.action

import com.bbpillow.haku.network.external.A2aTaskMode
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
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
  fun followGivesUpWhenThePcNeverAnswers() = runTest {
    assertEquals(PcTaskFollow.LOST_MESSAGE, PcTaskFollow.await("t1", { null }, { null }))
  }

  @Test
  fun aFailureSaysWhyAndACutResultSaysWhereTheRestIs() {
    assertTrue("หมดโควตา" in PcTaskFollow.message(task(A2aTaskState.FAILED, error = "หมดโควตา"), null))
    assertTrue("หน้างานบนคอม" in PcTaskFollow.message(task(A2aTaskState.DONE, preview = "ต้น", chars = 900), null))
  }
}
