package com.bbpillow.haku.capture

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScreenTimeStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun store(): ScreenTimeStore =
    ScreenTimeStore(BundledSQLiteDriver().open(":memory:").also(opened::add))

  @Test fun screenTimeAggregatesByCategoryAndClearEmptiesStore() {
    val store = store()
    val day = "2026-09-08"

    store.replaceDay(
      day,
      listOf(
        ScreenTimeTotalRecord(day, ScreenTimeCategory.SOCIAL, 120_000L),
        ScreenTimeTotalRecord(day, ScreenTimeCategory.SOCIAL, 180_000L),
        ScreenTimeTotalRecord(day, ScreenTimeCategory.WORK, 600_000L),
        ScreenTimeTotalRecord(day, ScreenTimeCategory.GAMES, 0L),
      ),
    )

    val loaded = store.forDay(day)
    assertEquals(
      listOf(
        ScreenTimeTotalRecord(day, ScreenTimeCategory.WORK, 600_000L),
        ScreenTimeTotalRecord(day, ScreenTimeCategory.SOCIAL, 300_000L),
      ),
      loaded,
    )

    store.clear()
    assertTrue(store.forDay(day).isEmpty())
  }

  @Test fun replaceDayOverwritesOnlyThatDay() {
    val store = store()
    store.replaceDay("2026-09-08", listOf(ScreenTimeTotalRecord("2026-09-08", ScreenTimeCategory.MEDIA, 100_000L)))
    store.replaceDay("2026-09-09", listOf(ScreenTimeTotalRecord("2026-09-09", ScreenTimeCategory.MAPS, 200_000L)))

    store.replaceDay("2026-09-08", listOf(ScreenTimeTotalRecord("2026-09-08", ScreenTimeCategory.NEWS, 50_000L)))

    assertEquals(listOf(ScreenTimeTotalRecord("2026-09-08", ScreenTimeCategory.NEWS, 50_000L)), store.forDay("2026-09-08"))
    assertEquals(listOf(ScreenTimeTotalRecord("2026-09-09", ScreenTimeCategory.MAPS, 200_000L)), store.forDay("2026-09-09"))
  }

  @Test fun allReturnsEveryDayOrderedByDayThenDurationAndClearEmptiesIt() {
    val store = store()
    assertTrue(store.all().isEmpty())

    store.replaceDay(
      "2026-09-09",
      listOf(
        ScreenTimeTotalRecord("2026-09-09", ScreenTimeCategory.SOCIAL, 100_000L),
        ScreenTimeTotalRecord("2026-09-09", ScreenTimeCategory.WORK, 300_000L),
      ),
    )
    store.replaceDay("2026-09-08", listOf(ScreenTimeTotalRecord("2026-09-08", ScreenTimeCategory.MEDIA, 200_000L)))

    assertEquals(
      listOf(
        ScreenTimeTotalRecord("2026-09-08", ScreenTimeCategory.MEDIA, 200_000L),
        ScreenTimeTotalRecord("2026-09-09", ScreenTimeCategory.WORK, 300_000L),
        ScreenTimeTotalRecord("2026-09-09", ScreenTimeCategory.SOCIAL, 100_000L),
      ),
      store.all(),
    )

    store.clear()
    assertTrue(store.all().isEmpty())
  }
}
