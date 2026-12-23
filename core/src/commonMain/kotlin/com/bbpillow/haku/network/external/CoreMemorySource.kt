package com.bbpillow.haku.network.external

import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRecord
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageProperties
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.page.editor.GraphemeBoundary
import com.bbpillow.haku.page.summary.LayeredSummaries
import com.bbpillow.haku.page.summary.SummaryBlocks
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummaryStatus

/**
 * What an outside AI may see: either scoped CORE facts in [categories] (legacy per-project mode)
 * or, when [ExternalProjectRecord.ALL_UNLOCKED] is present, all CORE categories, DAILY diary,
 * and unlocked (`aiExternal == true`) block pages. Standing instructions, intentions, and locked
 * pages are never reachable.
 */
class CoreMemorySource(
  private val memory: MemoryRepository,
  private val search: SearchRepository,
  private val pages: PageRepository? = null,
  private val tzOffsetMinutes: Int = 0,
) : ExternalMemorySource {
  override fun search(categories: Set<String>, query: String, limit: Int): List<ExternalItemOutput> {
    if (categories.isEmpty() || limit <= 0 || query.isBlank()) return emptyList()
    val allUnlocked = ExternalProjectRecord.ALL_UNLOCKED in categories
    val hideCore = hidesCore(categories)
    val hideDaily = hidesDaily(categories)
    val levels = (if (allUnlocked) ALL_UNLOCKED_LEVELS else CORE_ONLY_LEVELS)
      .filterTo(HashSet()) { !(hideCore && it == MemoryLevel.CORE) && !(hideDaily && it == MemoryLevel.DAILY) }
    if (levels.isEmpty()) return emptyList()
    val hits = search.search(
      SearchQueryInput(
        text = query,
        limit = SEARCH_POOL,
        levels = levels,
        provenances = ALLOWED,
      ),
    )
    val out = ArrayList<ExternalItemOutput>()
    val seenPages = HashSet<String>()
    val unlockedIds = ExternalProjectRecord.unlockedPageIds(categories)
    val pageCtx = pageContext(unlockedIds)
    for (h in hits) {
      val m = h.memory ?: continue
      if (m.provenance !in ALLOWED) continue
      if (!allUnlocked) {
        if (m.ref.level != MemoryLevel.CORE || m.ref.group !in categories) continue
        if (hideCore) continue
        out += ExternalItemOutput(m.ref.key, m.ref.group, h.text, m.atEpochMs, kind = MemoryLevel.CORE.name, title = previewTitle(h.text))
      } else {
        when (m.ref.level) {
          MemoryLevel.CORE -> if (!hideCore) out += ExternalItemOutput(m.ref.key, m.ref.group, h.text, m.atEpochMs, kind = MemoryLevel.CORE.name, title = previewTitle(h.text))
          MemoryLevel.DAILY -> if (!hideDaily) out += ExternalItemOutput(m.ref.key, DAILY_CATEGORY, h.text, m.atEpochMs, kind = MemoryLevel.DAILY.name, title = previewTitle(h.text))
          MemoryLevel.PAGE -> {
            if (pages == null || pageCtx == null || (!m.aiExternal && m.ref.group !in unlockedIds)) continue
            val pageId = m.ref.group
            if (pageId in seenPages) continue
            val page = pages.page(pageId)
            if (page == null || !pageCtx.mayLeave(page)) continue
            seenPages += pageId
            out += ExternalItemOutput("PAGE|${page.id}|page", pageCategoryLabel(page), h.text, m.atEpochMs, kind = page.kind.name, title = pageTitle(page))
          }
          MemoryLevel.STANDING, MemoryLevel.INTENTION -> continue
        }
      }
      if (out.size >= limit) break
    }
    return out
  }

  override fun read(categories: Set<String>, itemId: String): ExternalItemOutput? {
    if (categories.isEmpty()) return null
    val allUnlocked = ExternalProjectRecord.ALL_UNLOCKED in categories
    val parts = itemId.split('|', limit = 3)
    if (parts.size != 3 || parts.any { it.isBlank() }) return null
    return when (parts[0]) {
      MemoryLevel.CORE.name -> if (hidesCore(categories)) null else readCore(categories, allUnlocked, itemId, parts[1], parts[2])
      MemoryLevel.DAILY.name -> if (allUnlocked && !hidesDaily(categories)) readDaily(parts[1], parts[2]) else null
      MemoryLevel.PAGE.name -> if (allUnlocked && pages != null) readPage(categories, itemId, parts[1]) else null
      else -> null
    }
  }

  override fun listCategories(categories: Set<String>, cursor: String?, limit: Int): ExternalCategoryListOutput {
    if (categories.isEmpty() || limit <= 0) return ExternalCategoryListOutput(emptyList(), 0, null)
    val allUnlocked = ExternalProjectRecord.ALL_UNLOCKED in categories
    var totalLockedCount = 0
    val all = ArrayList<ExternalCategoryOutput>()

    if (allUnlocked) {
      val pageCtx = pageContext(ExternalProjectRecord.unlockedPageIds(categories))
      if (pages != null && pageCtx != null) {
        val rawCats = pages.categories()
        val catById = rawCats.associateBy { it.id }
        val visiblePages = pages.pages(null).filter { it.kind != PageKind.SUMMARY }
        totalLockedCount = visiblePages.count { !pageCtx.mayLeave(it) }
        val catPages = visiblePages
          .filter { it.kind == PageKind.NOTE || it.kind == PageKind.MEETING }
          .groupBy { p -> p.categoryId?.takeIf { it in catById } }
        for (pick in PageProperties.pickerItems(rawCats)) {
          val cat = catById[pick.id] ?: continue
          val inCat = catPages[pick.id].orEmpty()
          val parentKey = cat.parentId?.takeIf { it in catById }?.let { "page:$it" }
          all += ExternalCategoryOutput(
            key = "page:${pick.id}",
            group = GROUP_PAGE,
            name = pick.name.replace(LINE_BREAKS, " ").trim().ifEmpty { DEFAULT_PAGE_CATEGORY },
            parentKey = parentKey,
            count = inCat.count { pageCtx.mayLeave(it) },
            lockedCount = inCat.count { !pageCtx.mayLeave(it) },
          )
        }
        val uncat = catPages[null].orEmpty()
        if (uncat.isNotEmpty()) {
          all += ExternalCategoryOutput(
            key = KEY_PAGE_UNCATEGORIZED,
            group = GROUP_PAGE,
            name = NAME_UNCATEGORIZED,
            parentKey = null,
            count = uncat.count { pageCtx.mayLeave(it) },
            lockedCount = uncat.count { !pageCtx.mayLeave(it) },
          )
        }
        val journal = visiblePages.filter { it.kind == PageKind.JOURNAL }
        if (journal.isNotEmpty()) {
          all += ExternalCategoryOutput(
            key = KEY_PAGE_JOURNAL,
            group = GROUP_PAGE,
            name = NAME_JOURNAL,
            parentKey = null,
            count = journal.count { pageCtx.mayLeave(it) },
            lockedCount = journal.count { !pageCtx.mayLeave(it) },
          )
        }
        val task = visiblePages.filter { it.kind == PageKind.TASK }
        if (task.isNotEmpty()) {
          all += ExternalCategoryOutput(
            key = KEY_PAGE_TASK,
            group = GROUP_PAGE,
            name = NAME_TASK,
            parentKey = null,
            count = task.count { pageCtx.mayLeave(it) },
            lockedCount = task.count { !pageCtx.mayLeave(it) },
          )
        }
      }

      for (c in if (hidesCore(categories)) emptyList() else memory.listCategories()) {
        val count = readCategorySafe(c.slug).count { it.provenance in ALLOWED }
        all += ExternalCategoryOutput(
          key = "core:${c.slug}",
          group = GROUP_CORE,
          name = coreCategoryName(c.slug),
          parentKey = null,
          count = count,
          lockedCount = 0,
        )
      }

      val dayCounts = (if (hidesDaily(categories)) emptyList() else memory.listDays()).asReversed().mapNotNull { day ->
        val c = readDaySafe(day).count { it.provenance in ALLOWED }
        if (c > 0) day to c else null
      }
      if (dayCounts.isNotEmpty()) {
        all += ExternalCategoryOutput(
          key = KEY_DAILY,
          group = GROUP_DAILY,
          name = NAME_DAILY,
          parentKey = null,
          count = dayCounts.sumOf { it.second },
          lockedCount = 0,
        )
        for ((day, count) in dayCounts) {
          all += ExternalCategoryOutput(
            key = "daily:$day",
            group = GROUP_DAILY,
            name = day,
            parentKey = KEY_DAILY,
            count = count,
            lockedCount = 0,
          )
        }
      }
    } else {
      for (c in if (hidesCore(categories)) emptyList() else memory.listCategories()) {
        if (c.slug !in categories) continue
        val count = readCategorySafe(c.slug).count { it.provenance in ALLOWED }
        all += ExternalCategoryOutput(
          key = "core:${c.slug}",
          group = GROUP_CORE,
          name = coreCategoryName(c.slug),
          parentKey = null,
          count = count,
          lockedCount = 0,
        )
      }
    }

    val start = if (cursor.isNullOrBlank()) 0 else parseCursorStrict(cursor.trim(), 'c')
      ?: return ExternalCategoryListOutput(emptyList(), totalLockedCount, null)
    if (start >= all.size) return ExternalCategoryListOutput(emptyList(), totalLockedCount, null)
    val end = minOf(all.size, start + limit)
    val nextCursor = if (end < all.size) "c:$end" else null
    return ExternalCategoryListOutput(all.subList(start, end).toList(), totalLockedCount, nextCursor)
  }

  override fun listItems(categories: Set<String>, category: String, cursor: String?, limit: Int): ExternalItemListOutput? {
    if (categories.isEmpty() || category.isBlank()) return null
    val allUnlocked = ExternalProjectRecord.ALL_UNLOCKED in categories

    return when {
      category.startsWith("core:") -> {
        if (hidesCore(categories)) return null
        val slug = category.removePrefix("core:")
        if (!SLUG_RULE.matches(slug)) return null
        if (!allUnlocked && slug !in categories) return null
        val knownSlugs = memory.listCategories().mapTo(HashSet()) { it.slug }
        if (allUnlocked && slug !in knownSlugs) return null
        val items = readCategorySafe(slug)
          .filter { it.provenance in ALLOWED }
          .sortedWith(compareByDescending<MemoryRecord> { it.atEpochMs }.thenBy { it.id })
          .map { r ->
            ExternalItemHeaderOutput(
              id = MemoryRef(MemoryLevel.CORE, slug, r.id).key,
              category = slug,
              day = localDay(r.atEpochMs),
              title = previewTitle(r.text),
              kind = MemoryLevel.CORE.name,
              updatedEpochMs = r.atEpochMs,
            )
          }
        paginateItems(items, lockedCount = 0, cursor = cursor, limit = limit)
      }
      category == KEY_DAILY -> {
        if (!allUnlocked || hidesDaily(categories)) return null
        val items = memory.listDays()
          .flatMap { day -> readDaySafe(day).asSequence().filter { it.provenance in ALLOWED }.map { day to it }.toList() }
          .sortedWith(compareByDescending<Pair<String, MemoryRecord>> { it.second.atEpochMs }.thenBy { it.second.id })
          .map { (day, r) ->
            ExternalItemHeaderOutput(
              id = MemoryRef(MemoryLevel.DAILY, day, r.id).key,
              category = DAILY_CATEGORY,
              day = day,
              title = previewTitle(r.text),
              kind = MemoryLevel.DAILY.name,
              updatedEpochMs = r.atEpochMs,
            )
          }
        paginateItems(items, lockedCount = 0, cursor = cursor, limit = limit)
      }
      category.startsWith("daily:") -> {
        if (!allUnlocked || hidesDaily(categories)) return null
        val day = category.removePrefix("daily:")
        if (!DAY_RULE.matches(day)) return null
        if (day !in memory.listDays()) return null
        val items = readDaySafe(day)
          .filter { it.provenance in ALLOWED }
          .sortedWith(compareByDescending<MemoryRecord> { it.atEpochMs }.thenBy { it.id })
          .map { r ->
            ExternalItemHeaderOutput(
              id = MemoryRef(MemoryLevel.DAILY, day, r.id).key,
              category = DAILY_CATEGORY,
              day = day,
              title = previewTitle(r.text),
              kind = MemoryLevel.DAILY.name,
              updatedEpochMs = r.atEpochMs,
            )
          }
        paginateItems(items, lockedCount = 0, cursor = cursor, limit = limit)
      }
      category.startsWith("page:") -> {
        val pageCtx = pageContext(ExternalProjectRecord.unlockedPageIds(categories))
        if (!allUnlocked || pages == null || pageCtx == null) return null
        val keyPart = category.removePrefix("page:")
        val matchingPages = when (keyPart) {
          "uncategorized" -> {
            val catIds = pages.categories().mapTo(HashSet()) { it.id }
            pages.pages(null).filter {
              (it.kind == PageKind.NOTE || it.kind == PageKind.MEETING) &&
                (it.categoryId == null || it.categoryId !in catIds)
            }
          }
          "journal" -> pages.pages(null).filter { it.kind == PageKind.JOURNAL }
          "task" -> pages.pages(null).filter { it.kind == PageKind.TASK }
          else -> {
            if (keyPart.isBlank() || pages.category(keyPart) == null) return null
            pages.pages(keyPart).filter { it.kind == PageKind.NOTE || it.kind == PageKind.MEETING }
          }
        }
        val lockedCount = matchingPages.count { !pageCtx.mayLeave(it) }
        val items = matchingPages
          .filter { pageCtx.mayLeave(it) }
          .sortedWith(compareByDescending<PageRecord> { it.updatedUtcMs }.thenBy { it.id })
          .map { p ->
            ExternalItemHeaderOutput(
              id = "PAGE|${p.id}|page",
              category = pageCategoryLabel(p),
              day = p.day ?: localDay(p.updatedUtcMs),
              title = pageTitle(p),
              kind = p.kind.name,
              updatedEpochMs = p.updatedUtcMs,
            )
          }
        paginateItems(items, lockedCount = lockedCount, cursor = cursor, limit = limit)
      }
      else -> null
    }
  }

  override fun listAttachments(categories: Set<String>, itemId: String): List<ExternalAttachmentMetaOutput>? {
    val page = resolveUnlockedPage(categories, itemId) ?: return null
    val attStore = pages?.attachments
    return uniqueAttachments(page.id).map { meta ->
      val txt = attStore?.text(page.id, meta.attachmentId)?.takeIf { it.isNotBlank() }
      ExternalAttachmentMetaOutput(
        attachmentId = meta.attachmentId,
        name = meta.name,
        mime = meta.mime,
        sizeBytes = meta.sizeBytes,
        hasText = txt != null,
        textChars = txt?.length ?: 0,
      )
    }
  }

  override fun readAttachmentText(
    categories: Set<String>,
    itemId: String,
    attachmentId: String,
  ): ExternalAttachmentTextOutput? {
    if (attachmentId.isBlank()) return null
    val page = resolveUnlockedPage(categories, itemId) ?: return null
    val meta = uniqueAttachments(page.id).firstOrNull { it.attachmentId == attachmentId } ?: return null
    val txt = pages?.attachments?.text(page.id, meta.attachmentId)?.takeIf { it.isNotBlank() } ?: return null
    return ExternalAttachmentTextOutput(
      itemId = itemId,
      attachmentId = meta.attachmentId,
      name = meta.name,
      text = txt,
    )
  }

  override fun resolveUnlockedTargetPage(categories: Set<String>, itemId: String): ExternalTargetPageOutput? =
    resolveUnlockedPage(categories, itemId)
      ?.takeIf { it.kind != PageKind.SUMMARY }
      ?.let { ExternalTargetPageOutput(it.id, pageTitle(it)) }

  override fun listLockedTitles(
    categories: Set<String>,
    query: String?,
    limit: Int,
  ): ExternalLockedTitlesOutput {
    if (
      ExternalProjectRecord.ALL_UNLOCKED !in categories ||
      ExternalProjectRecord.HIDE_LOCKED_TITLES in categories ||
      pages == null
    ) {
      return ExternalLockedTitlesOutput(emptyList(), enabled = false, explanation = LOCKED_TITLES_DISABLED_EXPLANATION)
    }
    if (limit <= 0) return ExternalLockedTitlesOutput(emptyList(), enabled = true)
    val pageCtx = PageContextSource(pages, ExternalProjectRecord.unlockedPageIds(categories))
    val q = query?.trim()?.takeIf { it.isNotEmpty() }
    val effLimit = limit.coerceIn(1, MAX_LOCKED_TITLES_LIMIT)
    val layered = LayeredSummaries(pages).takeIf { ExternalProjectRecord.HIDE_LOCKED_SUMMARIES !in categories }
    val items = pages.pages(null)
      .asSequence()
      .filter { !it.aiExternal && !it.hideTitle && it.kind != PageKind.SUMMARY && !pageCtx.mayLeave(it) }
      .filter { q == null || pageTitle(it).contains(q, ignoreCase = true) }
      .sortedWith(compareByDescending<PageRecord> { it.updatedUtcMs }.thenBy { it.id })
      .take(effLimit)
      .map { p ->
        ExternalItemHeaderOutput(
          id = "PAGE|${p.id}|page",
          category = pageCategoryLabel(p),
          day = p.day ?: localDay(p.updatedUtcMs),
          title = pageTitle(p),
          kind = p.kind.name,
          updatedEpochMs = p.updatedUtcMs,
          summary = layered?.let { lockedSummary(it, p.id) },
        )
      }
      .toList()
    return ExternalLockedTitlesOutput(items = items, enabled = true, explanation = null)
  }

  /**
   * Haku's own summary of a locked page, enough to know what the page is about. Null when it no longer matches the page,
   * or when the page is so short that a summary would give most of it away. Digits (PINs, amounts, phones) are masked.
   */
  private fun lockedSummary(layered: LayeredSummaries, pageId: String): String? {
    val block = pages?.blocks(pageId)?.let(SummaryBlocks::summaryBlock) ?: return null
    val meta = SummaryMeta.decode(block.props) ?: return null
    if (meta.status != SummaryStatus.FRESH || SummaryBlocks.isUserEdited(block, meta)) return null
    if (meta.sources.singleOrNull()?.fingerprint != layered.fingerprintOf(pageId)) return null
    val text = block.text.trim().ifEmpty { return null }
    if (layered.sourceText(pageId).orEmpty().length < text.length * MIN_PAGE_TO_SUMMARY_RATIO) return null
    return text.replace(DIGITS, "•")
  }

  override fun resolveLockedPageForUnlock(
    categories: Set<String>,
    itemId: String,
  ): ExternalUnlockPageCheck {
    if (
      ExternalProjectRecord.ALL_UNLOCKED !in categories ||
      ExternalProjectRecord.HIDE_LOCKED_TITLES in categories ||
      pages == null
    ) {
      return ExternalUnlockPageCheck.NotFound
    }
    val parts = itemId.split('|', limit = 3)
    if (parts.size != 3 || parts[0] != MemoryLevel.PAGE.name || parts[1].isBlank() || parts[2] != "page") {
      return ExternalUnlockPageCheck.NotFound
    }
    val page = pages.page(parts[1]) ?: return ExternalUnlockPageCheck.NotFound
    if (page.kind == PageKind.SUMMARY || page.hideTitle) return ExternalUnlockPageCheck.NotFound
    val pageCtx = PageContextSource(pages, ExternalProjectRecord.unlockedPageIds(categories))
    if (pageCtx.mayLeave(page)) return ExternalUnlockPageCheck.AlreadyOpen
    return ExternalUnlockPageCheck.Locked(page.id, pageTitle(page))
  }

  private fun hidesCore(categories: Set<String>) = ExternalProjectRecord.HIDE_CORE in categories

  private fun hidesDaily(categories: Set<String>) = ExternalProjectRecord.HIDE_DAILY in categories

  private fun pageContext(unlockedPageIds: Set<String> = emptySet()): PageContextSource? =
    pages?.let { PageContextSource(it, unlockedPageIds) }

  private fun resolveUnlockedPage(categories: Set<String>, itemId: String): PageRecord? {
    if (ExternalProjectRecord.ALL_UNLOCKED !in categories) return null
    val pageRepo = pages ?: return null
    val pageCtx = PageContextSource(pageRepo, ExternalProjectRecord.unlockedPageIds(categories))
    val parts = itemId.split('|', limit = 3)
    if (parts.size != 3 || parts[0] != MemoryLevel.PAGE.name || parts[1].isBlank() || parts[2] != "page") return null
    val page = pageRepo.page(parts[1]) ?: return null
    return page.takeIf { pageCtx.mayLeave(it) }
  }

  private fun uniqueAttachments(pageId: String): List<AttachmentMeta> {
    val pageRepo = pages ?: return emptyList()
    val seen = HashSet<String>()
    val out = ArrayList<AttachmentMeta>()
    for (block in pageRepo.blocks(pageId)) {
      val meta = block.attachmentMeta() ?: continue
      if (seen.add(meta.attachmentId)) out += meta
    }
    return out
  }

  private fun paginateItems(
    items: List<ExternalItemHeaderOutput>,
    lockedCount: Int,
    cursor: String?,
    limit: Int,
  ): ExternalItemListOutput {
    if (limit <= 0) return ExternalItemListOutput(emptyList(), lockedCount, null)
    val start = if (cursor.isNullOrBlank()) 0 else parseCursorStrict(cursor.trim(), 'i')
      ?: return ExternalItemListOutput(emptyList(), lockedCount, null)
    if (start >= items.size) return ExternalItemListOutput(emptyList(), lockedCount, null)
    val end = minOf(items.size, start + limit)
    val nextCursor = if (end < items.size) "i:$end" else null
    return ExternalItemListOutput(items.subList(start, end).toList(), lockedCount, nextCursor)
  }

  private fun localDay(epochMs: Long): String = MemoryFormat.dayOf(epochMs + tzOffsetMinutes * 60_000L)

  private fun readCore(
    categories: Set<String>,
    allUnlocked: Boolean,
    itemId: String,
    group: String,
    id: String,
  ): ExternalItemOutput? {
    if (!allUnlocked && group !in categories) return null
    val ref = MemoryRef(MemoryLevel.CORE, group, id)
    if (ref.key != itemId) return null
    val r = findSafe(ref) ?: return null
    if (r.provenance !in ALLOWED) return null
    return ExternalItemOutput(ref.key, ref.group, r.text, r.atEpochMs, kind = MemoryLevel.CORE.name, title = previewTitle(r.text))
  }

  private fun readDaily(day: String, id: String): ExternalItemOutput? {
    val ref = MemoryRef(MemoryLevel.DAILY, day, id)
    val r = findSafe(ref) ?: return null
    if (r.provenance !in ALLOWED) return null
    return ExternalItemOutput(ref.key, DAILY_CATEGORY, r.text, r.atEpochMs, kind = MemoryLevel.DAILY.name, title = previewTitle(r.text))
  }

  private fun readPage(categories: Set<String>, itemId: String, pageId: String): ExternalItemOutput? {
    val pageRepo = pages ?: return null
    val pageCtx = PageContextSource(pageRepo, ExternalProjectRecord.unlockedPageIds(categories))
    val page = pageRepo.page(pageId)?.takeIf { pageCtx.mayLeave(it) } ?: return null
    val rendered = pageCtx.forExternal(listOf(page.id)).pages.firstOrNull() ?: return null
    return ExternalItemOutput(
      id = itemId,
      category = pageCategoryLabel(page),
      text = rendered.content,
      atEpochMs = page.updatedUtcMs,
      kind = page.kind.name,
      title = pageTitle(page),
    )
  }

  private fun readCategorySafe(slug: String): List<MemoryRecord> =
    try {
      memory.readCategory(slug)
    } catch (_: IllegalArgumentException) {
      emptyList()
    }

  private fun readDaySafe(day: String): List<MemoryRecord> =
    try {
      memory.readDay(day)
    } catch (_: IllegalArgumentException) {
      emptyList()
    }

  private fun findSafe(ref: MemoryRef): MemoryRecord? =
    try {
      memory.find(ref)
    } catch (_: IllegalArgumentException) {
      null
    }

  private fun pageTitle(page: PageRecord): String = page.title.ifBlank { UNTITLED_PAGE }

  private fun previewTitle(text: String): String {
    val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    if (line.length <= TITLE_PREVIEW_CHARS) return line
    var pos = 0
    while (pos < TITLE_PREVIEW_CHARS) {
      val next = GraphemeBoundary.nextGraphemeEnd(line, pos)
      if (next > TITLE_PREVIEW_CHARS) break
      pos = next
    }
    val end = if (pos > 0) pos else GraphemeBoundary.nextGraphemeEnd(line, 0)
    return line.substring(0, end).trimEnd() + "…"
  }

  private fun coreCategoryName(slug: String): String = when (slug) {
    CoreCategories.YOU -> "ตัวคุณ"
    CoreCategories.TOPICS -> "เรื่องที่สนใจ"
    CoreCategories.AREAS -> "ด้านของชีวิต"
    CoreCategories.PROJECTS -> "โครงการ"
    else -> slug
  }

  private fun pageCategoryLabel(page: PageRecord): String {
    val raw = page.categoryId?.let { pages?.category(it)?.name } ?: return DEFAULT_PAGE_CATEGORY
    val clean = raw.replace(LINE_BREAKS, " ").replace('·', '-').trim()
    return clean.ifEmpty { DEFAULT_PAGE_CATEGORY }
  }

  internal companion object {
    val ALLOWED = setOf(Provenance.USER_TYPED, Provenance.INFERRED_FROM_USER_DATA)
    val CORE_ONLY_LEVELS = setOf(MemoryLevel.CORE)
    val ALL_UNLOCKED_LEVELS = setOf(MemoryLevel.CORE, MemoryLevel.DAILY, MemoryLevel.PAGE)
    val LINE_BREAKS = Regex("[\\r\\n]+")
    val SLUG_RULE = Regex("[a-z0-9][a-z0-9-]{0,39}")
    val DAY_RULE = Regex("""\d{4}-\d{2}-\d{2}""")
    const val DAILY_CATEGORY = "diary"
    const val DEFAULT_PAGE_CATEGORY = "page"
    const val UNTITLED_PAGE = "ไม่มีชื่อ"
    const val GROUP_PAGE = "page"
    const val GROUP_CORE = "core"
    const val GROUP_DAILY = "daily"
    const val KEY_PAGE_UNCATEGORIZED = "page:uncategorized"
    const val KEY_PAGE_JOURNAL = "page:journal"
    const val KEY_PAGE_TASK = "page:task"
    const val KEY_DAILY = "daily"
    const val NAME_UNCATEGORIZED = "ไม่มีหมวด"
    const val NAME_JOURNAL = "หน้าบันทึกประจำวัน"
    const val NAME_TASK = "หน้างาน"
    const val NAME_DAILY = "บันทึกรายวัน"
    const val TITLE_PREVIEW_CHARS = 80
    const val SEARCH_POOL = 200
    const val MAX_LOCKED_TITLES_LIMIT = 100
    private const val MIN_PAGE_TO_SUMMARY_RATIO = 3
    private val DIGITS = Regex("""\p{Nd}+""")
    const val LOCKED_TITLES_DISABLED_EXPLANATION =
      "Locked page titles are hidden because the 'Locked page titles' setting is turned off in Haku on the user's phone."

    fun parseCursorStrict(cursor: String, expectedPrefix: Char): Int? {
      if (cursor.length < 3 || cursor[0] != expectedPrefix || cursor[1] != ':') return null
      val digits = cursor.substring(2)
      if (digits.any { it !in '0'..'9' }) return null
      return digits.toIntOrNull()?.takeIf { it >= 0 }
    }
  }
}
