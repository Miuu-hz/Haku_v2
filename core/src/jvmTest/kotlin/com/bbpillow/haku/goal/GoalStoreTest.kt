package com.bbpillow.haku.goal

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

class GoalStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun db(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private val goal = GoalRecord(
    id = "g1", kind = GoalKind.WORK, title = "เปิดสาขาใหม่", seasonKey = "2026-Q4",
    startsDay = "2026-10-05", endsDay = "2027-01-02", createdUtcMs = 1L, updatedUtcMs = 2L,
    reason = "โตจากร้านเดิม", weeklyHours = 13.0,
  )

  @Test fun goalStepAndReviewRoundTrip() {
    val s = GoalStore(db())
    val step1 = GoalStepRecord("s1", "g1", "หาทำเล", dueDay = "2026-11-25", delegateState = DelegateState.OPEN, sort = 1)
    val step2 = GoalStepRecord("s2", "g1", "ส่งรายงาน", doneUtcMs = 9L, delegateState = DelegateState.DELEGATED, delegateName = "พี่เอ", taskId = "t-9", sort = 2)
    s.putGoal(goal)
    s.putStep(step2)
    s.putStep(step1)
    s.putReview(WeeklyReviewRecord("2026-W49", reviewedUtcMs = 5L, skipped = false, note = "ดี"))

    assertEquals(listOf(goal), s.goals())
    assertEquals(listOf(step1, step2), s.steps("g1"), "ordered by sort")
    assertEquals(listOf(WeeklyReviewRecord("2026-W49", 5L, false, "ดี")), s.reviews())
  }

  @Test fun areaMinimumAndHitRoundTrip() {
    val s = GoalStore(db())
    val area = LifeAreaRecord("a1", "สุขภาพ", enabled = true, rate = null, source = AreaSource.SUGGESTED)
    val minimum = MinimumRecord("m1", "a1", "เดินทุกเช้า", perWeek = 3)
    s.putArea(area)
    s.putMinimum(minimum)
    s.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.CALENDAR))

    assertEquals(listOf(area), s.areas())
    assertEquals(listOf(minimum), s.minimums("a1"))
    assertEquals(listOf(MinimumHitRecord("m1", "2026-12-01", HitSource.CALENDAR)), s.hits("m1"))
  }

  @Test fun rateAndHitsCanBeUpdatedAndRemoved() {
    val s = GoalStore(db())
    s.putArea(LifeAreaRecord("a1", "ครอบครัว"))
    s.putArea(LifeAreaRecord("a1", "ครอบครัว", rate = LifeRate.CHECK, ratedUtcMs = 7L))
    s.putMinimum(MinimumRecord("m1", "a1", "กินข้าวเย็นด้วยกัน"))
    s.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.USER))
    s.putHit(MinimumHitRecord("m1", "2026-12-02", HitSource.USER))
    s.deleteHit("m1", "2026-12-01")

    assertEquals(LifeRate.CHECK, s.areas().single().rate)
    assertEquals(listOf("2026-12-02"), s.hits("m1").map { it.day })
  }

  @Test fun deletingGoalRemovesItsStepsOnly() {
    val s = GoalStore(db())
    s.putGoal(goal)
    s.putGoal(goal.copy(id = "g2", title = "อื่น"))
    s.putStep(GoalStepRecord("s1", "g1", "ก"))
    s.putStep(GoalStepRecord("s2", "g2", "ข"))

    s.deleteGoal("g1")

    assertTrue(s.steps("g1").isEmpty())
    assertEquals(listOf("s2"), s.steps("g2").map { it.id })
    assertEquals(listOf("g2"), s.goals().map { it.id })
  }

  @Test fun deletingAreaRemovesItsMinimumsAndTheirHits() {
    val s = GoalStore(db())
    s.putArea(LifeAreaRecord("a1", "สุขภาพ"))
    s.putArea(LifeAreaRecord("a2", "เพื่อน"))
    s.putMinimum(MinimumRecord("m1", "a1", "เดิน"))
    s.putMinimum(MinimumRecord("m2", "a2", "โทรหาเพื่อน"))
    s.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.USER))
    s.putHit(MinimumHitRecord("m2", "2026-12-01", HitSource.USER))

    s.deleteArea("a1")

    assertTrue(s.minimums("a1").isEmpty())
    assertTrue(s.hits("m1").isEmpty())
    assertEquals(listOf("a2"), s.areas().map { it.id })
    assertEquals(1, s.hits("m2").size)
  }

  @Test fun deletingMinimumRemovesItsHits() {
    val s = GoalStore(db())
    s.putMinimum(MinimumRecord("m1", "a1", "เดิน"))
    s.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.USER))

    s.deleteMinimum("m1")

    assertTrue(s.hits("m1").isEmpty())
    assertTrue(s.minimums("a1").isEmpty())
  }

  @Test fun weekHitCountUsesMondayStartWeek() {
    // 2026-12-01 is a Tuesday: the week is Mon 30 Nov .. Sun 6 Dec.
    val s = GoalStore(db())
    s.putMinimum(MinimumRecord("m1", "a1", "เดิน", perWeek = 3))
    listOf("2026-11-29", "2026-11-30", "2026-12-06", "2026-12-07").forEach {
      s.putHit(MinimumHitRecord("m1", it, HitSource.USER))
    }

    assertEquals(2, s.weekHitCount("m1", "2026-12-02"), "Wednesday: Mon 30 Nov and Sun 6 Dec")
    assertEquals(2, s.weekHitCount("m1", "2026-11-30"), "Monday starts the week")
    assertEquals(2, s.weekHitCount("m1", "2026-12-06"), "Sunday ends the week")
    assertEquals(1, s.weekHitCount("m1", "2026-12-07"), "Monday after the boundary starts a new week")
    assertEquals(1, s.weekHitCount("m1", "2026-11-29"), "the Sunday before is its own week")
    assertEquals(0, s.weekHitCount("other", "2026-12-02"))
  }

  @Test fun minimumRejectsOutOfRangeWeeklyCount() {
    val s = GoalStore(db())
    assertFails { s.putMinimum(MinimumRecord("m1", "a1", "เดิน", perWeek = 9)) }
    assertTrue(s.minimums("a1").isEmpty())
  }

  @Test fun clearEmptiesEveryTable() {
    val s = GoalStore(db())
    s.putGoal(goal)
    s.putStep(GoalStepRecord("s1", "g1", "ก"))
    s.putArea(LifeAreaRecord("a1", "สุขภาพ"))
    s.putMinimum(MinimumRecord("m1", "a1", "เดิน"))
    s.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.USER))
    s.putReview(WeeklyReviewRecord("2026-W49", skipped = true))

    s.clear()

    assertTrue(s.goals().isEmpty())
    assertTrue(s.steps("g1").isEmpty())
    assertTrue(s.areas().isEmpty())
    assertTrue(s.minimums("a1").isEmpty())
    assertTrue(s.hits("m1").isEmpty())
    assertTrue(s.reviews().isEmpty())
  }

  @Test fun deleteReviewRemovesOnlyThatWeek() {
    val s = GoalStore(db())
    s.putReview(WeeklyReviewRecord("2026-W48"))
    s.putReview(WeeklyReviewRecord("2026-W49"))
    s.deleteReview("2026-W48")
    assertEquals(listOf("2026-W49"), s.reviews().map { it.weekKey })
  }
}
