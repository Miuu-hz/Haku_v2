package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.A2aPageAttachmentOutput
import com.bbpillow.haku.network.external.A2aTaskAttachmentInput
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskStateStore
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class A2aTaskControllerTest {
  private val testMainExecutor = Executors.newSingleThreadExecutor()
  private val testMainDispatcher = testMainExecutor.asCoroutineDispatcher()

  @AfterTest
  fun tearDown() {
    testMainExecutor.shutdownNow()
  }

  @Test
  fun clearDuringInFlightReplyDropsReply() = runBlocking {
    val store = A2aTaskStateStore()
    val rpcEntered = CompletableDeferred<Unit>()
    val releaseRpc = CompletableDeferred<Unit>()

    val controller = A2aTaskController(
      sendRpc = {
        rpcEntered.complete(Unit)
        releaseRpc.await()
        PcLinkTaskRpcResult.Ok(taskResponseJson("t-late", "queued").toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
    )

    val startJob = launch(Dispatchers.Default) {
      val started = controller.startTask(
        A2aTaskStartInput(clientTaskId = "client-1", prompt = "ช่วยสรุปงาน"),
      )
      assertNull(started, "reply arriving after clear() must be dropped")
    }

    rpcEntered.await()
    controller.clear()
    // Ensure clear() posted onto testMainDispatcher executes before releasing RPC.
    withContext(testMainDispatcher) {}

    releaseRpc.complete(Unit)
    startJob.join()
    withContext(testMainDispatcher) {}

    assertTrue(controller.state.value.tasks.isEmpty())
    assertTrue(store.tasks().isEmpty())
    assertFalse(controller.state.value.starting)
    assertNull(controller.state.value.error)
  }

  @Test
  fun pollResultOlderThanStartTaskDoesNotRemoveNewTask() = runBlocking {
    val store = A2aTaskStateStore()
    val pollEntered = CompletableDeferred<Unit>()
    val releasePoll = CompletableDeferred<Unit>()

    val controller = A2aTaskController(
      sendRpc = { payload ->
        val body = String(payload, Charsets.UTF_8)
        when {
          body.contains(""""op":"task.status"""") -> {
            pollEntered.complete(Unit)
            releasePoll.await()
            // Snapshot taken before startTask completed: empty task list.
            PcLinkTaskRpcResult.Ok("""{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8))
          }
          body.contains(""""op":"task.start"""") -> {
            PcLinkTaskRpcResult.Ok(taskResponseJson("t-new", "queued").toByteArray(Charsets.UTF_8))
          }
          else -> error("unexpected payload: $body")
        }
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
    )

    val pollJob = launch(Dispatchers.Default) {
      val res = controller.refreshTasks(silent = true)
      assertNull(res, "stale poll must be skipped without overwriting newer state")
    }

    pollEntered.await()
    val started = controller.startTask(
      A2aTaskStartInput(clientTaskId = "client-2", prompt = "ร่างแผนงาน"),
    )
    assertNotNull(started)
    assertEquals(listOf("t-new"), controller.state.value.tasks.map { it.taskId })

    releasePoll.complete(Unit)
    pollJob.join()
    withContext(testMainDispatcher) {}

    assertEquals(listOf("t-new"), controller.state.value.tasks.map { it.taskId })
    assertEquals(listOf("t-new"), store.tasks().map { it.taskId })
  }

  @Test
  fun lockedAtSendAttachmentIsDroppedAndNotSent() = runBlocking {
    val rpcCalls = AtomicInteger(0)
    var currentAttachmentState: A2aPageAttachmentOutput = A2aPageAttachmentOutput.Locked("page-secret")

    val controller = A2aTaskController(
      sendRpc = {
        rpcCalls.incrementAndGet()
        PcLinkTaskRpcResult.Ok(taskResponseJson("t-should-not-exist", "queued").toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      preparePageAttachment = { currentAttachmentState },
      mainDispatcher = testMainDispatcher,
    )

    controller.setDraftAttachment(
      A2aPageAttachmentOutput.Ready(
        pageId = "page-secret",
        attachment = A2aTaskAttachmentInput(title = "ความลับ", text = "เนื้อหาลับ"),
      ),
    )
    withContext(testMainDispatcher) {}
    assertNotNull(controller.state.value.draftAttachment)

    var rejectedOutcome: A2aPageAttachmentOutput? = null
    val res = controller.startTask(
      input = A2aTaskStartInput(
        clientTaskId = "client-3",
        prompt = "สรุปให้หน่อย",
        attachment = A2aTaskAttachmentInput(title = "ความลับ", text = "เนื้อหาลับ"),
      ),
      attachmentPageId = "page-secret",
      onAttachmentRejected = { rejectedOutcome = it },
    )

    assertNull(res)
    assertEquals(0, rpcCalls.get(), "locked page must never reach sendRpc")
    assertNull(controller.state.value.draftAttachment, "stale locked attachment must be dropped")
    assertEquals(A2aTaskController.MSG_ATTACHMENT_LOCKED, controller.state.value.error)
    assertTrue(rejectedOutcome is A2aPageAttachmentOutput.Locked)

    // Same fail-closed guard for NotFound
    currentAttachmentState = A2aPageAttachmentOutput.NotFound("page-missing")
    controller.setDraftAttachment(
      A2aPageAttachmentOutput.Ready(
        pageId = "page-missing",
        attachment = A2aTaskAttachmentInput(title = "หาย", text = "ข้อความ"),
      ),
    )
    withContext(testMainDispatcher) {}
    val res2 = controller.startTask(
      input = A2aTaskStartInput(
        clientTaskId = "client-4",
        prompt = "สรุป",
        attachment = A2aTaskAttachmentInput(title = "หาย", text = "ข้อความ"),
      ),
    )
    assertNull(res2)
    assertEquals(0, rpcCalls.get())
    assertNull(controller.state.value.draftAttachment)
    assertEquals(A2aTaskController.MSG_ATTACHMENT_NOT_FOUND, controller.state.value.error)
  }

  @Test
  fun fetchedResultIsNeverPrunedByLaterPollAndFailureTracksFailedIds() = runBlocking {
    var nextReply: (ByteArray) -> PcLinkTaskRpcResult = { payload ->
      val body = String(payload, Charsets.UTF_8)
      when {
        body.contains(""""op":"task.result"""") -> PcLinkTaskRpcResult.Ok(
          taskResultResponseJson("t-old", "done", "ผลลัพธ์เต็มของงานเก่า").toByteArray(Charsets.UTF_8),
        )
        else -> PcLinkTaskRpcResult.Ok(
          """{"v":1,"ok":true,"tasks":[${taskSummaryJson("t-new", "running", 2000L)}]}""".toByteArray(Charsets.UTF_8),
        )
      }
    }

    val controller = A2aTaskController(
      sendRpc = { payload -> nextReply(payload) },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      mainDispatcher = testMainDispatcher,
    )

    val fetched = controller.fetchResult("t-old")
    assertNotNull(fetched)
    assertEquals("ผลลัพธ์เต็มของงานเก่า", controller.state.value.results["t-old"])

    // A later poll whose list no longer includes t-old must not drop t-old's cached result.
    val refreshed = controller.refreshTasks(silent = true)
    assertNotNull(refreshed)
    assertEquals(listOf("t-new"), controller.state.value.tasks.map { it.taskId })
    assertEquals("ผลลัพธ์เต็มของงานเก่า", controller.state.value.results["t-old"])

    // Failed fetchResult marks t-new in failedResultTaskIds, and a retry clears it.
    nextReply = { PcLinkTaskRpcResult.PcOffline }
    assertNull(controller.fetchResult("t-new"))
    assertTrue("t-new" in controller.state.value.failedResultTaskIds)

    nextReply = {
      PcLinkTaskRpcResult.Ok(taskResultResponseJson("t-new", "done", "ผลลัพธ์งานใหม่").toByteArray(Charsets.UTF_8))
    }
    assertNotNull(controller.fetchResult("t-new"))
    assertFalse("t-new" in controller.state.value.failedResultTaskIds)
    assertEquals("ผลลัพธ์งานใหม่", controller.state.value.results["t-new"])
  }

  @Test
  fun sessionExpiredReopenTimeoutReturnsSessionExpiredMessageWhenEnabled() = runBlocking {
    val calls = AtomicInteger(0)
    val hasSession = AtomicBoolean(false)
    val controller = A2aTaskController(
      sendRpc = {
        calls.incrementAndGet()
        PcLinkTaskRpcResult.SessionExpired
      },
      hasActiveSession = { hasSession.get() },
      isConnectionEnabled = { true },
      mainDispatcher = testMainDispatcher,
      sessionReopenWaitMs = 60L,
    )

    val res = controller.refreshTasks(silent = false)
    assertNull(res)
    assertEquals(1, calls.get())
    assertEquals("กำลังเชื่อมต่อคอมใหม่ ลองอีกครั้ง", controller.state.value.error)
  }

  private fun taskSummaryJson(
    taskId: String,
    state: String,
    createdAtMs: Long = 1_797_120_000_000L,
  ): String =
    """{"taskId":"$taskId","clientTaskId":null,"state":"$state","proposalState":"none","title":"งานทดสอบ","createdAtMs":$createdAtMs,"startedAtMs":null,"finishedAtMs":null,"outputChars":12,"preview":"ตัวอย่าง","errorCode":null,"errorMessage":null,"proposalMessage":null,"queuePosition":0}"""

  private fun taskResponseJson(taskId: String, state: String): String =
    """{"v":1,"ok":true,"task":${taskSummaryJson(taskId, state)}}"""

  private fun taskResultResponseJson(taskId: String, state: String, resultText: String): String =
    """{"v":1,"ok":true,"task":${taskSummaryJson(taskId, state)},"resultText":"$resultText"}"""

  @Test
  fun doubleConfirmWhileAttachmentIsCheckedSendsOnce() = runBlocking {
    val rpcCalls = AtomicInteger(0)
    val checkEntered = CompletableDeferred<Unit>()
    val releaseCheck = CompletableDeferred<Unit>()
    val ready = A2aPageAttachmentOutput.Ready("p-1", A2aTaskAttachmentInput(title = "t", text = "เนื้อหา"))
    val controller = A2aTaskController(
      sendRpc = {
        rpcCalls.incrementAndGet()
        PcLinkTaskRpcResult.Ok(taskResponseJson("t-1", "queued").toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = A2aTaskStateStore(),
      mainDispatcher = testMainDispatcher,
      preparePageAttachment = {
        checkEntered.complete(Unit)
        releaseCheck.await()
        ready
      },
    )
    val input = A2aTaskStartInput(clientTaskId = "c-1", prompt = "ช่วยสรุป", attachment = ready.attachment)
    val first = launch(Dispatchers.Default) { controller.startTask(input, attachmentPageId = "p-1") }
    checkEntered.await()
    val second = kotlinx.coroutines.withTimeout(2_000) { controller.startTask(input.copy(clientTaskId = "c-2"), attachmentPageId = "p-1") }
    assertNull(second, "a second confirm during the attachment check must be ignored")
    releaseCheck.complete(Unit)
    first.join()
    assertEquals(1, rpcCalls.get())
  }
}
