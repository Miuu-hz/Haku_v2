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
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakePlanTasks(records: List<TaskRecord> = emptyList()) : TaskRepository {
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

private class FakePlanOffers(records: List<PendingOfferRecord> = emptyList()) : PendingOfferRepository {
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

class PlanWeekPresenterTest {
  private val tz = 420 // UTC+7
  // Wednesday 2026-11-18 12:00:00 +07:00 (week Mon 2026-11-16 .. Sun 2026-11-22)
  private val wednesdayNoon = requireNotNull(MemoryFormat.parseUtc("2026-11-18T05:00:00.000Z"))

  private fun utc(iso: String): Long = requireNotNull(MemoryFormat.parseUtc(iso))

  private fun appt(id: String, utcIso: String, title: String) =
    CaptureEvent(id, utc(utcIso), CaptureSource.CalendarEntry(title))

  private fun offer(
    id: String,
    title: String,
    startUtcMs: Long,
    expiresUtcMs: Long = Long.MAX_VALUE,
    allDay: Boolean = false,
  ) = PendingOfferRecord(
    id = id,
    dedupeKey = id,
    title = title,
    detail = "detail",
    startUtcMs = startUtcMs,
    endUtcMs = expiresUtcMs,
    allDay = allDay,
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
  ) = PlanWeekPresenter(FakeEvents(events), FakePlanTasks(tasks), FakePlanOffers(offers), tz) { from, to ->
    calendar.filter { it.beginUtcMs < to && it.endUtcMs > from }
  }

  private fun row(id: Long, beginIso: String, endIso: String, title: String?, allDay: Boolean = false, canceled: Boolean = false) =
    CalendarRowInput(id, utc(beginIso), utc(endIso), title, allDay = allDay, canceled = canceled)

  @Test fun nextWeekShowsThePhoneCalendarThatCaptureHasNotStored() {
    val p = presenter(calendar = listOf(row(1, "2026-11-25T02:00:00.000Z", "2026-11-25T03:00:00.000Z", "ประชุมลูกค้า")))
    assertTrue(p.load(wednesdayNoon, 0).days.all { it.items.isEmpty() })
    val item = p.load(wednesdayNoon, 1).days.single { it.day == "2026-11-25" }.items.single()
    assertEquals("ประชุมลูกค้า" to "09:00", item.title to item.timeText)
  }

  @Test fun anAppointmentBothStoredAndInTheCalendarIsDrawnOnce() {
    val p = presenter(
      events = listOf(appt("s", "2026-11-18T07:00:00.000Z", "หมอฟัน")),
      calendar = listOf(row(1, "2026-11-18T07:00:00.000Z", "2026-11-18T08:00:00.000Z", "หมอฟัน ")),
    )
    assertEquals(listOf("s"), p.load(wednesdayNoon).days.single { it.isToday }.items.map { it.id })
  }

  @Test fun allDayRowsCoverEachOfTheirDaysAndSayAllDay() {
    val p = presenter(calendar = listOf(row(1, "2026-11-20T00:00:00.000Z", "2026-11-22T00:00:00.000Z", "ลาพักร้อน", allDay = true)))
    val week = p.load(wednesdayNoon).days.filter { it.items.isNotEmpty() }
    assertEquals(listOf("2026-11-20", "2026-11-21"), week.map { it.day })
    assertTrue(week.all { it.items.single().timeText == "ทั้งวัน" })
  }

  @Test fun theSameAllDayHolidayFromTwoCalendarsShowsOnce() {
    val p = presenter(
      calendar = listOf(
        row(1, "2026-11-20T00:00:00.000Z", "2026-11-21T00:00:00.000Z", "วันหยุด", allDay = true),
        row(2, "2026-11-20T00:00:00.000Z", "2026-11-21T00:00:00.000Z", "วันหยุด ", allDay = true),
      ),
    )
    assertEquals(1, p.load(wednesdayNoon).days.single { it.day == "2026-11-20" }.items.size)
  }

  @Test fun pastDaysCancelledAndUntitledRowsDoNotComeFromTheCalendar() {
    val p = presenter(
      calendar = listOf(
        row(1, "2026-11-17T02:00:00.000Z", "2026-11-17T03:00:00.000Z", "ลบจากบันทึกแล้ว"),
        row(2, "2026-11-19T02:00:00.000Z", "2026-11-19T03:00:00.000Z", "ยกเลิก", canceled = true),
        row(3, "2026-11-19T02:00:00.000Z", "2026-11-19T03:00:00.000Z", " "),
      ),
    )
    assertTrue(p.load(wednesdayNoon).days.all { it.items.isEmpty() })
  }


  @Test fun weekBoundariesInTz420AndOffsets() {
    val events = listOf(
      appt("prev-sun", "2026-11-15T16:59:00.000Z", "อาทิตย์ก่อน 23:59"),
      appt("mon-start", "2026-11-15T17:00:00.000Z", "จันทร์ 00:00"),
      appt("sun-end", "2026-11-22T16:59:00.000Z", "อาทิตย์ 23:59"),
      appt("next-mon", "2026-11-22T17:00:00.000Z", "จันทร์หน้า 00:00"),
    )
    val p = presenter(events = events)

    val current = p.load(wednesdayNoon, weekOffset = 0)
    assertEquals("16–22 พ.ย.", current.rangeLabel)
    assertEquals(0, current.weekOffset)
    assertEquals(listOf("จันทร์ 00:00"), current.days.first().items.map { it.title })
    assertEquals(listOf("อาทิตย์ 23:59"), current.days.last().items.map { it.title })
    assertEquals(2, current.days.sumOf { it.items.size })

    val prev = p.load(wednesdayNoon, weekOffset = -1)
    assertEquals("9–15 พ.ย.", prev.rangeLabel)
    assertEquals(listOf("อาทิตย์ก่อน 23:59"), prev.days.last().items.map { it.title })

    val next = p.load(wednesdayNoon, weekOffset = 1)
    assertEquals("23–29 พ.ย.", next.rangeLabel)
    assertEquals(listOf("จันทร์หน้า 00:00"), next.days.first().items.map { it.title })

    val crossMonth = p.load(wednesdayNoon, weekOffset = 2)
    assertEquals("30 พ.ย. – 6 ธ.ค.", crossMonth.rangeLabel)
  }

  @Test fun emptyWeekHasSevenDaysZeroCountsAndTodayOnlyWhenOffsetZero() {
    val p = presenter()
    val state = p.load(wednesdayNoon)

    assertEquals(7, state.days.size)
    assertEquals(listOf("จ", "อ", "พ", "พฤ", "ศ", "ส", "อา"), state.days.map { it.weekday })
    assertEquals(listOf(16, 17, 18, 19, 20, 21, 22), state.days.map { it.dayOfMonth })
    assertEquals(listOf(false, false, true, false, false, false, false), state.days.map { it.isToday })
    assertTrue(state.days.all { it.items.isEmpty() })
    assertEquals(PlanWeekCounts(), state.counts)

    val nextWeek = p.load(wednesdayNoon, weekOffset = 1)
    assertTrue(nextWeek.days.none { it.isToday })
  }

  @Test fun taskDueSunday2359AppearsOnSunday() {
    val sundayDue = TaskRules.dueOfDay("2026-11-22", tz)
    val state = presenter(
      tasks = listOf(TaskRecord("t-sun", "ส่งรายงาน", sundayDue, important = true, createdUtcMs = 1L)),
    ).load(wednesdayNoon)

    val sundayItems = state.days.last().items
    assertEquals(1, sundayItems.size)
    val item = sundayItems.first()
    assertEquals(PlanItemKind.TASK, item.kind)
    assertEquals("ส่งรายงาน", item.title)
    assertNull(item.timeText)
    assertEquals(PlanItemTone.IMPORTANT, item.tone)
    assertFalse(item.isOverdue)
  }

  @Test fun doneTaskIsNotShown() {
    val wedDue = TaskRules.dueOfDay("2026-11-18", tz)
    val state = presenter(
      tasks = listOf(
        TaskRecord("t-done", "ทำแล้ว", wedDue, important = true, createdUtcMs = 1L, doneUtcMs = wednesdayNoon - 1000L),
      ),
    ).load(wednesdayNoon)

    assertTrue(state.days.all { it.items.isEmpty() })
  }

  @Test fun expiredOfferHiddenAndActiveOfferShownAsOffered() {
    val state = presenter(
      offers = listOf(
        offer("exp-eq", "หมดพอดี", utc("2026-11-18T02:00:00.000Z"), expiresUtcMs = wednesdayNoon),
        offer("exp-old", "หมดแล้ว", utc("2026-11-18T01:00:00.000Z"), expiresUtcMs = wednesdayNoon - 1000L),
        offer("active-timed", "นัดคุย", utc("2026-11-19T03:00:00.000Z"), expiresUtcMs = wednesdayNoon + 100_000L),
        offer("active-allday", "สัมมนา", utc("2026-11-20T00:00:00.000Z"), expiresUtcMs = wednesdayNoon + 200_000L, allDay = true),
      ),
    ).load(wednesdayNoon)

    val thuItems = state.days[3].items
    assertEquals(1, thuItems.size)
    assertEquals(PlanItemKind.OFFER, thuItems[0].kind)
    assertEquals(PlanItemTone.OFFERED, thuItems[0].tone)
    assertEquals("10:00", thuItems[0].timeText)

    val friItems = state.days[4].items
    assertEquals(1, friItems.size)
    assertEquals("ทั้งวัน", friItems[0].timeText)
  }

  @Test fun twoAppointmentsSameDayAppearInStartTimeOrderWithLocalHhMm() {
    val state = presenter(
      events = listOf(
        appt("a2", "2026-11-19T07:30:00.000Z", "ประชุมบ่าย"),
        appt("a1", "2026-11-19T02:00:00.000Z", "ประชุมเช้า"),
      ),
    ).load(wednesdayNoon)

    val thuItems = state.days[3].items
    assertEquals(listOf("ประชุมเช้า", "ประชุมบ่าย"), thuItems.map { it.title })
    assertEquals(listOf("09:00", "14:30"), thuItems.map { it.timeText })
    assertTrue(thuItems.all { it.kind == PlanItemKind.APPOINTMENT && it.tone == PlanItemTone.NORMAL })
  }

  @Test fun countsMatchUrgentImportantNormalAndOffered() {
    val state = presenter(
      events = listOf(appt("a1", "2026-11-19T03:00:00.000Z", "พบหมอ")),
      tasks = listOf(
        TaskRecord("t-iu", "สำคัญเร่งด่วน", TaskRules.dueOfDay("2026-11-18", tz), important = true, createdUtcMs = 1L),
        TaskRecord("t-u", "เร่งด่วน", TaskRules.dueOfDay("2026-11-19", tz), important = false, createdUtcMs = 2L),
        TaskRecord("t-i", "สำคัญ", TaskRules.dueOfDay("2026-11-22", tz), important = true, createdUtcMs = 3L),
        TaskRecord("t-s", "ทั่วไป", TaskRules.dueOfDay("2026-11-22", tz), important = false, createdUtcMs = 4L),
        TaskRecord("t-nodue", "ไม่มีกำหนด", null, important = true, createdUtcMs = 5L),
      ),
      offers = listOf(
        offer("o1", "รอยืนยัน", utc("2026-11-20T04:00:00.000Z"), expiresUtcMs = wednesdayNoon + 100_000L),
      ),
    ).load(wednesdayNoon)

    assertEquals(
      PlanWeekCounts(urgent = 2, important = 1, normal = 2, offered = 6),
      state.counts,
    )
  }

  @Test fun pastDayTasksOrderByCreatedUtcMsWithOverdueTrue() {
    val mondayDue = TaskRules.dueOfDay("2026-11-16", tz) // before wednesdayNoon
    val state = presenter(
      tasks = listOf(
        TaskRecord("t-second", "งานสร้างทีหลัง", mondayDue, important = false, createdUtcMs = 200L),
        TaskRecord("t-first", "งานสร้างก่อน", mondayDue, important = true, createdUtcMs = 100L),
      ),
    ).load(wednesdayNoon)

    val mondayItems = state.days.first().items
    assertEquals(listOf("t-first", "t-second"), mondayItems.map { it.id })
    assertTrue(mondayItems.all { it.isOverdue })
  }

  @Test fun isImportantTrueForImportantUrgentAndFalseForUrgent() {
    val state = presenter(
      tasks = listOf(
        TaskRecord("t-iu", "สำคัญเร่งด่วน", TaskRules.dueOfDay("2026-11-18", tz), important = true, createdUtcMs = 1L),
        TaskRecord("t-u", "เร่งด่วน", TaskRules.dueOfDay("2026-11-19", tz), important = false, createdUtcMs = 2L),
      ),
    ).load(wednesdayNoon)

    val wedItem = state.days[2].items.single { it.kind == PlanItemKind.TASK }
    assertEquals(PlanItemTone.URGENT, wedItem.tone)
    assertTrue(wedItem.isImportant)

    val thuItem = state.days[3].items.single { it.kind == PlanItemKind.TASK }
    assertEquals(PlanItemTone.URGENT, thuItem.tone)
    assertFalse(thuItem.isImportant)
  }

  @Test fun mondayStartWhenNowIsMondayAndWhenNowIsSunday() {
    val p = presenter()
    val monStart = p.load(utc("2026-11-15T17:00:00.000Z")) // Mon 2026-11-16 00:00 +07
    val sunEnd = p.load(utc("2026-11-22T16:59:00.000Z"))   // Sun 2026-11-22 23:59 +07

    assertEquals("16–22 พ.ย.", monStart.rangeLabel)
    assertEquals("16–22 พ.ย.", sunEnd.rangeLabel)
    assertEquals(listOf("2026-11-16", "2026-11-17", "2026-11-18", "2026-11-19", "2026-11-20", "2026-11-21", "2026-11-22"), monStart.days.map { it.day })
    assertEquals(monStart.days.map { it.day }, sunEnd.days.map { it.day })
  }

  @Test fun weekAcrossYearAndLeapYearBoundaries() {
    val p = presenter()

    val dec2026 = p.load(utc("2026-12-30T05:00:00.000Z"))
    assertEquals("28 ธ.ค. – 3 ม.ค.", dec2026.rangeLabel)
    assertEquals(listOf("2026-12-28", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02", "2027-01-03"), dec2026.days.map { it.day })

    val dec2025 = p.load(utc("2025-12-31T05:00:00.000Z"))
    assertEquals("29 ธ.ค. – 4 ม.ค.", dec2025.rangeLabel)

    val leap2028 = p.load(utc("2028-02-29T05:00:00.000Z"))
    assertEquals("28 ก.พ. – 5 มี.ค.", leap2028.rangeLabel)
    assertEquals(listOf("2028-02-28", "2028-02-29", "2028-03-01", "2028-03-02", "2028-03-03", "2028-03-04", "2028-03-05"), leap2028.days.map { it.day })
  }

  @Test fun timedItemsComputeMinuteBoundsAndUntimedRemainNull() {
    val p = presenter(
      events = listOf(
        appt("stored-no-end", "2026-11-18T02:00:00.000Z", "เช้า"), // 09:00 +07, no live match -> 60m
        appt("stored-enriched", "2026-11-18T07:00:00.000Z", "บ่าย"), // 14:00 +07, enriched by live row -> 105m
      ),
      calendar = listOf(
        row(1, "2026-11-18T07:00:00.000Z", "2026-11-18T08:45:00.000Z", "บ่าย"),
        row(2, "2026-11-19T16:30:00.000Z", "2026-11-19T18:00:00.000Z", "ดึกข้ามคืน"), // 23:30..01:00 -> clamped to 1440
        row(3, "2026-11-20T00:00:00.000Z", "2026-11-21T00:00:00.000Z", "ทั้งวัน", allDay = true),
      ),
      tasks = listOf(
        TaskRecord("t1", "งานไม่มีเวลา", TaskRules.dueOfDay("2026-11-20", tz), important = true, createdUtcMs = 1L),
      ),
      offers = listOf(
        offer("o-timed", "ข้อเสนอมีเวลา", utc("2026-11-21T03:00:00.000Z"), expiresUtcMs = Long.MAX_VALUE),
        offer("o-allday", "ข้อเสนอทั้งวัน", utc("2026-11-22T00:00:00.000Z"), expiresUtcMs = Long.MAX_VALUE, allDay = true),
      ),
    )

    val state = p.load(wednesdayNoon)

    val wedItems = state.days[2].items.filter { it.kind == PlanItemKind.APPOINTMENT }
    assertEquals(listOf("stored-no-end", "stored-enriched"), wedItems.map { it.id })
    assertEquals(540 to 600, wedItems[0].startMinuteOfDay to wedItems[0].endMinuteOfDay)
    assertEquals(840 to 945, wedItems[1].startMinuteOfDay to wedItems[1].endMinuteOfDay)

    val thuItem = state.days[3].items.single()
    assertEquals(1410 to 1440, thuItem.startMinuteOfDay to thuItem.endMinuteOfDay)

    val friItems = state.days[4].items
    assertTrue(friItems.all { it.startMinuteOfDay == null && it.endMinuteOfDay == null })

    val satOffer = state.days[5].items.single()
    assertEquals(600 to 660, satOffer.startMinuteOfDay to satOffer.endMinuteOfDay)

    val sunOffer = state.days[6].items.single()
    assertNull(sunOffer.startMinuteOfDay)
    assertNull(sunOffer.endMinuteOfDay)
  }

  @Test fun negativeTimezoneBucketsIntoCorrectLocalDayAndMinutes() {
    val utcMinus5 = -300
    val p = PlanWeekPresenter(
      FakeEvents(listOf(appt("e1", "2026-11-19T02:00:00.000Z", "ค่ำ"))), // 2026-11-18 21:00 UTC-5
      FakePlanTasks(),
      FakePlanOffers(),
      utcMinus5,
    )
    val state = p.load(utc("2026-11-18T17:00:00.000Z")) // 2026-11-18 12:00 UTC-5
    val wedItem = state.days[2].items.single()
    assertEquals("2026-11-18", state.days[2].day)
    assertEquals("21:00", wedItem.timeText)
    assertEquals(1260 to 1320, wedItem.startMinuteOfDay to wedItem.endMinuteOfDay)
  }

  @Test fun weekAndMonthOffsetForDayCalculations() {
    assertEquals(0, PlanWeekPresenter.weekOffsetForDay(wednesdayNoon, tz, "2026-11-16"))
    assertEquals(0, PlanWeekPresenter.weekOffsetForDay(wednesdayNoon, tz, "2026-11-22"))
    assertEquals(-1, PlanWeekPresenter.weekOffsetForDay(wednesdayNoon, tz, "2026-11-15"))
    assertEquals(1, PlanWeekPresenter.weekOffsetForDay(wednesdayNoon, tz, "2026-11-23"))
    assertEquals(6, PlanWeekPresenter.weekOffsetForDay(wednesdayNoon, tz, "2027-01-01"))

    assertEquals(0, PlanWeekPresenter.monthOffsetForDay(wednesdayNoon, tz, "2026-11-01"))
    assertEquals(-1, PlanWeekPresenter.monthOffsetForDay(wednesdayNoon, tz, "2026-10-31"))
    assertEquals(1, PlanWeekPresenter.monthOffsetForDay(wednesdayNoon, tz, "2026-12-01"))
    assertEquals(2, PlanWeekPresenter.monthOffsetForDay(wednesdayNoon, tz, "2027-01-15"))
  }
}
