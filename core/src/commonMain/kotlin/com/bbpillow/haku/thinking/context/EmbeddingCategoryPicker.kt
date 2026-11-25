package com.bbpillow.haku.thinking.context

import com.bbpillow.haku.memory.CategorySummary
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.thinking.TextEmbedder
import com.bbpillow.haku.thinking.cosine
import kotlin.coroutines.cancellation.CancellationException

/**
 * EmbeddingGemma fallback for curated-core categories when word matching is empty or tied.
 * Caches category description vectors so repeated questions only embed the question.
 *
 * Measured on the Fold5 2026-11-26 (Thai descriptions, floor 0.70, margin 0.018): 20 + 10 questions it was tuned on 14 right, 0 wrong, 0 false;
 * 20 + 10 held out 9 right, 3 wrong, 3 false. With the English descriptions nothing separated right from false. A wrong pick
 * adds a few facts to a diary answer and never turns a general question into a diary one (ChatRouter looks at word hits).
 */
class EmbeddingCategoryPicker(
  private val embedder: TextEmbedder,
  private val floor: Float = 0.70f,
  private val margin: Float = 0.018f,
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
          ranked.count { it.first in allowed } == 1 -> above
          above[0].second - ranked.filter { it.first in allowed }[1].second >= margin -> listOf(above[0])
          else -> emptyList() // too close to call
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      CategoryTier { _, _, _ -> emptyList() }
    }
  }

  /** The stock descriptions are English, for the files; Thai ones match Thai questions. A description the user changed is kept. */
  private fun document(c: CategorySummary) =
    DOC_PREFIX + (THAI[c.slug].takeIf { c.description == CoreCategories.defaults[c.slug] } ?: "${c.slug.replace('-', ' ')} · ${c.description}")

  companion object {
    val THAI = mapOf(
      CoreCategories.YOU to "เกี่ยวกับตัวผู้ใช้: ชื่อ นิสัย ความชอบ ของที่ชอบกิน สิ่งที่แพ้ วันเกิด",
      CoreCategories.TOPICS to "เรื่องที่ผู้ใช้สนใจ: งานอดิเรก หนังสือ เพลง กีฬา การลงทุน ความรู้ที่กำลังศึกษา",
      CoreCategories.AREAS to "ด้านของชีวิต: งานประจำ สุขภาพ ครอบครัว การเงิน บ้าน",
      CoreCategories.PROJECTS to "โปรเจกต์ที่ผู้ใช้กำลังทำ: ชื่อโครงการ เป้าหมาย กำหนดส่ง คนในทีม ความคืบหน้า",
    )
    private const val QUERY_PREFIX = "task: search result | query: "
    private const val DOC_PREFIX = "title: none | text: "
  }
}
