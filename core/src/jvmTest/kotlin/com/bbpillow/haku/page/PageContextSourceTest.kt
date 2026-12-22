package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexRecordInput
import com.bbpillow.haku.memory.index.IndexedMemory
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.VectorStore
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummarySource
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageContextSourceTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(setOf("โปรเจกต์", "ลับ", "เปิด"))))
  private val vectors = VectorStore(db)
  private val pages = PageStore(db)
  private val indexer = PageIndexer(pages, index, vectors)
  private val contextSource = PageContextSource(pages)
  private val at = 1_790_121_600_000L

  @AfterTest fun close() = db.close()

  @Test fun forExternalReturnsOnlyUnlockedPagesAndCountsLockedOnes() {
    pages.putPage(PageRecord("p-locked-1", title = "หน้าลับ 1", aiExternal = false, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-locked-1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-locked-1", sort = 1024.0, text = "รหัสผ่านส่วนตัว", updatedUtcMs = at))))

    pages.putPage(PageRecord("p-open", title = "หน้าเปิด", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-open", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-open", sort = 1024.0, text = "สรุปโปรเจกต์ทั่วไป", updatedUtcMs = at))))

    pages.putPage(PageRecord("p-locked-2", title = "หน้าลับ 2", aiExternal = false, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-locked-2", listOf(BlockWriteOp.Upsert(BlockRecord("b3", "p-locked-2", sort = 1024.0, text = "ข้อมูลการเงิน", updatedUtcMs = at))))

    val out = contextSource.forExternal(listOf("p-locked-1", "p-open", "p-locked-2", "missing-id"))

    assertEquals(listOf("p-open"), out.pages.map { it.pageId })
    assertTrue("สรุปโปรเจกต์ทั่วไป" in out.pages.single().content)
    assertFalse(out.pages.any { "รหัสผ่าน" in it.content || "หน้าลับ" in it.title || "การเงิน" in it.content })
    assertEquals(2, out.lockedExcludedCount)
    assertEquals("2 หน้าถูกล็อกไว้ในเครื่อง", out.lockedNotice)

    val allUnlocked = contextSource.forExternal(listOf("p-open"))
    assertEquals(0, allUnlocked.lockedExcludedCount)
    assertNull(allUnlocked.lockedNotice)
  }

  @Test fun filterDropsLockedPageSearchHitsAndKeepsUnlockedAndNonPageHits() {
    pages.putPage(PageRecord("p-locked", title = "โปรเจกต์ลับ", aiExternal = false, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-locked", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-locked", sort = 1024.0, text = "โปรเจกต์ลับสุดยอด", updatedUtcMs = at))))

    pages.putPage(PageRecord("p-open", title = "โปรเจกต์เปิด", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-open", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-open", sort = 1024.0, text = "โปรเจกต์เปิดให้ช่วยร่าง", updatedUtcMs = at))))

    indexer.reindexAll()
    index.index(
      IndexRecordInput(
        id = "DAILY|2026-12-01|d1",
        text = "คุยโปรเจกต์ตอนเช้า",
        memory = IndexedMemory(MemoryRef(MemoryLevel.DAILY, "2026-12-01", "d1"), Provenance.USER_TYPED, at),
      ),
    )

    val rawHits = index.search(SearchQueryInput("โปรเจกต์"))
    assertEquals(3, rawHits.size)
    val lockedHit = rawHits.first { it.memory?.ref?.group == "p-locked" }
    val openHit = rawHits.first { it.memory?.ref?.group == "p-open" }
    assertEquals(false, lockedHit.memory?.aiExternal)
    assertEquals(true, openHit.memory?.aiExternal)
    assertEquals(Provenance.USER_TYPED, lockedHit.memory?.provenance)
    assertEquals(Provenance.USER_TYPED, openHit.memory?.provenance)

    val liveFiltered = contextSource.filterExternalHits(rawHits)
    assertEquals(setOf("p-open", "2026-12-01"), liveFiltered.map { it.memory!!.ref.group }.toSet())
  }

  @Test fun filterExternalHitsBlocksPageLockedAfterLastIndex() {
    val openPage = PageRecord("p-toggle", title = "โปรเจกต์", aiExternal = true, createdUtcMs = at, updatedUtcMs = at)
    pages.putPage(openPage)
    pages.putBlocks("p-toggle", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-toggle", sort = 1024.0, text = "เนื้อหาโปรเจกต์", updatedUtcMs = at))))
    indexer.reindex("p-toggle")

    // Lock the page in PageStore without reindexing yet (e.g. during 2s debounce)
    pages.putPage(openPage.copy(aiExternal = false, updatedUtcMs = at + 1_000L))

    val rawHits = index.search(SearchQueryInput("โปรเจกต์", levels = setOf(MemoryLevel.PAGE)))
    assertEquals(1, rawHits.size)
    assertTrue(contextSource.filterExternalHits(rawHits).isEmpty())
  }

  @Test fun unlockedPageIdsAllowsTemporaryReadAndBlocksHideTitleAndSummaryWithLockedSource() {
    pages.putPage(PageRecord("p-locked", title = "โปรเจกต์ลับ", aiExternal = false, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-locked", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-locked", sort = 1024.0, text = "โปรเจกต์ลับเฉพาะกาล", updatedUtcMs = at))))

    pages.putPage(PageRecord("p-hidden", title = "โปรเจกต์ซ่อน", aiExternal = true, hideTitle = true, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-hidden", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-hidden", sort = 1024.0, text = "โปรเจกต์ซ่อนชื่อ", updatedUtcMs = at))))

    pages.putPage(PageRecord("p-sum", kind = PageKind.SUMMARY, title = "สรุปหมวด", aiExternal = true, createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks(
      "p-sum",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            "b-sum", "p-sum", sort = 1024.0, type = BlockType.HAKU_SUMMARY, text = "สรุป",
            props = SummaryMeta("cat", SummaryWriter.EXTERNAL, SummaryStatus.FRESH, "สรุป", listOf(SummarySource("p-locked", "fp"))).encode(),
            updatedUtcMs = at,
          ),
        ),
      ),
    )

    indexer.reindexAll()

    val tempSource = PageContextSource(pages, unlockedPageIds = setOf("p-locked", "p-hidden"))
    val ext = tempSource.forExternal(listOf("p-locked", "p-hidden", "p-sum"))
    assertEquals(listOf("p-locked"), ext.pages.map { it.pageId })
    assertEquals(2, ext.lockedExcludedCount)

    val rawHits = index.search(SearchQueryInput("โปรเจกต์", levels = setOf(MemoryLevel.PAGE)))
    val filtered = tempSource.filterExternalHits(rawHits)
    assertEquals(listOf("p-locked"), filtered.map { it.memory!!.ref.group })
  }
}
