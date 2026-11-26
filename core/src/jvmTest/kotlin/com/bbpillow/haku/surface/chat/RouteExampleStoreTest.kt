package com.bbpillow.haku.surface.chat

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.surface.memory.ForgetEverything
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class RouteExampleStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun saveListRoundTripsNewestFirstIgnoresBlankAndHandlesSqlChars() {
    val db = openDb()
    val store = RouteExampleStore(db)
    store.save(RouteExampleRecord("   ", ChatRoute.DIARY, 100L))
    store.save(RouteExampleRecord("  คำถามแรก  ", ChatRoute.DIARY, 100L))
    val sqlQuestion = "'; DROP TABLE route_examples; --"
    store.save(RouteExampleRecord(sqlQuestion, ChatRoute.GENERAL, 200L))

    val listed = store.list()
    assertEquals(
      listOf(
        RouteExampleRecord(sqlQuestion, ChatRoute.GENERAL, 200L),
        RouteExampleRecord("คำถามแรก", ChatRoute.DIARY, 100L),
      ),
      listed,
    )
  }

  @Test fun resavingSameTrimmedQuestionUpdatesExistingRowWithoutDuplicate() {
    val db = openDb()
    val store = RouteExampleStore(db)
    store.save(RouteExampleRecord("กาแฟร้านนี้ดีไหม", ChatRoute.GENERAL, 100L))
    store.save(RouteExampleRecord("  กาแฟร้านนี้ดีไหม  ", ChatRoute.DIARY, 300L))

    val listed = store.list()
    assertEquals(listOf(RouteExampleRecord("กาแฟร้านนี้ดีไหม", ChatRoute.DIARY, 300L)), listed)
  }

  @Test fun savingMoreThan200RetainsStrictlyNewest200AndEvictsOldest() {
    val db = openDb()
    val store = RouteExampleStore(db)
    for (i in 1..210) {
      store.save(RouteExampleRecord("q-$i", if (i % 2 == 0) ChatRoute.DIARY else ChatRoute.GENERAL, i.toLong()))
    }
    val listed = store.list()
    assertEquals(RouteExampleStore.MAX_EXAMPLES, listed.size)
    assertEquals(210L, listed.first().atEpochMs)
    assertEquals("q-210", listed.first().question)
    assertEquals(11L, listed.last().atEpochMs)
    assertEquals("q-11", listed.last().question)
    assertTrue(listed.none { it.atEpochMs <= 10L })
  }

  @Test fun invalidRouteRowsAreSkippedAndClearEmptiesTable() {
    val db = openDb()
    val store = RouteExampleStore(db)
    store.save(RouteExampleRecord("q-valid", ChatRoute.DIARY, 10L))
    db.execSQL("INSERT INTO route_examples(question, route, at_ms) VALUES('q-bad', 'UNKNOWN', 20)")

    assertEquals(listOf(RouteExampleRecord("q-valid", ChatRoute.DIARY, 10L)), store.list())

    store.clear()
    assertTrue(store.list().isEmpty())
  }

  @Test fun forgetEverythingClearsStoredUserExamples() {
    val db = openDb()
    val fs = FakeFileSystem()
    val store = RouteExampleStore(db)
    store.save(RouteExampleRecord("ฉันไปไหนมา", ChatRoute.DIARY, 100L))
    store.save(RouteExampleRecord("ท้องฟ้าสีอะไร", ChatRoute.GENERAL, 200L))
    assertEquals(2, store.list().size)

    var n = 0
    val memory = IndexedMemoryRepository(MemoryStore(fs, "/mem".toPath()) { "r${++n}" }, SearchIndexStore(db, TextPipeline(DictionarySegmenter(emptySet()))))
    ForgetEverything(
      events = CaptureEventStore(db),
      places = PlaceStore(db),
      ledger = DiaryLedgerStore(db),
      summaries = EveningSummaryStore(fs, "/s".toPath()),
      memory = memory,
      profile = ProfileStore(fs, "/profile.txt".toPath()),
      connections = ConnectionStore(db),
      routeExamples = store,
    ).run()

    assertTrue(store.list().isEmpty())
  }
}
