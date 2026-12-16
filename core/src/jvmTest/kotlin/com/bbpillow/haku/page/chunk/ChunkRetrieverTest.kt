package com.bbpillow.haku.page.chunk

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.MatchKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChunkRetrieverTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val words = setOf(
    "ราคา", "ทุน", "กาแฟ", "สด", "คั่วเข้ม", "เครื่องดื่ม", "ร้อน", "เมนู", "อาหาร", "สลัด", "ผัก", "สรุป", "เมื่อวาน", "ขนม",
  )
  private val pipeline = TextPipeline(DictionarySegmenter(words))
  private val store = PageChunkStore(db, pipeline)
  private val retriever = ChunkRetriever(store, pipeline)
  private val at = 1_790_121_600_000L

  @AfterTest fun close() = db.close()

  private fun chunkInput(
    id: String,
    pageId: String,
    text: String,
    ordinal: Int = 0,
    totalChunks: Int = 1,
    attachmentId: String? = null,
    sourceName: String? = null,
    updatedUtcMs: Long = at,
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
      updatedUtcMs = updatedUtcMs,
    )
    return ChunkIndexInput(rec, text)
  }

  @Test fun scopedIsolationIgnoresChunksOutsideInScopePageIds() {
    store.replacePage("p-in", listOf(chunkInput("p-in:body:0", "p-in", "ราคาทุนกาแฟ 120 บาท")))
    store.replacePage("p-out", listOf(chunkInput("p-out:body:0", "p-out", "ราคาทุนกาแฟลับ 999 บาท")))
    store.upsertVectors(
      listOf(
        ChunkVectorRecord("p-in:body:0", "p-in", "m1", floatArrayOf(1f, 0f)),
        ChunkVectorRecord("p-out:body:0", "p-out", "m1", floatArrayOf(1f, 0f)),
      ),
    )

    val out = retriever.retrieve(
      question = "ราคาทุนกาแฟ",
      inScopePageIds = setOf("p-in"),
      queryVector = floatArrayOf(1f, 0f),
      embedModel = "m1",
    )

    assertEquals(listOf("p-in:body:0"), out.chunks.map { it.chunk.id })
    assertEquals(setOf("p-in"), out.pageHits.keys)

    // Vector-only fallback also respects inScopePageIds strictly
    val vecOut = retriever.retrieve(
      question = "เครื่องดื่ม",
      inScopePageIds = setOf("p-in-missing"),
      queryVector = floatArrayOf(1f, 0f),
      embedModel = "m1",
    )
    assertTrue(vecOut.chunks.isEmpty())
    assertTrue(vecOut.pageHits.isEmpty())

    val emptyScope = retriever.retrieve("ราคาทุนกาแฟ", emptySet(), floatArrayOf(1f, 0f), "m1")
    assertTrue(emptyScope.chunks.isEmpty())
    assertTrue(emptyScope.pageHits.isEmpty())
  }

  @Test fun ftsOnlyWorksWithoutVectorsAndOrdersByAndThenDistinctWordsThenBm25() {
    store.replacePage("p-1w-low", listOf(chunkInput("p-1w-low:body:0", "p-1w-low", "ราคา เมนู อาหาร สลัด ผัก ขนม")))
    store.replacePage("p-1w-high", listOf(chunkInput("p-1w-high:body:0", "p-1w-high", "ราคา ราคา ราคา ขนม")))
    store.replacePage("p-2w", listOf(chunkInput("p-2w:body:0", "p-2w", "ราคาทุนอาหาร")))
    store.replacePage("p-and", listOf(chunkInput("p-and:body:0", "p-and", "ราคาทุนกาแฟสด")))

    // Intent/time words ("สรุป", "เมื่อวาน", "ให้หน่อย") are stripped via ContextAssembler.contentWords
    val out = retriever.retrieve(
      "สรุปราคาทุนกาแฟเมื่อวานให้หน่อย",
      setOf("p-1w-low", "p-1w-high", "p-2w", "p-and"),
    )

    assertEquals(
      listOf("p-and:body:0", "p-2w:body:0", "p-1w-high:body:0", "p-1w-low:body:0"),
      out.chunks.map { it.chunk.id },
    )
    assertEquals(3, out.pageHits["p-and"])
    assertEquals(2, out.pageHits["p-2w"])
    assertEquals(1, out.pageHits["p-1w-high"])
    assertEquals(1, out.pageHits["p-1w-low"])
    assertTrue(out.chunks.all { it.kind == MatchKind.WORDS })
  }

  @Test fun ftsHitsAlwaysLeadOverVectorOnlyHits() {
    // 1-word FTS hit with zero cosine beats a cos=1.0 vector-only chunk
    store.replacePage("p-fts", listOf(chunkInput("p-fts:body:0", "p-fts", "กาแฟ ร้อน")))
    store.replacePage("p-vec", listOf(chunkInput("p-vec:body:0", "p-vec", "เครื่องดื่ม ร้อน")))
    val qVec = floatArrayOf(1f, 0f)
    store.upsertVectors(
      listOf(
        ChunkVectorRecord("p-fts:body:0", "p-fts", "m1", floatArrayOf(0f, 1f)), // cos = 0.0
        ChunkVectorRecord("p-vec:body:0", "p-vec", "m1", floatArrayOf(1f, 0f)), // cos = 1.0
      ),
    )

    val oneWordOut = retriever.retrieve("กาแฟ", setOf("p-fts", "p-vec"), queryVector = qVec, embedModel = "m1")
    assertEquals(listOf("p-fts:body:0", "p-vec:body:0"), oneWordOut.chunks.map { it.chunk.id })
    assertEquals(MatchKind.WORDS, oneWordOut.chunks[0].kind)
    assertEquals(MatchKind.SEMANTIC, oneWordOut.chunks[1].kind)

    // 2-word FTS hit beats a 1-word FTS hit even when the 1-word hit has higher cosine
    store.replacePage("p-2w", listOf(chunkInput("p-2w:body:0", "p-2w", "ราคา กาแฟ สลัด")))
    store.replacePage("p-1w", listOf(chunkInput("p-1w:body:0", "p-1w", "กาแฟ สลัด")))
    store.upsertVectors(
      listOf(
        ChunkVectorRecord("p-2w:body:0", "p-2w", "m1", floatArrayOf(0f, 1f)), // cos = 0.0
        ChunkVectorRecord("p-1w:body:0", "p-1w", "m1", floatArrayOf(0.99f, 0.14106736f)), // cos = 0.99
      ),
    )

    val twoWordOut = retriever.retrieve("ราคา กาแฟ", setOf("p-2w", "p-1w", "p-vec"), queryVector = qVec, embedModel = "m1")
    assertEquals(listOf("p-2w:body:0", "p-1w:body:0", "p-vec:body:0"), twoWordOut.chunks.map { it.chunk.id })
    assertEquals(MatchKind.WORDS, twoWordOut.chunks[0].kind)
    assertEquals(MatchKind.WORDS, twoWordOut.chunks[1].kind)
    assertEquals(MatchKind.SEMANTIC, twoWordOut.chunks[2].kind)
  }

  @Test fun vectorTieBreaksAndReordersEqualCoverageFtsHits() {
    store.replacePage("p-bm25", listOf(chunkInput("p-bm25:body:0", "p-bm25", "กาแฟ กาแฟ กาแฟ เมนู")))
    store.replacePage("p-cos-hi", listOf(chunkInput("p-cos-hi:body:0", "p-cos-hi", "กาแฟ สลัด ผัก เมนู อาหาร")))
    store.replacePage("p-cos-mid", listOf(chunkInput("p-cos-mid:body:0", "p-cos-mid", "กาแฟ เมนู อาหาร สลัด ผัก ร้อน")))
    store.replacePage("p-below", listOf(chunkInput("p-below:body:0", "p-below", "กาแฟ สลัด ผัก เมนู อาหาร ขนม สด")))

    val qVec = floatArrayOf(1f, 0f)
    store.upsertVectors(
      listOf(
        ChunkVectorRecord("p-bm25:body:0", "p-bm25", "m1", floatArrayOf(0.5f, 0.8660254f)), // cos = 0.50 < 0.62 -> 0
        ChunkVectorRecord("p-cos-hi:body:0", "p-cos-hi", "m1", floatArrayOf(0.9f, 0.4358899f)), // cos = 0.90 >= 0.62
        ChunkVectorRecord("p-cos-mid:body:0", "p-cos-mid", "m1", floatArrayOf(0.8f, 0.6f)), // cos = 0.80 >= 0.62
        ChunkVectorRecord("p-below:body:0", "p-below", "m1", floatArrayOf(0.6f, 0.8f)), // cos = 0.60 < 0.62 -> 0
      ),
    )

    val out = retriever.retrieve(
      "กาแฟ",
      setOf("p-bm25", "p-cos-hi", "p-cos-mid", "p-below"),
      queryVector = qVec,
      embedModel = "m1",
    )

    assertEquals(
      listOf("p-cos-hi:body:0", "p-cos-mid:body:0", "p-bm25:body:0", "p-below:body:0"),
      out.chunks.map { it.chunk.id },
    )
  }

  @Test fun vectorOnlyFallbackTriggersOnlyWhenFtsBelowMinHitsAndPopulatesPageHits() {
    store.replacePage("p1", listOf(chunkInput("p1:body:0", "p1", "เอสเพรสโซคั่วเข้ม")))
    store.replacePage("p2", listOf(chunkInput("p2:body:0", "p2", "ลาเต้ร้อนแก้วกลาง")))
    store.replacePage("p3", listOf(chunkInput("p3:body:0", "p3", "มัทฉะเย็น")))
    store.replacePage("p4", listOf(chunkInput("p4:body:0", "p4", "ภาษีประจำปี")))
    store.replacePage("p5", listOf(chunkInput("p5:body:0", "p5", "ชาเขียวมะลิ")))

    val qVec = floatArrayOf(1f, 0f)
    store.upsertVectors(
      listOf(
        ChunkVectorRecord("p1:body:0", "p1", "m1", floatArrayOf(0.95f, 0.3122499f)), // cos = 0.95
        ChunkVectorRecord("p2:body:0", "p2", "m1", floatArrayOf(0.80f, 0.6f)), // cos = 0.80
        ChunkVectorRecord("p3:body:0", "p3", "m1", floatArrayOf(0.70f, 0.7141428f)), // cos = 0.70
        ChunkVectorRecord("p4:body:0", "p4", "m1", floatArrayOf(0.50f, 0.8660254f)), // cos = 0.50 < 0.62
        ChunkVectorRecord("p5:body:0", "p5", "m1", floatArrayOf(0.65f, 0.7599342f)), // cos = 0.65 (4th >= floor)
      ),
    )

    // 0 FTS hits -> fills up to MIN_FTS_HITS (3) with top cosine >= 0.62 and populates pageHits
    val zeroFts = retriever.retrieve("เครื่องดื่ม", setOf("p1", "p2", "p3", "p4", "p5"), queryVector = qVec, embedModel = "m1")
    assertEquals(listOf("p1:body:0", "p2:body:0", "p3:body:0"), zeroFts.chunks.map { it.chunk.id })
    assertTrue(zeroFts.chunks.all { it.kind == MatchKind.SEMANTIC })
    assertEquals(mapOf("p1" to 1, "p2" to 1, "p3" to 1), zeroFts.pageHits)

    // 1 FTS hit (< MIN_FTS_HITS) -> FTS hit first, followed by top 2 vector-only hits to reach 3
    store.replacePage("p0a", listOf(chunkInput("p0a:body:0", "p0a", "เครื่องดื่มเย็น")))
    val oneFts = retriever.retrieve("เครื่องดื่ม", setOf("p0a", "p1", "p2", "p3", "p4"), queryVector = qVec, embedModel = "m1")
    assertEquals(listOf("p0a:body:0", "p1:body:0", "p2:body:0"), oneFts.chunks.map { it.chunk.id })
    assertEquals(MatchKind.WORDS, oneFts.chunks[0].kind)
    assertEquals(MatchKind.SEMANTIC, oneFts.chunks[1].kind)
    assertEquals(MatchKind.SEMANTIC, oneFts.chunks[2].kind)
    assertEquals(mapOf("p0a" to 1, "p1" to 1, "p2" to 1), oneFts.pageHits)

    // >= 3 FTS hits -> NO vector-only chunks added even with cos=0.95
    store.replacePage("p0b", listOf(chunkInput("p0b:body:0", "p0b", "เครื่องดื่มปั่น")))
    store.replacePage("p0c", listOf(chunkInput("p0c:body:0", "p0c", "เครื่องดื่มร้อน")))
    val threeFts = retriever.retrieve(
      "เครื่องดื่ม",
      setOf("p0a", "p0b", "p0c", "p1", "p2", "p3"),
      queryVector = qVec,
      embedModel = "m1",
    )
    assertEquals(3, threeFts.chunks.size)
    assertTrue(threeFts.chunks.all { it.kind == MatchKind.WORDS })
    assertFalse("p1" in threeFts.pageHits)
  }

  @Test fun perPageDiversityCapAndBestHitFirstOrder() {
    val p1Inputs = (0 until 8).map { idx ->
      val text = when (idx) {
        7 -> "ราคาทุนกาแฟ ชุดเจ็ด"
        5 -> "ราคาทุน ชุดห้า"
        3 -> "ราคา ราคา ราคา ชุดสาม"
        else -> "ราคา เมนู อาหาร สลัด ชุด $idx"
      }
      chunkInput("p1:body:$idx", "p1", text, ordinal = idx, totalChunks = 8)
    }
    val p2Inputs = (0 until 5).map { idx ->
      val text = when (idx) {
        4 -> "ราคาทุน หน้าสอง"
        else -> "ราคา เมนู หน้าสอง $idx"
      }
      chunkInput("p2:body:$idx", "p2", text, ordinal = idx, totalChunks = 5)
    }
    store.replacePage("p1", p1Inputs)
    store.replacePage("p2", p2Inputs)

    val singlePageOut = retriever.retrieve("ราคาทุนกาแฟ", setOf("p1"))
    assertEquals(ChunkRetriever.SINGLE_PAGE_MAX_CHUNKS, singlePageOut.chunks.size)
    assertEquals("p1:body:7", singlePageOut.chunks[0].chunk.id)
    assertEquals("p1:body:5", singlePageOut.chunks[1].chunk.id)
    assertEquals("p1:body:3", singlePageOut.chunks[2].chunk.id)

    val multiPageOut = retriever.retrieve("ราคาทุนกาแฟ", setOf("p1", "p2"))
    val countsByPage = multiPageOut.chunks.groupingBy { it.chunk.pageId }.eachCount()
    assertEquals(ChunkRetriever.MAX_CHUNKS_PER_PAGE, countsByPage["p1"])
    assertEquals(ChunkRetriever.MAX_CHUNKS_PER_PAGE, countsByPage["p2"])
    assertEquals(6, multiPageOut.chunks.size)
    // Best-hit-first across pages: p1:7 (3w), then p1:5 & p2:4 (both 2w) before any 1w hit
    assertEquals("p1:body:7", multiPageOut.chunks[0].chunk.id)
    assertEquals(setOf("p1:body:5", "p2:body:4"), multiPageOut.chunks.subList(1, 3).map { it.chunk.id }.toSet())
  }

  @Test fun substringFallbackDoesNotGetAndHitCredit() {
    // In PageChunkStore, "xxalpha betax" tokenizes to ["xxalpha", "betax"] so FTS ("alpha" AND "beta") misses,
    // while normalized substring ("alpha beta") matches -> MatchKind.SUBSTRING (must not grant AND credit).
    store.replacePage("p-sub", listOf(chunkInput("p-sub:body:0", "p-sub", "xxalpha betax")))
    val storeOnly = retriever.retrieve("alpha beta", setOf("p-sub"))
    assertEquals(listOf("p-sub:body:0"), storeOnly.chunks.map { it.chunk.id })
    assertEquals(MatchKind.SUBSTRING, storeOnly.chunks.single().kind)

    // Verify via a delegating repository where searchFts returns a SUBSTRING hit (high score) alongside a WORDS hit
    val wordsChunk = PageChunkRecord("p-words:body:0", "p-words", null, null, 0, 1, 0, 10, "alpha beta", "h1", at)
    val subChunk = PageChunkRecord("p-sub:body:0", "p-sub", null, null, 0, 1, 0, 13, "xxalpha betax", "h2", at)
    val repo = object : PageChunkRepository by store {
      override fun searchFts(input: ChunkSearchInput): List<ChunkHitOutput> = listOf(
        ChunkHitOutput(subChunk, score = 100.0, kind = MatchKind.SUBSTRING),
        ChunkHitOutput(wordsChunk, score = 10.0, kind = MatchKind.WORDS),
      )

      override fun searchWord(word: String, pageIds: Set<String>, limit: Int, languageCode: String): List<ChunkHitOutput> =
        listOf(
          ChunkHitOutput(subChunk, score = 50.0, kind = MatchKind.SUBSTRING),
          ChunkHitOutput(wordsChunk, score = 5.0, kind = MatchKind.WORDS),
        )
    }
    val out = ChunkRetriever(repo, pipeline).retrieve("alpha beta", setOf("p-words", "p-sub"))
    // Both matched 2 words, so wordsChunk (inAndHits=true) must beat subChunk (inAndHits=false) despite lower BM25 score
    assertEquals(listOf("p-words:body:0", "p-sub:body:0"), out.chunks.map { it.chunk.id })
    assertEquals(MatchKind.WORDS, out.chunks[0].kind)
    assertEquals(MatchKind.SUBSTRING, out.chunks[1].kind)
  }

  @Test fun singleRealWordsHitStrictlyOutranksMultiWordSubstringHitAndDoesNotInflatePageHits() {
    // Chunk A has 1 real WORDS match ("alpha"), Chunk B matches 2 words only via SUBSTRING ("beta", "gamma").
    store.replacePage("p-words", listOf(chunkInput("p-words:body:0", "p-words", "alpha other")))
    store.replacePage("p-sub", listOf(chunkInput("p-sub:body:0", "p-sub", "xxbeta yygamma")))

    val out = retriever.retrieve("alpha beta gamma", setOf("p-words", "p-sub"))

    assertEquals(listOf("p-words:body:0", "p-sub:body:0"), out.chunks.map { it.chunk.id })
    assertEquals(MatchKind.WORDS, out.chunks[0].kind)
    assertEquals(MatchKind.SUBSTRING, out.chunks[1].kind)
    assertEquals(1, out.pageHits["p-words"])
    // Substring-only page gets 1 fallback credit when selected, never inflated to 2 real word hits
    assertEquals(1, out.pageHits["p-sub"])
  }

  @Test fun mixedCodeIsOnePhraseAndItsSubWordsAreNotSearchedAlone() {
    store.replacePage("p-scatter", listOf(chunkInput("p-scatter:body:0", "p-scatter", "ตาราง P3 และ P9 และ 3 และ 9")))
    store.replacePage("p-phrase", listOf(chunkInput("p-phrase:body:0", "p-phrase", "เฟส P3.9 ใช้ Tavily")))

    val out = retriever.retrieve("P3.9", setOf("p-scatter", "p-phrase"))
    assertEquals(listOf("p-phrase:body:0"), out.chunks.map { it.chunk.id })
    val q = "ใน P3.9, ใช้ AES-256-GCM กับ 127.0.0.1:3847 ไหม"
    assertEquals(listOf("P3.9", "AES-256-GCM", "127.0.0.1:3847"), ChunkRetriever.exactPhrases(q))
    assertTrue(ChunkRetriever.exactPhrases("ราคา 3847 บาท").isEmpty())
  }

  @Test fun exactPhraseSearchCannotBreakMatchSyntax() {
    store.replacePage("p-q", listOf(chunkInput("p-q:body:0", "p-q", "alpha beta")))
    for (q in listOf("a\"b", "\" OR *", "alpha\" AND (beta", "NEAR(a b)")) {
      store.searchFts(ChunkSearchInput(query = q, pageIds = setOf("p-q"), exactPhrase = true))
    }
    assertEquals(
      listOf("p-q:body:0"),
      store.searchFts(ChunkSearchInput(query = "alpha beta", pageIds = setOf("p-q"), exactPhrase = true)).map { it.chunk.id },
    )
    assertTrue(
      store.searchFts(ChunkSearchInput(query = "beta alpha", pageIds = setOf("p-q"), exactPhrase = true))
        .none { it.kind == MatchKind.WORDS },
    )
  }

  @Test fun stopwordsAreIgnoredUnlessTheyAreAllTheQuestionHas() {
    store.replacePage("p-real", listOf(chunkInput("p-real:body:0", "p-real", "กาแฟ")))
    store.replacePage("p-stop", listOf(chunkInput("p-stop:body:0", "p-stop", "ใน ใน ใน")))
    val scope = setOf("p-real", "p-stop")
    assertEquals(listOf("p-real:body:0"), retriever.retrieve("กาแฟ ใน", scope).chunks.map { it.chunk.id })
    assertEquals(listOf("p-stop:body:0"), retriever.retrieve("ใน", scope).chunks.map { it.chunk.id })
  }

  @Test fun maxChunksPerPageIsConfigurableAndDefaultsToThree() {
    for (p in listOf("p1", "p2")) {
      store.replacePage(p, (0 until 8).map { chunkInput("$p:body:$it", p, "ราคา ชุด $it", ordinal = it, totalChunks = 8) })
    }
    val scope = setOf("p1", "p2")
    assertEquals(mapOf("p1" to 3, "p2" to 3), retriever.retrieve("ราคา", scope).chunks.groupingBy { it.chunk.pageId }.eachCount())
    assertEquals(
      mapOf("p1" to 6, "p2" to 6),
      retriever.retrieve("ราคา", scope, maxChunksPerPage = 6).chunks.groupingBy { it.chunk.pageId }.eachCount(),
    )
  }
}
