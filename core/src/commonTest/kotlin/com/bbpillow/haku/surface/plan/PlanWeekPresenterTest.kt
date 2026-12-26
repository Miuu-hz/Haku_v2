package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.goal.GoalRecord
import com.bbpillow.haku.goal.GoalRepository
import com.bbpillow.haku.goal.HabitDayRecord
import com.bbpillow.haku.goal.HabitPlan
import com.bbpillow.haku.goal.GoalStepRecord
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HitSource
import com.bbpillow.haku.goal.LifeAreaRecord
import com.bbpillow.haku.goal.MinimumHitRecord
import com.bbpillow.haku.goal.MinimumRecord
import com.bbpillow.haku.goal.WeeklyReviewRecord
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

private class FakePlanGoals(
  areas: List<LifeAreaRecord> = emptyList(),
  minimums: List<MinimumRecord> = emptyList(),
  hits: List<MinimumHitRecord> = emptyList(),
) : GoalRepository {
  private val goalRows = mutableListOf<GoalRecord>()
  private val stepRows = mutableListOf<GoalStepRecord>()
  private val areaRows = areas.toMutableList()
  private val minimumRows = minimums.toMutableList()
  private val hitRows = hits.toMutableList()
  private val reviewRows = mutableListOf<WeeklyReviewRecord>()
  private val dayRows = mutableListOf<HabitDayRecord>()

  override fun goals(): List<GoalRecord> = goalRows.toList()
  override fun putGoal(record: GoalRecord) { goalRows.removeAll { it.id == record.id }; goalRows.add(record) }
  override fun deleteGoal(id: String) { goalRows.removeAll { it.id == id }; stepRows.removeAll { it.goalId == id } }
  override fun steps(goalId: String): List<GoalStepRecord> = stepRows.filter { it.goalId == goalId }
  override fun putStep(record: GoalStepRecord) { stepRows.removeAll { it.id == record.id }; stepRows.add(record) }
  override fun deleteStep(id: String) { stepRows.removeAll { it.id == id } }
  override fun areas(): List<LifeAreaRecord> = areaRows.toList()
  override fun putArea(record: LifeAreaRecord) { areaRows.removeAll { it.id == record.id }; areaRows.add(record) }
  override fun deleteArea(id: String) {
    val minIds = minimumRows.filter { it.areaId == id }.map { it.id }.toSet()
    areaRows.removeAll { it.id == id }
    minimumRows.removeAll { it.areaId == id }
    hitRows.removeAll { it.minimumId in minIds }
  }
  override fun minimums(areaId: String): List<MinimumRecord> = minimumRows.filter { it.areaId == areaId }
  override fun allMinimums(): List<MinimumRecord> = minimumRows.toList()
  override fun putMinimum(record: MinimumRecord) { minimumRows.removeAll { it.id == record.id }; minimumRows.add(record) }
  override fun deleteMinimum(id: String) { minimumRows.removeAll { it.id == id }; hitRows.removeAll { it.minimumId == id } }
  override fun hits(minimumId: String): List<MinimumHitRecord> = hitRows.filter { it.minimumId == minimumId }
  override fun putHit(record: MinimumHitRecord) {
    hitRows.removeAll { it.minimumId == record.minimumId && it.day == record.day }
    hitRows.add(record)
  }
  override fun deleteHit(minimumId: String, day: String) { hitRows.removeAll { it.minimumId == minimumId && it.day == day } }
  override fun habitDays(minimumId: String): List<HabitDayRecord> = dayRows.filter { it.minimumId == minimumId }
  override fun putHabitDay(record: HabitDayRecord) {
    dayRows.removeAll { it.minimumId == record.minimumId && it.day == record.day }
    dayRows.add(record)
  }
  override fun weekHitCount(minimumId: String, dayInWeek: String): Int = 0
  override fun reviews(): List<WeeklyReviewRecord> = reviewRows.toList()
  override fun putReview(record: WeeklyReviewRecord) { reviewRows.removeAll { it.weekKey == record.weekKey }; reviewRows.add(record) }
  override fun deleteReview(weekKey: String) { reviewRows.removeAll { it.weekKey == weekKey } }
  override fun clear() {
    goalRows.clear(); stepRows.clear(); areaRows.clear()
    minimumRows.clear(); hitRows.clear(); reviewRows.clear()
  }
}

private class FakeAppointmentImportance : AppointmentImportanceRepository {
  private val rows = linkedMapOf<String, AppointmentImportance>()
  var allCalls = 0
  override fun set(eventKey: String, importance: AppointmentImportance) {
    if (importance == AppointmentImportance.NORMAL) rows.remove(eventKey) else rows[eventKey] = importance
  }
  override fun get(eventKey: String): AppointmentImportance? = rows[eventKey]
  override fun all(): Map<String, AppointmentImportance> {
    allCalls++
    return rows.toMap()
  }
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
    goals: GoalRepository? = null,
    importance: AppointmentImportanceRepository? = null,
  ) = PlanWeekPresenter(FakeEvents(events), FakePlanTasks(tasks), FakePlanOffers(offers), tz, goals = goals, importance = importance) { from, to ->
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

  @Test fun timeHabitPlacedAtStartFor30MinAndRespectsStartedDay() {
    val goals = FakePlanGoals(
      areas = listOf(LifeAreaRecord("a1", "ออกกำลังกาย")),
      minimums = listOf(
        MinimumRecord(
          id = "m1",
          areaId = "a1",
          rule = "ยืดเส้น",
          perWeek = 3,
          anchor = "ปิดร้าน",
          cue = HabitCue.TIME,
          cueValue = "18:30",
          startedDay = "2026-11-18",
        ),
      ),
      hits = listOf(MinimumHitRecord("m1", "2026-11-18", HitSource.USER)),
    )
    val state = presenter(goals = goals).load(wednesdayNoon)

    assertTrue(state.days[0].items.none { it.kind == PlanItemKind.HABIT })
    assertTrue(state.days[1].items.none { it.kind == PlanItemKind.HABIT })

    val wedHabit = state.days[2].items.single { it.kind == PlanItemKind.HABIT }
    assertEquals("m1", wedHabit.habitId)
    assertTrue(wedHabit.habitDone)
    assertEquals("18:30", wedHabit.timeText)
    assertEquals(1110 to 1140, wedHabit.startMinuteOfDay to wedHabit.endMinuteOfDay)
    assertFalse(wedHabit.allDay)
    assertEquals("ออกกำลังกาย · หลังปิดร้าน · วันที่ 1 จาก 21", wedHabit.habitSub)
    assertEquals("ติดกัน 1 วัน", wedHabit.habitStreakText)

    val thuHabit = state.days[3].items.single { it.kind == PlanItemKind.HABIT }
    assertFalse(thuHabit.habitDone)
    assertEquals("ออกกำลังกาย · หลังปิดร้าน · ทำทุกวัน", thuHabit.habitSub)
    assertEquals(1110 to 1140, thuHabit.startMinuteOfDay to thuHabit.endMinuteOfDay)

    (1..21).forEach { goals.putHit(MinimumHitRecord("m1", "2026-10-${it.toString().padStart(2, '0')}", HitSource.USER)) }
    goals.putHabitDay(HabitDayRecord("m1", "2026-11-19", minute = 7 * 60, plan = HabitPlan.REST))
    val resting = presenter(goals = goals).load(wednesdayNoon).days[3].items.single { it.kind == PlanItemKind.HABIT }
    assertEquals("พัก · ออกกำลังกาย · หลังปิดร้าน · ทำทุกวัน", resting.habitSub)
    assertEquals("07:00", resting.timeText)
  }

  @Test fun afterAppointmentHabitFollowsLastTimedAppointmentOrAllDayStrip() {
    val goals = FakePlanGoals(
      areas = listOf(LifeAreaRecord("a1", "สุขภาพ")),
      minimums = listOf(
        MinimumRecord(
          id = "m-after",
          areaId = "a1",
          rule = "เดินเล่น",
          perWeek = 7,
          cue = HabitCue.AFTER_APPOINTMENT,
          startedDay = "2026-11-18",
        ),
      ),
    )
    val state = presenter(
      calendar = listOf(
        row(1, "2026-11-18T02:00:00.000Z", "2026-11-18T03:00:00.000Z", "เช้า"), // 09:00-10:00
        row(2, "2026-11-18T08:00:00.000Z", "2026-11-18T09:30:00.000Z", "เย็น"), // 15:00-16:30
        row(3, "2026-11-19T00:00:00.000Z", "2026-11-20T00:00:00.000Z", "วันหยุด", allDay = true),
      ),
      goals = goals,
    ).load(wednesdayNoon)

    val wedHabit = state.days[2].items.single { it.kind == PlanItemKind.HABIT }
    assertEquals(990 to 1020, wedHabit.startMinuteOfDay to wedHabit.endMinuteOfDay)
    assertEquals("หลังนัดสุดท้าย", wedHabit.timeText)
    assertFalse(wedHabit.allDay)

    val thuHabit = state.days[3].items.single { it.kind == PlanItemKind.HABIT }
    assertNull(thuHabit.startMinuteOfDay)
    assertNull(thuHabit.endMinuteOfDay)
    assertEquals("ทั้งวัน", thuHabit.timeText)
    assertTrue(thuHabit.allDay)
  }

  @Test fun placeUnlockAndUnparsableTimeHabitsGoToAllDayStrip() {
    val goals = FakePlanGoals(
      areas = listOf(LifeAreaRecord("a1", "ใจ")),
      minimums = listOf(
        MinimumRecord("m-place", "a1", "หายใจลึกๆ", perWeek = 7, cue = HabitCue.PLACE, cueValue = "บ้าน", startedDay = "2026-11-18"),
        MinimumRecord("m-unlock", "a1", "ดื่มน้ำ", perWeek = 7, cue = HabitCue.UNLOCK, startedDay = "2026-11-18"),
        MinimumRecord("m-badtime", "a1", "อ่านหนังสือ", perWeek = 7, cue = HabitCue.TIME, cueValue = "99:99", startedDay = "2026-11-18"),
      ),
    )
    val wedHabits = presenter(goals = goals).load(wednesdayNoon).days[2].items.filter { it.kind == PlanItemKind.HABIT }
    assertEquals(3, wedHabits.size)
    assertTrue(wedHabits.all { it.allDay && it.startMinuteOfDay == null && it.endMinuteOfDay == null && it.timeText == "ทั้งวัน" })
  }

  @Test fun weekCompleteHabitHiddenOnOtherDaysAndShownWhenDoneWithStreakText() {
    val goals = FakePlanGoals(
      areas = listOf(LifeAreaRecord("a1", "ครอบครัว")),
      minimums = listOf(
        MinimumRecord("m-week", "a1", "กินข้าวด้วยกัน", perWeek = 2, cue = HabitCue.PLACE, cueValue = "บ้าน", startedDay = "2026-11-01"),
        MinimumRecord("m-daily", "a1", "จดสั้นๆ", perWeek = 7, cue = HabitCue.UNLOCK, startedDay = "2026-11-16"),
      ),
      hits = listOf(
        MinimumHitRecord("m-week", "2026-11-09", HitSource.USER),
        MinimumHitRecord("m-week", "2026-11-10", HitSource.USER),
        MinimumHitRecord("m-week", "2026-11-16", HitSource.USER),
        MinimumHitRecord("m-week", "2026-11-18", HitSource.USER),
        MinimumHitRecord("m-daily", "2026-11-17", HitSource.USER),
        MinimumHitRecord("m-daily", "2026-11-18", HitSource.USER),
      ),
    )
    val state = presenter(goals = goals).load(wednesdayNoon)

    val wedWeek = state.days[2].items.single { it.habitId == "m-week" }
    assertTrue(wedWeek.habitDone)
    assertEquals("ครบ 2 สัปดาห์", wedWeek.habitStreakText)

    val wedDaily = state.days[2].items.single { it.habitId == "m-daily" }
    assertTrue(wedDaily.habitDone)
    assertEquals("ติดกัน 2 วัน", wedDaily.habitStreakText)

    // Thursday: m-week already reached 2/2 this week and is not done on Thursday -> hidden
    assertTrue(state.days[3].items.none { it.habitId == "m-week" })
    assertEquals(1, state.days[3].items.count { it.habitId == "m-daily" })
  }

  @Test fun pastDaysShowOnlyDoneHabitsExceptYesterdayOfADailyOne() {
    val goals = FakePlanGoals(
      areas = listOf(LifeAreaRecord("a1", "สุขภาพ")),
      minimums = listOf(
        MinimumRecord("m-done", "a1", "เดิน", perWeek = 7, cue = HabitCue.UNLOCK, startedDay = "2026-11-16"),
        MinimumRecord("m-miss", "a1", "ยืด", perWeek = 7, cue = HabitCue.UNLOCK, startedDay = "2026-11-16"),
      ),
      hits = listOf(MinimumHitRecord("m-done", "2026-11-17", HitSource.USER)),
    )
    val state = presenter(goals = goals).load(wednesdayNoon)

    val monHabits = state.days[0].items.filter { it.kind == PlanItemKind.HABIT }
    assertTrue(monHabits.isEmpty())

    val tueHabits = state.days[1].items.filter { it.kind == PlanItemKind.HABIT }
    assertEquals(listOf("m-done"), tueHabits.filter { it.habitDone }.map { it.habitId })
    assertEquals(listOf("m-miss"), tueHabits.filter { !it.habitDone }.map { it.habitId }, "a forgotten tick can still be put in")

    (1..21).forEach { goals.putHit(MinimumHitRecord("m-miss", "2026-10-${it.toString().padStart(2, '0')}", HitSource.USER)) }
    goals.putHabitDay(HabitDayRecord("m-miss", "2026-11-17", plan = HabitPlan.REST))
    assertTrue(presenter(goals = goals).load(wednesdayNoon).days[1].items.none { it.habitId == "m-miss" }, "a rested yesterday is not a forgotten tick")
  }

  @Test fun habitsExcludedFromBusyTimeCountsAndMonthViewAndNullGoalsShowsNone() {
    val goals = FakePlanGoals(
      areas = listOf(LifeAreaRecord("a1", "งาน")),
      minimums = listOf(
        MinimumRecord("m1", "a1", "ทบทวน", perWeek = 7, cue = HabitCue.TIME, cueValue = "09:00", startedDay = "2026-11-18"),
        MinimumRecord("m2", "a1", "หายใจ", perWeek = 7, cue = HabitCue.UNLOCK, startedDay = "2026-11-18"),
      ),
    )
    val tasks = listOf(
      TaskRecord("t1", "ทำงานสำคัญ", TaskRules.dueOfDay("2026-11-22", tz), important = true, createdUtcMs = 1L),
    )
    val withGoals = presenter(tasks = tasks, goals = goals)
    val withoutGoals = presenter(tasks = tasks, goals = null)

    val weekWith = withGoals.load(wednesdayNoon)
    val weekWithout = withoutGoals.load(wednesdayNoon)

    assertEquals(weekWithout.counts, weekWith.counts)
    assertTrue(weekWithout.days.all { day -> day.items.none { it.kind == PlanItemKind.HABIT } })
    assertTrue(weekWith.days[2].items.any { it.habitId == "m1" && it.startMinuteOfDay == 540 })

    // Suggestions remain identical because habits are not fed into FreeSlotFinder busy time.
    val sugWith = weekWith.days.map { d -> d.day to d.items.filter { it.kind == PlanItemKind.SUGGESTION }.map { it.startMinuteOfDay to it.endMinuteOfDay } }
    val sugWithout = weekWithout.days.map { d -> d.day to d.items.filter { it.kind == PlanItemKind.SUGGESTION }.map { it.startMinuteOfDay to it.endMinuteOfDay } }
    assertEquals(sugWithout, sugWith)

    // Month view excludes habit items completely.
    val month = withGoals.loadMonth(wednesdayNoon)
    assertTrue(month.cells.all { cell -> cell.items.none { it.kind == PlanItemKind.HABIT } })
  }

  @Test fun appointmentImportanceMapsOntoFutureAllDayAndPastMatchedAppointmentsWithCountsAndOneLookup() {
    val store = FakeAppointmentImportance()
    val p = presenter(
      events = listOf(
        appt("past-matched", "2026-11-17T02:00:00.000Z", "นัดเก่าที่ตรงปฏิทิน"),
        appt("past-unmatched", "2026-11-17T05:00:00.000Z", "นัดเก่าไม่มีในเครื่อง"),
      ),
      calendar = listOf(
        row(10, "2026-11-17T02:00:00.000Z", "2026-11-17T03:00:00.000Z", "นัดเก่าที่ตรงปฏิทิน"),
        row(20, "2026-11-18T07:00:00.000Z", "2026-11-18T08:00:00.000Z", "ประชุมวันนี้"),
        row(30, "2026-11-20T00:00:00.000Z", "2026-11-21T00:00:00.000Z", "วันสำคัญทั้งวัน", allDay = true),
        row(40, "2026-11-21T03:00:00.000Z", "2026-11-21T04:00:00.000Z", "นัดปกติ"),
      ),
      importance = store,
    )

    assertTrue(p.setAppointmentImportance(10L, AppointmentImportance.URGENT))
    assertTrue(p.setAppointmentImportance(20L, AppointmentImportance.IMPORTANT))
    assertTrue(p.setAppointmentImportance(30L, AppointmentImportance.URGENT))

    val week = p.load(wednesdayNoon)
    assertEquals(1, store.allCalls)

    val tueItems = week.days.single { it.day == "2026-11-17" }.items
    val pastMatched = tueItems.single { it.id == "past-matched" }
    val pastUnmatched = tueItems.single { it.id == "past-unmatched" }
    assertEquals(10L, pastMatched.eventId)
    assertEquals(PlanItemTone.URGENT, pastMatched.tone)
    assertNull(pastUnmatched.eventId)
    assertEquals(PlanItemTone.NORMAL, pastUnmatched.tone)

    val wedItem = week.days.single { it.day == "2026-11-18" }.items.single()
    assertEquals(PlanItemTone.IMPORTANT, wedItem.tone)

    val friItem = week.days.single { it.day == "2026-11-20" }.items.single()
    assertEquals(PlanItemTone.URGENT, friItem.tone)

    val satItem = week.days.single { it.day == "2026-11-21" }.items.single()
    assertEquals(PlanItemTone.NORMAL, satItem.tone)

    assertEquals(PlanWeekCounts(urgent = 2, important = 1, normal = 2, offered = 0), week.counts)

    val month = p.loadMonth(wednesdayNoon)
    assertEquals(2, store.allCalls)
    assertEquals(PlanItemTone.URGENT, month.cells.single { it.day == "2026-11-17" }.items.single { it.id == "past-matched" }.tone)
    assertEquals(PlanItemTone.NORMAL, month.cells.single { it.day == "2026-11-17" }.items.single { it.id == "past-unmatched" }.tone)
    assertEquals(PlanItemTone.IMPORTANT, month.cells.single { it.day == "2026-11-18" }.items.single().tone)
    assertEquals(PlanItemTone.URGENT, month.cells.single { it.day == "2026-11-20" }.items.single().tone)
    assertEquals(PlanWeekCounts(urgent = 2, important = 1, normal = 2, offered = 0), month.counts)
  }

  @Test fun repeatingOccurrencesShareImportanceAndNormalRevertsAll() {
    val store = FakeAppointmentImportance()
    val p = presenter(
      calendar = listOf(
        row(77L, "2026-11-18T02:00:00.000Z", "2026-11-18T03:00:00.000Z", "standup"),
        row(77L, "2026-11-19T02:00:00.000Z", "2026-11-19T03:00:00.000Z", "standup"),
        row(77L, "2026-11-25T02:00:00.000Z", "2026-11-25T03:00:00.000Z", "standup"),
      ),
      importance = store,
    )

    p.setAppointmentImportance(77L, AppointmentImportance.IMPORTANT)

    val week0 = p.load(wednesdayNoon, weekOffset = 0)
    assertEquals(PlanItemTone.IMPORTANT, week0.days.single { it.day == "2026-11-18" }.items.single().tone)
    assertEquals(PlanItemTone.IMPORTANT, week0.days.single { it.day == "2026-11-19" }.items.single().tone)
    assertEquals(PlanWeekCounts(important = 2), week0.counts)

    val week1 = p.load(wednesdayNoon, weekOffset = 1)
    assertEquals(PlanItemTone.IMPORTANT, week1.days.single { it.day == "2026-11-25" }.items.single().tone)
    assertEquals(PlanWeekCounts(important = 1), week1.counts)

    // Reverting to NORMAL removes the stored entry and resets every occurrence
    p.setAppointmentImportance(77L, AppointmentImportance.NORMAL)
    assertNull(store.get("77"))

    val reverted0 = p.load(wednesdayNoon, weekOffset = 0)
    assertEquals(PlanItemTone.NORMAL, reverted0.days.single { it.day == "2026-11-18" }.items.single().tone)
    assertEquals(PlanItemTone.NORMAL, reverted0.days.single { it.day == "2026-11-19" }.items.single().tone)
    assertEquals(PlanWeekCounts(normal = 2), reverted0.counts)
  }
}
