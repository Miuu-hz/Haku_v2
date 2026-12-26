package com.bbpillow.haku.surface.note

import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.capture.diary.FakePlaces
import com.bbpillow.haku.goal.GoalKind
import com.bbpillow.haku.goal.GoalRecord
import com.bbpillow.haku.goal.GoalRepository
import com.bbpillow.haku.goal.HabitDayRecord
import com.bbpillow.haku.goal.GoalStatus
import com.bbpillow.haku.goal.GoalStepRecord
import com.bbpillow.haku.goal.LifeAreaRecord
import com.bbpillow.haku.goal.MinimumHitRecord
import com.bbpillow.haku.goal.MinimumRecord
import com.bbpillow.haku.goal.WeeklyReviewRecord
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class FakePageRepository : PageRepository {
  private val pageMap = linkedMapOf<String, PageRecord>()
  private val revisions = linkedMapOf<String, Long>()
  private val categoryMap = linkedMapOf<String, CategoryRecord>()
  private val blockMap = linkedMapOf<String, MutableList<BlockRecord>>()

  override fun page(id: String): PageRecord? = pageMap[id]

  override fun pages(categoryId: String?): List<PageRecord> =
    pageMap.values
      .filter { categoryId == null || it.categoryId == categoryId }
      .sortedWith(compareByDescending<PageRecord> { it.updatedUtcMs }.thenBy { it.id })

  override fun uncategorizedPages(): List<PageRecord> =
    pageMap.values
      .filter { it.categoryId == null }
      .sortedWith(compareByDescending<PageRecord> { it.updatedUtcMs }.thenBy { it.id })

  override fun recent(limit: Int): List<PageRecord> {
    if (limit <= 0) return emptyList()
    return pageMap.values
      .sortedWith(
        compareByDescending<PageRecord> { maxOf(it.openedUtcMs ?: it.updatedUtcMs, it.updatedUtcMs) }
          .thenByDescending { it.updatedUtcMs }
          .thenBy { it.id },
      )
      .take(limit)
  }

  override fun blocks(pageId: String): List<BlockRecord> =
    blockMap[pageId].orEmpty().sortedWith(compareBy<BlockRecord> { it.sort }.thenBy { it.id })

  override fun putPage(page: PageRecord) {
    PageRules.validatePage(page)
    pageMap[page.id] = page
    revisions[page.id] = (revisions[page.id] ?: 0L) + 1L
  }

  override fun putBlocks(pageId: String, ops: List<BlockWriteOp>) {
    if (ops.isEmpty()) return
    val list = blockMap.getOrPut(pageId) { mutableListOf() }
    for (op in ops) {
      when (op) {
        is BlockWriteOp.Upsert -> {
          list.removeAll { it.id == op.block.id }
          list.add(op.block)
        }
        is BlockWriteOp.Delete -> list.removeAll { it.id == op.blockId }
      }
    }
    if (pageId in pageMap) {
      revisions[pageId] = (revisions[pageId] ?: 1L) + 1L
    }
  }

  override fun deletePage(id: String) {
    blockMap.remove(id)
    pageMap.remove(id)
    revisions.remove(id)
  }

  override fun category(id: String): CategoryRecord? = categoryMap[id]

  override fun categories(): List<CategoryRecord> =
    categoryMap.values.sortedWith(compareBy<CategoryRecord> { it.sort }.thenBy { it.id })

  override fun childCategories(parentId: String?): List<CategoryRecord> =
    categoryMap.values
      .filter { it.parentId == parentId }
      .sortedWith(compareBy<CategoryRecord> { it.sort }.thenBy { it.id })

  override fun putCategory(category: CategoryRecord) {
    PageRules.validateCategory(category)
    categoryMap[category.id] = category
  }

  override fun deleteCategory(id: String) {
    for ((cid, cat) in categoryMap.entries.toList()) {
      if (cat.parentId == id) categoryMap[cid] = cat.copy(parentId = null)
    }
    for ((pid, p) in pageMap.entries.toList()) {
      if (p.categoryId == id) pageMap[pid] = p.copy(categoryId = null)
    }
    categoryMap.remove(id)
  }

  override fun clear() {
    blockMap.clear()
    pageMap.clear()
    revisions.clear()
    categoryMap.clear()
  }

  override fun revision(pageId: String): Long? = if (pageId in pageMap) revisions[pageId] ?: 1L else null

  override fun markOpened(pageId: String, ms: Long) {
    pageMap[pageId]?.let { pageMap[pageId] = it.copy(openedUtcMs = ms) }
  }

  override fun commit(expectedRevision: Long, page: PageRecord, ops: List<BlockWriteOp>): Long? {
    val current = revision(page.id) ?: return null
    if (current != expectedRevision) return null
    PageRules.validatePage(page)
    val nextBlocks = blockMap[page.id].orEmpty().toMutableList()
    for (op in ops) {
      when (op) {
        is BlockWriteOp.Upsert -> {
          require(op.block.pageId == page.id)
          PageRules.validateBlock(op.block)
          nextBlocks.removeAll { it.id == op.block.id }
          nextBlocks.add(op.block)
        }
        is BlockWriteOp.Delete -> nextBlocks.removeAll { it.id == op.blockId }
      }
    }
    PageRules.validateBlockCount(nextBlocks.size)
    pageMap[page.id] = page
    blockMap[page.id] = nextBlocks
    val nextRev = current + 1L
    revisions[page.id] = nextRev
    return nextRev
  }
}

private class FakeGoalRepo(
  private val goalList: List<GoalRecord> = emptyList(),
  private val stepList: List<GoalStepRecord> = emptyList(),
) : GoalRepository {
  override fun goals() = goalList
  override fun putGoal(record: GoalRecord) = Unit
  override fun deleteGoal(id: String) = Unit
  override fun steps(goalId: String) = stepList.filter { it.goalId == goalId }
  override fun putStep(record: GoalStepRecord) = Unit
  override fun deleteStep(id: String) = Unit
  override fun areas(): List<LifeAreaRecord> = emptyList()
  override fun putArea(record: LifeAreaRecord) = Unit
  override fun deleteArea(id: String) = Unit
  override fun minimums(areaId: String): List<MinimumRecord> = emptyList()
  override fun allMinimums(): List<MinimumRecord> = emptyList()
  override fun putMinimum(record: MinimumRecord) = Unit
  override fun deleteMinimum(id: String) = Unit
  override fun hits(minimumId: String): List<MinimumHitRecord> = emptyList()
  override fun putHit(record: MinimumHitRecord) = Unit
  override fun deleteHit(minimumId: String, day: String) = Unit
  override fun habitDays(minimumId: String): List<HabitDayRecord> = emptyList()
  override fun putHabitDay(record: HabitDayRecord) = Unit
  override fun weekHitCount(minimumId: String, dayInWeek: String) = 0
  override fun reviews(): List<WeeklyReviewRecord> = emptyList()
  override fun putReview(record: WeeklyReviewRecord) = Unit
  override fun deleteReview(weekKey: String) = Unit
  override fun clear() = Unit
}

private class FakeTaskRepo(private val rows: List<TaskRecord>) : TaskRepository {
  override fun all() = rows
  override fun find(id: String) = rows.firstOrNull { it.id == id }
  override fun put(record: TaskRecord) = Unit
  override fun delete(id: String) = Unit
  override fun deleteDoneBefore(cutoffUtcMs: Long) = 0
  override fun clear() = Unit
}

class WorkspacePresenterTest {
  private val tz = 420 // UTC+7
  private var nextMemId = 0
  private var nextGenId = 0
  private val memory = MemoryStore(FakeFileSystem(), "/mem".toPath()) { "m${++nextMemId}" }
  private val diary = DiaryComposer(FakeEvents(emptyList()), FakePlaces(emptyList()), memory, FakeLedger())
  private val repo = FakePageRepository()

  private fun utc(iso: String): Long = requireNotNull(MemoryFormat.parseUtc(iso))

  private fun presenter(
    tasks: TaskRepository? = null,
    events: FakeEvents? = null,
    goals: GoalRepository? = null,
  ) = WorkspacePresenter(
    pages = repo,
    diary = diary,
    tzOffsetMinutes = tz,
    tasks = tasks,
    events = events,
    goals = goals,
    newId = { "gen-${++nextGenId}" },
  )

  @Test fun countsLockedAndExternalAiPages() {
    val now = utc("2026-11-18T09:00:00.000Z")
    repo.putPage(PageRecord("p1", PageKind.NOTE, title = "ในเครื่อง 1", aiExternal = false, createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p2", PageKind.NOTE, title = "ในเครื่อง 2", aiExternal = false, createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p3", PageKind.NOTE, title = "เปิด Claude", aiExternal = true, createdUtcMs = now, updatedUtcMs = now))

    val state = presenter().load(now)
    assertEquals(2, state.lockedPageCount)
    assertEquals(1, state.externalAiPageCount)
  }

  @Test fun recentOrderRespectsOpenedAndUpdatedTimestampsAndFormatsThaiRelativeTime() {
    val now = utc("2026-11-18T10:00:00.000Z") // 17:00 +07:00 Wed 18 Nov
    val today1520 = utc("2026-11-18T08:20:00.000Z") // 15:20 +07:00
    val yesterday = utc("2026-11-17T05:00:00.000Z") // 12:00 +07:00 Tue 17 Nov
    val nov16 = utc("2026-11-16T04:00:00.000Z") // Mon 16 Nov
    val nov15 = utc("2026-11-15T04:00:00.000Z") // Sun 15 Nov

    repo.putPage(PageRecord("p-old-opened", PageKind.NOTE, title = "เปิดวันนี้", createdUtcMs = nov16, updatedUtcMs = nov16, openedUtcMs = now))
    repo.putPage(PageRecord("p-today", PageKind.NOTE, title = "แผนโปรโมชันธันวา", createdUtcMs = today1520, updatedUtcMs = today1520))
    repo.putPage(PageRecord("p-yesterday", PageKind.NOTE, title = "รายการซื้อของสัปดาห์นี้", createdUtcMs = yesterday, updatedUtcMs = yesterday))
    repo.putPage(PageRecord("p-fourth", PageKind.NOTE, title = "", createdUtcMs = nov15, updatedUtcMs = nov15))

    val state = presenter().load(now)
    assertEquals(3, state.recentPages.size)
    assertEquals(listOf("p-old-opened", "p-today", "p-yesterday"), state.recentPages.map { it.id })
    assertEquals("จ 16 พ.ย.", state.recentPages[0].relativeTime)
    assertEquals("แก้ 15:20", state.recentPages[1].relativeTime)
    assertEquals("เมื่อวาน", state.recentPages[2].relativeTime)
  }

  @Test fun recentUsesUntitledPlaceholderWhenTitleBlank() {
    val now = utc("2026-11-18T10:00:00.000Z")
    repo.putPage(PageRecord("p1", PageKind.NOTE, title = "", createdUtcMs = now, updatedUtcMs = now))

    val state = presenter().load(now)
    assertEquals("ไม่มีชื่อ", state.recentPages.single().title)
    assertTrue(state.recentPages.single().isUntitled)
  }

  @Test fun buildsThreeLevelCategoryTreeWithPerCategoryPageCounts() {
    val now = utc("2026-11-18T09:00:00.000Z")
    repo.putCategory(CategoryRecord("c1", name = "งาน", sort = 100.0, createdUtcMs = now))
    repo.putCategory(CategoryRecord("c2", parentId = "c1", name = "ประชุม", sort = 100.0, createdUtcMs = now))
    repo.putCategory(CategoryRecord("c3", parentId = "c2", name = "ลูกค้าหลัก", sort = 100.0, createdUtcMs = now))
    // 4th level should not render below depth 2
    repo.putCategory(CategoryRecord("c4", parentId = "c3", name = "เกินสามชั้น", sort = 100.0, createdUtcMs = now))
    repo.putCategory(CategoryRecord("c-empty", name = "หมวดว่าง", sort = 200.0, createdUtcMs = now))

    repo.putPage(PageRecord("p1", PageKind.NOTE, categoryId = "c1", title = "สรุปงาน", createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p2", PageKind.NOTE, categoryId = "c2", title = "วาระจันทร์", createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p3", PageKind.NOTE, categoryId = "c2", title = "วาระพุธ", aiExternal = true, createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p4", PageKind.NOTE, categoryId = "c3", title = "บันทึกร้านสยาม", createdUtcMs = now, updatedUtcMs = now))

    val state = presenter().load(now)
    assertEquals(2, state.categories.size)

    val level0 = state.categories[0]
    assertEquals("งาน", level0.name)
    assertEquals(0, level0.depth)
    assertEquals(1, level0.pageCount)
    assertFalse(level0.canDelete)

    val level1 = level0.children.single()
    assertEquals("ประชุม", level1.name)
    assertEquals(1, level1.depth)
    assertEquals(2, level1.pageCount)
    assertFalse(level1.canDelete)

    val level2 = level1.children.single()
    assertEquals("ลูกค้าหลัก", level2.name)
    assertEquals(2, level2.depth)
    assertEquals(1, level2.pageCount)
    assertTrue(level2.children.isEmpty())

    val emptyRoot = state.categories[1]
    assertEquals("หมวดว่าง", emptyRoot.name)
    assertEquals(0, emptyRoot.pageCount)
    assertTrue(emptyRoot.canDelete)
  }

  @Test fun groupsUncategorizedPagesSeparately() {
    val now = utc("2026-11-18T09:00:00.000Z")
    repo.putCategory(CategoryRecord("c1", name = "สุขภาพ", sort = 100.0, createdUtcMs = now))
    repo.putPage(PageRecord("p-cat", PageKind.NOTE, categoryId = "c1", title = "ตารางวิ่ง", createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p-none", PageKind.NOTE, categoryId = null, title = "บันทึกทั่วไป", createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p-orphan", PageKind.NOTE, categoryId = "missing", title = "หลุดหมวด", createdUtcMs = now, updatedUtcMs = now))

    val state = presenter().load(now)
    assertEquals(listOf("p-none", "p-orphan"), state.uncategorizedPages.map { it.id }.sorted())
    assertEquals(1, state.categories.single().pageCount)
  }

  @Test fun taskAndJournalPagesStayOutOfTheCategoryTree() {
    val now = utc("2026-11-18T09:00:00.000Z")
    repo.putPage(PageRecord("p-note", PageKind.NOTE, title = "โน้ต", createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p-task", PageKind.TASK, title = "โทรหาร้าน", taskId = "t1", createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p-day", PageKind.JOURNAL, title = "วันนี้", day = "2026-11-18", createdUtcMs = now, updatedUtcMs = now))

    val state = presenter().load(now)
    assertEquals(listOf("p-note"), state.uncategorizedPages.map { it.id })
    assertTrue(state.recentPages.map { it.id }.containsAll(listOf("p-task", "p-day")))
  }

  @Test fun searchesByThaiTitleAndCategoryNameCaseInsensitively() {
    val now = utc("2026-11-18T09:00:00.000Z")
    repo.putCategory(CategoryRecord("c1", name = "งานประจำ", sort = 100.0, createdUtcMs = now))
    repo.putCategory(CategoryRecord("c2", parentId = "c1", name = "ประชุมทีม", sort = 100.0, createdUtcMs = now))
    repo.putCategory(CategoryRecord("c3", name = "สุขภาพ", sort = 200.0, createdUtcMs = now))

    repo.putPage(PageRecord("p1", PageKind.NOTE, categoryId = "c2", title = "ประชุมร้านกาแฟสาขาสยาม", createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p2", PageKind.NOTE, categoryId = "c3", title = "Q4 Health Check", createdUtcMs = now, updatedUtcMs = now))
    repo.putPage(PageRecord("p3", PageKind.NOTE, categoryId = null, title = "ซื้อของเข้าบ้าน", createdUtcMs = now, updatedUtcMs = now))

    val p = presenter()
    val state = p.load(now)

    // Search by Thai title
    assertEquals(listOf("p1"), p.search("กาแฟ", state).map { it.id })
    // Search by direct category name (Thai)
    assertEquals(listOf("p2"), p.search("สุขภาพ", state).map { it.id })
    // Search by parent category name (Thai)
    assertEquals(listOf("p1"), p.search("งานประจำ", state).map { it.id })
    // Case-insensitive English substring
    assertEquals(listOf("p2"), p.search("health", state).map { it.id })
    // Blank query returns empty
    assertTrue(p.search("   ", state).isEmpty())
    // Untitled placeholder is not falsely matched when actual title is empty
    repo.putPage(PageRecord("p4", PageKind.NOTE, categoryId = null, title = "", createdUtcMs = now, updatedUtcMs = now))
    assertTrue(p.search("ไม่มีชื่อ", p.load(now)).isEmpty())
  }

  @Test fun categoryCreateRenameDeleteRulesAndNewPageInCategory() {
    val now = utc("2026-11-18T09:00:00.000Z")
    val p = presenter()

    assertNull(p.createCategory("   ", now))
    val parent = assertNotNull(p.createCategory("  โปรเจกต์  ใหม่ ", now))
    assertEquals("โปรเจกต์ ใหม่", parent.name)
    assertTrue(p.renameCategory(parent.id, "โปรเจกต์หลัก"))
    assertEquals("โปรเจกต์หลัก", repo.category(parent.id)?.name)

    // Cannot delete when a sub-category exists
    val child = CategoryRecord("sub-1", parentId = parent.id, name = "ย่อย", sort = 100.0, createdUtcMs = now)
    repo.putCategory(child)
    assertFalse(p.deleteCategory(parent.id))

    // Empty child can be deleted
    assertTrue(p.deleteCategory(child.id))
    assertNull(repo.category(child.id))

    // Adding a page blocks delete
    val createdPage = p.createPageInCategory(parent.id, now)
    assertEquals(parent.id, createdPage.categoryId)
    assertEquals(1, repo.blocks(createdPage.id).size)
    assertFalse(p.deleteCategory(parent.id))

    // Deleting the page allows category deletion
    repo.deletePage(createdPage.id)
    assertTrue(p.deleteCategory(parent.id))
    assertNull(repo.category(parent.id))
  }

  @Test fun loadsTodayGoalsTasksAndWeekAppointments() {
    val now = utc("2026-11-18T05:00:00.000Z") // Wed 18 Nov 12:00 +07:00
    memory.appendDaily(DailyEventInput("09:00 ถึงออฟฟิศ", Provenance.USER_TYPED, utc("2026-11-18T02:00:00.000Z")))

    val goals = FakeGoalRepo(
      goalList = listOf(
        GoalRecord("g1", GoalKind.WORK, "เปิดสาขาใหม่", "2026-Q4", "2026-10-05", "2027-01-02", now, now, status = GoalStatus.ACTIVE),
        GoalRecord("g2", GoalKind.LIFE, "ออกกำลังกาย", "2026-Q4", "2026-10-05", "2027-01-02", now, now, status = GoalStatus.ACTIVE),
        GoalRecord("g3", GoalKind.WORK, "พักไว้", "2026-Q4", "2026-10-05", "2027-01-02", now, now, status = GoalStatus.PARKED),
      ),
      stepList = listOf(
        GoalStepRecord("s1", "g1", "ดูทำเล", doneUtcMs = now),
        GoalStepRecord("s2", "g1", "เซ็นสัญญา", doneUtcMs = null),
      ),
    )
    val far = now + 10 * 86_400_000L
    val tasks = FakeTaskRepo(
      listOf(
        TaskRecord("t1", "สำคัญไม่ด่วน", far, important = true, createdUtcMs = 0),
        TaskRecord("t2", "ทั่วไป", null, important = false, createdUtcMs = 0),
      ),
    )
    val events = FakeEvents(
      listOf(
        CaptureEvent("a1", utc("2026-11-18T03:00:00.000Z"), CaptureSource.CalendarEntry("ประชุม")),
        CaptureEvent("a2", utc("2026-11-21T03:00:00.000Z"), CaptureSource.CalendarEntry("พบลูกค้า")),
      ),
    )

    val state = presenter(tasks = tasks, events = events, goals = goals).load(now)
    assertEquals("วันนี้ · พุธ 18 พ.ย.", state.todayTitle)
    assertEquals(1, state.todayLineCount)
    assertEquals("เป้าฤดูนี้ · เปิดสาขาใหม่ · ออกกำลังกาย", state.goals?.titlesLine)
    assertEquals("วันที่ 45 จาก 90 · คืบหน้า 1 จาก 2 ขั้น", state.goals?.progressLine)
    assertEquals(2, state.openTaskCount)
    assertEquals(1, state.importantNotUrgentCount)
    assertEquals(2, state.weekAppointmentCount)

    // Without active goals, goals card is hidden
    val noGoalsState = presenter(goals = FakeGoalRepo()).load(now)
    assertNull(noGoalsState.goals)
  }
}
