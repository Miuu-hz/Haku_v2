package com.bbpillow.haku.page.chunk

import com.bbpillow.haku.language.TextPipeline

/**
 * Storage contract for page/attachment chunks, FTS5 index, and chunk embeddings.
 * SQL lives exclusively in [PageChunkStore]. Not thread-safe: callers serialize access on the DB thread.
 */
interface PageChunkRepository {
  /** Pipeline used for word-boundary chunking; null only in fakes. */
  val pipeline: TextPipeline? get() = null

  /**
   * Replaces all chunks and FTS rows for [pageId] with [inputs], preserving chunk vectors whose
   * `chunk_id` still exists and whose `content_hash` is unchanged.
   */
  fun replacePage(pageId: String, inputs: List<ChunkIndexInput>)

  /** Removes all chunks, FTS rows, and vectors for [pageId]. Returns number of chunks removed. */
  fun deleteForPage(pageId: String): Int

  fun chunksForPage(pageId: String): List<PageChunkRecord>

  /** All chunks in heading section [sectionKey] on [pageId] (`attachmentId == null` for body), ordered by `ordinal ASC`. */
  fun chunksInSection(pageId: String, sectionKey: String, attachmentId: String? = null): List<PageChunkRecord>

  /** Chunks for one source on [pageId] (`attachmentId == null` for body) with `ordinal in fromOrdinal..toOrdinal`, ordered by `ordinal ASC`. */
  fun chunkRange(pageId: String, attachmentId: String?, fromOrdinal: Int, toOrdinal: Int): List<PageChunkRecord>

  fun chunk(id: String): PageChunkRecord?

  fun searchFts(input: ChunkSearchInput): List<ChunkHitOutput>

  fun searchWord(
    word: String,
    pageIds: Set<String>,
    limit: Int,
    languageCode: String = "th",
  ): List<ChunkHitOutput>

  fun upsertVectors(records: List<ChunkVectorRecord>)

  fun vectorsForPages(model: String, pageIds: Set<String>): List<ChunkVectorRecord>

  fun vectorChunkIds(model: String): Set<String>

  fun unembeddedChunks(model: String, limit: Int): List<PageChunkRecord>

  fun vectorCount(model: String? = null): Int

  fun retainVectorModel(model: String): Int

  fun removeVectors(chunkIds: Collection<String>): Int

  fun clearVectors()

  /**
   * Removes chunks (and their FTS/vector rows) for pages not in [livePageIds] or attachments not
   * present in [liveAttachmentsByPage]. Returns number of chunks removed.
   */
  fun purgeOrphans(livePageIds: Set<String>, liveAttachmentsByPage: Map<String, Set<String>>): Int

  fun count(): Int

  fun clear()
}
