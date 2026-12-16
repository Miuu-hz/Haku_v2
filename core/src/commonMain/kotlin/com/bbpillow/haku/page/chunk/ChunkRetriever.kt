package com.bbpillow.haku.page.chunk

import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.index.MatchKind
import com.bbpillow.haku.thinking.context.ContextAssembler
import com.bbpillow.haku.thinking.cosine

/** Result of D18-ordered chunk retrieval across an in-scope set of pages. */
data class ChunkRetrievalOutput(
  val chunks: List<ChunkHitOutput>,
  /** Distinct matched question words per page (`pageId -> count`), or `>= 1` for semantic-only fallback hits. */
  val pageHits: Map<String, Int>,
)

/**
 * D18-ordered retriever over [PageChunkRepository], scoped strictly to `inScopePageIds`:
 * 0. Structural scope (`inScopePageIds.isEmpty()` -> empty)
 * 1. Word FTS (full-query AND boost when `>= 2` terms and [MatchKind.WORDS], plus per-word search)
 * 2a. Vector tie-break / re-order within FTS hits (`cos >= minCosine` breaks equal word-coverage ties without demoting stronger word matches)
 * 2b. Vector-only fallback strictly AFTER all FTS hits, only when FTS yields `< MIN_FTS_HITS`
 *
 * Enforces per-page diversity caps (`3` multi-page / `5` single-page) while preserving best-hit-first order.
 */
class ChunkRetriever(
  private val chunks: PageChunkRepository,
  private val pipeline: TextPipeline,
  private val minCosine: Float = DEFAULT_MIN_COSINE,
) {
  private class FtsCandidate(
    val chunk: PageChunkRecord,
    var inAndHits: Boolean = false,
    var scoreSum: Double = 0.0,
    var kind: MatchKind = MatchKind.WORDS,
    val matchedWords: MutableSet<String> = linkedSetOf(),
    val substringWords: MutableSet<String> = linkedSetOf(),
    var cosAboveFloor: Float = 0f,
    var phraseHits: Int = 0,
  )

  fun retrieve(
    question: String,
    inScopePageIds: Set<String>,
    queryVector: FloatArray? = null,
    embedModel: String? = null,
    languageCode: String = "th",
    maxChunksPerPage: Int = MAX_CHUNKS_PER_PAGE,
  ): ChunkRetrievalOutput {
    if (inScopePageIds.isEmpty()) return ChunkRetrievalOutput(emptyList(), emptyMap())

    // Mixed codes (P3.9, AES-256-GCM) are one phrase each; their sub-words are not searched alone.
    val phrases = exactPhrases(question)
    val withoutPhrases = phrases.fold(question) { q, p -> q.replace(p, " ") }
    val allTerms = ContextAssembler.contentWords(pipeline, withoutPhrases, languageCode)
    val terms = allTerms.filterNot { it in STOPWORDS }.ifEmpty { allTerms }
    val ftsById = linkedMapOf<String, FtsCandidate>()
    val pageWords = linkedMapOf<String, MutableSet<String>>()
    val substringPageIds = linkedSetOf<String>()

    // Tier 0: exact phrases; a phrase hit outranks single-word hits
    for (phrase in phrases) {
      val phraseHits = chunks.searchFts(
        ChunkSearchInput(
          query = phrase,
          pageIds = inScopePageIds,
          limit = FTS_PER_WORD_LIMIT,
          languageCode = languageCode,
          exactPhrase = true,
        ),
      )
      for (hit in phraseHits) {
        if (hit.chunk.pageId !in inScopePageIds) continue
        val cand = ftsById.getOrPut(hit.chunk.id) { FtsCandidate(hit.chunk, kind = hit.kind) }
        cand.scoreSum += hit.score
        if (hit.kind == MatchKind.WORDS) {
          cand.kind = MatchKind.WORDS
          cand.phraseHits++
          cand.matchedWords += phrase
          pageWords.getOrPut(hit.chunk.pageId) { linkedSetOf() } += phrase
        } else {
          cand.substringWords += phrase
          substringPageIds += hit.chunk.pageId
        }
      }
    }

    // Tier 1a: full cleaned query AND boost (when >= 2 terms); inAndHits only for WORDS (not SUBSTRING)
    if (terms.size >= 2) {
      val andHits = chunks.searchFts(
        ChunkSearchInput(
          query = terms.joinToString(" "),
          pageIds = inScopePageIds,
          limit = FTS_PER_WORD_LIMIT,
          languageCode = languageCode,
        ),
      )
      for (hit in andHits) {
        if (hit.chunk.pageId !in inScopePageIds) continue
        val cand = ftsById.getOrPut(hit.chunk.id) { FtsCandidate(hit.chunk, kind = hit.kind) }
        cand.scoreSum += hit.score
        if (hit.kind == MatchKind.WORDS) {
          cand.inAndHits = true
          cand.kind = MatchKind.WORDS
          cand.matchedWords += terms
          pageWords.getOrPut(hit.chunk.pageId) { linkedSetOf() } += terms
        } else {
          cand.substringWords += terms
          substringPageIds += hit.chunk.pageId
        }
      }
    }

    // Tier 1b: per-word search across inScopePageIds
    for (word in terms) {
      val wordHits = chunks.searchWord(
        word = word,
        pageIds = inScopePageIds,
        limit = FTS_PER_WORD_LIMIT,
        languageCode = languageCode,
      )
      for (hit in wordHits) {
        if (hit.chunk.pageId !in inScopePageIds) continue
        val cand = ftsById.getOrPut(hit.chunk.id) { FtsCandidate(hit.chunk, kind = hit.kind) }
        cand.scoreSum += hit.score
        if (hit.kind == MatchKind.WORDS) {
          cand.kind = MatchKind.WORDS
          cand.matchedWords += word
          pageWords.getOrPut(hit.chunk.pageId) { linkedSetOf() } += word
        } else {
          cand.substringWords += word
          substringPageIds += hit.chunk.pageId
        }
      }
    }

    // Load scoped vectors once when available for Tier 2a tie-break and/or Tier 2b fallback
    val hasQueryVector = queryVector != null && queryVector.isNotEmpty() && !embedModel.isNullOrBlank()
    val scoredVectors: List<Pair<ChunkVectorRecord, Float>> = if (hasQueryVector) {
      chunks.vectorsForPages(embedModel!!, inScopePageIds)
        .asSequence()
        .filter { it.pageId in inScopePageIds && it.vector.size == queryVector!!.size }
        .map { it to cosine(queryVector, it.vector) }
        .toList()
    } else {
      emptyList()
    }

    // Tier 2a: vector tie-break / re-order within FTS tier
    if (ftsById.isNotEmpty() && scoredVectors.isNotEmpty()) {
      val cosByChunkId = HashMap<String, Float>(scoredVectors.size)
      for ((vec, sim) in scoredVectors) {
        cosByChunkId[vec.chunkId] = sim
      }
      for (cand in ftsById.values) {
        val sim = cosByChunkId[cand.chunk.id] ?: 0f
        cand.cosAboveFloor = if (sim >= minCosine) sim else 0f
      }
    }

    val ftsRanked = ftsById.values.sortedWith(
      compareByDescending<FtsCandidate> { it.matchedWords.isNotEmpty() }
        .thenByDescending { it.phraseHits }
        .thenByDescending { it.inAndHits }
        .thenByDescending { it.matchedWords.size }
        .thenByDescending { it.cosAboveFloor }
        .thenByDescending { it.scoreSum }
        .thenByDescending { it.substringWords.size }
        .thenByDescending { it.chunk.updatedUtcMs }
        .thenBy { it.chunk.ordinal }
        .thenBy { it.chunk.id },
    )

    // Per-page diversity cap preserving best-hit-first order
    val ftsDistinctPages = ftsRanked.asSequence().map { it.chunk.pageId }.distinct().count()
    val perPageCap = if (ftsDistinctPages <= 1) maxOf(SINGLE_PAGE_MAX_CHUNKS, maxChunksPerPage) else maxChunksPerPage
    val pageCounts = linkedMapOf<String, Int>()
    val selected = mutableListOf<ChunkHitOutput>()

    for (cand in ftsRanked) {
      val count = pageCounts[cand.chunk.pageId] ?: 0
      if (count >= perPageCap) continue
      pageCounts[cand.chunk.pageId] = count + 1
      selected += ChunkHitOutput(chunk = cand.chunk, score = cand.scoreSum, kind = cand.kind)
    }

    val pageHits = pageWords.mapValuesTo(linkedMapOf()) { it.value.size }
    for (hit in selected) {
      val pid = hit.chunk.pageId
      if (pid in substringPageIds) {
        pageHits[pid] = maxOf(pageHits[pid] ?: 0, 1)
      }
    }

    // Tier 2b: vector-only fallback strictly AFTER FTS hits when ftsSelected.size < MIN_FTS_HITS
    if (selected.size < MIN_FTS_HITS && scoredVectors.isNotEmpty()) {
      val topSemanticVectors = scoredVectors
        .asSequence()
        .filter { (vec, sim) -> sim >= minCosine && vec.chunkId !in ftsById }
        .sortedWith(compareByDescending<Pair<ChunkVectorRecord, Float>> { it.second }.thenBy { it.first.chunkId })
        .take(VECTOR_TOP_K)

      for ((vec, sim) in topSemanticVectors) {
        if (selected.size >= MIN_FTS_HITS) break
        val record = chunks.chunk(vec.chunkId) ?: continue
        if (record.pageId !in inScopePageIds) continue
        val count = pageCounts[record.pageId] ?: 0
        if (count >= maxChunksPerPage) continue
        pageCounts[record.pageId] = count + 1
        selected += ChunkHitOutput(chunk = record, score = sim.toDouble(), kind = MatchKind.SEMANTIC)
        pageHits[record.pageId] = maxOf(pageHits[record.pageId] ?: 0, 1)
      }
    }

    return ChunkRetrievalOutput(
      chunks = selected,
      pageHits = pageHits,
    )
  }

  companion object {
    const val DEFAULT_MIN_COSINE = 0.62f
    const val MIN_FTS_HITS = 3
    const val MAX_CHUNKS_PER_PAGE = 3
    const val SINGLE_PAGE_MAX_CHUNKS = 5
    const val FTS_PER_WORD_LIMIT = 160
    const val VECTOR_TOP_K = 24

    /** Thai function words; applied to chunk search only, and ignored when they are all the question has. */
    private val STOPWORDS = setOf(
      "ใน", "อยู่", "จะ", "ใช้", "ตัว", "ตาม", "กันแน่", "ที่", "ของ", "และ", "หรือ", "คือ", "เป็น", "ได้", "ไหม", "มี", "กับ", "จาก", "ให้", "แล้ว",
    )

    /** Tokens that mix letters, digits and inner punctuation (P3.9, AES-256-GCM, 127.0.0.1:3847), as written. */
    internal fun exactPhrases(question: String): List<String> {
      val out = linkedSetOf<String>()
      var i = 0
      while (i < question.length) {
        if (!isRunChar(question[i])) { i++; continue }
        var j = i
        while (j < question.length && isRunChar(question[j])) j++
        val core = question.substring(i, j).trim { !it.isAsciiAlnum() }
        val letter = core.any { it.isAsciiLetter() }
        val digit = core.any { it in '0'..'9' }
        val inner = core.any { !it.isAsciiAlnum() }
        if ((letter && digit) || ((letter || digit) && inner)) out += core
        i = j
      }
      return out.toList()
    }

    private fun isRunChar(c: Char) = c.isAsciiAlnum() || c in ".:-_/"
    private fun Char.isAsciiLetter() = this in 'A'..'Z' || this in 'a'..'z'
    private fun Char.isAsciiAlnum() = isAsciiLetter() || this in '0'..'9'
  }
}
