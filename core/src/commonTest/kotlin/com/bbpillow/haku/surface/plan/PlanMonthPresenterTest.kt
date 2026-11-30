package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeMonthTasks(records: List<TaskRecord> = emptyList()) : TaskRepository {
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

private class FakeMonthOffers(records: List<PendingOfferRecord> = emptyList()) : PendingOfferRepository {
  private val rows = records.toMutableList()
  override fun active(nowUtcMs: Long): List<PendingOfferRecord> =
    rows.filter { it.expiresUtcMs > nowUtcMs }.sortedBy { it.startUtcMs }
  override fun find(id: String): PendingOfferRecord? = rows.firstOrNull { it.id == id }
  override fun put(record: PendingOfferRecord) {
    rows.removeAll { it.dedupeKey == record.dedupeKey }
    rows.add(record)
  }
  override fun delete(id: String) { rows.removeAll { it.id == id } }
  override fun deleteExpired(nowUtcMs: Long) = 0
  override fun clear() { rows.clear() }
}

class PlanMonthPresenterTest {
  private val tz = 420 // UTC+7
  // Wednesday 2026-11-18 12:00:00 +07:00
  private val wednesdayNoon = utc("2026-11-18T05:00:00.000Z")

  private fun utc(iso: String): Long = requireNotNull(MemoryFormat.parseUtc(iso))

  private fun appt(id: String, utcIso: String, title: String) =
    CaptureEvent(id, utc(utcIso), CaptureSource.CalendarEntry(title))

  private fun row(id: Long, beginIso: String, endIso: String, title: String?, allDay: Boolean = false) =
    CalendarRowInput(id, utc(beginIso), utc(endIso), title, allDay = allDay)

  private fun offer(id: String, title: String, startIso: String, expiresUtcMs: Long = Long.MAX_VALUE) =
    PendingOfferRecord(
      id = id,
      dedupeKey = id,
      title = title,
      detail = "detail",
      startUtcMs = utc(startIso),
      endUtcMs = expiresUtcMs,
      allDay = false,
      origin = ActionOrigin.CHAT_RULE,
      appName = "LINE",
      warning = null,
      createdUtcMs = 0L,
      expiresUtcMs = expiresUtcMs,
    )

  private fun presenter(
    events: List<CaptureEvent> = emptyList(),
    tasks: List<TaskRecord> = emptyList(),
    offers: List<PendingOfferRecord> = emptyList(),
    calendar: List<CalendarRowInput> = emptyList(),
  ) = PlanWeekPresenter(FakeEvents(events), FakeMonthTasks(tasks), FakeMonthOffers(offers), tz) { from, to ->
    calendar.filter { it.beginUtcMs < to && it.endUtcMs > from }
  }

  @Test fun november2026GridHasLeadingOctoberAndTrailingDecemberDays() {
    val state = presenter().loadMonth(wednesdayNoon, monthOffset = 0)

    assertEquals("พฤศจิกายน 2026", state.monthLabel)
    assertEquals(2026, state.year)
    assertEquals(11, state.month)
    assertEquals(0, state.monthOffset)
    assertEquals(42, state.cells.size)

    // Nov 1, 2026 is Sunday -> leading Mon Oct 26 .. Sat Oct 31
    assertEquals("2026-10-26", state.cells.first().day)
    assertEquals("2026-12-06", state.cells.last().day)
    assertEquals((26..31).toList(), state.cells.take(6).map { it.dayOfMonth })
    assertTrue(state.cells.take(6).none { it.isCurrentMonth })
    assertEquals((1..30).toList(), state.cells.filter { it.isCurrentMonth }.map { it.dayOfMonth })
    assertEquals((1..6).toList(), state.cells.takeLast(6).map { it.dayOfMonth })
    assertTrue(state.cells.takeLast(6).none { it.isCurrentMonth })

    val todayCells = state.cells.filter { it.isToday }
    assertEquals(listOf("2026-11-18"), todayCells.map { it.day })
  }

  @Test fun june2026StartsOnMondayWithZeroLeadingDays() {
    val juneMid = utc("2026-06-15T05:00:00.000Z")
    val state = presenter().loadMonth(juneMid, monthOffset = 0)

    assertEquals("มิถุนายน 2026", state.monthLabel)
    assertEquals(35, state.cells.size)
    assertEquals("2026-06-01", state.cells.first().day)
    assertTrue(state.cells.first().isCurrentMonth)
    assertEquals("2026-07-05", state.cells.last().day)
    assertFalse(state.cells.last().isCurrentMonth)
  }

  @Test fun yearBoundaryAndLeapYearMonths() {
    val p = presenter()

    val dec2026 = p.loadMonth(wednesdayNoon, monthOffset = 1)
    assertEquals("ธันวาคม 2026", dec2026.monthLabel)
    assertEquals(35, dec2026.cells.size)
    assertEquals("2026-11-30", dec2026.cells.first().day)
    assertEquals("2027-01-03", dec2026.cells.last().day)
    assertEquals(31, dec2026.cells.count { it.isCurrentMonth })

    val jan2027 = p.loadMonth(wednesdayNoon, monthOffset = 2)
    assertEquals("มกราคม 2027", jan2027.monthLabel)
    assertEquals(35, jan2027.cells.size)
    assertEquals("2026-12-28", jan2027.cells.first().day)
    assertEquals("2027-01-31", jan2027.cells.last().day)
    assertEquals(31, jan2027.cells.count { it.isCurrentMonth })

    val feb2027 = p.loadMonth(utc("2027-02-10T05:00:00.000Z"))
    assertEquals(28, feb2027.cells.count { it.isCurrentMonth })

    val feb2028 = p.loadMonth(utc("2028-02-10T05:00:00.000Z"))
    assertEquals(29, feb2028.cells.count { it.isCurrentMonth })
  }

  @Test fun pastMonthHasNoTodayAndRespectsStoredOnlyCalendarRule() {
    val state = presenter(
      events = listOf(appt("s-oct", "2026-10-15T03:00:00.000Z", "นัดเก่าในบันทึก")),
      calendar = listOf(row(1, "2026-10-15T05:00:00.000Z", "2026-10-15T06:00:00.000Z", "ไม่ควรดึงซ้ำ")),
    ).loadMonth(wednesdayNoon, monthOffset = -1)

    assertEquals("ตุลาคม 2026", state.monthLabel)
    assertTrue(state.cells.none { it.isToday })
    val oct15 = state.cells.single { it.day == "2026-10-15" }
    assertEquals(listOf("นัดเก่าในบันทึก"), oct15.items.map { it.title })
  }

  @Test fun itemsBucketedInLocalTimezoneAndLegendCountsOnlyCurrentMonth() {
    val state = presenter(
      events = listOf(
        appt("oct-end", "2026-10-31T16:59:00.000Z", "ต.ค. 23:59"),     // leading cell 2026-10-31
        appt("nov-start", "2026-10-31T17:00:00.000Z", "พ.ย. 00:00"),   // current month 2026-11-01
      ),
      calendar = listOf(
        row(1, "2026-11-25T02:00:00.000Z", "2026-11-25T03:00:00.000Z", "ประชุมเดือนนี้"),
        row(2, "2026-12-02T02:00:00.000Z", "2026-12-02T03:00:00.000Z", "นัดเดือนหน้า"), // trailing cell 2026-12-02
      ),
      tasks = listOf(
        TaskRecord("t-u", "ด่วนเดือนนี้", TaskRules.dueOfDay("2026-11-19", tz), important = true, createdUtcMs = 1L),
        TaskRecord("t-i", "สำคัญเดือนนี้", TaskRules.dueOfDay("2026-11-28", tz), important = true, createdUtcMs = 2L),
        TaskRecord("t-n", "ปกติเดือนนี้", TaskRules.dueOfDay("2026-11-29", tz), important = false, createdUtcMs = 3L),
        TaskRecord("t-next", "งานเดือนหน้า", TaskRules.dueOfDay("2026-12-03", tz), important = true, createdUtcMs = 4L),
      ),
      offers = listOf(
        offer("o-cur", "เสนอเดือนนี้", "2026-11-20T04:00:00.000Z", expiresUtcMs = wednesdayNoon + 1_000_000L),
        offer("o-next", "เสนอเดือนหน้า", "2026-12-04T04:00:00.000Z", expiresUtcMs = wednesdayNoon + 5_000_000_000L),
      ),
    ).loadMonth(wednesdayNoon, monthOffset = 0)

    assertEquals(listOf("ต.ค. 23:59"), state.cells.single { it.day == "2026-10-31" }.items.map { it.title })
    assertEquals(listOf("พ.ย. 00:00"), state.cells.single { it.day == "2026-11-01" }.items.map { it.title })
    assertEquals(listOf("นัดเดือนหน้า"), state.cells.single { it.day == "2026-12-02" }.items.map { it.title })
    assertEquals(listOf("งานเดือนหน้า"), state.cells.single { it.day == "2026-12-03" }.items.map { it.title })
    assertEquals(listOf("เสนอเดือนหน้า"), state.cells.single { it.day == "2026-12-04" }.items.map { it.title })

    // Legend counts only current-month days (Nov 2026):
    // urgent: t-u (1), important: t-i (1), normal: nov-start + ประชุมเดือนนี้ + t-n (3), offered: o-cur (1)
    assertEquals(
      PlanWeekCounts(urgent = 1, important = 1, normal = 3, offered = 1),
      state.counts,
    )
  }
}
