package com.bbpillow.haku.health

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadinessCalculatorTest {
  @Test fun scoreReturnsNullWithInsufficientBaseline() {
    val today = DailyHealthRecord(day = "2026-11-25", sleepMinutes = 420, restingHrBpm = 60.0)
    val twoDays = listOf(
      DailyHealthRecord("2026-11-23", sleepMinutes = 430, restingHrBpm = 60.0),
      DailyHealthRecord("2026-11-24", sleepMinutes = 440, restingHrBpm = 61.0),
    )

    assertNull(ReadinessCalculator.compute(null, twoDays, YesterdayLoadInput()))
    assertNull(ReadinessCalculator.compute(DailyHealthRecord("2026-11-25"), baselineDays(5), YesterdayLoadInput()))
    assertNull(ReadinessCalculator.compute(today, twoDays, YesterdayLoadInput()))

    // Today's day inside history must not count as a prior baseline day.
    assertNull(ReadinessCalculator.compute(today, twoDays + today, YesterdayLoadInput()))

    // Today only has SLEEP, while prior history only has STEPS -> no comparable metric.
    val sleepOnlyToday = DailyHealthRecord(day = "2026-11-25", sleepMinutes = 420)
    val stepsOnlyHistory = (20..24).map { DailyHealthRecord("2026-11-$it", steps = 6000L) }
    assertNull(ReadinessCalculator.compute(sleepOnlyToday, stepsOnlyHistory, YesterdayLoadInput()))
  }

  @Test fun lowSleepAndHighHrLowerScoreWithThaiReasons() {
    val history = baselineDays(14, sleepMinutes = 450, restingHrBpm = 60.0)
    val normalToday = DailyHealthRecord(day = "2026-11-25", sleepMinutes = 450, restingHrBpm = 60.0)
    val strainedToday = DailyHealthRecord(day = "2026-11-25", sleepMinutes = 300, restingHrBpm = 72.0)

    val normal = assertNotNull(ReadinessCalculator.compute(normalToday, history, YesterdayLoadInput()))
    val strained = assertNotNull(ReadinessCalculator.compute(strainedToday, history, YesterdayLoadInput()))

    assertTrue(normal.score in 0..100)
    assertTrue(strained.score in 0..100)
    assertTrue(strained.score < normal.score, "expected strained (${strained.score}) < normal (${normal.score})")
    assertEquals(setOf(HealthDataType.SLEEP, HealthDataType.RESTING_HR), strained.availableTypes)
    assertTrue(strained.reasons.isNotEmpty())
    assertTrue(strained.reasons.any { "นอน" in it && "น้อยกว่าปกติ" in it })
    assertTrue(strained.reasons.any { "ชีพจรขณะพัก" in it && "สูงกว่าปกติ" in it })
  }

  @Test fun reasonsNeverContainDiagnosisWords() {
    val expectedForbidden = setOf("โรค", "ป่วย", "วินิจฉัย", "ผิดปกติ", "หัวใจเต้นผิดจังหวะ", "ซึมเศร้า")
    assertEquals(expectedForbidden, ReadinessCalculator.FORBIDDEN_WORDS)

    val history = baselineDays(14, sleepMinutes = 450, steps = 7000L, restingHrBpm = 60.0)
    val cases = listOf(
      DailyHealthRecord("2026-11-25", sleepMinutes = 180, steps = 1200L, restingHrBpm = 110.0) to YesterdayLoadInput(600, 5),
      DailyHealthRecord("2026-11-25", sleepMinutes = 600, steps = 16000L, restingHrBpm = 45.0) to YesterdayLoadInput(0, 0),
      DailyHealthRecord("2026-11-25", sleepMinutes = 450, steps = 7000L, restingHrBpm = 60.0) to YesterdayLoadInput(120, 1),
      DailyHealthRecord("2026-11-25", sleepMinutes = 300) to YesterdayLoadInput(480, 3),
    )

    for ((today, load) in cases) {
      val out = assertNotNull(ReadinessCalculator.compute(today, history, load))
      assertTrue(out.reasons.isNotEmpty())
      for (reason in out.reasons) {
        for (word in ReadinessCalculator.FORBIDDEN_WORDS) {
          assertFalse(word in reason, "forbidden word '$word' appeared in '$reason'")
        }
      }
    }
  }

  @Test fun yesterdayHeavyLoadAdjustsScore() {
    val history = baselineDays(14, sleepMinutes = 450, restingHrBpm = 60.0)
    val today = DailyHealthRecord(day = "2026-11-25", sleepMinutes = 450, restingHrBpm = 60.0)

    val light = assertNotNull(
      ReadinessCalculator.compute(today, history, YesterdayLoadInput(awayFromHomeMinutes = 60, appointmentCount = 0)),
    )
    val heavy = assertNotNull(
      ReadinessCalculator.compute(today, history, YesterdayLoadInput(awayFromHomeMinutes = 600, appointmentCount = 4)),
    )

    assertTrue(heavy.score < light.score, "expected heavy load (${heavy.score}) < light load (${light.score})")
    assertTrue(heavy.reasons.any { "เมื่อวาน" in it })
  }

  private fun baselineDays(
    count: Int,
    sleepMinutes: Int? = 450,
    steps: Long? = null,
    restingHrBpm: Double? = 60.0,
  ): List<DailyHealthRecord> = (1..count).map { i ->
    DailyHealthRecord(
      day = "2026-11-${i.toString().padStart(2, '0')}",
      sleepMinutes = sleepMinutes,
      steps = steps,
      restingHrBpm = restingHrBpm,
    )
  }
}
