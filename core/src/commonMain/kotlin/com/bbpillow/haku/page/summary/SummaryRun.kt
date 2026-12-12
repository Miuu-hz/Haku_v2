package com.bbpillow.haku.page.summary

/** What one [SummaryRun] did. [touchedPageIds] = pages whose blocks changed (reindex them). No page text in here. */
data class SummaryRunReport(val written: Int, val proposed: Int, val rejected: List<String>, val changedMeanwhile: Int, val touchedPageIds: Set<String>)

/**
 * Nightly M3 step: plan, mark, then summarise at most [maxPages] stale/missing pages with the small model. Call it on
 * the DB thread with the model already loaded; with a null summarizer only the marks are applied. A page is re-read right before its summary is written, so a page edited
 * or deleted while the model ran gets nothing ([SummaryWrite.CHANGED] / GONE).
 */
class SummaryRun(
  private val layered: LayeredSummaries,
  private val summarizer: PageSummarizer?,
  private val projects: () -> List<SummaryProject> = { emptyList() },
) {
  suspend fun run(maxPages: Int, now: () -> Long, newId: () -> String): SummaryRunReport {
    val plan = layered.plan(projects())
    if (plan.isEmpty) return SummaryRunReport(0, 0, emptyList(), 0, emptySet())
    layered.applyMarks(plan, now(), newId)
    val touched = (plan.markPending + plan.markStale).toMutableSet()
    plan.categories.mapNotNullTo(touched) { layered.categorySummaryPage(it)?.id }
    plan.projects.mapNotNullTo(touched) { layered.projectSummaryPage(it)?.id }
    var written = 0
    var proposed = 0
    var changed = 0
    val rejected = mutableListOf<String>()
    for (id in if (summarizer == null) emptyList() else plan.summarize.take(maxPages)) {
      val text = layered.sourceText(id) ?: continue
      val fp = layered.fingerprintOf(id) ?: continue
      val out = summarizer?.summarize(text) ?: continue
      val summary = out.text
      if (summary == null) {
        rejected += out.rejectedReasons
        continue
      }
      when (layered.writePageSummary(id, fp, summary, now(), newId)) {
        SummaryWrite.WRITTEN -> { written++; touched += id }
        SummaryWrite.PROPOSED -> { proposed++; touched += id }
        SummaryWrite.CHANGED, SummaryWrite.GONE -> changed++
      }
    }
    return SummaryRunReport(written, proposed, rejected, changed, touched)
  }
}
