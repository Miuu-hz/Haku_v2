package com.bbpillow.haku.surface.memory

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.SyntheticWeek
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemory
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.VectorRecord
import com.bbpillow.haku.memory.index.VectorStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageStore
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.task.TaskStore
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/** PDPA s.33: forget-everything removes pages, blocks, categories, and PAGE index/vector rows. */
class ForgetPagesTest {
  private val tz = SyntheticWeek.TZ_OFFSET_MIN
  private val fs = FakeFileSystem()
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private var n = 0
  private val files = MemoryStore(fs, "/mem".toPath()) { "r${++n}" }
  private val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(setOf("กาแฟ", "แผน", "งาน"))))
  private val vectors = VectorStore(db)
  private val memory = IndexedMemoryRepository(files, index, vectors)
  private val events = CaptureEventStore(db)
  private val places = PlaceStore(db)
  private val ledger = DiaryLedgerStore(db)
  private val summaries = EveningSummaryStore(fs, "/summaries".toPath())
  private val profile = ProfileStore(fs, "/profile.txt".toPath())
  private val diary = DiaryComposer(events, places, memory, ledger)
  private val connections = ConnectionStore(db)
  private val tasks = TaskStore(db)
  private val pages = PageStore(db)
  private val pageIndexer = PageIndexer(pages, index, vectors)
  private val at = 1_790_121_600_000L
  private val forgetAll = ForgetEverything(
    events = events,
    places = places,
    ledger = ledger,
    summaries = summaries,
    memory = memory,
    profile = profile,
    connections = connections,
    tasks = tasks,
    pages = pages,
  )
  private val presenter = TransparencyPresenter(
    memory = memory,
    forgetAll = forgetAll,
    connections = connections,
    tzOffsetMinutes = tz,
    diary = diary,
    places = places,
    tasks = tasks,
    pages = pages,
  ) { at }

  @AfterTest fun close() = db.close()

  @Test fun forgetEverythingRemovesPagesBlocksAndPageIndexRecords() {
    pages.putCategory(CategoryRecord("cat-1", name = "งาน", sort = 1024.0, createdUtcMs = at))
    pages.putPage(PageRecord("p-1", PageKind.NOTE, categoryId = "cat-1", title = "แผนร้านกาแฟ", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks(
      "p-1",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b-1", "p-1", sort = 1024.0, type = BlockType.H1, text = "หัวข้อ", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b-2", "p-1", sort = 2048.0, type = BlockType.TODO, text = "ชงกาแฟ", updatedUtcMs = at)),
      ),
    )
    pageIndexer.reindex("p-1")
    vectors.upsert(
      listOf(
        VectorRecord(
          IndexedMemory(MemoryRef(MemoryLevel.PAGE, "p-1", "b-1"), Provenance.USER_TYPED, at),
          model = "m1",
          vector = floatArrayOf(1f, 0f),
        ),
      ),
    )

    assertEquals(1, index.search(SearchQueryInput("กาแฟ", levels = setOf(MemoryLevel.PAGE))).size)
    assertEquals(1, vectors.count())
    assertEquals("หน้า 1 · บล็อก 2", presenter.load().pagesSummary)

    val after = presenter.forgetEverything()

    assertTrue(pages.categories().isEmpty())
    assertTrue(pages.pages().isEmpty())
    assertTrue(pages.blocks("p-1").isEmpty())
    val blockRows = db.prepare("SELECT count(*) FROM blocks").use { it.step(); it.getLong(0) }
    assertEquals(0L, blockRows)
    assertEquals(0, index.count())
    assertEquals(0, vectors.count())
    assertTrue(index.search(SearchQueryInput("กาแฟ", levels = setOf(MemoryLevel.PAGE))).isEmpty())
    assertEquals(0, after.pageCount)
    assertEquals(0, after.blockCount)
    assertEquals("หน้า 0 · บล็อก 0", after.pagesSummary)
    val freePages = db.prepare("PRAGMA freelist_count").use { it.step(); it.getLong(0) }
    assertEquals(0L, freePages)
  }

  @Test fun forgetEverythingRemovesSummaryPagesAndPageSummaryBlocks() {
    pages.putCategory(CategoryRecord("cat-1", name = "งาน", sort = 1024.0, createdUtcMs = at))
    pages.putPage(PageRecord("p-1", PageKind.NOTE, categoryId = "cat-1", title = "แผน", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-1", listOf(BlockWriteOp.Upsert(BlockRecord("b-1", "p-1", sort = 1024.0, type = BlockType.TEXT, text = "ชงกาแฟ", updatedUtcMs = at))))
    val layered = com.bbpillow.haku.page.summary.LayeredSummaries(pages)
    layered.applyMarks(layered.plan(), at) { "id${++n}" }
    layered.writePageSummary("p-1", layered.fingerprintOf("p-1")!!, "สรุปแผน", at) { "id${++n}" }
    assertTrue(pages.pages().any { it.kind == PageKind.SUMMARY })

    presenter.forgetEverything()

    assertTrue(pages.pages().isEmpty())
    val blockRows = db.prepare("SELECT count(*) FROM blocks").use { it.step(); it.getLong(0) }
    assertEquals(0L, blockRows)
  }
}
