package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureIds
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.EventPlace
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.goal.HabitPlan
import com.bbpillow.haku.goal.StreakUnit
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HabitNudgePlannerTest {
  private val tz = 7 * 60
  private val baseProfile = ProfileRecord(briefMaxPerDay = 4)

  private fun bangkokUtc(day: String, hhmm: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T$hhmm:00.000Z")) - tz * 60_000L

  private fun habit(
    id: String = "h1",
    title: String = "ยืดไหล่ 2 นาที",
    rule: String = "ยืดเส้น 10 นาที",
    tiny: String? = null,
    plan: HabitPlan? = null,
    training: Boolean = false,
    daily: Boolean = training,
    anchor: String? = "ตื่นนอน",
    cue: HabitCue = HabitCue.TIME,
    cueValue: String? = "07:00",
    startMinuteOfDay: Int? = if (cue == HabitCue.TIME) 7 * 60 else null,
    doneToday: Boolean = false,
    weekHits: Int = 2,
    perWeek: Int = 7,
    streak: Int = 0,
    streakUnit: StreakUnit = if (perWeek == 7) StreakUnit.DAYS else StreakUnit.WEEKS,
    missedDaysInRow: Int = 0,
  ) = HabitOfDay(
    minimumId = id,
    areaName = "สุขภาพ",
    title = title,
    rule = rule,
    anchor = anchor,
    cue = cue,
    cueValue = cueValue,
    startMinuteOfDay = startMinuteOfDay,
    doneToday = doneToday,
    weekHits = weekHits,
    perWeek = perWeek,
    streak = streak,
    streakUnit = streakUnit,
    missedDaysInRow = missedDaysInRow,
    tiny = tiny,
    plan = plan,
    training = training,
    daily = daily,
  )

  @Test fun timeCueDueNotDueDoneAndWeekComplete() {
    val h = habit(anchor = "ตื่นนอน", weekHits = 2, perWeek = 5)
    val notDue = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", "06:59"), tz, baseProfile, postedTodayCount = 0),
    )
    assertNull(notDue)

    val due = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", "07:00"), tz, baseProfile, postedTodayCount = 0),
    )
    assertNotNull(due)
    assertEquals(HabitNudgeKind.CUE, due.kind)
    assertEquals("ยืดไหล่ 2 นาที", due.title)
    assertEquals("หลังจากตื่นนอน · สัปดาห์นี้ 2 จาก 5", due.text)
    assertTrue(due.showActions)

    val withAfterPrefix = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(h.copy(anchor = "หลังตื่นนอน")), bangkokUtc("2026-12-21", "07:05"), tz, baseProfile, 0),
    )
    assertEquals("หลังจากตื่นนอน · สัปดาห์นี้ 2 จาก 5", withAfterPrefix?.text)

    val noAnchor = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(h.copy(anchor = null)), bangkokUtc("2026-12-21", "07:05"), tz, baseProfile, 0),
    )
    assertEquals("สัปดาห์นี้ 2 จาก 5", noAnchor?.text)

    val done = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(h.copy(doneToday = true)), bangkokUtc("2026-12-21", "07:05"), tz, baseProfile, 0),
    )
    assertNull(done)

    val weekComplete = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(h.copy(weekHits = 5, perWeek = 5)), bangkokUtc("2026-12-21", "07:05"), tz, baseProfile, 0),
    )
    assertNull(weekComplete)
  }

  @Test fun afterAppointmentCueFiresTenMinutesAfterLastMatchingAppointment() {
    val h = habit(cue = HabitCue.AFTER_APPOINTMENT, cueValue = null, startMinuteOfDay = null, anchor = "ประชุมสุดท้าย")
    val appts = listOf(
      CalendarRowInput("a1", "ประชุมเช้า", bangkokUtc("2026-12-21", "09:00"), bangkokUtc("2026-12-21", "10:00")),
      CalendarRowInput("a2", "คุยลูกค้า", bangkokUtc("2026-12-21", "15:00"), bangkokUtc("2026-12-21", "16:30")),
      CalendarRowInput("allDay", "วันหยุด", bangkokUtc("2026-12-21", "00:00"), bangkokUtc("2026-12-22", "00:00"), allDay = true),
    )
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", "16:39"), tz, baseProfile, 0, todayAppointments = appts)))
    val fired = HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", "16:40"), tz, baseProfile, 0, todayAppointments = appts))
    assertEquals(HabitNudgeKind.CUE, fired?.kind)
    assertEquals("หลังจากประชุมสุดท้าย · สัปดาห์นี้ 2 จาก 7", fired?.text)

    val filtered = h.copy(cueValue = "ประชุม")
    val filteredFired = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(filtered), bangkokUtc("2026-12-21", "10:10"), tz, baseProfile, 0, todayAppointments = appts),
    )
    assertEquals(HabitNudgeKind.CUE, filteredFired?.kind)
  }

  @Test fun missedSecondDayNudgesOnceForDailyHabitsOnly() {
    val daily = habit(title = "ดื่มน้ำ", perWeek = 7, cue = HabitCue.UNLOCK, cueValue = null, startMinuteOfDay = null, missedDaysInRow = 1)
    // Miss 1 day = no nudge
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(daily), bangkokUtc("2026-12-21", "10:00"), tz, baseProfile, 0)))

    // Miss day 2 = one gentle nudge offering smaller version
    val day2 = daily.copy(missedDaysInRow = 2)
    val out = HabitNudgePlanner.plan(HabitNudgeInput(listOf(day2), bangkokUtc("2026-12-21", "10:00"), tz, baseProfile, 0))
    assertNotNull(out)
    assertEquals(HabitNudgeKind.MISSED_SECOND_DAY, out.kind)
    assertEquals("2 วันนี้ยังไม่ได้ดื่มน้ำ ไม่เป็นไร · ลองรุ่นเล็กกว่านี้ไหม", out.text)
    assertTrue(out.showActions)
    assertNotNull(out.missedKey)

    // Already nudged once -> nothing
    assertNull(
      HabitNudgePlanner.plan(
        HabitNudgeInput(listOf(day2), bangkokUtc("2026-12-21", "12:00"), tz, baseProfile, 0, missedNudgedKeys = setOf(out.missedKey!!)),
      ),
    )

    // Miss day 3 -> no missed nudge
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(daily.copy(missedDaysInRow = 3)), bangkokUtc("2026-12-21", "10:00"), tz, baseProfile, 0)))

    // Weekly habit never fires MISSED_SECOND_DAY
    assertNull(
      HabitNudgePlanner.plan(
        HabitNudgeInput(listOf(day2.copy(perWeek = 3, streakUnit = StreakUnit.WEEKS)), bangkokUtc("2026-12-21", "10:00"), tz, baseProfile, 0),
      ),
    )

    // TIME habit on day 2 already nudged does not fall through to CUE
    val timeDay2 = habit(title = "เดิน", perWeek = 7, missedDaysInRow = 2)
    val key = HabitNudgePlanner.missedKey("h1", "2026-12-21")
    assertNull(
      HabitNudgePlanner.plan(
        HabitNudgeInput(listOf(timeDay2), bangkokUtc("2026-12-21", "08:00"), tz, baseProfile, 0, missedNudgedKeys = setOf(key)),
      ),
    )
  }

  @Test fun celebrateOnlyAtSevenTwentyOneSixtySixOnceWhenDoneToday() {
    val now = bangkokUtc("2026-12-21", "08:00")
    for (m in listOf(7, 21, 66)) {
      val h = habit(title = "อ่าน 2 หน้า", rule = "อ่านหนังสือ", tiny = "อ่าน 2 หน้า", plan = HabitPlan.LIGHT, doneToday = true, streak = m, streakUnit = StreakUnit.DAYS)
      val out = HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), now, tz, baseProfile, 0))
      assertNotNull(out, "expected celebration at $m")
      assertEquals(HabitNudgeKind.CELEBRATE, out.kind)
      assertEquals("อ่านหนังสือ", out.title)
      assertEquals("อ่านหนังสือ ครบ $m วันแล้ว", out.text)
      assertFalse(out.showActions)
      assertNull(
        HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), now, tz, baseProfile, 0, celebratedKeys = setOf(out.celebrationKey!!))),
      )
    }

    val weekly = habit(title = "วิ่ง", rule = "วิ่ง", doneToday = true, weekHits = 3, perWeek = 3, streak = 7, streakUnit = StreakUnit.WEEKS)
    val weeklyOut = HabitNudgePlanner.plan(HabitNudgeInput(listOf(weekly), now, tz, baseProfile, 0))
    assertEquals("วิ่ง", weeklyOut?.title)
    assertEquals("วิ่ง ครบ 7 สัปดาห์แล้ว", weeklyOut?.text)

    // Skip non-milestones
    for (skip in listOf(1, 3, 6, 8, 20, 22, 65, 67)) {
      val h = habit(doneToday = true, streak = skip, streakUnit = StreakUnit.DAYS)
      assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), now, tz, baseProfile, 0)), "should skip $skip")
    }

    // Do not celebrate when not done today
    assertNull(
      HabitNudgePlanner.plan(HabitNudgeInput(listOf(habit(doneToday = false, streak = 21, cue = HabitCue.UNLOCK, startMinuteOfDay = null)), now, tz, baseProfile, 0)),
    )
  }

  @Test fun perHabitDailyCapAndBudgetQuietHoursMutedEnforced() {
    val h1 = habit(id = "h1", startMinuteOfDay = 7 * 60)
    val h2 = habit(id = "h2", title = "ดื่มน้ำ", startMinuteOfDay = 7 * 60)
    val now = bangkokUtc("2026-12-21", "08:00")

    val afterH1 = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(h1, h2), now, tz, baseProfile, postedTodayCount = 1, notifiedHabitIdsToday = setOf("h1")),
    )
    assertEquals("h2", afterH1?.minimumId)

    // Budget exhausted
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h1), now, tz, baseProfile.copy(briefMaxPerDay = 2), postedTodayCount = 2)))
    // Muted kind
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h1), now, tz, baseProfile.copy(mutedKinds = listOf("habit")), postedTodayCount = 0)))
    // Quiet hours
    val quiet = baseProfile.copy(quietFromMinute = 7 * 60, quietToMinute = 9 * 60)
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h1), now, tz, quiet, postedTodayCount = 0)))
  }

  private val home = PlaceRecord("p-home", 13.7500, 100.5000, "คอนโด", PlaceCategory.HOME, confirmed = true)
  private val park = PlaceRecord("p-park", 13.7600, 100.5100, "สวน", confirmed = true)

  private fun placeHabit() = habit(id = "hPlace", cue = HabitCue.PLACE, cueValue = "สวน", startMinuteOfDay = null)

  private fun unlockHabit() = habit(id = "hUnlock", cue = HabitCue.UNLOCK, cueValue = null, startMinuteOfDay = null)

  private fun dwellAt(place: PlaceRecord, atUtcMs: Long) =
    CaptureEvent(CaptureIds.dwellStart(atUtcMs), atUtcMs, CaptureSource.DwellStart, EventPlace(place.lat, place.lon))

  private fun planWith(
    h: HabitOfDay,
    signal: HabitSignal?,
    hhmm: String = "10:00",
    profile: ProfileRecord = baseProfile,
    notified: Set<String> = emptySet(),
  ) = HabitNudgePlanner.plan(
    HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", hhmm), tz, profile, 0, notifiedHabitIdsToday = notified, signal = signal),
  )

  @Test fun placeCueFiresOnArrivalAtTheNamedPlaceOnly() {
    val now = bangkokUtc("2026-12-21", "10:00")
    val atPark = HabitNudgePlanner.arrivalSignal(listOf(dwellAt(park, now - 60_000L)), listOf(home, park), now)
    assertEquals("p-park", atPark?.place?.id)
    assertEquals("hPlace", planWith(placeHabit(), atPark)?.minimumId)
    assertNull(planWith(placeHabit(), HabitSignal.Arrival(home)))
    assertNull(planWith(placeHabit(), HabitSignal.Unlock))
    assertNull(planWith(placeHabit(), signal = null))

    // unconfirmed place, too far, stale delivery
    assertNull(HabitNudgePlanner.arrivalSignal(listOf(dwellAt(park, now)), listOf(park.copy(confirmed = false)), now))
    assertNull(HabitNudgePlanner.arrivalSignal(listOf(dwellAt(park, now)), listOf(home), now))
    assertNull(HabitNudgePlanner.arrivalSignal(listOf(dwellAt(park, now - 31 * 60_000L)), listOf(park), now))
  }

  @Test fun placeNameMatchIsExactOrHomeAndWorkWords() {
    assertTrue(HabitNudgePlanner.matchesPlace(" สวน ", park))
    assertTrue(HabitNudgePlanner.matchesPlace("บ้าน", home))
    assertTrue(HabitNudgePlanner.matchesPlace("ที่ทำงาน", park.copy(category = PlaceCategory.WORK)))
    assertFalse(HabitNudgePlanner.matchesPlace("บ้าน", park.copy(label = "บ้านแม่")))
    assertFalse(HabitNudgePlanner.matchesPlace("สวน", park.copy(confirmed = false)))
  }

  @Test fun signalCuesKeepTheOncePerDayDoneAndQuietRules() {
    val quiet = baseProfile.copy(quietFromMinute = 9 * 60, quietToMinute = 11 * 60)
    for ((h, signal) in listOf(placeHabit() to HabitSignal.Arrival(park), unlockHabit() to HabitSignal.Unlock)) {
      assertNotNull(planWith(h, signal))
      assertNull(planWith(h, signal, notified = setOf(h.minimumId)))
      assertNull(planWith(h.copy(doneToday = true), signal))
      assertNull(planWith(h.copy(weekHits = 3, perWeek = 3), signal))
      assertNull(planWith(h, signal, profile = quiet))
    }
    assertNull(planWith(unlockHabit(), HabitSignal.Unlock, hhmm = "04:59"))
    assertNotNull(planWith(unlockHabit(), HabitSignal.Unlock, hhmm = "05:00"))
    assertNull(planWith(unlockHabit(), signal = null))
    // a signal never drags in a due time habit
    assertNull(planWith(habit(startMinuteOfDay = 7 * 60), HabitSignal.Unlock))
  }

  @Test fun nextWakePicksEarliestTodayOrRollsToTomorrow() {
    val now = bangkokUtc("2026-12-21", "08:00")
    val hLate = habit(id = "hLate", cueValue = "21:00", startMinuteOfDay = 21 * 60, perWeek = 3, weekHits = 0)
    val hSoon = habit(id = "hSoon", cueValue = "09:30", startMinuteOfDay = 9 * 60 + 30, perWeek = 3, weekHits = 0)
    val hAppt = habit(id = "hAppt", cue = HabitCue.AFTER_APPOINTMENT, cueValue = null, startMinuteOfDay = null)
    val appts = listOf(CalendarRowInput("a1", "ประชุม", bangkokUtc("2026-12-21", "08:30"), bangkokUtc("2026-12-21", "09:00")))

    // After appointment (09:10) beats 09:30 TIME habit
    assertEquals(
      bangkokUtc("2026-12-21", "09:10"),
      HabitNudgePlanner.nextWakeUtcMs(listOf(hLate, hSoon, hAppt), listOf(hLate, hSoon), now, tz, appts),
    )

    // All today's times passed -> tomorrow's earliest TIME habit
    val lateNow = bangkokUtc("2026-12-21", "22:00")
    assertEquals(
      bangkokUtc("2026-12-22", "09:30"),
      HabitNudgePlanner.nextWakeUtcMs(listOf(hLate, hSoon), listOf(hLate, hSoon), lateNow, tz),
    )

    // A daily habit tomorrow adds the 08:00 morning re-plan wake (missed-day nudge, after-appointment times)
    val daily = habit(id = "hDaily", cueValue = "09:30", startMinuteOfDay = 9 * 60 + 30)
    assertEquals(
      bangkokUtc("2026-12-22", "08:00"),
      HabitNudgePlanner.nextWakeUtcMs(listOf(daily), listOf(daily), lateNow, tz),
    )

    // No habits -> null
    assertNull(HabitNudgePlanner.nextWakeUtcMs(emptyList(), emptyList(), now, tz))
  }

  @Test fun trainingReminderShowsTheDayAndHasNoRest() {
    val h = habit(tiny = "ยืดไหล่ 2 นาที", training = true, perWeek = 7, streak = 4)
    val out = assertNotNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", "07:05"), tz, baseProfile, 0)))
    assertTrue(out.text.startsWith("หลังจากตื่นนอน · วันที่ 5 จาก 21\n"), out.text)
    assertTrue(out.canLight)
    assertFalse(out.canRest)
    assertEquals(4 to 21, out.bar)

    val formed = assertNotNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h.copy(training = false, streak = 30)), bangkokUtc("2026-12-21", "07:05"), tz, baseProfile, 0)))
    assertTrue(formed.canRest)
    assertEquals(30 to 66, formed.bar)
  }

  @Test fun the21stDayIsSaidOnceEvenAfterAReminderAndAFullBudgetButNotInQuietHours() {
    val h = habit(rule = "เดินเร็ว", training = true, perWeek = 7, streak = 21, doneToday = true)
    val input = HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", "19:00"), tz, baseProfile, postedTodayCount = 4, notifiedHabitIdsToday = setOf("h1"))
    val out = assertNotNull(HabitNudgePlanner.plan(input))
    assertEquals("ครบ 21 วันติดกันแล้ว เริ่มเป็นนิสัยแล้ว\nยังเตือนทุกวันเหมือนเดิม แต่ตั้งแต่พรุ่งนี้วันที่เหนื่อยกดพักได้ แถบไม่หาย", out.text)
    assertFalse(out.showActions)
    assertNull(HabitNudgePlanner.plan(input.copy(celebratedKeys = setOf(out.celebrationKey!!))))
    assertNull(HabitNudgePlanner.plan(input.copy(profile = baseProfile.copy(quietFromMinute = 18 * 60, quietToMinute = 23 * 60))))
    assertNull(HabitNudgePlanner.plan(input.copy(habits = listOf(h.copy(streak = 7)))), "an ordinary milestone still needs budget")
  }

  @Test fun tinyAndLightCopyAndActionFlags() {
    val now = bangkokUtc("2026-12-21", "07:05")

    val noTiny = HabitNudgePlanner.plan(HabitNudgeInput(listOf(habit(tiny = null, weekHits = 2, perWeek = 5)), now, tz, baseProfile, 0))
    assertNotNull(noTiny)
    assertEquals("หลังจากตื่นนอน · สัปดาห์นี้ 2 จาก 5", noTiny.text)
    assertFalse(noTiny.canLight)
    assertFalse(noTiny.lightFirst)

    val withTiny = HabitNudgePlanner.plan(HabitNudgeInput(listOf(habit(tiny = "ยืดไหล่ 2 นาที", weekHits = 2, perWeek = 5)), now, tz, baseProfile, 0))
    assertNotNull(withTiny)
    assertEquals("หลังจากตื่นนอน · สัปดาห์นี้ 2 จาก 5\nเหนื่อยก็แค่ยืดไหล่ 2 นาที นับเหมือนกัน · ทำเสร็จแล้วค่อยกด", withTiny.text)
    assertTrue(withTiny.canLight)
    assertFalse(withTiny.lightFirst)

    val lightPlan = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(habit(tiny = "ยืดไหล่ 2 นาที", plan = HabitPlan.LIGHT, weekHits = 2, perWeek = 5)), now, tz, baseProfile, 0),
    )
    assertNotNull(lightPlan)
    assertEquals("หลังจากตื่นนอน · สัปดาห์นี้ 2 จาก 5\nวันนี้แค่ยืดไหล่ 2 นาทีก็นับ · ทำเสร็จแล้วค่อยกด", lightPlan.text)
    assertTrue(lightPlan.canLight)
    assertTrue(lightPlan.lightFirst)

    val prefixedTiny = HabitNudgePlanner.plan(
      HabitNudgeInput(listOf(habit(tiny = "  แค่ยืดไหล่ 2 นาที  ", weekHits = 2, perWeek = 5)), now, tz, baseProfile, 0),
    )
    assertEquals("หลังจากตื่นนอน · สัปดาห์นี้ 2 จาก 5\nเหนื่อยก็แค่ยืดไหล่ 2 นาที นับเหมือนกัน · ทำเสร็จแล้วค่อยกด", prefixedTiny?.text)

    val missedWithTiny = HabitNudgePlanner.plan(
      HabitNudgeInput(
        listOf(habit(title = "ดื่มน้ำ", tiny = "แค่จิบน้ำ 1 อึก", perWeek = 7, cue = HabitCue.UNLOCK, startMinuteOfDay = null, missedDaysInRow = 2)),
        now,
        tz,
        baseProfile,
        0,
      ),
    )
    assertNotNull(missedWithTiny)
    assertEquals(HabitNudgeKind.MISSED_SECOND_DAY, missedWithTiny.kind)
    assertEquals("2 วันนี้ยังไม่ได้ดื่มน้ำ ไม่เป็นไร · ลองแค่จิบน้ำ 1 อึก นับเหมือนกัน", missedWithTiny.text)
    assertTrue(missedWithTiny.canLight)
    assertFalse(missedWithTiny.lightFirst)
  }

  @Test fun restSkipsCueMissedNudgeAndWakeUp() {
    val restingTime = habit(id = "hRest", plan = HabitPlan.REST, startMinuteOfDay = 7 * 60)
    val restingMissed = habit(id = "hRestMissed", plan = HabitPlan.REST, cue = HabitCue.UNLOCK, startMinuteOfDay = null, perWeek = 7, missedDaysInRow = 2)

    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(restingTime), bangkokUtc("2026-12-21", "08:00"), tz, baseProfile, 0)))
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(restingMissed), bangkokUtc("2026-12-21", "10:00"), tz, baseProfile, 0)))
    assertNull(
      HabitNudgePlanner.plan(
        HabitNudgeInput(listOf(restingMissed), bangkokUtc("2026-12-21", "10:00"), tz, baseProfile, 0, signal = HabitSignal.Unlock),
      ),
    )
    assertNull(
      HabitNudgePlanner.nextWakeUtcMs(
        habitsToday = listOf(restingTime, restingMissed),
        habitsTomorrow = listOf(restingTime, restingMissed),
        nowUtcMs = bangkokUtc("2026-12-21", "06:00"),
        tzOffsetMinutes = tz,
      ),
    )
  }

  @Test fun overrideTimeWakesAtStartMinuteOfDay() {
    val h = habit(cueValue = "09:00", startMinuteOfDay = 420, perWeek = 3, weekHits = 0)
    assertEquals(
      bangkokUtc("2026-12-21", "07:00"),
      HabitNudgePlanner.nextWakeUtcMs(listOf(h), emptyList(), bangkokUtc("2026-12-21", "06:00"), tz),
    )
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", "06:59"), tz, baseProfile, 0)))
    assertNotNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), bangkokUtc("2026-12-21", "07:00"), tz, baseProfile, 0)))
  }

  @Test fun afternoonBriefReservesOneBudgetSlotBeforePrepTime() {
    val h = habit(startMinuteOfDay = 7 * 60)
    val prepAt = 14 * 60
    val beforePrep = bangkokUtc("2026-12-21", "10:00")
    val afterPrep = bangkokUtc("2026-12-21", "14:00")
    val withPrep = baseProfile.copy(briefMaxPerDay = 4, afternoonBriefOn = true, afternoonBriefMinute = prepAt)

    assertNotNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), beforePrep, tz, withPrep, postedTodayCount = 2)))
    assertNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), beforePrep, tz, withPrep, postedTodayCount = 3)))
    assertNotNull(HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), afterPrep, tz, withPrep, postedTodayCount = 3)))
    assertNotNull(
      HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), beforePrep, tz, withPrep.copy(afternoonBriefOn = false), postedTodayCount = 3)),
    )
    assertNotNull(
      HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), beforePrep, tz, withPrep.copy(mutedKinds = listOf("afternoon")), postedTodayCount = 3)),
    )
    assertNotNull(
      HabitNudgePlanner.plan(HabitNudgeInput(listOf(h), beforePrep, tz, withPrep.copy(briefMaxPerDay = 1), postedTodayCount = 0)),
    )
  }
}
