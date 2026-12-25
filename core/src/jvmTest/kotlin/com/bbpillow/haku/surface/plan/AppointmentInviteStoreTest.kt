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
import androidx.sqlite.execSQL
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class NoOpInviteConnections : ConnectionRepository {
  override fun add(record: ConnectionRecord) = Unit
  override fun since(fromEpochMs: Long): List<ConnectionRecord> = emptyList()
  override fun clear() = Unit
}

class AppointmentInviteStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun addTaskIdsForIsolatesEventsAndIgnoresDuplicates() {
    val store = AppointmentInviteStore(openDb())

    assertTrue(store.taskIdsFor("event-1").isEmpty())

    store.add("event-1", "task-a")
    store.add("event-1", "task-b")
    store.add("event-1", "task-a")
    store.add("event-2", "task-c")

    assertEquals(listOf("task-a", "task-b"), store.taskIdsFor("event-1"))
    assertEquals(listOf("task-c"), store.taskIdsFor("event-2"))
    assertTrue(store.taskIdsFor("event-3").isEmpty())
  }

  @Test fun clearRemovesAllLinks() {
    val store = AppointmentInviteStore(openDb())
    store.add("event-1", "task-a")
    store.add("event-2", "task-b")

    store.clear()

    assertTrue(store.taskIdsFor("event-1").isEmpty())
    assertTrue(store.taskIdsFor("event-2").isEmpty())
  }

  @Test fun forgetEverythingClearsAppointmentInviteStore() {
    val store = AppointmentInviteStore(openDb())
    store.add("event-1", "task-a")
    store.add("event-2", "task-b")

    val fs = FakeFileSystem()
    val forget = ForgetEverything(
      events = FakeEvents(emptyList()),
      places = FakePlaces(emptyList()),
      ledger = FakeLedger(),
      summaries = FakeSummaries(),
      memory = MemoryStore(fs, "/mem".toPath()),
      profile = ProfileStore(fs, "/profile.txt".toPath()),
      connections = NoOpInviteConnections(),
      appointmentInvites = store,
    )

    forget.run()

    assertTrue(store.taskIdsFor("event-1").isEmpty())
    assertTrue(store.taskIdsFor("event-2").isEmpty())
  }

  @Test fun migratesLegacyTableWithoutEmailColumnAndStoresEmail() {
    val db = openDb()
    db.execSQL(
      "CREATE TABLE appointment_invites(" +
        "event_key TEXT NOT NULL, " +
        "task_id TEXT NOT NULL, " +
        "PRIMARY KEY(event_key, task_id))",
    )
    db.execSQL("INSERT INTO appointment_invites(event_key, task_id) VALUES('event-legacy', 'task-legacy')")

    val store = AppointmentInviteStore(db)
    assertEquals(listOf("task-legacy"), store.taskIdsFor("event-legacy"))
    assertNull(store.emailFor("task-legacy"))

    store.add("event-legacy", "task-legacy", "legacy@example.com")
    assertEquals("legacy@example.com", store.emailFor("task-legacy"))

    store.add("event-1", "task-mail", "  alice@example.com  ")
    store.add("event-1", "task-blank", "   ")
    store.add("event-1", "task-mail", null) // does not wipe existing email
    assertEquals("alice@example.com", store.emailFor("task-mail"))
    assertNull(store.emailFor("task-blank"))
    assertNull(store.emailFor("missing-task"))

    store.clear()
    assertNull(store.emailFor("task-mail"))
    assertNull(store.emailFor("task-legacy"))
  }

  @Test fun allReturnsAllLinksWithEmailAndClearEmptiesIt() {
    val store = AppointmentInviteStore(openDb())
    assertTrue(store.all().isEmpty())

    store.add("event-1", "task-a", "alice@example.com")
    store.add("event-2", "task-b", null)

    assertEquals(
      listOf(
        AppointmentInviteRecord("event-1", "task-a", "alice@example.com"),
        AppointmentInviteRecord("event-2", "task-b", null),
      ),
      store.all(),
    )

    store.clear()
    assertTrue(store.all().isEmpty())
  }
}
