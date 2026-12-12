package com.bbpillow.haku.page.chunk

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.VectorStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.DeletedPageHolder
import com.bbpillow.haku.page.DeletedPageSnapshot
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageStore
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.AttachmentStore
import com.bbpillow.haku.page.attachment.PlainTextExtractor
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.surface.memory.ForgetEverything
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.task.TaskStore
import com.bbpillow.haku.thinking.TextEmbedder
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class DeterministicLifecycleEmbedder : TextEmbedder {
  override val dims: Int = 2
  override suspend fun embed(texts: List<String>): List<FloatArray> =
    texts.map { t -> floatArrayOf(t.length.toFloat(), t.hashCode().toFloat()) }
}

class PageChunkLifecycleTest {
  private val fs = FakeFileSystem()
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private var seq = 0
  private val words = setOf("กาแฟ", "สลัด", "ประชุม", "แผนงาน", "เอกสาร", "สัญญา", "รายงาน")
  private val pipeline = TextPipeline(DictionarySegmenter(words))
  private val index = SearchIndexStore(db, pipeline)
  private val vectors = VectorStore(db)
  private val attachments = AttachmentStore(fs, "/att".toPath(), { "att-${++seq}" }, PlainTextExtractor)
  private val pages = PageStore(db, attachments)
  private val chunks = PageChunkStore(db, pipeline)
  private val pageIndexer = PageIndexer(pages, index, vectors, chunks)
  private val chunkVectorIndexer = PageChunkVectorIndexer(pages, chunks, MODEL)
  private val embedder = DeterministicLifecycleEmbedder()
  private val at = 1_790_121_600_000L

  @AfterTest fun close() = db.close()

  private fun saveAttachmentBlock(
    pageId: String,
    blockId: String,
    sort: Double,
    fileName: String,
    content: String,
  ): String {
    val bytes = content.encodeToByteArray()
    val saved = assertIs<SaveResult.Saved>(attachments.save(pageId, fileName, "text/plain", bytes))
    val meta = AttachmentMeta(saved.attachmentId, fileName, "text/plain", bytes.size.toLong())
    pages.putBlocks(
      pageId,
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = blockId,
            pageId = pageId,
            sort = sort,
            type = BlockType.FILE,
            text = fileName,
            props = meta.encode(),
            updatedUtcMs = at,
          ),
        ),
      ),
    )
    return saved.attachmentId
  }

  private fun sqlCount(table: String, where: String = ""): Long {
    val sql = if (where.isEmpty()) "SELECT count(*) FROM $table" else "SELECT count(*) FROM $table WHERE $where"
    return db.prepare(sql).use { it.step(); it.getLong(0) }
  }

  @Test fun deletePageAndRemoveDeletesChunksFtsAndVectorsImmediately() = runTest {
    pages.putPage(PageRecord("p1", title = "แผนงาน", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "ดื่มกาแฟและประชุม", updatedUtcMs = at))))
    saveAttachmentBlock("p1", "f1", 2048.0, "spec.txt", "เอกสารสัญญาสำคัญ")

    pages.putPage(PageRecord("p2", title = "เมนู", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p2", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p2", sort = 1024.0, text = "สลัดผัก", updatedUtcMs = at))))

    pageIndexer.reindexAll()
    chunkVectorIndexer.run(embedder)

    assertEquals(2, chunks.chunksForPage("p1").size)
    assertEquals(2, chunks.vectorsForPages(MODEL, setOf("p1")).size)
    assertEquals(1, chunks.searchWord("เอกสาร", setOf("p1"), 10).size)

    pages.deletePage("p1")
    pageIndexer.remove("p1")

    assertTrue(chunks.chunksForPage("p1").isEmpty())
    assertTrue(chunks.vectorsForPages(MODEL, setOf("p1")).isEmpty())
    assertTrue(chunks.searchWord("กาแฟ", setOf("p1"), 10).isEmpty())
    assertTrue(chunks.searchWord("เอกสาร", setOf("p1"), 10).isEmpty())
    assertEquals(0L, sqlCount("page_chunks", "page_id = 'p1'"))
    assertEquals(0L, sqlCount("page_chunk_vectors", "page_id = 'p1'"))
    assertEquals(1L, sqlCount("page_chunks_fts"))
    assertEquals(1, chunks.chunksForPage("p2").size)
    assertEquals(1, chunks.vectorsForPages(MODEL, setOf("p2")).size)
  }

  @Test fun undoRestoreAndReindexRestoresChunksAndFts() = runTest {
    pages.putCategory(CategoryRecord("cat-1", name = "งาน", sort = 1024.0, createdUtcMs = at))
    pages.putPage(PageRecord("p1", PageKind.NOTE, categoryId = "cat-1", title = "รายงาน", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "สรุปประชุมประจำวัน", updatedUtcMs = at))))
    saveAttachmentBlock("p1", "f1", 2048.0, "report.txt", "รายงานเอกสารแนบ")
    pageIndexer.reindex("p1")

    val holder = DeletedPageHolder()
    holder.hold(DeletedPageSnapshot(pages.page("p1")!!, pages.blocks("p1"), deletedAtUtcMs = at))
    pages.deletePage("p1")
    pageIndexer.remove("p1")

    assertTrue(chunks.chunksForPage("p1").isEmpty())
    assertTrue(chunks.searchWord("ประชุม", setOf("p1"), 10).isEmpty())

    val restored = assertNotNull(holder.take(at + 1_000L))
    holder.restore(restored, pages)
    pageIndexer.reindex("p1")

    assertNotNull(pages.page("p1"))
    assertEquals(2, chunks.chunksForPage("p1").size)
    assertEquals(1, chunks.searchWord("ประชุม", setOf("p1"), 10).size)
    // Title "รายงาน" is in every chunk header (body + attachment), while "เอกสาร" is in the attachment body only
    assertEquals(2, chunks.searchWord("รายงาน", setOf("p1"), 10).size)
    val attHits = chunks.searchWord("เอกสาร", setOf("p1"), 10)
    assertEquals(1, attHits.size)
    assertNotNull(attHits.single().chunk.attachmentId)
    assertEquals(ChunkIndexOutput(indexed = 2, pruned = 0, pending = 0), chunkVectorIndexer.run(embedder))
  }

  @Test fun removingAttachmentBlockAndReindexingDropsItsChunksAndVectorsWhileKeepingOthers() = runTest {
    pages.putPage(PageRecord("p1", title = "โปรเจกต์", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "กาแฟและแผนงาน", updatedUtcMs = at))))
    val attDrop = saveAttachmentBlock("p1", "f-drop", 2048.0, "drop.txt", "เนื้อหาเอกสารที่ถูกลบ")
    val attKeep = saveAttachmentBlock("p1", "f-keep", 3072.0, "keep.txt", "สัญญาฉบับเก็บไว้")

    pageIndexer.reindex("p1")
    chunkVectorIndexer.run(embedder)

    val beforeKeepVec = chunks.vectorsForPages(MODEL, setOf("p1")).single { it.chunkId == "p1:att:$attKeep:0" }.vector
    val beforeBodyVec = chunks.vectorsForPages(MODEL, setOf("p1")).single { it.chunkId == "p1:body:0" }.vector

    pages.putBlocks("p1", listOf(BlockWriteOp.Delete("f-drop")))
    pageIndexer.reindex("p1")

    val remainingIds = chunks.chunksForPage("p1").map { it.id }.toSet()
    assertEquals(setOf("p1:body:0", "p1:att:$attKeep:0"), remainingIds)
    assertTrue(chunks.searchWord("เอกสาร", setOf("p1"), 10).isEmpty())
    assertEquals(1, chunks.searchWord("สัญญา", setOf("p1"), 10).size)
    assertEquals(1, chunks.searchWord("กาแฟ", setOf("p1"), 10).size)

    val keptVecs = chunks.vectorsForPages(MODEL, setOf("p1")).associateBy { it.chunkId }
    assertEquals(setOf("p1:body:0", "p1:att:$attKeep:0"), keptVecs.keys)
    assertNull(keptVecs["p1:att:$attDrop:0"])
    assertContentEquals(beforeBodyVec, keptVecs.getValue("p1:body:0").vector)
    assertContentEquals(beforeKeepVec, keptVecs.getValue("p1:att:$attKeep:0").vector)
  }

  @Test fun purgeOrphansRemovesStrayChunksFtsAndVectorsForDeletedPageOrAttachment() = runTest {
    pages.putPage(PageRecord("p1", title = "หน้าหลัก", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "สลัดผัก", updatedUtcMs = at))))
    val attKeep = saveAttachmentBlock("p1", "f-keep", 2048.0, "keep.txt", "รายงานหลัก")
    val attDrop = saveAttachmentBlock("p1", "f-drop", 3072.0, "drop.txt", "เอกสารหลุด")

    pages.putPage(PageRecord("p2", title = "หน้าสอง", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p2", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p2", sort = 1024.0, text = "ประชุมด่วน", updatedUtcMs = at))))

    pageIndexer.reindexAll()
    chunkVectorIndexer.run(embedder)

    // Simulate page/block deletion without going through PageIndexer plus a stray vector row
    pages.deletePage("p2")
    pages.putBlocks("p1", listOf(BlockWriteOp.Delete("f-drop")))
    chunks.upsertVectors(listOf(ChunkVectorRecord("ghost:body:0", "p-ghost", MODEL, floatArrayOf(1f, 2f))))

    val livePages = pages.pages(null).map { it.id }.toSet()
    val liveAtts = livePages.associateWith { pid ->
      pages.blocks(pid).mapNotNull { it.attachmentMeta()?.attachmentId }.toSet()
    }
    val purged = chunks.purgeOrphans(livePages, liveAtts)
    pages.purgeOrphanAttachments()

    assertEquals(2, purged)
    assertEquals(setOf("p1:body:0", "p1:att:$attKeep:0"), chunks.chunksForPage("p1").map { it.id }.toSet())
    assertTrue(chunks.chunksForPage("p2").isEmpty())
    assertEquals(setOf("p1:body:0", "p1:att:$attKeep:0"), chunks.vectorChunkIds(MODEL))
    assertEquals(2L, sqlCount("page_chunks_fts"))
    assertTrue(chunks.searchWord("เอกสาร", setOf("p1"), 10).isEmpty())
    assertTrue(chunks.searchWord("ประชุม", setOf("p2"), 10).isEmpty())
    assertNotNull(attachments.text("p1", attKeep))
    assertNull(attachments.text("p1", attDrop))
  }

  @Test fun forgetEverythingWipesChunksFtsAndVectorsToZeroAndVacuums() = runTest {
    var memSeq = 0
    val files = MemoryStore(fs, "/mem".toPath()) { "m-${++memSeq}" }
    val memory = IndexedMemoryRepository(files, index, vectors)
    val forgetAll = ForgetEverything(
      events = CaptureEventStore(db),
      places = PlaceStore(db),
      ledger = DiaryLedgerStore(db),
      summaries = EveningSummaryStore(fs, "/summaries".toPath()),
      memory = memory,
      profile = ProfileStore(fs, "/profile.txt".toPath()),
      connections = ConnectionStore(db),
      tasks = TaskStore(db),
      pages = pages,
      pageChunks = chunks,
    )

    pages.putCategory(CategoryRecord("cat-1", name = "งาน", sort = 1024.0, createdUtcMs = at))
    pages.putPage(PageRecord("p1", categoryId = "cat-1", title = "แผนร้านกาแฟ", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "กาแฟและประชุม", updatedUtcMs = at))))
    saveAttachmentBlock("p1", "f1", 2048.0, "notes.txt", "เอกสารสัญญา")
    pageIndexer.reindexAll()
    chunkVectorIndexer.run(embedder)

    assertTrue(sqlCount("page_chunks") > 0L)
    assertTrue(sqlCount("page_chunks_fts") > 0L)
    assertTrue(sqlCount("page_chunk_vectors") > 0L)

    forgetAll.run()

    assertEquals(0L, sqlCount("page_chunks"))
    assertEquals(0L, sqlCount("page_chunks_fts"))
    assertEquals(0L, sqlCount("page_chunk_vectors"))
    assertEquals(0, chunks.count())
    assertEquals(0, chunks.vectorCount())
    assertTrue(pages.pages().isEmpty())
    val freePages = db.prepare("PRAGMA freelist_count").use { it.step(); it.getLong(0) }
    assertEquals(0L, freePages)
  }

  private companion object {
    const val MODEL = "embedding-gemma-2"
  }
}
