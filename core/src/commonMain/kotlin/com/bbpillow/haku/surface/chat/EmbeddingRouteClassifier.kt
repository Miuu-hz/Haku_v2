package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.thinking.TextEmbedder
import com.bbpillow.haku.thinking.cosine
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Layer 2 embedding classifier using EmbeddingGemma classification prompts.
 * Scores a question against [builtIn] and user-corrected exemplars using the mean of the top [TOP_K]
 * cosine similarities per route. Never throws (except [CancellationException]) and never logs text.
 */
class EmbeddingRouteClassifier(
  private val embedder: TextEmbedder,
  private val builtIn: List<RouteExampleRecord> = RouteExemplars.BUILT_IN,
) {
  private val builtInCache = mutableMapOf<String, FloatArray>()
  private val userCache = mutableMapOf<String, FloatArray>()

  // One caller at a time: the caches change across embed() suspensions. [epoch] moves on every clear, so a caller that
  // read user examples before a forget-everything cannot put them back into RAM after it.
  private val lock = Mutex()
  private var epoch = 0

  /** Read before loading user examples from the store; pass it to [classify] / [warmExample]. */
  suspend fun epoch(): Int = lock.withLock { epoch }

  /**
   * Classifies [question] against merged [builtIn] and [userExamples] (user examples override built-in
   * entries with identical trimmed text). Returns null on blank input, empty route set, or embedder error.
   */
  suspend fun classify(question: String, userExamples: List<RouteExampleRecord>, readAt: Int? = null): RouteEmbedOutput? {
    val trimmed = question.trim()
    if (trimmed.isEmpty()) return null
    return lock.withLock { classifyLocked(trimmed, if (readAt == null || readAt == epoch) userExamples else emptyList()) }
  }

  private suspend fun classifyLocked(trimmed: String, userExamples: List<RouteExampleRecord>): RouteEmbedOutput? {
    return try {
      val merged = mergeExemplars(userExamples)
      val builtInTexts = merged.entries.filter { !it.value.second }.map { it.key }
      val userTexts = merged.entries.filter { it.value.second }.map { it.key }
      if (!ensureCached(builtInTexts, builtInCache) || !ensureCached(userTexts, userCache)) return null

      val qVec = embedder.embed(listOf(PROMPT_PREFIX + trimmed)).singleOrNull() ?: return null
      val lifeVecs = mutableListOf<FloatArray>()
      val generalVecs = mutableListOf<FloatArray>()
      for ((text, entry) in merged) {
        val vec = (if (entry.second) userCache else builtInCache)[text] ?: return null
        if (entry.first == ChatRoute.DIARY) lifeVecs += vec else generalVecs += vec
      }
      if (lifeVecs.isEmpty() || generalVecs.isEmpty()) return null

      val lifeScore = topKMean(qVec, lifeVecs)
      val generalScore = topKMean(qVec, generalVecs)
      RouteEmbedOutput(
        lifeScore = lifeScore,
        generalScore = generalScore,
        margin = lifeScore - generalScore,
      )
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }
  }

  /** Pre-embeds [question] into [userCache] when saved; ignores non-cancellation failures. */
  suspend fun warmExample(question: String, readAt: Int? = null) = lock.withLock {
    val trimmed = question.trim()
    if (trimmed.isEmpty() || trimmed in userCache || (readAt != null && readAt != epoch)) return@withLock
    try {
      val vec = embedder.embed(listOf(PROMPT_PREFIX + trimmed)).singleOrNull() ?: return@withLock
      userCache[trimmed] = vec
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Warming is best-effort; classify() will retry if needed.
    }
  }

  /** Clears cached user example vectors (e.g. on forget-everything or embedding model deletion). */
  suspend fun clearUserCache() = lock.withLock {
    userCache.clear()
    epoch++
  }

  private fun mergeExemplars(userExamples: List<RouteExampleRecord>): Map<String, Pair<ChatRoute, Boolean>> {
    val merged = linkedMapOf<String, Pair<ChatRoute, Boolean>>()
    for (e in builtIn) {
      val t = e.question.trim()
      if (t.isNotEmpty()) merged[t] = e.route to false
    }
    val seenUser = mutableSetOf<String>()
    for (e in userExamples) {
      val t = e.question.trim()
      // userExamples is newest-first from the store; keep the newest label if duplicates exist.
      if (t.isNotEmpty() && seenUser.add(t)) merged[t] = e.route to true
    }
    return merged
  }

  private suspend fun ensureCached(texts: List<String>, cache: MutableMap<String, FloatArray>): Boolean {
    val missing = texts.filter { it !in cache }.distinct()
    for (chunk in missing.chunked(BATCH_SIZE)) {
      val vectors = embedder.embed(chunk.map { PROMPT_PREFIX + it })
      if (vectors.size != chunk.size) return false
      chunk.zip(vectors).forEach { (text, vec) -> cache[text] = vec }
    }
    return true
  }

  private fun topKMean(query: FloatArray, vectors: List<FloatArray>): Float =
    vectors.map { cosine(query, it) }.sortedDescending().take(TOP_K).average().toFloat()

  companion object {
    const val PROMPT_PREFIX = "task: classification | query: "
    const val TOP_K = 3
    private const val BATCH_SIZE = 32
  }
}
