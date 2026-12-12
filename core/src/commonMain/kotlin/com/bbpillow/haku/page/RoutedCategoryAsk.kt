package com.bbpillow.haku.page

/**
 * What a routed category question goes to the model with. [context] always carries page text when any page matched;
 * [withSummaries] = it also holds summaries, so the caller uses the summary prompt ([OverviewAsk.prompt]) and shows
 * [OverviewContext.notice]; otherwise it is the plain M1 page context. [needsBigSummary] mirrors the context's flag.
 */
data class RoutedAsk(val level: AskLevel, val context: OverviewContext, val withSummaries: Boolean) {
  val needsBigSummary: Boolean get() = context.needsBigSummary
}

/**
 * Page-first routing (plan M4): whatever [AskLevelRouter] says, the pages the question's words hit are kept, so a
 * mis-routed one-fact question still finds its page. The level only decides how much of the budget the pages get
 * (SPECIFIC 100%, MIXED 60%, OVERVIEW 30%); summaries fill the rest. If 1-2 pages carry most of the hits the share is
 * raised to [MIXED_SHARE]. Summaries alone are used only when no page matched at all.
 * [budgetTokens] is a ceiling: each level sends at most [levelBudget] (R2, Fold5 2026-12-12: E2B answered 60% of a fixed
 * 30-question set at 1,200 tokens, 46% at 2,400 and 23% at 4,800, and made up answers more often as the context grew).
 */
class RoutedCategoryAsk(private val category: CategoryAsk, private val overview: OverviewAsk) {
  fun context(
    question: String,
    categoryIds: Set<String>,
    projectId: String? = null,
    budgetTokens: Int = CategoryAsk.DEFAULT_BUDGET_TOKENS,
    tzOffsetMinutes: Int = 0,
    queryVector: FloatArray? = null,
    embedModel: String? = null,
  ): RoutedAsk {
    val level = AskLevelRouter.route(question).level
    val budgetTokens = minOf(budgetTokens, levelBudget(level))
    if (level == AskLevel.SPECIFIC) {
      return pagesOnly(level, category.context(categoryIds, question, budgetTokens, tzOffsetMinutes = tzOffsetMinutes, queryVector = queryVector, embedModel = embedModel))
    }
    val first = category.context(categoryIds, question, budgetTokens, tzOffsetMinutes = tzOffsetMinutes, queryVector = queryVector, embedModel = embedModel) // hits do not depend on the budget
    if (first.hits.isEmpty()) {
      val summaries = overview.context(categoryIds, projectId, budgetTokens)
      return if (summaries.fallbackToPages) pagesOnly(level, first) else RoutedAsk(level, summaries, withSummaries = true)
    }
    val share = maxOf(if (level == AskLevel.MIXED) MIXED_SHARE else OVERVIEW_SHARE, if (concentrated(first.hits)) MIXED_SHARE else 0.0)
    val pageBudget = (budgetTokens * share).toInt()
    // each page capped at half, so the second best hit page is not squeezed out by the first
    val pages = category.context(
      categoryIds,
      question,
      pageBudget,
      tzOffsetMinutes = tzOffsetMinutes,
      perPageCapTokens = maxOf(pageBudget / 2, 1),
      queryVector = queryVector,
      embedModel = embedModel,
    )
    val mixed = overview.mixed(pages, categoryIds, projectId, budgetTokens, wantsBig = level == AskLevel.OVERVIEW)
    // nothing added beyond the pages = the plain page context and prompt
    return if (mixed.ask.sources.size <= pages.sources.size) pagesOnly(level, pages) else RoutedAsk(level, mixed, withSummaries = true)
  }

  private fun pagesOnly(level: AskLevel, ctx: CategoryAskContext) = RoutedAsk(level, OverviewContext(ctx, false, false, null), withSummaries = false)

  /** The 1-2 best pages hold at least [CONCENTRATED] of all hits. */
  private fun concentrated(hits: Map<String, Int>): Boolean {
    val total = hits.values.sum()
    return total > 0 && hits.values.sortedDescending().take(2).sum() >= total * CONCENTRATED
  }

  companion object {
    fun levelBudget(level: AskLevel): Int = when (level) {
      AskLevel.SPECIFIC -> SPECIFIC_BUDGET_TOKENS
      AskLevel.MIXED -> MIXED_BUDGET_TOKENS
      AskLevel.OVERVIEW -> CategoryAsk.DEFAULT_BUDGET_TOKENS
    }

    const val SPECIFIC_BUDGET_TOKENS = 1_200
    const val MIXED_BUDGET_TOKENS = 1_800
    const val MIXED_SHARE = 0.6
    const val OVERVIEW_SHARE = 0.3
    private const val CONCENTRATED = 0.6
  }
}
