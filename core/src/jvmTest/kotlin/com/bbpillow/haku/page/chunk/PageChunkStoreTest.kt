package com.bbpillow.haku.page.chunk

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.thaiSynonyms
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.MatchKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageChunkStoreTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val words = setOf("กาแฟ", "สลัด", "ประชุม", "แผนงาน", "คั่วเข้ม")
  private val pipeline = TextPipeline(DictionarySegmenter(words))
  private val store = PageChunkStore(db, pipeline)
  private val at = 1_790_121_600_000L

  @AfterTest fun close() = db.close()

  private fun input(
    id: String,
    pageId: String,
    text: String,
    attachmentId: String? = null,
    sourceName: String? = null,
    ordinal: Int = 0,
    totalChunks: Int = 1,
    ftsText: String = text,
    sectionKey: String? = null,
  ): ChunkIndexInput {
    val rec = PageChunkRecord(
      id = id,
      pageId = pageId,
      attachmentId = attachmentId,
      sourceName = sourceName,
      ordinal = ordinal,
      totalChunks = totalChunks,
      charStart = 0,
      charEnd = text.length,
      text = text,
      contentHash = PageChunker.contentHash(text),
      updatedUtcMs = at,
      sectionKey = sectionKey,
    )
    return ChunkIndexInput(rec, ftsText)
  }

  @Test fun schemaCreationAndIdempotentReinitMigrationPreserveData() {
    val c1 = input("p1:body:0", "p1", "ดื่มกาแฟตอนเช้า")
    store.replacePage("p1", listOf(c1))
    store.upsertVectors(listOf(ChunkVectorRecord(c1.chunk.id, "p1", "m1", floatArrayOf(0.5f, -0.25f))))

    // Re-init on existing DB must be idempotent
    val reopened = PageChunkStore(db, pipeline)
    assertEquals(1, reopened.count())
    assertEquals(1, reopened.vectorCount("m1"))
    assertNotNull(reopened.chunk("p1:body:0"))

    // Minimal pre-existing tables missing newer columns migrate cleanly
    val legacyDb = BundledSQLiteDriver().open(":memory:")
    try {
      legacyDb.execSQL("CREATE TABLE page_chunks(id TEXT PRIMARY KEY)")
      legacyDb.execSQL("CREATE TABLE page_chunk_vectors(chunk_id TEXT PRIMARY KEY)")
      val migrated = PageChunkStore(legacyDb, pipeline)
      migrated.replacePage("p2", listOf(input("p2:body:0", "p2", "ประชุมทีม")))
      assertEquals(1, migrated.count())
    } finally {
      legacyDb.close()
    }
  }

  @Test fun replacePagePreservesVectorsWhenHashUnchangedAndDropsChangedOrRemoved() {
    val body = input("p1:body:0", "p1", "ร่างแผนงาน")
    val att0 = input("p1:att:a1:0", "p1", "เนื้อหาไฟล์ส่วนหนึ่ง", attachmentId = "a1", sourceName = "doc.txt", ordinal = 0, totalChunks = 2)
    val att1 = input("p1:att:a1:1", "p1", "เนื้อหาไฟล์ส่วนสอง", attachmentId = "a1", sourceName = "doc.txt", ordinal = 1, totalChunks = 2)
    store.replacePage("p1", listOf(body, att0, att1))
    store.upsertVectors(
      listOf(
        ChunkVectorRecord(body.chunk.id, "p1", "gemma", floatArrayOf(1f, 2f)),
        ChunkVectorRecord(att0.chunk.id, "p1", "gemma", floatArrayOf(3f, 4f)),
        ChunkVectorRecord(att1.chunk.id, "p1", "gemma", floatArrayOf(5f, 6f)),
      ),
    )

    // Edit body, keep att0 unchanged (same text & hash), drop att1
    val bodyEdited = input("p1:body:0", "p1", "ร่างแผนงานฉบับใหม่")
    val att0Kept = att0.copy(chunk = att0.chunk.copy(totalChunks = 1))
    store.replacePage("p1", listOf(bodyEdited, att0Kept))

    assertEquals(setOf(att0.chunk.id), store.vectorChunkIds("gemma"))
    val keptVecs = store.vectorsForPages("gemma", setOf("p1"))
    assertEquals(1, keptVecs.size)
    assertContentEquals(floatArrayOf(3f, 4f), keptVecs.single().vector)
    assertEquals(listOf(bodyEdited.chunk.id), store.unembeddedChunks("gemma", 10).map { it.id })
  }

  @Test fun scopedSearchWordAndSearchFtsIsolatePageIdsAndBatchOver400Ids() {
    store.replacePage("p1", listOf(input("p1:body:0", "p1", "zebrafish notebook")))
    store.replacePage("p2", listOf(input("p2:body:0", "p2", "zebrafish secret")))

    val wordHits = store.searchWord("zebrafish", setOf("p1"), limit = 10)
    assertEquals(listOf("p1:body:0"), wordHits.map { it.chunk.id })
    assertEquals(MatchKind.WORDS, wordHits.single().kind)

    val manyPageIds = (listOf("p1") + (1..450).map { "other-$it" }).toSet()
    val batchedHits = store.searchFts(ChunkSearchInput("zebrafish", manyPageIds, limit = 10))
    assertEquals(listOf("p1:body:0"), batchedHits.map { it.chunk.id })
    assertTrue(store.searchWord("zebrafish", emptySet(), limit = 10).isEmpty())
  }

  @Test fun substringFallbackMatchesWhenFtsReturnsEmpty() {
    store.replacePage("p1", listOf(input("p1:body:0", "p1", "microarchitecture specs")))
    store.replacePage("p2", listOf(input("p2:body:0", "p2", "microarchitecture other")))

    val hits = store.searchWord("roarchitec", setOf("p1"), limit = 10)

    assertEquals(1, hits.size)
    assertEquals("p1:body:0", hits.single().chunk.id)
    assertEquals(MatchKind.SUBSTRING, hits.single().kind)
    assertEquals(0.0, hits.single().score)
  }

  @Test fun vectorFloat32RoundTripAndModelRetention() {
    val c1 = input("p1:body:0", "p1", "one")
    val c2 = input("p2:body:0", "p2", "two")
    store.replacePage("p1", listOf(c1))
    store.replacePage("p2", listOf(c2))

    val vec1 = floatArrayOf(0.25f, -1.5f, Float.MIN_VALUE, 3.4e38f)
    store.upsertVectors(
      listOf(
        ChunkVectorRecord(c1.chunk.id, "p1", "m1", vec1),
        ChunkVectorRecord(c2.chunk.id, "p2", "old", floatArrayOf(9f, 8f)),
      ),
    )

    assertEquals(2, store.vectorCount())
    assertEquals(1, store.vectorCount("m1"))
    val fetched = store.vectorsForPages("m1", setOf("p1", "p2"))
    assertEquals(1, fetched.size)
    assertContentEquals(vec1, fetched.single().vector)

    assertEquals(1, store.retainVectorModel("m1"))
    assertEquals(0, store.vectorCount("old"))
    assertEquals(1, store.removeVectors(listOf(c1.chunk.id)))
    assertEquals(0, store.vectorCount())

    store.upsertVectors(listOf(ChunkVectorRecord(c1.chunk.id, "p1", "m1", vec1)))
    store.clearVectors()
    assertEquals(0, store.vectorCount())
  }

  @Test fun deleteForPagePurgeOrphansAndClear() {
    val p1Body = input("p1:body:0", "p1", "สลัดผัก")
    val p1AttKeep = input("p1:att:keep:0", "p1", "ไฟล์เก็บไว้", attachmentId = "keep", sourceName = "keep.txt")
    val p1AttDrop = input("p1:att:drop:0", "p1", "ไฟล์ที่ถูกลบ", attachmentId = "drop", sourceName = "drop.txt")
    val p2Body = input("p2:body:0", "p2", "กาแฟคั่วเข้ม")
    store.replacePage("p1", listOf(p1Body, p1AttKeep, p1AttDrop))
    store.replacePage("p2", listOf(p2Body))
    store.upsertVectors(
      listOf(
        ChunkVectorRecord(p1Body.chunk.id, "p1", "m1", floatArrayOf(1f)),
        ChunkVectorRecord(p1AttKeep.chunk.id, "p1", "m1", floatArrayOf(2f)),
        ChunkVectorRecord(p1AttDrop.chunk.id, "p1", "m1", floatArrayOf(3f)),
        ChunkVectorRecord(p2Body.chunk.id, "p2", "m1", floatArrayOf(4f)),
      ),
    )

    // purgeOrphans removes deleted page p2 and dropped attachment att-drop on live page p1
    val purged = store.purgeOrphans(
      livePageIds = setOf("p1"),
      liveAttachmentsByPage = mapOf("p1" to setOf("keep")),
    )
    assertEquals(2, purged)
    assertEquals(listOf(p1Body.chunk.id, p1AttKeep.chunk.id), store.chunksForPage("p1").map { it.id })
    assertEquals(setOf(p1Body.chunk.id, p1AttKeep.chunk.id), store.vectorChunkIds("m1"))
    assertNull(store.chunk(p2Body.chunk.id))

    // deleteForPage removes remaining chunks and vectors for p1
    assertEquals(2, store.deleteForPage("p1"))
    assertEquals(0, store.count())
    assertEquals(0, store.vectorCount())

    store.replacePage("p3", listOf(input("p3:body:0", "p3", "สาม")))
    store.upsertVectors(listOf(ChunkVectorRecord("p3:body:0", "p3", "m1", floatArrayOf(1f))))
    store.clear()
    assertEquals(0, store.count())
    assertEquals(0, store.vectorCount())
  }

  @Test fun thaiSynonymsMatchAcrossLanguagesAndRespectExpandSynonymsFlag() {
    val synWords = words + setOf("ร้อน", "หมอ", "แพทย์", "ตรวจ", "คนไข้")
    val synPipeline = TextPipeline(DictionarySegmenter(synWords))
    val synDb = BundledSQLiteDriver().open(":memory:")
    try {
      val synStore = PageChunkStore(synDb, synPipeline, thaiSynonyms)
      synStore.replacePage("p1", listOf(input("p1:body:0", "p1", "ดื่มกาแฟร้อน")))
      synStore.replacePage("p2", listOf(input("p2:body:0", "p2", "แพทย์ตรวจคนไข้")))

      val coffeeHits = synStore.searchFts(ChunkSearchInput("coffee", setOf("p1", "p2")))
      assertEquals(listOf("p1:body:0"), coffeeHits.map { it.chunk.id })
      assertEquals(MatchKind.WORDS, coffeeHits.single().kind)

      val doctorHits = synStore.searchFts(ChunkSearchInput("หมอ", setOf("p1", "p2")))
      assertEquals(listOf("p2:body:0"), doctorHits.map { it.chunk.id })
      assertEquals(MatchKind.WORDS, doctorHits.single().kind)

      assertTrue(synStore.searchFts(ChunkSearchInput("coffee", setOf("p1", "p2"), expandSynonyms = false)).isEmpty())
      assertTrue(synStore.searchFts(ChunkSearchInput("หมอ", setOf("p1", "p2"), expandSynonyms = false)).isEmpty())
    } finally {
      synDb.close()
    }
  }

  @Test fun chunksInSectionReturnsOrderedBodyChunksForSectionOnly() {
    store.replacePage(
      "p1",
      listOf(
        input("p1:body:0", "p1", "ส่วนเอ หนึ่ง", ordinal = 0, totalChunks = 3, sectionKey = "sec-a"),
        input("p1:body:1", "p1", "ส่วนเอ สอง", ordinal = 1, totalChunks = 3, sectionKey = "sec-a"),
        input("p1:body:2", "p1", "ส่วนบี หนึ่ง", ordinal = 2, totalChunks = 3, sectionKey = "sec-b"),
        input("p1:att:a1:0", "p1", "ไฟล์แนบ", attachmentId = "a1", sourceName = "a.txt", ordinal = 0, totalChunks = 1, sectionKey = null),
      ),
    )
    store.replacePage(
      "p2",
      listOf(input("p2:body:0", "p2", "หน้าอื่น", ordinal = 0, totalChunks = 1, sectionKey = "sec-a")),
    )

    val secA = store.chunksInSection("p1", "sec-a")
    assertEquals(listOf("p1:body:0", "p1:body:1"), secA.map { it.id })
    assertEquals(listOf(0, 1), secA.map { it.ordinal })
    assertTrue(secA.all { it.sectionKey == "sec-a" })

    assertEquals(listOf("p1:body:2"), store.chunksInSection("p1", "sec-b").map { it.id })
    assertTrue(store.chunksInSection("p1", "missing").isEmpty())
  }

  @Test fun chunksInSectionWithAttachmentIdReturnsOnlyThatAttachmentsHeadingSectionInOrder() {
    store.replacePage(
      "p1",
      listOf(
        input("p1:body:0", "p1", "body", ordinal = 0, totalChunks = 1, sectionKey = "md:0"),
        input("p1:att:a1:0", "p1", "a1 sec0 c0", attachmentId = "a1", sourceName = "plan.md", ordinal = 0, totalChunks = 3, sectionKey = "md:0"),
        input("p1:att:a1:1", "p1", "a1 sec0 c1", attachmentId = "a1", sourceName = "plan.md", ordinal = 1, totalChunks = 3, sectionKey = "md:0"),
        input("p1:att:a1:2", "p1", "a1 sec1 c2", attachmentId = "a1", sourceName = "plan.md", ordinal = 2, totalChunks = 3, sectionKey = "md:1"),
        input("p1:att:a2:0", "p1", "a2 sec0 c0", attachmentId = "a2", sourceName = "other.md", ordinal = 0, totalChunks = 1, sectionKey = "md:0"),
      ),
    )

    val a1Sec0 = store.chunksInSection("p1", "md:0", attachmentId = "a1")
    assertEquals(listOf("p1:att:a1:0", "p1:att:a1:1"), a1Sec0.map { it.id })
    assertEquals(listOf(0, 1), a1Sec0.map { it.ordinal })

    assertEquals(listOf("p1:att:a1:2"), store.chunksInSection("p1", "md:1", attachmentId = "a1").map { it.id })
    assertEquals(listOf("p1:att:a2:0"), store.chunksInSection("p1", "md:0", attachmentId = "a2").map { it.id })
    assertEquals(listOf("p1:body:0"), store.chunksInSection("p1", "md:0").map { it.id })
  }

  @Test fun vacuumPreservesExplicitRowIdMappingBetweenChunksAndFts() {
    store.replacePage("p1", listOf(input("p1:body:0", "p1", "ดื่มกาแฟตอนเช้า")))
    store.replacePage("p2", listOf(input("p2:body:0", "p2", "กินสลัดผัก")))
    store.replacePage("p3", listOf(input("p3:body:0", "p3", "ประชุมแผนงาน")))

    // Delete middle page to create a row_id gap before VACUUM
    assertEquals(1, store.deleteForPage("p2"))
    db.execSQL("VACUUM")

    val p1Hits = store.searchWord("กาแฟ", setOf("p1", "p2", "p3"), limit = 10)
    assertEquals(listOf("p1:body:0"), p1Hits.map { it.chunk.id })
    assertEquals(MatchKind.WORDS, p1Hits.single().kind)

    val p3Hits = store.searchWord("ประชุม", setOf("p1", "p2", "p3"), limit = 10)
    assertEquals(listOf("p3:body:0"), p3Hits.map { it.chunk.id })
    assertEquals(MatchKind.WORDS, p3Hits.single().kind)

    // Deleting p1 after VACUUM removes p1's exact FTS row while leaving p3's FTS row intact
    assertEquals(1, store.deleteForPage("p1"))
    assertTrue(store.searchWord("กาแฟ", setOf("p1", "p2", "p3"), limit = 10).isEmpty())
    val p3After = store.searchWord("ประชุม", setOf("p1", "p2", "p3"), limit = 10)
    assertEquals(listOf("p3:body:0"), p3After.map { it.chunk.id })
  }

  @Test fun chunkRangeReturnsExactOrderedSliceForBodyAndAttachments() {
    val bodyInputs = (0 until 5).map { i ->
      input("p1:body:$i", "p1", "body-$i", ordinal = i, totalChunks = 5, sectionKey = "sec-1")
    }
    val att1Inputs = (0 until 4).map { i ->
      input("p1:att:a1:$i", "p1", "att1-$i", attachmentId = "a1", sourceName = "a1.txt", ordinal = i, totalChunks = 4)
    }
    val att2Inputs = (0 until 2).map { i ->
      input("p1:att:a2:$i", "p1", "att2-$i", attachmentId = "a2", sourceName = "a2.txt", ordinal = i, totalChunks = 2)
    }
    store.replacePage("p1", bodyInputs + att1Inputs + att2Inputs)
    store.replacePage("p2", listOf(input("p2:body:1", "p2", "other", ordinal = 1, totalChunks = 1, sectionKey = "sec-1")))

    val bodySlice = store.chunkRange("p1", attachmentId = null, fromOrdinal = 1, toOrdinal = 3)
    assertEquals(listOf("p1:body:1", "p1:body:2", "p1:body:3"), bodySlice.map { it.id })
    assertEquals(listOf(1, 2, 3), bodySlice.map { it.ordinal })

    val attSlice = store.chunkRange("p1", attachmentId = "a1", fromOrdinal = 1, toOrdinal = 2)
    assertEquals(listOf("p1:att:a1:1", "p1:att:a1:2"), attSlice.map { it.id })
    assertEquals(listOf(1, 2), attSlice.map { it.ordinal })

    assertTrue(store.chunkRange("p1", attachmentId = null, fromOrdinal = 3, toOrdinal = 1).isEmpty())
  }

  @Test fun preRowIdTableUpgradesCleanlyAndMigrateColumnsAddsSectionKeyWhenRowIdPresent() {
    // Table with row_id but missing section_key preserves rows and adds section_key
    val withRowIdDb = BundledSQLiteDriver().open(":memory:")
    try {
      withRowIdDb.execSQL(
        "CREATE TABLE page_chunks(" +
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
          "updated_ms INTEGER NOT NULL)",
      )
      withRowIdDb.execSQL(
        "CREATE VIRTUAL TABLE page_chunks_fts USING fts5(segmented, " +
          "tokenize = \"unicode61 remove_diacritics 0 categories 'L* N* Co Mn Mc'\")",
      )
      withRowIdDb.execSQL("CREATE TABLE page_chunk_vectors(chunk_id TEXT PRIMARY KEY, page_id TEXT NOT NULL, model TEXT NOT NULL, vec BLOB NOT NULL)")
      withRowIdDb.execSQL(
        "INSERT INTO page_chunks(id, page_id, attachment_id, source_name, ordinal, total_chunks, " +
          "char_start, char_end, text, normalized, content_hash, updated_ms) " +
          "VALUES('p-old:body:0', 'p-old', NULL, NULL, 0, 1, 0, 10, 'old chunk', 'old chunk', '0000000000000001', 1000)",
      )
      withRowIdDb.execSQL("INSERT INTO page_chunks_fts(rowid, segmented) VALUES(last_insert_rowid(), 'old chunk')")

      val migrated = PageChunkStore(withRowIdDb, pipeline)

      val cols = withRowIdDb.prepare("PRAGMA table_info(page_chunks)").use { st ->
        buildSet { while (st.step()) add(st.getText(1)) }
      }
      assertTrue("row_id" in cols)
      assertTrue("section_key" in cols)
      val legacy = assertNotNull(migrated.chunk("p-old:body:0"))
      assertNull(legacy.sectionKey)

      migrated.replacePage("p-new", listOf(input("p-new:body:0", "p-new", "กาแฟ", sectionKey = "h1")))
      assertEquals(listOf("p-new:body:0"), migrated.chunksInSection("p-new", "h1").map { it.id })
    } finally {
      withRowIdDb.close()
    }

    // Legacy dev table without row_id is dropped and recreated cleanly
    val w4Db = BundledSQLiteDriver().open(":memory:")
    try {
      w4Db.execSQL(
        "CREATE TABLE page_chunks(" +
          "id TEXT PRIMARY KEY, " +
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
          "updated_ms INTEGER NOT NULL)",
      )
      w4Db.execSQL(
        "CREATE VIRTUAL TABLE page_chunks_fts USING fts5(segmented, " +
          "tokenize = \"unicode61 remove_diacritics 0 categories 'L* N* Co Mn Mc'\")",
      )
      w4Db.execSQL("CREATE TABLE page_chunk_vectors(chunk_id TEXT PRIMARY KEY, page_id TEXT NOT NULL, model TEXT NOT NULL, vec BLOB NOT NULL)")
      w4Db.execSQL(
        "INSERT INTO page_chunks(id, page_id, attachment_id, source_name, ordinal, total_chunks, " +
          "char_start, char_end, text, normalized, content_hash, updated_ms) " +
          "VALUES('p-old:body:0', 'p-old', NULL, NULL, 0, 1, 0, 10, 'old chunk', 'old chunk', '0000000000000001', 1000)",
      )

      val recreated = PageChunkStore(w4Db, pipeline)
      val cols = w4Db.prepare("PRAGMA table_info(page_chunks)").use { st ->
        buildSet { while (st.step()) add(st.getText(1)) }
      }
      assertTrue("row_id" in cols)
      assertTrue("section_key" in cols)
      assertNull(recreated.chunk("p-old:body:0"))

      recreated.replacePage("p-new", listOf(input("p-new:body:0", "p-new", "กาแฟ", sectionKey = "h1")))
      assertEquals(listOf("p-new:body:0"), recreated.chunksInSection("p-new", "h1").map { it.id })
    } finally {
      w4Db.close()
    }
  }
}
