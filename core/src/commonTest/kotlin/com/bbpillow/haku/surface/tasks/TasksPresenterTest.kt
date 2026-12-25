package com.bbpillow.haku.surface.tasks

import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskMatchOutput
import com.bbpillow.haku.task.TaskNotificationInput
import com.bbpillow.haku.task.TaskProposalRecord
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TasksPresenterTest {
  private val tzOffsetMinutes = 420 // UTC+7
  // 2026-11-05 10:00:00 in UTC+7 (03:00:00 UTC)
  private val fixedNow = requireNotNull(MemoryFormat.parseUtc("2026-11-05T03:00:00.000Z"))
  private var idCounter = 0
  private fun nextId() = "id-${++idCounter}"

  private class InMemoryTaskRepository : TaskRepository {
    private val items = linkedMapOf<String, TaskRecord>()
    private val storedProposals = linkedMapOf<String, TaskProposalRecord>()
    var putCount: Int = 0
      private set

    override fun all(): List<TaskRecord> = items.values.sortedWith(compareBy({ it.createdUtcMs }, { it.id }))
    override fun find(id: String): TaskRecord? = items[id]
    override fun put(record: TaskRecord) {
      putCount++
      items[record.id] = record
    }
    override fun delete(id: String) { items.remove(id) }
    override fun deleteDoneBefore(cutoffUtcMs: Long): Int {
      val toRemove = items.values.filter { it.doneUtcMs != null && it.doneUtcMs < cutoffUtcMs }
      toRemove.forEach { items.remove(it.id) }
      return toRemove.size
    }
    override fun clear() {
      items.clear()
      storedProposals.clear()
    }
    override fun proposals(): List<TaskProposalRecord> =
      storedProposals.values.sortedByDescending { it.createdUtcMs }
    override fun findProposal(id: String): TaskProposalRecord? = storedProposals[id]
    override fun putProposal(record: TaskProposalRecord) {
      val cleanTag = record.tag.trim().uppercase()
      storedProposals.values.removeAll { it.tag.equals(cleanTag, ignoreCase = true) }
      storedProposals[record.id] = record.copy(tag = cleanTag)
    }
    override fun deleteProposal(id: String) { storedProposals.remove(id) }
  }

  private fun createPresenter(repo: TaskRepository, clock: () -> Long = { fixedNow }) =
    TasksPresenter(repo, tzOffsetMinutes, clock, ::nextId)

  @Test fun todaysAppointmentsAheadLeadTheUrgentBoxReadOnly() {
    val hour = 3_600_000L
    val over = CaptureEvent("over", fixedNow - 2 * hour, CaptureSource.CalendarEntry("จบแล้ว"), endUtcMs = fixedNow - hour)
    val later = CaptureEvent("later", fixedNow + 3 * hour, CaptureSource.CalendarEntry(" หมอฟัน "), endUtcMs = fixedNow + 4 * hour)
    val tomorrow = CaptureEvent("tomorrow", fixedNow + 24 * hour, CaptureSource.CalendarEntry("พรุ่งนี้"))
    val repo = InMemoryTaskRepository()
    val presenter = TasksPresenter(repo, tzOffsetMinutes, { fixedNow }, ::nextId, FakeEvents(listOf(over, later, tomorrow)))
    assertTrue(presenter.save(null, TaskDraft("งานเร่ง", TaskRules.dayOf(fixedNow, tzOffsetMinutes), important = false)))

    val rows = presenter.load().quadrants.first { it.quadrant == TaskQuadrant.URGENT }.rows
    assertEquals(listOf("หมอฟัน", "งานเร่ง"), rows.map { it.title })
    assertEquals(listOf(true, false), rows.map { it.fromCalendar })
    assertEquals("วันนี้ 13:00", rows.first().dueText)
    assertTrue(presenter.load().quadrants.filter { it.quadrant != TaskQuadrant.URGENT }.all { it.rows.isEmpty() })

    presenter.toggleDone("later") // not a task: nothing to change
    assertEquals(1, repo.all().size)
    assertNull(presenter.draftOf("later"))
  }

  @Test fun fourBoxesAlwaysPresentInOrderEvenWhenEmpty() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)
    val state = presenter.load()

    assertEquals(4, state.quadrants.size)
    assertEquals(
      listOf(TaskQuadrant.IMPORTANT_URGENT, TaskQuadrant.IMPORTANT, TaskQuadrant.URGENT, TaskQuadrant.SOMEDAY),
      state.quadrants.map { it.quadrant },
    )
    assertEquals(
      listOf("สำคัญและเร่งด่วน", "สำคัญ", "เร่งด่วน", "ปกติ"),
      state.quadrants.map { it.label },
    )
    assertTrue(state.quadrants.all { it.rows.isEmpty() })
  }

  @Test fun orderingInsideBoxOpenByDueThenCreatedThenDoneTodayByDone() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val dueToday = TaskRules.dueOfDay("2026-11-05", tzOffsetMinutes)
    val dueTomorrow = TaskRules.dueOfDay("2026-11-06", tzOffsetMinutes)
    val doneEarlierToday = requireNotNull(MemoryFormat.parseUtc("2026-11-05T01:00:00.000Z"))
    val doneLaterToday = requireNotNull(MemoryFormat.parseUtc("2026-11-05T02:00:00.000Z"))

    // Quadrant: IMPORTANT_URGENT (important = true, urgent = true)
    val taskDueTomorrow = TaskRecord("t1", "Due tomorrow", dueTomorrow, true, createdUtcMs = 100L)
    val taskDueToday1 = TaskRecord("t2", "Due today first created", dueToday, true, createdUtcMs = 200L)
    val taskDueToday2 = TaskRecord("t3", "Due today second created", dueToday, true, createdUtcMs = 300L)
    val taskDoneEarlier = TaskRecord("t4", "Done earlier today", dueToday, true, createdUtcMs = 50L, doneUtcMs = doneEarlierToday)
    val taskDoneLater = TaskRecord("t5", "Done later today", dueToday, true, createdUtcMs = 60L, doneUtcMs = doneLaterToday)

    listOf(taskDueTomorrow, taskDueToday1, taskDueToday2, taskDoneEarlier, taskDoneLater).forEach(repo::put)

    val state = presenter.load()
    val iuQuadrant = state.quadrants.first { it.quadrant == TaskQuadrant.IMPORTANT_URGENT }
    val rowIds = iuQuadrant.rows.map { it.id }

    assertEquals(listOf("t2", "t3", "t1", "t4", "t5"), rowIds)
  }

  @Test fun nullDueTasksAreOrderedLastAmongOpenTasks() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val dueFuture = TaskRules.dueOfDay("2026-11-10", tzOffsetMinutes)
    val withDue = TaskRecord("t1", "With due", dueFuture, false, createdUtcMs = 300L)
    val nullDueFirst = TaskRecord("t2", "No due created first", null, false, createdUtcMs = 100L)
    val nullDueSecond = TaskRecord("t3", "No due created second", null, false, createdUtcMs = 200L)

    listOf(withDue, nullDueFirst, nullDueSecond).forEach(repo::put)

    val state = presenter.load()
    val someday = state.quadrants.first { it.quadrant == TaskQuadrant.SOMEDAY }
    assertEquals(listOf("t1", "t2", "t3"), someday.rows.map { it.id })
  }

  @Test fun taskDoneYesterdayNotListedAndDoneTodayListedAfterOpen() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val dueToday = TaskRules.dueOfDay("2026-11-05", tzOffsetMinutes)
    val doneYesterday = requireNotNull(MemoryFormat.parseUtc("2026-11-04T08:00:00.000Z"))
    val doneToday = requireNotNull(MemoryFormat.parseUtc("2026-11-05T01:00:00.000Z"))

    val openTask = TaskRecord("open", "Open task", dueToday, true, createdUtcMs = 100L)
    val doneTodayTask = TaskRecord("done_today", "Finished today", dueToday, true, createdUtcMs = 200L, doneUtcMs = doneToday)
    val doneYesterdayTask = TaskRecord("done_yesterday", "Finished yesterday", dueToday, true, createdUtcMs = 300L, doneUtcMs = doneYesterday)

    listOf(openTask, doneTodayTask, doneYesterdayTask).forEach(repo::put)

    val state = presenter.load()
    val allLoadedIds = state.quadrants.flatMap { it.rows }.map { it.id }

    assertEquals(listOf("open", "done_today"), allLoadedIds)
    assertFalse(allLoadedIds.contains("done_yesterday"))
  }

  @Test fun dueTextTodayTomorrowDateAndNull() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val dueToday = TaskRules.dueOfDay("2026-11-05", tzOffsetMinutes)
    val dueTomorrow = TaskRules.dueOfDay("2026-11-06", tzOffsetMinutes)
    val dueNov8 = TaskRules.dueOfDay("2026-11-08", tzOffsetMinutes)

    val tToday = TaskRecord("t_today", "Task today", dueToday, false, 100L)
    val tTomorrow = TaskRecord("t_tomorrow", "Task tomorrow", dueTomorrow, false, 200L)
    val tNov8 = TaskRecord("t_nov8", "Task 8 Nov", dueNov8, false, 300L)
    val tNoDue = TaskRecord("t_nodue", "Task no due", null, false, 400L)

    listOf(tToday, tTomorrow, tNov8, tNoDue).forEach(repo::put)

    val rowsById = presenter.load().quadrants.flatMap { it.rows }.associateBy { it.id }

    assertEquals("วันนี้", rowsById["t_today"]?.dueText)
    assertEquals("พรุ่งนี้", rowsById["t_tomorrow"]?.dueText)
    assertEquals("8 พ.ย.", rowsById["t_nov8"]?.dueText)
    assertNull(rowsById["t_nodue"]?.dueText)
  }

  @Test fun overdueOnlyWhenOpen() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val pastDue = fixedNow - 3600_000L
    val futureDue = fixedNow + 3600_000L
    val doneToday = requireNotNull(MemoryFormat.parseUtc("2026-11-05T01:00:00.000Z"))

    val openOverdue = TaskRecord("t1", "Open overdue", pastDue, false, 100L)
    val openNotOverdue = TaskRecord("t2", "Open not overdue", futureDue, false, 200L)
    val openNoDue = TaskRecord("t3", "Open no due", null, false, 300L)
    val doneOverdueTime = TaskRecord("t4", "Done overdue time", pastDue, false, 400L, doneUtcMs = doneToday)

    listOf(openOverdue, openNotOverdue, openNoDue, doneOverdueTime).forEach(repo::put)

    val rowsById = presenter.load().quadrants.flatMap { it.rows }.associateBy { it.id }

    assertTrue(rowsById["t1"]?.isOverdue == true)
    assertFalse(rowsById["t2"]?.isOverdue == true)
    assertFalse(rowsById["t3"]?.isOverdue == true)
    assertFalse(rowsById["t4"]?.isOverdue == true)
  }

  @Test fun saveRejectsBlankTitleAndUnknownIdWithoutStoring() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val blankSaved = presenter.save(null, TaskDraft("   ", "2026-11-05", false))
    assertFalse(blankSaved)

    val unknownSaved = presenter.save("non-existent-id", TaskDraft("Valid title", "2026-11-05", false))
    assertFalse(unknownSaved)

    assertTrue(repo.all().isEmpty())
  }

  @Test fun saveOnExistingTaskKeepsCreatedAndDoneTimes() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val initial = TaskRecord(
      id = "task-keep",
      title = "Initial Title",
      dueUtcMs = null,
      important = false,
      createdUtcMs = 123456L,
      doneUtcMs = 789012L,
    )
    repo.put(initial)

    val saved = presenter.save("task-keep", TaskDraft("New Clean Title", "2026-11-06", true, status = TaskStatus.DONE))
    assertTrue(saved)

    val updated = repo.find("task-keep")
    assertNotNull(updated)
    assertEquals("New Clean Title", updated.title)
    assertEquals(TaskRules.dueOfDay("2026-11-06", tzOffsetMinutes), updated.dueUtcMs)
    assertTrue(updated.important)
    assertEquals(123456L, updated.createdUtcMs)
    assertEquals(789012L, updated.doneUtcMs)
  }

  @Test fun toggleDoneBothWays() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val task = TaskRecord("task-toggle", "Item to toggle", null, false, 100L, doneUtcMs = null)
    repo.put(task)

    presenter.toggleDone("task-toggle")
    assertEquals(fixedNow, repo.find("task-toggle")?.doneUtcMs)

    presenter.toggleDone("task-toggle")
    assertNull(repo.find("task-toggle")?.doneUtcMs)

    presenter.toggleDone("unknown-task-id")
    assertEquals(1, repo.all().size)
  }

  @Test fun delete() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    repo.put(TaskRecord("task-del", "Delete me", null, false, 100L))
    assertNotNull(repo.find("task-del"))

    presenter.delete("task-del")
    assertNull(repo.find("task-del"))
  }

  @Test fun draftOfRoundTrip() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val dueMs = TaskRules.dueOfDay("2026-11-05", tzOffsetMinutes)
    repo.put(TaskRecord("t1", "Buy groceries", dueMs, true, 100L))
    repo.put(TaskRecord("t2", "Call friend", null, false, 200L))

    val draft1 = presenter.draftOf("t1")
    assertNotNull(draft1)
    assertEquals("Buy groceries", draft1.title)
    assertEquals("2026-11-05", draft1.dueDay)
    assertTrue(draft1.important)

    val draft2 = presenter.draftOf("t2")
    assertNotNull(draft2)
    assertEquals("Call friend", draft2.title)
    assertNull(draft2.dueDay)
    assertFalse(draft2.important)

    assertNull(presenter.draftOf("unknown-id"))
  }

  @Test fun flatRowsSortAcrossQuadrantsNullDueLastDoneTodayAtEndAndExcludeYesterdayAndCalendar() {
    val repo = InMemoryTaskRepository()
    val calEvent = CaptureEvent("cal-1", fixedNow + 3_600_000L, CaptureSource.CalendarEntry("หมอฟัน"))
    val presenter = TasksPresenter(repo, tzOffsetMinutes, { fixedNow }, ::nextId, FakeEvents(listOf(calEvent)))

    val dueToday = TaskRules.dueOfDay("2026-11-05", tzOffsetMinutes)
    val dueTomorrow = TaskRules.dueOfDay("2026-11-06", tzOffsetMinutes)
    val dueLater = TaskRules.dueOfDay("2026-11-10", tzOffsetMinutes)
    val doneYesterday = requireNotNull(MemoryFormat.parseUtc("2026-11-04T08:00:00.000Z"))
    val doneEarlierToday = requireNotNull(MemoryFormat.parseUtc("2026-11-05T01:00:00.000Z"))
    val doneLaterToday = requireNotNull(MemoryFormat.parseUtc("2026-11-05T02:00:00.000Z"))

    listOf(
      TaskRecord("someday-nodue-2", "Someday 2", null, false, createdUtcMs = 200L),
      TaskRecord("important-nodue-1", "Important 1", null, true, createdUtcMs = 100L),
      TaskRecord("important-later", "Important later", dueLater, true, createdUtcMs = 50L),
      TaskRecord("urgent-tomorrow", "Urgent tomorrow", dueTomorrow, false, createdUtcMs = 60L),
      TaskRecord("iu-overdue", "Overdue IU", fixedNow - 1000L, true, createdUtcMs = 70L),
      TaskRecord("done-later", "Done later", dueToday, false, createdUtcMs = 10L, doneUtcMs = doneLaterToday),
      TaskRecord("done-earlier", "Done earlier", dueToday, true, createdUtcMs = 20L, doneUtcMs = doneEarlierToday),
      TaskRecord("done-yesterday", "Done yesterday", dueToday, true, createdUtcMs = 5L, doneUtcMs = doneYesterday),
    ).forEach(repo::put)

    val state = presenter.load()
    assertEquals(
      listOf(
        "iu-overdue",
        "urgent-tomorrow",
        "important-later",
        "important-nodue-1",
        "someday-nodue-2",
        "done-earlier",
        "done-later",
      ),
      state.flatRows.map { it.id },
    )
    assertFalse(state.flatRows.any { it.id == "cal-1" || it.id == "done-yesterday" })

    val byId = state.flatRows.associateBy { it.id }
    assertEquals(TaskQuadrant.IMPORTANT_URGENT, byId["iu-overdue"]?.quadrant)
    assertTrue(byId["iu-overdue"]?.isOverdue == true)
    assertEquals("วันนี้", byId["iu-overdue"]?.dueText)
    assertEquals(TaskQuadrant.URGENT, byId["urgent-tomorrow"]?.quadrant)
    assertEquals("พรุ่งนี้", byId["urgent-tomorrow"]?.dueText)
    assertEquals(TaskQuadrant.IMPORTANT, byId["important-later"]?.quadrant)
    assertEquals("10 พ.ย.", byId["important-later"]?.dueText)
    assertNull(byId["important-nodue-1"]?.dueText)
    assertEquals(TaskQuadrant.SOMEDAY, byId["someday-nodue-2"]?.quadrant)
    assertTrue(byId["done-earlier"]?.isDone == true)
  }

  @Test fun statusAndDoneConsistencyAcrossSaveAndToggleDone() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    // Saving a new task with status = DONE sets doneUtcMs = clock()
    val createdDone = presenter.saveAndGet(
      null,
      TaskDraft("Finished on create", null, false, status = TaskStatus.DONE),
    )
    assertNotNull(createdDone)
    assertEquals(TaskStatus.DONE, createdDone.status)
    assertEquals(fixedNow, createdDone.doneUtcMs)

    // Picking each open status clears doneUtcMs = null
    for (openStatus in listOf(TaskStatus.NOT_STARTED, TaskStatus.IN_PROGRESS, TaskStatus.WAITING_REPLY, TaskStatus.ACCEPTED)) {
      assertTrue(
        presenter.save(
          createdDone.id,
          TaskDraft("Reopened", null, false, status = openStatus),
        ),
      )
      val reopened = repo.find(createdDone.id)!!
      assertEquals(openStatus, reopened.status)
      assertNull(reopened.doneUtcMs)

      // Mark done again before testing next open status
      assertTrue(
        presenter.save(
          createdDone.id,
          TaskDraft("Done again", null, false, status = TaskStatus.DONE),
        ),
      )
      assertEquals(TaskStatus.DONE, repo.find(createdDone.id)?.status)
      assertEquals(fixedNow, repo.find(createdDone.id)?.doneUtcMs)
    }

    // toggleDone on WAITING_REPLY / IN_PROGRESS sets DONE + clock(), toggling again sets NOT_STARTED + null
    val waiting = presenter.saveAndGet(
      null,
      TaskDraft("Waiting task", null, false, status = TaskStatus.WAITING_REPLY, assigneeName = "น้องซี"),
    )!!
    presenter.toggleDone(waiting.id)
    assertEquals(TaskStatus.DONE, repo.find(waiting.id)?.status)
    assertEquals(fixedNow, repo.find(waiting.id)?.doneUtcMs)

    presenter.toggleDone(waiting.id)
    assertEquals(TaskStatus.NOT_STARTED, repo.find(waiting.id)?.status)
    assertNull(repo.find(waiting.id)?.doneUtcMs)
  }

  @Test fun recordSentNotificationMatchingClearReplyAndFollowBoard() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val sent = presenter.recordSent(
      id = null,
      draft = TaskDraft(
        title = "ส่งใบเสนอราคา",
        dueDay = "2026-11-06", // tomorrow -> triggers reminderBanner
        important = true,
        assigneeName = "น้องซี",
        assigneePhone = "081-234-5678",
      ),
      channel = "SMS/RCS",
      appPackage = "messages",
    )
    assertNotNull(sent)
    assertEquals(TaskStatus.WAITING_REPLY, sent.status)
    assertNull(sent.doneUtcMs)
    assertEquals("SMS/RCS", sent.sentChannel)
    assertEquals("messages", sent.sentAppPackage)
    assertEquals(fixedNow, sent.sentUtcMs)
    assertNotNull(sent.code)

    // Follow board shows waiting card and reminder banner
    val initialBoard = presenter.loadFollowBoard()
    assertEquals(1, initialBoard.waiting.size)
    assertEquals("SMS/RCS", initialBoard.waiting.single().channel)
    assertNotNull(initialBoard.reminderBanner)

    // Notification reply transitions task to ACCEPTED and stores reply
    val replyOut = presenter.onNotification(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "คุณน้องซี",
        body = "รับทราบค่ะ เดี๋ยวส่งพรุ่งนี้",
        postedUtcMs = fixedNow + 60_000L,
      ),
    )
    assertIs<TaskMatchOutput.ReplyMatched>(replyOut)
    val acceptedTask = repo.find(sent.id)!!
    assertEquals(TaskStatus.ACCEPTED, acceptedTask.status)
    assertEquals("รับทราบค่ะ เดี๋ยวส่งพรุ่งนี้", acceptedTask.replyText)
    assertEquals("Google Messages", acceptedTask.replyApp)

    val afterReplyBoard = presenter.loadFollowBoard()
    assertTrue(afterReplyBoard.waiting.isEmpty())
    assertEquals(1, afterReplyBoard.accepted.size)
    assertEquals("Google Messages", afterReplyBoard.accepted.single().channel)
    assertEquals("รับทราบค่ะ เดี๋ยวส่งพรุ่งนี้", afterReplyBoard.accepted.single().replyQuote)
    assertNull(afterReplyBoard.reminderBanner)

    // PDPA clearReply removes stored reply text/time/app
    assertTrue(presenter.clearReply(sent.id))
    val cleared = repo.find(sent.id)!!
    assertNull(cleared.replyText)
    assertNull(cleared.replyUtcMs)
    assertNull(cleared.replyApp)

    // SMS #tag proposal -> accept and dismiss
    val propOut = presenter.onNotification(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "พี่เอก",
        body = "ฝากเช็กสต็อกเมล็ดกาแฟด้วยครับ #กาแฟ",
        postedUtcMs = fixedNow + 120_000L,
      ),
    )
    assertIs<TaskMatchOutput.NewTaskProposal>(propOut)
    val boardWithProposal = presenter.loadFollowBoard()
    assertEquals(1, boardWithProposal.proposals.size)
    val acceptedProposalTask = presenter.acceptProposal(boardWithProposal.proposals.single().id)
    assertNotNull(acceptedProposalTask)
    assertEquals("ฝากเช็กสต็อกเมล็ดกาแฟด้วยครับ", acceptedProposalTask.title)
    assertTrue(presenter.loadFollowBoard().proposals.isEmpty())

    // Manual markReplied
    val manualTask = presenter.saveAndGet(
      null,
      TaskDraft("ตามงานอีกชิ้น", null, false, status = TaskStatus.WAITING_REPLY, assigneeName = "บี"),
    )!!
    assertTrue(presenter.markReplied(manualTask.id))
    assertEquals(TaskStatus.ACCEPTED, repo.find(manualTask.id)?.status)
    assertEquals(fixedNow, repo.find(manualTask.id)?.replyUtcMs)
  }

  @Test fun allTableRowsIncludesAllDoneTasksSortedByDoneDescending() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val doneOld = TaskRecord("d1", "Done old", null, false, 10L, doneUtcMs = fixedNow - 2 * 86_400_000L)
    val doneNew = TaskRecord("d2", "Done new", null, false, 20L, doneUtcMs = fixedNow - 1_000L)
    val open = TaskRecord("o1", "Open", null, true, 30L)
    listOf(doneOld, doneNew, open).forEach(repo::put)

    val state = presenter.load()
    assertEquals(2, state.hiddenDoneCount)
    assertEquals(listOf("o1", "d2", "d1"), state.allTableRows.map { it.id })
  }

  @Test fun saveAndGetReminderFlagsResetOnlyWhenChanged() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)
    val dueNov6 = TaskRules.dueOfDay("2026-11-06", tzOffsetMinutes)
    val customRem = fixedNow + 3_600_000L
    repo.put(
      TaskRecord(
        id = "r1",
        title = "Original",
        dueUtcMs = dueNov6,
        important = false,
        createdUtcMs = 100L,
        reminderUtcMs = customRem,
        remindedBeforeDay = "2026-11-05",
        remindedDueDay = "2026-11-06",
        remindedCustomUtcMs = customRem,
      ),
    )

    // Unchanged dueDay & reminderUtcMs -> preserve reminded flags
    val unchanged = presenter.saveAndGet(
      "r1",
      TaskDraft("Updated title", "2026-11-06", true, reminderUtcMs = customRem),
    )!!
    assertEquals("2026-11-05", unchanged.remindedBeforeDay)
    assertEquals("2026-11-06", unchanged.remindedDueDay)
    assertEquals(customRem, unchanged.remindedCustomUtcMs)

    // Changed dueDay & reminderUtcMs -> reset reminded flags
    val changed = presenter.saveAndGet(
      "r1",
      TaskDraft("Rescheduled", "2026-11-08", true, reminderUtcMs = customRem + 7_200_000L),
    )!!
    assertNull(changed.remindedBeforeDay)
    assertNull(changed.remindedDueDay)
    assertNull(changed.remindedCustomUtcMs)
  }

  @Test fun saveAndGetClearsSentAndReplyOnUndelegateOrReassignAndRecordSentSinglePut() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val beforePuts = repo.putCount
    val sent = presenter.recordSent(
      id = null,
      draft = TaskDraft("ส่งแบบ", "2026-11-06", false, assigneeName = "น้องซี", assigneePhone = "0812345678"),
      channel = "SMS/RCS",
      appPackage = "messages",
    )!!
    assertEquals(beforePuts + 1, repo.putCount, "recordSent must perform a single put")

    // Receive reply, then re-send -> single put and clears old reply fields
    presenter.onNotification(
      TaskNotificationInput("com.google.android.apps.messaging", "Google Messages", "น้องซี", "ได้ค่ะ", fixedNow + 1_000L),
    )
    assertNotNull(repo.find(sent.id)?.replyText)

    val putsBeforeResend = repo.putCount
    val resent = presenter.recordSent(
      id = sent.id,
      draft = presenter.draftOf(sent.id)!!,
      channel = "SMS/RCS",
      appPackage = "messages",
    )!!
    assertEquals(putsBeforeResend + 1, repo.putCount, "re-send must perform a single put")
    assertNull(resent.replyText)
    assertNull(resent.replyUtcMs)
    assertNull(resent.replyApp)

    // Receive reply again, then reassign to another person -> clears sent*/reply* and generates fresh code
    presenter.onNotification(
      TaskNotificationInput("com.google.android.apps.messaging", "Google Messages", "น้องซี", "โอเค", fixedNow + 2_000L),
    )
    val oldCode = repo.find(sent.id)!!.code
    val reassigned = presenter.saveAndGet(
      sent.id,
      presenter.draftOf(sent.id)!!.copy(assigneeName = "พี่เอก", assigneePhone = null),
    )!!
    assertNull(reassigned.sentChannel)
    assertNull(reassigned.sentAppPackage)
    assertNull(reassigned.sentUtcMs)
    assertNull(reassigned.replyText)
    assertNull(reassigned.replyUtcMs)
    assertNull(reassigned.replyApp)
    assertNotNull(reassigned.code)
    assertTrue(reassigned.code != oldCode)

    // Switch back to self ("ฉัน") -> clears sent*/reply*/code and resets WAITING_REPLY/ACCEPTED to NOT_STARTED
    presenter.recordSent(reassigned.id, presenter.draftOf(reassigned.id)!!, "LINE", "share")
    val backToSelf = presenter.saveAndGet(
      reassigned.id,
      presenter.draftOf(reassigned.id)!!.copy(assigneeName = "ฉัน", assigneePhone = null, code = null),
    )!!
    assertNull(backToSelf.assigneeName)
    assertNull(backToSelf.sentChannel)
    assertNull(backToSelf.sentAppPackage)
    assertNull(backToSelf.sentUtcMs)
    assertNull(backToSelf.replyText)
    assertNull(backToSelf.code)
    assertEquals(TaskStatus.NOT_STARTED, backToSelf.status)
  }

  @Test fun followBoardOverdueDonePhoneOnlyAndMultiReminderBanner() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val overdueSelf = TaskRecord("ov-self", "งานตัวเองเลยกำหนด", fixedNow - 10_000L, false, 10L)
    val doneTask = TaskRecord("done-1", "งานเสร็จแล้ว", null, false, 20L, doneUtcMs = fixedNow - 5_000L)
    val waitingPhoneOnly = TaskRecord(
      id = "w-phone",
      title = "ตามของกับร้าน",
      dueUtcMs = TaskRules.dueOfDay("2026-11-05", tzOffsetMinutes),
      important = false,
      createdUtcMs = 30L,
      status = TaskStatus.WAITING_REPLY,
      assigneeName = null,
      assigneePhone = "0812345678",
      code = "P2Q3",
      sentChannel = "SMS/RCS",
      sentAppPackage = "messages",
      sentUtcMs = fixedNow - 1_000L,
    )
    val waitingNamed = TaskRecord(
      id = "w-named",
      title = "ส่งเอกสาร",
      dueUtcMs = TaskRules.dueOfDay("2026-11-06", tzOffsetMinutes),
      important = true,
      createdUtcMs = 40L,
      status = TaskStatus.WAITING_REPLY,
      assigneeName = "น้องซี",
      code = "H7K2",
      sentChannel = "LINE",
      sentAppPackage = "share",
      sentUtcMs = fixedNow - 1_000L,
    )
    listOf(overdueSelf, doneTask, waitingPhoneOnly, waitingNamed).forEach(repo::put)

    val board = presenter.loadFollowBoard()
    assertEquals(1, board.overdue.size)
    assertEquals("ov-self", board.overdue.single().id)
    assertEquals("", board.overdue.single().followUpBody)
    assertEquals(1, board.doneCount)
    assertEquals(listOf("done-1"), board.doneTasks.map { it.id })
    assertEquals(listOf("w-phone", "w-named"), board.waiting.map { it.id })
    assertEquals("0812345678", board.waiting.first().assigneeName)
    assertEquals("พรุ่งนี้ครบกำหนด 2 งาน · Haku จะเตือนคุณ 09:00 และเตือนอีกครั้งวันครบกำหนด", board.reminderBanner)
  }

  @Test fun acceptProposalStoresCodePreventingDuplicateProposalAndDismissRemovesIt() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    // Valid 4-char code tag -> preserved on created task
    val sms1 = TaskNotificationInput("com.google.android.apps.messaging", "Google Messages", "พี่เอก", "ฝากส่งเอกสาร #M9P4", fixedNow)
    assertIs<TaskMatchOutput.NewTaskProposal>(presenter.onNotification(sms1))
    val propId1 = presenter.loadFollowBoard().proposals.single().id
    val task1 = presenter.acceptProposal(propId1)
    assertNotNull(task1)
    assertEquals("M9P4", task1.code)
    assertTrue(presenter.loadFollowBoard().proposals.isEmpty())

    // Subsequent SMS with #M9P4 does not spawn a duplicate proposal (matches existing code)
    val repeat = presenter.onNotification(sms1.copy(postedUtcMs = fixedNow + 60_000L))
    assertFalse(repeat is TaskMatchOutput.NewTaskProposal)
    assertTrue(presenter.loadFollowBoard().proposals.isEmpty())

    // Non-code Thai tag -> generates valid 4-char code; dismissProposal removes another proposal
    val sms2 = TaskNotificationInput("com.google.android.apps.messaging", "Google Messages", "พี่เอก", "ซื้อเมล็ดกาแฟ #กาแฟ", fixedNow + 120_000L)
    assertIs<TaskMatchOutput.NewTaskProposal>(presenter.onNotification(sms2))
    val propId2 = presenter.loadFollowBoard().proposals.single().id
    val task2 = presenter.acceptProposal(propId2)
    assertNotNull(task2)
    assertTrue(TaskRules.isValidCode(task2.code))

    val sms3 = TaskNotificationInput("com.google.android.apps.messaging", "Google Messages", "พี่เอก", "ตรวจสต็อก #สต็อก", fixedNow + 180_000L)
    assertIs<TaskMatchOutput.NewTaskProposal>(presenter.onNotification(sms3))
    val propId3 = presenter.loadFollowBoard().proposals.single().id
    presenter.dismissProposal(propId3)
    assertTrue(presenter.loadFollowBoard().proposals.isEmpty())
  }

  @Test fun draftOfRoundTripsAllFields() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)
    val dueAt1430 = TaskRules.dueOfDayAndMinute("2026-11-06", 14 * 60 + 30, tzOffsetMinutes)
    val reminderAt = fixedNow + 3_600_000L
    repo.put(
      TaskRecord(
        id = "full-1",
        title = "งานครบฟิลด์",
        dueUtcMs = dueAt1430,
        important = true,
        createdUtcMs = fixedNow - 10_000L,
        doneUtcMs = null,
        status = TaskStatus.ACCEPTED,
        hasDueTime = true,
        reminderUtcMs = reminderAt,
        assigneeName = "น้องซี",
        assigneePhone = "+66812345678",
        code = "H7K2",
        sentChannel = "SMS/RCS",
        sentAppPackage = "messages",
        sentUtcMs = fixedNow - 5_000L,
        replyText = "รับทราบค่ะ",
        replyUtcMs = fixedNow - 2_000L,
        replyApp = "Google Messages",
      ),
    )

    val draft = presenter.draftOf("full-1")
    assertNotNull(draft)
    assertEquals("งานครบฟิลด์", draft.title)
    assertEquals("2026-11-06", draft.dueDay)
    assertTrue(draft.important)
    assertEquals(TaskStatus.ACCEPTED, draft.status)
    assertFalse(draft.isDone)
    assertEquals(14 * 60 + 30, draft.dueMinuteOfDay)
    assertEquals(reminderAt, draft.reminderUtcMs)
    assertEquals("น้องซี", draft.assigneeName)
    assertEquals("+66812345678", draft.assigneePhone)
    assertEquals("H7K2", draft.code)
    assertEquals("SMS/RCS", draft.sentChannel)
    assertEquals(fixedNow - 5_000L, draft.sentUtcMs)
    assertEquals("รับทราบค่ะ", draft.replyText)
    assertEquals(fixedNow - 2_000L, draft.replyUtcMs)
    assertEquals("Google Messages", draft.replyApp)
  }

  @Test fun rejectReplyClearsReplyAndRevertsToWaitingReplyAndLoadFollowBoardFormatsDetails() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    // fixedNow is 2026-11-05 10:00 UTC+7
    val sent = presenter.recordSent(
      id = null,
      draft = TaskDraft(
        title = "ทำสื่อโปรโมต",
        dueDay = "2026-11-06",
        important = true,
        dueMinuteOfDay = 17 * 60,
        assigneeName = "บี",
        code = "H7K2",
      ),
      channel = "LINE",
      appPackage = "share",
    )!!

    val replyAt = fixedNow + 15 * 60_000L // 10:15
    presenter.onNotification(
      TaskNotificationInput(
        packageName = "jp.naver.line.android",
        appName = "LINE",
        sender = "บี",
        body = "ได้เลย เดี๋ยวส่งให้",
        postedUtcMs = replyAt,
      ),
    )

    val boardWithReply = presenter.loadFollowBoard()
    val acceptedCard = boardWithReply.accepted.single()
    assertEquals("10:15 “ได้เลย เดี๋ยวส่งให้” · แตะเพื่อดู", acceptedCard.statusLine)
    assertEquals("จากแจ้งเตือน LINE · 10:15", acceptedCard.replyHeaderText)
    assertEquals(
      listOf(
        "สั่งงาน 5 พ.ย. ทาง LINE",
        "บีตอบ 5 พ.ย.",
      ),
      acceptedCard.historyLines,
    )
    assertEquals(
      "คุณบีครับ ขออนุญาตตามงานทำสื่อโปรโมต ส่งภายใน ศ 6 พ.ย. 17:00 นะครับ ถ้าติดอะไรบอกได้เลย #H7K2",
      acceptedCard.followUpBody,
    )

    // Reject reply ("ไม่ใช่") -> reverts status to WAITING_REPLY and clears reply fields
    assertTrue(presenter.rejectReply(sent.id))
    assertFalse(presenter.rejectReply("missing-id"))
    val reverted = repo.find(sent.id)!!
    assertEquals(TaskStatus.WAITING_REPLY, reverted.status)
    assertNull(reverted.doneUtcMs)
    assertNull(reverted.replyText)
    assertNull(reverted.replyUtcMs)
    assertNull(reverted.replyApp)

    // Waiting card & overdue card statusLine formatting
    repo.put(
      TaskRecord(
        id = "ov-2days",
        title = "งานเลยกำหนด 2 วัน",
        dueUtcMs = TaskRules.dueOfDay("2026-11-03", tzOffsetMinutes),
        important = false,
        createdUtcMs = fixedNow - 5 * 86_400_000L,
      ),
    )
    repo.put(
      TaskRecord(
        id = "wait-yesterday",
        title = "งานรอตอบเมื่อวาน",
        dueUtcMs = TaskRules.dueOfDay("2026-11-05", tzOffsetMinutes),
        important = false,
        createdUtcMs = fixedNow - 2 * 86_400_000L,
        status = TaskStatus.WAITING_REPLY,
        assigneeName = "น้องซี",
        code = "C2D3",
        sentChannel = "SMS/RCS",
        sentAppPackage = "messages",
        sentUtcMs = fixedNow - 86_400_000L, // 2026-11-04 10:00
      ),
    )

    val boardAfter = presenter.loadFollowBoard()
    val waitTodayCard = boardAfter.waiting.first { it.id == sent.id }
    val waitYesterdayCard = boardAfter.waiting.first { it.id == "wait-yesterday" }
    val overdueCard = boardAfter.overdue.single()
    assertEquals("ส่ง 10:00 · ยังไม่ตอบ", waitTodayCard.statusLine)
    assertEquals(
      listOf(
        "สั่งงาน 5 พ.ย. ทาง LINE",
        "เตือนครั้งถัดไป พฤ 5 พ.ย." // 09:00 today passed 1h ago: still due now,
      ),
      waitTodayCard.historyLines,
    )
    assertEquals("ส่งเมื่อวาน 10:00 · ยังไม่ตอบ", waitYesterdayCard.statusLine)
    assertEquals("เลยมา 2 วัน", overdueCard.statusLine)
    assertEquals("พรุ่งนี้ครบกำหนด 2 งาน · Haku จะเตือนคุณ 09:00 และเตือนอีกครั้งวันครบกำหนด", boardAfter.reminderBanner)
  }

  @Test fun applyReplyProposalAcceptAllAndSelectiveAndDraftOfProposedDueDay() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val dueNov20At1700 = TaskRules.dueOfDayAndMinute("2026-11-20", 17 * 60, tzOffsetMinutes)
    val anchorReply = TaskRules.dueOfDayAndMinute("2026-11-19", 10 * 60, tzOffsetMinutes)
    repo.put(
      TaskRecord(
        id = "p-all",
        title = "ทำสื่อโปรโมต",
        dueUtcMs = dueNov20At1700,
        important = true,
        createdUtcMs = anchorReply - 3_600_000L,
        status = TaskStatus.WAITING_REPLY,
        hasDueTime = true,
        assigneeName = "บี",
        code = "H7K2",
        replyText = "ได้ครับ แต่ขอเป็นจันทร์ 23 ได้ไหมครับ งานเดิมเต็มถึงพุธ",
        replyUtcMs = anchorReply,
        replyApp = "LINE",
      ),
    )

    val draft = presenter.draftOf("p-all")!!
    assertEquals("2026-11-23", draft.proposedDueDay)
    assertEquals("19 พ.ย.", draft.nextReminderDayText)

    // Pre-mark reminders to verify applyReplyProposal clears them when due date changes
    repo.put(repo.find("p-all")!!.copy(remindedBeforeDay = "2026-11-19", remindedDueDay = "2026-11-20"))

    // "รับทั้งหมด": status -> ACCEPTED AND due date -> 2026-11-23 preserving 17:00
    assertTrue(presenter.applyReplyProposal("p-all", applyStatus = true, newDueDay = "2026-11-23"))
    val allApplied = repo.find("p-all")!!
    val allDue = allApplied.dueUtcMs!!
    assertEquals(TaskStatus.ACCEPTED, allApplied.status)
    assertEquals("2026-11-23", TaskRules.dayOf(allDue, tzOffsetMinutes))
    assertEquals(17 * 60, TaskRules.minuteOfDay(allDue, tzOffsetMinutes))
    assertNull(allApplied.remindedBeforeDay)
    assertNull(allApplied.remindedDueDay)

    // "เลือกรับ": due date only (keeps WAITING_REPLY), then status only (keeps due date)
    repo.put(
      allApplied.copy(
        id = "p-sel",
        status = TaskStatus.WAITING_REPLY,
        dueUtcMs = dueNov20At1700,
      ),
    )
    assertTrue(presenter.applyReplyProposal("p-sel", applyStatus = false, newDueDay = "2026-11-23"))
    val dueOnly = repo.find("p-sel")!!
    val selDue = dueOnly.dueUtcMs!!
    assertEquals(TaskStatus.WAITING_REPLY, dueOnly.status)
    assertEquals("2026-11-23", TaskRules.dayOf(selDue, tzOffsetMinutes))
    assertEquals(17 * 60, TaskRules.minuteOfDay(selDue, tzOffsetMinutes))

    assertTrue(presenter.applyReplyProposal("p-sel", applyStatus = true, newDueDay = null))
    val statusOnly = repo.find("p-sel")!!
    assertEquals(TaskStatus.ACCEPTED, statusOnly.status)
    assertEquals("2026-11-23", TaskRules.dayOf(statusOnly.dueUtcMs!!, tzOffsetMinutes))
    assertFalse(presenter.applyReplyProposal("missing"))
  }

  private fun smsReply(sender: String, body: String, at: Long) = TaskNotificationInput(
    packageName = "com.google.android.apps.messaging",
    appName = "Google Messages",
    sender = sender,
    body = body,
    postedUtcMs = at,
  )

  @Test fun replyWithoutDateCanBeRejectedAndRemindersAreEligibleAgain() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)
    val sent = presenter.recordSent(
      null,
      TaskDraft("ส่งงาน", "2026-11-06", false, assigneeName = "บี", code = "H7K2"),
      channel = "SMS",
      appPackage = "messages",
    )!!
    presenter.onNotification(smsReply("บี", "รับทราบค่ะ", fixedNow + 60_000L))
    val replied = repo.find(sent.id)!!
    assertEquals(TaskStatus.ACCEPTED, replied.status)
    assertNull(presenter.draftOf(sent.id)!!.proposedDueDay)
    assertTrue(TaskRules.dueReminders(listOf(replied), fixedNow + 86_400_000L, tzOffsetMinutes).isEmpty())

    assertTrue(presenter.rejectReply(sent.id))
    val rejected = repo.find(sent.id)!!
    assertEquals(TaskStatus.WAITING_REPLY, rejected.status)
    assertNull(rejected.replyText)
    val nineAm = TaskRules.dueOfDayAndMinute("2026-11-05", 9 * 60, tzOffsetMinutes) + 86_400_000L
    assertTrue(TaskRules.dueReminders(listOf(rejected), nineAm, tzOffsetMinutes).isNotEmpty())
  }

  @Test fun secondMessageFromSameSenderKeepsTheStoredReply() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)
    val sent = presenter.recordSent(
      null,
      TaskDraft("ส่งงาน", null, false, assigneeName = "บี", code = "H7K2"),
      channel = "SMS",
      appPackage = "messages",
    )!!
    presenter.onNotification(smsReply("บี", "ได้ค่ะ", fixedNow + 1_000L))
    val second = presenter.onNotification(smsReply("บี", "ขอบคุณนะ", fixedNow + 2_000L))
    assertIs<TaskMatchOutput.Ignored>(second)
    assertEquals("ได้ค่ะ", repo.find(sent.id)!!.replyText)
  }

  @Test fun collidingDraftCodeIsReplacedAndTheStoredCodeIsInTheBody() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)
    presenter.recordSent(null, TaskDraft("งานแรก", null, false, assigneeName = "เอ", code = "AB23"), "SMS", "messages")

    val draft = TaskDraft("งานสอง", null, false, assigneeName = "บี", code = "AB23")
    val saved = presenter.recordSent(null, draft, "SMS", "messages")!!
    assertTrue(saved.code != "AB23" && TaskRules.isValidCode(saved.code))
    val body = TaskRules.withStoredCode("รบกวนงานสอง #AB23", draft.code, saved.code)
    assertEquals("รบกวนงานสอง #${saved.code}", body)

    val viaSave = presenter.saveAndGet(null, draft.copy(title = "งานสาม"))!!
    assertTrue(viaSave.code != "AB23")
  }

  @Test fun followBoardOverdueDelegatedWaitingReplySetsIsWaitingReplyFlag() {
    val repo = InMemoryTaskRepository()
    val presenter = createPresenter(repo)

    val overdueWaiting = TaskRecord(
      id = "ov-wait",
      title = "ส่งเอกสารด่วน",
      dueUtcMs = fixedNow - 2 * 86_400_000L,
      important = true,
      createdUtcMs = fixedNow - 4 * 86_400_000L,
      status = TaskStatus.WAITING_REPLY,
      assigneeName = "น้องซี",
      code = "H7K2",
      sentChannel = "LINE",
      sentUtcMs = fixedNow - 3 * 86_400_000L,
    )
    val overdueAccepted = TaskRecord(
      id = "ov-acc",
      title = "ส่งแบบ",
      dueUtcMs = fixedNow - 86_400_000L,
      important = false,
      createdUtcMs = fixedNow - 3 * 86_400_000L,
      status = TaskStatus.ACCEPTED,
      assigneeName = "บี",
      code = "B2C3",
      sentChannel = "SMS",
      sentUtcMs = fixedNow - 2 * 86_400_000L,
      replyText = "รับทราบ",
      replyUtcMs = fixedNow - 86_400_000L,
    )
    val overdueSelf = TaskRecord(
      id = "ov-self",
      title = "งานตัวเอง",
      dueUtcMs = fixedNow - 86_400_000L,
      important = false,
      createdUtcMs = fixedNow - 2 * 86_400_000L,
    )
    listOf(overdueWaiting, overdueAccepted, overdueSelf).forEach(repo::put)

    val board = presenter.loadFollowBoard()
    val byId = board.overdue.associateBy { it.id }
    assertEquals(3, byId.size)
    assertFalse(byId.getValue("ov-wait").statusLine.startsWith("รอตอบ"))
    assertTrue(byId.getValue("ov-wait").isWaitingReply)
    assertFalse(byId.getValue("ov-acc").isWaitingReply)
    assertFalse(byId.getValue("ov-self").isWaitingReply)
  }
}
