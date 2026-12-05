package com.bbpillow.haku.surface.memory

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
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

/** PDPA s.30 export and transparency counts include block pages, categories, todos, and toggles. */
class PdpaPageExportTest {
  private val tz = 420
  private val fs = FakeFileSystem()
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private var n = 0
  private val files = MemoryStore(fs, "/mem".toPath()) { "r${++n}" }
  private val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(setOf("กาแฟ"))))
  private val memory = IndexedMemoryRepository(files, index)
  private val events = CaptureEventStore(db)
  private val places = PlaceStore(db)
  private val ledger = DiaryLedgerStore(db)
  private val summaries = EveningSummaryStore(fs, "/summaries".toPath())
  private val profile = ProfileStore(fs, "/profile.txt".toPath())
  private val diary = DiaryComposer(events, places, memory, ledger)
  private val connections = ConnectionStore(db)
  private val pages = PageStore(db)
  private val at = 1_790_121_600_000L
  private val forget = ForgetEverything(events, places, ledger, summaries, memory, profile, connections, pages = pages)
  private val presenter = TransparencyPresenter(memory, forget, connections, tz, diary, places, TaskStore(db), pages = pages) { at }

  @AfterTest fun close() = db.close()

  @Test fun exportIncludesPageTitleCategoryTagsTodosAndToggle() {
    pages.putCategory(CategoryRecord("c-root", name = "งาน", sort = 1024.0, createdUtcMs = at))
    pages.putCategory(CategoryRecord("c-child", parentId = "c-root", name = "ไตรมาส 4", sort = 2048.0, createdUtcMs = at))
    pages.putPage(
      PageRecord(
        id = "p-1",
        kind = PageKind.NOTE,
        categoryId = "c-child",
        title = "แผนเปิดตัวสินค้า",
        tags = listOf("สำคัญ", "สินค้า"),
        aiExternal = false,
        createdUtcMs = at,
        updatedUtcMs = at,
      ),
    )
    pages.putBlocks(
      "p-1",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "p-1", sort = 1024.0, type = BlockType.H1, text = "ภาพรวม", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b2", "p-1", sort = 2048.0, type = BlockType.TODO, text = "ตรวจสต็อก", checked = false, updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b3", "p-1", sort = 3072.0, type = BlockType.TODO, text = "ส่งอีเมล", checked = true, updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b4", "p-1", sort = 4096.0, type = BlockType.TOGGLE, text = "รายละเอียด", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b5", "p-1", parentId = "b4", sort = 5120.0, type = BlockType.TEXT, text = "นัดประชุมพรุ่งนี้", updatedUtcMs = at)),
      ),
    )

    val state = presenter.load()
    assertEquals(1, state.pageCount)
    assertEquals(5, state.blockCount)
    assertEquals("หน้า 1 · บล็อก 5", state.pagesSummary)

    val md = presenter.exportMarkdown()
    assertTrue("## หน้า" in md, md)
    assertTrue("### แผนเปิดตัวสินค้า" in md, md)
    assertTrue("งาน / ไตรมาส 4" in md, md)
    assertTrue("สำคัญ, สินค้า" in md, md)
    assertTrue("# ภาพรวม" in md, md)
    assertTrue("- [ ] ตรวจสต็อก" in md, md)
    assertTrue("- [x] ส่งอีเมล" in md, md)
    assertTrue("<details>" in md, md)
    assertTrue("<summary>รายละเอียด</summary>" in md, md)
    assertTrue("นัดประชุมพรุ่งนี้" in md, md)
    assertTrue("</details>" in md, md)
  }
}
