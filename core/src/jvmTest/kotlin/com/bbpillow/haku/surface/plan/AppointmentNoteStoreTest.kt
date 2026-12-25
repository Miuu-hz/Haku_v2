package com.bbpillow.haku.surface.plan

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.capture.diary.FakePlaces
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.network.ConnectionRepository
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.PageStore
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

private class NoOpNoteConnections : ConnectionRepository {
  override fun add(record: ConnectionRecord) = Unit
  override fun since(fromEpochMs: Long): List<ConnectionRecord> = emptyList()
  override fun clear() = Unit
}

class AppointmentNoteStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun linkLookupRelinkUnlinkAndClear() {
    val store = AppointmentNoteStore(openDb())

    assertNull(store.pageIdFor("event-1"))

    store.link("event-1", "page-1")
    store.link("event-2", "page-2")
    assertEquals("page-1", store.pageIdFor("event-1"))
    assertEquals("page-2", store.pageIdFor("event-2"))

    store.link("event-1", "page-1-new")
    assertEquals("page-1-new", store.pageIdFor("event-1"))

    store.unlink("event-1")
    assertNull(store.pageIdFor("event-1"))
    assertEquals("page-2", store.pageIdFor("event-2"))

    store.clear()
    assertNull(store.pageIdFor("event-2"))
  }

  @Test fun forgetEverythingClearsLinksAndPages() {
    val db = openDb()
    val noteStore = AppointmentNoteStore(db)
    val pageStore = PageStore(db)
    val built = AppointmentNotePage.build(
      pageId = "page-meeting",
      appointmentTitle = "ประชุมวางแผน",
      day = "2026-12-25",
      noteText = "จดประเด็นสำคัญ",
      nowUtcMs = 1_000L,
      newBlockId = { "block-1" },
    )
    pageStore.putPage(built.page)
    pageStore.putBlocks(built.page.id, built.blocks.map { BlockWriteOp.Upsert(it) })
    noteStore.link("event-1", built.page.id)

    val fs = FakeFileSystem()
    val forget = ForgetEverything(
      events = FakeEvents(emptyList()),
      places = FakePlaces(emptyList()),
      ledger = FakeLedger(),
      summaries = FakeSummaries(),
      memory = MemoryStore(fs, "/mem".toPath()),
      profile = ProfileStore(fs, "/profile.txt".toPath()),
      connections = NoOpNoteConnections(),
      pages = pageStore,
      appointmentNotes = noteStore,
    )

    forget.run()

    assertNull(noteStore.pageIdFor("event-1"))
    assertNull(pageStore.page("page-meeting"))
    assertTrue(pageStore.pages(null).isEmpty())
  }

  @Test fun allReturnsAllLinksAndClearEmptiesIt() {
    val store = AppointmentNoteStore(openDb())
    assertTrue(store.all().isEmpty())

    store.link("event-1", "page-1")
    store.link("event-2", "page-2")
    assertEquals(
      listOf(
        AppointmentNoteRecord("event-1", "page-1"),
        AppointmentNoteRecord("event-2", "page-2"),
      ),
      store.all(),
    )

    store.unlink("event-1")
    assertEquals(listOf(AppointmentNoteRecord("event-2", "page-2")), store.all())

    store.clear()
    assertTrue(store.all().isEmpty())
  }
}
