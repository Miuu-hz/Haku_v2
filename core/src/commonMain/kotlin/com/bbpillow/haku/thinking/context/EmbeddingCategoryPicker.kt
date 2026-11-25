package com.bbpillow.haku.thinking.context

import com.bbpillow.haku.memory.CategorySummary
import com.bbpillow.haku.thinking.TextEmbedder
import com.bbpillow.haku.thinking.cosine
import kotlin.coroutines.cancellation.CancellationException

/**
 * EmbeddingGemma fallback for curated-core categories when word matching is empty or tied.
 * Caches category description vectors so repeated questions only embed the question.
 */
class EmbeddingCategoryPicker(
  private val embedder: TextEmbedder,
  private val floor: Float = 0.55f, // same floor as VectorSemanticTier; not measured on the Fold5 yet
  private val margin: Float = 0.03f,
) {
  private val cache = mutableMapOf<String, FloatArray>()

  suspend fun forQuestion(question: String, categories: List<CategorySummary>): CategoryTier {
    if (question.isBlank() || categories.isEmpty()) return CategoryTier { _, _, _ -> emptyList() }
    return try {
      val docs = categories.map(::document)
      val missing = docs.filter { it !in cache }.distinct()
      if (missing.isNotEmpty()) {
        missing.zip(embedder.embed(missing)).forEach { (d, v) -> cache[d] = v }
      }
      val qVec = embedder.embed(listOf(QUERY_PREFIX + question.trim())).single()
      val ranked = categories.zip(docs)
        .map { (cat, doc) -> cat.slug to cosine(qVec, cache.getValue(doc)) }
        .sortedByDescending { it.second }
      CategoryTier { _, cats, limit ->
        if (limit <= 0) return@CategoryTier emptyList()
        val allowed = cats.mapTo(mutableSetOf()) { it.slug }
        val above = ranked.filter { it.first in allowed && it.second >= floor }
        when {
          above.isEmpty() -> emptyList()
          above.size == 1 -> above
          above[0].second - above[1].second >= margin -> listOf(above[0])
          limit == 1 -> emptyList()
          else -> above.take(limit)
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      CategoryTier { _, _, _ -> emptyList() }
    }
  }

  private fun document(c: CategorySummary) = DOC_PREFIX + "${c.slug.replace('-', ' ')} · ${c.description}"

  private companion object {
    const val QUERY_PREFIX = "task: search result | query: "
    const val DOC_PREFIX = "title: none | text: "
  }
}
