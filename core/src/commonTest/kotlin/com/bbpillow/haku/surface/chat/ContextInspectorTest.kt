package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.thinking.context.AssembledContext
import com.bbpillow.haku.thinking.context.ContextItem
import com.bbpillow.haku.thinking.context.ContextSection
import com.bbpillow.haku.thinking.context.RetrievalTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ContextInspectorTest {
  private fun item(section: ContextSection, text: String, tokens: Int, value: Double) = ContextItem(
    section = section,
    text = text,
    tokens = tokens,
    source = MemoryRef(MemoryLevel.DAILY, "2026-10-29", text),
    provenance = Provenance.USER_TYPED,
    atEpochMs = 1_000L,
    tiers = listOf(RetrievalTier.WORDS),
    reason = "test",
    value = value,
  )

  @Test
  fun inspectorReflectsExactSentAndDroppedTokens() {
    val sent1 = item(ContextSection.STANDING, "- ตอบสั้นๆ", 12, Double.MAX_VALUE)
    val sent2 = item(ContextSection.RECALL, "- [2026-10-29 09:00] กินข้าว", 25, 50.0)
    val dropped1 = item(ContextSection.RECALL, "- [2026-10-29 08:00] เดินทาง", 18, 20.0)
    val ctx = AssembledContext(
      question = "วันนี้ทำอะไร",
      budgetTokens = 40,
      items = listOf(sent1, sent2),
      dropped = listOf(dropped1),
      trace = listOf("step 1", "over budget (40): dropped 1 lowest-value items"),
    )

    val holder = LastContextHolder()
    holder.record(ctx)

    val recorded = holder.last.value!!
    assertEquals(37, recorded.usedTokens)
    assertEquals(40, recorded.budgetTokens)
    assertEquals(listOf(sent1, sent2), recorded.items)
    assertEquals(listOf(dropped1), recorded.dropped)
    assertEquals(18, recorded.dropped.sumOf { it.tokens })
    assertEquals("- ตอบสั้นๆ\n- [2026-10-29 09:00] กินข้าว", recorded.promptText())
  }

  @Test
  fun lastContextHolderClearsOnForget() {
    val holder = LastContextHolder()
    assertNull(holder.last.value)

    val ctx = AssembledContext(
      question = "เมื่อวานไปไหน",
      budgetTokens = 900,
      items = listOf(item(ContextSection.NOW, "- [ตอนนี้] อยู่บ้าน", 15, 1000.0)),
      dropped = emptyList(),
      trace = listOf("now: 1 parts"),
    )
    holder.record(ctx)
    assertEquals(ctx, holder.last.value)

    holder.clear()
    assertNull(holder.last.value)
  }
}
