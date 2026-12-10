package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.action.NotesSearchActionHandler
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.ExportPageRecord
import com.bbpillow.haku.memory.MemoryExport
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.memory.index.VectorStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/**
 * B9 regression: a page with `aiExternal = false` never leaves the device. One test per way page content can reach an
 * external provider; PDPA export to the user themself is the one deliberate exception.
 */
class LockedPageNeverLeavesTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val pages = PageStore(db)
  private val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(setOf("โปรเจกต์", "ลับ", "เปิด"))))
  private val at = 1_790_121_600_000L
  private val secret = "เลขบัญชีลับของฉัน"

  @AfterTest fun close() = db.close()

  private fun page(id: String, external: Boolean, text: String) {
    pages.putPage(PageRecord(id, title = "โปรเจกต์$id", aiExternal = external, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("b-$id", id, sort = 1024.0, text = text, updatedUtcMs = at))))
  }

  private fun reindex() = PageIndexer(pages, index, VectorStore(db)).reindexAll()

  @Test fun externalContextSkipsLockedPagesAndCountsThem() {
    page("locked", false, secret)
    page("open", true, "สรุปทั่วไป")
    val out = PageContextSource(pages).forExternal(listOf("locked", "open"))
    assertEquals(listOf("open"), out.pages.map { it.pageId })
    assertEquals(1, out.lockedExcludedCount)
    assertFalse(out.pages.any { secret in it.content })
  }

  @Test fun pinnedAskNeverOffersALockedPageToAnExternalProvider() {
    page("locked", false, secret)
    assertNull(HakuBlocks.askContext(pages, "locked", toExternal = true))
    assertTrue(secret in HakuBlocks.askContext(pages, "locked")!!.text) // the on-device model may read it
  }

  @Test fun lockingAfterTheLastIndexStillBlocksSearchHitsAndAsk() {
    page("p", true, secret)
    reindex()
    pages.putPage(pages.page("p")!!.copy(aiExternal = false, updatedUtcMs = at + 1))
    val hits = index.search(SearchQueryInput("โปรเจกต์", levels = setOf(com.bbpillow.haku.memory.MemoryLevel.PAGE)))
    assertEquals(1, hits.size)
    assertTrue(PageContextSource(pages).filterExternalHits(hits).isEmpty())
    assertNull(HakuBlocks.askContext(pages, "p", toExternal = true))
    assertTrue(PageContextSource(pages).forExternal(listOf("p")).pages.isEmpty())
  }

  @Test fun notesSearchSkillNeverReturnsLockedPageText() = runTest {
    page("locked", false, "โปรเจกต์$secret")
    page("open", true, "โปรเจกต์เปิดเผย")
    reindex()
    val ignoringLevels = object : SearchRepository by index {
      override fun search(query: SearchQueryInput) = index.search(query.copy(levels = null))
    }
    val memory = MemoryStore(FakeFileSystem(), "/mem".toPath())
    val args = mapOf("query" to "โปรเจกต์")
    assertFalse(secret in NotesSearchActionHandler(memory, ignoringLevels, { at }, 420).run(args).message)
    val withLock = NotesSearchActionHandler(memory, ignoringLevels, { at }, 420, PageContextSource(pages)).run(args).message
    assertFalse(secret in withLock, withLock)
    assertTrue("เปิดเผย" in withLock, withLock)
  }

  @Test fun exportToTheUserThemselfKeepsLockedPages() {
    val memory = MemoryStore(FakeFileSystem(), "/mem".toPath())
    val md = MemoryExport.markdown(
      memory,
      pages = listOf(ExportPageRecord("หน้าลับ", aiExternal = false, blocks = listOf(BlockRecord("b", "p", sort = 1024.0, text = secret, updatedUtcMs = at)))),
    )
    assertTrue(secret in md)
    assertTrue("ในเครื่องเท่านั้น" in md)
  }
}
