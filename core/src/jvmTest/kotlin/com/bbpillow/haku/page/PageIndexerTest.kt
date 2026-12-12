package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemory
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.VectorRecord
import com.bbpillow.haku.memory.index.VectorStore
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.AttachmentStore
import com.bbpillow.haku.page.attachment.PlainTextExtractor
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.chunk.ChunkVectorRecord
import com.bbpillow.haku.page.chunk.PageChunkStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class PageIndexerTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val words = setOf(
    "สุขภาพ", "โภชนาการ", "เมนู", "อาหาร", "คีโต", "กิน", "ข้าวกล้อง", "สลัด", "ผัก", "ทุกเช้า",
    "บท", "หนึ่ง", "สอง", "แผน", "งาน", "ประชุม", "ร้าน", "กาแฟ",
  )
  private val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(words)))
  private val vectors = VectorStore(db)
  private val pages = PageStore(db)
  private val indexer = PageIndexer(pages, index, vectors)
  private val at = 1_790_121_600_000L

  @AfterTest fun close() = db.close()

  @Test fun thaiSearchFindsPageByBodyTextAndByCategoryName() {
    pages.putCategory(CategoryRecord("cat-health", name = "สุขภาพ", sort = 1024.0, createdUtcMs = at))
    pages.putCategory(CategoryRecord("cat-food", parentId = "cat-health", name = "โภชนาการ", sort = 2048.0, createdUtcMs = at))
    pages.putPage(
      PageRecord(
        id = "p-food",
        kind = PageKind.NOTE,
        categoryId = "cat-food",
        title = "เมนูอาหาร",
        tags = listOf("คีโต"),
        aiExternal = false,
        createdUtcMs = at,
        updatedUtcMs = at,
      ),
    )
    pages.putBlocks(
      "p-food",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "p-food", sort = 1024.0, type = BlockType.H1, text = "มื้อเช้า", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b2", "p-food", sort = 2048.0, type = BlockType.TEXT, text = "กินข้าวกล้องกับสลัดผักทุกเช้า", updatedUtcMs = at)),
      ),
    )

    val count = indexer.reindex("p-food")
    assertEquals(1, count)

    val byBody = index.search(SearchQueryInput("สลัด", levels = setOf(MemoryLevel.PAGE)))
    assertEquals(1, byBody.size)
    assertEquals(MemoryRef(MemoryLevel.PAGE, "p-food", "b1"), byBody.single().memory?.ref)

    val byCategory = index.search(SearchQueryInput("โภชนาการ", levels = setOf(MemoryLevel.PAGE)))
    assertEquals(1, byCategory.size)
    assertEquals("p-food", byCategory.single().memory?.ref?.group)

    val byParentCategory = index.search(SearchQueryInput("สุขภาพ", levels = setOf(MemoryLevel.PAGE)))
    assertEquals(1, byParentCategory.size)

    val byTag = index.search(SearchQueryInput("คีโต", levels = setOf(MemoryLevel.PAGE)))
    assertEquals(1, byTag.size)
  }

  @Test fun splitsSectionsByHeadingAndCapsEveryRecordAt600CharsWithMetadata() {
    pages.putCategory(CategoryRecord("cat-work", name = "งาน", sort = 1024.0, createdUtcMs = at))
    val page = PageRecord(
      id = "p-long",
      categoryId = "cat-work",
      title = "แผนงาน",
      tags = listOf("สำคัญ"),
      aiExternal = true,
      createdUtcMs = at,
      updatedUtcMs = at,
    )
    pages.putPage(page)
    val longThaiBody = "ประชุมร้านกาแฟ ".repeat(70).trim()
    pages.putBlocks(
      "p-long",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("h1", "p-long", sort = 1024.0, type = BlockType.H1, text = "บทหนึ่ง", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b1", "p-long", sort = 2048.0, type = BlockType.TEXT, text = longThaiBody, updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("h2", "p-long", sort = 3072.0, type = BlockType.H2, text = "บทสอง", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("b2", "p-long", sort = 4096.0, type = BlockType.TEXT, text = "สรุปสั้น", updatedUtcMs = at)),
      ),
    )

    val records = indexer.toRecords(page, pages.blocks("p-long"), mapOf("cat-work" to pages.category("cat-work")!!))
    assertTrue(records.size >= 3, "long section splits and second heading starts new section")
    for (rec in records) {
      assertTrue(rec.text.length <= PageIndexer.MAX_RECORD_CHARS, "len=${rec.text.length}")
      assertTrue("แผนงาน" in rec.text, rec.text)
      assertTrue("งาน" in rec.text, rec.text)
      assertTrue("สำคัญ" in rec.text, rec.text)
      assertEquals(MemoryLevel.PAGE, rec.memory?.ref?.level)
      assertEquals("p-long", rec.memory?.ref?.group)
      assertEquals(true, rec.memory?.aiExternal)
      assertFalse(rec.text.last().isHighSurrogate())
    }
    assertEquals(setOf("h1", "h2"), records.map { it.memory!!.ref.id }.toSet())
  }

  @Test fun deletedPageLeavesNothingInIndexOrVectors() {
    pages.putPage(PageRecord("p1", title = "ร้านกาแฟ", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "กาแฟคั่วเข้ม", updatedUtcMs = at))))
    pages.putPage(PageRecord("p2", title = "งาน", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p2", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p2", sort = 1024.0, text = "ประชุมทีม", updatedUtcMs = at))))

    indexer.reindexAll()
    vectors.upsert(
      listOf(
        VectorRecord(IndexedMemory(MemoryRef(MemoryLevel.PAGE, "p1", "b1"), Provenance.USER_TYPED, at), "m1", floatArrayOf(1f)),
        VectorRecord(IndexedMemory(MemoryRef(MemoryLevel.PAGE, "p2", "b2"), Provenance.USER_TYPED, at), "m1", floatArrayOf(1f)),
      ),
    )

    pages.deletePage("p1")
    val removed = indexer.remove("p1")
    assertEquals(1, removed)
    assertTrue(index.search(SearchQueryInput("กาแฟ")).isEmpty())
    assertEquals(0, index.removeGroup(MemoryLevel.PAGE, "p1"))
    assertEquals(setOf(MemoryRef(MemoryLevel.PAGE, "p2", "b2").key), vectors.ids("m1"))
    assertEquals(1, index.search(SearchQueryInput("ประชุม")).size)
  }

  private fun chunkRig(): Triple<AttachmentStore, PageStore, Pair<PageChunkStore, PageIndexer>> {
    var seq = 0
    val attStore = AttachmentStore(FakeFileSystem(), "/att".toPath(), { "att-${++seq}" }, PlainTextExtractor)
    val pageStore = PageStore(db, attStore)
    val chunkStore = PageChunkStore(db, TextPipeline(DictionarySegmenter(words)))
    val chunkIndexer = PageIndexer(pageStore, index, vectors, chunkStore)
    return Triple(attStore, pageStore, chunkStore to chunkIndexer)
  }

  @Test fun longAttachmentOver60kCharsIsSearchablePast60kViaChunkStore() {
    val (attStore, pageStore, pair) = chunkRig()
    val (chunkStore, chunkIndexer) = pair
    val longText = "filler ".repeat(10_000) + "zebrafish " + "trailing ".repeat(200) // > 70k chars; keyword past 60k
    pageStore.putPage(PageRecord("p-att", title = "คู่มือ", createdUtcMs = at, updatedUtcMs = at))
    val saved = assertIs<SaveResult.Saved>(attStore.save("p-att", "manual.txt", "text/plain", longText.encodeToByteArray()))
    val meta = AttachmentMeta(saved.attachmentId, "manual.txt", "text/plain", longText.length.toLong())
    pageStore.putBlocks(
      "p-att",
      listOf(BlockWriteOp.Upsert(BlockRecord("f1", "p-att", sort = 1024.0, type = BlockType.FILE, text = "manual.txt", props = meta.encode(), updatedUtcMs = at))),
    )

    chunkIndexer.reindex("p-att")

    // Legacy SearchRepository caps attachments at 60k chars
    assertTrue(index.search(SearchQueryInput("zebrafish", levels = setOf(MemoryLevel.PAGE))).isEmpty())
    val chunkHits = chunkStore.searchWord("zebrafish", setOf("p-att"), limit = 10)
    assertEquals(1, chunkHits.size)
    assertEquals(saved.attachmentId, chunkHits.single().chunk.attachmentId)
  }

  @Test fun reindexPreservesUnchangedAttachmentVectorsAcrossPageBodyEdit() {
    val (attStore, pageStore, pair) = chunkRig()
    val (chunkStore, chunkIndexer) = pair
    pageStore.putPage(PageRecord("p-edit", title = "ร้านกาแฟ", createdUtcMs = at, updatedUtcMs = at))
    val saved = assertIs<SaveResult.Saved>(
      attStore.save("p-edit", "notes.txt", "text/plain", "attachment immutable content".encodeToByteArray()),
    )
    val meta = AttachmentMeta(saved.attachmentId, "notes.txt", "text/plain", 28L)
    pageStore.putBlocks(
      "p-edit",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "p-edit", sort = 1024.0, text = "กาแฟคั่วเข้ม", updatedUtcMs = at)),
        BlockWriteOp.Upsert(BlockRecord("f1", "p-edit", sort = 2048.0, type = BlockType.FILE, text = "notes.txt", props = meta.encode(), updatedUtcMs = at)),
      ),
    )

    chunkIndexer.reindex("p-edit")
    val initialChunks = chunkStore.chunksForPage("p-edit")
    val bodyChunk = initialChunks.single { it.attachmentId == null }
    val attChunk = initialChunks.single { it.attachmentId == saved.attachmentId }
    chunkStore.upsertVectors(
      listOf(
        ChunkVectorRecord(bodyChunk.id, "p-edit", "m1", floatArrayOf(1f, 0f)),
        ChunkVectorRecord(attChunk.id, "p-edit", "m1", floatArrayOf(0f, 1f)),
      ),
    )

    // Edit only the page body block and reindex
    pageStore.putBlocks(
      "p-edit",
      listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-edit", sort = 1024.0, text = "สลัดผักทุกเช้า", updatedUtcMs = at + 1))),
    )
    chunkIndexer.reindex("p-edit")

    assertEquals(setOf(attChunk.id), chunkStore.vectorChunkIds("m1"))
    assertEquals(1, chunkStore.searchWord("สลัด", setOf("p-edit"), limit = 10).size)
    assertTrue(chunkStore.searchWord("คั่วเข้ม", setOf("p-edit"), limit = 10).isEmpty())
  }

  @Test fun removeAndReindexAllDropDeletedPageChunksAndVectors() {
    val (_, pageStore, pair) = chunkRig()
    val (chunkStore, chunkIndexer) = pair
    pageStore.putPage(PageRecord("p1", title = "ร้านกาแฟ", createdUtcMs = at, updatedUtcMs = at))
    pageStore.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "กาแฟคั่วเข้ม", updatedUtcMs = at))))
    pageStore.putPage(PageRecord("p2", title = "งาน", createdUtcMs = at, updatedUtcMs = at))
    pageStore.putBlocks("p2", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p2", sort = 1024.0, text = "ประชุมทีม", updatedUtcMs = at))))

    chunkIndexer.reindexAll()
    val p1Chunk = chunkStore.chunksForPage("p1").single()
    val p2Chunk = chunkStore.chunksForPage("p2").single()
    chunkStore.upsertVectors(
      listOf(
        ChunkVectorRecord(p1Chunk.id, "p1", "m1", floatArrayOf(1f)),
        ChunkVectorRecord(p2Chunk.id, "p2", "m1", floatArrayOf(2f)),
      ),
    )

    pageStore.deletePage("p1")
    chunkIndexer.remove("p1")
    assertTrue(chunkStore.chunksForPage("p1").isEmpty())
    assertTrue(chunkStore.vectorsForPages("m1", setOf("p1")).isEmpty())
    assertEquals(setOf(p2Chunk.id), chunkStore.vectorChunkIds("m1"))

    // Deleting p2 directly from PageStore and calling reindexAll prunes its chunks/vectors
    pageStore.deletePage("p2")
    chunkIndexer.reindexAll()
    assertEquals(0, chunkStore.count())
    assertEquals(0, chunkStore.vectorCount())
  }
}
