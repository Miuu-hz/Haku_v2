package com.bbpillow.haku.goal

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HabitDayTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun store(): GoalStore {
    val conn = BundledSQLiteDriver().open(":memory:").also(opened::add)
    return GoalStore(conn).also {
      it.putArea(LifeAreaRecord("a1", "สุขภาพ"))
      it.putArea(LifeAreaRecord("a2", "งาน"))
    }
  }

  @Test fun nonHabitAndFutureStartedDayAreIgnored() {
    val s = store()
    s.putMinimum(MinimumRecord("non-habit", "a1", "กินข้าวเย็นด้วยกัน", perWeek = 3))
    s.putMinimum(
      MinimumRecord(
        id = "future",
        areaId = "a1",
        rule = "อ่านหนังสือ",
        perWeek = 7,
        cue = HabitCue.TIME,
        cueValue = "21:00",
        startedDay = "2026-12-10",
      ),
    )
    s.putMinimum(
      MinimumRecord(
        id = "active",
        areaId = "a1",
        rule = "ยืดเส้น 10 นาที",
        perWeek = 7,
        anchor = "หลังตื่น",
        tiny = "ยืดไหล่ 2 นาที",
        cue = HabitCue.TIME,
        cueValue = "07:00",
        startedDay = "2026-12-05",
      ),
    )

    val result = HabitDay.habitsOf(s, "2026-12-05")
    assertEquals(listOf("active"), result.map { it.minimumId })
    assertEquals("สุขภาพ", result.single().areaName)
    assertEquals("ยืดเส้น 10 นาที", result.single().title)
    assertEquals("ยืดไหล่ 2 นาที", result.single().tiny)
  }

  @Test fun weeklyHabitShowsUntilTargetMetThenHidesExceptDoneDays() {
    val s = store()
    s.putMinimum(
      MinimumRecord(
        id = "m1",
        areaId = "a1",
        rule = "วิ่ง 30 นาที",
        perWeek = 3,
        tiny = "ใส่รองเท้าเดิน 2 นาที",
        cue = HabitCue.PLACE,
        cueValue = "สวน",
      ),
    )
    // Week of Mon 2026-11-30 .. Sun 2026-12-06: done Mon, Wed, Fri.
    s.putHit(MinimumHitRecord("m1", "2026-11-30", HitSource.USER))
    s.putHit(MinimumHitRecord("m1", "2026-12-02", HitSource.USER))
    s.putHit(MinimumHitRecord("m1", "2026-12-04", HitSource.USER))

    val thu = HabitDay.habitsOf(s, "2026-12-03").single()
    assertEquals(2, thu.weekHits)
    assertFalse(thu.weekComplete)
    assertFalse(thu.doneToday)
    assertTrue(thu.show)

    val fri = HabitDay.habitsOf(s, "2026-12-04").single()
    assertEquals(3, fri.weekHits)
    assertTrue(fri.weekComplete)
    assertTrue(fri.doneToday)
    assertTrue(fri.show, "still shows on a day it was done")

    val sat = HabitDay.habitsOf(s, "2026-12-05").single()
    assertEquals(3, sat.weekHits)
    assertTrue(sat.weekComplete)
    assertFalse(sat.doneToday)
    assertFalse(sat.show, "hides on other days once weekly count is met")
  }

  @Test fun dailyStreakCountsAcrossMissingToday() {
    val s = store()
    s.putMinimum(
      MinimumRecord("m1", "a1", "ดื่มน้ำ", perWeek = 7, cue = HabitCue.UNLOCK),
    )
    s.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.USER))
    s.putHit(MinimumHitRecord("m1", "2026-12-02", HitSource.USER))
    s.putHit(MinimumHitRecord("m1", "2026-12-03", HitSource.USER))

    val onDoneDay = HabitDay.habitsOf(s, "2026-12-03").single()
    assertEquals(3, onDoneDay.streak)
    assertEquals(StreakUnit.DAYS, onDoneDay.streakUnit)

    val onMissingToday = HabitDay.habitsOf(s, "2026-12-04").single()
    assertFalse(onMissingToday.doneToday)
    assertEquals(3, onMissingToday.streak)
    assertEquals(StreakUnit.DAYS, onMissingToday.streakUnit)

    val afterFullMissedDay = HabitDay.habitsOf(s, "2026-12-05").single()
    assertEquals(0, afterFullMissedDay.streak)
  }

  @Test fun weeklyStreakCountsCompleteWeeksAndZeroPerWeekGivesZero() {
    val s = store()
    s.putMinimum(MinimumRecord("w", "a1", "วิ่ง", perWeek = 2, cue = HabitCue.PLACE, cueValue = "สวน"))
    s.putMinimum(MinimumRecord("z", "a1", "พัก", perWeek = 0, cue = HabitCue.UNLOCK))

    // Week 1 (Nov 23..29): 2 hits (complete)
    s.putHit(MinimumHitRecord("w", "2026-11-23", HitSource.USER))
    s.putHit(MinimumHitRecord("w", "2026-11-25", HitSource.USER))
    // Week 2 (Nov 30..Dec 6): 3 hits (complete)
    s.putHit(MinimumHitRecord("w", "2026-11-30", HitSource.USER))
    s.putHit(MinimumHitRecord("w", "2026-12-02", HitSource.USER))
    s.putHit(MinimumHitRecord("w", "2026-12-06", HitSource.USER))
    // Week 3 (Dec 7..Dec 13): 1 hit on Dec 7, 1 hit on Dec 9
    s.putHit(MinimumHitRecord("w", "2026-12-07", HitSource.USER))
    s.putHit(MinimumHitRecord("w", "2026-12-09", HitSource.USER))

    val tue = HabitDay.habitsOf(s, "2026-12-08").first { it.minimumId == "w" }
    assertEquals(1, tue.weekHits)
    assertEquals(2, tue.streak)
    assertEquals(StreakUnit.WEEKS, tue.streakUnit)

    val wed = HabitDay.habitsOf(s, "2026-12-09").first { it.minimumId == "w" }
    assertEquals(2, wed.weekHits)
    assertEquals(3, wed.streak, "includes current week once completed")
    assertEquals(StreakUnit.WEEKS, wed.streakUnit)

    val zero = HabitDay.habitsOf(s, "2026-12-09").first { it.minimumId == "z" }
    assertEquals(0, zero.streak)
    assertEquals(0, zero.missedDaysInRow)
  }

  @Test fun missedDaysInRowCountsZeroOneTwoStoppingAtStartedDay() {
    val s = store()
    s.putMinimum(
      MinimumRecord(
        id = "daily",
        areaId = "a1",
        rule = "เขียนบันทึก",
        perWeek = 7,
        cue = HabitCue.PLACE,
        cueValue = "บ้าน",
        startedDay = "2026-12-01",
      ),
    )
    s.putMinimum(
      MinimumRecord(
        id = "weekly",
        areaId = "a1",
        rule = "โทรหาแม่",
        perWeek = 1,
        cue = HabitCue.AFTER_APPOINTMENT,
        startedDay = "2026-12-01",
      ),
    )

    assertEquals(0, HabitDay.habitsOf(s, "2026-12-01").first { it.minimumId == "daily" }.missedDaysInRow)
    assertEquals(1, HabitDay.habitsOf(s, "2026-12-02").first { it.minimumId == "daily" }.missedDaysInRow)
    assertEquals(2, HabitDay.habitsOf(s, "2026-12-03").first { it.minimumId == "daily" }.missedDaysInRow)
    assertEquals(0, HabitDay.habitsOf(s, "2026-12-03").first { it.minimumId == "weekly" }.missedDaysInRow)

    s.putHit(MinimumHitRecord("daily", "2026-12-02", HitSource.USER))
    assertEquals(0, HabitDay.habitsOf(s, "2026-12-03").first { it.minimumId == "daily" }.missedDaysInRow)
    assertEquals(1, HabitDay.habitsOf(s, "2026-12-04").first { it.minimumId == "daily" }.missedDaysInRow)
    assertEquals(2, HabitDay.habitsOf(s, "2026-12-05").first { it.minimumId == "daily" }.missedDaysInRow)
  }

  @Test fun toggleAddsThenRemovesHit() {
    val s = store()
    s.putMinimum(MinimumRecord("m1", "a1", "ดื่มน้ำ", perWeek = 7, cue = HabitCue.UNLOCK))

    HabitDay.toggle(s, "m1", "2026-12-05", HitSource.CALENDAR)
    assertEquals(listOf(MinimumHitRecord("m1", "2026-12-05", HitSource.CALENDAR)), s.hits("m1"))
    assertTrue(HabitDay.habitsOf(s, "2026-12-05").single().doneToday)

    HabitDay.toggle(s, "m1", "2026-12-05")
    assertTrue(s.hits("m1").isEmpty())
    assertFalse(HabitDay.habitsOf(s, "2026-12-05").single().doneToday)
  }

  @Test fun sortsTimeByMinuteThenUnlockPlaceAfterAppointmentAndHandlesUnparsableTime() {
    val s = store()
    s.putMinimum(MinimumRecord("appt", "a2", "สรุปงาน", cue = HabitCue.AFTER_APPOINTMENT, cueValue = "ประชุม"))
    s.putMinimum(MinimumRecord("place", "a1", "เดินเล่น", cue = HabitCue.PLACE, cueValue = "สวน"))
    s.putMinimum(MinimumRecord("unlock", "a1", "หายใจลึก", cue = HabitCue.UNLOCK))
    s.putMinimum(MinimumRecord("tLate", "a1", "เข้านอน", cue = HabitCue.TIME, cueValue = "22:30"))
    s.putMinimum(MinimumRecord("tEarly", "a1", "ดื่มน้ำ", cue = HabitCue.TIME, cueValue = "07:05"))
    s.putMinimum(MinimumRecord("tBad", "a1", "เวลาผิด", cue = HabitCue.TIME, cueValue = "25:99"))

    val items = HabitDay.habitsOf(s, "2026-12-05")
    assertEquals(listOf("tEarly", "tLate", "tBad", "unlock", "place", "appt"), items.map { it.minimumId })
    assertEquals(7 * 60 + 5, items[0].startMinuteOfDay)
    assertEquals(22 * 60 + 30, items[1].startMinuteOfDay)
    assertNull(items[2].startMinuteOfDay)
    assertNull(items[3].startMinuteOfDay)
    assertNull(items[4].startMinuteOfDay)
    assertNull(items[5].startMinuteOfDay)
  }

  private fun GoalStore.habit(perWeek: Int = 7, tiny: String? = "เดิน 2 นาที", startedDay: String? = null, cue: HabitCue = HabitCue.TIME) = putMinimum(
    MinimumRecord("m1", "a1", "วิ่ง", perWeek = perWeek, tiny = tiny, cue = cue, cueValue = "07:00", startedDay = startedDay),
  )

  /** [days] days in a row from 2026-10-01, long before the days under test. */
  private fun GoalStore.trained(id: String, days: Int = HabitDay.TRAINING_DAYS) =
    (1..days).forEach { putHit(MinimumHitRecord(id, "2026-10-${it.toString().padStart(2, '0')}", HitSource.USER)) }

  @Test fun after21DaysItStillAsksEveryDayButRestKeepsTheBar() {
    val s = store()
    s.habit(perWeek = 3)
    assertEquals("วันที่ 1 จาก 21", s.on("2026-10-01").progressText)

    s.trained("m1", 20)
    val day21 = s.on("2026-10-21")
    assertTrue(day21.training)
    assertTrue(day21.show, "still asked although 3 a week is long met")
    assertEquals("วันที่ 21 จาก 21", day21.progressText)

    HabitDay.markDone(s, "m1", "2026-10-21", light = true)
    assertTrue(s.on("2026-10-21").finishedTraining)

    val after = s.on("2026-10-22")
    assertFalse(after.training)
    assertTrue(after.show, "still asked every day, not 3 times a week")
    assertEquals(21 to 21, after.barFilled to after.barGoal)

    HabitDay.rest(s, "m1", "2026-10-22")
    assertTrue(s.on("2026-10-22").resting)
    HabitDay.markDone(s, "m1", "2026-10-23", light = false)
    val kept = s.on("2026-10-23")
    assertEquals(22 to 66, kept.barFilled to kept.barGoal)
    assertEquals("ติดกัน 22 วัน · เป้าถัดไป 66 วัน", kept.progressText)

    val lost = s.on("2026-10-25") // the 24th passed with neither a tick nor a rest
    assertEquals(0 to 21, lost.barFilled to lost.barGoal)
    assertFalse(lost.training, "rest stays open once 21 days were reached")
  }

  @Test fun aMissInTrainingStartsOverAndRestDoesNotBridge() {
    val s = store()
    s.habit()
    s.trained("m1", 8)
    HabitDay.rest(s, "m1", "2026-10-09")
    assertFalse(s.on("2026-10-09").resting)
    assertEquals("วันที่ 9 จาก 21", s.on("2026-10-09").progressText)

    val missed = s.on("2026-10-10")
    assertEquals("แถบหมดแล้ว เริ่มใหม่ วันที่ 1 จาก 21 · เคยทำได้ 8 วันติดกัน", missed.progressText)
    assertEquals(0, missed.missedDaysInRow)

    HabitDay.markDone(s, "m1", "2026-10-09", light = false) // the forgotten tick
    assertEquals("วันที่ 10 จาก 21", s.on("2026-10-10").progressText)
  }

  @Test fun cuesThatDoNotComeEveryDayAndCountOnlyHaveNoTraining() {
    val s = store()
    s.putMinimum(MinimumRecord("p", "a1", "ฟิตเนส", perWeek = 3, cue = HabitCue.PLACE, cueValue = "ฟิตเนส"))
    s.putMinimum(MinimumRecord("z", "a1", "นับ", perWeek = 0, cue = HabitCue.TIME, cueValue = "07:00"))
    assertTrue(HabitDay.habitsOf(s, "2026-12-05").none { it.training || it.daily })
    assertEquals("2026-11-30", HabitDay.dayBefore("2026-12-01"))
  }

  private fun GoalStore.on(day: String) = HabitDay.habitsOf(this, day).single()

  @Test fun threeRestsDoNotCompleteTheWeekAndAreNotMissed() {
    val s = store()
    s.habit(perWeek = 3)
    s.trained("m1")
    listOf("2026-11-30", "2026-12-01", "2026-12-02").forEach { HabitDay.rest(s, "m1", it) }

    val wed = s.on("2026-12-02")
    assertEquals(0, wed.weekHits)
    assertFalse(wed.weekComplete)
    assertFalse(wed.doneToday)
    assertTrue(wed.resting)
    assertEquals(0, wed.streak)
  }

  @Test fun dailyStreakBridgesRestAndMissedSkipsIt() {
    val s = store()
    s.habit(startedDay = "2026-12-01", cue = HabitCue.PLACE)
    HabitDay.markDone(s, "m1", "2026-12-01", light = false)
    HabitDay.rest(s, "m1", "2026-12-02")
    HabitDay.markDone(s, "m1", "2026-12-03", light = true)
    assertEquals(2, s.on("2026-12-03").streak)

    HabitDay.rest(s, "m1", "2026-12-04")
    assertEquals(2, s.on("2026-12-04").streak)
    assertEquals(2, s.on("2026-12-05").streak)
    assertEquals(0, s.on("2026-12-05").missedDaysInRow)

    HabitDay.rest(s, "m1", "2026-12-06")
    // 5th missed, 6th rest, 7th missed: the rest neither counts nor stops the run.
    assertEquals(2, s.on("2026-12-08").missedDaysInRow)
  }

  @Test fun overrideMinuteAppliesToThatDayOnlyAndBadMinuteIsIgnored() {
    val s = store()
    s.habit()
    s.putHabitDay(HabitDayRecord("m1", "2026-12-05", minute = 20 * 60))
    s.putHabitDay(HabitDayRecord("m1", "2026-12-07", minute = 1440))

    assertEquals(20 * 60, s.on("2026-12-05").startMinuteOfDay)
    assertEquals(7 * 60, s.on("2026-12-06").startMinuteOfDay)
    assertEquals(7 * 60, s.on("2026-12-07").startMinuteOfDay)
    assertNull(s.on("2026-12-06").plan)
  }

  @Test fun toggleOnALightDayGivesALightHit() {
    val s = store()
    s.habit()
    s.putHabitDay(HabitDayRecord("m1", "2026-12-05", plan = HabitPlan.LIGHT))
    HabitDay.toggle(s, "m1", "2026-12-05")
    assertTrue(s.hits("m1").single().light)
  }

  @Test fun markDoneTwiceKeepsOneRowWithTheLastLightAndTheFirstSource() {
    val s = store()
    s.habit()
    HabitDay.markDone(s, "m1", "2026-12-05", light = false, source = HitSource.PLACE)
    HabitDay.markDone(s, "m1", "2026-12-05", light = true)
    assertEquals(listOf(MinimumHitRecord("m1", "2026-12-05", HitSource.PLACE, light = true)), s.hits("m1"))
  }

  @Test fun markDoneAfterRestIsDoneAndRestKeepsMinuteAndHit() {
    val s = store()
    s.habit()
    s.putHabitDay(HabitDayRecord("m1", "2026-12-05", minute = 600))
    HabitDay.rest(s, "m1", "2026-12-05")
    assertEquals(listOf(HabitDayRecord("m1", "2026-12-05", 600, HabitPlan.REST)), s.habitDays("m1"))
    HabitDay.markDone(s, "m1", "2026-12-05", light = false)
    assertTrue(s.on("2026-12-05").doneToday)
    assertFalse(s.on("2026-12-05").resting)

    HabitDay.rest(s, "m1", "2026-12-05")
    assertEquals(1, s.hits("m1").size)
  }

  @Test fun titleIsTheRuleExceptForALightDay() {
    val s = store()
    s.habit()
    assertEquals("วิ่ง", s.on("2026-12-05").title)
    s.putHabitDay(HabitDayRecord("m1", "2026-12-05", plan = HabitPlan.LIGHT))
    assertEquals("เดิน 2 นาที", s.on("2026-12-05").title)
    HabitDay.markDone(s, "m1", "2026-12-05", light = false)
    assertEquals("วิ่ง", s.on("2026-12-05").title)
    HabitDay.markDone(s, "m1", "2026-12-05", light = true)
    assertEquals("เดิน 2 นาที", s.on("2026-12-05").title)

    s.habit(tiny = "  ")
    assertNull(s.on("2026-12-05").tiny)
    assertEquals("วิ่ง", s.on("2026-12-05").title)
  }
}
