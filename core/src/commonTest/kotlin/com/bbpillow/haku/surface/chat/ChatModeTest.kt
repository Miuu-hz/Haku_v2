package com.bbpillow.haku.surface.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatModeTest {
  @Test fun toolsArePickedOnlyWhenSwitchedOnAndTheContextFits() {
    assertEquals(ChatMode.AGENT, ChatModes.of(picksTools = true, contextTokens = 8192))
    assertEquals(ChatMode.GENERAL, ChatModes.of(picksTools = true, contextTokens = 4096))
    assertEquals(ChatMode.GENERAL, ChatModes.of(picksTools = false, contextTokens = 32768))
    assertTrue(ChatModes.picksToolsByItself(ChatMode.AGENT))
    assertFalse(ChatModes.picksToolsByItself(ChatMode.GENERAL))
  }
}
