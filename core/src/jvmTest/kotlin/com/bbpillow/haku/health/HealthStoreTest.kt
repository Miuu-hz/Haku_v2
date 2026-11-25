package com.bbpillow.haku.health

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HealthStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun allConsentOffByDefaultAndWithdrawPurgesOnlyThatType() {
    val db = openDb()
    val store = HealthStore(db)

    // All types start OFF and unconsented metrics are never persisted.
    assertTrue(store.consent().isEmpty())
    store.upsert(DailyHealthRecord("2026-11-20", sleepMinutes = 420, steps = 5000L, restingHrBpm = 62.0))
    assertTrue(store.range("2026-11-01", "2026-11-30").isEmpty())

    store.setConsent(HealthDataType.SLEEP, true)
    store.setConsent(HealthDataType.STEPS, true)
    store.setConsent(HealthDataType.RESTING_HR, true)
    assertEquals(setOf(HealthDataType.SLEEP, HealthDataType.STEPS, HealthDataType.RESTING_HR), store.consent())

    store.upsert(DailyHealthRecord("2026-11-23", sleepMinutes = 410))
    store.upsert(DailyHealthRecord("2026-11-24", sleepMinutes = 450, steps = 8200L, restingHrBpm = 59.0))

    // Withdrawing SLEEP NULLs sleep_minutes on 11-24 (keeping steps & HR) and deletes the sleep-only 11-23 row.
    store.setConsent(HealthDataType.SLEEP, false)
    assertEquals(setOf(HealthDataType.STEPS, HealthDataType.RESTING_HR), store.consent())

    val remaining = store.range("2026-11-01", "2026-11-30")
    assertEquals(
      listOf(DailyHealthRecord("2026-11-24", sleepMinutes = null, steps = 8200L, restingHrBpm = 59.0)),
      remaining,
    )
    assertNull(remaining.single().sleepMinutes)

    val rowCountFor23 = db.prepare("SELECT count(*) FROM health_daily WHERE day = '2026-11-23'").use { st ->
      st.step()
      st.getLong(0)
    }
    assertEquals(0L, rowCountFor23)
  }

  @Test fun forgetEverythingClearsHealthAndConsent() {
    val store = HealthStore(openDb())
    store.setConsent(HealthDataType.SLEEP, true)
    store.setConsent(HealthDataType.RESTING_HR, true)
    store.upsert(DailyHealthRecord("2026-11-24", sleepMinutes = 440, restingHrBpm = 61.0))
    store.upsert(DailyHealthRecord("2026-11-25", sleepMinutes = 390, restingHrBpm = 65.0))

    store.clear()

    assertTrue(store.consent().isEmpty())
    assertTrue(store.range("0000-01-01", "9999-12-31").isEmpty())
  }

  @Test fun pruneDropsDaysBeforeTheLimitOnly() {
    val store = HealthStore(openDb())
    store.setConsent(HealthDataType.SLEEP, true)
    listOf("2026-10-25", "2026-10-26", "2026-11-24").forEach { store.upsert(DailyHealthRecord(it, sleepMinutes = 400)) }
    store.prune("2026-10-26")
    assertEquals(listOf("2026-10-26", "2026-11-24"), store.range("2026-01-01", "2026-12-31").map { it.day })
  }

  @Test fun partialOrLateRecordNeverWipesAnotherType() {
    val store = HealthStore(openDb())
    store.setConsent(HealthDataType.SLEEP, true)
    store.setConsent(HealthDataType.RESTING_HR, true)
    store.upsert(DailyHealthRecord("2026-11-24", sleepMinutes = 420, restingHrBpm = 62.0))
    store.upsert(DailyHealthRecord("2026-11-24", sleepMinutes = 430)) // the pulse read failed this time
    assertEquals(62.0, store.range("2026-11-24", "2026-11-24").single().restingHrBpm)
    store.setConsent(HealthDataType.RESTING_HR, false)
    store.upsert(DailyHealthRecord("2026-11-24", restingHrBpm = 62.0)) // an older sync finishing late
    val row = store.range("2026-11-24", "2026-11-24").single()
    assertEquals(430, row.sleepMinutes)
    assertNull(row.restingHrBpm)
  }
}
