package com.bbpillow.haku.network.external

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class A2aApprovalContractTest {
  @Test fun enumWireValuesAndConstantsMatchA4Contract() {
    assertEquals("workspace.info", A2aTaskLimits.OP_WORKSPACE_INFO)
    assertEquals("approval.get", A2aTaskLimits.OP_APPROVAL_GET)
    assertEquals("approval.respond", A2aTaskLimits.OP_APPROVAL_RESPOND)
    assertEquals(32_000, A2aTaskLimits.MAX_APPROVAL_DIFF_CHARS)
    assertEquals(20, A2aTaskLimits.MAX_APPROVALS_PER_TASK)
    assertEquals(90_000L, A2aTaskLimits.APPROVAL_TIMEOUT_MS)

    assertEquals(A2aTaskMode.THINK, A2aTaskMode.fromWire("think"))
    assertEquals(A2aTaskMode.WORKSPACE, A2aTaskMode.fromWire("workspace"))
    assertNull(A2aTaskMode.fromWire("other"))
    assertNull(A2aTaskMode.fromWire(null))

    assertEquals(A2aTaskState.WAITING_APPROVAL, A2aTaskState.fromWire("waiting_approval"))
    assertTrue(A2aTaskState.QUEUED.isActive)
    assertTrue(A2aTaskState.RUNNING.isActive)
    assertTrue(A2aTaskState.WAITING_APPROVAL.isActive)
    assertFalse(A2aTaskState.WAITING_APPROVAL.isTerminal)
    assertFalse(A2aTaskState.DONE.isActive)
    assertFalse(A2aTaskState.FAILED.isActive)
    assertFalse(A2aTaskState.STOPPED.isActive)

    assertEquals(A2aApprovalKind.FILE_EDIT, A2aApprovalKind.fromWire("file_edit"))
    assertEquals(A2aApprovalKind.FILE_WRITE, A2aApprovalKind.fromWire("file_write"))
    assertEquals(A2aApprovalKind.FILE_READ, A2aApprovalKind.fromWire("file_read"))
    assertNull(A2aApprovalKind.fromWire("shell_exec"))
    assertNull(A2aApprovalKind.fromWire(null))

    assertEquals(A2aApprovalDecision.ALLOW, A2aApprovalDecision.fromWire("allow"))
    assertEquals(A2aApprovalDecision.DENY, A2aApprovalDecision.fromWire("deny"))
    assertNull(A2aApprovalDecision.fromWire("maybe"))
    assertNull(A2aApprovalDecision.fromWire(null))
  }

  @Test fun wireJsonRoundTripForRequestsAndResponsesWithThaiNewlinesQuotesBackslashesAndEmojis() {
    val wsReq = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeWorkspaceInfoRequest()))
    assertEquals(1L, wsReq["v"])
    assertEquals("workspace.info", wsReq["op"])

    val thinkStart = A2aTaskStartInput(
      clientTaskId = "client-think-1",
      prompt = "สรุปโน้ตนี้",
    )
    val thinkReq = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeStartRequest(thinkStart)))
    assertEquals(1L, thinkReq["v"])
    assertEquals("task.start", thinkReq["op"])
    assertEquals("think", thinkReq["mode"])

    val wsStart = A2aTaskStartInput(
      clientTaskId = "550e8400-e29b-41d4-a716-446655440000",
      prompt = "ช่วยแก้คำผิดใน README.md \"หัวข้อ\" \\ 😀",
      mode = A2aTaskMode.WORKSPACE,
    )
    val wsStartReq = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeStartRequest(wsStart)))
    assertEquals(1L, wsStartReq["v"])
    assertEquals("task.start", wsStartReq["op"])
    assertEquals("workspace", wsStartReq["mode"])
    assertEquals("ช่วยแก้คำผิดใน README.md \"หัวข้อ\" \\ 😀", wsStartReq["prompt"])

    val taskId = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    val approvalId = "0123456789abcdef0123456789abcdef"

    val getReq = assertNotNull(
      A2aTaskJson.parseJsonObject(A2aTaskJson.encodeApprovalGetRequest(taskId, approvalId)),
    )
    assertEquals(1L, getReq["v"])
    assertEquals("approval.get", getReq["op"])
    assertEquals(taskId, getReq["taskId"])
    assertEquals(approvalId, getReq["approvalId"])

    val allowReq = assertNotNull(
      A2aTaskJson.parseJsonObject(
        A2aTaskJson.encodeApprovalRespondRequest(taskId, approvalId, A2aApprovalDecision.ALLOW, SHA),
      ),
    )
    assertEquals(1L, allowReq["v"])
    assertEquals("approval.respond", allowReq["op"])
    assertEquals(taskId, allowReq["taskId"])
    assertEquals(approvalId, allowReq["approvalId"])
    assertEquals("allow", allowReq["decision"])
    assertEquals(SHA, allowReq["diffSha256"])

    val denyReq = assertNotNull(
      A2aTaskJson.parseJsonObject(
        A2aTaskJson.encodeApprovalRespondRequest(taskId, approvalId, A2aApprovalDecision.DENY, SHA),
      ),
    )
    assertEquals("deny", denyReq["decision"])

    val wsConfiguredJson = """
      {
        "v": 1,
        "ok": true,
        "workspace": {
          "configured": true,
          "name": "โปรเจกต์-Haku 🚀",
          "capabilities": ["read", "edit", "write"]
        }
      }
    """.trimIndent()
    val wsConfiguredOut = assertIs<A2aTaskRpcOutput.WorkspaceInfo>(
      A2aTaskJson.decodeResponse(wsConfiguredJson),
    )
    assertTrue(wsConfiguredOut.workspace.configured)
    assertEquals("โปรเจกต์-Haku 🚀", wsConfiguredOut.workspace.name)
    assertEquals(listOf("read", "edit", "write"), wsConfiguredOut.workspace.capabilities)

    val wsUnconfiguredJson = """
      {
        "v": 1,
        "ok": true,
        "workspace": {
          "configured": false,
          "name": null,
          "capabilities": []
        }
      }
    """.trimIndent()
    val wsUnconfiguredOut = assertIs<A2aTaskRpcOutput.WorkspaceInfo>(
      A2aTaskJson.decodeResponse(wsUnconfiguredJson),
    )
    assertFalse(wsUnconfiguredOut.workspace.configured)
    assertNull(wsUnconfiguredOut.workspace.name)
    assertTrue(wsUnconfiguredOut.workspace.capabilities.isEmpty())

    val approvalGetJson = """
      {
        "v": 1,
        "ok": true,
        "approval": {
          "approvalId": "$approvalId",
          "taskId": "$taskId",
          "workspaceName": "my-project",
          "kind": "file_edit",
          "tool": "Edit",
          "relativePath": "docs/คู่มือ \"หลัก\".md",
          "isNewFile": false,
          "replaceAll": false,
          "diffText": "--- a/README.md\n+++ b/README.md\n@@ -1,3 +1,3 @@\n-เก่า \\ \"quote\"\n+ใหม่ \"แก้แล้ว\" 😀\n",
          "linesAdded": 1,
          "linesRemoved": 1,
          "command": null,
          "createdAtMs": 1797120010000,
          "expiresAtMs": 1797120100000
        }
      }
    """.trimIndent()
    val approvalOut = assertIs<A2aTaskRpcOutput.ApprovalDetail>(
      A2aTaskJson.decodeResponse(approvalGetJson),
    )
    assertEquals(approvalId, approvalOut.approval.approvalId)
    assertEquals(taskId, approvalOut.approval.taskId)
    assertEquals("my-project", approvalOut.approval.workspaceName)
    assertEquals(A2aApprovalKind.FILE_EDIT, approvalOut.approval.kind)
    assertEquals("Edit", approvalOut.approval.tool)
    assertEquals("docs/คู่มือ \"หลัก\".md", approvalOut.approval.relativePath)
    assertFalse(approvalOut.approval.isNewFile)
    assertFalse(approvalOut.approval.replaceAll)
    assertEquals(
      "--- a/README.md\n+++ b/README.md\n@@ -1,3 +1,3 @@\n-เก่า \\ \"quote\"\n+ใหม่ \"แก้แล้ว\" 😀\n",
      approvalOut.approval.diffText,
    )
    assertEquals(1, approvalOut.approval.linesAdded)
    assertEquals(1, approvalOut.approval.linesRemoved)
    assertNull(approvalOut.approval.command)
    assertEquals(1_797_120_010_000L, approvalOut.approval.createdAtMs)
    assertEquals(1_797_120_100_000L, approvalOut.approval.expiresAtMs)

    val waitingTaskJson = """
      {
        "v": 1,
        "ok": true,
        "task": {
          "taskId": "$taskId",
          "clientTaskId": "550e8400-e29b-41d4-a716-446655440000",
          "state": "waiting_approval",
          "proposalState": "none",
          "title": "แก้ \"README\" \\ 🚀",
          "createdAtMs": 1797120000000,
          "startedAtMs": 1797120000100,
          "finishedAtMs": null,
          "outputChars": 120,
          "preview": "กำลังขออนุมัติแก้ไขไฟล์\nบรรทัดที่ 2",
          "errorCode": null,
          "errorMessage": null,
          "proposalMessage": null,
          "queuePosition": 0,
          "mode": "workspace",
          "workspaceName": "my-project",
          "pendingApproval": {
            "approvalId": "$approvalId",
            "kind": "file_write",
            "tool": "Write",
            "relativePath": "src/ไทย/ไฟล์ใหม่.kt",
            "isNewFile": true,
            "linesAdded": 14,
            "linesRemoved": 0,
            "createdAtMs": 1797120010000,
            "expiresAtMs": 1797120100000
          },
          "approvalCount": 1
        }
      }
    """.trimIndent()
    val waitingOut = assertIs<A2aTaskRpcOutput.Task>(A2aTaskJson.decodeResponse(waitingTaskJson))
    assertEquals(A2aTaskState.WAITING_APPROVAL, waitingOut.task.state)
    assertEquals(A2aTaskMode.WORKSPACE, waitingOut.task.mode)
    assertEquals("my-project", waitingOut.task.workspaceName)
    assertEquals(1, waitingOut.task.approvalCount)
    val pending = assertNotNull(waitingOut.task.pendingApproval)
    assertEquals(approvalId, pending.approvalId)
    assertEquals(A2aApprovalKind.FILE_WRITE, pending.kind)
    assertEquals("Write", pending.tool)
    assertEquals("src/ไทย/ไฟล์ใหม่.kt", pending.relativePath)
    assertTrue(pending.isNewFile)
    assertEquals(14, pending.linesAdded)
    assertEquals(0, pending.linesRemoved)
  }

  @Test fun decodeTaskSummaryPreservesStage1BackwardCompatibilityWhenNewFieldsAreAbsent() {
    val stage1Json = """
      {
        "v": 1,
        "ok": true,
        "task": {
          "taskId": "a1b2c3d4e5f60718293a4b5c6d7e8f90",
          "clientTaskId": "legacy-1",
          "state": "done",
          "proposalState": "delivered",
          "title": "สรุปแผน",
          "createdAtMs": 1797120000000,
          "startedAtMs": 1797120000100,
          "finishedAtMs": 1797120005000,
          "outputChars": 300,
          "preview": "ผลลัพธ์",
          "errorCode": null,
          "errorMessage": null,
          "proposalMessage": null,
          "queuePosition": 0
        }
      }
    """.trimIndent()
    val out = assertIs<A2aTaskRpcOutput.Task>(A2aTaskJson.decodeResponse(stage1Json))
    assertEquals(A2aTaskMode.THINK, out.task.mode)
    assertNull(out.task.workspaceName)
    assertNull(out.task.pendingApproval)
    assertEquals(0, out.task.approvalCount)
  }

  @Test fun decodeResponseFailsClosedOnUnknownKindInvalidStateMissingRelativePathNegativeCountsOrMalformedJson() {
    val baseApprovalSummary = """
      {
        "approvalId": "0123456789abcdef0123456789abcdef",
        "kind": "file_edit",
        "tool": "Edit",
        "relativePath": "src/app.ts",
        "isNewFile": false,
        "linesAdded": 4,
        "linesRemoved": 1,
        "createdAtMs": 1797120010000,
        "expiresAtMs": 1797120100000
      }
    """.trimIndent()

    fun wrapTaskWithApproval(
      state: String = "waiting_approval",
      modePart: String = "\"mode\":\"workspace\",",
      approvalCountPart: String = "\"approvalCount\":1,",
      pendingJson: String = baseApprovalSummary,
    ): String = """
      {
        "v": 1,
        "ok": true,
        "task": {
          "taskId": "t1",
          "state": "$state",
          "proposalState": "none",
          "title": "x",
          "createdAtMs": 100,
          "outputChars": 0,
          "preview": "",
          "queuePosition": 0,
          $modePart
          $approvalCountPart
          "pendingApproval": $pendingJson
        }
      }
    """.trimIndent()

    fun approvalGetPayload(
      kind: String = "file_edit",
      relativePathField: String = "\"relativePath\":\"README.md\",",
      linesAdded: String = "1",
      linesRemoved: String = "1",
      diffText: String = "\"diff\"",
      replaceAll: String = "false",
    ): String = """
      {
        "v": 1,
        "ok": true,
        "approval": {
          "approvalId": "0123456789abcdef0123456789abcdef",
          "taskId": "a1b2c3d4e5f60718293a4b5c6d7e8f90",
          "workspaceName": "my-project",
          "kind": "$kind",
          "tool": "Edit",
          $relativePathField
          "isNewFile": false,
          "replaceAll": $replaceAll,
          "diffText": $diffText,
          "linesAdded": $linesAdded,
          "linesRemoved": $linesRemoved,
          "command": null,
          "createdAtMs": 1797120010000,
          "expiresAtMs": 1797120100000
        }
      }
    """.trimIndent()

    val tooLongDiff = "\"" + "a".repeat(A2aTaskLimits.MAX_APPROVAL_DIFF_CHARS + 1) + "\""

    val invalidPayloads = listOf(
      // Unknown approval kind in TaskSummary.pendingApproval and approval.get
      wrapTaskWithApproval(pendingJson = baseApprovalSummary.replace("file_edit", "shell_exec")),
      approvalGetPayload(kind = "unknown_kind"),
      // Invalid state or unknown mode
      wrapTaskWithApproval(state = "paused"),
      wrapTaskWithApproval(modePart = "\"mode\":\"invalid_mode\","),
      wrapTaskWithApproval(modePart = "\"mode\":null,"),
      // Missing / blank / wrong-type relativePath
      wrapTaskWithApproval(pendingJson = baseApprovalSummary.replace("\"relativePath\": \"src/app.ts\",", "")),
      approvalGetPayload(relativePathField = ""),
      approvalGetPayload(relativePathField = "\"relativePath\":\"   \","),
      approvalGetPayload(relativePathField = "\"relativePath\":123,"),
      // Negative or non-integer counts
      wrapTaskWithApproval(pendingJson = baseApprovalSummary.replace("\"linesAdded\": 4", "\"linesAdded\": -1")),
      wrapTaskWithApproval(pendingJson = baseApprovalSummary.replace("\"linesRemoved\": 1", "\"linesRemoved\": -2")),
      wrapTaskWithApproval(approvalCountPart = "\"approvalCount\":-1,"),
      wrapTaskWithApproval(approvalCountPart = "\"approvalCount\":1.5,"),
      approvalGetPayload(linesAdded = "-1"),
      approvalGetPayload(linesRemoved = "-1"),
      // Wrong field types or oversized diff in approval.get
      approvalGetPayload(replaceAll = "\"false\""),
      approvalGetPayload(diffText = tooLongDiff),
      // Invalid workspace.info payloads
      "{\"v\":1,\"ok\":true,\"workspace\":{\"configured\":\"true\",\"name\":\"p\",\"capabilities\":[]}}",
      "{\"v\":1,\"ok\":true,\"workspace\":{\"configured\":true,\"name\":123,\"capabilities\":[]}}",
      "{\"v\":1,\"ok\":true,\"workspace\":{\"configured\":true,\"name\":\"p\",\"capabilities\":\"read\"}}",
      "{\"v\":1,\"ok\":true,\"workspace\":{\"configured\":true,\"name\":\"p\",\"capabilities\":[123]}}",
      // Ambiguous envelope keys
      "{\"v\":1,\"ok\":true,\"workspace\":{\"configured\":true,\"name\":null,\"capabilities\":[]},\"task\":{\"taskId\":\"t1\",\"state\":\"done\",\"proposalState\":\"none\",\"title\":\"x\",\"createdAtMs\":1,\"outputChars\":0,\"preview\":\"\",\"queuePosition\":0}}",
      approvalGetPayload().dropLast(1) + ",\"task\":null}",
      // Malformed JSON
      "{\"v\":1,\"ok\":true,\"workspace\":",
      "{\"v\":1,\"ok\":true,\"approval\":{\"approvalId\":\"1\"",
    )

    for (raw in invalidPayloads) {
      assertNull(A2aTaskJson.decodeResponse(raw), "Expected null for invalid payload: $raw")
    }
  }

  @Test fun stateStoreTracksWorkspaceInfoApprovalDetailActiveStateAndClearsCleanly() {
    val store = A2aTaskStateStore()
    assertNull(store.workspaceInfo())
    assertNull(store.workspaceInfoFlow.value)
    assertNull(store.activeApprovalDetail())
    assertNull(store.activeApprovalDetailFlow.value)
    assertFalse(store.hasActiveTasks())

    val wsInfo = A2aWorkspaceInfoRecord(
      configured = true,
      name = "haku-v2",
      capabilities = listOf("read", "edit", "write"),
    )
    store.putWorkspaceInfo(wsInfo)
    assertEquals(wsInfo, store.workspaceInfo())
    assertEquals(wsInfo, store.workspaceInfoFlow.value)

    val appr1 = A2aApprovalSummaryRecord(
      approvalId = "appr-1",
      kind = A2aApprovalKind.FILE_EDIT,
      tool = "Edit",
      relativePath = "README.md",
      isNewFile = false,
      linesAdded = 2,
      linesRemoved = 1,
      createdAtMs = 1_000L,
      expiresAtMs = 91_000L,
    )
    val detail1 = A2aApprovalDetailRecord(
      approvalId = "appr-1",
      taskId = "task-ws",
      workspaceName = "haku-v2",
      kind = A2aApprovalKind.FILE_EDIT,
      tool = "Edit",
      relativePath = "README.md",
      isNewFile = false,
      replaceAll = false,
      diffText = "-old\n+new\n",
      linesAdded = 2,
      linesRemoved = 1,
      command = null,
      createdAtMs = 1_000L,
      expiresAtMs = 91_000L,
    )

    val waitingTask = A2aTaskSummaryRecord(
      taskId = "task-ws",
      clientTaskId = "c-ws",
      state = A2aTaskState.WAITING_APPROVAL,
      proposalState = A2aProposalState.NONE,
      title = "แก้ README.md",
      createdAtMs = 1_000L,
      mode = A2aTaskMode.WORKSPACE,
      workspaceName = "haku-v2",
      pendingApproval = appr1,
      approvalCount = 1,
    )
    store.mergeTask(waitingTask)
    assertTrue(store.hasActiveTasks())

    store.putActiveApprovalDetail(detail1)
    assertEquals(detail1, store.activeApprovalDetail())
    assertEquals(detail1, store.activeApprovalDetailFlow.value)

    // Unrelated task merge must not wipe active approval for waitingTask.
    val otherDone = A2aTaskSummaryRecord(
      taskId = "task-other",
      state = A2aTaskState.DONE,
      proposalState = A2aProposalState.NONE,
      title = "Done",
      createdAtMs = 500L,
    )
    store.mergeTask(otherDone)
    assertEquals(detail1, store.activeApprovalDetail())

    // Transitioning out of WAITING_APPROVAL via mergeTask clears cached activeApprovalDetail.
    store.mergeTask(waitingTask.copy(state = A2aTaskState.RUNNING, pendingApproval = null))
    assertNull(store.activeApprovalDetail())
    assertNull(store.activeApprovalDetailFlow.value)
    assertTrue(store.hasActiveTasks())

    // Attempting to cache an approval detail for a task not in WAITING_APPROVAL is ignored.
    store.putActiveApprovalDetail(detail1)
    assertNull(store.activeApprovalDetail())

    // Re-enter WAITING_APPROVAL and cache detail2; mergeTaskList keeps it while WAITING_APPROVAL,
    // then clears it when task leaves WAITING_APPROVAL or drops from refreshed list.
    val appr2 = appr1.copy(approvalId = "appr-2")
    val detail2 = detail1.copy(approvalId = "appr-2")
    val waitingAgain = waitingTask.copy(state = A2aTaskState.WAITING_APPROVAL, pendingApproval = appr2, approvalCount = 2)
    store.mergeTask(waitingAgain)
    store.putActiveApprovalDetail(detail2)
    assertEquals(detail2, store.activeApprovalDetail())

    store.mergeTaskList(listOf(waitingAgain, otherDone))
    assertEquals(detail2, store.activeApprovalDetail())

    store.mergeTaskList(listOf(waitingAgain.copy(state = A2aTaskState.DONE, pendingApproval = null)))
    assertNull(store.activeApprovalDetail())
    assertFalse(store.hasActiveTasks())

    // clear() wipes workspaceInfo, tasks, results, and activeApprovalDetail.
    store.mergeTask(waitingAgain)
    store.putResult("task-ws", "สรุปผล")
    store.putActiveApprovalDetail(detail2)
    assertNotNull(store.workspaceInfo())
    assertTrue(store.tasks().isNotEmpty())
    assertEquals("สรุปผล", store.resultText("task-ws"))
    assertNotNull(store.activeApprovalDetail())

    store.clear()
    assertNull(store.workspaceInfo())
    assertNull(store.workspaceInfoFlow.value)
    assertTrue(store.tasks().isEmpty())
    assertNull(store.resultText("task-ws"))
    assertNull(store.activeApprovalDetail())
    assertNull(store.activeApprovalDetailFlow.value)
    assertFalse(store.hasActiveTasks())
  }

  private companion object {
    const val SHA = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
    const val TID = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    const val AID = "0123456789abcdef0123456789abcdef"

    fun approvalJson(
      approvalId: String = AID,
      taskId: String = TID,
      kind: String = "file_edit",
      path: String = "README.md",
      ws: String = "my-project",
      diff: String = "d",
    ) = "{\"v\":1,\"ok\":true,\"approval\":{\"approvalId\":\"$approvalId\",\"taskId\":\"$taskId\"," +
      "\"workspaceName\":\"$ws\",\"kind\":\"$kind\",\"tool\":\"Edit\",\"relativePath\":\"$path\"," +
      "\"isNewFile\":false,\"replaceAll\":false,\"diffText\":\"$diff\",\"linesAdded\":1,\"linesRemoved\":1," +
      "\"createdAtMs\":1,\"expiresAtMs\":2}}"
  }

  @Test fun sha256HelperMatchesKnownVectorAndRespondRequiresValidDigest() {
    assertEquals(SHA, A2aTaskRules.sha256Hex("hello"))
    assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", A2aTaskRules.sha256Hex(""))
    assertFailsWith<IllegalArgumentException> {
      A2aTaskJson.encodeApprovalRespondRequest(TID, AID, A2aApprovalDecision.ALLOW, "abc")
    }
  }

  @Test fun approvalDecoderRejectsFileReadBadIdsAndOversizedFields() {
    assertNotNull(A2aTaskJson.decodeResponse(approvalJson()))
    assertNull(A2aTaskJson.decodeResponse(approvalJson(kind = "file_read")))
    assertNull(A2aTaskJson.decodeResponse(approvalJson(approvalId = "ABCDEF0123456789abcdef0123456789")))
    assertNull(A2aTaskJson.decodeResponse(approvalJson(approvalId = "short")))
    assertNull(A2aTaskJson.decodeResponse(approvalJson(taskId = "t1")))
    assertNotNull(A2aTaskJson.decodeResponse(approvalJson(path = "a".repeat(512))))
    assertNull(A2aTaskJson.decodeResponse(approvalJson(path = "a".repeat(513))))
    assertNotNull(A2aTaskJson.decodeResponse(approvalJson(ws = "w".repeat(120))))
    assertNull(A2aTaskJson.decodeResponse(approvalJson(ws = "w".repeat(121))))
    assertNotNull(A2aTaskJson.decodeResponse(approvalJson(diff = "x".repeat(32_000))))
    assertNull(A2aTaskJson.decodeResponse(approvalJson(diff = "x".repeat(32_001))))
  }

  @Test fun approvalDecoderMakesSpoofCharactersVisible() {
    val out = assertIs<A2aTaskRpcOutput.ApprovalDetail>(
      A2aTaskJson.decodeResponse(approvalJson(path = "a\\u202Eb\\u200Bc.txt", ws = "w\\u0007s")),
    )
    assertEquals("a\uFFFDb\uFFFDc.txt", out.approval.relativePath)
    assertEquals("w\uFFFDs", out.approval.workspaceName)
  }

  @Test fun displaySafeKeepsNewlineTabAndThaiButReplacesControlAndBidi() {
    assertEquals("a\nb\tสวัสดี 😀", A2aTaskRules.displaySafe("a\nb\tสวัสดี 😀"))
    for (c in listOf('\u0000', '\r', '\u007F', '\u0085', '\u200B', '\u200F', '\u202A', '\u202E', '\u2066', '\u2069', '\uFEFF')) {
      assertEquals("x\uFFFDy", A2aTaskRules.displaySafe("x${c}y"), "char ${c.code}")
    }
    assertEquals("a\u2065b\u2070", A2aTaskRules.displaySafe("a\u2065b\u2070"))
  }

  @Test fun stateStoreAcceptsApprovalDetailOnlyForKnownWaitingTaskWithMatchingIds() {
    val store = A2aTaskStateStore()
    val summary = A2aApprovalSummaryRecord(AID, A2aApprovalKind.FILE_EDIT, "Edit", "a.txt", false, 1, 1, 1L, 2L)
    val detail = A2aApprovalDetailRecord(AID, TID, "ws", A2aApprovalKind.FILE_EDIT, "Edit", "a.txt", diffText = "d", createdAtMs = 1L, expiresAtMs = 2L)
    val waiting = A2aTaskSummaryRecord(
      taskId = TID, state = A2aTaskState.WAITING_APPROVAL, title = "t", createdAtMs = 1L,
      mode = A2aTaskMode.WORKSPACE, pendingApproval = summary,
    )

    store.putActiveApprovalDetail(detail) // unknown task
    assertNull(store.activeApprovalDetail())

    store.mergeTask(waiting.copy(pendingApproval = null)) // no pending approval
    store.putActiveApprovalDetail(detail)
    assertNull(store.activeApprovalDetail())

    store.mergeTask(waiting.copy(pendingApproval = summary.copy(approvalId = "f".repeat(32)))) // other id
    store.putActiveApprovalDetail(detail)
    assertNull(store.activeApprovalDetail())

    store.mergeTask(waiting)
    store.putActiveApprovalDetail(detail)
    assertEquals(detail, store.activeApprovalDetail())
  }
}
