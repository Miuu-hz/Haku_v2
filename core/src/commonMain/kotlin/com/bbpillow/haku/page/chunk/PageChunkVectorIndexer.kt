package com.bbpillow.haku.page.chunk

import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.thinking.TextEmbedder
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.withContext

/** A non-blank page or attachment chunk paired with its owning page title, waiting to be embedded. */
data class EmbedChunkRecord(
  val chunk: PageChunkRecord,
  val pageTitle: String,
)

/**
 * Battery-safe background embedding of page and attachment chunks.
 * Store calls run inside [db]; [embedder] runs outside [db] in batches of [BATCH], and every chunk is
 * re-verified by `contentHash` before saving so concurrent edits or deletes never write stale vectors.
 * Holds personal content only transiently in memory: no logging.
 */
class PageChunkVectorIndexer(
  private val pages: PageRepository,
  private val chunks: PageChunkRepository,
  private val model: String,
) {
  /**
   * Prunes vectors of other models and orphan vectors, then embeds up to [cap] unembedded non-blank chunks
   * ordered by `updated_ms DESC, ordinal ASC`.
   */
  suspend fun run(
    embedder: TextEmbedder,
    cap: Int = DEFAULT_CAP,
    db: CoroutineContext = EmptyCoroutineContext,
  ): ChunkIndexOutput {
    val (todo, pruned, waiting) = withContext(db) { pending(cap) }
    var indexed = 0
    for (batch in todo.chunked(BATCH)) {
      val vecs = embedder.embed(batch.map { formatDoc(it.pageTitle, it.chunk.text) })
      indexed += withContext(db) { save(batch, vecs) }
    }
    val remaining = when {
      todo.isEmpty() -> waiting
      indexed == todo.size -> (waiting - indexed).coerceAtLeast(0)
      else -> withContext(db) { countPending() }
    }
    return ChunkIndexOutput(indexed = indexed, pruned = pruned, pending = remaining)
  }

  /**
   * DB thread: retains only [model] vectors, prunes vectors whose chunk no longer exists, and returns
   * `(batch up to cap, pruned count, total unembedded non-blank chunks)`.
   */
  fun pending(cap: Int): Triple<List<EmbedChunkRecord>, Int, Int> {
    var pruned = chunks.retainVectorModel(model)
    val live = mutableListOf<EmbedChunkRecord>()
    val liveChunkIds = HashSet<String>()
    for (page in pages.pages(null)) {
      for (chunk in chunks.chunksForPage(page.id)) {
        liveChunkIds += chunk.id
        live += EmbedChunkRecord(chunk = chunk, pageTitle = page.title)
      }
    }
    val have = chunks.vectorChunkIds(model)
    val orphanVectorIds = have.filter { it !in liveChunkIds }
    if (orphanVectorIds.isNotEmpty()) {
      pruned += chunks.removeVectors(orphanVectorIds)
    }
    val missing = live
      .filter { it.chunk.id !in have && it.chunk.text.isNotBlank() }
      .sortedWith(PENDING_ORDER)
    val takeCount = cap.coerceAtLeast(0)
    return Triple(missing.take(takeCount), pruned, missing.size)
  }

  /** DB thread: re-verifies each chunk's existence and `contentHash` before upserting its vector. */
  fun save(batch: List<EmbedChunkRecord>, vecs: List<FloatArray>): Int {
    require(batch.size == vecs.size) { "${batch.size} chunks, ${vecs.size} vectors" }
    val valid = ArrayList<ChunkVectorRecord>(batch.size)
    for (i in batch.indices) {
      val expected = batch[i].chunk
      val live = chunks.chunk(expected.id) ?: continue
      if (live.contentHash != expected.contentHash) continue
      valid += ChunkVectorRecord(
        chunkId = live.id,
        pageId = live.pageId,
        model = model,
        vector = vecs[i],
      )
    }
    if (valid.isNotEmpty()) chunks.upsertVectors(valid)
    return valid.size
  }

  private fun countPending(): Int {
    val have = chunks.vectorChunkIds(model)
    var total = 0
    for (page in pages.pages(null)) {
      for (chunk in chunks.chunksForPage(page.id)) {
        if (chunk.id !in have && chunk.text.isNotBlank()) total++
      }
    }
    return total
  }

  fun formatDoc(title: String, text: String): String = Companion.formatDoc(title, text)

  fun formatQuery(question: String): String = Companion.formatQuery(question)

  companion object {
    const val DEFAULT_CAP = 150
    const val BATCH = 16
    const val DOC_PREFIX_TITLE = "title: "
    const val DOC_PREFIX_TEXT = " | text: "
    const val QUERY_PREFIX = "task: search result | query: "

    private val PENDING_ORDER = compareByDescending<EmbedChunkRecord> { it.chunk.updatedUtcMs }
      .thenBy { it.chunk.ordinal }
      .thenBy { if (it.chunk.attachmentId == null) 0 else 1 }
      .thenBy { it.chunk.attachmentId ?: "" }
      .thenBy { it.chunk.pageId }
      .thenBy { it.chunk.id }

    fun formatDoc(title: String, text: String): String {
      val cleanTitle = title.trim().ifEmpty { "none" }
      return "$DOC_PREFIX_TITLE$cleanTitle$DOC_PREFIX_TEXT${text.trim()}"
    }

    fun formatQuery(question: String): String = "$QUERY_PREFIX${question.trim()}"
  }
}
