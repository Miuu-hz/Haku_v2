package com.bbpillow.haku.capture

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DailyStepStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun store(): DailyStepStore =
    DailyStepStore(BundledSQLiteDriver().open(":memory:").also(opened::add))

  @Test fun stepCounterHandlesRebootAndMidnightRollover() {
    val store = store()

    // First reading anchors the baseline without attributing pre-install boot steps.
    assertEquals(0L, store.recordReading("2026-09-08", cumulativeSensorSteps = 1_000L, bootCountOrUptimeMs = 1L))
    assertEquals(500L, store.recordReading("2026-09-08", cumulativeSensorSteps = 1_500L, bootCountOrUptimeMs = 1L))

    // Device rebooted: sensor reset to 0 and climbed to 300 (< lastRaw = 1500), so 300 is added as new delta.
    assertEquals(800L, store.recordReading("2026-09-08", cumulativeSensorSteps = 300L, bootCountOrUptimeMs = 2L))
    assertEquals(800L, store.forDay("2026-09-08"))

    // Midnight rollover: sensor kept counting without reboot (300 -> 550), so +250 lands on the new day.
    assertEquals(250L, store.recordReading("2026-09-09", cumulativeSensorSteps = 550L, bootCountOrUptimeMs = 2L))
    assertEquals(800L, store.forDay("2026-09-08"))
    assertEquals(250L, store.forDay("2026-09-09"))
  }

  @Test fun absentDayReturnsZeroAndClearResetsState() {
    val store = store()
    assertEquals(0L, store.forDay("2026-09-08"))

    store.recordReading("2026-09-08", 1_000L, 10_000L)
    store.recordReading("2026-09-08", 1_400L, 20_000L)
    assertEquals(400L, store.forDay("2026-09-08"))

    store.clear()
    assertEquals(0L, store.forDay("2026-09-08"))
    // After clear, the next reading re-anchors instead of replaying pre-clear deltas.
    assertEquals(0L, store.recordReading("2026-09-08", 1_600L, 30_000L))
  }

  @Test fun uptimeDropDetectsRebootEvenWhenStepsExceedLastRaw() {
    val store = store()
    store.recordReading("2026-09-08", 100L, 50_000L)
    store.recordReading("2026-09-08", 400L, 90_000L)
    // Rebooted (uptime dropped from 90_000 to 15_000) and already walked 600 steps (> lastRaw 400).
    assertEquals(900L, store.recordReading("2026-09-08", 600L, 15_000L))
  }
}
