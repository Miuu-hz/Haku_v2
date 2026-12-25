package com.bbpillow.haku.network.external

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageStore
import com.bbpillow.haku.page.editor.PageEditorState
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummarySource
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class A2aTaskContractTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val pages = PageStore(db)
  private val at = 1_797_120_000_000L

  @AfterTest fun close() = db.close()

  @Test fun encodeRequestsRoundTripWithThaiQuotesNewlinesBackslashesAndEmojis() {
    val withAttachment = A2aTaskStartInput(
      clientTaskId = "550e8400-e29b-41d4-a716-446655440000",
      prompt = "  ช่วยร่าง \"แผนงาน\"\n2 สัปดาห์ \\ backslash 😀👍  ",
      project = "all",
      attachment = A2aTaskAttachmentInput(
        title = "ไอเดีย \"สาขาใหม่\" 🚀",
        text = "# ไอเดีย \"สาขาใหม่\" 🚀\n\nบรรทัด1\\2\t\r\nท้าย",
      ),
    )
    val startWithAttRaw = A2aTaskJson.encodeStartRequest(withAttachment)
    val startWithAtt = assertNotNull(A2aTaskJson.parseJsonObject(startWithAttRaw))
    assertEquals(1L, startWithAtt["v"])
    assertEquals("task.start", startWithAtt["op"])
    assertEquals("550e8400-e29b-41d4-a716-446655440000", startWithAtt["clientTaskId"])
    assertEquals("all", startWithAtt["project"])
    assertEquals("ช่วยร่าง \"แผนงาน\"\n2 สัปดาห์ \\ backslash 😀👍", startWithAtt["prompt"])
    @Suppress("UNCHECKED_CAST")
    val attObj = assertIs<Map<String, Any?>>(startWithAtt["attachment"])
    assertEquals("ไอเดีย \"สาขาใหม่\" 🚀", attObj["title"])
    assertEquals("# ไอเดีย \"สาขาใหม่\" 🚀\n\nบรรทัด1\\2\t\r\nท้าย", attObj["text"])

    val withoutAttachment = A2aTaskStartInput(
      clientTaskId = "client-key_2",
      prompt = "สรุปงานวันนี้",
    )
    val startNoAtt = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeStartRequest(withoutAttachment)))
    assertEquals(1L, startNoAtt["v"])
    assertEquals("task.start", startNoAtt["op"])
    assertEquals("client-key_2", startNoAtt["clientTaskId"])
    assertEquals("all", startNoAtt["project"])
    assertEquals("สรุปงานวันนี้", startNoAtt["prompt"])
    assertFalse(startNoAtt.containsKey("attachment"))
    assertFalse(startNoAtt.containsKey("continueTaskId"))

    val earlier = "0f".repeat(16)
    val continued = A2aTaskStartInput(clientTaskId = "c-next", prompt = "ต่อ", continueTaskId = earlier)
    assertNull(A2aTaskRules.validateInput(continued))
    assertEquals(earlier, assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeStartRequest(continued)))["continueTaskId"])
    for (bad in listOf("", "0F".repeat(16), "0f".repeat(15), "0f".repeat(17))) {
      assertNotNull(A2aTaskRules.validateInput(continued.copy(continueTaskId = bad)), bad)
    }

    val taskId = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    val statusSingle = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeStatusRequest(taskId)))
    assertEquals(1L, statusSingle["v"])
    assertEquals("task.status", statusSingle["op"])
    assertEquals(taskId, statusSingle["taskId"])

    val statusList = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeStatusRequest(null)))
    assertEquals(1L, statusList["v"])
    assertEquals("task.status", statusList["op"])
    assertFalse(statusList.containsKey("taskId"))

    val resultReq = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeResultRequest(taskId)))
    assertEquals(1L, resultReq["v"])
    assertEquals("task.result", resultReq["op"])
    assertEquals(taskId, resultReq["taskId"])

    val stopReq = assertNotNull(A2aTaskJson.parseJsonObject(A2aTaskJson.encodeStopRequest(taskId)))
    assertEquals(1L, stopReq["v"])
    assertEquals("task.stop", stopReq["op"])
    assertEquals(taskId, stopReq["taskId"])
  }

  @Test fun decodeResponsesAllWireShapesUnicodeEscapesAndUnknownFields() {
    val singleJson = """
      {
        "v": 1,
        "ok": true,
        "extraEnvelope": { "nested": [1, 2.5, true, false, null, { "k": "v" }] },
        "task": {
          "taskId": "a1b2c3d4e5f60718293a4b5c6d7e8f90",
          "clientTaskId": "uuid-or-idempotency-key",
          "state": "running",
          "proposalState": "none",
          "title": "\u0E2A\u0E23\u0E38\u0E1B \"แผน\"\n\\test \uD83D\uDE00",
          "createdAtMs": 1797120000000,
          "startedAtMs": 1797120000100,
          "finishedAtMs": null,
          "outputChars": 412,
          "preview": "ข้อความตัวอย่าง\nบรรทัดที่ 2 \\ \"quote\" 🚀",
          "errorCode": null,
          "errorMessage": null,
          "proposalMessage": null,
          "queuePosition": 0,
          "unknownTaskField": [true, null, "ignored"]
        }
      }
    """.trimIndent()
    val singleOut = assertIs<A2aTaskRpcOutput.Task>(A2aTaskJson.decodeResponse(singleJson))
    assertEquals("a1b2c3d4e5f60718293a4b5c6d7e8f90", singleOut.task.taskId)
    assertEquals("uuid-or-idempotency-key", singleOut.task.clientTaskId)
    assertEquals(A2aTaskState.RUNNING, singleOut.task.state)
    assertEquals(A2aProposalState.NONE, singleOut.task.proposalState)
    assertEquals("สรุป \"แผน\"\n\\test 😀", singleOut.task.title)
    assertEquals(1_797_120_000_000L, singleOut.task.createdAtMs)
    assertEquals(1_797_120_000_100L, singleOut.task.startedAtMs)
    assertNull(singleOut.task.finishedAtMs)
    assertEquals(412, singleOut.task.outputChars)
    assertEquals("ข้อความตัวอย่าง\nบรรทัดที่ 2 \\ \"quote\" 🚀", singleOut.task.preview)
    assertEquals(0, singleOut.task.queuePosition)

    val listJson = """
      {
        "v": 1,
        "ok": true,
        "tasks": [
          ${taskJson("t1", "queued", "none", 100L, queuePos = 2)},
          ${taskJson("t2", "running", "sending", 200L)},
          ${taskJson("t3", "done", "needs_consent", 300L)},
          ${taskJson("t4", "done", "delivered", 400L)},
          ${taskJson("t5", "failed", "pending_delivery", 500L)},
          ${taskJson("t6", "stopped", "failed", 600L)}
        ]
      }
    """.trimIndent()
    val listOut = assertIs<A2aTaskRpcOutput.TaskList>(A2aTaskJson.decodeResponse(listJson))
    assertEquals(6, listOut.tasks.size)
    assertEquals(
      listOf(
        A2aTaskState.QUEUED,
        A2aTaskState.RUNNING,
        A2aTaskState.DONE,
        A2aTaskState.DONE,
        A2aTaskState.FAILED,
        A2aTaskState.STOPPED,
      ),
      listOut.tasks.map { it.state },
    )
    assertEquals(
      listOf(
        A2aProposalState.NONE,
        A2aProposalState.SENDING,
        A2aProposalState.NEEDS_CONSENT,
        A2aProposalState.DELIVERED,
        A2aProposalState.PENDING_DELIVERY,
        A2aProposalState.FAILED,
      ),
      listOut.tasks.map { it.proposalState },
    )
    assertEquals(2, listOut.tasks[0].queuePosition)

    val resultJson = """
      {
        "v": 1,
        "ok": true,
        "task": ${taskJson("t4", "done", "delivered", 400L)},
        "resultText": "ผลลัพธ์เต็ม\n\"หัวข้อ\" \\ 😀"
      }
    """.trimIndent()
    val resultOut = assertIs<A2aTaskRpcOutput.TaskResult>(A2aTaskJson.decodeResponse(resultJson))
    assertEquals("t4", resultOut.result.task.taskId)
    assertEquals("ผลลัพธ์เต็ม\n\"หัวข้อ\" \\ 😀", resultOut.result.resultText)

    val nullResultJson = """
      {
        "v": 1,
        "ok": true,
        "task": ${taskJson("t1", "queued", "none", 100L, queuePos = 1)},
        "resultText": null
      }
    """.trimIndent()
    val nullResultOut = assertIs<A2aTaskRpcOutput.TaskResult>(A2aTaskJson.decodeResponse(nullResultJson))
    assertNull(nullResultOut.result.resultText)

    val errJson = """
      {
        "v": 1,
        "ok": false,
        "error": {
          "code": "queue_full",
          "message": "คิวงานบนคอมเต็มแล้ว (สูงสุด 5 งาน) กรุณารอสักครู่"
        }
      }
    """.trimIndent()
    val errOut = assertIs<A2aTaskRpcOutput.Error>(A2aTaskJson.decodeResponse(errJson))
    assertEquals("queue_full", errOut.error.code)
    assertEquals("คิวงานบนคอมเต็มแล้ว (สูงสุด 5 งาน) กรุณารอสักครู่", errOut.error.message)
  }

  @Test fun decodeResponseFailsClosedOnMalformedJsonWrongTypesAndUnknownEnums() {
    val validTask = taskJson("t1", "running", "none", 100L)
    val invalidPayloads = listOf(
      "",
      "   \n\t ",
      "[]",
      "\"string\"",
      "123",
      "null",
      "{\"v\":1,\"ok\":true,\"task\":",
      "{\"v\":1,\"ok\":true,\"task\":$validTask} trailing",
      "{\"v\":1,\"ok\":true,\"task\":$validTask,}",
      "{\"v\":1,\"ok\":false,\"error\":{\"code\":\"x\",\"message\":\"y\"},}",
      "{\"v\":2,\"ok\":false,\"error\":{\"code\":\"x\",\"message\":\"y\"}}",
      "{\"v\":\"1\",\"ok\":false,\"error\":{\"code\":\"x\",\"message\":\"y\"}}",
      "{\"v\":1,\"ok\":\"true\",\"task\":$validTask}",
      "{\"v\":1,\"ok\":true}",
      "{\"v\":1,\"ok\":true,\"task\":$validTask,\"tasks\":[]}",
      "{\"v\":1,\"ok\":true,\"task\":$validTask,\"resultText\":123}",
      "{\"v\":1,\"ok\":true,\"task\":${taskJson("t1", "unknown_state", "none", 100L)}}",
      "{\"v\":1,\"ok\":true,\"task\":${taskJson("t1", "done", "unknown_proposal", 100L)}}",
      "{\"v\":1,\"ok\":true,\"task\":{\"taskId\":\"t1\",\"state\":\"done\",\"proposalState\":\"none\",\"title\":\"x\",\"createdAtMs\":1.5,\"outputChars\":0,\"preview\":\"\",\"queuePosition\":0}}",
      "{\"v\":1,\"ok\":true,\"task\":{\"taskId\":\"t1\",\"state\":\"done\",\"proposalState\":\"none\",\"title\":\"x\",\"createdAtMs\":-1,\"outputChars\":0,\"preview\":\"\",\"queuePosition\":0}}",
      "{\"v\":1,\"ok\":true,\"task\":{\"taskId\":\"t1\",\"state\":\"done\",\"proposalState\":\"none\",\"title\":\"x\",\"createdAtMs\":10,\"outputChars\":-5,\"preview\":\"\",\"queuePosition\":0}}",
      "{\"v\":1,\"ok\":true,\"task\":{\"taskId\":\"t1\",\"state\":\"done\",\"proposalState\":\"none\",\"title\":\"x\",\"createdAtMs\":10,\"outputChars\":0,\"preview\":\"\",\"queuePosition\":0,\"startedAtMs\":\"bad\"}}",
      "{\"v\":1,\"ok\":true,\"task\":{\"taskId\":\"t1\",\"state\":\"done\",\"proposalState\":\"none\",\"title\":\"\\u12G4\",\"createdAtMs\":10,\"outputChars\":0,\"preview\":\"\",\"queuePosition\":0}}",
      "{\"v\":1,\"ok\":true,\"task\":{\"taskId\":\"t1\",\"state\":\"done\",\"proposalState\":\"none\",\"title\":\"line1\nline2\",\"createdAtMs\":10,\"outputChars\":0,\"preview\":\"\",\"queuePosition\":0}}",
      "{\"v\":1,\"ok\":false,\"error\":{\"code\":\"\",\"message\":\"bad\"}}",
      "{\"v\":1,\"ok\":false,\"error\":\"not-an-object\"}",
      "{\"v\":1,\"ok\":true,\"tasks\":[$validTask, {\"taskId\":\"bad\"}]}",
    )
    for (raw in invalidPayloads) {
      assertNull(A2aTaskJson.decodeResponse(raw), "Expected null for payload: $raw")
    }
  }

  @Test fun validateInputEnforcesLimitsAndBuildPreviewReturnsExactOutboundText() {
    val validMax = A2aTaskStartInput(
      clientTaskId = "client_1-OK",
      prompt = "  " + "ก".repeat(A2aTaskLimits.MAX_PROMPT_CHARS) + "  ",
      attachment = A2aTaskAttachmentInput(
        title = "A".repeat(A2aTaskLimits.MAX_ATTACHMENT_TITLE_CHARS),
        text = "ข".repeat(A2aTaskLimits.MAX_ATTACHMENT_CHARS),
      ),
    )
    assertNull(A2aTaskRules.validateInput(validMax))

    assertNotNull(A2aTaskRules.validateInput(validMax.copy(clientTaskId = "")))
    assertNotNull(A2aTaskRules.validateInput(validMax.copy(clientTaskId = "bad id")))
    assertNotNull(A2aTaskRules.validateInput(validMax.copy(clientTaskId = "a".repeat(65))))
    assertNotNull(A2aTaskRules.validateInput(validMax.copy(project = "   ")))
    assertNotNull(A2aTaskRules.validateInput(validMax.copy(prompt = "   \n\t ")))
    assertNotNull(A2aTaskRules.validateInput(validMax.copy(prompt = "ก".repeat(A2aTaskLimits.MAX_PROMPT_CHARS + 1))))
    assertNotNull(
      A2aTaskRules.validateInput(
        validMax.copy(attachment = A2aTaskAttachmentInput(title = "ok", text = "   ")),
      ),
    )
    assertNotNull(
      A2aTaskRules.validateInput(
        validMax.copy(
          attachment = A2aTaskAttachmentInput(
            title = "A".repeat(A2aTaskLimits.MAX_ATTACHMENT_TITLE_CHARS + 1),
            text = "ok",
          ),
        ),
      ),
    )
    assertNotNull(
      A2aTaskRules.validateInput(
        validMax.copy(
          attachment = A2aTaskAttachmentInput(
            title = "ok",
            text = "ข".repeat(A2aTaskLimits.MAX_ATTACHMENT_CHARS + 1),
          ),
        ),
      ),
    )

    val noAttPreview = A2aTaskRules.buildPreview(
      A2aTaskStartInput(clientTaskId = "c1", prompt = "  ช่วยสรุปโน้ตนี้  "),
    )
    assertEquals("ช่วยสรุปโน้ตนี้", noAttPreview.outboundText)
    assertEquals("ช่วยสรุปโน้ตนี้".length, noAttPreview.totalChars)
    assertNull(noAttPreview.attachmentTitle)
    assertNull(noAttPreview.attachmentText)

    val mdAtt = A2aTaskAttachmentInput(
      title = "ประชุมทีม",
      text = "# ประชุมทีม\n\nรายการที่ต้องทำ",
    )
    val withMdPreview = A2aTaskRules.buildPreview(
      A2aTaskStartInput(clientTaskId = "c2", prompt = "สรุปให้หน่อย", attachment = mdAtt),
    )
    assertEquals("สรุปให้หน่อย\n\n# ประชุมทีม\n\nรายการที่ต้องทำ", withMdPreview.outboundText)
    assertEquals(withMdPreview.outboundText.length, withMdPreview.totalChars)

    val plainAtt = A2aTaskAttachmentInput(
      title = "หัวข้อแยก",
      text = "เนื้อหาอย่างเดียว",
    )
    val withPlainPreview = A2aTaskRules.buildPreview(
      A2aTaskStartInput(clientTaskId = "c3", prompt = "สรุป", attachment = plainAtt),
    )
    assertEquals("สรุป\n\n# หัวข้อแยก\n\nเนื้อหาอย่างเดียว", withPlainPreview.outboundText)
    assertEquals(withPlainPreview.outboundText.length, withPlainPreview.totalChars)
  }

  @Test fun preparePageAttachmentEnforcesFailClosedLocksAndGraphemeSafeTruncation() {
    assertIs<A2aPageAttachmentOutput.NotFound>(A2aTaskRules.preparePageAttachment(pages, ""))
    assertIs<A2aPageAttachmentOutput.NotFound>(A2aTaskRules.preparePageAttachment(pages, "missing-page"))

    pages.putPage(PageRecord("p-locked", PageKind.NOTE, null, "ความลับ", aiExternal = false, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-locked", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-locked", sort = 1024.0, text = "ห้ามส่งออก", updatedUtcMs = at))))
    val lockedRes = assertIs<A2aPageAttachmentOutput.Locked>(A2aTaskRules.preparePageAttachment(pages, "p-locked"))
    assertEquals("p-locked", lockedRes.pageId)

    pages.putPage(PageRecord("p-open-src", PageKind.NOTE, null, "เปิด", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-open-src", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-open-src", sort = 1024.0, text = "ข้อมูลเปิด", updatedUtcMs = at))))

    val mixedSummaryMeta = SummaryMeta(
      scope = "cat-1",
      writer = SummaryWriter.E2B,
      status = SummaryStatus.FRESH,
      generatedText = "สรุป",
      sources = listOf(SummarySource("p-open-src", "fp1"), SummarySource("p-locked", "fp2")),
    )
    pages.putPage(PageRecord("p-sum-locked", PageKind.SUMMARY, "cat-1", "สรุปรวม", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks(
      "p-sum-locked",
      listOf(BlockWriteOp.Upsert(BlockRecord("b3", "p-sum-locked", sort = 1024.0, type = BlockType.HAKU_SUMMARY, text = "สรุป", props = mixedSummaryMeta.encode(), updatedUtcMs = at))),
    )
    assertIs<A2aPageAttachmentOutput.Locked>(A2aTaskRules.preparePageAttachment(pages, "p-sum-locked"))

    val openSummaryMeta = SummaryMeta(
      scope = "cat-1",
      writer = SummaryWriter.E2B,
      status = SummaryStatus.FRESH,
      generatedText = "สรุปเปิด",
      sources = listOf(SummarySource("p-open-src", "fp1")),
    )
    pages.putPage(PageRecord("p-sum-open", PageKind.SUMMARY, "cat-1", "สรุปเปิด", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks(
      "p-sum-open",
      listOf(BlockWriteOp.Upsert(BlockRecord("b4", "p-sum-open", sort = 1024.0, type = BlockType.HAKU_SUMMARY, text = "สรุปเปิด", props = openSummaryMeta.encode(), updatedUtcMs = at))),
    )
    val openSummaryOut = assertIs<A2aPageAttachmentOutput.Ready>(A2aTaskRules.preparePageAttachment(pages, "p-sum-open"))
    assertFalse(openSummaryOut.truncated)

    pages.putPage(PageRecord("p-empty", PageKind.NOTE, null, "   ", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    assertIs<A2aPageAttachmentOutput.Empty>(A2aTaskRules.preparePageAttachment(pages, "p-empty"))

    val expectedShort = PageEditorState(
      pageId = "p-open-src",
      title = "เปิด",
      blocks = pages.blocks("p-open-src"),
    ).toMarkdown(includeTitle = true).trim()
    val shortReady = assertIs<A2aPageAttachmentOutput.Ready>(A2aTaskRules.preparePageAttachment(pages, "p-open-src"))
    assertEquals("เปิด", shortReady.attachment.title)
    assertEquals(expectedShort, shortReady.attachment.text)
    assertFalse(shortReady.truncated)

    // Multi-block page > 36_000 chars with a Thai grapheme cluster ("ก่ำ", 3 UTF-16 code units)
    // straddling index 36_000. Block texts stay <= 5_000 chars per PageRules.MAX_BLOCK_TEXT_CHARS.
    pages.putPage(PageRecord("p-long-thai", PageKind.NOTE, null, "A", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    // 8 blocks: "# A" (3) + 8 * "\n\n" (16) + 7 * 4_500 (31_500) = 31_519 chars before block 8.
    // Block 8 puts 4_480 'ก' (reaching 35_999) + "ก่ำ" (3 UTF-16 code units, 35_999..36_002) straddling 36_000.
    val longThaiOps = buildList {
      for (idx in 1..7) {
        add(
          BlockWriteOp.Upsert(
            BlockRecord("lt-$idx", "p-long-thai", sort = idx * 1024.0, text = "ก".repeat(4_500), updatedUtcMs = at),
          ),
        )
      }
      add(
        BlockWriteOp.Upsert(
          BlockRecord("lt-8", "p-long-thai", sort = 8 * 1024.0, text = "ก".repeat(4_480) + "ก่ำ" + "ข".repeat(100), updatedUtcMs = at),
        ),
      )
    }
    pages.putBlocks("p-long-thai", longThaiOps)
    val longThaiOut = assertIs<A2aPageAttachmentOutput.Ready>(A2aTaskRules.preparePageAttachment(pages, "p-long-thai"))
    assertTrue(longThaiOut.truncated)
    assertEquals(35_999, longThaiOut.attachment.text.length)
    assertTrue(longThaiOut.attachment.text.endsWith("ก"))
    assertFalse(longThaiOut.attachment.text.last().isHighSurrogate())

    // Surrogate-pair emoji ("😀", 2 code units) straddling index 36_000 -> stops at 35_999.
    pages.putPage(PageRecord("p-long-emoji", PageKind.NOTE, null, "A", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    val longEmojiOps = buildList {
      for (idx in 1..7) {
        add(
          BlockWriteOp.Upsert(
            BlockRecord("le-$idx", "p-long-emoji", sort = idx * 1024.0, text = "a".repeat(4_500), updatedUtcMs = at),
          ),
        )
      }
      add(
        BlockWriteOp.Upsert(
          BlockRecord("le-8", "p-long-emoji", sort = 8 * 1024.0, text = "a".repeat(4_480) + "😀" + "z".repeat(50), updatedUtcMs = at),
        ),
      )
    }
    pages.putBlocks("p-long-emoji", longEmojiOps)
    val longEmojiOut = assertIs<A2aPageAttachmentOutput.Ready>(A2aTaskRules.preparePageAttachment(pages, "p-long-emoji"))
    assertTrue(longEmojiOut.truncated)
    assertEquals(35_999, longEmojiOut.attachment.text.length)
    assertFalse(longEmojiOut.attachment.text.last().isHighSurrogate())
  }

  @Test fun stateStoreLifecycleMergesRefreshesCapsAt20TracksActiveAndClears() {
    val store = A2aTaskStateStore()
    assertTrue(store.tasks().isEmpty())
    assertFalse(store.hasActiveTasks())

    val tQueued = summary("t-main", A2aTaskState.QUEUED, A2aProposalState.NONE, createdAtMs = 1_000L, queuePosition = 1)
    store.mergeTask(tQueued)
    assertTrue(store.hasActiveTasks())

    store.mergeTask(tQueued.copy(state = A2aTaskState.RUNNING, queuePosition = 0))
    assertTrue(store.hasActiveTasks())

    store.mergeTask(tQueued.copy(state = A2aTaskState.DONE, proposalState = A2aProposalState.SENDING))
    assertTrue(store.hasActiveTasks())

    store.mergeTask(tQueued.copy(state = A2aTaskState.DONE, proposalState = A2aProposalState.NEEDS_CONSENT))
    assertTrue(store.hasActiveTasks())

    store.mergeTask(tQueued.copy(state = A2aTaskState.DONE, proposalState = A2aProposalState.DELIVERED))
    assertFalse(store.hasActiveTasks())

    store.mergeTask(tQueued.copy(state = A2aTaskState.DONE, proposalState = A2aProposalState.PENDING_DELIVERY))
    assertFalse(store.hasActiveTasks())

    store.mergeTask(tQueued.copy(state = A2aTaskState.FAILED, proposalState = A2aProposalState.NONE))
    assertFalse(store.hasActiveTasks())

    store.mergeTask(tQueued.copy(state = A2aTaskState.STOPPED, proposalState = A2aProposalState.NONE))
    assertFalse(store.hasActiveTasks())

    store.clear()
    assertTrue(store.tasks().isEmpty())

    // Cap at 20, sorted newest first, and prune evicted cached results.
    for (i in 0 until 25) {
      val idx = (i * 7) % 25 // scrambled insertion order
      val id = "task-$idx"
      store.mergeTask(summary(id, A2aTaskState.DONE, A2aProposalState.DELIVERED, createdAtMs = 100L + idx))
      store.putResult(id, "result-$idx")
    }
    assertEquals(20, store.tasks().size)
    assertEquals((24 downTo 5).map { "task-$it" }, store.tasks().map { it.taskId })
    assertNull(store.resultText("task-0"))
    assertNull(store.resultText("task-4"))
    assertEquals("result-24", store.resultText("task-24"))

    // Full list refresh (reconnect recovery): replaces stale list, preserves surviving cached results.
    val refreshed = listOf(
      summary("task-10", A2aTaskState.DONE, A2aProposalState.DELIVERED, createdAtMs = 110L),
      summary("task-24", A2aTaskState.RUNNING, A2aProposalState.NONE, createdAtMs = 124L),
    )
    store.mergeTaskList(refreshed)
    assertEquals(listOf("task-24", "task-10"), store.tasks().map { it.taskId })
    assertEquals("result-24", store.resultText("task-24"))
    assertEquals("result-10", store.resultText("task-10"))
    assertNull(store.resultText("task-23"))
    assertTrue(store.hasActiveTasks())

    // putResult(A2aTaskResultOutput) updates both summary and cached resultText.
    store.putResult(
      A2aTaskResultOutput(
        task = summary("task-24", A2aTaskState.DONE, A2aProposalState.DELIVERED, createdAtMs = 124L),
        resultText = "final-24",
      ),
    )
    assertEquals("final-24", store.resultText("task-24"))
    assertFalse(store.hasActiveTasks())

    store.clear()
    assertTrue(store.tasks().isEmpty())
    assertNull(store.resultText("task-24"))
    assertNull(store.resultText("task-10"))
    assertFalse(store.hasActiveTasks())
  }

  private fun summary(
    taskId: String,
    state: A2aTaskState,
    proposalState: A2aProposalState,
    createdAtMs: Long,
    queuePosition: Int = 0,
  ) = A2aTaskSummaryRecord(
    taskId = taskId,
    clientTaskId = "client-$taskId",
    state = state,
    proposalState = proposalState,
    title = "Title $taskId",
    createdAtMs = createdAtMs,
    outputChars = 10,
    preview = "preview",
    queuePosition = queuePosition,
  )

  private fun taskJson(
    taskId: String,
    state: String,
    proposalState: String,
    createdAtMs: Long,
    queuePos: Int = 0,
  ): String = """
    {
      "taskId": "$taskId",
      "clientTaskId": null,
      "state": "$state",
      "proposalState": "$proposalState",
      "title": "งาน $taskId",
      "createdAtMs": $createdAtMs,
      "startedAtMs": null,
      "finishedAtMs": null,
      "outputChars": 12,
      "preview": "ตัวอย่าง",
      "errorCode": null,
      "errorMessage": null,
      "proposalMessage": null,
      "queuePosition": $queuePos
    }
  """.trimIndent()
}
