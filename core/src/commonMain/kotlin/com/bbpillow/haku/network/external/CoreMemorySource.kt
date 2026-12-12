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
import com.bbpillow.haku.page.editor.GraphemeBoundary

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
    val levels = if (allUnlocked) ALL_UNLOCKED_LEVELS else CORE_ONLY_LEVELS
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
    for (h in hits) {
      val m = h.memory ?: continue
      if (m.provenance !in ALLOWED) continue
      if (!allUnlocked) {
        if (m.ref.level != MemoryLevel.CORE || m.ref.group !in categories) continue
        out += ExternalItemOutput(m.ref.key, m.ref.group, h.text, m.atEpochMs, kind = MemoryLevel.CORE.name, title = previewTitle(h.text))
      } else {
        when (m.ref.level) {
          MemoryLevel.CORE -> out += ExternalItemOutput(m.ref.key, m.ref.group, h.text, m.atEpochMs, kind = MemoryLevel.CORE.name, title = previewTitle(h.text))
          MemoryLevel.DAILY -> out += ExternalItemOutput(m.ref.key, DAILY_CATEGORY, h.text, m.atEpochMs, kind = MemoryLevel.DAILY.name, title = previewTitle(h.text))
          MemoryLevel.PAGE -> {
            if (pages == null || !m.aiExternal) continue
            val pageId = m.ref.group
            if (pageId in seenPages) continue
            val page = pages.page(pageId)
            if (page == null || !page.aiExternal) continue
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
      MemoryLevel.CORE.name -> readCore(categories, allUnlocked, itemId, parts[1], parts[2])
      MemoryLevel.DAILY.name -> if (allUnlocked) readDaily(parts[1], parts[2]) else null
      MemoryLevel.PAGE.name -> if (allUnlocked && pages != null) readPage(itemId, parts[1]) else null
      else -> null
    }
  }

  override fun listCategories(categories: Set<String>, cursor: String?, limit: Int): ExternalCategoryListOutput {
    if (categories.isEmpty() || limit <= 0) return ExternalCategoryListOutput(emptyList(), 0, null)
    val allUnlocked = ExternalProjectRecord.ALL_UNLOCKED in categories
    var totalLockedCount = 0
    val all = ArrayList<ExternalCategoryOutput>()

    if (allUnlocked) {
      if (pages != null) {
        val rawCats = pages.categories()
        val catById = rawCats.associateBy { it.id }
        val allPages = pages.pages(null)
        totalLockedCount = allPages.count { !it.aiExternal }
        val catPages = allPages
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
            count = inCat.count { it.aiExternal },
            lockedCount = inCat.count { !it.aiExternal },
          )
        }
        val uncat = catPages[null].orEmpty()
        if (uncat.isNotEmpty()) {
          all += ExternalCategoryOutput(
            key = KEY_PAGE_UNCATEGORIZED,
            group = GROUP_PAGE,
            name = NAME_UNCATEGORIZED,
            parentKey = null,
            count = uncat.count { it.aiExternal },
            lockedCount = uncat.count { !it.aiExternal },
          )
        }
        val journal = allPages.filter { it.kind == PageKind.JOURNAL }
        if (journal.isNotEmpty()) {
          all += ExternalCategoryOutput(
            key = KEY_PAGE_JOURNAL,
            group = GROUP_PAGE,
            name = NAME_JOURNAL,
            parentKey = null,
            count = journal.count { it.aiExternal },
            lockedCount = journal.count { !it.aiExternal },
          )
        }
        val task = allPages.filter { it.kind == PageKind.TASK }
        if (task.isNotEmpty()) {
          all += ExternalCategoryOutput(
            key = KEY_PAGE_TASK,
            group = GROUP_PAGE,
            name = NAME_TASK,
            parentKey = null,
            count = task.count { it.aiExternal },
            lockedCount = task.count { !it.aiExternal },
          )
        }
      }

      for (c in memory.listCategories()) {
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

      val dayCounts = memory.listDays().asReversed().mapNotNull { day ->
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
      for (c in memory.listCategories()) {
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
        if (!allUnlocked) return null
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
        if (!allUnlocked) return null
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
        if (!allUnlocked || pages == null) return null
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
        val lockedCount = matchingPages.count { !it.aiExternal }
        val items = matchingPages
          .filter { it.aiExternal }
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

  private fun readPage(itemId: String, pageId: String): ExternalItemOutput? {
    val pageRepo = pages ?: return null
    val page = pageRepo.page(pageId)?.takeIf { it.aiExternal } ?: return null
    val rendered = PageContextSource(pageRepo).forExternal(listOf(page.id)).pages.firstOrNull() ?: return null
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

    fun parseCursorStrict(cursor: String, expectedPrefix: Char): Int? {
      if (cursor.length < 3 || cursor[0] != expectedPrefix || cursor[1] != ':') return null
      val digits = cursor.substring(2)
      if (digits.any { it !in '0'..'9' }) return null
      return digits.toIntOrNull()?.takeIf { it >= 0 }
    }
  }
}
