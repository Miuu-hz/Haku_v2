package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.A2aPageAttachmentOutput
import com.bbpillow.haku.network.external.A2aTaskAttachmentInput
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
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
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class A2aTaskControllerTest {
  private val testMainExecutor = Executors.newSingleThreadExecutor()
  private val testMainDispatcher = testMainExecutor.asCoroutineDispatcher()

  @AfterTest
  fun tearDown() {
    testMainExecutor.shutdownNow()
  }

  @Test
  fun aForgottenEarlierTaskGivesTheFixedMessageWhateverThePcSays() = runBlocking {
    val controller = A2aTaskController(
      sendRpc = {
        val reply = """{"v":1,"ok":false,"error":{"code":"continue_not_found","message":"no such task"}}"""
        PcLinkTaskRpcResult.Ok(reply.toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      mainDispatcher = testMainDispatcher,
    )
    assertNull(controller.startTask(A2aTaskStartInput(clientTaskId = "c-1", prompt = "ต่อ", continueTaskId = "a".repeat(32))))
    assertEquals(A2aTaskController.MSG_CONTINUE_NOT_FOUND, controller.state.value.error)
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

  @Test
  fun aBookedJobKeepsItsOwnAttachmentAndTheUsersDraftPage() = runBlocking {
    val draft = A2aPageAttachmentOutput.Ready("page-1", A2aTaskAttachmentInput(title = "หน้าในหน้า A2A", text = "DRAFTmk"))
    var body = ""
    val controller = A2aTaskController(
      sendRpc = { body = String(it, Charsets.UTF_8); PcLinkTaskRpcResult.Ok(taskResponseJson("t-1", "queued").toByteArray(Charsets.UTF_8)) },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      preparePageAttachment = { draft },
      mainDispatcher = testMainDispatcher,
    )
    controller.setDraftAttachment(draft)
    withContext(testMainDispatcher) {}
    controller.startTask(
      A2aTaskStartInput(clientTaskId = "job", prompt = "งาน", attachment = A2aTaskAttachmentInput(text = "JOBmk")),
      attachmentFromDraft = false,
    )
    assertTrue("JOBmk" in body && "DRAFTmk" !in body)
    assertNotNull(controller.state.value.draftAttachment)
    Unit
  }

  @Test
  fun revalidateDraftAttachmentClearsDraftOnLockedNotFoundEmptyAndKeepsOnReady() = runBlocking {
    var nextOutcome: A2aPageAttachmentOutput? = null
    val controller = A2aTaskController(
      sendRpc = { error("revalidateDraftAttachment must not send RPC") },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      preparePageAttachment = { nextOutcome },
      mainDispatcher = testMainDispatcher,
    )

    val initialReady = A2aPageAttachmentOutput.Ready(
      pageId = "page-1",
      attachment = A2aTaskAttachmentInput(title = "ชื่อเดิม", text = "ข้อความเดิม"),
      truncated = false,
    )

    // Ready: draft kept and refreshed with latest attachment contents
    controller.setDraftAttachment(initialReady)
    withContext(testMainDispatcher) {}
    val updatedReady = A2aPageAttachmentOutput.Ready(
      pageId = "page-1",
      attachment = A2aTaskAttachmentInput(title = "ชื่อใหม่", text = "ข้อความใหม่"),
      truncated = true,
    )
    nextOutcome = updatedReady
    val readyResult = withTimeout(2_000) { controller.revalidateDraftAttachment() }
    assertEquals(updatedReady, readyResult)
    val keptDraft = assertNotNull(controller.state.value.draftAttachment)
    assertEquals("page-1", keptDraft.pageId)
    assertEquals("ชื่อใหม่", keptDraft.title)
    assertEquals("ข้อความใหม่", keptDraft.text)
    assertTrue(keptDraft.truncated)
    assertNull(controller.state.value.error)

    // Locked: draft cleared, error set
    nextOutcome = A2aPageAttachmentOutput.Locked("page-1")
    val lockedResult = withTimeout(2_000) { controller.revalidateDraftAttachment() }
    assertTrue(lockedResult is A2aPageAttachmentOutput.Locked)
    assertNull(controller.state.value.draftAttachment)
    assertEquals(A2aTaskController.MSG_ATTACHMENT_LOCKED, controller.state.value.error)

    // NotFound: draft cleared, error set
    controller.setDraftAttachment(initialReady)
    withContext(testMainDispatcher) {}
    nextOutcome = A2aPageAttachmentOutput.NotFound("page-1")
    val notFoundResult = withTimeout(2_000) { controller.revalidateDraftAttachment() }
    assertTrue(notFoundResult is A2aPageAttachmentOutput.NotFound)
    assertNull(controller.state.value.draftAttachment)
    assertEquals(A2aTaskController.MSG_ATTACHMENT_NOT_FOUND, controller.state.value.error)

    // Empty: draft cleared, error set
    controller.setDraftAttachment(initialReady)
    withContext(testMainDispatcher) {}
    nextOutcome = A2aPageAttachmentOutput.Empty("page-1")
    val emptyResult = withTimeout(2_000) { controller.revalidateDraftAttachment() }
    assertTrue(emptyResult is A2aPageAttachmentOutput.Empty)
    assertNull(controller.state.value.draftAttachment)
    assertEquals(A2aTaskController.MSG_ATTACHMENT_EMPTY, controller.state.value.error)
  }

  @Test
  fun stopTaskHappyPathAndRpcError() = runBlocking {
    val store = A2aTaskStateStore()
    var nextReply: (ByteArray) -> PcLinkTaskRpcResult = { payload ->
      val body = String(payload, Charsets.UTF_8)
      assertTrue(body.contains(""""op":"task.stop""""))
      assertTrue(body.contains(""""taskId":"t-running""""))
      PcLinkTaskRpcResult.Ok(taskResponseJson("t-running", "stopped").toByteArray(Charsets.UTF_8))
    }

    val controller = A2aTaskController(
      sendRpc = { payload -> nextReply(payload) },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
    )

    // Happy path
    val stopped = withTimeout(2_000) { controller.stopTask("t-running") }
    assertNotNull(stopped)
    assertEquals("t-running", stopped.taskId)
    assertEquals(A2aTaskState.STOPPED, stopped.state)
    assertEquals(A2aTaskState.STOPPED, controller.state.value.tasks.single { it.taskId == "t-running" }.state)
    assertEquals(A2aTaskState.STOPPED, store.task("t-running")?.state)
    assertTrue(controller.state.value.stoppingTaskIds.isEmpty())
    assertNull(controller.state.value.error)

    // RPC Error (ok=false)
    nextReply = { payload ->
      val body = String(payload, Charsets.UTF_8)
      assertTrue(body.contains(""""op":"task.stop""""))
      assertTrue(body.contains(""""taskId":"t-missing""""))
      PcLinkTaskRpcResult.Ok(
        """{"v":1,"ok":false,"error":{"code":"not_found","message":"ไม่พบงานบนคอม"}}""".toByteArray(Charsets.UTF_8),
      )
    }
    val errResult = withTimeout(2_000) { controller.stopTask("t-missing") }
    assertNull(errResult)
    assertEquals("ไม่พบงานบนคอม", controller.state.value.error)
    assertTrue(controller.state.value.stoppingTaskIds.isEmpty())
  }

  @Test
  fun clearDuringInFlightStopTaskDropsReply() = runBlocking {
    val store = A2aTaskStateStore()
    val rpcEntered = CompletableDeferred<Unit>()
    val releaseRpc = CompletableDeferred<Unit>()

    val controller = A2aTaskController(
      sendRpc = {
        rpcEntered.complete(Unit)
        releaseRpc.await()
        PcLinkTaskRpcResult.Ok(taskResponseJson("t-stop-late", "stopped").toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
    )

    val stopJob = launch(Dispatchers.Default) {
      val stopped = controller.stopTask("t-stop-late")
      assertNull(stopped, "stop reply arriving after clear() must be dropped")
    }

    withTimeout(2_000) { rpcEntered.await() }
    assertTrue("t-stop-late" in controller.state.value.stoppingTaskIds)

    controller.clear()
    withContext(testMainDispatcher) {}

    releaseRpc.complete(Unit)
    withTimeout(2_000) { stopJob.join() }
    withContext(testMainDispatcher) {}

    assertTrue(controller.state.value.tasks.isEmpty())
    assertTrue(store.tasks().isEmpty())
    assertTrue(controller.state.value.stoppingTaskIds.isEmpty())
    assertNull(controller.state.value.error)
  }

  @Test
  fun sendWithSessionRetrySucceedsAfterSessionReopens() = runBlocking {
    val calls = AtomicInteger(0)
    val hasSession = AtomicBoolean(false)
    val firstCallExpired = CompletableDeferred<Unit>()

    val controller = A2aTaskController(
      sendRpc = {
        if (calls.incrementAndGet() == 1) {
          hasSession.set(false)
          firstCallExpired.complete(Unit)
          PcLinkTaskRpcResult.SessionExpired
        } else {
          PcLinkTaskRpcResult.Ok(
            """{"v":1,"ok":true,"tasks":[${taskSummaryJson("t-reopened", "running")}]}""".toByteArray(Charsets.UTF_8),
          )
        }
      },
      hasActiveSession = { hasSession.get() },
      isConnectionEnabled = { true },
      mainDispatcher = testMainDispatcher,
      sessionReopenWaitMs = 2_000L,
    )

    val resultDeferred = async(Dispatchers.Default) {
      controller.refreshTasks(silent = false)
    }

    withTimeout(2_000) { firstCallExpired.await() }
    delay(20)
    hasSession.set(true)

    val tasks = withTimeout(2_000) { resultDeferred.await() }
    assertNotNull(tasks)
    assertEquals(listOf("t-reopened"), tasks.map { it.taskId })
    assertEquals(listOf("t-reopened"), controller.state.value.tasks.map { it.taskId })
    assertEquals(2, calls.get())
    assertNull(controller.state.value.error)
  }

  @Test
  fun startTaskValidationErrorKeepsDraft() = runBlocking {
    val rpcCalls = AtomicInteger(0)
    val ready = A2aPageAttachmentOutput.Ready(
      pageId = "page-keep",
      attachment = A2aTaskAttachmentInput(title = "บันทึกสำคัญ", text = "เนื้อหาในหน้า"),
      truncated = false,
    )
    val controller = A2aTaskController(
      sendRpc = {
        rpcCalls.incrementAndGet()
        PcLinkTaskRpcResult.Ok(taskResponseJson("t-never", "queued").toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      preparePageAttachment = { ready },
      mainDispatcher = testMainDispatcher,
    )

    controller.setDraftPrompt("   ")
    controller.setDraftAttachment(ready)
    withContext(testMainDispatcher) {}

    // 1) Blank prompt validation error keeps draftPrompt and draftAttachment
    val resBlank = withTimeout(2_000) {
      controller.startTask(
        input = A2aTaskStartInput(
          clientTaskId = "client-val-1",
          prompt = "   ",
          attachment = ready.attachment,
        ),
        attachmentPageId = "page-keep",
      )
    }
    assertNull(resBlank)
    assertEquals(0, rpcCalls.get())
    assertEquals("กรุณาพิมพ์คำสั่งก่อน", controller.state.value.error)
    assertEquals("   ", controller.state.value.draftPrompt)
    val keptAfterBlank = assertNotNull(controller.state.value.draftAttachment)
    assertEquals("page-keep", keptAfterBlank.pageId)
    assertEquals("บันทึกสำคัญ", keptAfterBlank.title)
    assertEquals("เนื้อหาในหน้า", keptAfterBlank.text)

    // 2) Oversized prompt validation error also keeps draftPrompt and draftAttachment
    val longPrompt = "ก".repeat(A2aTaskLimits.MAX_PROMPT_CHARS + 1)
    controller.setDraftPrompt(longPrompt)
    withContext(testMainDispatcher) {}
    val resTooLong = withTimeout(2_000) {
      controller.startTask(
        input = A2aTaskStartInput(
          clientTaskId = "client-val-2",
          prompt = longPrompt,
          attachment = ready.attachment,
        ),
        attachmentPageId = "page-keep",
      )
    }
    assertNull(resTooLong)
    assertEquals(0, rpcCalls.get())
    assertEquals("ข้อความยาวเกินกำหนด กรุณาย่อข้อความแล้วลองใหม่", controller.state.value.error)
    assertEquals(longPrompt, controller.state.value.draftPrompt)
    val keptAfterTooLong = assertNotNull(controller.state.value.draftAttachment)
    assertEquals("page-keep", keptAfterTooLong.pageId)
    assertEquals("บันทึกสำคัญ", keptAfterTooLong.title)
    assertEquals("เนื้อหาในหน้า", keptAfterTooLong.text)
  }
}
