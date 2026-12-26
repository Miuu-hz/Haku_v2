package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.goal.HabitPlan
import com.bbpillow.haku.goal.StreakUnit
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.thinking.intent.IntentScope
import com.bbpillow.haku.thinking.intent.Intention
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TomorrowPrepSelectorTest {
  private val tz = 7 * 60
  private fun utc(iso: String) = requireNotNull(MemoryFormat.parseUtc(iso))
  private fun bangkokUtc(day: String, hhmm: String) =
    requireNotNull(MemoryFormat.parseUtc("${day}T$hhmm:00.000Z")) - tz * 60_000L

  private fun task(
    id: String,
    title: String,
    dueDay: String? = null,
    dueUtcMs: Long? = dueDay?.let { TaskRules.dueOfDay(it, tz) },
    important: Boolean = false,
    createdOffsetMs: Long = 0L,
    status: TaskStatus = TaskStatus.NOT_STARTED,
    assigneeName: String? = null,
    sentUtcMs: Long? = null,
    doneUtcMs: Long? = null,
  ) = TaskRecord(
    id = id,
    title = title,
    dueUtcMs = dueUtcMs,
    important = important,
    createdUtcMs = 1_700_000_000_000L + createdOffsetMs,
    doneUtcMs = doneUtcMs,
    status = status,
    assigneeName = assigneeName,
    sentUtcMs = sentUtcMs,
  )

  private fun cue(
    id: String,
    summary: String,
    dueDay: String? = null,
    capturedUtcMs: Long = 1_700_000_000_000L,
    expiresUtcMs: Long = Long.MAX_VALUE,
  ) = NotificationCueRecord(
    id = id,
    packageName = "jp.naver.line.android",
    appName = "LINE",
    senderLabel = "พี่เอ",
    actionSummary = summary,
    dueDay = dueDay,
    capturedUtcMs = capturedUtcMs,
    expiresUtcMs = expiresUtcMs,
  )

  @Test fun scheduleCapsAtFiveInChronologicalOrderIncludingTomorrowOffers() {
    // 2026-10-28 14:00 Bangkok (Wednesday), tomorrow = 2026-10-29
    val now = utc("2026-10-28T07:00:00.000Z")
    val calendar = listOf(
      CalendarRowInput("c3", "บ่าย", utc("2026-10-29T07:00:00.000Z"), utc("2026-10-29T08:00:00.000Z")),
      CalendarRowInput("c1", "เช้า", utc("2026-10-29T02:00:00.000Z"), utc("2026-10-29T03:00:00.000Z")),
      CalendarRowInput("c4", "เย็น 1", utc("2026-10-29T09:00:00.000Z")),
      CalendarRowInput("c5", "เย็น 2", utc("2026-10-29T10:00:00.000Z")),
      CalendarRowInput("c6", "ค่ำ", utc("2026-10-29T12:00:00.000Z")),
      CalendarRowInput("otherDay", "วันอื่น", utc("2026-10-30T02:00:00.000Z")),
    )
    val offers = listOf(
      PendingOfferRecord(
        id = "o1",
        dedupeKey = "k1",
        title = "นัดรอตัดสินสาย",
        detail = "พฤ 29 ต.ค. · 10:30–11:30",
        startUtcMs = utc("2026-10-29T03:30:00.000Z"),
        endUtcMs = utc("2026-10-29T04:30:00.000Z"),
        allDay = false,
        origin = ActionOrigin.NOTIFICATION_RULE,
        appName = "LINE",
        warning = null,
        createdUtcMs = now,
        expiresUtcMs = now + 86_400_000L,
      ),
    )

    val plan = TomorrowPrepSelector.select(
      TomorrowPrepInput(nowUtcMs = now, tzOffsetMinutes = tz, calendar = calendar, offers = offers),
    )

    assertEquals(TomorrowPrepSelector.MAX_SCHEDULE_ITEMS, plan.scheduleItems.size)
    assertEquals(listOf("c1", "o1", "c3", "c4", "c5"), plan.scheduleItems.map { it.ref.refId })
    assertEquals(listOf(PrepSourceKind.CALENDAR, PrepSourceKind.OFFER, PrepSourceKind.CALENDAR, PrepSourceKind.CALENDAR, PrepSourceKind.CALENDAR), plan.scheduleItems.map { it.ref.kind })
  }

  @Test fun allDayUtcAndMultiDayTimedEventsOverlapCorrectly() {
    // 2026-10-28 14:00 Bangkok, tomorrow = 2026-10-29
    val now = bangkokUtc("2026-10-28", "14:00")
    val calendar = listOf(
      // Android all-day stored as UTC midnight..next UTC midnight (must stay on 2026-10-29, not spill to 30)
      CalendarRowInput("allDayTmr", "วันหยุดพิเศษ", utc("2026-10-29T00:00:00.000Z"), utc("2026-10-30T00:00:00.000Z"), allDay = true),
      // Multi-day all-day event Oct 28..30 (end exclusive Oct 31 UTC)
      CalendarRowInput("allDayMulti", "งานแฟร์", utc("2026-10-28T00:00:00.000Z"), utc("2026-10-31T00:00:00.000Z"), allDay = true),
      // Timed multi-day: Oct 28 18:00 -> Oct 30 12:00 Bangkok (continues through Oct 29, ends Oct 30 12:00)
      CalendarRowInput("timedSpan", "ค่ายอบรม", bangkokUtc("2026-10-28", "18:00"), bangkokUtc("2026-10-30", "12:00")),
      // Timed multi-day ending tomorrow: Oct 28 10:00 -> Oct 29 14:00 Bangkok
      CalendarRowInput("timedEndTmr", "เวิร์กชอป", bangkokUtc("2026-10-28", "10:00"), bangkokUtc("2026-10-29", "14:00")),
      // Normal timed tomorrow
      CalendarRowInput("timedTmr", "ประชุมเช้า", bangkokUtc("2026-10-29", "09:00"), bangkokUtc("2026-10-29", "10:00")),
    )

    assertEquals(listOf("2026-10-29"), TomorrowPrepSelector.calendarDaysOf(calendar[0], tz))
    assertEquals(listOf("2026-10-28", "2026-10-29", "2026-10-30"), TomorrowPrepSelector.calendarDaysOf(calendar[1], tz))

    val plan = TomorrowPrepSelector.select(TomorrowPrepInput(now, tz, calendar = calendar))
    assertEquals(5, plan.scheduleItems.size)
    // All-day items sorted first
    assertEquals(listOf("allDayMulti", "allDayTmr", "timedEndTmr", "timedSpan", "timedTmr"), plan.scheduleItems.map { it.ref.refId })
    assertEquals("ทั้งวัน", plan.scheduleItems[0].detail)
    assertEquals("ทั้งวัน", plan.scheduleItems[1].detail)
    assertEquals("ถึง 14:00", plan.scheduleItems[2].detail)
    assertEquals("ทั้งวัน (ต่อเนื่อง)", plan.scheduleItems[3].detail)
    assertEquals("09:00–10:00", plan.scheduleItems[4].detail)

    // Oct 30 appears in upcomingItems ("กำลังมา") for allDayMulti + timedSpan ("ถึง 12:00")
    assertEquals(listOf("allDayMulti", "timedSpan"), plan.upcomingItems.map { it.ref.refId })
    assertEquals("ถึง 12:00", plan.upcomingItems[1].detail)
  }

  @Test fun prioritiesCapOverdueAtOneWithinFourteenDaysAndExcludePlainRestOfWeekCalendar() {
    // Wednesday 2026-10-28 14:00 Bangkok
    val now = bangkokUtc("2026-10-28", "14:00")
    val tasks = listOf(
      task("veryOldOverdue", "ค้างนานเกิน", dueUtcMs = now - 20 * 86_400_000L, important = true),
      task("recentNonImpOverdue", "ค้าง 1 วัน", dueUtcMs = now - 1 * 86_400_000L, important = false),
      task("impOverdue", "ค้าง 5 วันสำคัญ", dueUtcMs = now - 5 * 86_400_000L, important = true),
      task("stale", "ตามเอกสาร", dueDay = "2026-11-05", status = TaskStatus.WAITING_REPLY, assigneeName = "บี", sentUtcMs = now - 48 * 3_600_000L),
      task("tmrImportant", "วางแผนงบ", dueDay = "2026-10-29", important = true),
      task("restWeekTask", "งานวันเสาร์", dueDay = "2026-10-31", important = true),
      task("done", "ทำแล้ว", dueDay = "2026-10-27", important = true, doneUtcMs = now - 1000L),
    )
    // Rest-of-week plain calendar event on Friday Oct 30 must NOT enter priorityItems
    val restWeekCal = listOf(
      CalendarRowInput("friCal", "นัดวันศุกร์", bangkokUtc("2026-10-30", "10:00")),
    )

    val plan = TomorrowPrepSelector.select(
      TomorrowPrepInput(nowUtcMs = now, tzOffsetMinutes = tz, calendar = restWeekCal, tasks = tasks),
    )
    // Only 1 overdue (impOverdue), then stale, then tmrImportant (recentNonImpOverdue & veryOldOverdue excluded)
    assertEquals(listOf("impOverdue", "stale", "tmrImportant"), plan.priorityItems.map { it.ref.refId })

    // Without tasks, plain rest-of-week calendar stays out of priorityItems and goes to upcomingItems instead
    val calOnlyPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(nowUtcMs = now, tzOffsetMinutes = tz, calendar = restWeekCal),
    )
    assertTrue(calOnlyPlan.priorityItems.isEmpty())
    assertEquals(listOf("friCal"), calOnlyPlan.upcomingItems.map { it.ref.refId })
  }

  @Test fun prioritiesRankTomorrowTasksIntentionsAndDedupedCues() {
    val now = bangkokUtc("2026-10-28", "14:00")
    val intention = Intention(
      id = "int1",
      trigger = "คลินิก",
      reminder = "พกบัตรประชาชน",
      scope = IntentScope.APPOINTMENT,
      maxFires = 1,
      cooldownMs = Intention.DEFAULT_COOLDOWN_MS,
      expiresAtMs = now + 10 * 86_400_000L,
      createdAtMs = now - 86_400_000L,
    )
    val cues = listOf(
      cue("cueDup1", "ตรวจใบเสนอราคา", dueDay = "2026-10-29", capturedUtcMs = now - 1000L),
      cue("cueDup2", "  ตรวจใบเสนอราคา ", dueDay = "2026-10-29", capturedUtcMs = now - 2000L),
    )
    val tierPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = now,
        tzOffsetMinutes = tz,
        calendar = listOf(CalendarRowInput("calClinic", "ไปคลินิกทันตกรรม", utc("2026-10-29T03:00:00.000Z"))),
        tasks = listOf(task("tmrImp", "สรุปรายงาน", dueDay = "2026-10-29", important = true)),
        intentions = listOf(intention),
        cues = cues,
      ),
    )
    assertEquals(listOf("tmrImp", "int1", "cueDup1"), tierPlan.priorityItems.map { it.ref.refId })
    assertEquals(listOf("cueDup1"), tierPlan.surfacedCueIds)
  }

  @Test fun upcomingAlwaysShowsNearestTwoDaysAndMaxThreeItemsIncludingFold5SaturdayCase() {
    // Fold5 case: Saturday 2026-12-19, empty Sunday 2026-12-20, 2 timed events Monday 2026-12-21
    val satNow = bangkokUtc("2026-12-19", "14:00")
    val fold5Cal = listOf(
      CalendarRowInput("mon1", "ประชุมทีม", bangkokUtc("2026-12-21", "09:30"), bangkokUtc("2026-12-21", "10:30")),
      CalendarRowInput("mon2", "พบลูกค้า", bangkokUtc("2026-12-21", "14:00"), bangkokUtc("2026-12-21", "15:00")),
    )
    val fold5Plan = TomorrowPrepSelector.select(TomorrowPrepInput(satNow, tz, calendar = fold5Cal))
    assertTrue(fold5Plan.scheduleItems.isEmpty())
    assertEquals(listOf("mon1", "mon2"), fold5Plan.upcomingItems.map { it.ref.refId })
    assertEquals(listOf("2026-12-21", "2026-12-21"), fold5Plan.upcomingItems.map { it.day })

    // Across multiple days in (2..8): max 2 distinct days and max 3 items total
    val multiCal = listOf(
      CalendarRowInput("d2a", "จันทร์ 1", bangkokUtc("2026-12-21", "09:00")),
      CalendarRowInput("d2b", "จันทร์ 2", bangkokUtc("2026-12-21", "11:00")),
      CalendarRowInput("d3a", "อังคาร 1", bangkokUtc("2026-12-22", "10:00")),
      CalendarRowInput("d3b", "อังคาร 2", bangkokUtc("2026-12-22", "14:00")),
      CalendarRowInput("d4a", "พุธ 1", bangkokUtc("2026-12-23", "10:00")),
    )
    val multiPlan = TomorrowPrepSelector.select(TomorrowPrepInput(satNow, tz, calendar = multiCal))
    assertEquals(3, multiPlan.upcomingItems.size)
    assertEquals(listOf("d2a", "d2b", "d3a"), multiPlan.upcomingItems.map { it.ref.refId })
    assertEquals(setOf("2026-12-21", "2026-12-22"), multiPlan.upcomingItems.mapNotNull { it.day }.toSet())
  }

  @Test fun fridaySundayWeekdayCadenceAndUnreadableCalendarFlagWork() {
    val nextWeekEvents = (1..7).map { i ->
      // Mon 2026-11-02 .. Sun 2026-11-08
      CalendarRowInput("nw$i", "ประชุม $i", utc("2026-11-0${1 + i}T03:00:00.000Z"))
    }
    val nextWeekImportantTask = task("impNext", "เตรียมพรีเซนต์บอร์ด", dueDay = "2026-11-04", important = true)
    val nextWeekRoutineTask = task("somedayNext", "ล้างรถ", dueDay = "2026-11-05", important = false)

    // Friday 2026-10-30 -> FRIDAY_FULL (max 5), excluding items already in upcomingItems (Mon+Tue = nw1, nw2)
    val friNow = utc("2026-10-30T07:00:00.000Z")
    val friPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(friNow, tz, calendar = nextWeekEvents, tasks = listOf(nextWeekImportantTask, nextWeekRoutineTask)),
    )
    assertEquals(PrepCadence.FRIDAY_FULL, friPlan.cadence)
    assertEquals(listOf("nw1", "nw2"), friPlan.upcomingItems.map { it.ref.refId })
    assertEquals(5, friPlan.nextWeekItems.size)
    assertEquals("impNext", friPlan.nextWeekItems.first().ref.refId)
    assertTrue(friPlan.nextWeekItems.none { it.ref.refId in setOf("nw1", "nw2") })

    // Sunday 2026-11-01 -> SUNDAY_SHORT (max 3), Mon=nw1 in scheduleItems, Tue+Wed in upcomingItems -> nextWeekItems gets rest
    val sunNow = utc("2026-11-01T07:00:00.000Z")
    val sunPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(sunNow, tz, calendar = nextWeekEvents, tasks = listOf(nextWeekImportantTask, nextWeekRoutineTask)),
    )
    assertEquals(PrepCadence.SUNDAY_SHORT, sunPlan.cadence)
    assertEquals(listOf("nw1"), sunPlan.scheduleItems.map { it.ref.refId })
    assertEquals(listOf("nw2", "nw3"), sunPlan.upcomingItems.map { it.ref.refId })
    assertEquals(3, sunPlan.nextWeekItems.size)
    assertTrue(sunPlan.nextWeekItems.none { it.ref.refId in setOf("nw1", "nw2", "nw3") })

    // Wednesday 2026-10-28 -> WEEKDAY_HIGHLIGHTS (max 2 important only)
    val wedNow = utc("2026-10-28T07:00:00.000Z")
    val wedWithOnlyRoutine = TomorrowPrepSelector.select(
      TomorrowPrepInput(wedNow, tz, calendar = nextWeekEvents, tasks = listOf(nextWeekRoutineTask)),
    )
    assertEquals(PrepCadence.WEEKDAY_HIGHLIGHTS, wedWithOnlyRoutine.cadence)
    assertTrue(wedWithOnlyRoutine.nextWeekItems.isEmpty())

    val wedWithImportant = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        wedNow,
        tz,
        calendar = nextWeekEvents,
        tasks = listOf(
          task("imp1", "สำคัญ 1", dueDay = "2026-11-02", important = true),
          task("imp2", "สำคัญ 2", dueDay = "2026-11-03", important = true),
          task("imp3", "สำคัญ 3", dueDay = "2026-11-04", important = true),
          nextWeekRoutineTask,
        ),
        calendarReadable = false,
      ),
    )
    assertFalse(wedWithImportant.calendarReadable)
    assertEquals(listOf("imp1", "imp2"), wedWithImportant.nextWeekItems.map { it.ref.refId })
  }

  @Test fun selectionIsDeterministicRegardlessOfInputOrder() {
    val now = utc("2026-10-28T07:00:00.000Z")
    val calA = CalendarRowInput("c1", "นัดเช้า", utc("2026-10-29T02:00:00.000Z"))
    val calB = CalendarRowInput("c2", "นัดบ่าย", utc("2026-10-29T07:00:00.000Z"))
    val taskA = task("t1", "งานสำคัญ", dueDay = "2026-10-29", important = true)
    val taskB = task("t2", "งานทั่วไป", dueDay = "2026-10-29", important = false)
    val cueA = cue("q1", "ช่วยตรวจไฟล์", dueDay = "2026-10-29")

    val p1 = TomorrowPrepSelector.select(TomorrowPrepInput(now, tz, listOf(calA, calB), listOf(taskA, taskB), cues = listOf(cueA)))
    val p2 = TomorrowPrepSelector.select(TomorrowPrepInput(now, tz, listOf(calB, calA), listOf(taskB, taskA), cues = listOf(cueA)))
    assertEquals(p1, p2)
  }

  private fun habit(
    id: String,
    title: String,
    cue: HabitCue,
    cueValue: String? = null,
    startMinute: Int? = null,
    weekHits: Int = 1,
    perWeek: Int = 5,
    anchor: String? = null,
  ) = HabitOfDay(
    minimumId = id,
    areaName = "สุขภาพ",
    title = title,
    rule = title,
    anchor = anchor,
    cue = cue,
    cueValue = cueValue,
    startMinuteOfDay = startMinute,
    doneToday = false,
    weekHits = weekHits,
    perWeek = perWeek,
    streak = 0,
    streakUnit = if (perWeek == 7) StreakUnit.DAYS else StreakUnit.WEEKS,
    missedDaysInRow = 0,
  )

  @Test fun selectsEarliestIncompleteTimeHabitAndFridayWeeklyLines() {
    val wedNow = bangkokUtc("2026-10-28", "14:00")
    val friNow = bangkokUtc("2026-10-30", "14:00")
    val habits = listOf(
      habit("place", "เดินเล่น", HabitCue.PLACE, cueValue = "สวน", weekHits = 2, perWeek = 3),
      habit("done", "ดื่มน้ำ", HabitCue.TIME, cueValue = "06:30", startMinute = 6 * 60 + 30, weekHits = 5, perWeek = 5),
      habit("late", "อ่านหนังสือ", HabitCue.TIME, cueValue = "21:00", startMinute = 21 * 60, weekHits = 3, perWeek = 7),
      habit("early", "ยืดไหล่ 2 นาที", HabitCue.TIME, cueValue = "07:05", startMinute = 7 * 60 + 5, weekHits = 4, perWeek = 7),
    )

    val wedPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(wedNow, tz, todayHabits = habits, tomorrowHabits = habits),
    )
    assertFalse(wedPlan.isEmpty)
    assertEquals(PrepHabitLine("early", "ยืดไหล่ 2 นาที", "07:05"), wedPlan.tomorrowHabit)
    assertTrue(wedPlan.fridayHabitLines.isEmpty())

    val friPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(friNow, tz, todayHabits = habits, tomorrowHabits = listOf(habits[1])),
    )
    assertFalse(friPlan.isEmpty)
    assertEquals(null, friPlan.tomorrowHabit)
    assertEquals(
      listOf(
        PrepHabitWeeklyLine("done", "ดื่มน้ำ", 5, 5),
        PrepHabitWeeklyLine("early", "ยืดไหล่ 2 นาที", 4, 7),
        PrepHabitWeeklyLine("late", "อ่านหนังสือ", 3, 7),
        PrepHabitWeeklyLine("place", "เดินเล่น", 2, 3),
      ),
      friPlan.fridayHabitLines,
    )

    val nonTimePlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(wedNow, tz, tomorrowHabits = listOf(habits[0])),
    )
    assertEquals(PrepHabitLine("place", "เดินเล่น", "เมื่อถึงสวน"), nonTimePlan.tomorrowHabit)

    val restPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(wedNow, tz, tomorrowHabits = listOf(habits[0], habits[3].copy(plan = HabitPlan.REST))),
    )
    assertEquals("place", restPlan.tomorrowHabit?.minimumId, "a habit planned as rest is not offered")
  }
}
