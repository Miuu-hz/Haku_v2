package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskStateStore
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalToolOutput
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class A2aQuestionControllerTest {
  private val testMainExecutor = Executors.newSingleThreadExecutor()
  private val testMainDispatcher = testMainExecutor.asCoroutineDispatcher()

  private val taskHex = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
  private val questionHex = "fedcba9876543210fedcba9876543210"

  @AfterTest
  fun tearDown() {
    testMainExecutor.shutdownNow()
  }

  private fun controller(
    store: A2aTaskStateStore = A2aTaskStateStore(),
    cancelled: MutableList<String?> = CopyOnWriteArrayList(),
    logs: MutableList<String> = CopyOnWriteArrayList(),
    send: suspend (String) -> PcLinkTaskRpcResult,
  ) = A2aTaskController(
    sendRpc = { payload -> send(String(payload, Charsets.UTF_8)) },
    hasActiveSession = { true },
    isConnectionEnabled = { true },
    stateStore = store,
    mainDispatcher = testMainDispatcher,
    onCancelQuestionNotification = { cancelled += it },
    log = { logs += it },
  )

  private fun ok(json: String) = PcLinkTaskRpcResult.Ok(json.toByteArray(Charsets.UTF_8))

  @Test
  fun answerByOptionSendsChoiceIndexAndClearsSheet() = runBlocking {
    val sent = CopyOnWriteArrayList<String>()
    val cancelled = CopyOnWriteArrayList<String?>()
    val c = controller(cancelled = cancelled) { body ->
      when {
        body.contains(""""op":"question.get"""") -> ok(questionGetJson(taskHex, questionHex))
        body.contains(""""op":"question.answer"""") -> { sent += body; ok(taskResponseJson(taskHex, "running")) }
        else -> error("unexpected: $body")
      }
    }
    assertNotNull(withTimeout(2_000) { c.loadQuestionDetail(taskHex, questionHex) })
    assertEquals(A2aTaskState.WAITING_ANSWER, c.state.value.tasks.single().state)
    assertTrue(c.state.value.questionReceivedAtMs != 0L)

    val task = withTimeout(2_000) { c.answerQuestion(taskHex, questionHex, choiceIndex = 1) }
    assertNotNull(task)
    assertEquals(A2aTaskState.RUNNING, task.state)
    assertEquals(1, sent.size)
    assertTrue(sent[0].contains(""""choiceIndex":1"""))
    assertFalse(sent[0].contains(""""text""""))
    assertNull(c.state.value.activeQuestionDetail)
    assertNull(c.state.value.respondingQuestionId)
    assertTrue(questionHex in cancelled)
  }

  @Test
  fun answerByTextSendsTextAndRejectsBadInput() = runBlocking {
    val sent = CopyOnWriteArrayList<String>()
    val c = controller { body ->
      when {
        body.contains(""""op":"question.get"""") -> ok(questionGetJson(taskHex, questionHex))
        body.contains(""""op":"question.answer"""") -> { sent += body; ok(taskResponseJson(taskHex, "running")) }
        else -> error("unexpected: $body")
      }
    }
    assertNotNull(withTimeout(2_000) { c.loadQuestionDetail(taskHex, questionHex) })
    assertNull(c.answerQuestion(taskHex, questionHex, text = "  "), "blank text")
    assertNull(c.answerQuestion(taskHex, questionHex, text = "x".repeat(1001)), "too long")
    assertNull(c.answerQuestion(taskHex, questionHex, choiceIndex = 9), "index out of range")
    assertNull(c.answerQuestion(taskHex, questionHex, choiceIndex = 0, text = "a"), "both given")
    assertNull(c.answerQuestion(taskHex, questionHex), "none given")
    assertTrue(sent.isEmpty())
    assertNotNull(withTimeout(2_000) { c.answerQuestion(taskHex, questionHex, text = "ใช่ ทำเลย") })
    assertEquals(1, sent.size)
    assertTrue(sent[0].contains(""""text":"ใช่ ทำเลย""""))
  }

  @Test
  fun doubleTapSendsOnce() = runBlocking {
    val count = AtomicInteger(0)
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val c = controller { body ->
      when {
        body.contains(""""op":"question.get"""") -> ok(questionGetJson(taskHex, questionHex))
        else -> {
          count.incrementAndGet()
          entered.complete(Unit)
          release.await()
          ok(taskResponseJson(taskHex, "running"))
        }
      }
    }
    assertNotNull(withTimeout(2_000) { c.loadQuestionDetail(taskHex, questionHex) })
    val first = async(Dispatchers.Default) { c.answerQuestion(taskHex, questionHex, choiceIndex = 0) }
    withTimeout(2_000) { entered.await() }
    assertNull(withTimeout(2_000) { c.answerQuestion(taskHex, questionHex, choiceIndex = 1) })
    release.complete(Unit)
    assertNotNull(withTimeout(2_000) { first.await() })
    assertEquals(1, count.get())
  }

  @Test
  fun mismatchedIdsAreIgnored() = runBlocking {
    val otherQuestion = "11111111111111111111111111111111"
    val otherTask = "22222222222222222222222222222222"
    val replies = ArrayDeque(
      listOf(
        questionGetJson(taskHex, otherQuestion), // wrong question
        questionGetJson(otherTask, questionHex), // wrong task
      ),
    )
    val c = controller { ok(replies.removeFirst()) }
    assertNull(withTimeout(2_000) { c.loadQuestionDetail(taskHex, questionHex) })
    assertNull(withTimeout(2_000) { c.loadQuestionDetail(taskHex, questionHex) })
    assertNull(c.state.value.activeQuestionDetail)
    assertTrue(c.state.value.loadingQuestionIds.isEmpty())
  }

  @Test
  fun clearWhileAnsweringDropsTheReply() = runBlocking {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val c = controller { body ->
      if (body.contains(""""op":"question.get"""")) {
        ok(questionGetJson(taskHex, questionHex))
      } else {
        entered.complete(Unit)
        release.await()
        ok(taskResponseJson(taskHex, "running"))
      }
    }
    assertNotNull(withTimeout(2_000) { c.loadQuestionDetail(taskHex, questionHex) })
    val reply = async(Dispatchers.Default) { c.answerQuestion(taskHex, questionHex, choiceIndex = 0) }
    withTimeout(2_000) { entered.await() }
    c.clear()
    release.complete(Unit)
    assertNull(withTimeout(2_000) { reply.await() })
    withContext(testMainDispatcher) {}
    assertTrue(c.state.value.tasks.isEmpty())
    assertNull(c.state.value.activeQuestionDetail)
    assertNull(c.state.value.respondingQuestionId)
  }

  @Test
  fun expiredAnswerRefreshesTaskAndShowsRealState() = runBlocking {
    val statusCalls = AtomicInteger(0)
    val cancelled = CopyOnWriteArrayList<String?>()
    val c = controller(cancelled = cancelled) { body ->
      when {
        body.contains(""""op":"question.get"""") -> ok(questionGetJson(taskHex, questionHex))
        body.contains(""""op":"question.answer"""") ->
          ok("""{"v":1,"ok":false,"error":{"code":"question_expired","message":""}}""")
        body.contains(""""op":"task.status"""") -> { statusCalls.incrementAndGet(); ok(taskResponseJson(taskHex, "running")) }
        else -> error("unexpected: $body")
      }
    }
    assertNotNull(withTimeout(2_000) { c.loadQuestionDetail(taskHex, questionHex) })
    assertNull(withTimeout(2_000) { c.answerQuestion(taskHex, questionHex, choiceIndex = 0) })
    assertEquals(1, statusCalls.get())
    assertNull(c.state.value.activeQuestionDetail)
    assertEquals(A2aTaskState.RUNNING, c.state.value.tasks.single().state)
    assertEquals("คำถามนี้หมดเวลาหรือถูกตอบไปแล้ว", c.state.value.error)
    assertTrue(questionHex in cancelled)
  }

  @Test
  fun logsCarryNoQuestionOrAnswerText() = runBlocking {
    val logs = CopyOnWriteArrayList<String>()
    val secretQuestion = "SECRET_QUESTION_TEXT_77"
    val secretOption = "SECRET_OPTION_A"
    val secretAnswer = "SECRET_ANSWER_TEXT_99"
    val c = controller(logs = logs) { body ->
      when {
        body.contains(""""op":"question.get"""") ->
          ok(questionGetJson(taskHex, questionHex, text = secretQuestion, options = listOf(secretOption, "ไม่")))
        body.contains(""""op":"question.answer"""") -> ok(taskResponseJson(taskHex, "running"))
        else -> error("unexpected: $body")
      }
    }
    c.onQuestionWakeup(taskHex, questionHex)
    assertNotNull(withTimeout(2_000) { c.loadQuestionDetail(taskHex, questionHex) })
    assertNotNull(withTimeout(2_000) { c.answerQuestion(taskHex, questionHex, text = secretAnswer) })
    withContext(testMainDispatcher) {}
    val joined = logs.joinToString("\n")
    assertTrue(joined.isNotEmpty())
    for (secret in listOf(secretQuestion, secretOption, secretAnswer)) {
      assertFalse(joined.contains(secret), "logs must not contain $secret")
    }
  }

  @Test
  fun questionNotifyPushValidatesHex32AndSkipsMcp() {
    val mcpCalled = AtomicBoolean(false)
    val seen = CopyOnWriteArrayList<Pair<String, String>>()
    fun dispatch(raw: String) = dispatchPcLinkJsonRpc(
      body = raw.toByteArray(Charsets.UTF_8),
      versionName = "0.0.8",
      callTool = { _, _ -> mcpCalled.set(true); ExternalToolOutput(ExternalOutcome.OK, "ok") },
      onApprovalNotify = { _, _, _, _ -> error("not an approval") },
      onQuestionNotify = { t, q -> seen += t to q },
    )

    val resp = dispatch(
      """{"jsonrpc":"2.0","id":"q1","method":"haku/a2a_question_notify","params":{"taskId":"$taskHex","questionId":"$questionHex"}}""",
    )
    assertFalse(mcpCalled.get())
    assertEquals(200, resp.status)
    val parsed = Json.parseToJsonElement(resp.body).jsonObject
    assertEquals("q1", parsed["id"]!!.jsonPrimitive.content)
    assertTrue(parsed["result"]!!.jsonObject["ok"]!!.jsonPrimitive.boolean)
    assertEquals(listOf(taskHex to questionHex), seen.toList())

    seen.clear()
    val bad = listOf(
      """{"jsonrpc":"2.0","id":"b1","method":"haku/a2a_question_notify","params":{"taskId":"nope","questionId":"$questionHex"}}""",
      """{"jsonrpc":"2.0","id":"b2","method":"haku/a2a_question_notify","params":{"taskId":"$taskHex","questionId":"${questionHex.uppercase()}"}}""",
      """{"jsonrpc":"2.0","id":"b3","method":"haku/a2a_question_notify","params":{"taskId":"$taskHex"}}""",
      """{"jsonrpc":"2.0","id":"b4","method":"haku/a2a_question_notify"}""",
    )
    for (raw in bad) {
      val r = dispatch(raw)
      assertEquals(-32602, Json.parseToJsonElement(r.body).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
    }
    assertTrue(seen.isEmpty())
    assertEquals(202, dispatch("""{"jsonrpc":"2.0","method":"haku/a2a_question_notify","params":{}}""").status)
  }

  private fun taskResponseJson(taskId: String, state: String): String =
    """{"v":1,"ok":true,"task":${taskSummaryJson(taskId, state)}}"""

  private fun taskSummaryJson(taskId: String, state: String): String {
    val pq = if (state == "waiting_answer") {
      """{"questionId":"$questionHex","createdAtMs":1797120000000,"expiresAtMs":1797120300000}"""
    } else {
      "null"
    }
    return """{"taskId":"$taskId","clientTaskId":null,"state":"$state","proposalState":"none","title":"งานทดสอบ","createdAtMs":1797120000000,"startedAtMs":null,"finishedAtMs":null,"outputChars":0,"preview":"","errorCode":null,"errorMessage":null,"proposalMessage":null,"queuePosition":0,"mode":"think","workspaceName":null,"pendingApproval":null,"approvalCount":0,"pendingQuestion":$pq,"questionCount":${if (pq == "null") 0 else 1}}"""
  }

  private fun questionGetJson(
    taskId: String,
    questionId: String,
    text: String = "ทำต่อไหม",
    options: List<String> = listOf("ใช่", "ไม่"),
  ): String {
    val opts = options.joinToString(",") { "\"$it\"" }
    return """{"v":1,"ok":true,"task":${taskSummaryJson(taskHex, "waiting_answer")},"question":{"questionId":"$questionId","taskId":"$taskId","text":"$text","options":[$opts],"allowFreeText":true,"createdAtMs":1797120000000,"expiresAtMs":1797120300000}}"""
  }
}
