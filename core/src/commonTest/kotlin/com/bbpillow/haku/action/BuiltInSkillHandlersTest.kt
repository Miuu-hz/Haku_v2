package com.bbpillow.haku.action

import com.bbpillow.haku.expense.ExpenseKind
import com.bbpillow.haku.expense.ExpenseRecord
import com.bbpillow.haku.expense.ExpenseRepository
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.PromotionTarget
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.ProvenanceNotAllowedException
import com.bbpillow.haku.memory.index.IndexRecordInput
import com.bbpillow.haku.memory.index.IndexedMemory
import com.bbpillow.haku.memory.index.MatchKind
import com.bbpillow.haku.memory.index.SearchHitOutput
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.skill.HakuBuiltInSkills
import com.bbpillow.haku.skill.SkillCall
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.thinking.intent.IntentScope
import com.bbpillow.haku.thinking.intent.Intention
import com.bbpillow.haku.thinking.intent.IntentionText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class FakeExpenseRepository : ExpenseRepository {
  val items = mutableListOf<ExpenseRecord>()
  override fun add(record: ExpenseRecord) { items.removeAll { it.id == record.id }; items += record }
  override fun range(fromUtcMs: Long, toUtcMs: Long): List<ExpenseRecord> =
    items.filter { it.atUtcMs >= fromUtcMs && it.atUtcMs < toUtcMs }.sortedBy { it.atUtcMs }
  override fun clear() { items.clear() }
}

private class FakeTaskRepository : TaskRepository {
  val items = mutableListOf<TaskRecord>()
  override fun all(): List<TaskRecord> = items.toList()
  override fun find(id: String): TaskRecord? = items.firstOrNull { it.id == id }
  override fun put(record: TaskRecord) { items.removeAll { it.id == record.id }; items += record }
  override fun delete(id: String) { items.removeAll { it.id == id } }
  override fun deleteDoneBefore(cutoffUtcMs: Long): Int = 0
  override fun clear() { items.clear() }
}

private class FakePendingOfferRepository : PendingOfferRepository {
  val items = mutableListOf<PendingOfferRecord>()
  override fun active(nowUtcMs: Long): List<PendingOfferRecord> =
    items.filter { it.expiresUtcMs > nowUtcMs }.sortedBy { it.startUtcMs }
  override fun find(id: String): PendingOfferRecord? = items.firstOrNull { it.id == id }
  override fun put(record: PendingOfferRecord) { items.removeAll { it.id == record.id }; items += record }
  override fun delete(id: String) { items.removeAll { it.id == id } }
  override fun deleteExpired(nowUtcMs: Long): Int = 0
  override fun clear() { items.clear() }
}

private class FakeSearchRepository : SearchRepository {
  val entries = mutableListOf<IndexRecordInput>()
  override fun index(input: IndexRecordInput) { entries.removeAll { it.id == input.id }; entries += input }
  override fun indexAll(inputs: List<IndexRecordInput>) { inputs.forEach(::index) }
  override fun remove(id: String): Boolean = entries.removeAll { it.id == id }
  override fun removeGroup(level: MemoryLevel, group: String): Int = 0
  override fun clear() { entries.clear() }
  override fun compact() {}
  override fun count(): Int = entries.size
  override fun search(query: SearchQueryInput): List<SearchHitOutput> =
    entries.filter { e ->
      val m = e.memory
      val levelOk = query.levels == null || (m != null && m.ref.level in query.levels!!)
      val fromOk = query.fromEpochMs == null || (m != null && m.atEpochMs >= query.fromEpochMs!!)
      val toOk = query.toEpochMs == null || (m != null && m.atEpochMs < query.toEpochMs!!)
      levelOk && fromOk && toOk && query.text.trim().lowercase() in e.text.lowercase()
    }.take(query.limit).map { SearchHitOutput(it.id, it.text, 1.0, MatchKind.WORDS, it.memory) }
}

private class FakeAuditRepo : AuditRepository {
  val records = mutableListOf<AuditRecord>()
  override fun append(record: AuditRecord) { records += record }
  override fun recent(limit: Int): List<AuditRecord> = records.asReversed().take(limit)
  override fun clear() { records.clear() }
}

class BuiltInSkillHandlersTest {
  private val tz = 7 * 60
  private val now = MemoryFormat.parseUtc("2026-11-03T03:00:00.000Z")!! // 10:00 ICT
  private val yesterday = now - 86_400_000L

  private fun newMemory() = MemoryStore(FakeFileSystem(), "/mem".toPath())

  @Test
  fun notesSearchFiltersByPeriodAndQuery() = runTest {
    val memory = newMemory()
    val search = FakeSearchRepository()
    val yRec = memory.appendDaily(DailyEventInput("กินกาแฟร้านเดิม", Provenance.USER_TYPED, yesterday))
    val tRec = memory.appendDaily(DailyEventInput("กินกาแฟตอนเช้า", Provenance.USER_TYPED, now))
    val otherRec = memory.appendDaily(DailyEventInput("ประชุมทีม", Provenance.USER_TYPED, yesterday))

    search.index(IndexRecordInput("y", yRec.text, memory = IndexedMemory(MemoryRef(MemoryLevel.DAILY, MemoryFormat.dayOf(yesterday), yRec.id), Provenance.USER_TYPED, yesterday)))
    search.index(IndexRecordInput("t", tRec.text, memory = IndexedMemory(MemoryRef(MemoryLevel.DAILY, MemoryFormat.dayOf(now), tRec.id), Provenance.USER_TYPED, now)))
    search.index(IndexRecordInput("o", otherRec.text, memory = IndexedMemory(MemoryRef(MemoryLevel.DAILY, MemoryFormat.dayOf(yesterday), otherRec.id), Provenance.USER_TYPED, yesterday)))

    val handler = NotesSearchActionHandler(memory, search, clock = { now }, tzOffsetMinutes = tz)
    val res = handler.run(mapOf("query" to "กาแฟ", "period" to "เมื่อวาน"))
    assertTrue(res.ok)
    assertTrue("กินกาแฟร้านเดิม" in res.message)
    assertTrue("กินกาแฟตอนเช้า" !in res.message)
    assertTrue("ประชุมทีม" !in res.message)

    // Verify 10-line cap
    val bulkSearch = FakeSearchRepository()
    repeat(15) { i ->
      val r = memory.appendDaily(DailyEventInput("โน้ตที่ $i", Provenance.USER_TYPED, now + i))
      bulkSearch.index(IndexRecordInput("b$i", r.text, memory = IndexedMemory(MemoryRef(MemoryLevel.DAILY, MemoryFormat.dayOf(now), r.id), Provenance.USER_TYPED, now + i)))
    }
    val capped = NotesSearchActionHandler(memory, bulkSearch, clock = { now }, tzOffsetMinutes = tz)
      .run(mapOf("query" to "โน้ต"))
    assertEquals(10, capped.message.lines().size)
  }

  @Test
  fun followUpListMergesTasksOffersAndIntentions() = runTest {
    val tasks = FakeTaskRepository().apply {
      put(
        TaskRecord(
          "t1",
          "ส่งรายงานประจำเดือน",
          dueUtcMs = now + 3_600_000L,
          important = true,
          createdUtcMs = now - 1000L,
          status = com.bbpillow.haku.task.TaskStatus.WAITING_REPLY,
          assigneeName = "น้องซี",
        ),
      )
      put(TaskRecord("t2", "งานที่เสร็จแล้ว", dueUtcMs = null, important = false, createdUtcMs = now - 2000L, doneUtcMs = now))
    }
    val offers = FakePendingOfferRepository().apply {
      put(
        PendingOfferRecord(
          id = "o1",
          dedupeKey = "k1",
          title = "นัดหมอฟัน",
          detail = "พ 4 พ.ย. · 14:00–15:00",
          startUtcMs = now + 86_400_000L,
          endUtcMs = now + 90_000_000L,
          allDay = false,
          origin = ActionOrigin.NOTIFICATION_RULE,
          appName = "LINE",
          warning = null,
          createdUtcMs = now,
          expiresUtcMs = now + 90_000_000L,
        ),
      )
      put(
        PendingOfferRecord(
          id = "o2",
          dedupeKey = "k2",
          title = "นัดหมดอายุ",
          detail = "อ 3 พ.ย.",
          startUtcMs = now - 10_000L,
          endUtcMs = now - 1_000L,
          allDay = false,
          origin = ActionOrigin.NOTIFICATION_RULE,
          appName = null,
          warning = null,
          createdUtcMs = now - 20_000L,
          expiresUtcMs = now - 1_000L,
        ),
      )
    }
    val memory = newMemory()
    val liveIntention = Intention(
      id = "",
      trigger = "ที่ทำงาน",
      reminder = "หยิบกุญแจสำรอง",
      scope = IntentScope.PLACE,
      maxFires = 1,
      cooldownMs = 3_600_000L,
      expiresAtMs = now + 86_400_000L,
      createdAtMs = now,
    )
    memory.addIntention(NoteInput(IntentionText.encode(liveIntention), Provenance.USER_TYPED, now))

    val handler = FollowUpListActionHandler(tasks, offers, memory, clock = { now }, tzOffsetMinutes = tz)
    val res = handler.run(emptyMap())
    assertTrue(res.ok)
    assertTrue("ส่งรายงานประจำเดือน" in res.message)
    assertTrue("[รอตอบ]" in res.message)
    assertTrue("· @น้องซี" in res.message)
    assertTrue("งานที่เสร็จแล้ว" !in res.message)
    assertTrue("นัดหมอฟัน" in res.message)
    assertTrue("นัดหมดอายุ" !in res.message)
    assertTrue("หยิบกุญแจสำรอง" in res.message)
  }

  @Test
  fun summarizeExtractsKeyLinesWithinCap() = runTest {
    val lines = listOf(
      "วันนี้ประชุมวางแผนไตรมาสที่ 4 กับทีมพัฒนา",
      "สรุปงานสำคัญคือต้องส่งมอบฟีเจอร์หลักภายในวันศุกร์",
      "ทีมออกแบบจะส่งหน้าจอใหม่ให้ตรวจพรุ่งนี้เช้า",
      "ต้องทดสอบระบบฐานข้อมูลและประสิทธิภาพบนเครื่องจริง",
      "ลูกค้าขอเพิ่มรายงานสรุปรายเดือนในหน้าตั้งค่า",
      "หลังจบประชุมทุกคนแยกย้ายไปทำงานตามแผน",
      "สัปดาห์หน้าจะทบทวนความคืบหน้าอีกครั้ง",
    ).joinToString("\n")

    val handler = SummarizeTextActionHandler()
    val res = handler.run(mapOf("text" to lines))
    assertTrue(res.ok)
    val bullets = res.message.lines()
    assertTrue(bullets.size in 3..5, "expected 3..5 bullets, got ${bullets.size}: ${res.message}")
    assertTrue(bullets.all { it.startsWith("- ") })

    // Skill prepare allows >300 chars up to 10,000 chars
    val longText = (1..8).joinToString("\n") { "หัวข้อสำคัญลำดับที่ $it ของบันทึกประจำวันสำหรับการทดสอบความยาวเกินสามร้อยตัวอักษร" }
    assertTrue(longText.length > 300)
    val call = assertIs<SkillCall.Propose>(
      HakuBuiltInSkills.prepare(HakuBuiltInSkills.SUMMARIZE_TEXT, mapOf("text" to longText), now, tz),
    )
    assertEquals(longText, call.request.arguments["text"])

    // Supplied summarizer is used when faithful, and rejected to extractive fallback if it invents facts
    val faithfulHandler = SummarizeTextActionHandler { "- ประชุมวางแผนไตรมาสที่ 4\n- ส่งฟีเจอร์หลักวันศุกร์\n- ทดสอบระบบฐานข้อมูล" }
    assertTrue("ประชุมวางแผนไตรมาสที่ 4" in faithfulHandler.run(mapOf("text" to lines)).message)

    val hallucinatingHandler = SummarizeTextActionHandler { "- ประชุมเวลา 23:45 กับคน 99 คน" }
    val fallbackRes = hallucinatingHandler.run(mapOf("text" to lines))
    assertTrue("23:45" !in fallbackRes.message)
    assertTrue(fallbackRes.message.lines().size in 3..5)
  }

  @Test
  fun wikipediaRequiresConfirmAndTagsExternalProvenance() = runTest {
    val call = assertIs<SkillCall.Propose>(
      HakuBuiltInSkills.prepare(HakuBuiltInSkills.LOOKUP_WIKIPEDIA, mapOf("query" to "กรุงเทพมหานคร"), now, tz),
    )
    assertTrue("th.wikipedia.org" in call.request.detail)
    assertTrue("กรุงเทพมหานคร" in call.request.detail)
    assertEquals("ข้อมูลนี้จะออกจากเครื่องไปที่ th.wikipedia.org", call.request.warning)

    var calls = 0
    val client = object : WikipediaClient {
      override suspend fun summary(query: String, lang: String): ExternalLookupOutput {
        calls++
        return ExternalLookupOutput(
          title = "กรุงเทพมหานคร",
          summary = "กรุงเทพมหานคร เป็นเมืองหลวงของประเทศไทย",
          sourceUrl = "https://th.wikipedia.org/wiki/%E0%B8%81%E0%B8%A3%E0%B8%B8%E0%B8%87%E0%B9%80%E0%B8%97%E0%B8%9E%E0%B8%A1%E0%B8%AB%E0%B8%B2%E0%B8%99%E0%B8%84%E0%B8%A3",
        )
      }
    }
    val handler = WikipediaActionHandler(client)
    assertEquals(PermissionLevel.CONFIRM, handler.level)

    val gate = DefaultActionGate(listOf(handler), FakeAuditRepo()::append, clock = { now }, newId = { "p1" })
    val pending = assertIs<ActionDecision.AwaitingUser>(gate.submit(call.request))
    assertEquals(0, calls)

    val confirmed = gate.confirm(pending.proposal.id)
    assertNotNull(confirmed)
    assertEquals(ActionStatus.DONE, confirmed.status)
    assertEquals(1, calls)
    assertTrue(confirmed.message!!.contains(Provenance.EXTERNAL.key))
  }

  @Test
  fun externalWikiResultCannotPromoteToCore() {
    val output = ExternalLookupOutput(
      title = "กรุงเทพมหานคร",
      summary = "เมืองหลวงของประเทศไทย",
      sourceUrl = "https://th.wikipedia.org/wiki/Bangkok",
    )
    assertEquals(Provenance.EXTERNAL, output.provenance)

    val memory = newMemory()
    val daily = memory.appendDaily(DailyEventInput(output.summary, output.provenance, now))
    val ref = MemoryRef(MemoryLevel.DAILY, MemoryFormat.dayOf(now), daily.id)

    assertFailsWith<ProvenanceNotAllowedException> {
      memory.promote(ref, PromotionTarget.Core(CoreCategories.TOPICS))
    }
    assertFailsWith<ProvenanceNotAllowedException> {
      memory.writeCoreFact(CoreFactInput(CoreCategories.TOPICS, output.summary, output.provenance, now))
    }
  }

  @Test
  fun expenseHandlerRequiresConfirmAndWritesSatangAndDailyLine() = runTest {
    val expenses = FakeExpenseRepository()
    val memory = newMemory()
    val handler = ExpenseAddActionHandler(expenses, memory, clock = { now }, newId = { "exp-1" }, tzOffsetMinutes = tz)
    assertEquals(PermissionLevel.CONFIRM, handler.level)

    val call = assertIs<SkillCall.Propose>(
      HakuBuiltInSkills.prepare(
        HakuBuiltInSkills.RECORD_EXPENSE,
        mapOf("amount" to "85", "label" to "ค่ากาแฟ"),
        now,
        tz,
      ),
    )
    val gate = DefaultActionGate(listOf(handler), FakeAuditRepo()::append, clock = { now }, newId = { "p-exp" })
    val awaiting = assertIs<ActionDecision.AwaitingUser>(gate.submit(call.request))
    assertTrue(expenses.items.isEmpty())

    val done = gate.confirm(awaiting.proposal.id)
    assertNotNull(done)
    assertEquals(ActionStatus.DONE, done.status)
    assertEquals(1, expenses.items.size)
    assertEquals(ExpenseKind.EXPENSE, expenses.items.single().kind)
    assertEquals(8500L, expenses.items.single().amountSatang)
    assertEquals("ค่ากาแฟ", expenses.items.single().label)

    val dayLines = memory.readDay(MemoryFormat.dayOf(now))
    assertEquals(1, dayLines.size)
    assertEquals(Provenance.USER_TYPED, dayLines.single().provenance)
    assertEquals("รายจ่าย 85 บาท · ค่ากาแฟ", dayLines.single().text)
  }

  @Test
  fun prepareReturnsNullForUnknownSkillAndAsksOnMissingSlots() {
    assertNull(HakuBuiltInSkills.prepare(com.bbpillow.haku.skill.BuiltInSkills.ADD_APPOINTMENT, emptyMap(), now, tz))
    assertIs<SkillCall.AskUser>(HakuBuiltInSkills.prepare(HakuBuiltInSkills.RECORD_EXPENSE, mapOf("amount" to "0", "label" to "กาแฟ"), now, tz))
    assertIs<SkillCall.AskUser>(HakuBuiltInSkills.prepare(HakuBuiltInSkills.SEARCH_NOTES, emptyMap(), now, tz))
    assertIs<SkillCall.AskUser>(HakuBuiltInSkills.prepare(HakuBuiltInSkills.LOOKUP_WIKIPEDIA, emptyMap(), now, tz))
  }
}
