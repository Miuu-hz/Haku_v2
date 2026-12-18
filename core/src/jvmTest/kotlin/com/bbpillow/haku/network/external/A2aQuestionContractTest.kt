package com.bbpillow.haku.network.external

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class A2aQuestionContractTest {
  private val tid = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
  private val qid = "0123456789abcdef0123456789abcdef"

  private fun taskJson(
    state: String = "waiting_answer",
    extra: String = "\"pendingQuestion\":{\"questionId\":\"$qid\",\"createdAtMs\":1797120000000,\"expiresAtMs\":1797120300000},\"questionCount\":1",
  ) = "{\"taskId\":\"$tid\",\"state\":\"$state\",\"proposalState\":\"none\",\"title\":\"x\",\"createdAtMs\":1," +
    "\"outputChars\":0,\"preview\":\"\",\"queuePosition\":0" + (if (extra.isEmpty()) "" else ",$extra") + "}"

  private fun questionJson(
    questionId: String = qid,
    taskId: String = tid,
    text: String = "ใช้ไฟล์ไหน?",
    options: String = "[\"a\",\"b\"]",
    allow: String = "true",
  ) = "{\"questionId\":\"$questionId\",\"taskId\":\"$taskId\",\"text\":\"$text\",\"options\":$options," +
    "\"allowFreeText\":$allow,\"createdAtMs\":1797120000000,\"expiresAtMs\":1797120300000}"

  private fun response(question: String = questionJson(), task: String = taskJson()) =
    "{\"v\":1,\"ok\":true,\"task\":$task,\"question\":$question}"

  @Test fun waitingAnswerStateIsActiveAndNotTerminal() {
    assertEquals(A2aTaskState.WAITING_ANSWER, A2aTaskState.fromWire("waiting_answer"))
    assertTrue(A2aTaskState.WAITING_ANSWER.isActive)
    assertFalse(A2aTaskState.WAITING_ANSWER.isTerminal)
    assertEquals("question.get", A2aTaskLimits.OP_QUESTION_GET)
    assertEquals("question.answer", A2aTaskLimits.OP_QUESTION_ANSWER)
    assertEquals("question_expired", A2aTaskLimits.ERROR_QUESTION_EXPIRED)
  }

  @Test fun requestsEncodeExpectedShape() {
    val get = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeQuestionGetRequest(tid, qid)))
    assertEquals(mapOf<String, Any?>("v" to 1L, "op" to "question.get", "taskId" to tid, "questionId" to qid), get)

    val choice = assertNotNull(
      A2aTaskJson.parseJsonObject(A2aTaskJson.encodeQuestionAnswerRequest(tid, qid, choiceIndex = 2)),
    )
    assertEquals(2L, choice["choiceIndex"])
    assertFalse(choice.containsKey("text"))

    val free = assertNotNull(
      A2aTaskJson.parseJsonObject(A2aTaskJson.encodeQuestionAnswerRequest(tid, qid, text = "ตอบ \"x\"\n😀")),
    )
    assertEquals("ตอบ \"x\"\n😀", free["text"])
    assertFalse(free.containsKey("choiceIndex"))
    assertEquals("question.answer", free["op"])
  }

  @Test fun answerRequestRequiresExactlyOneValidAnswer() {
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeQuestionAnswerRequest(tid, qid) }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeQuestionAnswerRequest(tid, qid, 0, "x") }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeQuestionAnswerRequest(tid, qid, choiceIndex = -1) }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeQuestionAnswerRequest(tid, qid, text = "") }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeQuestionAnswerRequest(tid, qid, text = "a".repeat(1001)) }
    assertNotNull(A2aTaskJson.encodeQuestionAnswerRequest(tid, qid, text = "a".repeat(1000)))
  }

  @Test fun decodesQuestionDetailAndTaskSummaryExtras() {
    val out = assertIs<A2aTaskRpcOutput.QuestionDetail>(A2aTaskJson.decodeResponse(response()))
    assertEquals(A2aTaskState.WAITING_ANSWER, out.task.state)
    assertEquals(1, out.task.questionCount)
    assertEquals(A2aQuestionSummaryRecord(qid, 1797120000000L, 1797120300000L), out.task.pendingQuestion)
    assertEquals(
      A2aQuestionDetailRecord(qid, tid, "ใช้ไฟล์ไหน?", listOf("a", "b"), true, 1797120000000L, 1797120300000L),
      out.question,
    )
    val noOptions = assertIs<A2aTaskRpcOutput.QuestionDetail>(
      A2aTaskJson.decodeResponse(response(questionJson(options = "[]", allow = "false"))),
    )
    assertTrue(noOptions.question.options.isEmpty())
    assertFalse(noOptions.question.allowFreeText)
  }

  @Test fun absentQuestionFieldsDecodeAsNullAndZero() {
    val out = assertIs<A2aTaskRpcOutput.Task>(
      A2aTaskJson.decodeResponse("{\"v\":1,\"ok\":true,\"task\":${taskJson(state = "done", extra = "")}}"),
    )
    assertNull(out.task.pendingQuestion)
    assertEquals(0, out.task.questionCount)
    val explicitNull = assertIs<A2aTaskRpcOutput.Task>(
      A2aTaskJson.decodeResponse(
        "{\"v\":1,\"ok\":true,\"task\":${taskJson(state = "running", extra = "\"pendingQuestion\":null")}}",
      ),
    )
    assertNull(explicitNull.task.pendingQuestion)
  }

  @Test fun questionDecodeFailsClosed() {
    val long = "a".repeat(1001)
    val bad = listOf(
      response(questionJson(questionId = "ABCDEF0123456789abcdef0123456789")),
      response(questionJson(questionId = "short")),
      response(questionJson(taskId = "t1")),
      response(questionJson(taskId = "f".repeat(32))), // other task than summary
      response(questionJson(text = long)),
      response(questionJson(text = "")),
      response(questionJson(options = "[\"1\",\"2\",\"3\",\"4\",\"5\"]")),
      response(questionJson(options = "[\"${"o".repeat(81)}\"]")),
      response(questionJson(options = "[\"\"]")),
      response(questionJson(options = "[1]")),
      response(questionJson(options = "\"a\"")),
      response(questionJson(allow = "\"true\"")),
      response(task = taskJson(extra = "\"pendingQuestion\":{\"questionId\":\"zz\",\"createdAtMs\":1,\"expiresAtMs\":2}")),
      response(task = taskJson(extra = "\"questionCount\":-1")),
      "{\"v\":1,\"ok\":true,\"question\":${questionJson()}}", // no task
      "{\"v\":1,\"ok\":true,\"task\":${taskJson()},\"question\":null}",
      "{\"v\":1,\"ok\":true,\"task\":${taskJson()},\"question\":${questionJson()},\"resultText\":\"x\"}",
    )
    for (raw in bad) assertNull(A2aTaskJson.decodeResponse(raw), raw)
    // boundaries accepted
    assertNotNull(A2aTaskJson.decodeResponse(response(questionJson(text = "a".repeat(1000)))))
    assertNotNull(
      A2aTaskJson.decodeResponse(response(questionJson(options = "[\"1\",\"2\",\"3\",\"${"o".repeat(80)}\"]"))),
    )
  }

  @Test fun questionTextAndOptionsGoThroughDisplaySafe() {
    val out = assertIs<A2aTaskRpcOutput.QuestionDetail>(
      A2aTaskJson.decodeResponse(response(questionJson(text = "a\\u202Eb", options = "[\"x\\u200By\"]"))),
    )
    assertEquals("a\uFFFDb", out.question.text)
    assertEquals(listOf("x\uFFFDy"), out.question.options)
  }

  @Test fun questionExpiredErrorDecodes() {
    val out = assertIs<A2aTaskRpcOutput.Error>(
      A2aTaskJson.decodeResponse("{\"v\":1,\"ok\":false,\"error\":{\"code\":\"question_expired\",\"message\":\"m\"}}"),
    )
    assertEquals(A2aTaskLimits.ERROR_QUESTION_EXPIRED, out.error.code)
  }

  @Test fun stateStoreHoldsQuestionOnlyWhileWaitingAnswerWithMatchingId() {
    val store = A2aTaskStateStore()
    val summary = A2aQuestionSummaryRecord(qid, 1L, 2L)
    val detail = A2aQuestionDetailRecord(qid, tid, "q", listOf("a"), true, 1L, 2L)
    val waiting = A2aTaskSummaryRecord(
      taskId = tid, state = A2aTaskState.WAITING_ANSWER, title = "t", createdAtMs = 1L, pendingQuestion = summary,
    )
    assertTrue(waiting.state.isActive)

    store.putActiveQuestionDetail(detail) // unknown task
    assertNull(store.activeQuestionDetail())

    store.mergeTask(waiting.copy(state = A2aTaskState.RUNNING, pendingQuestion = null))
    store.putActiveQuestionDetail(detail)
    assertNull(store.activeQuestionDetail())

    store.mergeTask(waiting.copy(pendingQuestion = summary.copy(questionId = "f".repeat(32))))
    store.putActiveQuestionDetail(detail)
    assertNull(store.activeQuestionDetail())

    store.mergeTask(waiting)
    assertTrue(store.hasActiveTasks())
    store.putActiveQuestionDetail(detail)
    assertEquals(detail, store.activeQuestionDetail())
    assertEquals(detail, store.activeQuestionDetailFlow.value)

    // new question on same task invalidates the cached one
    store.mergeTask(waiting.copy(pendingQuestion = summary.copy(questionId = "e".repeat(32))))
    assertNull(store.activeQuestionDetail())

    store.mergeTask(waiting)
    store.putActiveQuestionDetail(detail)
    store.mergeTask(waiting.copy(state = A2aTaskState.RUNNING, pendingQuestion = null))
    assertNull(store.activeQuestionDetail())

    store.mergeTask(waiting)
    store.putActiveQuestionDetail(detail)
    assertNotNull(store.activeQuestionDetail())
    store.clear()
    assertNull(store.activeQuestionDetail())
    assertNull(store.activeQuestionDetailFlow.value)
  }
}
