package com.bbpillow.haku.surface.note

import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.appointmentsOfDay
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.goal.GoalRecord
import com.bbpillow.haku.goal.GoalRepository
import com.bbpillow.haku.goal.GoalStatus
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageProperties
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import kotlin.random.Random

/** One recent page card shown in the horizontal "หน้าล่าสุด" strip. */
data class RecentPageCardUi(
  val id: String,
  val title: String,
  val isUntitled: Boolean,
  val relativeTime: String,
  val aiExternal: Boolean,
)

/** One page row in a category tree branch, the uncategorized group, or search results. */
data class WorkspacePageRowUi(
  val id: String,
  val title: String,
  val rawTitle: String,
  val isUntitled: Boolean,
  val aiExternal: Boolean,
  val categoryId: String?,
  val categoryName: String?,
  val categorySearchNames: List<String>,
)

/** One category node in the workspace tree (nested up to 3 levels: depth 0..2). */
data class WorkspaceCategoryNodeUi(
  val id: String,
  val name: String,
  val depth: Int,
  val pageCount: Int,
  val pages: List<WorkspacePageRowUi>,
  val children: List<WorkspaceCategoryNodeUi>,
  val canDelete: Boolean,
)

/** Active season goals summary card; null in [WorkspaceUiState] when there are no active goals. */
data class WorkspaceGoalsSummaryUi(
  val titlesLine: String,
  val progressLine: String?,
)

/** Immutable state for the Workspace screen (first tab, replacing the interim Notes screen). */
data class WorkspaceUiState(
  val todayDay: String,
  val todayTitle: String,
  val todayLineCount: Int,
  val goals: WorkspaceGoalsSummaryUi? = null,
  val recentPages: List<RecentPageCardUi> = emptyList(),
  val categories: List<WorkspaceCategoryNodeUi> = emptyList(),
  val uncategorizedPages: List<WorkspacePageRowUi> = emptyList(),
  val allPages: List<WorkspacePageRowUi> = emptyList(),
  val openTaskCount: Int = 0,
  val importantNotUrgentCount: Int = 0,
  val weekAppointmentCount: Int = 0,
  val lockedPageCount: Int = 0,
  val externalAiPageCount: Int = 0,
)

/**
 * Pure presenter for the Workspace screen: builds tree structure (up to 3 levels), lock counts,
 * recent-page cards, active-goals progress, task/appointment counters, and title/category search.
 * Does not touch Android APIs.
 */
class WorkspacePresenter(
  private val pages: PageRepository,
  private val diary: DiaryComposer,
  private val tzOffsetMinutes: Int,
  private val tasks: TaskRepository? = null,
  private val events: CaptureEventRepository? = null,
  private val goals: GoalRepository? = null,
  private val newId: () -> String = { Random.nextLong().toULong().toString(16) },
) {
  fun load(nowUtcMs: Long): WorkspaceUiState {
    val today = MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
    val yesterday = plusDays(today, -1)

    val allPages = pages.pages(null)
    val allCategories = pages.categories().sortedWith(compareBy<CategoryRecord>({ it.sort }, { it.id }))
    val categoryById = allCategories.associateBy { it.id }

    // TASK/JOURNAL pages live under งาน / บันทึกประจำวัน, not in the category tree (recent cards and search keep them)
    val pageRows = allPages.map { toPageRowUi(it, categoryById) }
    val treeRows = allPages.filter { it.kind == PageKind.NOTE || it.kind == PageKind.MEETING || it.kind == PageKind.SUMMARY }.map { toPageRowUi(it, categoryById) }
    val pageRowsByCategory = treeRows.filter { it.categoryId != null && it.categoryId in categoryById }.groupBy { it.categoryId!! }
    val uncategorized = treeRows.filter { it.categoryId == null || it.categoryId !in categoryById }

    val childrenByParent = allCategories.groupBy { it.parentId }
    val tree = childrenByParent[null].orEmpty().map { root ->
      buildCategoryNode(
        category = root,
        depth = 0,
        visited = setOf(root.id),
        childrenByParent = childrenByParent,
        pagesByCategory = pageRowsByCategory,
      )
    }

    val recent = pages.recent(RECENT_LIMIT).map { page ->
      RecentPageCardUi(
        id = page.id,
        title = page.title.ifBlank { UNTITLED_PAGE },
        isUntitled = page.title.isBlank(),
        relativeTime = formatRelativeTime(page.updatedUtcMs, today, yesterday),
        aiExternal = page.aiExternal,
      )
    }

    val taskCounts = TaskRules.counts(tasks?.all().orEmpty(), nowUtcMs)
    val lockedCount = allPages.count { !it.aiExternal }
    val externalCount = allPages.size - lockedCount

    return WorkspaceUiState(
      todayDay = today,
      todayTitle = "วันนี้ · ${ThaiDateFormat.weekdayShortDate(today)}",
      todayLineCount = diary.readDay(today, tzOffsetMinutes).size,
      goals = buildGoalsSummary(today),
      recentPages = recent,
      categories = tree,
      uncategorizedPages = uncategorized,
      allPages = pageRows,
      openTaskCount = taskCounts.total,
      importantNotUrgentCount = taskCounts.important,
      weekAppointmentCount = weekAppointments(today),
      lockedPageCount = lockedCount,
      externalAiPageCount = externalCount,
    )
  }

  /** Searches pages in [state] by title and category name (case-insensitive substring, Thai supported). */
  fun search(query: String, state: WorkspaceUiState): List<WorkspacePageRowUi> =
    filterPages(state.allPages, query)

  /** Searches current pages in [PageRepository] by title and category name. */
  fun search(query: String): List<WorkspacePageRowUi> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val categoryById = pages.categories().associateBy { it.id }
    val rows = pages.pages(null).map { toPageRowUi(it, categoryById) }
    return filterPages(rows, q)
  }

  /** Creates a new top-level category; returns null if [rawName] is blank. */
  fun createCategory(rawName: String, nowUtcMs: Long): CategoryRecord? {
    val name = cleanCategoryName(rawName) ?: return null
    val nextSort = FractionalIndex.after(pages.childCategories(null).maxOfOrNull { it.sort })
    val record = CategoryRecord(
      id = newId(),
      workspaceId = PageRules.DEFAULT_WORKSPACE_ID,
      parentId = null,
      name = name,
      icon = null,
      sort = nextSort,
      createdUtcMs = nowUtcMs,
    )
    pages.putCategory(record)
    return record
  }

  /** Renames an existing category; returns false if [categoryId] is missing or [rawName] is blank. */
  fun renameCategory(categoryId: String, rawName: String): Boolean {
    val name = cleanCategoryName(rawName) ?: return false
    val existing = pages.category(categoryId) ?: return false
    pages.putCategory(existing.copy(name = name))
    return true
  }

  /** Pages whose search-index text holds the name of [categoryId]: its own pages and those of its sub-categories. */
  fun pageIdsUnderCategory(categoryId: String): List<String> =
    PageProperties.pageIdsUnderCategory(categoryId, pages.categories(), pages.pages(null))

  /** Deletes [categoryId] only when it has no direct pages and no sub-categories. */
  fun deleteCategory(categoryId: String): Boolean {
    if (pages.category(categoryId) == null) return false
    if (pages.pages(categoryId).isNotEmpty()) return false
    if (pages.childCategories(categoryId).isNotEmpty()) return false
    pages.deleteCategory(categoryId)
    return true
  }

  /** Creates an empty NOTE page inside [categoryId] with one starter TEXT block. */
  fun createPageInCategory(categoryId: String, nowUtcMs: Long): PageRecord {
    val pageId = newId()
    val page = PageRecord(
      id = pageId,
      kind = PageKind.NOTE,
      categoryId = categoryId,
      title = "",
      createdUtcMs = nowUtcMs,
      updatedUtcMs = nowUtcMs,
      openedUtcMs = nowUtcMs,
    )
    val starterBlock = BlockRecord(
      id = newId(),
      pageId = pageId,
      sort = FractionalIndex.STEP,
      type = BlockType.TEXT,
      text = "",
      updatedUtcMs = nowUtcMs,
    )
    pages.putPage(page)
    pages.putBlocks(pageId, listOf(BlockWriteOp.Upsert(starterBlock)))
    return page
  }

  private fun buildCategoryNode(
    category: CategoryRecord,
    depth: Int,
    visited: Set<String>,
    childrenByParent: Map<String?, List<CategoryRecord>>,
    pagesByCategory: Map<String, List<WorkspacePageRowUi>>,
  ): WorkspaceCategoryNodeUi {
    val directPages = pagesByCategory[category.id].orEmpty()
    val rawChildren = childrenByParent[category.id].orEmpty()
    val children = if (depth < MAX_CATEGORY_DEPTH) {
      rawChildren
        .filter { it.id !in visited }
        .map { child ->
          buildCategoryNode(
            category = child,
            depth = depth + 1,
            visited = visited + child.id,
            childrenByParent = childrenByParent,
            pagesByCategory = pagesByCategory,
          )
        }
    } else {
      emptyList()
    }
    return WorkspaceCategoryNodeUi(
      id = category.id,
      name = category.name,
      depth = depth,
      pageCount = directPages.size,
      pages = directPages,
      children = children,
      canDelete = directPages.isEmpty() && rawChildren.isEmpty(),
    )
  }

  private fun toPageRowUi(
    page: PageRecord,
    categoryById: Map<String, CategoryRecord>,
  ): WorkspacePageRowUi {
    val resolvedCatId = page.categoryId?.takeIf { it in categoryById }
    val searchNames = categoryPathNames(resolvedCatId, categoryById)
    return WorkspacePageRowUi(
      id = page.id,
      title = page.title.ifBlank { UNTITLED_PAGE },
      rawTitle = page.title,
      isUntitled = page.title.isBlank(),
      aiExternal = page.aiExternal,
      categoryId = resolvedCatId,
      categoryName = resolvedCatId?.let { categoryById[it]?.name },
      categorySearchNames = searchNames,
    )
  }

  private fun categoryPathNames(
    categoryId: String?,
    categoryById: Map<String, CategoryRecord>,
  ): List<String> {
    if (categoryId == null) return emptyList()
    val names = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    var curId: String? = categoryId
    while (curId != null && seen.add(curId)) {
      val cat = categoryById[curId] ?: break
      names += cat.name
      curId = cat.parentId
    }
    return names
  }

  private fun buildGoalsSummary(today: String): WorkspaceGoalsSummaryUi? {
    val repo = goals ?: return null
    val active = repo.goals().filter { it.status == GoalStatus.ACTIVE }
    if (active.isEmpty()) return null
    val titlesLine = "เป้าฤดูนี้ · ${active.joinToString(" · ") { it.title }}"
    val progressLine = buildGoalsProgress(repo, active, today)
    return WorkspaceGoalsSummaryUi(titlesLine = titlesLine, progressLine = progressLine)
  }

  private fun buildGoalsProgress(
    repo: GoalRepository,
    active: List<GoalRecord>,
    today: String,
  ): String? {
    val parts = mutableListOf<String>()
    val first = active.first()
    val startsMs = MemoryFormat.parseUtc("${first.startsDay}T00:00:00.000Z")
    val endsMs = MemoryFormat.parseUtc("${first.endsDay}T00:00:00.000Z")
    val todayMs = MemoryFormat.parseUtc("${today}T00:00:00.000Z")
    if (startsMs != null && endsMs != null && todayMs != null && endsMs >= startsMs) {
      val totalDays = ((endsMs - startsMs) / DAY_MS).toInt() + 1
      if (todayMs >= startsMs) {
        val elapsedDays = (((todayMs - startsMs) / DAY_MS).toInt() + 1).coerceAtMost(totalDays)
        parts += "วันที่ $elapsedDays จาก $totalDays"
      }
    }
    val allSteps = active.flatMap { repo.steps(it.id) }
    if (allSteps.isNotEmpty()) {
      val doneSteps = allSteps.count { it.doneUtcMs != null }
      parts += "คืบหน้า $doneSteps จาก ${allSteps.size} ขั้น"
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
  }

  private fun formatRelativeTime(updatedUtcMs: Long, today: String, yesterday: String): String {
    val localMs = updatedUtcMs + tzOffsetMinutes * MIN_MS
    val updatedDay = MemoryFormat.dayOf(localMs)
    return when (updatedDay) {
      today -> "แก้ ${MemoryFormat.formatUtc(localMs).substring(11, 16)}"
      yesterday -> "เมื่อวาน"
      else -> "${ThaiDateFormat.shortWeekday(updatedDay)} ${ThaiDateFormat.shortDate(updatedDay)}"
    }
  }

  private fun weekAppointments(today: String): Int {
    val repo = events ?: return 0
    val todayMs = requireNotNull(MemoryFormat.parseUtc("${today}T00:00:00.000Z")) { "bad day: $today" }
    val sinceMonday = (todayMs.floorDiv(DAY_MS) + 3).mod(7L).toInt()
    val mondayLocalMs = todayMs - sinceMonday * DAY_MS
    return (0 until 7).sumOf { repo.appointmentsOfDay(mondayLocalMs + it * DAY_MS - tzOffsetMinutes * MIN_MS).size }
  }

  private fun plusDays(day: String, n: Int): String =
    MemoryFormat.dayOf(requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } + n * DAY_MS)

  companion object {
    const val RECENT_LIMIT = 3
    const val MAX_CATEGORY_DEPTH = 2 // depths 0, 1, 2 = 3 nested levels
    const val UNTITLED_PAGE = "ไม่มีชื่อ"
    private const val MIN_MS = 60_000L
    private const val DAY_MS = 86_400_000L
    private val WHITESPACE = Regex("\\s+")

    fun filterPages(pages: List<WorkspacePageRowUi>, query: String): List<WorkspacePageRowUi> {
      val q = query.trim()
      if (q.isEmpty()) return emptyList()
      return pages.filter { row ->
        row.rawTitle.contains(q, ignoreCase = true) ||
          row.categorySearchNames.any { it.contains(q, ignoreCase = true) }
      }
    }

    fun cleanCategoryName(raw: String): String? {
      val cleaned = raw.split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ").take(PageRules.MAX_TITLE_CHARS)
      val safe = if (cleaned.lastOrNull()?.isHighSurrogate() == true) cleaned.dropLast(1) else cleaned
      return safe.ifEmpty { null }
    }
  }
}
