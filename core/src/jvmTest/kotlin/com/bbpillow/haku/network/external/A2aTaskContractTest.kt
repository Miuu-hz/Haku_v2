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
import okio.ByteString.Companion.decodeBase64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

  @Test fun plainTaskStartJsonIsUnchangedAndSectionWithFilesEncodesExpectedLiteralJson() {
    val plain = A2aTaskStartInput(
      clientTaskId = "c-plain",
      prompt = "สวัสดี",
    )
    assertEquals(
      """{"v":1,"op":"task.start","clientTaskId":"c-plain","project":"all","mode":"think","prompt":"สวัสดี"}""",
      A2aTaskJson.encodeStartRequest(plain),
    )

    val secId = "a3f91c00112233445566778899aabbcc"
    val f1 = "11".repeat(32)
    val f2 = "22".repeat(32)
    val withFiles = A2aTaskStartInput(
      clientTaskId = "c-sec",
      prompt = "ช่วยอ่านไฟล์",
      sectionId = secId,
      files = listOf(A2aFileRef(f1, "notes.txt"), A2aFileRef(f2, "photo.jpg")),
    )
    assertEquals(
      """{"v":1,"op":"task.start","clientTaskId":"c-sec","project":"all","mode":"think","prompt":"ช่วยอ่านไฟล์","sectionId":"$secId","files":[{"fileId":"$f1","name":"notes.txt"},{"fileId":"$f2","name":"photo.jpg"}]}""",
      A2aTaskJson.encodeStartRequest(withFiles),
    )
  }

  @Test fun sectionSyncForgetAndFileEncodersMatchLiteralJsonAndBase64Slice() {
    val sec1 = "a3f91c00112233445566778899aabbcc"
    val sec2 = "deadbeef001122334455667788990011"
    val fileId = "ab".repeat(32)

    assertEquals(
      """{"v":1,"op":"section.sync","sections":[]}""",
      A2aTaskJson.encodeSectionSyncRequest(emptyList()),
    )
    assertEquals(
      """{"v":1,"op":"section.sync","sections":[{"sectionId":"$sec1","afterSeq":0},{"sectionId":"$sec2","afterSeq":42}]}""",
      A2aTaskJson.encodeSectionSyncRequest(listOf(PcSectionCursor(sec1, 0L), PcSectionCursor(sec2, 42L))),
    )
    assertEquals(
      """{"v":1,"op":"section.forget","sectionIds":["$sec1","$sec2"]}""",
      A2aTaskJson.encodeSectionForgetRequest(listOf(sec1, sec2)),
    )

    val raw = byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x04, 0x05)
    val payload = PcFilePayload(fileId = fileId, name = "doc.txt", kind = PcFileKind.TEXT, gzip = true, bytes = raw)
    assertEquals(
      """{"v":1,"op":"file.begin","fileId":"$fileId","sectionId":"$sec1","kind":"text","encoding":"gzip","wireBytes":6}""",
      A2aTaskJson.encodeFileBeginRequest(sec1, payload),
    )
    assertEquals(
      """{"v":1,"op":"file.begin","fileId":"$fileId","sectionId":"$sec1","kind":"image","encoding":"none","wireBytes":1024}""",
      A2aTaskJson.encodeFileBeginRequest(fileId, sec1, PcFileKind.IMAGE, gzip = false, wireBytes = 1024),
    )

    val chunkJson = A2aTaskJson.encodeFileChunkRequest(fileId, offset = 2, bytes = raw, byteOffset = 2, byteCount = 3)
    val parsed = assertNotNull(A2aTaskJson.parseJsonObject(chunkJson))
    assertEquals(1L, parsed["v"])
    assertEquals("file.chunk", parsed["op"])
    assertEquals(fileId, parsed["fileId"])
    assertEquals(2L, parsed["offset"])
    val decodedSlice = assertNotNull((parsed["data"] as? String)?.decodeBase64())
    assertContentEquals(byteArrayOf(0x02, 0x03, 0x04), decodedSlice.toByteArray())
    // Standard base64 with '=' padding for 4 bytes -> 8 chars ending in '=='
    val paddedJson = A2aTaskJson.encodeFileChunkRequest(fileId, offset = 0, bytes = raw, byteOffset = 0, byteCount = 4)
    val paddedData = assertNotNull(A2aTaskJson.parseJsonObject(paddedJson))["data"] as String
    assertTrue(paddedData.endsWith("=="))

    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeSectionSyncRequest(listOf(PcSectionCursor("bad", 0))) }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeSectionSyncRequest(listOf(PcSectionCursor(sec1, -1))) }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeSectionForgetRequest(emptyList()) }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeFileBeginRequest("bad", sec1, PcFileKind.TEXT, true, 10) }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeFileBeginRequest(fileId, sec1, PcFileKind.TEXT, true, 0) }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeFileChunkRequest(fileId, -1, raw) }
    assertFailsWith<IllegalArgumentException> { A2aTaskJson.encodeFileChunkRequest(fileId, 0, ByteArray(0)) }
    assertFailsWith<IllegalArgumentException> {
      A2aTaskJson.encodeFileChunkRequest(fileId, 0, ByteArray(A2aTaskLimits.FILE_CHUNK_BYTES + 1))
    }
  }

  @Test fun sectionAndFileRepliesDecodeAndFailClosed() {
    val secId = "a3f91c00112233445566778899aabbcc"
    val fileId = "cd".repeat(32)

    val syncJson = """
      {
        "v": 1,
        "ok": true,
        "sections": [
          {
            "sectionId": "$secId",
            "known": true,
            "turns": [
              {
                "seq": 7,
                "taskId": "task-7",
                "clientTaskId": null,
                "origin": "pc",
                "state": "done",
                "title": "สรุปจากคอม",
                "prompt": "สรุปให้ที",
                "resultText": "เรียบร้อย",
                "errorMessage": null,
                "finishedAtMs": 1797120005000
              }
            ],
            "active": [
              {
                "taskId": "task-8",
                "clientTaskId": "c8",
                "state": "running",
                "proposalState": "none",
                "title": "กำลังทำ",
                "createdAtMs": 1797120006000,
                "outputChars": 0,
                "preview": "",
                "queuePosition": 0,
                "sectionId": "$secId",
                "origin": "phone"
              }
            ]
          }
        ],
        "more": true
      }
    """.trimIndent()
    val syncOut = assertIs<A2aTaskRpcOutput.Sections>(A2aTaskJson.decodeResponse(syncJson))
    assertTrue(syncOut.more)
    val update = syncOut.updates.single()
    assertEquals(secId, update.sectionId)
    assertTrue(update.known)
    val turn = update.turns.single()
    assertEquals(7L, turn.seq)
    assertEquals("task-7", turn.taskId)
    assertNull(turn.clientTaskId)
    assertTrue(turn.fromPc)
    assertEquals(A2aTaskState.DONE, turn.state)
    assertEquals("สรุปจากคอม", turn.title)
    assertEquals("สรุปให้ที", turn.prompt)
    assertEquals("เรียบร้อย", turn.resultText)
    assertNull(turn.errorMessage)
    assertEquals(1797120005000L, turn.finishedAtMs)

    val activeTask = update.active.single()
    assertEquals(secId, activeTask.sectionId)
    assertFalse(activeTask.fromPc)

    val forgottenOut = assertIs<A2aTaskRpcOutput.Forgotten>(
      A2aTaskJson.decodeResponse("""{"v":1,"ok":true,"forgotten":["$secId"]}"""),
    )
    assertEquals(listOf(secId), forgottenOut.sectionIds)

    val fileOut = assertIs<A2aTaskRpcOutput.File>(
      A2aTaskJson.decodeResponse("""{"v":1,"ok":true,"file":{"fileId":"$fileId","receivedBytes":131072,"complete":false}}"""),
    )
    assertEquals(PcFileState(fileId, 131_072, false), fileOut.file)

    val baseTurn = """{"seq":1,"taskId":"t1","clientTaskId":null,"origin":"phone","state":"done","title":"t","prompt":"p","resultText":"r","errorMessage":null,"finishedAtMs":10}"""
    val invalid = listOf(
      """{"v":1,"ok":true,"sections":[]}""", // missing more
      """{"v":1,"ok":true,"sections":[{"sectionId":"BAD","known":true,"turns":[],"active":[]}],"more":false}""",
      """{"v":1,"ok":true,"sections":[{"sectionId":"$secId","known":true,"turns":[${baseTurn.replace("\"seq\":1", "\"seq\":-1")}],"active":[]}],"more":false}""",
      """{"v":1,"ok":true,"sections":[{"sectionId":"$secId","known":true,"turns":[${baseTurn.replace("\"finishedAtMs\":10", "\"finishedAtMs\":-1")}],"active":[]}],"more":false}""",
      """{"v":1,"ok":true,"sections":[{"sectionId":"$secId","known":true,"turns":[${baseTurn.replace("\"done\"", "\"running\"")}],"active":[]}],"more":false}""",
      """{"v":1,"ok":true,"sections":[{"sectionId":"$secId","known":true,"turns":[${baseTurn.replace("\"done\"", "\"bogus\"")}],"active":[]}],"more":false}""",
      """{"v":1,"ok":true,"sections":[{"sectionId":"$secId","known":true,"turns":[${baseTurn.replace("\"phone\"", "\"cloud\"")}],"active":[]}],"more":false}""",
      """{"v":1,"ok":true,"forgotten":["bad"]}""",
      """{"v":1,"ok":true,"file":{"fileId":"bad","receivedBytes":0,"complete":false}}""",
      """{"v":1,"ok":true,"file":{"fileId":"$fileId","receivedBytes":-1,"complete":false}}""",
      """{"v":1,"ok":true,"task":${taskJson("t1", "done", "none", 1L).dropLast(1)},"sectionId":"bad"}}""",
      """{"v":1,"ok":true,"task":${taskJson("t1", "done", "none", 1L).dropLast(1)},"origin":"other"}}""",
    )
    for (raw in invalid) {
      assertNull(A2aTaskJson.decodeResponse(raw), "Expected null for: $raw")
    }
  }

  @Test fun sectionLimitsLabelAndStartValidationEnforceProtocolRules() {
    assertEquals(131_072, A2aTaskLimits.FILE_CHUNK_BYTES)
    assertEquals(8, A2aTaskLimits.MAX_FILES)
    assertEquals(50, A2aTaskLimits.MAX_SECTIONS)
    assertEquals(120_000, A2aTaskLimits.MAX_SYNC_REPLY_BYTES)
    assertEquals("section.sync", A2aTaskLimits.OP_SECTION_SYNC)
    assertEquals("section.forget", A2aTaskLimits.OP_SECTION_FORGET)
    assertEquals("file.begin", A2aTaskLimits.OP_FILE_BEGIN)
    assertEquals("file.chunk", A2aTaskLimits.OP_FILE_CHUNK)
    assertEquals("file_not_found", A2aTaskLimits.ERROR_FILE_NOT_FOUND)
    assertEquals("file_too_large", A2aTaskLimits.ERROR_FILE_TOO_LARGE)
    assertEquals("file_rejected", A2aTaskLimits.ERROR_FILE_REJECTED)
    assertEquals(PcFileKind.TEXT, PcFileKind.fromWire("text"))
    assertEquals(PcFileKind.IMAGE, PcFileKind.fromWire("image"))
    assertNull(PcFileKind.fromWire("pdf"))

    val secId = "a3f91c00112233445566778899aabbcc"
    assertEquals("#A3F91C", A2aTaskRules.sectionLabel(secId))

    val f1 = "11".repeat(32)
    val base = A2aTaskStartInput(clientTaskId = "c1", prompt = "อ่านให้หน่อย", sectionId = secId, files = listOf(A2aFileRef(f1, "a.txt")))
    assertNull(A2aTaskRules.validateInput(base))
    assertNotNull(A2aTaskRules.validateInput(base.copy(sectionId = "A3F91C00112233445566778899AABBCC")))
    assertNotNull(A2aTaskRules.validateInput(base.copy(sectionId = null))) // files require sectionId
    assertNotNull(A2aTaskRules.validateInput(base.copy(files = listOf(A2aFileRef("bad", "a.txt")))))
    assertNotNull(A2aTaskRules.validateInput(base.copy(files = listOf(A2aFileRef(f1, "   ")))))
    assertNotNull(A2aTaskRules.validateInput(base.copy(files = listOf(A2aFileRef(f1, "a".repeat(121))))))
    assertNotNull(A2aTaskRules.validateInput(base.copy(files = listOf(A2aFileRef(f1, "a.txt"), A2aFileRef(f1, "b.txt")))))
    val nineFiles = (1..9).map { i -> A2aFileRef(i.toString(16).padStart(2, '0').repeat(32), "f$i.txt") }
    assertNotNull(A2aTaskRules.validateInput(base.copy(files = nineFiles)))
    assertNull(A2aTaskRules.validateInput(base.copy(files = nineFiles.take(8))))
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
