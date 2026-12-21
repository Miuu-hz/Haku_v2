package com.bbpillow.haku.surface.plan

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.CalendarAddArgs
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferStore
import com.bbpillow.haku.action.PendingOffers
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.thinking.prep.SuggestionSnoozeStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class InMemoryPlanTasks(records: List<TaskRecord> = emptyList()) : TaskRepository {
  private val rows = records.toMutableList()
  override fun all(): List<TaskRecord> = rows.toList()
  override fun find(id: String): TaskRecord? = rows.firstOrNull { it.id == id }
  override fun put(record: TaskRecord) {
    rows.removeAll { it.id == record.id }
    rows.add(record)
  }
  override fun delete(id: String) { rows.removeAll { it.id == id } }
  override fun deleteDoneBefore(cutoffUtcMs: Long) = 0
  override fun clear() { rows.clear() }
}

class PlanWeekSuggestionsTest {
  private val tz = 420 // Asia/Bangkok UTC+7
  // Week: Mon 2026-12-21 .. Sun 2026-12-27
  private val monMorning = bangkokUtc("2026-12-21", "08:00")
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private fun bangkokUtc(day: String, hhmm: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T$hhmm:00.000Z")) - tz * 60_000L

  private fun task(id: String, title: String, dueDay: String? = null, createdOffsetDays: Long = 5) = TaskRecord(
    id = id,
    title = title,
    dueUtcMs = dueDay?.let { TaskRules.dueOfDay(it, tz) },
    important = false,
    createdUtcMs = monMorning - createdOffsetDays * 86_400_000L,
  )

  private fun row(id: Long, day: String, startHhmm: String, endHhmm: String, title: String = "ประชุม") =
    CalendarRowInput(id, bangkokUtc(day, startHhmm), bangkokUtc(day, endHhmm), title)

  private fun offer(id: String, day: String, startHhmm: String, endHhmm: String, dedupeKey: String = id) =
    PendingOfferRecord(
      id = id,
      dedupeKey = dedupeKey,
      title = "นัดรอตัดสิน",
      detail = "detail",
      startUtcMs = bangkokUtc(day, startHhmm),
      endUtcMs = bangkokUtc(day, endHhmm),
      allDay = false,
      origin = ActionOrigin.NOTIFICATION_RULE,
      appName = "LINE",
      warning = null,
      createdUtcMs = 0L,
      expiresUtcMs = bangkokUtc(day, endHhmm),
    )

  private fun makePresenter(
    db: SQLiteConnection = openDb(),
    events: List<CaptureEvent> = emptyList(),
    tasks: List<TaskRecord> = emptyList(),
    offers: List<PendingOfferRecord> = emptyList(),
    calendar: List<CalendarRowInput> = emptyList(),
  ): Triple<PlanWeekPresenter, PendingOfferStore, SuggestionSnoozeStore> {
    val offerStore = PendingOfferStore(db)
    offers.forEach(offerStore::put)
    val snoozeStore = SuggestionSnoozeStore(db)
    val presenter = PlanWeekPresenter(
      events = FakeEvents(events),
      tasks = InMemoryPlanTasks(tasks),
      offers = offerStore,
      tzOffsetMinutes = tz,
      calendar = { from, to -> calendar.filter { it.beginUtcMs < to && it.endUtcMs > from } },
      snoozes = snoozeStore,
    )
    return Triple(presenter, offerStore, snoozeStore)
  }

  @Test fun suggestionsOnlyFitGapsAtLeastTwoHoursRespectingAppointmentsAndOffers() {
    // Mon 2026-12-21:
    // 09:00-11:00 busy (calendar)
    // 11:00-12:59 free (1h59m -> MUST be skipped)
    // 12:59-14:00 busy (offer)
    // 14:00-16:00 free (2h -> fits 2 suggestions)
    // 16:00-18:00 busy (calendar)
    val (p, _, _) = makePresenter(
      tasks = listOf(
        task("t1", "งาน 1", dueDay = "2026-12-21"),
        task("t2", "งาน 2", dueDay = "2026-12-22"),
      ),
      calendar = listOf(
        row(1, "2026-12-21", "09:00", "11:00"),
        row(2, "2026-12-21", "16:00", "18:00"),
      ),
      offers = listOf(
        offer("o1", "2026-12-21", "12:59", "14:00"),
      ),
    )

    val monSuggestions = p.load(monMorning).days.first().items.filter { it.kind == PlanItemKind.SUGGESTION }
    assertEquals(2, monSuggestions.size)
    assertEquals(listOf("14:00", "15:00"), monSuggestions.map { it.timeText })
    assertEquals(listOf(14 * 60 to 15 * 60, 15 * 60 to 16 * 60), monSuggestions.map { it.startMinuteOfDay to it.endMinuteOfDay })
    assertTrue(monSuggestions.all { it.tone == PlanItemTone.OFFERED && it.suggestionKey != null && !it.reason.isNullOrBlank() })
  }

  @Test fun neverSuggestsOnPastDaysAndRespectsNowOnToday() {
    // Wednesday 2026-12-23 16:30 +07 -> Mon/Tue are past; Wed has only 1h30m left (< 2h)
    val wedLate = bangkokUtc("2026-12-23", "16:30")
    val (p, _, _) = makePresenter(tasks = listOf(task("t1", "อ่านสัญญาเช่า")))

    val state = p.load(wedLate)

    assertTrue(state.days[0].items.none { it.kind == PlanItemKind.SUGGESTION }) // Mon
    assertTrue(state.days[1].items.none { it.kind == PlanItemKind.SUGGESTION }) // Tue
    assertTrue(state.days[2].items.none { it.kind == PlanItemKind.SUGGESTION }) // Wed (< 2h left)
    val thuSug = state.days[3].items.single { it.kind == PlanItemKind.SUGGESTION }
    assertEquals("09:00", thuSug.timeText)
    assertEquals("task:t1", thuSug.suggestionKey)
  }

  @Test fun capsThreePerDayAndDedupesAcrossWholeWeek() {
    val tasks = (1..5).map { task("t$it", "งาน $it", createdOffsetDays = 10L - it) }
    val (p, _, _) = makePresenter(tasks = tasks)

    val days = p.load(monMorning).days
    val byDay = days.map { d -> d.items.filter { it.kind == PlanItemKind.SUGGESTION } }

    assertEquals(listOf(3, 2, 0, 0, 0, 0, 0), byDay.map { it.size })
    val allKeys = byDay.flatten().map { it.suggestionKey }
    assertEquals(listOf("task:t1", "task:t2", "task:t3", "task:t4", "task:t5"), allKeys)
    assertEquals(allKeys.distinct(), allKeys)
  }

  @Test fun snoozeSuggestionHidesForSevenDaysThenRestores() {
    val (p, _, _) = makePresenter(tasks = listOf(task("t1", "งานที่เลื่อนได้")))

    val initial = p.load(monMorning).days.first().items.single { it.kind == PlanItemKind.SUGGESTION }
    assertTrue(p.snoozeSuggestion(initial, monMorning))

    // During 7-day snooze: hidden across whole week
    val whileSnoozed = p.load(monMorning).days.flatMap { it.items }.filter { it.kind == PlanItemKind.SUGGESTION }
    assertTrue(whileSnoozed.isEmpty())

    // At exactly +7 days: restored
    val afterSevenDays = monMorning + SuggestionSnoozeStore.DEFAULT_SNOOZE_MS
    val restored = p.load(afterSevenDays).days.flatMap { it.items }.filter { it.kind == PlanItemKind.SUGGESTION }
    assertEquals(1, restored.size)
    assertEquals("task:t1", restored.single().suggestionKey)
  }

  @Test fun scheduleSuggestionStoresPendingOfferAndPreventsDuplicateSuggestion() {
    val (p, offerStore, _) = makePresenter(tasks = listOf(task("t1", "อ่านสัญญาเช่า")))
    val sug = p.load(monMorning).days.first().items.single { it.kind == PlanItemKind.SUGGESTION }

    val saved = p.scheduleSuggestion(sug, monMorning, "offer-1")
    assertNotNull(saved)
    assertEquals(saved, offerStore.find("offer-1"))
    assertEquals("${SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX}task:t1", saved.dedupeKey)
    assertNotNull(CalendarAddArgs.toProposal(PendingOffers.toRequest(saved)))

    val reloaded = p.load(monMorning).days.flatMap { it.items }
    assertEquals(1, reloaded.count { it.kind == PlanItemKind.OFFER && it.id == "offer-1" })
    assertTrue(reloaded.none { it.kind == PlanItemKind.SUGGESTION && it.suggestionKey == "task:t1" })
  }

  @Test fun noOpenTasksAddsNoSuggestions() {
    val (p, _, _) = makePresenter(tasks = emptyList())
    val state = p.load(monMorning)
    assertTrue(state.days.all { it.items.isEmpty() })
  }
}
