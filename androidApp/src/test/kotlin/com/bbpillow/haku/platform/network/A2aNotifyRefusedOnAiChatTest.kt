package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalToolArgs
import com.bbpillow.haku.network.external.ExternalToolOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class A2aNotifyRefusedOnAiChatTest {
  private val hex = "a1b2c3d4e5f60718293a4b5c6d7e8f90"

  private fun dispatch(raw: String, allowA2a: Boolean, onNotify: () -> Unit, mcp: () -> Unit = {}) = dispatchPcLinkJsonRpc(
    body = raw.toByteArray(Charsets.UTF_8),
    versionName = "0.0.0",
    allowA2aNotify = allowA2a,
    callTool = { _, _ -> mcp(); ExternalToolOutput(ExternalOutcome.OK, "ok") },
    onApprovalNotify = { _, _, _, _ -> onNotify() },
    onQuestionNotify = { _, _ -> onNotify() },
    onTurnReady = { onNotify() },
    handleMcp = { mcp(); McpHttpResponse(200, "{}") },
  )

  @Test
  fun aiChatRefusesBothA2aNotifyMethodsAsMethodNotFoundWithoutWakeup() {
    var notified = false
    var reachedMcp = false
    for (method in listOf(METHOD_A2A_APPROVAL_NOTIFY, METHOD_A2A_QUESTION_NOTIFY, METHOD_A2A_TURN_READY)) {
      val resp = dispatch(
        """{"jsonrpc":"2.0","id":"1","method":"$method","params":{"taskId":"$hex","approvalId":"$hex","questionId":"$hex"}}""",
        allowA2a = false,
        onNotify = { notified = true },
        mcp = { reachedMcp = true },
      )
      assertEquals(-32601, Json.parseToJsonElement(resp.body).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
      val silent = dispatch("""{"jsonrpc":"2.0","method":"$method","params":{}}""", allowA2a = false, onNotify = { notified = true })
      assertEquals(202, silent.status)
    }
    assertFalse(notified)
    assertFalse(reachedMcp, "a refused notify must not be forwarded as an MCP call either")
  }

  @Test
  fun desktopStillAcceptsA2aNotify() {
    var notified = false
    val resp = dispatch(
      """{"jsonrpc":"2.0","id":"1","method":"$METHOD_A2A_QUESTION_NOTIFY","params":{"taskId":"$hex","questionId":"$hex"}}""",
      allowA2a = true,
      onNotify = { notified = true },
    )
    assertEquals(200, resp.status)
    assertTrue(notified)
  }

  @Test
  fun turnReadyTakesOnlyAHexTaskId() {
    var woken = 0
    for (params in listOf("""{}""", """{"taskId":"x"}""", """{"taskId":5}""", """[]""")) {
      val resp = dispatch("""{"jsonrpc":"2.0","id":"1","method":"$METHOD_A2A_TURN_READY","params":$params}""", allowA2a = true, onNotify = { woken++ })
      assertEquals(-32602, Json.parseToJsonElement(resp.body).jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
    }
    assertEquals(0, woken)
    val ok = dispatch("""{"jsonrpc":"2.0","id":"1","method":"$METHOD_A2A_TURN_READY","params":{"taskId":"$hex"}}""", allowA2a = true, onNotify = { woken++ })
    assertEquals(200, ok.status)
    assertEquals(1, woken)
  }

  @Test
  fun aiChatStillServesNormalMcpCalls() {
    var reachedMcp = false
    dispatch("""{"jsonrpc":"2.0","id":"1","method":"tools/list"}""", allowA2a = false, onNotify = {}, mcp = { reachedMcp = true })
    assertTrue(reachedMcp)
  }

  @Test
  fun eachSlotHasItsOwnServiceNotificationAndStopIntent() {
    val d = PcConnectService.ui(com.bbpillow.haku.network.external.PcLinkSlot.DESKTOP)
    val c = PcConnectService.ui(com.bbpillow.haku.network.external.PcLinkSlot.AI_CHAT)
    assertEquals(7950, d.fgNotifId)
    assertEquals(7951, d.stopRequestCode)
    assertEquals("pc_connect", d.channelId)
    assertEquals("Haku เชื่อมต่อกับแชท AI อยู่", c.title)
    assertTrue(setOf(d.fgNotifId, d.stopRequestCode, c.fgNotifId, c.stopRequestCode).size == 4)
    assertTrue(PcConnectService.serviceClass(com.bbpillow.haku.network.external.PcLinkSlot.AI_CHAT) != PcConnectService.serviceClass(com.bbpillow.haku.network.external.PcLinkSlot.DESKTOP))
  }

  private val uuid = "11111111-1111-4111-8111-111111111111"

  private fun callWith(meta: String, requireClient: Boolean): ExternalToolArgs? {
    var seen: ExternalToolArgs? = null
    ExternalMcpProtocol.handleJsonRpc(
      body = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"list_projects","arguments":{},"_meta":$meta}}""".toByteArray(),
      versionName = "0",
      callTool = { _, a -> seen = a; ExternalToolOutput(ExternalOutcome.OK, "ok") },
      requireClient = requireClient,
    )
    return seen
  }

  @Test
  fun aiChatReadsTheClientIdentityAndRefusesMissingOrMalformedOnes() {
    assertEquals(
      com.bbpillow.haku.network.external.ExternalClientIdentity(uuid, "Claude"),
      callWith("""{"haku/client":{"id":"$uuid","label":"Claude"},"haku/waiting":true}""", requireClient = true)!!.client,
    )
    assertEquals("", callWith("""{"haku/client":{"id":"$uuid"}}""", requireClient = true)!!.client!!.label)
    for (bad in listOf("""{}""", """{"haku/client":"x"}""", """{"haku/client":{"label":"x"}}""", """{"haku/client":{"id":"ABCDEF01-1111-4111-8111-111111111111"}}""", """{"haku/client":{"id":"nope"}}""", """{"haku/client":{"id":5}}""")) {
      assertEquals(null, callWith(bad, requireClient = true), "must not reach the gateway: $bad")
    }
  }

  @Test
  fun desktopIgnoresTheClientIdentity() {
    assertEquals(null, callWith("""{"haku/client":{"id":"$uuid","label":"Claude"}}""", requireClient = false)!!.client)
  }

  @Test
  fun bothSlotsShareTheOnePhoneIdFileAndEachKeepsItsOwnEnabledFlag() {
    assertEquals("pc_connect", PcConnectController.phoneIdPrefsName())
    assertTrue(PcConnectController.prefsNameFor(com.bbpillow.haku.network.external.PcLinkSlot.AI_CHAT) != PcConnectController.phoneIdPrefsName())
  }
}
