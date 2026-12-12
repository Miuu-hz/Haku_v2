package com.bbpillow.haku.page.chunk

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.VectorStore
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageStore
import com.bbpillow.haku.thinking.TextEmbedder
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

private class RecordingEmbedder : TextEmbedder {
  val calls = mutableListOf<List<String>>()
  var onEmbed: ((List<String>) -> Unit)? = null
  override val dims: Int = 3

  override suspend fun embed(texts: List<String>): List<FloatArray> {
    calls += texts
    onEmbed?.invoke(texts)
    return texts.map { text ->
      when {
        "updated" in text -> floatArrayOf(0f, 1f, 0f)
        "original" in text -> floatArrayOf(1f, 0f, 0f)
        else -> floatArrayOf(text.length.toFloat(), 0f, 1f)
      }
    }
  }
}

class PageChunkVectorIndexerTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val pipeline = TextPipeline(DictionarySegmenter(setOf("กาแฟ", "แผน", "งาน")))
  private val pages = PageStore(db)
  private val index = SearchIndexStore(db, pipeline)
  private val vectors = VectorStore(db)
  private val chunks = PageChunkStore(db, pipeline)
  private val pageIndexer = PageIndexer(pages, index, vectors, chunks)
  private val embedder = RecordingEmbedder()
  private val at = 1_790_121_600_000L

  @AfterTest fun close() = db.close()

  private fun chunkInput(
    pageId: String,
    ordinal: Int,
    total: Int,
    text: String,
    updatedUtcMs: Long,
  ): ChunkIndexInput = ChunkIndexInput(
    chunk = PageChunkRecord(
      id = "$pageId:body:$ordinal",
      pageId = pageId,
      ordinal = ordinal,
      totalChunks = total,
      charStart = 0,
      charEnd = text.length,
      text = text,
      contentHash = PageChunker.contentHash(text),
      updatedUtcMs = updatedUtcMs,
    ),
    ftsText = text,
  )

  @Test fun embedsNewestPageFirstInOrdinalAscOrderUpToCapAndReportsCounts() = runTest {
    pages.putPage(PageRecord("p-old", title = "Old Page", createdUtcMs = at, updatedUtcMs = at))
    pages.putPage(PageRecord("p-new", title = "New Page", createdUtcMs = at, updatedUtcMs = at + 10_000L))
    chunks.replacePage(
      "p-old",
      (0 until 2).map { i -> chunkInput("p-old", i, 2, "old chunk $i", at) },
    )
    chunks.replacePage(
      "p-new",
      (0 until 12).map { i -> chunkInput("p-new", i, 12, "new chunk $i", at + 10_000L) },
    )

    val indexer = PageChunkVectorIndexer(pages, chunks, MODEL_A)
    val first = indexer.run(embedder, cap = 11)

    assertEquals(ChunkIndexOutput(indexed = 11, pruned = 0, pending = 3), first)
    assertEquals(
      (0 until 11).map { i -> "title: New Page | text: new chunk $i" },
      embedder.calls.flatten(),
    )
    assertEquals(11, chunks.vectorCount(MODEL_A))

    embedder.calls.clear()
    val second = indexer.run(embedder, cap = 11)

    assertEquals(ChunkIndexOutput(indexed = 3, pruned = 0, pending = 0), second)
    assertEquals(
      listOf(
        "title: New Page | text: new chunk 11",
        "title: Old Page | text: old chunk 0",
        "title: Old Page | text: old chunk 1",
      ),
      embedder.calls.flatten(),
    )
    assertEquals(14, chunks.vectorCount(MODEL_A))
  }

  @Test fun secondRunSkipsAlreadyEmbeddedChunks() = runTest {
    pages.putPage(PageRecord("p1", title = "Note", createdUtcMs = at, updatedUtcMs = at))
    chunks.replacePage(
      "p1",
      listOf(
        chunkInput("p1", 0, 2, "alpha", at),
        chunkInput("p1", 1, 2, "beta", at),
      ),
    )

    val indexer = PageChunkVectorIndexer(pages, chunks, MODEL_A)
    assertEquals(ChunkIndexOutput(indexed = 2, pruned = 0, pending = 0), indexer.run(embedder))

    embedder.calls.clear()
    val second = indexer.run(embedder)
    assertEquals(ChunkIndexOutput(indexed = 0, pruned = 0, pending = 0), second)
    assertTrue(embedder.calls.isEmpty(), "nothing pending must not invoke embedder")
  }

  @Test fun modelSwitchPrunesOldModelAndOrphanVectorsAndReEmbeds() = runTest {
    pages.putPage(PageRecord("p1", title = "Doc", createdUtcMs = at, updatedUtcMs = at))
    chunks.replacePage(
      "p1",
      listOf(
        chunkInput("p1", 0, 2, "one", at),
        chunkInput("p1", 1, 2, "two", at),
      ),
    )
    PageChunkVectorIndexer(pages, chunks, MODEL_A).run(embedder)
    assertEquals(2, chunks.vectorCount(MODEL_A))

    // Also leave a stray vector for the target model pointing to a deleted chunk id
    chunks.upsertVectors(
      listOf(ChunkVectorRecord("ghost:body:0", "p1", MODEL_B, floatArrayOf(9f, 9f, 9f))),
    )

    embedder.calls.clear()
    val switched = PageChunkVectorIndexer(pages, chunks, MODEL_B).run(embedder)

    assertEquals(ChunkIndexOutput(indexed = 2, pruned = 3, pending = 0), switched)
    assertEquals(0, chunks.vectorCount(MODEL_A))
    assertEquals(setOf("p1:body:0", "p1:body:1"), chunks.vectorChunkIds(MODEL_B))
  }

  @Test fun concurrentDeleteDropsStaleVectorOnSave() = runTest {
    pages.putPage(PageRecord("p-del", title = "Delete Me", createdUtcMs = at, updatedUtcMs = at + 1_000L))
    pages.putBlocks("p-del", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-del", sort = 1024.0, text = "to delete", updatedUtcMs = at + 1_000L))))
    pages.putPage(PageRecord("p-keep", title = "Keep Me", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-keep", listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-keep", sort = 1024.0, text = "keep body", updatedUtcMs = at))))
    pageIndexer.reindexAll()

    embedder.onEmbed = {
      pages.deletePage("p-del")
      pageIndexer.remove("p-del")
    }

    val out = PageChunkVectorIndexer(pages, chunks, MODEL_A).run(embedder)

    assertEquals(ChunkIndexOutput(indexed = 1, pruned = 0, pending = 0), out)
    assertTrue(chunks.vectorsForPages(MODEL_A, setOf("p-del")).isEmpty())
    assertEquals(setOf("p-keep:body:0"), chunks.vectorChunkIds(MODEL_A))
  }

  @Test fun concurrentContentChangeDropsStaleVectorAndNextRunEmbedsNewContent() = runTest {
    pages.putPage(PageRecord("p-edit", title = "Editable", createdUtcMs = at, updatedUtcMs = at))
    pages.putBlocks("p-edit", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-edit", sort = 1024.0, text = "original content", updatedUtcMs = at))))
    pageIndexer.reindex("p-edit")

    var mutated = false
    embedder.onEmbed = {
      if (!mutated) {
        mutated = true
        pages.putBlocks("p-edit", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-edit", sort = 1024.0, text = "updated content", updatedUtcMs = at + 500L))))
        pageIndexer.reindex("p-edit")
      }
    }

    val indexer = PageChunkVectorIndexer(pages, chunks, MODEL_A)
    val first = indexer.run(embedder)

    assertEquals(ChunkIndexOutput(indexed = 0, pruned = 0, pending = 1), first)
    assertEquals(0, chunks.vectorCount(MODEL_A))

    val second = indexer.run(embedder)
    assertEquals(ChunkIndexOutput(indexed = 1, pruned = 0, pending = 0), second)
    val saved = chunks.vectorsForPages(MODEL_A, setOf("p-edit")).single()
    assertContentEquals(floatArrayOf(0f, 1f, 0f), saved.vector)
  }

  @Test fun blankChunksSkippedAndFormattingMatchesEmbeddingGemma() = runTest {
    pages.putPage(PageRecord("p1", title = "", createdUtcMs = at, updatedUtcMs = at))
    chunks.replacePage(
      "p1",
      listOf(
        chunkInput("p1", 0, 2, "   \n\t ", at),
        chunkInput("p1", 1, 2, "valid text", at),
      ),
    )

    val indexer = PageChunkVectorIndexer(pages, chunks, MODEL_A)
    val out = indexer.run(embedder)

    assertEquals(ChunkIndexOutput(indexed = 1, pruned = 0, pending = 0), out)
    assertEquals(listOf("title: none | text: valid text"), embedder.calls.flatten())
    assertEquals(setOf("p1:body:1"), chunks.vectorChunkIds(MODEL_A))
    assertEquals("task: search result | query: ดื่มกาแฟ", indexer.formatQuery("  ดื่มกาแฟ  "))
    assertEquals("task: search result | query: test", PageChunkVectorIndexer.formatQuery("test"))

    embedder.calls.clear()
    assertEquals(ChunkIndexOutput(indexed = 0, pruned = 0, pending = 0), indexer.run(embedder))
    assertTrue(embedder.calls.isEmpty())
  }

  @Test fun embedderRunsOffDbContextAndBatchesBy16() = runTest {
    val dbDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    try {
      val dbThread = withContext(dbDispatcher) { Thread.currentThread() }
      withContext(dbDispatcher) {
        pages.putPage(PageRecord("p-batch", title = "Batch", createdUtcMs = at, updatedUtcMs = at))
        chunks.replacePage(
          "p-batch",
          (0 until 20).map { i -> chunkInput("p-batch", i, 20, "chunk $i", at) },
        )
      }

      embedder.onEmbed = {
        assertNotEquals(dbThread, Thread.currentThread(), "embedder must run off DB context")
      }

      val out = PageChunkVectorIndexer(pages, chunks, MODEL_A).run(embedder, db = dbDispatcher)

      assertEquals(ChunkIndexOutput(indexed = 20, pruned = 0, pending = 0), out)
      assertEquals(listOf(16, 4), embedder.calls.map { it.size })
      assertEquals(20, withContext(dbDispatcher) { chunks.vectorCount(MODEL_A) })
    } finally {
      dbDispatcher.close()
    }
  }

  private companion object {
    const val MODEL_A = "embedding-gemma-2"
    const val MODEL_B = "embedding-gemma-3"
  }
}
