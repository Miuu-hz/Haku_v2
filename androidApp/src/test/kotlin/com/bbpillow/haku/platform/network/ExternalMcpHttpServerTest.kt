package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalToolArgs
import com.bbpillow.haku.network.external.ExternalToolOutput
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

class ExternalMcpHttpServerTest {
  private val token = "test-bearer-token-256bit"
  private val authHeaders = mapOf("authorization" to "Bearer $token")

  @Test
  fun peerIpFilterAllowsPrivateAndLinkLocalRejectsPublicAndIpv6() {
    val allowed = listOf("192.168.1.10", "10.0.0.2", "172.16.5.4", "169.254.1.1")
    for (ip in allowed) {
      val addr = InetAddress.getByName(ip)
      assertTrue(ExternalMcpProtocol.isAllowedPeer(addr, allowLoopback = false), "expected $ip allowed")
      assertTrue(ExternalMcpProtocol.isAllowedPeer(addr, allowLoopback = true), "expected $ip allowed with loopback")
    }

    val rejected = listOf("8.8.8.8", "172.32.0.1", "100.64.0.1", "::1")
    for (ip in rejected) {
      val addr = InetAddress.getByName(ip)
      assertFalse(ExternalMcpProtocol.isAllowedPeer(addr, allowLoopback = false), "expected $ip rejected")
      assertFalse(ExternalMcpProtocol.isAllowedPeer(addr, allowLoopback = true), "expected $ip rejected with loopback")
    }

    val loopback = InetAddress.getByName("127.0.0.1")
    assertFalse(ExternalMcpProtocol.isAllowedPeer(loopback, allowLoopback = false))
    assertTrue(ExternalMcpProtocol.isAllowedPeer(loopback, allowLoopback = true))
  }

  @Test
  fun requestLineEnforcesOriginBeforeTokenThenPathBearerAndMethod() {
    val evilWithBadToken = ExternalMcpProtocol.checkRequestLine(
      method = "POST",
      path = "/mcp",
      headers = mapOf("origin" to "https://evil.example", "authorization" to "Bearer wrong"),
      token = token,
    )
    assertNotNull(evilWithBadToken)
    assertEquals(403, evilWithBadToken.status)

    for (loopbackOrigin in listOf("http://127.0.0.1:3847", "http://localhost:5173")) {
      val ok = ExternalMcpProtocol.checkRequestLine(
        method = "POST",
        path = "/mcp",
        headers = authHeaders + ("origin" to loopbackOrigin),
        token = token,
      )
      assertNull(ok, "expected $loopbackOrigin to pass")
    }

    val wrongPath = ExternalMcpProtocol.checkRequestLine("POST", "/other", authHeaders, token)
    assertNotNull(wrongPath)
    assertEquals(404, wrongPath.status)

    val missingAuth = ExternalMcpProtocol.checkRequestLine("POST", "/mcp", emptyMap(), token)
    assertNotNull(missingAuth)
    assertEquals(401, missingAuth.status)
    assertEquals("Bearer", missingAuth.headers["WWW-Authenticate"])

    val wrongAuth = ExternalMcpProtocol.checkRequestLine(
      "POST",
      "/mcp",
      mapOf("authorization" to "Bearer wrong"),
      token,
    )
    assertNotNull(wrongAuth)
    assertEquals(401, wrongAuth.status)
    assertEquals("Bearer", wrongAuth.headers["WWW-Authenticate"])

    for (method in listOf("GET", "DELETE")) {
      val notAllowed = ExternalMcpProtocol.checkRequestLine(method, "/mcp", authHeaders, token)
      assertNotNull(notAllowed)
      assertEquals(405, notAllowed.status)
      assertEquals("POST", notAllowed.headers["Allow"])
    }
  }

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

    val unknown = handleRaw("""{"jsonrpc":"2.0","id":4,"method":"no/suchMethod"}""")
    assertEquals(200, unknown.status)
    assertEquals(-32601, parseObj(unknown.body)["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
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
  }

  private fun handleRaw(
    body: String,
    onToolCallLogged: (tool: String, outcome: ExternalOutcome, chars: Int) -> Unit = { _, _, _ -> },
    callTool: (String, ExternalToolArgs) -> ExternalToolOutput = { _, _ ->
      ExternalToolOutput(ExternalOutcome.OK, "ok")
    },
  ): McpHttpResponse = ExternalMcpProtocol.handle(
    method = "POST",
    path = "/mcp",
    headers = authHeaders,
    body = body.toByteArray(Charsets.UTF_8),
    token = token,
    versionName = "0.0.5",
    callTool = callTool,
    newSessionId = { "fixed-session-id" },
    onToolCallLogged = onToolCallLogged,
  )

  private fun parseObj(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject
}
