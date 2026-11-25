package com.bbpillow.haku.thinking.context

import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.WordSegmenter
import com.bbpillow.haku.language.WordToken
import com.bbpillow.haku.memory.CategorySummary
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRecord
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.PromotionTarget
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.IndexRecordInput
import com.bbpillow.haku.memory.index.SearchHitOutput
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.thinking.TextEmbedder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ContextAssemblerP19Test {
  private class SpaceSegmenter : WordSegmenter {
    override fun segment(text: String, languageCode: String): List<WordToken> {
      val tokens = mutableListOf<WordToken>()
      var start = 0
      for (part in text.split(" ")) {
        if (part.isNotEmpty()) tokens += WordToken(part, start, start + part.length)
        start += part.length + 1
      }
      return tokens
    }
  }

  private class FakeMemory : MemoryRepository {
    val categories = mutableListOf<CategorySummary>()
    val coreFacts = mutableMapOf<String, MutableList<MemoryRecord>>()
    private var seq = 0

    fun addCategory(slug: String, description: String, vararg texts: String) {
      val list = coreFacts.getOrPut(slug) { mutableListOf() }
      texts.forEach { t ->
        list += MemoryRecord("c-${++seq}", t, Provenance.USER_TYPED, 1_000L + seq)
      }
      categories += CategorySummary(slug, description, list.size)
    }

    override fun appendDaily(input: DailyEventInput) = error("unused")
    override fun readDay(day: String): List<MemoryRecord> = emptyList()
    override fun deleteDaily(day: String, id: String) = false
    override fun listDays(): List<String> = emptyList()
    override fun find(ref: MemoryRef): MemoryRecord? =
      if (ref.level == MemoryLevel.CORE) coreFacts[ref.group]?.firstOrNull { it.id == ref.id } else null
    override fun promote(from: MemoryRef, to: PromotionTarget): MemoryRecord? = null
    override fun writeCoreFact(input: CoreFactInput) = error("unused")
    override fun updateCoreFact(category: String, id: String, newText: String): MemoryRecord? = null
    override fun deleteCoreFact(category: String, id: String) = false
    override fun readCategory(category: String): List<MemoryRecord> = coreFacts[category].orEmpty()
    override fun listCategories(): List<CategorySummary> = categories
    override fun deleteCategory(category: String) = false
    override fun addStanding(input: NoteInput) = error("unused")
    override fun readStanding(): List<MemoryRecord> = emptyList()
    override fun deleteStanding(id: String) = false
    override fun addIntention(input: NoteInput) = error("unused")
    override fun readIntentions(): List<MemoryRecord> = emptyList()
    override fun updateIntention(id: String, newText: String): MemoryRecord? = null
    override fun deleteIntention(id: String) = false
    override fun writeDreamReport(day: String, text: String) {}
    override fun readDreamReport(day: String): String? = null
    override fun listDreamDays(): List<String> = emptyList()
    override fun deleteAll() {}
  }

  private class FakeSearch : SearchRepository {
    override fun index(input: IndexRecordInput) {}
    override fun indexAll(inputs: List<IndexRecordInput>) {}
    override fun remove(id: String) = false
    override fun removeGroup(level: MemoryLevel, group: String) = 0
    override fun clear() {}
    override fun compact() {}
    override fun count() = 0
    override fun search(query: SearchQueryInput): List<SearchHitOutput> = emptyList()
  }

  private class KeywordEmbedder(private val keys: List<String>) : TextEmbedder {
    var calls = 0
    override val dims get() = keys.size
    override suspend fun embed(texts: List<String>): List<FloatArray> {
      calls += texts.size
      return texts.map { t -> FloatArray(keys.size) { i -> if (keys[i] in t) 1f else 0f } }
    }
  }

  private val nowMs = 1_761_700_000_000L
  private val tz = 420

  private fun assembler(memory: MemoryRepository = FakeMemory()) =
    ContextAssembler(memory, FakeSearch(), TextPipeline(SpaceSegmenter()))

  @Test
  fun batteryShownInNowLineWithAndWithoutCharging() {
    val a = assembler()
    val discharging = a.assemble(
      AssembleInput(
        question = "ตอนนี้แบตเท่าไหร่",
        budgetTokens = 900,
        nowEpochMs = nowMs,
        utcOffsetMinutes = tz,
        now = NowStateInput(placeName = "บ้าน", batteryPercent = 72, isCharging = false),
      ),
    )
    val nowLine1 = discharging.items.first { it.section == ContextSection.NOW }.text
    assertTrue("แบต 72%" in nowLine1, nowLine1)
    assertFalse("กำลังชาร์จ" in nowLine1, nowLine1)

    val charging = a.assemble(
      AssembleInput(
        question = "ตอนนี้แบตเท่าไหร่",
        budgetTokens = 900,
        nowEpochMs = nowMs,
        utcOffsetMinutes = tz,
        now = NowStateInput(placeName = "บ้าน", batteryPercent = 85, isCharging = true),
      ),
    )
    val nowLine2 = charging.items.first { it.section == ContextSection.NOW }.text
    assertTrue("แบต 85% (กำลังชาร์จ)" in nowLine2, nowLine2)
  }

  @Test
  fun batteryCueTriggersNowLine() {
    val a = assembler()
    val q1 = a.assemble(
      AssembleInput(
        question = "แบตเหลือเท่าไร",
        budgetTokens = 900,
        nowEpochMs = nowMs,
        utcOffsetMinutes = tz,
        now = NowStateInput(batteryPercent = 40, isCharging = false),
      ),
    )
    assertTrue(q1.items.any { it.section == ContextSection.NOW && "แบต 40%" in it.text })

    val q2 = a.assemble(
      AssembleInput(
        question = "แบตเตอรี่เป็นไงบ้าง",
        budgetTokens = 900,
        nowEpochMs = nowMs,
        utcOffsetMinutes = tz,
        now = NowStateInput(batteryPercent = 55, isCharging = true),
      ),
    )
    assertTrue(q2.items.any { it.section == ContextSection.NOW && "แบต 55% (กำลังชาร์จ)" in it.text })
  }

  @Test
  fun embeddingCategoryFallbackUsedOnlyWhenWordMatchUnsure() = runTest {
    val mem = FakeMemory().apply {
      addCategory("areas", "สุขภาพ การออกกำลังกาย", "วิ่งตอนเช้า 5 กม.")
      addCategory("projects", "งาน โปรเจกต์ โค้ด", "ส่งงานวันศุกร์")
    }
    val a = assembler(mem)

    // 1. Word match is sure ("สุขภาพ" matches areas only) -> categoryTier must NOT be called
    var called = 0
    val sureTier = CategoryTier { _, _, _ -> called++; listOf("projects" to 0.9f) }
    val sureRes = a.assemble(AssembleInput("สุขภาพ เป็นไง", 900, nowMs, tz), categoryTier = sureTier)
    assertEquals(0, called)
    assertTrue(sureRes.items.any { it.source.group == "areas" })

    // 2. Word match is empty ("ออกกำลัง") -> EmbeddingCategoryPicker fallback is invoked and caches docs
    val embedder = KeywordEmbedder(listOf("สุขภาพ", "งาน"))
    val picker = EmbeddingCategoryPicker(embedder, floor = 0.5f, margin = 0.03f)
    val tier = picker.forQuestion("สุขภาพ", mem.listCategories())
    val emptyRes = a.assemble(AssembleInput("ถามเรื่องนี้หน่อย", 900, nowMs, tz), categoryTier = tier)
    assertTrue(emptyRes.items.any { it.source.group == "areas" && RetrievalTier.CATEGORY in it.tiers })

    val callsAfterFirst = embedder.calls
    picker.forQuestion("สุขภาพ", mem.listCategories())
    assertEquals(callsAfterFirst + 1, embedder.calls) // only question embedded, categories cached

    // 3. three categories tie for two places -> the tier picks, and it never drops a category that fits anyway
    mem.addCategory("topics", "หนังสือ", "อ่านนิยาย")
    var tieCalled = 0
    val tieBreaker = CategoryTier { _, _, _ -> tieCalled++; listOf("projects" to 0.85f) }
    val tieRes = a.assemble(AssembleInput("สุขภาพ หนังสือ งาน", 900, nowMs, tz), categoryTier = tieBreaker)
    assertEquals(1, tieCalled)
    assertTrue(tieRes.items.any { it.source.group == "projects" })
  }

  @Test
  fun embeddingCategoryFailureFallsBackCleanly() = runTest {
    val mem = FakeMemory().apply {
      addCategory("areas", "สุขภาพ", "นอน 7 ชั่วโมง")
      addCategory("projects", "งาน", "ประชุมทีม")
      addCategory("topics", "หนังสือ", "อ่านนิยาย")
    }
    val a = assembler(mem)

    // Throwing CategoryTier on tie falls back to word match without throwing
    val throwingTier = CategoryTier { _, _, _ -> throw IllegalStateException("embedder cold") }
    val res = a.assemble(AssembleInput("สุขภาพ งาน หนังสือ", 900, nowMs, tz), categoryTier = throwingTier)
    assertTrue(res.items.any { it.section == ContextSection.CORE })
    assertTrue(res.trace.any { "category tier failed" in it })

    // Throwing TextEmbedder inside EmbeddingCategoryPicker returns empty tier cleanly
    val failingEmbedder = object : TextEmbedder {
      override val dims = 2
      override suspend fun embed(texts: List<String>): List<FloatArray> = throw RuntimeException("not loaded")
    }
    val picker = EmbeddingCategoryPicker(failingEmbedder)
    val safeTier = picker.forQuestion("เรื่องอะไร", mem.listCategories())
    val res2 = a.assemble(AssembleInput("เรื่องอะไร", 900, nowMs, tz), categoryTier = safeTier)
    assertTrue(res2.items.none { it.section == ContextSection.CORE })
  }
}
