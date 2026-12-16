package com.bbpillow.haku.page.chunk

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.bbpillow.haku.language.SynonymTable
import com.bbpillow.haku.language.TextInput
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.index.MatchKind

/**
 * All SQL for page/attachment chunks (`page_chunks`, FTS5 `page_chunks_fts`, `page_chunk_vectors`).
 * Not thread-safe: callers serialize access on the DB thread.
 * Holds personal data: no logging.
 */
class PageChunkStore(
  private val db: SQLiteConnection,
  override val pipeline: TextPipeline,
  private val synonyms: SynonymTable? = null,
) : PageChunkRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON")
    val existingCols = tableColumns("page_chunks")
    if (existingCols.isNotEmpty() && "row_id" !in existingCols) {
      db.execSQL("DROP TABLE IF EXISTS page_chunks_fts")
      db.execSQL("DROP TABLE IF EXISTS page_chunks")
      db.execSQL("DROP TABLE IF EXISTS page_chunk_vectors")
    }
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS page_chunks(" +
        "row_id INTEGER PRIMARY KEY, " +
        "id TEXT NOT NULL UNIQUE, " +
        "page_id TEXT NOT NULL, " +
        "attachment_id TEXT, " +
        "source_name TEXT, " +
        "ordinal INTEGER NOT NULL, " +
        "total_chunks INTEGER NOT NULL, " +
        "char_start INTEGER NOT NULL, " +
        "char_end INTEGER NOT NULL, " +
        "text TEXT NOT NULL, " +
        "normalized TEXT NOT NULL, " +
        "content_hash TEXT NOT NULL, " +
        "updated_ms INTEGER NOT NULL, " +
        "section_key TEXT)",
    )
    db.execSQL(
      "CREATE VIRTUAL TABLE IF NOT EXISTS page_chunks_fts USING fts5(segmented, " +
        "tokenize = \"unicode61 remove_diacritics 0 categories 'L* N* Co Mn Mc'\")",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS page_chunk_vectors(" +
        "chunk_id TEXT PRIMARY KEY, " +
        "page_id TEXT NOT NULL, " +
        "model TEXT NOT NULL, " +
        "vec BLOB NOT NULL)",
    )
    migrateColumns()
    db.execSQL("CREATE INDEX IF NOT EXISTS page_chunks_page ON page_chunks(page_id, ordinal)")
    db.execSQL("CREATE INDEX IF NOT EXISTS page_chunks_section ON page_chunks(page_id, section_key, ordinal)")
    db.execSQL("CREATE INDEX IF NOT EXISTS page_chunks_att ON page_chunks(page_id, attachment_id, ordinal)")
    db.execSQL("CREATE INDEX IF NOT EXISTS page_chunk_vectors_page ON page_chunk_vectors(page_id, model)")
  }

  private fun migrateColumns() {
    val chunkCols = tableColumns("page_chunks")
    addIfMissing("page_chunks", chunkCols, "page_id", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("page_chunks", chunkCols, "attachment_id", "TEXT")
    addIfMissing("page_chunks", chunkCols, "source_name", "TEXT")
    addIfMissing("page_chunks", chunkCols, "ordinal", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("page_chunks", chunkCols, "total_chunks", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("page_chunks", chunkCols, "char_start", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("page_chunks", chunkCols, "char_end", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("page_chunks", chunkCols, "text", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("page_chunks", chunkCols, "normalized", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("page_chunks", chunkCols, "content_hash", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("page_chunks", chunkCols, "updated_ms", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("page_chunks", chunkCols, "section_key", "TEXT")

    val vecCols = tableColumns("page_chunk_vectors")
    addIfMissing("page_chunk_vectors", vecCols, "page_id", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("page_chunk_vectors", vecCols, "model", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("page_chunk_vectors", vecCols, "vec", "BLOB NOT NULL DEFAULT X''")
  }

  private fun tableColumns(table: String): Set<String> =
    query("PRAGMA table_info($table)", emptyList()) { it.getText(1) }.toSet()

  private fun addIfMissing(table: String, existing: Set<String>, name: String, definition: String) {
    if (name !in existing) {
      db.execSQL("ALTER TABLE $table ADD COLUMN $name $definition")
    }
  }

  override fun replacePage(pageId: String, inputs: List<ChunkIndexInput>) {
    require(pageId.isNotBlank()) { "pageId must not be blank" }
    inTransaction {
      val oldHashes = query(
        "SELECT id, content_hash FROM page_chunks WHERE page_id = ?",
        listOf(pageId),
      ) { it.getText(0) to it.getText(1) }.toMap()

      deleteFtsForPage(pageId)
      exec("DELETE FROM page_chunks WHERE page_id = ?", listOf(pageId))

      for (input in inputs) {
        val c = input.chunk
        require(c.pageId == pageId) { "chunk ${c.id} belongs to ${c.pageId}, expected $pageId" }
        val p = pipeline.process(TextInput(input.ftsText, input.languageCode))
        exec(
          "INSERT INTO page_chunks(id, page_id, attachment_id, source_name, ordinal, total_chunks, " +
            "char_start, char_end, text, normalized, content_hash, updated_ms, section_key) " +
            "VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
          listOf(
            c.id,
            c.pageId,
            c.attachmentId,
            c.sourceName,
            c.ordinal,
            c.totalChunks,
            c.charStart,
            c.charEnd,
            c.text,
            p.normalized,
            c.contentHash,
            c.updatedUtcMs,
            c.sectionKey,
          ),
        )
        exec("INSERT INTO page_chunks_fts(rowid, segmented) VALUES(last_insert_rowid(), ?)", listOf(p.segmented))
      }

      val newHashes = inputs.associate { it.chunk.id to it.chunk.contentHash }
      val existingVectorIds = query(
        "SELECT chunk_id FROM page_chunk_vectors WHERE page_id = ?",
        listOf(pageId),
      ) { it.getText(0) }
      val staleVectorIds = existingVectorIds.filter { chunkId ->
        val newHash = newHashes[chunkId]
        newHash == null || oldHashes[chunkId] != newHash
      }
      deleteVectorsBatched(staleVectorIds)
    }
  }

  override fun deleteForPage(pageId: String): Int = inTransaction {
    deleteFtsForPage(pageId)
    val deleted = change("DELETE FROM page_chunks WHERE page_id = ?", listOf(pageId))
    exec("DELETE FROM page_chunk_vectors WHERE page_id = ?", listOf(pageId))
    deleted
  }

  override fun chunksForPage(pageId: String): List<PageChunkRecord> =
    query(
      "SELECT $CHUNK_COLUMNS FROM page_chunks c WHERE c.page_id = ? " +
        "ORDER BY CASE WHEN c.attachment_id IS NULL THEN 0 ELSE 1 END, c.attachment_id ASC, c.ordinal ASC, c.id ASC",
      listOf(pageId),
      ::mapChunkRow,
    )

  override fun chunksInSection(
    pageId: String,
    sectionKey: String,
    attachmentId: String?,
  ): List<PageChunkRecord> = if (attachmentId == null) {
    query(
      "SELECT $CHUNK_COLUMNS FROM page_chunks c " +
        "WHERE c.page_id = ? AND c.attachment_id IS NULL AND c.section_key = ? " +
        "ORDER BY c.ordinal ASC",
      listOf(pageId, sectionKey),
      ::mapChunkRow,
    )
  } else {
    query(
      "SELECT $CHUNK_COLUMNS FROM page_chunks c " +
        "WHERE c.page_id = ? AND c.attachment_id = ? AND c.section_key = ? " +
        "ORDER BY c.ordinal ASC",
      listOf(pageId, attachmentId, sectionKey),
      ::mapChunkRow,
    )
  }

  override fun chunkRange(
    pageId: String,
    attachmentId: String?,
    fromOrdinal: Int,
    toOrdinal: Int,
  ): List<PageChunkRecord> {
    if (toOrdinal < fromOrdinal) return emptyList()
    return if (attachmentId == null) {
      query(
        "SELECT $CHUNK_COLUMNS FROM page_chunks c " +
          "WHERE c.page_id = ? AND c.attachment_id IS NULL AND c.ordinal >= ? AND c.ordinal <= ? " +
          "ORDER BY c.ordinal ASC",
        listOf(pageId, fromOrdinal, toOrdinal),
        ::mapChunkRow,
      )
    } else {
      query(
        "SELECT $CHUNK_COLUMNS FROM page_chunks c " +
          "WHERE c.page_id = ? AND c.attachment_id = ? AND c.ordinal >= ? AND c.ordinal <= ? " +
          "ORDER BY c.ordinal ASC",
        listOf(pageId, attachmentId, fromOrdinal, toOrdinal),
        ::mapChunkRow,
      )
    }
  }

  override fun chunk(id: String): PageChunkRecord? =
    query("SELECT $CHUNK_COLUMNS FROM page_chunks c WHERE c.id = ?", listOf(id), ::mapChunkRow).firstOrNull()

  override fun searchFts(input: ChunkSearchInput): List<ChunkHitOutput> {
    if (input.pageIds.isEmpty() || input.limit <= 0) return emptyList()
    val processed = pipeline.process(TextInput(input.query, input.languageCode))
    if (processed.tokens.isEmpty()) return emptyList()

    val match = if (input.exactPhrase) {
      quoted(processed.segmented)
    } else {
      matchExpression(processed.tokens.map { it.text }, input.languageCode, input.expandSynonyms)
    }
    val pageBatches = input.pageIds.chunked(MAX_SQL_VARS)

    val ftsHits = mutableListOf<ChunkHitOutput>()
    for (batch in pageBatches) {
      val placeholders = placeholders(batch.size)
      ftsHits += query(
        "SELECT $CHUNK_COLUMNS, bm25(page_chunks_fts) " +
          "FROM page_chunks_fts JOIN page_chunks c ON c.row_id = page_chunks_fts.rowid " +
          "WHERE page_chunks_fts MATCH ? AND c.page_id IN ($placeholders) " +
          "ORDER BY bm25(page_chunks_fts) LIMIT ?",
        listOf(match) + batch + listOf(input.limit.toLong()),
      ) { st ->
        ChunkHitOutput(chunk = mapChunkRow(st), score = -st.getDouble(12), kind = MatchKind.WORDS)
      }
    }
    if (ftsHits.isNotEmpty()) {
      return ftsHits
        .sortedWith(compareByDescending<ChunkHitOutput> { it.score }.thenBy { it.chunk.pageId }.thenBy { it.chunk.ordinal }.thenBy { it.chunk.id })
        .take(input.limit)
    }

    val needle = processed.normalized.lowercase()
    if (needle.isEmpty()) return emptyList()
    val subHits = mutableListOf<ChunkHitOutput>()
    for (batch in pageBatches) {
      val placeholders = placeholders(batch.size)
      subHits += query(
        "SELECT $CHUNK_COLUMNS FROM page_chunks c " +
          "WHERE instr(lower(c.normalized), ?) > 0 AND c.page_id IN ($placeholders) " +
          "ORDER BY c.updated_ms DESC, c.ordinal ASC LIMIT ?",
        listOf(needle) + batch + listOf(input.limit.toLong()),
      ) { st ->
        ChunkHitOutput(chunk = mapChunkRow(st), score = 0.0, kind = MatchKind.SUBSTRING)
      }
    }
    return subHits
      .sortedWith(compareByDescending<ChunkHitOutput> { it.chunk.updatedUtcMs }.thenBy { it.chunk.ordinal }.thenBy { it.chunk.id })
      .take(input.limit)
  }

  override fun searchWord(
    word: String,
    pageIds: Set<String>,
    limit: Int,
    languageCode: String,
  ): List<ChunkHitOutput> = searchFts(ChunkSearchInput(query = word, pageIds = pageIds, limit = limit, languageCode = languageCode))

  override fun upsertVectors(records: List<ChunkVectorRecord>) {
    if (records.isEmpty()) return
    inTransaction {
      for (r in records) {
        db.prepare(
          "INSERT OR REPLACE INTO page_chunk_vectors(chunk_id, page_id, model, vec) VALUES(?, ?, ?, ?)",
        ).use { st ->
          st.bindText(1, r.chunkId)
          st.bindText(2, r.pageId)
          st.bindText(3, r.model)
          st.bindBlob(4, toBlob(r.vector))
          st.step()
        }
      }
    }
  }

  override fun vectorsForPages(model: String, pageIds: Set<String>): List<ChunkVectorRecord> {
    if (pageIds.isEmpty()) return emptyList()
    val out = mutableListOf<ChunkVectorRecord>()
    for (batch in pageIds.chunked(MAX_SQL_VARS)) {
      val placeholders = placeholders(batch.size)
      out += query(
        "SELECT chunk_id, page_id, model, vec FROM page_chunk_vectors WHERE model = ? AND page_id IN ($placeholders)",
        listOf(model) + batch,
      ) { st ->
        ChunkVectorRecord(
          chunkId = st.getText(0),
          pageId = st.getText(1),
          model = st.getText(2),
          vector = fromBlob(st.getBlob(3)),
        )
      }
    }
    return out
  }

  override fun vectorChunkIds(model: String): Set<String> =
    query("SELECT chunk_id FROM page_chunk_vectors WHERE model = ?", listOf(model)) { it.getText(0) }.toSet()

  override fun unembeddedChunks(model: String, limit: Int): List<PageChunkRecord> {
    if (limit <= 0) return emptyList()
    return query(
      "SELECT $CHUNK_COLUMNS FROM page_chunks c " +
        "LEFT JOIN page_chunk_vectors v ON v.chunk_id = c.id AND v.model = ? " +
        "WHERE v.chunk_id IS NULL ORDER BY c.updated_ms DESC, c.id ASC LIMIT ?",
      listOf(model, limit.toLong()),
      ::mapChunkRow,
    )
  }

  override fun vectorCount(model: String?): Int =
    if (model == null) {
      scalar("SELECT count(*) FROM page_chunk_vectors", emptyList()).toInt()
    } else {
      scalar("SELECT count(*) FROM page_chunk_vectors WHERE model = ?", listOf(model)).toInt()
    }

  override fun retainVectorModel(model: String): Int =
    change("DELETE FROM page_chunk_vectors WHERE model <> ?", listOf(model))

  override fun removeVectors(chunkIds: Collection<String>): Int {
    if (chunkIds.isEmpty()) return 0
    return inTransaction { deleteVectorsBatched(chunkIds.distinct()) }
  }

  override fun clearVectors() {
    exec("DELETE FROM page_chunk_vectors", emptyList())
  }

  override fun purgeOrphans(
    livePageIds: Set<String>,
    liveAttachmentsByPage: Map<String, Set<String>>,
  ): Int = inTransaction {
    val rows = query("SELECT row_id, id, page_id, attachment_id FROM page_chunks", emptyList()) { st ->
      ChunkRefRow(
        rowid = st.getLong(0),
        id = st.getText(1),
        pageId = st.getText(2),
        attachmentId = if (st.isNull(3)) null else st.getText(3),
      )
    }
    val orphanRowids = mutableListOf<Long>()
    val orphanIds = mutableListOf<String>()
    val liveChunkIds = HashSet<String>(rows.size)
    for (row in rows) {
      val pageLive = row.pageId in livePageIds
      val attLive = row.attachmentId == null || row.attachmentId in liveAttachmentsByPage[row.pageId].orEmpty()
      if (!pageLive || !attLive) {
        orphanRowids += row.rowid
        orphanIds += row.id
      } else {
        liveChunkIds += row.id
      }
    }

    for (batch in orphanRowids.chunked(MAX_SQL_VARS)) {
      exec("DELETE FROM page_chunks_fts WHERE rowid IN (${placeholders(batch.size)})", batch)
    }
    for (batch in orphanIds.chunked(MAX_SQL_VARS)) {
      exec("DELETE FROM page_chunks WHERE id IN (${placeholders(batch.size)})", batch)
    }

    val orphanVectorIds = query("SELECT chunk_id, page_id FROM page_chunk_vectors", emptyList()) { st ->
      st.getText(0) to st.getText(1)
    }.mapNotNull { (chunkId, pageId) ->
      if (pageId !in livePageIds || chunkId !in liveChunkIds) chunkId else null
    }
    deleteVectorsBatched(orphanVectorIds)
    orphanIds.size
  }

  override fun count(): Int = scalar("SELECT count(*) FROM page_chunks", emptyList()).toInt()

  override fun clear() = inTransaction {
    exec("DELETE FROM page_chunks_fts", emptyList())
    exec("DELETE FROM page_chunks", emptyList())
    exec("DELETE FROM page_chunk_vectors", emptyList())
  }

  private fun deleteFtsForPage(pageId: String) {
    val rowids = query("SELECT row_id FROM page_chunks WHERE page_id = ?", listOf(pageId)) { it.getLong(0) }
    for (batch in rowids.chunked(MAX_SQL_VARS)) {
      exec("DELETE FROM page_chunks_fts WHERE rowid IN (${placeholders(batch.size)})", batch)
    }
  }

  private fun deleteVectorsBatched(chunkIds: List<String>): Int {
    if (chunkIds.isEmpty()) return 0
    var removed = 0
    for (batch in chunkIds.chunked(MAX_SQL_VARS)) {
      removed += change("DELETE FROM page_chunk_vectors WHERE chunk_id IN (${placeholders(batch.size)})", batch)
    }
    return removed
  }

  private fun matchExpression(words: List<String>, languageCode: String, expandSynonyms: Boolean): String =
    words.joinToString(" AND ") { word ->
      val variants = if (expandSynonyms && synonyms != null) synonyms.expand(word) else setOf(word)
      val phrases = variants.map { pipeline.process(TextInput(it, languageCode)).segmented }.filter { it.isNotBlank() }
      val terms = if (phrases.isEmpty()) listOf(word) else phrases
      terms.joinToString(" OR ", "(", ")") { quoted(it) }
    }

  /** FTS5 string literal: inner quotes doubled, so no user text can break the MATCH syntax. */
  private fun quoted(s: String): String = "\"" + s.replace("\"", "\"\"") + "\""

  private fun mapChunkRow(st: SQLiteStatement) = PageChunkRecord(
    id = st.getText(0),
    pageId = st.getText(1),
    attachmentId = if (st.isNull(2)) null else st.getText(2),
    sourceName = if (st.isNull(3)) null else st.getText(3),
    ordinal = st.getLong(4).toInt(),
    totalChunks = st.getLong(5).toInt(),
    charStart = st.getLong(6).toInt(),
    charEnd = st.getLong(7).toInt(),
    text = st.getText(8),
    contentHash = st.getText(9),
    updatedUtcMs = st.getLong(10),
    sectionKey = if (st.isNull(11)) null else st.getText(11),
  )

  private fun placeholders(count: Int): String = List(count) { "?" }.joinToString(",")

  private fun scalar(sql: String, args: List<Any?>): Long =
    db.prepare(sql).use { bind(it, args); it.step(); it.getLong(0) }

  private fun change(sql: String, args: List<Any?>): Int {
    exec(sql, args)
    return db.prepare("SELECT changes()").use { it.step(); it.getLong(0).toInt() }
  }

  private fun <T> inTransaction(block: () -> T): T {
    db.execSQL("BEGIN")
    try {
      return block().also { db.execSQL("COMMIT") }
    } catch (e: Throwable) {
      db.execSQL("ROLLBACK")
      throw e
    }
  }

  private fun exec(sql: String, args: List<Any?>) {
    db.prepare(sql).use { bind(it, args); it.step() }
  }

  private fun <T> query(sql: String, args: List<Any?>, row: (SQLiteStatement) -> T): List<T> =
    db.prepare(sql).use { st ->
      bind(st, args)
      buildList { while (st.step()) add(row(st)) }
    }

  private fun bind(st: SQLiteStatement, args: List<Any?>) = args.forEachIndexed { i, a ->
    when (a) {
      null -> st.bindNull(i + 1)
      is Long -> st.bindLong(i + 1, a)
      is Int -> st.bindLong(i + 1, a.toLong())
      else -> st.bindText(i + 1, a.toString())
    }
  }

  private data class ChunkRefRow(
    val rowid: Long,
    val id: String,
    val pageId: String,
    val attachmentId: String?,
  )

  private companion object {
    const val MAX_SQL_VARS = 400
    const val CHUNK_COLUMNS =
      "c.id, c.page_id, c.attachment_id, c.source_name, c.ordinal, c.total_chunks, " +
        "c.char_start, c.char_end, c.text, c.content_hash, c.updated_ms, c.section_key"

    fun toBlob(v: FloatArray): ByteArray {
      val out = ByteArray(v.size * 4)
      v.forEachIndexed { i, f ->
        val bits = f.toRawBits()
        for (b in 0 until 4) out[i * 4 + b] = (bits ushr (8 * b)).toByte()
      }
      return out
    }

    fun fromBlob(bytes: ByteArray): FloatArray = FloatArray(bytes.size / 4) { i ->
      var bits = 0
      for (b in 0 until 4) bits = bits or ((bytes[i * 4 + b].toInt() and 0xFF) shl (8 * b))
      Float.fromBits(bits)
    }
  }
}
