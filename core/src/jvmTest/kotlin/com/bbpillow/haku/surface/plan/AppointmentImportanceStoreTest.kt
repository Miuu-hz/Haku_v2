package com.bbpillow.haku.surface.plan

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.capture.diary.FakePlaces
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.network.ConnectionRepository
import com.bbpillow.haku.surface.memory.ForgetEverything
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.thinking.summary.FakeSummaries
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class NoOpConnections : ConnectionRepository {
  override fun add(record: ConnectionRecord) = Unit
  override fun since(fromEpochMs: Long): List<ConnectionRecord> = emptyList()
  override fun clear() = Unit
}

class AppointmentImportanceStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private fun rowCount(db: SQLiteConnection, key: String): Long =
    db.prepare("SELECT COUNT(*) FROM appointment_importance WHERE event_key = ?").use { st ->
      st.bindText(1, key)
      st.step()
      st.getLong(0)
    }

  @Test fun setGetAllUpsertAndNormalDeletesRow() {
    val db = openDb()
    val store = AppointmentImportanceStore(db)

    assertNull(store.get("101"))
    assertTrue(store.all().isEmpty())

    store.set("101", AppointmentImportance.URGENT)
    store.set("102", AppointmentImportance.IMPORTANT)

    assertEquals(AppointmentImportance.URGENT, store.get("101"))
    assertEquals(AppointmentImportance.IMPORTANT, store.get("102"))
    assertEquals(
      mapOf(
        "101" to AppointmentImportance.URGENT,
        "102" to AppointmentImportance.IMPORTANT,
      ),
      store.all(),
    )

    // Upsert replaces stored importance
    store.set("101", AppointmentImportance.IMPORTANT)
    assertEquals(AppointmentImportance.IMPORTANT, store.get("101"))
    assertEquals(1L, rowCount(db, "101"))

    // Setting NORMAL deletes the row
    store.set("101", AppointmentImportance.NORMAL)
    assertNull(store.get("101"))
    assertEquals(0L, rowCount(db, "101"))
    assertEquals(mapOf("102" to AppointmentImportance.IMPORTANT), store.all())
  }

  @Test fun clearRemovesAllRows() {
    val store = AppointmentImportanceStore(openDb())
    store.set("101", AppointmentImportance.URGENT)
    store.set("102", AppointmentImportance.IMPORTANT)

    store.clear()

    assertNull(store.get("101"))
    assertTrue(store.all().isEmpty())
  }

  @Test fun forgetEverythingClearsAppointmentImportanceStore() {
    val store = AppointmentImportanceStore(openDb())
    store.set("101", AppointmentImportance.URGENT)
    store.set("102", AppointmentImportance.IMPORTANT)

    val fs = FakeFileSystem()
    val forget = ForgetEverything(
      events = FakeEvents(emptyList()),
      places = FakePlaces(emptyList()),
      ledger = FakeLedger(),
      summaries = FakeSummaries(),
      memory = MemoryStore(fs, "/mem".toPath()),
      profile = ProfileStore(fs, "/profile.txt".toPath()),
      connections = NoOpConnections(),
      appointmentImportance = store,
    )

    forget.run()

    assertTrue(store.all().isEmpty())
  }
}
