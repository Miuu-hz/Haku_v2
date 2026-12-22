package com.bbpillow.haku.network.external

import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.index.MatchKind
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.page.AskLevel
import com.bbpillow.haku.page.AskLevelRouter
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.HakuBlocks
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageProperties
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.page.chunk.ChunkHitOutput
import com.bbpillow.haku.page.chunk.ChunkRetriever
import com.bbpillow.haku.page.chunk.PageChunkRecord
import com.bbpillow.haku.page.chunk.PageChunkRepository
import com.bbpillow.haku.page.editor.GraphemeBoundary
import com.bbpillow.haku.page.summary.SummaryBlocks
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.thinking.context.ContextAssembler

/**
 * Question-routed RAG retriever for external AI (`retrieve_context`).
 * Enforces [ExternalProjectRecord.ALL_UNLOCKED] and [PageContextSource.mayLeave] on every page,
 * chunk, and category summary; locked pages are excluded from both manifest and sources and only counted.
 */
class ExternalRagSource(
  private val pages: PageRepository,
  private val search: SearchRepository,
  private val pipeline: TextPipeline,
  private val chunks: PageChunkRepository? = null,
  private val tasks: TaskRepository? = null,
  private val tzOffsetMinutes: Int = 0,
) : ExternalRagProvider {

  override fun retrieve(
    categories: Set<String>,
    question: String,
    category: String?,
    mode: String?,
    budgetTokens: Int?,
    queryVector: FloatArray?,
    embedModel: String?,
  ): ExternalRagContextOutput? {
    if (ExternalProjectRecord.ALL_UNLOCKED !in categories || question.isBlank()) return null

    val level = when (mode?.trim()?.lowercase()) {
      null, "auto" -> AskLevelRouter.route(question).level
      "specific" -> AskLevel.SPECIFIC
      "mixed" -> AskLevel.MIXED
      "overview" -> AskLevel.OVERVIEW
      else -> return null
    }
    val effectiveBudget = (budgetTokens ?: defaultBudget(level)).coerceIn(MIN_BUDGET_TOKENS, MAX_BUDGET_TOKENS)

    val allCats = pages.categories()
    val catById = allCats.associateBy { it.id }
    val allPages = pages.pages(null)
    val scope = resolveScope(category, allCats, catById, allPages) ?: return null

    val unlockedPageIds = ExternalProjectRecord.unlockedPageIds(categories)
    val pageCtx = PageContextSource(pages, unlockedPageIds)
    val (unlockedRaw, lockedRaw) = scope.inScopePages.partition { pageCtx.mayLeave(it) }
    val unlockedPages = unlockedRaw.sortedWith(compareByDescending<PageRecord> { it.updatedUtcMs }.thenBy { it.id })
    val lockedExcludedCount = lockedRaw.size

    val eligibleCategorySummaries = if (scope.summaryCatIds.isEmpty()) {
      emptyList()
    } else {
      allPages
        .filter { it.kind == PageKind.SUMMARY && it.categoryId in scope.summaryCatIds && pageCtx.mayLeave(it) }
        .sortedWith(compareByDescending<PageRecord> { it.updatedUtcMs }.thenBy { it.id })
    }

    if (unlockedPages.isEmpty()) {
      return ExternalRagContextOutput(
        scopeLabel = scope.label,
        level = level.name,
        budgetTokens = effectiveBudget,
        usedTokens = 0,
        pageCount = 0,
        lockedExcludedCount = lockedExcludedCount,
        manifest = emptyList(),
        sources = emptyList(),
      )
    }

    return when (level) {
      AskLevel.SPECIFIC -> retrieveSpecificOrMixed(
        scopeLabel = scope.label,
        level = level,
        effectiveBudget = effectiveBudget,
        question = question,
        unlockedPages = unlockedPages,
        lockedExcludedCount = lockedExcludedCount,
        eligibleCategorySummaries = emptyList(),
        pageCtx = pageCtx,
        unlockedPageIds = unlockedPageIds,
        queryVector = queryVector,
        embedModel = embedModel,
      )
      AskLevel.MIXED -> retrieveSpecificOrMixed(
        scopeLabel = scope.label,
        level = level,
        effectiveBudget = effectiveBudget,
        question = question,
        unlockedPages = unlockedPages,
        lockedExcludedCount = lockedExcludedCount,
        eligibleCategorySummaries = eligibleCategorySummaries,
        pageCtx = pageCtx,
        unlockedPageIds = unlockedPageIds,
        queryVector = queryVector,
        embedModel = embedModel,
      )
      AskLevel.OVERVIEW -> retrieveOverview(
        scopeLabel = scope.label,
        effectiveBudget = effectiveBudget,
        unlockedPages = unlockedPages,
        lockedExcludedCount = lockedExcludedCount,
        eligibleCategorySummaries = eligibleCategorySummaries,
        catById = catById,
        pageCtx = pageCtx,
        question = question,
        queryVector = queryVector,
        embedModel = embedModel,
      )
    }
  }

  private fun retrieveSpecificOrMixed(
    scopeLabel: String,
    level: AskLevel,
    effectiveBudget: Int,
    question: String,
    unlockedPages: List<PageRecord>,
    lockedExcludedCount: Int,
    eligibleCategorySummaries: List<PageRecord>,
    pageCtx: PageContextSource,
    unlockedPageIds: Set<String>,
    queryVector: FloatArray?,
    embedModel: String?,
  ): ExternalRagContextOutput {
    val unlockedById = unlockedPages.associateBy { it.id }
    val unlockedIds = unlockedById.keys
    val sources = ArrayList<ExternalRagSourceEntry>()
    var usedTokens = 0
    val coveredPageIds = HashSet<String>()
    val packedChunkIds = HashSet<String>()

    val summaryCandidates = if (level == AskLevel.MIXED) {
      buildSummaryCandidates(eligibleCategorySummaries, unlockedPages)
    } else {
      emptyList()
    }
    val chunkBudget = if (level == AskLevel.MIXED && summaryCandidates.isNotEmpty()) {
      (effectiveBudget * 0.6).toInt().coerceAtLeast(1)
    } else {
      effectiveBudget
    }

    val skippedHits = ArrayList<ChunkHitOutput>()

    if (chunks != null) {
      val retrieved = ChunkRetriever(chunks, pipeline)
        .retrieve(question, unlockedIds, queryVector, embedModel, maxChunksPerPage = EXTERNAL_MAX_CHUNKS_PER_PAGE)
      val filteredHits = pageCtx.filterExternalChunks(retrieved.chunks)
      for (hit in filteredHits) {
        val c = hit.chunk
        if (c.id in packedChunkIds) continue
        val page = unlockedById[c.pageId] ?: continue
        val cost = TokenEstimator.estimate(c.text)
        if (usedTokens + cost <= chunkBudget) {
          sources += chunkSourceEntry(sources.size + 1, page, c)
          usedTokens += cost
          coveredPageIds += page.id
          packedChunkIds += c.id
        } else if (sources.isEmpty() && chunkBudget - usedTokens >= MIN_TRIM_TOKENS) {
          val trimmed = trimToTokenBudget(c.text, chunkBudget - usedTokens)
          if (trimmed.isNotEmpty()) {
            sources += chunkSourceEntry(sources.size + 1, page, c, overrideText = trimmed)
            usedTokens += TokenEstimator.estimate(trimmed)
            coveredPageIds += page.id
            packedChunkIds += c.id
          }
          break
        } else {
          skippedHits += hit
        }
      }

      // Neighbours (ordinal +/- 1) of the top hits: same page as a hit that already passed the filter, filtered again.
      for (c in neighbourChunks(filteredHits, packedChunkIds, unlockedIds, pageCtx)) {
        val page = unlockedById[c.pageId] ?: continue
        val cost = TokenEstimator.estimate(c.text)
        if (usedTokens + cost > chunkBudget) continue
        sources += chunkSourceEntry(sources.size + 1, page, c)
        usedTokens += cost
        coveredPageIds += page.id
        packedChunkIds += c.id
      }

      if (filteredHits.isEmpty()) {
        val unchunked = unlockedPages.filter { chunks.chunksForPage(it.id).isEmpty() }
        if (unchunked.isNotEmpty()) {
          val hits = legacyHits(question, unchunked.mapTo(HashSet()) { it.id })
          val ordered = unchunked.sortedWith(compareByDescending<PageRecord> { hits[it.id] ?: 0 }.thenByDescending { it.updatedUtcMs }.thenBy { it.id })
          usedTokens = packUnchunkedFallback(ordered, chunkBudget, usedTokens, sources, coveredPageIds, unlockedPageIds)
        }
      } else if (chunkBudget - usedTokens >= MIN_FALLBACK_PAGE_TOKENS) {
        val unchunked = unlockedPages.filter { it.id !in coveredPageIds && chunks.chunksForPage(it.id).isEmpty() }
        if (unchunked.isNotEmpty()) {
          val hits = legacyHits(question, unchunked.mapTo(HashSet()) { it.id })
          val matched = unchunked.filter { (hits[it.id] ?: 0) > 0 }
            .sortedWith(compareByDescending<PageRecord> { hits[it.id] ?: 0 }.thenByDescending { it.updatedUtcMs }.thenBy { it.id })
          usedTokens = packUnchunkedFallback(matched, chunkBudget, usedTokens, sources, coveredPageIds, unlockedPageIds)
        }
      }
    } else {
      val hits = legacyHits(question, unlockedIds)
      val ordered = unlockedPages.sortedWith(compareByDescending<PageRecord> { hits[it.id] ?: 0 }.thenByDescending { it.updatedUtcMs }.thenBy { it.id })
      usedTokens = packUnchunkedFallback(ordered, chunkBudget, usedTokens, sources, coveredPageIds, unlockedPageIds)
    }

    if (level == AskLevel.MIXED && summaryCandidates.isNotEmpty()) {
      val maxSummaryTokens = (effectiveBudget * 0.4).toInt()
      var summaryUsed = 0
      for (cand in summaryCandidates) {
        if (cand.page.kind != PageKind.SUMMARY && cand.page.id in coveredPageIds) continue
        val cost = TokenEstimator.estimate(cand.text)
        if (summaryUsed + cost > maxSummaryTokens || usedTokens + cost > effectiveBudget) continue
        sources += ExternalRagSourceEntry(
          n = sources.size + 1,
          itemId = "PAGE|${cand.page.id}|page",
          title = pageTitle(cand.page),
          kind = KIND_SUMMARY,
          attachmentId = null,
          attachmentName = null,
          chunkOrdinal = null,
          totalChunks = null,
          charStart = null,
          charEnd = null,
          text = cand.text,
        )
        summaryUsed += cost
        usedTokens += cost
      }
      // If summaries didn't use the full remaining budget, top up with skipped chunk hits.
      for (hit in skippedHits) {
        val c = hit.chunk
        if (c.id in packedChunkIds) continue
        val page = unlockedById[c.pageId] ?: continue
        val cost = TokenEstimator.estimate(c.text)
        if (usedTokens + cost <= effectiveBudget) {
          sources += chunkSourceEntry(sources.size + 1, page, c)
          usedTokens += cost
          packedChunkIds += c.id
        }
      }
    }

    return ExternalRagContextOutput(
      scopeLabel = scopeLabel,
      level = level.name,
      budgetTokens = effectiveBudget,
      usedTokens = usedTokens,
      pageCount = unlockedPages.size,
      lockedExcludedCount = lockedExcludedCount,
      manifest = emptyList(),
      sources = sources,
    )
  }

  private fun neighbourChunks(
    hits: List<ChunkHitOutput>,
    exclude: Set<String>,
    unlockedIds: Set<String>,
    pageCtx: PageContextSource,
  ): List<PageChunkRecord> {
    val repo = chunks ?: return emptyList()
    val seen = HashSet(exclude)
    val out = ArrayList<PageChunkRecord>()
    for (hit in hits.take(NEIGHBOUR_TOP_HITS)) {
      val c = hit.chunk
      if (c.pageId !in unlockedIds) continue
      val near = repo.chunkRange(c.pageId, c.attachmentId, c.ordinal - 1, c.ordinal + 1)
        .filter { it.pageId == c.pageId && it.id !in seen }
        .map { ChunkHitOutput(it, 0.0, MatchKind.WORDS) }
      for (h in pageCtx.filterExternalChunks(near)) {
        if (seen.add(h.chunk.id)) out += h.chunk
      }
    }
    return out
  }

  private fun retrieveOverview(
    scopeLabel: String,
    effectiveBudget: Int,
    unlockedPages: List<PageRecord>,
    lockedExcludedCount: Int,
    eligibleCategorySummaries: List<PageRecord>,
    catById: Map<String, CategoryRecord>,
    pageCtx: PageContextSource,
    question: String,
    queryVector: FloatArray?,
    embedModel: String?,
  ): ExternalRagContextOutput {
    val manifest = unlockedPages.map { p ->
      val attNames = pages.blocks(p.id)
        .mapNotNull { it.attachmentMeta() }
        .distinctBy { it.attachmentId }
        .map { it.name }
        .filter { it.isNotBlank() }
      ExternalRagManifestEntry(
        itemId = "PAGE|${p.id}|page",
        title = pageTitle(p),
        kind = p.kind.name,
        category = pageCategoryLabel(p, catById),
        attachmentNames = attNames,
      )
    }

    val sources = ArrayList<ExternalRagSourceEntry>()
    var usedTokens = 0
    val summarizedPageIds = HashSet<String>()
    val packedChunkIds = HashSet<String>()

    // At most OVERVIEW_MATCH_SHARE of the budget goes to chunks that match the question; the rest works as before.
    if (chunks != null) {
      val matchBudget = (effectiveBudget * OVERVIEW_MATCH_SHARE).toInt()
      val byId = unlockedPages.associateBy { it.id }
      val retrieved = ChunkRetriever(chunks, pipeline)
        .retrieve(question, byId.keys, queryVector, embedModel, maxChunksPerPage = EXTERNAL_MAX_CHUNKS_PER_PAGE)
      for (hit in pageCtx.filterExternalChunks(retrieved.chunks)) {
        val c = hit.chunk
        val page = byId[c.pageId] ?: continue
        val cost = TokenEstimator.estimate(c.text)
        if (c.id in packedChunkIds || usedTokens + cost > matchBudget) continue
        sources += chunkSourceEntry(sources.size + 1, page, c)
        usedTokens += cost
        packedChunkIds += c.id
      }
    }

    val summaryCandidates = buildSummaryCandidates(eligibleCategorySummaries, unlockedPages)
    for (cand in summaryCandidates) {
      val cost = TokenEstimator.estimate(cand.text)
      if (usedTokens + cost > effectiveBudget) continue
      sources += ExternalRagSourceEntry(
        n = sources.size + 1,
        itemId = "PAGE|${cand.page.id}|page",
        title = pageTitle(cand.page),
        kind = KIND_SUMMARY,
        attachmentId = null,
        attachmentName = null,
        chunkOrdinal = null,
        totalChunks = null,
        charStart = null,
        charEnd = null,
        text = cand.text,
      )
      usedTokens += cost
      if (cand.page.kind != PageKind.SUMMARY) {
        summarizedPageIds += cand.page.id
      }
    }

    val remainingAfterSummaries = effectiveBudget - usedTokens
    if (remainingAfterSummaries >= MIN_TRIM_TOKENS) {
      val chunksByPage = unlockedPages.associate { p -> p.id to chunks?.chunksForPage(p.id).orEmpty() }
      val perPageShare = maxOf(remainingAfterSummaries / unlockedPages.size, MIN_OVERVIEW_PAGE_SHARE)
      // Prioritize pages without a summary yet so every unlocked page gets represented within tight budgets.
      val round1Order = unlockedPages.filter { it.id !in summarizedPageIds } + unlockedPages.filter { it.id in summarizedPageIds }
      val firstChunkPacked = HashSet<String>()

      for (page in round1Order) {
        val remaining = effectiveBudget - usedTokens
        if (remaining < MIN_TRIM_TOKENS) break
        val allowed = minOf(remaining, perPageShare)
        val pageChunks = chunksByPage[page.id].orEmpty()
        if (pageChunks.isNotEmpty()) {
          val head = pageChunks[0]
          if (head.id in packedChunkIds) {
            firstChunkPacked += page.id
            continue
          }
          val fullCost = TokenEstimator.estimate(head.text)
          val override = if (fullCost <= allowed) null else trimToTokenBudget(head.text, allowed)
          val text = override ?: head.text
          val cost = TokenEstimator.estimate(text)
          if (text.isNotBlank() && usedTokens + cost <= effectiveBudget) {
            sources += chunkSourceEntry(sources.size + 1, page, head, overrideText = override)
            usedTokens += cost
            firstChunkPacked += page.id
          }
        } else {
          val rendered = pageCtx.forExternal(listOf(page.id)).pages.firstOrNull()?.content?.trim().orEmpty()
          if (rendered.isNotEmpty()) {
            val text = trimToTokenBudget(rendered, allowed)
            val cost = TokenEstimator.estimate(text)
            if (text.isNotBlank() && usedTokens + cost <= effectiveBudget) {
              sources += ExternalRagSourceEntry(
                n = sources.size + 1,
                itemId = "PAGE|${page.id}|page",
                title = pageTitle(page),
                kind = page.kind.name,
                attachmentId = null,
                attachmentName = null,
                chunkOrdinal = null,
                totalChunks = null,
                charStart = null,
                charEnd = null,
                text = text,
              )
              usedTokens += cost
            }
          }
        }
      }

      var chunkIdx = 1
      while (effectiveBudget - usedTokens >= MIN_TRIM_TOKENS) {
        var addedAny = false
        for (page in unlockedPages) {
          if (page.id !in firstChunkPacked) continue
          val c = chunksByPage[page.id].orEmpty().getOrNull(chunkIdx) ?: continue
          if (c.id in packedChunkIds) {
            addedAny = true
            continue
          }
          val cost = TokenEstimator.estimate(c.text)
          if (usedTokens + cost <= effectiveBudget) {
            sources += chunkSourceEntry(sources.size + 1, page, c)
            packedChunkIds += c.id
            usedTokens += cost
            addedAny = true
          }
        }
        if (!addedAny) break
        chunkIdx++
      }
    }

    return ExternalRagContextOutput(
      scopeLabel = scopeLabel,
      level = AskLevel.OVERVIEW.name,
      budgetTokens = effectiveBudget,
      usedTokens = usedTokens,
      pageCount = unlockedPages.size,
      lockedExcludedCount = lockedExcludedCount,
      manifest = manifest,
      sources = sources,
    )
  }

  private fun packUnchunkedFallback(
    orderedPages: List<PageRecord>,
    budgetLimit: Int,
    initialUsed: Int,
    sources: MutableList<ExternalRagSourceEntry>,
    coveredPageIds: MutableSet<String>,
    unlockedPageIds: Set<String>,
  ): Int {
    var usedTokens = initialUsed
    for (page in orderedPages) {
      val remaining = budgetLimit - usedTokens
      if (remaining < MIN_TRIM_TOKENS) break
      val ask = HakuBlocks.askContext(
        pages = pages,
        pageId = page.id,
        toExternal = true,
        budgetTokens = Int.MAX_VALUE,
        tasks = tasks,
        tzOffsetMinutes = tzOffsetMinutes,
        unlockedPageIds = unlockedPageIds,
      ) ?: continue
      val text = trimToTokenBudget(ask.text.trim(), remaining)
      if (text.isEmpty()) continue
      val cost = TokenEstimator.estimate(text)
      if (usedTokens + cost > budgetLimit) continue
      sources += ExternalRagSourceEntry(
        n = sources.size + 1,
        itemId = "PAGE|${page.id}|page",
        title = pageTitle(page),
        kind = page.kind.name,
        attachmentId = null,
        attachmentName = null,
        chunkOrdinal = null,
        totalChunks = null,
        charStart = null,
        charEnd = null,
        text = text,
      )
      usedTokens += cost
      coveredPageIds += page.id
    }
    return usedTokens
  }

  private fun buildSummaryCandidates(
    categorySummaries: List<PageRecord>,
    unlockedPages: List<PageRecord>,
  ): List<SummaryCandidate> {
    val catCands = categorySummaries.mapNotNull(::summaryCandidate)
    val pageCands = unlockedPages.mapNotNull(::summaryCandidate)
    return (catCands.filterNot { it.stale } + catCands.filter { it.stale }) +
      (pageCands.filterNot { it.stale } + pageCands.filter { it.stale })
  }

  private fun summaryCandidate(page: PageRecord): SummaryCandidate? {
    val block = SummaryBlocks.summaryBlock(pages.blocks(page.id)) ?: return null
    val meta = SummaryMeta.decode(block.props)
    if (meta?.status == SummaryStatus.PENDING) return null
    val raw = block.text.trim()
    if (raw.isEmpty()) return null
    val stale = meta?.status == SummaryStatus.STALE
    val display = if (stale) "(อาจเก่า) $raw" else raw
    return SummaryCandidate(page, display, stale)
  }

  private fun chunkSourceEntry(
    n: Int,
    page: PageRecord,
    c: PageChunkRecord,
    overrideText: String? = null,
  ): ExternalRagSourceEntry {
    val attName = if (c.attachmentId != null || !c.sourceName.isNullOrBlank()) {
      c.sourceName?.takeIf { it.isNotBlank() }
        ?: pages.blocks(page.id).firstNotNullOfOrNull { b ->
          b.attachmentMeta()?.takeIf { it.attachmentId == c.attachmentId }?.name?.takeIf { it.isNotBlank() }
        }
    } else {
      null
    }
    val text = overrideText ?: c.text
    val charEnd = if (overrideText != null && overrideText != c.text) {
      val bodyLen = overrideText.removeSuffix("…").length
      (c.charStart + bodyLen).coerceAtMost(c.charEnd)
    } else {
      c.charEnd
    }
    return ExternalRagSourceEntry(
      n = n,
      itemId = "PAGE|${page.id}|page",
      title = pageTitle(page),
      kind = page.kind.name,
      attachmentId = c.attachmentId,
      attachmentName = attName,
      chunkOrdinal = c.ordinal,
      totalChunks = c.totalChunks,
      charStart = c.charStart,
      charEnd = charEnd,
      text = text,
    )
  }

  private fun trimToTokenBudget(text: String, maxTokens: Int): String {
    if (maxTokens <= 0 || text.isEmpty()) return ""
    if (TokenEstimator.estimate(text) <= maxTokens) return text
    val boundaries = ArrayList<Int>()
    boundaries.add(0)
    var pos = 0
    while (pos < text.length) {
      pos = GraphemeBoundary.nextGraphemeEnd(text, pos)
      boundaries.add(pos)
    }
    var lo = 1
    var hi = boundaries.lastIndex
    var best = 0
    while (lo <= hi) {
      val mid = (lo + hi) ushr 1
      val cut = boundaries[mid]
      val candidate = text.substring(0, cut).trimEnd() + "…"
      if (TokenEstimator.estimate(candidate) <= maxTokens) {
        best = cut
        lo = mid + 1
      } else {
        hi = mid - 1
      }
    }
    if (best == 0) return ""
    val trimmedBody = text.substring(0, best).trimEnd()
    return if (trimmedBody.isEmpty()) "" else "$trimmedBody…"
  }

  private fun legacyHits(question: String, ids: Set<String>): Map<String, Int> {
    if (ids.isEmpty()) return emptyMap()
    val hits = HashMap<String, Int>()
    for (w in ContextAssembler.contentWords(pipeline, question)) {
      search.search(SearchQueryInput(w, limit = LEGACY_HITS_PER_WORD, levels = setOf(MemoryLevel.PAGE)))
        .mapNotNull { it.memory?.ref?.group }
        .filter { it in ids }
        .toSet()
        .forEach { hits[it] = (hits[it] ?: 0) + 1 }
    }
    return hits
  }

  private fun resolveScope(
    category: String?,
    allCats: List<CategoryRecord>,
    catById: Map<String, CategoryRecord>,
    allPages: List<PageRecord>,
  ): ScopeSelection? {
    if (category == null) {
      return ScopeSelection(
        label = SCOPE_ALL_LABEL,
        inScopePages = allPages.filter { it.kind == PageKind.NOTE || it.kind == PageKind.MEETING },
        summaryCatIds = catById.keys,
      )
    }
    val trimmed = category.trim()
    if (trimmed.isEmpty()) return null
    return when (trimmed) {
      CoreMemorySource.KEY_PAGE_UNCATEGORIZED -> ScopeSelection(
        label = CoreMemorySource.NAME_UNCATEGORIZED,
        inScopePages = allPages.filter {
          (it.kind == PageKind.NOTE || it.kind == PageKind.MEETING) &&
            (it.categoryId == null || it.categoryId !in catById)
        },
        summaryCatIds = emptySet(),
      )
      CoreMemorySource.KEY_PAGE_JOURNAL -> ScopeSelection(
        label = CoreMemorySource.NAME_JOURNAL,
        inScopePages = allPages.filter { it.kind == PageKind.JOURNAL },
        summaryCatIds = emptySet(),
      )
      CoreMemorySource.KEY_PAGE_TASK -> ScopeSelection(
        label = CoreMemorySource.NAME_TASK,
        inScopePages = allPages.filter { it.kind == PageKind.TASK },
        summaryCatIds = emptySet(),
      )
      else -> {
        val rawId = if (trimmed.startsWith("page:")) trimmed.removePrefix("page:") else trimmed
        val cat = catById[rawId] ?: return null
        val underIds = PageProperties.categoryAndDescendants(cat.id, allCats)
        ScopeSelection(
          label = cleanLabel(cat.name),
          inScopePages = allPages.filter { (it.kind == PageKind.NOTE || it.kind == PageKind.MEETING) && it.categoryId in underIds },
          summaryCatIds = underIds,
        )
      }
    }
  }

  private fun pageTitle(page: PageRecord): String = page.title.ifBlank { CoreMemorySource.UNTITLED_PAGE }

  private fun pageCategoryLabel(page: PageRecord, catById: Map<String, CategoryRecord>): String {
    val raw = page.categoryId?.let { catById[it]?.name } ?: return CoreMemorySource.DEFAULT_PAGE_CATEGORY
    return cleanLabel(raw)
  }

  private fun cleanLabel(raw: String): String {
    val clean = raw.replace(CoreMemorySource.LINE_BREAKS, " ").replace('·', '-').trim()
    return clean.ifEmpty { CoreMemorySource.DEFAULT_PAGE_CATEGORY }
  }

  private fun defaultBudget(level: AskLevel): Int = when (level) {
    AskLevel.SPECIFIC -> DEFAULT_SPECIFIC_BUDGET
    AskLevel.MIXED -> DEFAULT_MIXED_BUDGET
    AskLevel.OVERVIEW -> DEFAULT_OVERVIEW_BUDGET
  }

  private data class ScopeSelection(
    val label: String,
    val inScopePages: List<PageRecord>,
    val summaryCatIds: Set<String>,
  )

  private data class SummaryCandidate(
    val page: PageRecord,
    val text: String,
    val stale: Boolean,
  )

  companion object {
    const val DEFAULT_SPECIFIC_BUDGET = 6_000
    const val DEFAULT_MIXED_BUDGET = 8_000
    const val DEFAULT_OVERVIEW_BUDGET = 12_000
    const val MIN_BUDGET_TOKENS = 200
    const val MAX_BUDGET_TOKENS = 16_000

    private const val SCOPE_ALL_LABEL = "ทั้งหมด"
    private const val KIND_SUMMARY = "SUMMARY"
    private const val MIN_OVERVIEW_PAGE_SHARE = 80
    private const val MIN_FALLBACK_PAGE_TOKENS = 80
    private const val MIN_TRIM_TOKENS = 16
    private const val LEGACY_HITS_PER_WORD = 60
    private const val EXTERNAL_MAX_CHUNKS_PER_PAGE = 6
    private const val NEIGHBOUR_TOP_HITS = 3
    private const val OVERVIEW_MATCH_SHARE = 0.3
  }
}
