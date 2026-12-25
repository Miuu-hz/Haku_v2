package com.bbpillow.haku.surface.tasks

import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.appointmentTitle
import com.bbpillow.haku.capture.appointmentsOfDay
import com.bbpillow.haku.job.AiJobRecord
import com.bbpillow.haku.job.AiJobRepository
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskMatchOutput
import com.bbpillow.haku.task.TaskMessageMatcher
import com.bbpillow.haku.task.TaskNotificationInput
import com.bbpillow.haku.task.TaskProposalRecord
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.task.normalized

/**
 * One row in a box. [dueText] is Thai: "วันนี้", "พรุ่งนี้", "6 พ.ย."; null = no due day.
 * [fromCalendar] = today's appointment: read-only here, it is changed in the calendar.
 */
data class TaskRowUi(
  val id: String,
  val title: String,
  val dueText: String?,
  val isOverdue: Boolean,
  val isDone: Boolean,
  val fromCalendar: Boolean = false,
  /** See [FlatTaskRow.aiRunning]. */
  val aiRunning: Boolean? = null,
)

data class TaskQuadrantUi(val quadrant: TaskQuadrant, val label: String, val rows: List<TaskRowUi>)

/** Flat task row used by the Tasks table view, Home top tasks, and Follow overdue/done lists. */
data class FlatTaskRow(
  val id: String,
  val title: String,
  val dueText: String?,
  val isOverdue: Boolean,
  val isDone: Boolean,
  val quadrant: TaskQuadrant,
  val status: TaskStatus = if (isDone) TaskStatus.DONE else TaskStatus.NOT_STARTED,
  val assigneeText: String = "ฉัน",
  val assigneeInitial: String = "ฉ",
  val isMine: Boolean = true,
  val important: Boolean = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.IMPORTANT,
  val isUrgent: Boolean = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.URGENT,
  val code: String? = null,
  /** Delegated but never sent: the table shows "ร่าง" instead of the status. */
  val isDraft: Boolean = false,
  /** Null = not booked for an AI; else whether the AI is working on it now. */
  val aiRunning: Boolean? = null,
)

/** Always the four boxes, in [TaskQuadrant] order, even when empty. */
data class TasksUiState(
  val quadrants: List<TaskQuadrantUi>,
  val flatRows: List<FlatTaskRow> = emptyList(),
  val allTableRows: List<FlatTaskRow> = emptyList(),
  val hiddenDoneCount: Int = 0,
)

/** What the add/edit form holds. [dueDay] is local `YYYY-MM-DD`; null = no due day. */
data class TaskDraft(
  val title: String,
  val dueDay: String?,
  val important: Boolean,
  val status: TaskStatus = TaskStatus.NOT_STARTED,
  val dueMinuteOfDay: Int? = null,
  val reminderUtcMs: Long? = null,
  val assigneeName: String? = null,
  val assigneePhone: String? = null,
  val code: String? = null,
  val sentChannel: String? = null,
  val sentUtcMs: Long? = null,
  val replyText: String? = null,
  val replyUtcMs: Long? = null,
  val replyApp: String? = null,
  val proposedDueDay: String? = null,
  val nextReminderDayText: String? = null,
) {
  val isDone: Boolean get() = status == TaskStatus.DONE
}

/** One delegated task card in the Follow Board (`NFollowBoard`). */
data class FollowTaskCardUi(
  val id: String,
  val title: String,
  val assigneeName: String,
  val assigneeInitial: String,
  val dueText: String?,
  val isOverdue: Boolean,
  val channel: String?,
  val statusLine: String,
  val replyQuote: String?,
  val code: String,
  val assigneePhone: String?,
  val followUpBody: String,
  val replyHeaderText: String? = null,
  val historyLines: List<String> = emptyList(),
  val isWaitingReply: Boolean = false,
)

/** Incoming unmatched `#tag` proposal shown at the top of the Follow Board. */
data class FollowProposalUi(
  val id: String,
  val tag: String,
  val title: String,
  val subtitle: String,
)

/** State for the Follow Board (`ตามงาน`) screen. */
data class FollowBoardUiState(
  val reminderBanner: String?,
  val proposals: List<FollowProposalUi>,
  val waiting: List<FollowTaskCardUi>,
  val accepted: List<FollowTaskCardUi>,
  val overdue: List<FollowTaskCardUi>,
  val doneCount: Int,
  val doneTasks: List<FlatTaskRow>,
)

private val OPEN_TASK_ORDER = Comparator<TaskRecord> { a, b ->
  when {
    a.dueUtcMs == null && b.dueUtcMs == null -> a.createdUtcMs.compareTo(b.createdUtcMs)
    a.dueUtcMs == null -> 1
    b.dueUtcMs == null -> -1
    a.dueUtcMs != b.dueUtcMs -> a.dueUtcMs.compareTo(b.dueUtcMs)
    else -> a.createdUtcMs.compareTo(b.createdUtcMs)
  }
}

private const val MIN_PER_DAY = 24 * 60

private fun formatHhMm(minuteOfDay: Int): String {
  val m = minuteOfDay.coerceIn(0, MIN_PER_DAY - 1)
  return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
}

private fun formatDueText(
  dueUtcMs: Long?,
  hasDueTime: Boolean,
  todayDay: String,
  tomorrowDay: String,
  tzOffsetMinutes: Int,
): String? = dueUtcMs?.let { dueMs ->
  val day = TaskRules.dayOf(dueMs, tzOffsetMinutes)
  val dayPart = when (day) {
    todayDay -> "วันนี้"
    tomorrowDay -> "พรุ่งนี้"
    else -> ThaiDateFormat.shortDate(day)
  }
  if (!hasDueTime) {
    dayPart
  } else {
    "$dayPart ${formatHhMm(TaskRules.minuteOfDay(dueMs, tzOffsetMinutes))}"
  }
}

private fun initialOf(name: String): String =
  name.trim().firstOrNull()?.uppercase() ?: "ฉ"

private fun displayAssigneeOf(task: TaskRecord): String = when {
  !task.assigneeName.isNullOrBlank() -> task.assigneeName
  !task.assigneePhone.isNullOrBlank() -> task.assigneePhone
  task.isDelegated -> "ผู้รับ"
  else -> "ฉัน"
}

private fun toFlatTaskRow(
  raw: TaskRecord,
  nowUtcMs: Long,
  todayDay: String,
  tomorrowDay: String,
  tzOffsetMinutes: Int,
  aiJobs: List<AiJobRecord> = emptyList(),
): FlatTaskRow {
  val task = raw.normalized()
  val isDone = task.doneUtcMs != null
  val aiRunning = if (isDone) null else aiJobs.firstOrNull { it.taskId == task.id }?.let { !it.isFree(nowUtcMs) }
  val assigneeText = if (aiRunning != null) "AI ทำ" else displayAssigneeOf(task)
  return FlatTaskRow(
    id = task.id,
    title = task.title,
    dueText = formatDueText(task.dueUtcMs, task.hasDueTime, todayDay, tomorrowDay, tzOffsetMinutes),
    isOverdue = !isDone && task.dueUtcMs != null && task.dueUtcMs < nowUtcMs,
    isDone = isDone,
    quadrant = TaskRules.quadrantOf(task, nowUtcMs),
    status = task.status,
    assigneeText = assigneeText,
    assigneeInitial = if (aiRunning != null) "AI" else initialOf(assigneeText),
    isMine = !task.isDelegated && aiRunning == null,
    important = task.important,
    isUrgent = TaskRules.isUrgent(task, nowUtcMs),
    code = task.code,
    isDraft = task.isDelegated && task.sentUtcMs == null && !isDone,
    aiRunning = aiRunning,
  )
}

/**
 * Shared builder for [FlatTaskRow] lists and due text: open tasks sorted soonest due first (no due last, then oldest),
 * optionally followed by tasks finished today sorted by completion time.
 */
internal fun buildFlatTaskRows(
  tasks: List<TaskRecord>,
  nowUtcMs: Long,
  tzOffsetMinutes: Int,
  includeDoneToday: Boolean = true,
  aiJobs: List<AiJobRecord> = emptyList(),
): List<FlatTaskRow> {
  val todayDay = TaskRules.dayOf(nowUtcMs, tzOffsetMinutes)
  val tomorrowDay = TaskRules.dayOf(TaskRules.dueOfDay(todayDay, tzOffsetMinutes) + 1L, tzOffsetMinutes)
  val normalized = tasks.map { it.normalized() }

  val openRows = normalized
    .filter { it.doneUtcMs == null }
    .sortedWith(OPEN_TASK_ORDER)
    .map { toFlatTaskRow(it, nowUtcMs, todayDay, tomorrowDay, tzOffsetMinutes, aiJobs) }

  if (!includeDoneToday) return openRows

  val doneRows = normalized
    .filter { it.doneUtcMs != null && TaskRules.dayOf(it.doneUtcMs, tzOffsetMinutes) == todayDay }
    .sortedBy { it.doneUtcMs }
    .map { toFlatTaskRow(it, nowUtcMs, todayDay, tomorrowDay, tzOffsetMinutes, aiJobs) }

  return openRows + doneRows
}

/**
 * The Tasks screen and Follow Board presenter. Stateless; call on the DB thread like every store user.
 * A box lists open tasks soonest due first (no due day last, then oldest first), then tasks finished today, struck through.
 * Tasks finished before today are not listed in boxes. Today's appointments still ahead lead the urgent box.
 */
class TasksPresenter(
  private val tasks: TaskRepository,
  private val tzOffsetMinutes: Int,
  private val clock: () -> Long,
  private val newId: () -> String,
  /** Null only in tests that predate it. */
  private val events: CaptureEventRepository? = null,
  private val aiJobs: AiJobRepository? = null,
) {
  fun load(): TasksUiState {
    val now = clock()
    val todayDay = TaskRules.dayOf(now, tzOffsetMinutes)
    val tomorrowDay = TaskRules.dayOf(TaskRules.dueOfDay(todayDay, tzOffsetMinutes) + 1L, tzOffsetMinutes)
    val allTasks = tasks.all().map { it.normalized() }
    val aiJobs = aiJobs?.all().orEmpty()
    val flatRows = buildFlatTaskRows(allTasks, now, tzOffsetMinutes, includeDoneToday = true, aiJobs = aiJobs)
    val byQuadrant = flatRows.groupBy { it.quadrant }

    val quadrantsUi = TaskQuadrant.entries.map { quadrant ->
      val taskRows = byQuadrant[quadrant].orEmpty().map {
        TaskRowUi(
          id = it.id,
          title = it.title,
          dueText = it.dueText,
          isOverdue = it.isOverdue,
          isDone = it.isDone,
          aiRunning = it.aiRunning,
        )
      }

      TaskQuadrantUi(
        quadrant = quadrant,
        label = TaskRules.label(quadrant),
        rows = (if (quadrant == TaskQuadrant.URGENT) appointmentRows(todayDay, now) else emptyList()) + taskRows,
      )
    }

    val openTableRows = allTasks
      .filter { it.doneUtcMs == null }
      .sortedWith(OPEN_TASK_ORDER)
      .map { toFlatTaskRow(it, now, todayDay, tomorrowDay, tzOffsetMinutes, aiJobs) }
    val doneTableRows = allTasks
      .filter { it.doneUtcMs != null }
      .sortedByDescending { it.doneUtcMs }
      .map { toFlatTaskRow(it, now, todayDay, tomorrowDay, tzOffsetMinutes, aiJobs) }

    return TasksUiState(
      quadrants = quadrantsUi,
      flatRows = flatRows,
      allTableRows = openTableRows + doneTableRows,
      hiddenDoneCount = doneTableRows.size,
    )
  }

  private fun appointmentRows(todayDay: String, now: Long): List<TaskRowUi> {
    val dayStart = TaskRules.dueOfDay(todayDay, tzOffsetMinutes) + 1L - DAY_MS
    return events?.appointmentsOfDay(dayStart).orEmpty()
      .filter { (it.endUtcMs ?: it.timeUtcMs) > now }
      .map {
        val time = MemoryFormat.formatUtc(it.timeUtcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)
        TaskRowUi(it.id, it.appointmentTitle(), "วันนี้ $time", isOverdue = false, isDone = false, fromCalendar = true)
      }
  }

  /** The form's values for an existing task, or null. */
  fun draftOf(id: String): TaskDraft? {
    val record = tasks.find(id)?.normalized() ?: return null
    val now = clock()
    val dueDay = record.dueUtcMs?.let { TaskRules.dayOf(it, tzOffsetMinutes) }
    return TaskDraft(
      title = record.title,
      dueDay = dueDay,
      important = record.important,
      status = record.status,
      dueMinuteOfDay = if (record.hasDueTime && record.dueUtcMs != null) {
        TaskRules.minuteOfDay(record.dueUtcMs, tzOffsetMinutes)
      } else {
        null
      },
      reminderUtcMs = record.reminderUtcMs,
      assigneeName = record.assigneeName,
      assigneePhone = record.assigneePhone,
      code = record.code,
      sentChannel = record.sentChannel,
      sentUtcMs = record.sentUtcMs,
      replyText = record.replyText,
      replyUtcMs = record.replyUtcMs,
      replyApp = record.replyApp,
      proposedDueDay = record.replyText?.let {
        TaskRules.parseProposedDueDay(it, record.replyUtcMs ?: now, tzOffsetMinutes)
      }?.takeIf { it != dueDay },
      nextReminderDayText = TaskRules.nextReminderWakeUtcMs(listOf(record), now, tzOffsetMinutes)?.let {
        ThaiDateFormat.shortDate(TaskRules.dayOf(it, tzOffsetMinutes))
      },
    )
  }

  /** The draft's code when no open task uses it, else a fresh one: the UI only generates it against an empty set. */
  private fun keepOrGenerateCode(preferred: String?, openCodes: Set<String>, now: Long): String {
    val upper = preferred?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
    val used = openCodes.mapTo(HashSet()) { it.uppercase() }
    return if (upper != null && upper !in used) upper else TaskRules.generateCode(used, now)
  }

  /**
   * [id] null = new task; otherwise keeps that task's created time and, when still done, existing done time.
   * Returns null, storing nothing, when the title is blank or [id] no longer exists.
   */
  fun saveAndGet(id: String?, draft: TaskDraft): TaskRecord? {
    val cleanTitle = TaskRules.cleanTitle(draft.title) ?: return null
    val now = clock()
    val hasDueTime = draft.dueDay != null && draft.dueMinuteOfDay != null
    val dueUtcMs = draft.dueDay?.let {
      TaskRules.dueOfDayAndMinute(it, draft.dueMinuteOfDay, tzOffsetMinutes)
    }
    val assigneeName = TaskRules.cleanAssignee(draft.assigneeName)
    val assigneePhone = TaskRules.cleanPhone(draft.assigneePhone)
    val hasDelegate = assigneeName != null || assigneePhone != null
    val isDone = draft.status == TaskStatus.DONE

    if (id == null) {
      val openCodes = tasks.all()
        .map { it.normalized() }
        .filter { it.doneUtcMs == null }
        .mapNotNull { it.code }
        .toSet()
      val cleanedCode = draft.code?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
      val code = if (hasDelegate) keepOrGenerateCode(cleanedCode, openCodes, now) else cleanedCode?.takeIf { it !in openCodes }
      val record = TaskRecord(
        id = newId(),
        title = cleanTitle,
        dueUtcMs = dueUtcMs,
        important = draft.important,
        createdUtcMs = now,
        doneUtcMs = if (isDone) now else null,
        status = if (isDone) TaskStatus.DONE else draft.status,
        hasDueTime = hasDueTime,
        reminderUtcMs = draft.reminderUtcMs,
        assigneeName = assigneeName,
        assigneePhone = assigneePhone,
        code = code,
        sentChannel = draft.sentChannel,
        sentUtcMs = draft.sentUtcMs,
        replyText = draft.replyText?.let { TaskRules.cleanReply(it) },
        replyUtcMs = draft.replyUtcMs,
        replyApp = draft.replyApp,
      ).normalized()
      tasks.put(record)
      return record
    }

    val existing = tasks.find(id)?.normalized() ?: return null
    val openCodes = tasks.all()
      .map { it.normalized() }
      .filter { it.doneUtcMs == null && it.id != existing.id }
      .mapNotNull { it.code }
      .toSet()
    val draftCode = draft.code?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
    val stillDelegatedToSamePerson =
      hasDelegate &&
        assigneeName == existing.assigneeName &&
        (assigneeName != null || assigneePhone == existing.assigneePhone)

    val dueChanged = dueUtcMs != existing.dueUtcMs
    val reminderChanged = draft.reminderUtcMs != existing.reminderUtcMs

    val effectiveStatus: TaskStatus
    val effectiveDoneUtcMs: Long?
    val effectiveCode: String?
    val effectiveSentChannel: String?
    val effectiveSentAppPackage: String?
    val effectiveSentUtcMs: Long?
    val effectiveReplyText: String?
    val effectiveReplyUtcMs: Long?
    val effectiveReplyApp: String?

    if (stillDelegatedToSamePerson) {
      effectiveStatus = if (isDone) TaskStatus.DONE else draft.status
      effectiveDoneUtcMs = if (isDone) existing.doneUtcMs ?: now else null
      effectiveCode = keepOrGenerateCode(draftCode ?: existing.code, openCodes, now)
      effectiveSentChannel = draft.sentChannel ?: existing.sentChannel
      effectiveSentAppPackage = existing.sentAppPackage
      effectiveSentUtcMs = draft.sentUtcMs ?: existing.sentUtcMs
      val cleanedReply = draft.replyText?.let { TaskRules.cleanReply(it) }
      val replyCleared = cleanedReply == null && existing.replyText != null
      effectiveReplyText = cleanedReply
      effectiveReplyUtcMs = when {
        cleanedReply != null -> draft.replyUtcMs
        replyCleared -> null
        else -> draft.replyUtcMs ?: existing.replyUtcMs
      }
      effectiveReplyApp = when {
        cleanedReply != null -> draft.replyApp
        replyCleared -> null
        else -> draft.replyApp ?: existing.replyApp
      }
    } else {
      effectiveSentChannel = null
      effectiveSentAppPackage = null
      effectiveSentUtcMs = null
      effectiveReplyText = null
      effectiveReplyUtcMs = null
      effectiveReplyApp = null
      if (!hasDelegate) {
        effectiveCode = draftCode
        val resetDelegatedStatus =
          existing.isDelegated && (draft.status == TaskStatus.WAITING_REPLY || draft.status == TaskStatus.ACCEPTED)
        effectiveStatus = when {
          isDone -> TaskStatus.DONE
          resetDelegatedStatus -> TaskStatus.NOT_STARTED
          else -> draft.status
        }
        effectiveDoneUtcMs = if (isDone) existing.doneUtcMs ?: now else null
      } else {
        effectiveCode = if (draftCode == null || draftCode == existing.code) {
          TaskRules.generateCode(openCodes + setOfNotNull(existing.code), now)
        } else {
          keepOrGenerateCode(draftCode, openCodes, now)
        }
        effectiveStatus = if (isDone) TaskStatus.DONE else draft.status
        effectiveDoneUtcMs = if (isDone) existing.doneUtcMs ?: now else null
      }
    }

    val updated = existing.copy(
      title = cleanTitle,
      dueUtcMs = dueUtcMs,
      important = draft.important,
      doneUtcMs = effectiveDoneUtcMs,
      status = effectiveStatus,
      hasDueTime = hasDueTime,
      reminderUtcMs = draft.reminderUtcMs,
      assigneeName = assigneeName,
      assigneePhone = assigneePhone,
      code = effectiveCode,
      sentChannel = effectiveSentChannel,
      sentAppPackage = effectiveSentAppPackage,
      sentUtcMs = effectiveSentUtcMs,
      replyText = effectiveReplyText,
      replyUtcMs = effectiveReplyUtcMs,
      replyApp = effectiveReplyApp,
      remindedBeforeDay = if (dueChanged) null else existing.remindedBeforeDay,
      remindedDueDay = if (dueChanged) null else existing.remindedDueDay,
      remindedCustomUtcMs = if (reminderChanged) null else existing.remindedCustomUtcMs,
    ).normalized()
    tasks.put(updated)
    return updated
  }

  /**
   * [id] null = new task; otherwise updates existing task. Returns false, storing nothing, when the
   * title is blank or [id] no longer exists.
   */
  fun save(id: String?, draft: TaskDraft): Boolean = saveAndGet(id, draft) != null

  /** Saves the task in a single write, marks it sent/waiting reply, clears prior reply, ensures `#code`, and returns it. */
  fun recordSent(id: String?, draft: TaskDraft, channel: String, appPackage: String?): TaskRecord? {
    val cleanTitle = TaskRules.cleanTitle(draft.title) ?: return null
    val existing = if (id != null) tasks.find(id)?.normalized() ?: return null else null
    val now = clock()
    val hasDueTime = draft.dueDay != null && draft.dueMinuteOfDay != null
    val dueUtcMs = draft.dueDay?.let {
      TaskRules.dueOfDayAndMinute(it, draft.dueMinuteOfDay, tzOffsetMinutes)
    }
    val assigneeName = TaskRules.cleanAssignee(draft.assigneeName)
    val assigneePhone = TaskRules.cleanPhone(draft.assigneePhone)
    val openCodes = tasks.all()
      .map { it.normalized() }
      .filter { it.doneUtcMs == null && it.id != existing?.id }
      .mapNotNull { it.code }
      .toSet()
    val code = existing?.code
      ?: keepOrGenerateCode(draft.code?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }, openCodes, now)
    val dueChanged = existing != null && dueUtcMs != existing.dueUtcMs
    val reminderChanged = existing != null && draft.reminderUtcMs != existing.reminderUtcMs

    val record = TaskRecord(
      id = existing?.id ?: newId(),
      title = cleanTitle,
      dueUtcMs = dueUtcMs,
      important = draft.important,
      createdUtcMs = existing?.createdUtcMs ?: now,
      doneUtcMs = null,
      status = TaskStatus.WAITING_REPLY,
      hasDueTime = hasDueTime,
      reminderUtcMs = draft.reminderUtcMs,
      assigneeName = assigneeName,
      assigneePhone = assigneePhone,
      code = code,
      sentChannel = channel,
      sentAppPackage = appPackage,
      sentUtcMs = now,
      replyText = null,
      replyUtcMs = null,
      replyApp = null,
      remindedBeforeDay = if (dueChanged) null else existing?.remindedBeforeDay,
      remindedDueDay = if (dueChanged) null else existing?.remindedDueDay,
      remindedCustomUtcMs = if (reminderChanged) null else existing?.remindedCustomUtcMs,
    )
    tasks.put(record)
    return record
  }

  /** Manual "ตอบแล้ว" action: transitions task to [TaskStatus.ACCEPTED]. */
  fun markReplied(id: String): Boolean {
    val existing = tasks.find(id) ?: return false
    val now = clock()
    tasks.put(
      existing.copy(
        status = TaskStatus.ACCEPTED,
        doneUtcMs = null,
        replyUtcMs = existing.replyUtcMs ?: now,
      ),
    )
    return true
  }

  /** PDPA right to erase stored third-party reply fields on a task. */
  fun clearReply(id: String): Boolean {
    val existing = tasks.find(id) ?: return false
    tasks.put(
      existing.copy(
        replyText = null,
        replyUtcMs = null,
        replyApp = null,
      ),
    )
    return true
  }

  /** "ไม่ใช่" on FollowReplyScreen: clears the matched reply and puts status back to [TaskStatus.WAITING_REPLY]. */
  fun rejectReply(id: String): Boolean {
    val existing = tasks.find(id) ?: return false
    tasks.put(
      existing.copy(
        status = TaskStatus.WAITING_REPLY,
        doneUtcMs = null,
        replyText = null,
        replyUtcMs = null,
        replyApp = null,
      ),
    )
    return true
  }

  /** Applies selected rows from ThC3 "Haku เสนอแก้": status -> ACCEPTED and/or due date -> [newDueDay] (keeping existing due time of day). */
  fun applyReplyProposal(id: String, applyStatus: Boolean = true, newDueDay: String? = null): Boolean {
    val existing = tasks.find(id)?.normalized() ?: return false
    val preservedMinute = if (existing.hasDueTime && existing.dueUtcMs != null) {
      TaskRules.minuteOfDay(existing.dueUtcMs, tzOffsetMinutes)
    } else {
      null
    }
    val updatedDueMs = if (newDueDay != null) {
      TaskRules.dueOfDayAndMinute(newDueDay, preservedMinute, tzOffsetMinutes)
    } else {
      existing.dueUtcMs
    }
    val dueChanged = updatedDueMs != existing.dueUtcMs
    tasks.put(
      existing.copy(
        status = if (applyStatus) TaskStatus.ACCEPTED else existing.status,
        doneUtcMs = null,
        dueUtcMs = updatedDueMs,
        remindedBeforeDay = if (dueChanged) null else existing.remindedBeforeDay,
        remindedDueDay = if (dueChanged) null else existing.remindedDueDay,
      ),
    )
    return true
  }

  /** Open becomes done now; done becomes open ([TaskStatus.NOT_STARTED]). Unknown id does nothing. */
  fun toggleDone(id: String) {
    val existing = tasks.find(id) ?: return
    val becomingDone = existing.doneUtcMs == null
    tasks.put(
      existing.copy(
        doneUtcMs = if (becomingDone) clock() else null,
        status = if (becomingDone) TaskStatus.DONE else TaskStatus.NOT_STARTED,
      ),
    )
  }

  fun delete(id: String) {
    tasks.delete(id)
  }

  /** Matches an incoming chat/SMS notification and either records a reply or stores a proposal. */
  fun onNotification(input: TaskNotificationInput): TaskMatchOutput {
    val result = TaskMessageMatcher.match(input, tasks.all())
    when (result) {
      is TaskMatchOutput.ReplyMatched -> {
        val task = tasks.find(result.taskId) ?: return TaskMatchOutput.Ignored
        tasks.put(
          task.copy(
            status = TaskStatus.ACCEPTED,
            doneUtcMs = null,
            replyText = result.replyText,
            replyUtcMs = result.replyUtcMs,
            replyApp = result.replyApp,
          ),
        )
      }
      is TaskMatchOutput.NewTaskProposal -> {
        tasks.putProposal(
          TaskProposalRecord(
            id = newId(),
            tag = result.tag,
            title = result.title,
            sender = result.sender,
            appName = result.appName,
            createdUtcMs = result.createdUtcMs,
          ),
        )
      }
      TaskMatchOutput.Ignored -> Unit
    }
    return result
  }

  /** Converts a stored [TaskProposalRecord] into an open task with a `#code` and deletes the proposal atomically. */
  fun acceptProposal(proposalId: String): TaskRecord? {
    val proposal = tasks.findProposal(proposalId) ?: return null
    val title = TaskRules.cleanTitle(proposal.title) ?: return null
    val now = clock()
    val openCodes = tasks.all()
      .map { it.normalized() }
      .filter { it.doneUtcMs == null }
      .mapNotNull { it.code }
      .toSet()
    val tagUpper = proposal.tag.trim().uppercase()
    val code = if (TaskRules.isValidCode(tagUpper) && tagUpper !in openCodes) {
      tagUpper
    } else {
      TaskRules.generateCode(openCodes, now)
    }
    val record = TaskRecord(
      id = newId(),
      title = title,
      dueUtcMs = null,
      important = false,
      createdUtcMs = now,
      doneUtcMs = null,
      status = TaskStatus.NOT_STARTED,
      code = code,
    )
    tasks.acceptProposal(proposalId, record)
    return record
  }

  fun dismissProposal(proposalId: String) {
    tasks.deleteProposal(proposalId)
  }

  /** Builds the Follow Board (`ตามงาน`) UI state. */
  fun loadFollowBoard(): FollowBoardUiState {
    val now = clock()
    val todayDay = TaskRules.dayOf(now, tzOffsetMinutes)
    val tomorrowDay = TaskRules.dayOf(TaskRules.dueOfDay(todayDay, tzOffsetMinutes) + 1L, tzOffsetMinutes)
    val yesterdayDay = TaskRules.dayOf(TaskRules.dueOfDayAndMinute(todayDay, 0, tzOffsetMinutes) - DAY_MS, tzOffsetMinutes)
    val allTasks = tasks.all().map { it.normalized() }

    val openTasks = allTasks.filter { it.doneUtcMs == null }.sortedWith(OPEN_TASK_ORDER)
    val overdueTasks = openTasks.filter { it.dueUtcMs != null && it.dueUtcMs < now }
    val nonOverdueDelegated = openTasks.filter {
      it.isDelegated && (it.dueUtcMs == null || it.dueUtcMs >= now)
    }

    val waitingTasks = nonOverdueDelegated.filter { it.status == TaskStatus.WAITING_REPLY }
    val acceptedTasks = nonOverdueDelegated.filter {
      it.status == TaskStatus.ACCEPTED || it.status == TaskStatus.IN_PROGRESS
    }

    fun localMidnightUtc(day: String): Long = TaskRules.dueOfDayAndMinute(day, 0, tzOffsetMinutes)

    fun toFollowCard(task: TaskRecord): FollowTaskCardUi {
      val assignee = displayAssigneeOf(task)
      val dueMs = task.dueUtcMs
      val isOverdue = dueMs != null && dueMs < now
      val channel = task.replyApp ?: task.sentChannel
      val statusLine = when {
        dueMs != null && isOverdue -> {
          val dueDay = TaskRules.dayOf(dueMs, tzOffsetMinutes)
          val overdueDays = ((localMidnightUtc(todayDay) - localMidnightUtc(dueDay)) / DAY_MS).toInt()
          if (overdueDays >= 1) "เลยมา $overdueDays วัน" else "เลยกำหนดวันนี้"
        }
        task.status == TaskStatus.WAITING_REPLY -> {
          if (task.sentUtcMs != null) {
            val sentDay = TaskRules.dayOf(task.sentUtcMs, tzOffsetMinutes)
            val sentHhMm = formatHhMm(TaskRules.minuteOfDay(task.sentUtcMs, tzOffsetMinutes))
            when (sentDay) {
              todayDay -> "ส่ง $sentHhMm · ยังไม่ตอบ"
              yesterdayDay -> "ส่งเมื่อวาน $sentHhMm · ยังไม่ตอบ"
              else -> "ส่ง ${ThaiDateFormat.shortDate(sentDay)} $sentHhMm · ยังไม่ตอบ"
            }
          } else {
            "รอตอบ"
          }
        }
        task.status == TaskStatus.ACCEPTED -> {
          if (task.replyText != null) {
            val replyHhMm = task.replyUtcMs?.let { "${formatHhMm(TaskRules.minuteOfDay(it, tzOffsetMinutes))} " }.orEmpty()
            "${replyHhMm}“${task.replyText}” · แตะเพื่อดู"
          } else {
            "รับงานแล้ว"
          }
        }
        else -> task.status.thai
      }
      val code = task.code.orEmpty()
      val followUpBody = if (task.isDelegated && code.isNotEmpty()) {
        TaskRules.composeNaturalDraft(
          assigneeName = task.assigneeName,
          title = task.title,
          dueUtcMs = task.dueUtcMs,
          hasDueTime = task.hasDueTime,
          tzOffsetMinutes = tzOffsetMinutes,
          code = code,
          followUp = true,
        )
      } else {
        ""
      }
      val replyHeaderText = "จากแจ้งเตือน ${task.replyApp ?: task.sentChannel ?: "แชท"}" +
        task.replyUtcMs?.let { " · ${formatHhMm(TaskRules.minuteOfDay(it, tzOffsetMinutes))}" }.orEmpty()
      val historyLines = buildList {
        if (task.sentUtcMs != null) {
          val sentDay = TaskRules.dayOf(task.sentUtcMs, tzOffsetMinutes)
          add("สั่งงาน ${ThaiDateFormat.shortDate(sentDay)}${task.sentChannel?.let { " ทาง $it" }.orEmpty()}")
        }
        if (task.replyUtcMs != null) {
          val replyDay = TaskRules.dayOf(task.replyUtcMs, tzOffsetMinutes)
          add("${assignee}ตอบ ${ThaiDateFormat.shortDate(replyDay)}")
        }
        val nextRem = TaskRules.nextReminderWakeUtcMs(listOf(task), now, tzOffsetMinutes)
        if (nextRem != null) {
          val remDay = TaskRules.dayOf(nextRem, tzOffsetMinutes)
          add("เตือนครั้งถัดไป ${ThaiDateFormat.shortWeekday(remDay)} ${ThaiDateFormat.shortDate(remDay)}")
        }
      }
      return FollowTaskCardUi(
        id = task.id,
        title = task.title,
        assigneeName = assignee,
        assigneeInitial = initialOf(assignee),
        dueText = formatDueText(task.dueUtcMs, task.hasDueTime, todayDay, tomorrowDay, tzOffsetMinutes),
        isOverdue = isOverdue,
        channel = channel,
        statusLine = statusLine,
        replyQuote = task.replyText,
        code = code,
        assigneePhone = task.assigneePhone,
        followUpBody = followUpBody,
        replyHeaderText = replyHeaderText,
        historyLines = historyLines,
        isWaitingReply = task.status == TaskStatus.WAITING_REPLY,
      )
    }

    val doneRows = allTasks
      .filter { it.doneUtcMs != null }
      .sortedByDescending { it.doneUtcMs }
      .map { toFlatTaskRow(it, now, todayDay, tomorrowDay, tzOffsetMinutes) }

    val dueTodayCount = waitingTasks.count { t ->
      t.dueUtcMs?.let { TaskRules.dayOf(it, tzOffsetMinutes) } == todayDay
    }
    val dueTomorrowCount = waitingTasks.count { t ->
      t.dueUtcMs?.let { TaskRules.dayOf(it, tzOffsetMinutes) } == tomorrowDay
    }
    val dueSoonCount = dueTodayCount + dueTomorrowCount
    val reminderBanner = when {
      dueSoonCount == 0 -> null
      dueTomorrowCount > 0 ->
        "พรุ่งนี้ครบกำหนด $dueSoonCount งาน · Haku จะเตือนคุณ 09:00 และเตือนอีกครั้งวันครบกำหนด"
      else ->
        "วันนี้ครบกำหนด $dueSoonCount งาน · Haku เตือนคุณตอน 09:00"
    }

    val proposals = tasks.proposals().map { p ->
      FollowProposalUi(
        id = p.id,
        tag = p.tag,
        title = p.title,
        subtitle = "จาก ${p.sender} · ${p.appName}",
      )
    }

    return FollowBoardUiState(
      reminderBanner = reminderBanner,
      proposals = proposals,
      waiting = waitingTasks.map(::toFollowCard),
      accepted = acceptedTasks.map(::toFollowCard),
      overdue = overdueTasks.map(::toFollowCard),
      doneCount = doneRows.size,
      doneTasks = doneRows,
    )
  }

  private companion object {
    const val MIN_MS = 60_000L
    const val DAY_MS = 86_400_000L
  }
}
