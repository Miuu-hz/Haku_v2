package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalBlockEditOp
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalGrantRecord
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.network.external.ExternalNoteRecord
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.network.external.ExternalTool
import com.bbpillow.haku.network.external.ExternalToolArgs
import com.bbpillow.haku.network.external.ExternalToolOutput
import com.bbpillow.haku.network.external.PcConnectConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class ExternalMcpProtocolTest {
  @Test
  fun jsonRpcHandlesParseErrorBatchNotificationInitializePingToolsListAndUnknownMethod() {
    val badJson = handleRaw("{not json")
    assertEquals(200, badJson.status)
    assertEquals(-32700, parseObj(badJson.body)["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

    val batch = handleRaw("""[{"jsonrpc":"2.0","id":1,"method":"ping"}]""")
    assertEquals(200, batch.status)
    assertEquals(-32600, parseObj(batch.body)["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

    val notification = handleRaw("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
    assertEquals(202, notification.status)
    assertEquals("", notification.body)

    val init = handleRaw("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}""")
    assertEquals(200, init.status)
    assertEquals("fixed-session-id", init.headers["Mcp-Session-Id"])
    val initResult = parseObj(init.body)["result"]!!.jsonObject
    assertEquals("2025-06-18", initResult["protocolVersion"]!!.jsonPrimitive.content)

    val ping = handleRaw("""{"jsonrpc":"2.0","id":2,"method":"ping"}""")
    assertEquals(200, ping.status)
    assertEquals(JsonObject(emptyMap()), parseObj(ping.body)["result"]!!.jsonObject)

    val toolsList = handleRaw("""{"jsonrpc":"2.0","id":3,"method":"tools/list"}""")
    assertEquals(200, toolsList.status)
    val tools: JsonArray = parseObj(toolsList.body)["result"]!!.jsonObject["tools"]!!.jsonArray
    val byName = tools.associateBy { it.jsonObject["name"]!!.jsonPrimitive.content }
    assertTrue("list_items" in byName)
    val readItemProps = byName["read_item"]!!.jsonObject["inputSchema"]!!.jsonObject["properties"]!!.jsonObject
    assertTrue("offset" in readItemProps)
    assertTrue("limit" in readItemProps)
    assertTrue("list_attachments" in byName)
    val readAttachmentProps = byName["read_attachment_text"]!!.jsonObject["inputSchema"]!!.jsonObject["properties"]!!.jsonObject
    assertTrue("attachment_id" in readAttachmentProps)
    assertTrue("offset" in readAttachmentProps)
    assertTrue("limit" in readAttachmentProps)
    val retrieveContextProps = byName["retrieve_context"]!!.jsonObject["inputSchema"]!!.jsonObject["properties"]!!.jsonObject
    assertTrue("question" in retrieveContextProps)
    assertTrue("category" in retrieveContextProps)
    assertTrue("mode" in retrieveContextProps)
    assertTrue("budget_tokens" in retrieveContextProps)

    val proposeNoteSchema = byName["propose_note"]!!.jsonObject["inputSchema"]!!.jsonObject
    val proposeNoteProps = proposeNoteSchema["properties"]!!.jsonObject
    assertTrue("target_page_id" in proposeNoteProps)
    assertEquals("string", proposeNoteProps["target_page_id"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    val proposeRequired = proposeNoteSchema["required"]!!.jsonArray.map { it.jsonPrimitive.content }
    assertEquals(listOf("project", "text"), proposeRequired)
    assertFalse("waiting" in proposeNoteProps)
    assertFalse("haku/waiting" in proposeNoteProps)

    assertTrue("read_page_blocks" in byName)
    assertTrue(byName["read_page_blocks"]!!.jsonObject["annotations"]!!.jsonObject["readOnlyHint"]!!.jsonPrimitive.boolean)
    val editPageSchema = byName["edit_page"]!!.jsonObject["inputSchema"]!!.jsonObject
    val editPageProps = editPageSchema["properties"]!!.jsonObject
    assertEquals("integer", editPageProps["expected_revision"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    assertEquals("string", editPageProps["title"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    assertEquals("array", editPageProps["ops"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    assertEquals(
      listOf("project", "item_id", "expected_revision"),
      editPageSchema["required"]!!.jsonArray.map { it.jsonPrimitive.content },
    )
    assertFalse(byName["edit_page"]!!.jsonObject["annotations"]!!.jsonObject["readOnlyHint"]!!.jsonPrimitive.boolean)

    val checkProps = byName["check_items"]!!.jsonObject["inputSchema"]!!.jsonObject["properties"]!!.jsonObject
    assertEquals("array", checkProps["item_ids"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    assertEquals("string", checkProps["item_ids"]!!.jsonObject["items"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    val cloudList = ExternalMcpProtocol.handleJsonRpc(
      """{"jsonrpc":"2.0","id":5,"method":"tools/list"}""".toByteArray(),
      "1.0",
      { _, _ -> error("tools/list calls no tool") },
      requireClient = true,
    )
    assertFalse("check_items" in cloudList.body)
    assertTrue("read_item" in cloudList.body)

    val ok = ExternalMcpProtocol.parseToolArgs(parseObj("""{"item_ids":["a","b"]}""")) as ToolArgsParseResult.Ok
    assertEquals(listOf("a", "b"), ok.args.itemIds)
    for (bad in listOf("""{"item_ids":"a"}""", """{"item_ids":[1]}""", """{"item_ids":["a",null]}""", """{"item_ids":{}}""")) {
      assertTrue(ExternalMcpProtocol.parseToolArgs(parseObj(bad)) is ToolArgsParseResult.Invalid, bad)
    }

    val unknown = handleRaw("""{"jsonrpc":"2.0","id":4,"method":"no/suchMethod"}""")
    assertEquals(200, unknown.status)
    assertEquals(-32601, parseObj(unknown.body)["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
  }

  @Test
  fun itemIdsGoInResultMetaOnSuccessOnly() {
    fun result(out: ExternalToolOutput): JsonObject {
      val resp = handleRaw(
        """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"search","arguments":{"project":"all","query":"q"}}}""",
      ) { _, _ -> out }
      return parseObj(resp.body)["result"]!!.jsonObject
    }
    fun ids(out: ExternalToolOutput) =
      result(out)["_meta"]!!.jsonObject["haku/item_ids"]!!.jsonArray.map { it.jsonPrimitive.content }

    assertEquals(listOf("a", "b"), ids(ExternalToolOutput(ExternalOutcome.OK, "t", listOf("a", "b"))))
    assertEquals(emptyList<String>(), ids(ExternalToolOutput(ExternalOutcome.OK, "t", emptyList())))
    assertFalse("_meta" in result(ExternalToolOutput(ExternalOutcome.OK, "t")))
    assertFalse("_meta" in result(ExternalToolOutput(ExternalOutcome.NOT_FOUND, "t", listOf("a"))))
  }

  @Test
  fun parseToolArgsAndToolsCallRejectInvalidIntegersWithoutInvokingGateway() {
    val invalidArgPayloads = listOf(
      """{"project":"all","item_id":"DAILY|2026-01-01|1","limit":1.5}""",
      """{"project":"all","item_id":"DAILY|2026-01-01|1","limit":1.0}""",
      """{"project":"all","item_id":"DAILY|2026-01-01|1","limit":"abc"}""",
      """{"project":"all","item_id":"DAILY|2026-01-01|1","offset":true}""",
      """{"project":"all","item_id":"DAILY|2026-01-01|1","offset":999999999999}""",
    )
    for (argsJson in invalidArgPayloads) {
      val direct = ExternalMcpProtocol.parseToolArgs(parseObj(argsJson))
      assertTrue(direct is ToolArgsParseResult.Invalid, "expected Invalid for $argsJson")

      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"read_item","arguments":$argsJson}}""",
        context = "arguments=$argsJson",
      )
    }

    var capturedArgs: ExternalToolArgs? = null
    val validResp = handleRaw(
      """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"read_item","arguments":{"project":"all","item_id":"DAILY|2026-01-01|1","offset":0,"limit":5500}}}""",
    ) { _, args ->
      capturedArgs = args
      ExternalToolOutput(ExternalOutcome.OK, "ok")
    }
    assertEquals(200, validResp.status)
    assertEquals(
      ExternalToolArgs(
        project = "all",
        query = null,
        itemId = "DAILY|2026-01-01|1",
        text = null,
        limit = 5500,
        category = null,
        cursor = null,
        offset = 0,
      ),
      capturedArgs,
    )

    val stringIntParsed = ExternalMcpProtocol.parseToolArgs(
      buildJsonObject {
        put("project", "all")
        put("limit", JsonPrimitive("100"))
      },
    )
    assertEquals(
      ToolArgsParseResult.Ok(
        ExternalToolArgs(
          project = "all",
          query = null,
          itemId = null,
          text = null,
          limit = 100,
          category = null,
          cursor = null,
          offset = null,
        ),
      ),
      stringIntParsed,
    )
  }

  @Test
  fun toolsCallRejectsNonObjectArgumentsWithoutInvokingGateway() {
    for (rawArgs in listOf("\"bad\"", "[]", "123")) {
      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":20,"method":"tools/call","params":{"name":"read_item","arguments":$rawArgs}}""",
        context = "arguments=$rawArgs",
      )
    }
  }

  @Test
  fun parseToolArgsAndToolsCallRejectNonPrimitiveFieldValues() {
    val malformedFields = listOf(
      """{"project":[]}""",
      """{"limit":{}}""",
      """{"offset":[]}""",
      """{"query":{}}""",
    )
    for (argsJson in malformedFields) {
      val direct = ExternalMcpProtocol.parseToolArgs(parseObj(argsJson))
      assertTrue(direct is ToolArgsParseResult.Invalid, "expected Invalid for $argsJson")

      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":21,"method":"tools/call","params":{"name":"read_item","arguments":$argsJson}}""",
        context = "arguments=$argsJson",
      )
    }
  }

  @Test
  fun parseToolArgsAndToolsCallHandleNewRagFieldsAndRejectMalformedValues() {
    var capturedAttachmentArgs: ExternalToolArgs? = null
    val attachmentResp = handleRaw(
      """{"jsonrpc":"2.0","id":30,"method":"tools/call","params":{"name":"read_attachment_text","arguments":{"project":"p1","attachment_id":"att-123","offset":10,"limit":2000}}}""",
    ) { _, args ->
      capturedAttachmentArgs = args
      ExternalToolOutput(ExternalOutcome.OK, "ok")
    }
    assertEquals(200, attachmentResp.status)
    assertEquals(
      ExternalToolArgs(
        project = "p1",
        query = null,
        itemId = null,
        text = null,
        limit = 2000,
        category = null,
        cursor = null,
        offset = 10,
        attachmentId = "att-123",
        question = null,
        mode = null,
        budgetTokens = null,
      ),
      capturedAttachmentArgs,
    )

    var capturedRetrieveArgs: ExternalToolArgs? = null
    val retrieveResp = handleRaw(
      """{"jsonrpc":"2.0","id":31,"method":"tools/call","params":{"name":"retrieve_context","arguments":{"project":"p1","question":"what happened","category":"work","mode":"deep","budget_tokens":8000}}}""",
    ) { _, args ->
      capturedRetrieveArgs = args
      ExternalToolOutput(ExternalOutcome.OK, "ok")
    }
    assertEquals(200, retrieveResp.status)
    assertEquals(
      ExternalToolArgs(
        project = "p1",
        query = null,
        itemId = null,
        text = null,
        limit = null,
        category = "work",
        cursor = null,
        offset = null,
        attachmentId = null,
        question = "what happened",
        mode = "deep",
        budgetTokens = 8000,
      ),
      capturedRetrieveArgs,
    )

    for (badBudget in listOf("1.5", "\"abc\"", "{}", "999999999999")) {
      val argsJson = """{"project":"p1","question":"hi","budget_tokens":$badBudget}"""
      val direct = ExternalMcpProtocol.parseToolArgs(parseObj(argsJson))
      assertTrue(direct is ToolArgsParseResult.Invalid, "expected Invalid for $argsJson")

      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":32,"method":"tools/call","params":{"name":"retrieve_context","arguments":$argsJson}}""",
        expectedTool = "retrieve_context",
        context = "arguments=$argsJson",
      )
    }

    val nonPrimitiveRagFields = listOf(
      "read_attachment_text" to """{"project":"p1","attachment_id":[]}""",
      "read_attachment_text" to """{"project":"p1","attachment_id":{}}""",
      "retrieve_context" to """{"project":"p1","question":[]}""",
      "retrieve_context" to """{"project":"p1","question":{}}""",
      "retrieve_context" to """{"project":"p1","mode":[]}""",
      "retrieve_context" to """{"project":"p1","mode":{}}""",
    )
    for ((toolName, argsJson) in nonPrimitiveRagFields) {
      val direct = ExternalMcpProtocol.parseToolArgs(parseObj(argsJson))
      assertTrue(direct is ToolArgsParseResult.Invalid, "expected Invalid for $argsJson")

      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":33,"method":"tools/call","params":{"name":"$toolName","arguments":$argsJson}}""",
        expectedTool = toolName,
        context = "arguments=$argsJson",
      )
    }
  }

  @Test
  fun parseToolArgsParsesTargetPageIdAndWaitingMetaStrictly() {
    var capturedArgs: ExternalToolArgs? = null
    val validResp = handleRaw(
      """{"jsonrpc":"2.0","id":40,"method":"tools/call","params":{"name":"propose_note","arguments":{"project":"all","text":"สรุปประชุม","target_page_id":"PAGE|m1|page"},"_meta":{"haku/waiting":true}}}""",
    ) { _, args ->
      capturedArgs = args
      ExternalToolOutput(ExternalOutcome.OK, "ok")
    }
    assertEquals(200, validResp.status)
    assertEquals("PAGE|m1|page", capturedArgs?.targetPageId)
    assertEquals(true, capturedArgs?.waiting)

    // Non-boolean _meta["haku/waiting"] values must NOT set waiting=true.
    for (rawMeta in listOf(
      """{"haku/waiting":"true"}""",
      """{"haku/waiting":1}""",
      """{"haku/waiting":false}""",
      """{"haku/waiting":null}""",
      """{}""",
      """[]""",
      """"true"""",
    )) {
      var seenWaiting: Boolean? = null
      handleRaw(
        """{"jsonrpc":"2.0","id":41,"method":"tools/call","params":{"name":"propose_note","arguments":{"project":"all","text":"สรุป"},"_meta":$rawMeta}}""",
      ) { _, args ->
        seenWaiting = args.waiting
        ExternalToolOutput(ExternalOutcome.OK, "ok")
      }
      assertEquals(false, seenWaiting, "expected waiting=false for _meta=$rawMeta")
    }

    // Non-string target_page_id must fail with BAD_REQUEST without invoking gateway.
    for (badTarget in listOf("123", "true", "[]", "{}")) {
      val argsJson = """{"project":"all","text":"สรุป","target_page_id":$badTarget}"""
      val direct = ExternalMcpProtocol.parseToolArgs(parseObj(argsJson))
      assertTrue(direct is ToolArgsParseResult.Invalid, "expected Invalid for $argsJson")

      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":42,"method":"tools/call","params":{"name":"propose_note","arguments":$argsJson}}""",
        expectedTool = "propose_note",
        context = "arguments=$argsJson",
      )
    }
  }

  @Test
  fun parseToolArgsAndToolsCallParseUnlockReasonAndRejectMalformedValues() {
    var capturedArgs: ExternalToolArgs? = null
    val validResp = handleRaw(
      """{"jsonrpc":"2.0","id":45,"method":"tools/call","params":{"name":"request_unlock","arguments":{"project":"all","item_id":"PAGE|p1|page","reason":"ต้องการตรวจสอบรายละเอียดนัด"}}}""",
    ) { _, args ->
      capturedArgs = args
      ExternalToolOutput(ExternalOutcome.NEEDS_CONSENT, "waiting")
    }
    assertEquals(200, validResp.status)
    assertEquals("all", capturedArgs?.project)
    assertEquals("PAGE|p1|page", capturedArgs?.itemId)
    assertEquals("ต้องการตรวจสอบรายละเอียดนัด", capturedArgs?.reason)

    for (badReason in listOf("123", "true", "[]", "{}")) {
      val argsJson = """{"project":"all","item_id":"PAGE|p1|page","reason":$badReason}"""
      val direct = ExternalMcpProtocol.parseToolArgs(parseObj(argsJson))
      assertTrue(direct is ToolArgsParseResult.Invalid, "expected Invalid for $argsJson")

      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":46,"method":"tools/call","params":{"name":"request_unlock","arguments":$argsJson}}""",
        expectedTool = "request_unlock",
        context = "arguments=$argsJson",
      )
    }
  }

  private fun assertToolsCallBadRequest(
    requestBody: String,
    expectedTool: String = "read_item",
    context: String,
  ) {
    var called = false
    val logged = mutableListOf<Triple<String, ExternalOutcome, Int>>()
    val resp = handleRaw(
      body = requestBody,
      onToolCallLogged = { tool, outcome, chars -> logged += Triple(tool, outcome, chars) },
    ) { _, _ ->
      called = true
      ExternalToolOutput(ExternalOutcome.OK, "should not run")
    }
    assertFalse(called, "callTool must not be invoked for $context")
    assertEquals(200, resp.status)
    val result = parseObj(resp.body)["result"]!!.jsonObject
    assertTrue(result["isError"]!!.jsonPrimitive.boolean, "expected isError=true for $context")
    val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
    assertTrue(text.startsWith("BAD_REQUEST: "), "expected BAD_REQUEST prefix in $text for $context")
    assertEquals(listOf(Triple(expectedTool, ExternalOutcome.BAD_REQUEST, 0)), logged)
  }

  @Test
  fun nonOkOutcomeFormatsSinglePrefix() {
    val resp = handleRaw(
      """{"jsonrpc":"2.0","id":12,"method":"tools/call","params":{"name":"list_projects","arguments":{}}}""",
    ) { _, _ ->
      ExternalToolOutput(ExternalOutcome.REVOKED, "the user turned off the PC connection")
    }
    assertEquals(200, resp.status)
    val result = parseObj(resp.body)["result"]!!.jsonObject
    assertTrue(result["isError"]!!.jsonPrimitive.boolean)
    val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
    assertEquals("REVOKED: the user turned off the PC connection", text)
    assertFalse(text.contains("REVOKED: REVOKED:"))

    val conflictResp = handleRaw(
      """{"jsonrpc":"2.0","id":13,"method":"tools/call","params":{"name":"edit_page","arguments":{"project":"all","item_id":"PAGE|p1|page","expected_revision":2,"title":"t"}}}""",
    ) { _, _ ->
      ExternalToolOutput(ExternalOutcome.CONFLICT, """{"currentRevision":3,"updatedMs":100}""")
    }
    val conflictRes = parseObj(conflictResp.body)["result"]!!.jsonObject
    assertTrue(conflictRes["isError"]!!.jsonPrimitive.boolean)
    assertEquals(
      """CONFLICT: {"currentRevision":3,"updatedMs":100}""",
      conflictRes["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
    )
  }

  @Test
  fun parseToolArgsStrictlyParsesEditPageFieldsAndRejectsMalformedOpsWithoutInvokingGateway() {
    var captured: ExternalToolArgs? = null
    val validResp = handleRaw(
      """
      {
        "jsonrpc":"2.0",
        "id":50,
        "method":"tools/call",
        "params":{
          "name":"edit_page",
          "arguments":{
            "project":"all",
            "item_id":"PAGE|p1|page",
            "expected_revision":3,
            "title":"หัวข้อใหม่",
            "ops":[
              {"op":"update","id":"b1","text":"แก้ข้อความ","type":"H2","checked":false},
              {"op":"insert","id":"tmp1","after_id":null,"type":"TODO","text":"งานใหม่","checked":true},
              {"op":"insert","id":"tmp2","after_id":"tmp1","type":"TEXT","text":""},
              {"op":"delete","id":"b2"}
            ]
          }
        }
      }
      """.trimIndent(),
    ) { _, args ->
      captured = args
      ExternalToolOutput(ExternalOutcome.OK, """{"itemId":"PAGE|p1|page","revision":4,"updatedMs":100,"ids":{"tmp1":"r1","tmp2":"r2"}}""")
    }
    assertEquals(200, validResp.status)
    assertEquals(3L, captured?.expectedRevision)
    assertEquals("หัวข้อใหม่", captured?.title)
    assertEquals(
      listOf(
        ExternalBlockEditOp.Update(id = "b1", text = "แก้ข้อความ", type = "H2", checked = false),
        ExternalBlockEditOp.Insert(id = "tmp1", afterId = null, type = "TODO", text = "งานใหม่", checked = true),
        ExternalBlockEditOp.Insert(id = "tmp2", afterId = "tmp1", type = "TEXT", text = "", checked = null),
        ExternalBlockEditOp.Delete(id = "b2"),
      ),
      captured?.editOps,
    )

    val badRevisions = listOf("1.5", "1.0", "\"abc\"", "true", "[]", "{}", "99999999999999999999999", "0", "-1")
    for (badRev in badRevisions) {
      val argsJson = """{"project":"all","item_id":"PAGE|p1|page","expected_revision":$badRev,"title":"x"}"""
      assertTrue(ExternalMcpProtocol.parseToolArgs(parseObj(argsJson)) is ToolArgsParseResult.Invalid, "expected Invalid for $argsJson")
      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":51,"method":"tools/call","params":{"name":"edit_page","arguments":$argsJson}}""",
        expectedTool = "edit_page",
        context = "expected_revision=$badRev",
      )
    }

    for (badTitle in listOf("123", "true", "[]", "{}")) {
      val argsJson = """{"project":"all","item_id":"PAGE|p1|page","expected_revision":1,"title":$badTitle}"""
      assertTrue(ExternalMcpProtocol.parseToolArgs(parseObj(argsJson)) is ToolArgsParseResult.Invalid, "expected Invalid for $argsJson")
      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":52,"method":"tools/call","params":{"name":"edit_page","arguments":$argsJson}}""",
        expectedTool = "edit_page",
        context = "title=$badTitle",
      )
    }

    val malformedOps = listOf(
      "{}",
      "\"bad\"",
      "123",
      "[123]",
      """[{"op":"move","id":"b1"}]""",
      """[{"op":"update","id":1,"text":"x"}]""",
      """[{"op":"update","id":"b1","text":123}]""",
      """[{"op":"update","id":"b1","text":"x","type":123}]""",
      """[{"op":"update","id":"b1","text":"x","checked":"true"}]""",
      """[{"op":"update","id":"b1","text":"x","checked":1}]""",
      """[{"op":"insert","id":"t1","after_id":123,"type":"TEXT","text":"x"}]""",
      """[{"op":"insert","id":"t1","type":true,"text":"x"}]""",
      """[{"op":"insert","id":"t1","type":"TEXT","text":null}]""",
      """[{"op":"delete","id":null}]""",
    )
    for (badOps in malformedOps) {
      val argsJson = """{"project":"all","item_id":"PAGE|p1|page","expected_revision":1,"ops":$badOps}"""
      assertTrue(ExternalMcpProtocol.parseToolArgs(parseObj(argsJson)) is ToolArgsParseResult.Invalid, "expected Invalid for ops=$badOps")
      assertToolsCallBadRequest(
        """{"jsonrpc":"2.0","id":53,"method":"tools/call","params":{"name":"edit_page","arguments":$argsJson}}""",
        expectedTool = "edit_page",
        context = "ops=$badOps",
      )
    }
  }

  @Test
  fun executeExternalToolCallSkipsEmbeddingForAllowOnceGrantOnAnotherTool() {
    runBlocking {
      val readItemOnceGrant = ExternalGrantRecord(
        connectionId = PcConnectConfig.CONNECTION_ID,
        projectId = "p1",
        untilEpochMs = 60_000L,
        once = true,
        scope = ExternalGrantRecord.SCOPE_READ,
        allowedTool = ExternalTool.READ_ITEM.toolName,
      )
      val repo = FakeExternalMemoryRepo(readItemOnceGrant)
      var embedCalled = false
      var capturedVector: FloatArray? = floatArrayOf(9f)
      var capturedModel: String? = "unexpected"
      val out = executeExternalToolCall(
        isAccepting = { true },
        tool = ExternalTool.RETRIEVE_CONTEXT.toolName,
        args = ExternalToolArgs(project = "p1", question = "what happened"),
        hasEligibleGrant = { projectId, toolName ->
          hasEligibleReadGrant(repo, PcConnectConfig.CONNECTION_ID, projectId, 1_000L, toolName)
        },
        embedQuery = {
          embedCalled = true
          floatArrayOf(1f, 2f) to "EMBEDDING_GEMMA_2"
        },
        invokeGateway = { vec, model ->
          capturedVector = vec
          capturedModel = model
          ExternalToolOutput(ExternalOutcome.NEEDS_CONSENT, "needs consent")
        },
      )
      assertFalse(embedCalled, "embedQuery must not run for an allowOnce grant scoped to read_item")
      assertNull(capturedVector)
      assertNull(capturedModel)
      assertEquals(ExternalOutcome.NEEDS_CONSENT, out.outcome)

      val openGrantRepo = FakeExternalMemoryRepo(readItemOnceGrant.copy(once = false, allowedTool = null))
      var embeddedForOpenGrant = false
      var passedVector: FloatArray? = null
      var passedModel: String? = null
      val okOut = executeExternalToolCall(
        isAccepting = { true },
        tool = ExternalTool.RETRIEVE_CONTEXT.toolName,
        args = ExternalToolArgs(project = "p1", question = "what happened"),
        hasEligibleGrant = { projectId, toolName ->
          hasEligibleReadGrant(openGrantRepo, PcConnectConfig.CONNECTION_ID, projectId, 1_000L, toolName)
        },
        embedQuery = {
          embeddedForOpenGrant = true
          floatArrayOf(0.5f, 0.25f) to "EMBEDDING_GEMMA_2"
        },
        invokeGateway = { vec, model ->
          passedVector = vec
          passedModel = model
          ExternalToolOutput(ExternalOutcome.OK, "ok")
        },
      )
      assertTrue(embeddedForOpenGrant)
      assertEquals(listOf(0.5f, 0.25f), passedVector?.toList())
      assertEquals("EMBEDDING_GEMMA_2", passedModel)
      assertEquals(ExternalOutcome.OK, okOut.outcome)
    }
  }

  @Test
  fun executeExternalToolCallRethrowsCancellationExceptionWithoutInvokingGateway() {
    runBlocking {
      var gatewayCalled = false
      assertFailsWith<CancellationException> {
        executeExternalToolCall(
          isAccepting = { true },
          tool = ExternalTool.RETRIEVE_CONTEXT.toolName,
          args = ExternalToolArgs(project = "p1", question = "what happened"),
          hasEligibleGrant = { _, _ -> true },
          embedQuery = { throw CancellationException("cancelled during embed") },
          invokeGateway = { _, _ ->
            gatewayCalled = true
            ExternalToolOutput(ExternalOutcome.OK, "should not run")
          },
        )
      }
      assertFalse(gatewayCalled, "invokeGateway must not be called when embedQuery is cancelled")
    }
  }

  @Test
  fun executeExternalToolCallReturnsRevokedWhenStoppedBeforeOrDuringEmbedding() {
    runBlocking {
      var accepting = true
      var gatewayCalled = false
      val outDuringEmbed = executeExternalToolCall(
        isAccepting = { accepting },
        tool = ExternalTool.RETRIEVE_CONTEXT.toolName,
        args = ExternalToolArgs(project = "p1", question = "what happened"),
        hasEligibleGrant = { _, _ -> true },
        embedQuery = {
          accepting = false
          floatArrayOf(0.1f, 0.2f) to "EMBEDDING_GEMMA_2"
        },
        invokeGateway = { _, _ ->
          gatewayCalled = true
          ExternalToolOutput(ExternalOutcome.OK, "should not run")
        },
      )
      assertFalse(gatewayCalled, "invokeGateway must not be called after accepting flips to false")
      assertEquals(ExternalOutcome.REVOKED, outDuringEmbed.outcome)

      var grantChecked = false
      var embedCalled = false
      val outBeforeStart = executeExternalToolCall(
        isAccepting = { false },
        tool = ExternalTool.RETRIEVE_CONTEXT.toolName,
        args = ExternalToolArgs(project = "p1", question = "what happened"),
        hasEligibleGrant = { _, _ ->
          grantChecked = true
          true
        },
        embedQuery = {
          embedCalled = true
          floatArrayOf(0.1f) to "EMBEDDING_GEMMA_2"
        },
        invokeGateway = { _, _ ->
          gatewayCalled = true
          ExternalToolOutput(ExternalOutcome.OK, "should not run")
        },
      )
      assertFalse(grantChecked)
      assertFalse(embedCalled)
      assertFalse(gatewayCalled)
      assertEquals(ExternalOutcome.REVOKED, outBeforeStart.outcome)
    }
  }

  private class FakeExternalMemoryRepo(
    private val grant: ExternalGrantRecord?,
  ) : ExternalMemoryRepository {
    override fun putProject(record: ExternalProjectRecord) = Unit
    override fun project(id: String): ExternalProjectRecord? = null
    override fun projects(): List<ExternalProjectRecord> = emptyList()
    override fun deleteProject(id: String) = Unit

    override fun putConnection(record: ExternalConnectionRecord) = Unit
    override fun connection(id: String): ExternalConnectionRecord? = null
    override fun connections(): List<ExternalConnectionRecord> = emptyList()
    override fun revokeConnection(id: String) = Unit

    override fun putGrant(record: ExternalGrantRecord) = Unit

    override fun activeGrant(
      connectionId: String,
      projectId: String,
      nowMs: Long,
      scope: String,
    ): ExternalGrantRecord? = grant?.takeIf {
      it.connectionId == connectionId &&
        it.projectId == projectId &&
        it.scope == scope &&
        it.untilEpochMs > nowMs
    }

    override fun consumeOnceGrant(connectionId: String, projectId: String, scope: String) = Unit
    override fun addConsentRequest(record: ExternalConsentRequestRecord) = Unit
    override fun consentRequests(): List<ExternalConsentRequestRecord> = emptyList()
    override fun removeConsentRequest(id: String) = Unit
    override fun appendLog(record: ExternalAccessLogRecord) = Unit
    override fun log(limit: Int): List<ExternalAccessLogRecord> = emptyList()
    override fun addNote(record: ExternalNoteRecord) = Unit
    override fun notes(): List<ExternalNoteRecord> = emptyList()
    override fun deleteNote(id: String) = Unit
    override fun clear() = Unit
  }

  private fun handleRaw(
    body: String,
    onToolCallLogged: (tool: String, outcome: ExternalOutcome, chars: Int) -> Unit = { _, _, _ -> },
    callTool: (String, ExternalToolArgs) -> ExternalToolOutput = { _, _ ->
      ExternalToolOutput(ExternalOutcome.OK, "ok")
    },
  ): McpHttpResponse = ExternalMcpProtocol.handleJsonRpc(
    body = body.toByteArray(Charsets.UTF_8),
    versionName = "0.0.5",
    callTool = callTool,
    newSessionId = { "fixed-session-id" },
    onToolCallLogged = onToolCallLogged,
  )

  private fun parseObj(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject
}
