package com.bbpillow.haku.platform.notify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PendingPromptsTest {
  @Test
  fun aPromptOpensOnceAndNeverAfterItsTimeOrACancel() {
    val pending = PendingPrompts(timeoutMs = 90)
    pending.add("a", nowMs = 1_000)
    assertTrue(pending.takeDue(1_089))
    pending.add("a", nowMs = 1_089) // the same prompt notified again
    assertFalse(pending.takeDue(1_089))

    pending.add("late", nowMs = 2_000)
    assertFalse(pending.takeDue(2_090))

    pending.add("cancelled", nowMs = 3_000)
    pending.remove("cancelled")
    assertFalse(pending.takeDue(3_001))

    pending.add("forgotten", nowMs = 4_000)
    assertEquals(setOf("a", "late", "forgotten"), pending.clear().toSet()) // still known, so their notifications get cancelled
    assertFalse(pending.takeDue(4_001))
  }
}
