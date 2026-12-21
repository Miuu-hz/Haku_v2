package com.bbpillow.haku.thinking.prep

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
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class NoOpConnections : ConnectionRepository {
  override fun add(record: ConnectionRecord) = Unit
  override fun since(fromEpochMs: Long): List<ConnectionRecord> = emptyList()
  override fun clear() = Unit
}

class SuggestionSnoozeStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun snoozeRespectsExpiryBoundaryAndUpsert() {
    val store = SuggestionSnoozeStore(openDb())
    val base = 1_700_000_000_000L
    val until = base + SuggestionSnoozeStore.DEFAULT_SNOOZE_MS

    store.snooze("task:a", until)
    store.snooze("task:b", base + 1_000L)

    assertEquals(setOf("task:a", "task:b"), store.activeKeys(base))
    assertEquals(setOf("task:a"), store.activeKeys(base + 1_000L))
    assertEquals(setOf("task:a"), store.activeKeys(until - 1L))
    assertTrue(store.activeKeys(until).isEmpty())
    assertTrue(store.activeKeys(until + 1L).isEmpty())

    // Upsert replaces expiry
    store.snooze("task:a", until + 5_000L)
    assertEquals(setOf("task:a"), store.activeKeys(until))
    assertTrue(store.activeKeys(until + 5_000L).isEmpty())
  }

  @Test fun clearRemovesAllRows() {
    val store = SuggestionSnoozeStore(openDb())
    store.snooze("task:a", 10_000L)
    store.snooze("task:b", 20_000L)

    store.clear()

    assertTrue(store.activeKeys(0L).isEmpty())
  }

  @Test fun forgetEverythingClearsSnoozeStore() {
    val store = SuggestionSnoozeStore(openDb())
    store.snooze("task:keep-me-gone", Long.MAX_VALUE)

    val fs = FakeFileSystem()
    val forget = ForgetEverything(
      events = FakeEvents(emptyList()),
      places = FakePlaces(emptyList()),
      ledger = FakeLedger(),
      summaries = FakeSummaries(),
      memory = MemoryStore(fs, "/mem".toPath()),
      profile = ProfileStore(fs, "/profile.txt".toPath()),
      connections = NoOpConnections(),
      suggestionSnoozes = store,
    )

    forget.run()

    assertTrue(store.activeKeys(0L).isEmpty())
  }
}
