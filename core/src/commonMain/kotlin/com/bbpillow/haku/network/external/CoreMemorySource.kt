package com.bbpillow.haku.network.external

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRecord
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRepository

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
        out += ExternalItemOutput(m.ref.key, m.ref.group, h.text, m.atEpochMs)
      } else {
        when (m.ref.level) {
          MemoryLevel.CORE -> out += ExternalItemOutput(m.ref.key, m.ref.group, h.text, m.atEpochMs)
          MemoryLevel.DAILY -> out += ExternalItemOutput(m.ref.key, DAILY_CATEGORY, h.text, m.atEpochMs)
          MemoryLevel.PAGE -> {
            if (pages == null || !m.aiExternal) continue
            val pageId = m.ref.group
            if (pageId in seenPages) continue
            val page = pages.page(pageId)
            if (page == null || !page.aiExternal) continue
            seenPages += pageId
            out += ExternalItemOutput("PAGE|${page.id}|page", pageCategoryLabel(page), h.text, m.atEpochMs)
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
    return ExternalItemOutput(ref.key, ref.group, r.text, r.atEpochMs)
  }

  private fun readDaily(day: String, id: String): ExternalItemOutput? {
    val ref = MemoryRef(MemoryLevel.DAILY, day, id)
    val r = findSafe(ref) ?: return null
    if (r.provenance !in ALLOWED) return null
    return ExternalItemOutput(ref.key, DAILY_CATEGORY, r.text, r.atEpochMs)
  }

  private fun readPage(itemId: String, pageId: String): ExternalItemOutput? {
    val pageRepo = pages ?: return null
    val page = pageRepo.page(pageId)?.takeIf { it.aiExternal } ?: return null
    val rendered = PageContextSource(pageRepo).forExternal(listOf(page.id)).pages.firstOrNull() ?: return null
    return ExternalItemOutput(itemId, pageCategoryLabel(page), rendered.content, page.updatedUtcMs)
  }

  private fun findSafe(ref: MemoryRef): MemoryRecord? =
    try {
      memory.find(ref)
    } catch (_: IllegalArgumentException) {
      null
    }

  private fun pageCategoryLabel(page: PageRecord): String {
    val raw = page.categoryId?.let { pages?.category(it)?.name } ?: return DEFAULT_PAGE_CATEGORY
    val clean = raw.replace(LINE_BREAKS, " ").replace('·', '-').trim()
    return clean.ifEmpty { DEFAULT_PAGE_CATEGORY }
  }

  private companion object {
    val ALLOWED = setOf(Provenance.USER_TYPED, Provenance.INFERRED_FROM_USER_DATA)
    val CORE_ONLY_LEVELS = setOf(MemoryLevel.CORE)
    val ALL_UNLOCKED_LEVELS = setOf(MemoryLevel.CORE, MemoryLevel.DAILY, MemoryLevel.PAGE)
    val LINE_BREAKS = Regex("[\\r\\n]+")
    const val DAILY_CATEGORY = "diary"
    const val DEFAULT_PAGE_CATEGORY = "page"
    const val SEARCH_POOL = 200
  }
}
