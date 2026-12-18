package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.A2aApprovalKind
import com.bbpillow.haku.network.external.A2aTaskMode
import com.bbpillow.haku.network.external.A2aTaskStartInput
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class A2aApprovalControllerTest {
  private val testMainExecutor = Executors.newSingleThreadExecutor()
  private val testMainDispatcher = testMainExecutor.asCoroutineDispatcher()

  private val taskHex = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
  private val approvalHex = "0123456789abcdef0123456789abcdef"
  private val diffSha = com.bbpillow.haku.network.external.A2aTaskRules.sha256Hex(
    "--- a/README.md\n+++ b/README.md\n@@ -1,1 +1,1 @@\n-old\n+new\n",
  )

  private fun waitingTask(): com.bbpillow.haku.network.external.A2aTaskSummaryRecord =
    com.bbpillow.haku.network.external.A2aTaskSummaryRecord(
      taskId = taskHex,
      state = A2aTaskState.WAITING_APPROVAL,
      title = "งานทดสอบ",
      createdAtMs = 1_797_120_000_000L,
      mode = A2aTaskMode.WORKSPACE,
      workspaceName = "my-project",
      pendingApproval = com.bbpillow.haku.network.external.A2aApprovalSummaryRecord(
        approvalId = approvalHex,
        kind = A2aApprovalKind.FILE_EDIT,
        tool = "Edit",
        relativePath = "README.md",
        createdAtMs = 1_797_120_010_000L,
        expiresAtMs = 1_797_120_100_000L,
      ),
      approvalCount = 1,
    )

  @AfterTest
  fun tearDown() {
    testMainExecutor.shutdownNow()
  }

  @Test
  fun biometricFailClosedPreventsAllowWhenUnavailableOrCancelledAndAllowsDenyWithoutBiometric() = runBlocking {
    val sentBodies = CopyOnWriteArrayList<String>()
    val allowRpcSent = CompletableDeferred<Unit>()
    val store = A2aTaskStateStore()
    val controller = A2aTaskController(
      sendRpc = { payload ->
        val body = String(payload, Charsets.UTF_8)
        if (body.contains(""""op":"approval.get"""")) {
          return@A2aTaskController PcLinkTaskRpcResult.Ok(approvalDetailResponseJson(taskHex, approvalHex).toByteArray(Charsets.UTF_8))
        }
        sentBodies += body
        if (body.contains(""""decision":"allow"""")) {
          allowRpcSent.complete(Unit)
        }
        when {
          body.contains(""""op":"approval.respond"""") -> PcLinkTaskRpcResult.Ok(
            taskResponseJson(taskHex, "running").toByteArray(Charsets.UTF_8),
          )
          else -> error("unexpected payload")
        }
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
    )
    store.mergeTaskList(listOf(waitingTask()))
    assertNotNull(withTimeout(2_000) { controller.loadApprovalDetail(taskHex, approvalHex) })

    // 1) Biometric unavailable -> fail closed, prompt not shown, no RPC sent
    var unavailableCount = 0
    var promptCount = 0
    controller.approveWithBiometricGate(
      taskId = taskHex,
      approvalId = approvalHex,
      isBiometricAvailable = { false },
      promptBiometric = { promptCount++ },
      onUnavailable = { unavailableCount++ },
      scope = this,
    )
    withContext(testMainDispatcher) {}
    assertEquals(1, unavailableCount)
    assertEquals(0, promptCount)
    assertTrue(sentBodies.isEmpty())

    // 2) Biometric prompt fails / cancelled -> fail closed, no RPC sent
    controller.approveWithBiometricGate(
      taskId = taskHex,
      approvalId = approvalHex,
      isBiometricAvailable = { true },
      promptBiometric = { onResult ->
        promptCount++
        onResult(false)
      },
      onUnavailable = { unavailableCount++ },
      scope = this,
    )
    withContext(testMainDispatcher) {}
    assertEquals(1, unavailableCount)
    assertEquals(1, promptCount)
    assertTrue(sentBodies.isEmpty())

    // 3) Deny works directly without touching biometric
    val deniedTask = withTimeout(2_000) {
      controller.denyApproval(taskHex, approvalHex)
    }
    assertNotNull(deniedTask)
    assertEquals(A2aTaskState.RUNNING, deniedTask.state)
    assertEquals(1, sentBodies.size)
    assertTrue(sentBodies[0].contains(""""decision":"deny""""))
    assertTrue(sentBodies[0].contains(""""diffSha256":"$diffSha""""))
    assertEquals(1, promptCount)
    // the reply cleared the detail: reload so the gate has a diff to hash for the allow below
    store.mergeTaskList(listOf(waitingTask()))
    assertNotNull(withTimeout(2_000) { controller.loadApprovalDetail(taskHex, approvalHex) })

    // 4) Biometric succeeds -> sends decision="allow"
    var allowCalled = false
    controller.approveWithBiometricGate(
      taskId = taskHex,
      approvalId = approvalHex,
      isBiometricAvailable = { true },
      promptBiometric = { onResult ->
        promptCount++
        allowCalled = true
        onResult(true)
      },
      onUnavailable = { unavailableCount++ },
      scope = this,
    )
    withTimeout(2_000) { allowRpcSent.await() }
    withContext(testMainDispatcher) {}
    assertTrue(allowCalled)
    assertEquals(2, promptCount)
    assertEquals(2, sentBodies.size)
    assertTrue(sentBodies[1].contains(""""decision":"allow""""))
    assertTrue(sentBodies[1].contains(""""diffSha256":"$diffSha""""), "allow must carry the sha256 of the diff shown")
  }

  @Test
  fun gateAndDenyWithoutLoadedDetailSendNothing() = runBlocking {
    val sent = CopyOnWriteArrayList<String>()
    val controller = A2aTaskController(
      sendRpc = { payload -> sent += String(payload, Charsets.UTF_8); error("must not send") },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      mainDispatcher = testMainDispatcher,
    )
    var prompts = 0
    controller.approveWithBiometricGate(
      taskId = taskHex,
      approvalId = approvalHex,
      isBiometricAvailable = { true },
      promptBiometric = { prompts++ },
      onUnavailable = {},
      scope = this,
    )
    assertNull(controller.denyApproval(taskHex, approvalHex))
    assertEquals(0, prompts)
    assertTrue(sent.isEmpty())
  }

  @Test
  fun loadApprovalDetailIgnoresMismatchedIdsAndTracksLoadingPerId() = runBlocking {
    val store = A2aTaskStateStore()
    val otherApproval = "ffffffffffffffffffffffffffffffff"
    val controller = A2aTaskController(
      sendRpc = {
        // PC answers with a different approval than requested
        PcLinkTaskRpcResult.Ok(approvalDetailResponseJson(taskHex, otherApproval).toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
    )
    store.mergeTaskList(listOf(waitingTask()))
    assertNull(withTimeout(2_000) { controller.loadApprovalDetail(taskHex, approvalHex) })
    assertNull(controller.state.value.activeApprovalDetail)
    assertNull(store.activeApprovalDetail())
    assertTrue(controller.state.value.loadingApprovalIds.isEmpty())
  }

  @Test
  fun clearWhileSheetOpenDropsDetailAndLateReplyIsIgnored() = runBlocking {
    val store = A2aTaskStateStore()
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val cancelled = CopyOnWriteArrayList<String?>()
    val controller = A2aTaskController(
      sendRpc = { payload ->
        val body = String(payload, Charsets.UTF_8)
        if (body.contains(""""op":"approval.get"""")) {
          return@A2aTaskController PcLinkTaskRpcResult.Ok(approvalDetailResponseJson(taskHex, approvalHex).toByteArray(Charsets.UTF_8))
        }
        entered.complete(Unit)
        release.await()
        PcLinkTaskRpcResult.Ok(taskResponseJson(taskHex, "running").toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
      onCancelApprovalNotification = { cancelled += it },
    )
    store.mergeTaskList(listOf(waitingTask()))
    assertNotNull(withTimeout(2_000) { controller.loadApprovalDetail(taskHex, approvalHex) })
    val reply = async(Dispatchers.Default) { controller.denyApproval(taskHex, approvalHex) }
    withTimeout(2_000) { entered.await() }
    controller.clear() // unpair / forget while the sheet is open and a reply is in flight
    release.complete(Unit)
    assertNull(withTimeout(2_000) { reply.await() }, "reply after clear() must be dropped")
    withContext(testMainDispatcher) {}
    assertNull(controller.state.value.activeApprovalDetail)
    assertTrue(controller.state.value.tasks.isEmpty())
    assertTrue(store.tasks().isEmpty())
    assertTrue(null in cancelled)
  }

  @Test
  fun stopWhileSheetOpenClearsDetailAndCancelsNotification() = runBlocking {
    val store = A2aTaskStateStore()
    val cancelled = CopyOnWriteArrayList<String?>()
    val controller = A2aTaskController(
      sendRpc = { payload ->
        val body = String(payload, Charsets.UTF_8)
        if (body.contains(""""op":"approval.get"""")) {
          return@A2aTaskController PcLinkTaskRpcResult.Ok(approvalDetailResponseJson(taskHex, approvalHex).toByteArray(Charsets.UTF_8))
        }
        PcLinkTaskRpcResult.Ok(taskResponseJson(taskHex, "stopped").toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
      onCancelApprovalNotification = { cancelled += it },
    )
    store.mergeTaskList(listOf(waitingTask()))
    assertNotNull(withTimeout(2_000) { controller.loadApprovalDetail(taskHex, approvalHex) })
    assertNotNull(withTimeout(2_000) { controller.stopTask(taskHex) })
    assertNull(controller.state.value.activeApprovalDetail)
    assertTrue(approvalHex in cancelled)
  }

  @Test
  fun concurrentDoubleTapRespondApprovalSendsSingleRpc() = runBlocking {
    val rpcCount = AtomicInteger(0)
    val rpcEntered = CompletableDeferred<Unit>()
    val releaseRpc = CompletableDeferred<Unit>()
    val cancelledIds = CopyOnWriteArrayList<String?>()

    val store = A2aTaskStateStore()
    val controller = A2aTaskController(
      sendRpc = { payload ->
        val body = String(payload, Charsets.UTF_8)
        if (body.contains(""""op":"approval.get"""")) {
          return@A2aTaskController PcLinkTaskRpcResult.Ok(approvalDetailResponseJson(taskHex, approvalHex).toByteArray(Charsets.UTF_8))
        }
        assertTrue(body.contains(""""op":"approval.respond""""))
        rpcCount.incrementAndGet()
        rpcEntered.complete(Unit)
        releaseRpc.await()
        PcLinkTaskRpcResult.Ok(taskResponseJson(taskHex, "running").toByteArray(Charsets.UTF_8))
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
      onCancelApprovalNotification = { cancelledIds += it },
    )
    store.mergeTaskList(listOf(waitingTask()))
    assertNotNull(withTimeout(2_000) { controller.loadApprovalDetail(taskHex, approvalHex) })

    val first = async(Dispatchers.Default) {
      controller.denyApproval(taskHex, approvalHex)
    }
    withTimeout(2_000) { rpcEntered.await() }

    val second = withTimeout(2_000) {
      controller.denyApproval(taskHex, approvalHex)
    }
    assertNull(second, "concurrent double-tap while responding must be ignored")
    assertEquals(1, rpcCount.get())

    releaseRpc.complete(Unit)
    val firstResult = withTimeout(2_000) { first.await() }
    assertNotNull(firstResult)
    assertEquals(1, rpcCount.get())
    assertNull(controller.state.value.respondingApprovalId)
    assertEquals(listOf<String?>(approvalHex), cancelledIds.toList())
  }

  @Test
  fun expiredApprovalErrorClearsSheetAndRefreshesTasksCleanly() = runBlocking {
    val store = A2aTaskStateStore()
    val cancelledIds = CopyOnWriteArrayList<String?>()
    var statusCalls = 0
    val nextApprovalGet: () -> PcLinkTaskRpcResult = {
      PcLinkTaskRpcResult.Ok(approvalDetailResponseJson(taskHex, approvalHex).toByteArray(Charsets.UTF_8))
    }

    val controller = A2aTaskController(
      sendRpc = { payload ->
        val body = String(payload, Charsets.UTF_8)
        when {
          body.contains(""""op":"approval.get"""") -> nextApprovalGet()
          body.contains(""""op":"approval.respond"""") -> PcLinkTaskRpcResult.Ok(
            """{"v":1,"ok":false,"error":{"code":"approval_expired","message":"คำขออนุมัตินี้หมดเวลาหรือถูกดำเนินการไปแล้ว"}}"""
              .toByteArray(Charsets.UTF_8),
          )
          body.contains(""""op":"task.status"""") -> {
            statusCalls++
            PcLinkTaskRpcResult.Ok(taskResponseJson(taskHex, "running").toByteArray(Charsets.UTF_8))
          }
          else -> error("unexpected payload: $body")
        }
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      stateStore = store,
      mainDispatcher = testMainDispatcher,
      onCancelApprovalNotification = { cancelledIds += it },
    )

    // Preload waiting task & detail
    store.mergeTaskList(
      listOf(
        com.bbpillow.haku.network.external.A2aTaskSummaryRecord(
          taskId = taskHex,
          state = A2aTaskState.WAITING_APPROVAL,
          title = "งานทดสอบ",
          createdAtMs = 1_797_120_000_000L,
          mode = A2aTaskMode.WORKSPACE,
          workspaceName = "my-project",
          pendingApproval = com.bbpillow.haku.network.external.A2aApprovalSummaryRecord(
            approvalId = approvalHex,
            kind = A2aApprovalKind.FILE_EDIT,
            tool = "Edit",
            relativePath = "README.md",
            isNewFile = false,
            linesAdded = 1,
            linesRemoved = 1,
            createdAtMs = 1_797_120_010_000L,
            expiresAtMs = 1_797_120_100_000L,
          ),
          approvalCount = 1,
        ),
      ),
    )

    val loaded = withTimeout(2_000) { controller.loadApprovalDetail(taskHex, approvalHex) }
    assertNotNull(loaded)
    assertNotNull(controller.state.value.activeApprovalDetail)

    // Respond after expiration -> clears sheet, cancels notification, refreshes task list cleanly
    allowViaGate(controller)
    withTimeout(2_000) { while (controller.state.value.error == null) delay(10) }
    assertNull(controller.state.value.activeApprovalDetail)
    assertNull(store.activeApprovalDetail())
    // the task is already running: an allow may have landed, so show that, not a bare "expired"
    assertEquals("คำขอนี้ถูกจัดการแล้ว ดูสถานะงานในรายการ", controller.state.value.error)
    assertEquals(1, statusCalls)
    assertEquals(A2aTaskState.RUNNING, controller.state.value.tasks.single().state)
    assertTrue(approvalHex in cancelledIds)
  }

  @Test
  fun wakeupPushRoutingValidatesHex32AndClearCancelsNotifications() = runBlocking {
    val posted = CopyOnWriteArrayList<Triple<String, String, A2aApprovalKind?>>()
    val cancelledIds = CopyOnWriteArrayList<String?>()
    val wakeupDeferred = CompletableDeferred<Pair<String, String>>()
    val detailRpcCalled = CompletableDeferred<Unit>()
    val mcpCalled = AtomicBoolean(false)

    val controller = A2aTaskController(
      sendRpc = { payload ->
        val body = String(payload, Charsets.UTF_8)
        when {
          body.contains(""""op":"task.status"""") -> PcLinkTaskRpcResult.Ok(
            taskResponseJson(taskHex, "waiting_approval", approvalId = approvalHex).toByteArray(Charsets.UTF_8),
          )
          body.contains(""""op":"approval.get"""") -> {
            detailRpcCalled.complete(Unit)
            PcLinkTaskRpcResult.Ok(
              approvalDetailResponseJson(taskHex, approvalHex).toByteArray(Charsets.UTF_8),
            )
          }
          else -> error("unexpected payload: $body")
        }
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      mainDispatcher = testMainDispatcher,
      onCancelApprovalNotification = { cancelledIds += it },
    )

    // 1) Valid hex32 wake-up push triggers callback and returns 200 {"jsonrpc":"2.0","id":...,"result":{"ok":true}}
    val validReq = """
      {
        "jsonrpc": "2.0",
        "id": "a2a-appr-$approvalHex",
        "method": "haku/a2a_approval_notify",
        "params": {
          "taskId": "$taskHex",
          "approvalId": "$approvalHex",
          "workspaceName": "my-project",
          "kind": "file_edit",
          "expiresAtMs": 1797120100000
        }
      }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    val validResp = dispatchPcLinkJsonRpc(
      body = validReq,
      versionName = "0.0.8",
      callTool = { _, _ ->
        mcpCalled.set(true)
        ExternalToolOutput(ExternalOutcome.OK, "ok")
      },
      onApprovalNotify = { tId, aId, ws, kind ->
        posted += Triple(tId, aId, kind)
        assertEquals("my-project", ws)
        controller.onApprovalWakeup(tId, aId)
        wakeupDeferred.complete(tId to aId)
      },
    )

    assertFalse(mcpCalled.get(), "haku/a2a_approval_notify must be intercepted before ExternalMcpProtocol")
    assertEquals(200, validResp.status)
    val parsedValid = Json.parseToJsonElement(validResp.body).jsonObject
    assertEquals("a2a-appr-$approvalHex", parsedValid["id"]!!.jsonPrimitive.content)
    assertTrue(parsedValid["result"]!!.jsonObject["ok"]!!.jsonPrimitive.boolean)
    assertEquals(listOf(Triple(taskHex, approvalHex, A2aApprovalKind.FILE_EDIT)), posted.toList())
    assertEquals(taskHex to approvalHex, withTimeout(2_000) { wakeupDeferred.await() })

    // Wait for async wakeup preload to populate activeApprovalDetail
    withTimeout(2_000) { detailRpcCalled.await() }
    withContext(testMainDispatcher) {}
    assertNotNull(controller.state.value.activeApprovalDetail)

    // 2) Malformed IDs (non-hex, wrong length, uppercase, missing) are rejected without posting a notification
    posted.clear()
    val badPayloads = listOf(
      """{"jsonrpc":"2.0","id":"bad-1","method":"haku/a2a_approval_notify","params":{"taskId":"not-hex","approvalId":"$approvalHex"}}""",
      """{"jsonrpc":"2.0","id":"bad-2","method":"haku/a2a_approval_notify","params":{"taskId":"$taskHex","approvalId":"1234"}}""",
      """{"jsonrpc":"2.0","id":"bad-3","method":"haku/a2a_approval_notify","params":{"taskId":"${taskHex.uppercase()}","approvalId":"$approvalHex"}}""",
      """{"jsonrpc":"2.0","id":"bad-4","method":"haku/a2a_approval_notify","params":{"taskId":"$taskHex"}}""",
      """{"jsonrpc":"2.0","id":"bad-5","method":"haku/a2a_approval_notify"}""",
    )
    for (raw in badPayloads) {
      val resp = dispatchPcLinkJsonRpc(
        body = raw.toByteArray(Charsets.UTF_8),
        versionName = "0.0.8",
        callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        onApprovalNotify = { tId, aId, _, kind -> posted += Triple(tId, aId, kind) },
      )
      assertEquals(200, resp.status)
      val errCode = Json.parseToJsonElement(resp.body).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.int
      assertEquals(-32602, errCode)
    }
    assertTrue(posted.isEmpty(), "malformed IDs must never trigger notification")

    // 3) clear() / unpair cancels pending state and notifications
    controller.requestApprovalOpen(taskHex, approvalHex)
    controller.clear()
    withContext(testMainDispatcher) {}
    assertNull(controller.pendingApprovalTarget.value)
    assertNull(controller.state.value.activeApprovalDetail)
    assertTrue(controller.state.value.tasks.isEmpty())
    assertTrue(null in cancelledIds, "clear() must cancel all approval notifications")
  }

  @Test
  fun controllerLogsContainZeroPathsDiffsOrPrompts() = runBlocking {
    val logs = CopyOnWriteArrayList<String>()
    val secretPrompt = "SECRET_PROMPT_FIX_MY_KEY_9988"
    val secretPath = "secrets/private/api-config.json"
    val secretDiff = "--- a/$secretPath\n+++ b/$secretPath\n@@ -1 +1 @@\n-OLD_SECRET_VAL\n+NEW_SECRET_VAL\n"
    val secretWorkspace = "ConfidentialRepoName"

    val controller = A2aTaskController(
      sendRpc = { payload ->
        val body = String(payload, Charsets.UTF_8)
        when {
          body.contains(""""op":"workspace.info"""") -> PcLinkTaskRpcResult.Ok(
            """{"v":1,"ok":true,"workspace":{"configured":true,"name":"$secretWorkspace","capabilities":["read","edit","write"]}}"""
              .toByteArray(Charsets.UTF_8),
          )
          body.contains(""""op":"task.start"""") -> PcLinkTaskRpcResult.Ok(
            taskResponseJson(taskHex, "waiting_approval", approvalId = approvalHex, relativePath = secretPath, workspaceName = secretWorkspace)
              .toByteArray(Charsets.UTF_8),
          )
          body.contains(""""op":"approval.get"""") -> PcLinkTaskRpcResult.Ok(
            approvalDetailResponseJson(taskHex, approvalHex, relativePath = secretPath, diffText = secretDiff, workspaceName = secretWorkspace)
              .toByteArray(Charsets.UTF_8),
          )
          body.contains(""""op":"approval.respond"""") -> PcLinkTaskRpcResult.Ok(
            taskResponseJson(taskHex, "running", workspaceName = secretWorkspace).toByteArray(Charsets.UTF_8),
          )
          else -> error("unexpected payload")
        }
      },
      hasActiveSession = { true },
      isConnectionEnabled = { true },
      mainDispatcher = testMainDispatcher,
      log = { msg -> logs += msg },
    )

    val ws = withTimeout(2_000) { controller.refreshWorkspaceInfo(silent = false) }
    assertNotNull(ws)
    assertTrue(ws.configured)
    assertEquals(secretWorkspace, ws.name)

    controller.setSelectedMode(A2aTaskMode.WORKSPACE)
    withContext(testMainDispatcher) {}

    val started = withTimeout(2_000) {
      controller.startTask(
        A2aTaskStartInput(
          clientTaskId = "client-priv-1",
          prompt = secretPrompt,
          mode = A2aTaskMode.WORKSPACE,
        ),
      )
    }
    assertNotNull(started)

    val detail = withTimeout(2_000) { controller.loadApprovalDetail(taskHex, approvalHex) }
    assertNotNull(detail)
    assertEquals(secretPath, detail.relativePath)

    allowViaGate(controller)
    withTimeout(2_000) { while (controller.state.value.tasks.singleOrNull()?.state != A2aTaskState.RUNNING) delay(10) }

    assertTrue(logs.isNotEmpty())
    val joinedLogs = logs.joinToString("\n")
    assertFalse(joinedLogs.contains(secretPrompt), "logs must never contain prompt")
    assertFalse(joinedLogs.contains(secretPath), "logs must never contain relativePath")
    assertFalse(joinedLogs.contains("OLD_SECRET_VAL"), "logs must never contain diff content")
    assertFalse(joinedLogs.contains("NEW_SECRET_VAL"), "logs must never contain diff content")
    assertFalse(joinedLogs.contains(secretWorkspace), "logs must never contain workspace folder name")
  }

  private suspend fun allowViaGate(controller: A2aTaskController) {
    kotlinx.coroutines.coroutineScope {
      controller.approveWithBiometricGate(
        taskId = taskHex,
        approvalId = approvalHex,
        isBiometricAvailable = { true },
        promptBiometric = { onResult -> onResult(true) },
        onUnavailable = {},
        scope = this,
      )
    }
  }

  private fun taskSummaryJson(
    taskId: String,
    state: String,
    approvalId: String? = null,
    relativePath: String = "README.md",
    workspaceName: String = "my-project",
  ): String {
    val approvalJson = if (state == "waiting_approval" && approvalId != null) {
      """{"approvalId":"$approvalId","kind":"file_edit","tool":"Edit","relativePath":"$relativePath","isNewFile":false,"linesAdded":1,"linesRemoved":1,"createdAtMs":1797120010000,"expiresAtMs":1797120100000}"""
    } else {
      "null"
    }
    return """{"taskId":"$taskId","clientTaskId":null,"state":"$state","proposalState":"none","title":"งานทดสอบ","createdAtMs":1797120000000,"startedAtMs":null,"finishedAtMs":null,"outputChars":0,"preview":"","errorCode":null,"errorMessage":null,"proposalMessage":null,"queuePosition":0,"mode":"workspace","workspaceName":"$workspaceName","pendingApproval":$approvalJson,"approvalCount":1}"""
  }

  private fun taskResponseJson(
    taskId: String,
    state: String,
    approvalId: String? = null,
    relativePath: String = "README.md",
    workspaceName: String = "my-project",
  ): String = """{"v":1,"ok":true,"task":${taskSummaryJson(taskId, state, approvalId, relativePath, workspaceName)}}"""

  private fun approvalDetailResponseJson(
    taskId: String,
    approvalId: String,
    relativePath: String = "README.md",
    diffText: String = "--- a/README.md\\n+++ b/README.md\\n@@ -1,1 +1,1 @@\\n-old\\n+new\\n",
    workspaceName: String = "my-project",
  ): String {
    val escapedDiff = diffText.replace("\n", "\\n")
    return """{"v":1,"ok":true,"approval":{"approvalId":"$approvalId","taskId":"$taskId","workspaceName":"$workspaceName","kind":"file_edit","tool":"Edit","relativePath":"$relativePath","isNewFile":false,"replaceAll":false,"diffText":"$escapedDiff","linesAdded":1,"linesRemoved":1,"command":null,"createdAtMs":1797120010000,"expiresAtMs":1797120100000}}"""
  }
}
