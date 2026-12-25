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

  private val d8 = 1_788_800_400_000L // 2026-09-08 00:00 +07
  private val h = 3_600_000L
  private fun DailyStepStore.on8(hour: Int, raw: Long, boot: Long = 1L) = recordReading("2026-09-08", d8, d8 + hour * h, raw, boot)

  @Test fun rebootStartsTheCounterAgainEvenWhenItAlreadyPassedTheLastReading() {
    val store = store()
    assertEquals(0L, store.on8(8, 1_000)) // steps before Haku are not credited
    assertEquals(500L, store.on8(9, 1_500))
    assertEquals(800L, store.on8(10, 300, boot = 2))
    assertEquals(2_800L, store.on8(13, 2_000, boot = 3))
  }

  @Test fun stepsAcrossMidnightAreSharedByTime() {
    val store = store()
    store.on8(9, 1_000)
    // 15 h on the 8th, 15 min on the 9th: nearly all of a day's walk stays on the day it was walked
    val on9 = store.recordReading("2026-09-09", d8 + 24 * h, d8 + 24 * h + h / 4, 7_100, 1)
    assertEquals(100L, on9)
    assertEquals(6_000L, store.forDay("2026-09-08"))
  }

  @Test fun longGapCreditsOnlyTodaysShare() {
    val store = store()
    store.on8(0, 0)
    assertEquals(1_000L, store.recordReading("2026-09-11", d8 + 72 * h, d8 + 80 * h, 10_000, 1))
    assertEquals(0L, store.forDay("2026-09-08"))
  }

  @Test fun clearAndPrune() {
    val store = store()
    store.on8(8, 1_000)
    store.on8(9, 1_400)
    store.prune("2026-09-08")
    assertEquals(400L, store.forDay("2026-09-08"))
    store.prune("2026-09-09")
    assertEquals(0L, store.forDay("2026-09-08"))
    store.clear()
    assertEquals(0L, store.on8(10, 1_600)) // anchors again instead of replaying
  }

  @Test fun allReturnsDaysInOrderAndClearEmptiesIt() {
    val store = store()
    assertEquals(emptyList(), store.all())
    store.on8(8, 1_000)
    store.on8(9, 1_400)
    store.recordReading("2026-09-09", d8 + 24 * h, d8 + 25 * h, 2_000, 1)

    assertEquals(
      listOf(
        DailyStepRecord("2026-09-08", 963L), // 400 + the part of the 600 walked before midnight (15 of 16 h)
        DailyStepRecord("2026-09-09", 37L),
      ),
      store.all(),
    )

    store.clear()
    assertEquals(emptyList(), store.all())
  }
}
