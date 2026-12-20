package com.bbpillow.haku.network.external

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiChatSetupViewTest {
  private val view = ConnectCodeView(AiConnectCode("ABCD-EFGH-JK23", PcLinkConstants.AI_CHAT_MCP_URL, expiresAtMs = 100_000L), setOf("a"))

  @Test fun countdownRoundsUpAndStopsAtZero() {
    assertEquals(100L, view.remainingSec(0L))
    assertEquals("1:40", view.countdownText(0L))
    assertEquals("0:01", view.countdownText(99_001L))
    assertFalse(view.isExpired(99_999L))
    assertTrue(view.isExpired(100_000L))
    assertEquals(0L, view.remainingSec(500_000L))
    assertEquals("0:00", view.countdownText(500_000L))
  }

  @Test fun onlyAChatThatWasNotThereBeforeCountsAsNew() {
    val old = AiChatClient("a", "Claude", 1L, null)
    val fresh = AiChatClient("b", "Gemini", 2L, null)
    assertNull(view.newClient(emptyList()))
    assertNull(view.newClient(listOf(old)))
    assertEquals(fresh, view.newClient(listOf(old, fresh)))
  }

  @Test fun labelsAreCleanedAndCappedAt40() {
    assertEquals("Claude", AiChatService.CLAUDE.label("ignored"))
    assertEquals("Gemini", AiChatService.GEMINI.label(""))
    assertNull(AiChatService.OTHER.label("   "))
    assertEquals("แชท ของฉัน", AiChatService.OTHER.label("  แชท \n\t ของฉัน  "))
    assertEquals("ab", AiChatService.OTHER.label("a\u0000b".replace("\u0000", "")))
    assertEquals(40, AiChatService.OTHER.label("x".repeat(100))!!.length)
    assertEquals(40, cleanAiChatLabel("y".repeat(40))!!.length)
  }

  @Test fun theAiChatSlotUsesTheGatewayAndDesktopKeepsTheRelay() {
    assertEquals("https://hakurelay.phopy.net", PcLinkSlot.AI_CHAT.baseUrl)
    assertEquals("https://hakurelay.phopy.net/mcp", PcLinkConstants.AI_CHAT_MCP_URL)
    assertEquals("https://relay.phopy.net", PcLinkSlot.DESKTOP.baseUrl)
  }
}
