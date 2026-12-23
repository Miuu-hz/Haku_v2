package com.bbpillow.haku.job

import com.bbpillow.haku.network.external.CoreMemorySource
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.network.external.ExternalRagProvider

/**
 * What a booked job may read: the parts of the user's pages that match the job, only in the categories the user picked for
 * it. Goes through [ExternalRagProvider], which checks page locks on every call, so a page locked after booking stays home.
 */
class AiJobMemory(private val rag: ExternalRagProvider) {
  data class Found(val text: String, val itemIds: List<String>, val titles: List<String>)

  /** Null when no category was picked or nothing in them matches. Call it when the job starts, not when it is booked. */
  fun read(prompt: String, categoryIds: Set<String>): Found? {
    if (categoryIds.isEmpty()) return null
    val perCategory = (BUDGET_TOKENS / categoryIds.size).coerceAtLeast(MIN_TOKENS)
    // ponytail: word match only, no query vector; pass one in if jobs miss pages that say it in other words
    val sources = categoryIds
      .flatMap { rag.retrieve(SCOPE, prompt, category = it, mode = "mixed", budgetTokens = perCategory)?.sources.orEmpty() }
      .distinctBy { it.itemId to it.text }
    val text = StringBuilder()
    val used = sources.filter { s ->
      val part = "## ${s.title}\n${s.text.trim()}\n\n"
      (text.length + part.length <= MAX_CHARS).also { if (it) text.append(part) }
    }
    if (used.isEmpty()) return null
    return Found(text.toString().trim(), used.map { it.itemId }.distinct(), used.map { it.title }.distinct())
  }

  companion object {
    const val MAX_CHARS = 12_000

    /** Pages without a category, as an id and its name. */
    val UNCATEGORIZED: Pair<String, String> = CoreMemorySource.KEY_PAGE_UNCATEGORIZED to CoreMemorySource.NAME_UNCATEGORIZED
    private const val BUDGET_TOKENS = 4_000
    private const val MIN_TOKENS = 400

    /** Unlocked pages only; the diary, core memory and even the titles of locked pages stay out. */
    private val SCOPE = setOf(
      ExternalProjectRecord.ALL_UNLOCKED,
      ExternalProjectRecord.HIDE_CORE,
      ExternalProjectRecord.HIDE_DAILY,
      ExternalProjectRecord.HIDE_LOCKED_TITLES,
      ExternalProjectRecord.HIDE_LOCKED_SUMMARIES,
    )
  }
}
