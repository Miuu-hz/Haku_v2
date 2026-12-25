package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.PlaceRepository
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.WordSegmenter
import com.bbpillow.haku.language.WordToken
import com.bbpillow.haku.memory.CategorySummary
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryRecord
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.PromotionTarget
import com.bbpillow.haku.thinking.intent.IntentService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeIntentMemory : MemoryRepository {
  val intentions = mutableListOf<MemoryRecord>()

  override fun appendDaily(input: DailyEventInput): MemoryRecord = error("unused")
  override fun readDay(day: String): List<MemoryRecord> = emptyList()
  override fun deleteDaily(day: String, id: String): Boolean = false
  override fun listDays(): List<String> = emptyList()
  override fun find(ref: MemoryRef): MemoryRecord? = null
  override fun promote(from: MemoryRef, to: PromotionTarget): MemoryRecord? = null
  override fun writeCoreFact(input: CoreFactInput): MemoryRecord = error("unused")
  override fun updateCoreFact(category: String, id: String, newText: String): MemoryRecord? = null
  override fun deleteCoreFact(category: String, id: String): Boolean = false
  override fun readCategory(category: String): List<MemoryRecord> = emptyList()
  override fun listCategories(): List<CategorySummary> = emptyList()
  override fun deleteCategory(category: String): Boolean = false
  override fun addStanding(input: NoteInput): MemoryRecord = error("unused")
  override fun readStanding(): List<MemoryRecord> = emptyList()
  override fun deleteStanding(id: String): Boolean = false

  override fun addIntention(input: NoteInput): MemoryRecord {
    val rec = MemoryRecord("int-${intentions.size + 1}", input.text, input.provenance, input.atEpochMs)
    intentions += rec
    return rec
  }

  override fun readIntentions(): List<MemoryRecord> = intentions.toList()
  override fun updateIntention(id: String, newText: String): MemoryRecord? = null
  override fun deleteIntention(id: String): Boolean = false
  override fun writeDreamReport(day: String, text: String) = Unit
  override fun readDreamReport(day: String): String? = null
  override fun listDreamDays(): List<String> = emptyList()
  override fun deleteAll() {
    intentions.clear()
  }
}

private class FakeIntentPlaces : PlaceRepository {
  override fun list(): List<PlaceRecord> = emptyList()
  override fun addNew(places: List<PlaceRecord>): Int = 0
  override fun confirm(id: String, label: String, category: PlaceCategory): Boolean = false
  override fun deleteAll() = Unit
}

class IntentCommandTest {
  private val nowMs = 1_790_000_000_000L

  private fun newService(memory: FakeIntentMemory): IntentService {
    val pipeline = TextPipeline(object : WordSegmenter {
      override fun segment(text: String, languageCode: String): List<WordToken> =
        if (text.isEmpty()) emptyList() else listOf(WordToken(text, 0, text.length))
    })
    return IntentService(memory, FakeIntentPlaces(), pipeline)
  }

  @Test
  fun stoppedStoresNothingReturnsStoppedMessageAndIgnoresOrdinaryQuestions() {
    val memory = FakeIntentMemory()
    val cmd = IntentCommand(newService(memory), isStopped = { true })

    val out = cmd.tryHandle("ถ้าถึงที่ทำงานให้เตือนส่งรายงาน", nowMs)
    assertNotNull(out)
    assertEquals(IntentCommand.STOPPED, out.text)
    assertTrue("ตั้งค่า" in out.text)
    assertTrue("ประวัติการทำงาน" in out.text)
    assertTrue(memory.intentions.isEmpty())

    assertNull(cmd.tryHandle("เมื่อวานไปไหนมา", nowMs))
  }

  @Test
  fun notStoppedStoresIntentionAndOrdinaryQuestionReturnsNull() {
    val memory = FakeIntentMemory()
    val cmd = IntentCommand(newService(memory))

    val out = cmd.tryHandle("ถ้าถึงที่ทำงานให้เตือนส่งรายงาน", nowMs)
    assertNotNull(out)
    assertEquals(1, memory.intentions.size)
    assertTrue("ส่งรายงาน" in out.text)

    assertNull(cmd.tryHandle("เมื่อวานไปไหนมา", nowMs))
  }
}
