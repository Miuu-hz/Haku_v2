package com.bbpillow.haku.page

import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.task.normalized
import com.bbpillow.haku.thinking.appointment.AppointmentParser

/**
 * The only place pages touch tasks. Single source of truth: a TODO block or TASK page linked by `taskId`
 * never stores checked/due/assignee/status itself; every read and write goes through [tasks].
 * Removing a block or page never deletes the task.
 */
class TaskPageBridge(
  private val tasks: TaskRepository,
  private val pages: PageRepository,
  private val tzOffsetMinutes: Int,
  private val clock: () -> Long,
  private val newId: () -> String,
) {
  /** A task freshly linked to a block; the caller swaps [block] into its editor state. */
  data class Linked(val task: TaskRecord, val block: BlockRecord)

  /** Turns the free text of a TODO/proposal into a task draft: `@name` = assignee, a Thai date/time = due; null for blank text. */
  fun parseDraft(text: String): ProposalDraft? {
    val now = clock()
    val assignee = TaskRules.cleanAssignee(MENTION.find(text)?.groupValues?.get(1))
    val bare = text.replace(MENTION, " ")
    // ponytail: AppointmentParser wants a cue word; "ทั้งวัน" lets it read a bare day word ("พรุ่งนี้") with no clock time
    val draft = AppointmentParser.parse("นัด $bare", now, tzOffsetMinutes)
      ?: AppointmentParser.parse("นัด $bare ทั้งวัน", now, tzOffsetMinutes)
    val title = TaskRules.cleanTitle(if (draft != null && draft.title != "นัด") draft.title else bare) ?: return null
    return ProposalDraft(
      title = title,
      assignee = assignee,
      dueUtcMs = draft?.let { if (it.allDay) it.endUtcMs - 1L else it.startUtcMs },
      hasDueTime = draft != null && !draft.allDay,
    )
  }

  /**
   * Turns a TODO block into a task: `@name` becomes the assignee, a Thai date/time in the text becomes the due
   * time (via [AppointmentParser]); both leave the block text. Idempotent for a block whose task still exists.
   */
  fun linkTodo(block: BlockRecord): Linked? {
    block.taskId?.let { id -> tasks.find(id)?.let { return Linked(it, block) } }
    val now = clock()
    val draft = parseDraft(block.text) ?: return null
    val task = TaskRecord(
      id = newId(),
      title = draft.title,
      dueUtcMs = draft.dueUtcMs,
      important = false,
      createdUtcMs = now,
      doneUtcMs = if (block.checked) now else null,
      hasDueTime = draft.hasDueTime,
      assigneeName = draft.assignee,
    ).normalized()
    tasks.put(task)
    return Linked(task, block.copy(type = BlockType.TODO, text = draft.title, checked = false, taskId = task.id, updatedUtcMs = now))
  }

  /**
   * Accepts a HAKU_PROPOSAL block: creates the task from its props draft and turns the block into a linked TODO.
   * The task id comes from the block id, so a second tap or a re-entry finds the same task instead of making another.
   */
  fun acceptProposal(block: BlockRecord): Linked? {
    val taskId = "hp-${block.id}"
    val now = clock()
    val task = tasks.find(taskId) ?: run {
      val draft = HakuBlocks.decodeDraft(block.props) ?: return null
      TaskRecord(
        id = taskId,
        title = draft.title,
        dueUtcMs = draft.dueUtcMs,
        important = false,
        createdUtcMs = now,
        hasDueTime = draft.hasDueTime,
        assigneeName = draft.assignee,
      ).also(tasks::put)
    }
    return Linked(task, block.copy(type = BlockType.TODO, text = task.title, checked = false, taskId = taskId, props = "{}", updatedUtcMs = now))
  }

  fun setDone(taskId: String, done: Boolean): TaskRecord? = update(taskId) {
    it.copy(doneUtcMs = if (done) it.doneUtcMs ?: clock() else null)
  }

  fun setStatus(taskId: String, status: TaskStatus): TaskRecord? = update(taskId) {
    it.copy(status = status, doneUtcMs = if (status == TaskStatus.DONE) it.doneUtcMs ?: clock() else null)
  }

  /** [dueUtcMs] null clears the due time. */
  fun setDue(taskId: String, dueUtcMs: Long?, hasDueTime: Boolean): TaskRecord? = update(taskId) {
    it.copy(dueUtcMs = dueUtcMs, hasDueTime = dueUtcMs != null && hasDueTime)
  }

  fun setAssignee(taskId: String, name: String?): TaskRecord? = update(taskId) {
    it.copy(assigneeName = TaskRules.cleanAssignee(name))
  }

  fun setTitle(taskId: String, title: String): TaskRecord? {
    val clean = TaskRules.cleanTitle(title) ?: return null
    return update(taskId) { it.copy(title = clean) }
  }

  /** The TASK page of [taskId], created on first call and reused after (opening twice = one page). Null if the task is gone. */
  fun openTaskPage(taskId: String): PageRecord? {
    val task = tasks.find(taskId) ?: return null
    // ponytail: linear scan over pages; add a task_id index if workspaces grow past a few thousand pages
    pages.pages().firstOrNull { it.kind == PageKind.TASK && it.taskId == taskId }?.let { return it }
    val now = clock()
    val page = PageRecord(
      id = newId(),
      kind = PageKind.TASK,
      title = task.title.take(PageRules.MAX_TITLE_CHARS),
      taskId = taskId,
      createdUtcMs = now,
      updatedUtcMs = now,
      openedUtcMs = now,
    )
    pages.putPage(page)
    return page
  }

  private fun update(taskId: String, change: (TaskRecord) -> TaskRecord): TaskRecord? {
    val next = change(tasks.find(taskId) ?: return null).normalized()
    tasks.put(next)
    return next
  }

  companion object {
    private val MENTION = Regex("""@(\S+)""")

    /** "6 พ.ย." / "6 พ.ย. 14:30", or null without a due time. */
    fun dueLabel(task: TaskRecord, tzOffsetMinutes: Int): String? = dueLabel(task.dueUtcMs, task.hasDueTime, tzOffsetMinutes)

    private fun dueLabel(due: Long?, hasDueTime: Boolean, tzOffsetMinutes: Int): String? {
      due ?: return null
      val label = ThaiDateFormat.shortDate(TaskRules.dayOf(due, tzOffsetMinutes))
      val time = MemoryFormat.formatUtc(due + tzOffsetMinutes * 60_000L).substring(11, 16)
      return if (hasDueTime) "$label $time" else label
    }

    /** Chips for a linked TODO row: assignee then due. */
    fun chips(task: TaskRecord, tzOffsetMinutes: Int): List<String> =
      listOfNotNull(task.assigneeName?.let { "@$it" }, dueLabel(task, tzOffsetMinutes))

    /** Linked TODO blocks show their task's title: the task is the source of truth for the text. */
    fun withTaskTitles(blocks: List<BlockRecord>, tasks: Map<String, TaskRecord>): List<BlockRecord> =
      blocks.map { b ->
        val task = linkedTask(b, tasks)
        if (task != null && b.text != task.title) b.copy(text = task.title) else b
      }

    /** Linked TODO blocks whose text was edited away from the task title: task id to the new (cleaned) title. */
    fun titleEdits(blocks: List<BlockRecord>, tasks: Map<String, TaskRecord>): Map<String, String> =
      blocks.mapNotNull { b ->
        val task = linkedTask(b, tasks) ?: return@mapNotNull null
        val clean = TaskRules.cleanTitle(b.text)
        if (clean != null && clean != task.title) task.id to clean else null
      }.toMap()

    private fun linkedTask(b: BlockRecord, tasks: Map<String, TaskRecord>): TaskRecord? =
      if (b.type == BlockType.TODO) b.taskId?.let(tasks::get) else null

    /** Same chips for a proposal card. */
    fun chips(draft: ProposalDraft, tzOffsetMinutes: Int): List<String> =
      listOfNotNull(draft.assignee?.let { "@$it" }, dueLabel(draft.dueUtcMs, draft.hasDueTime, tzOffsetMinutes))
  }
}
