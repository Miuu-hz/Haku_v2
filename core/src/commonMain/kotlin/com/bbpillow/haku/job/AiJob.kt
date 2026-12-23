package com.bbpillow.haku.job

import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskRules
import com.bbpillow.haku.skill.SkillRecord
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules

/*
 * Work the user booked for a big AI. Haku suggests, the user reads the exact text and books it, then Claude on the user's
 * PC does it; when the PC cannot, an AI chat the user has connected takes it over MCP. The queue lives on the phone only.
 */

enum class AiJobState {
  /** Waits for the PC or an AI chat, whichever asks first. */
  WAITING,
  ON_PC,
  /** An AI chat took it; goes back to [WAITING] when [AiJobRecord.claimUntilMs] passes without a result. */
  WITH_CHAT,
}

/**
 * [prompt] leaves the phone as it is, with what [AiJobMemory] finds in [categoryIds] when the job starts.
 * A finished job is a chat, not a row here.
 */
data class AiJobRecord(
  val id: String,
  val title: String,
  val prompt: String,
  val createdUtcMs: Long,
  /** Its task on the to-do list: [AiJobRules.TASK_KEY] (offered, also the snooze key) or [AiJobRules.OWN_KEY], then the task id. */
  val sourceKey: String? = null,
  val state: AiJobState = AiJobState.WAITING,
  /** The PC tried and failed: only an AI chat may take it now. */
  val pcFailed: Boolean = false,
  val claimedBy: String? = null,
  val claimUntilMs: Long = 0L,
  /** Page categories the user let this job read; empty = no memory at all. */
  val categoryIds: Set<String> = emptySet(),
) {
  val taskId: String? get() = sourceKey?.substringAfterLast(':')

  /** True when booking made the task: it is ticked with the result, and goes when the job is cancelled. */
  val ownsTask: Boolean get() = sourceKey?.startsWith(AiJobRules.OWN_KEY) == true

  /** Also true for a chat's claim that ran out. */
  fun isFree(nowUtcMs: Long): Boolean =
    state == AiJobState.WAITING || (state == AiJobState.WITH_CHAT && claimUntilMs <= nowUtcMs)
}

/** One task Haku offers to hand over; nothing is stored until the user books it. */
data class AiJobSuggestion(val key: String, val title: String, val reason: String, val prompt: String)

/** SQL lives in [AiJobStore] (same DB as capture; not thread-safe, callers serialize). [clear] is called by ForgetEverything. */
interface AiJobRepository {
  /** Oldest first. */
  fun all(): List<AiJobRecord>
  fun find(id: String): AiJobRecord?

  /** False when [AiJobRules.MAX_BOOKED] jobs are already booked. */
  fun book(record: AiJobRecord): Boolean
  fun update(record: AiJobRecord)
  fun delete(id: String)
  fun clear()
}

object AiJobRules {
  const val MAX_BOOKED = 5
  const val MAX_SUGGESTIONS = 3
  const val CLAIM_MS = 30L * 60_000L
  const val MAX_PROMPT_CHARS = 4_000
  const val MAX_RESULT_CHARS = 20_000
  const val FULL_MESSAGE = "จองครบ $MAX_BOOKED งานแล้ว รอให้เสร็จหรือยกเลิกงานเก่าก่อน"
  const val TASK_KEY = "aijob:task:"
  const val OWN_KEY = "aijob:own:"

  /** Typed after `@job` it starts the queue; typed in a connected AI chat it makes that chat take the jobs. */
  const val RUN_COMMAND = "ทำงานที่จองไว้ใน Haku"
  private const val TITLE_CHARS = 80

  private val COMMAND = Regex("""[/@](?:จองงาน|จอง|job)(?:\s+(.*))?""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

  private val SPACES = Regex("""\s+""")

  /** The popup row only: [query] opens the booking dialog, no skill runs. */
  val MENTION = SkillRecord(name = "job", title = "จองงานให้ AI", description = "", instructions = "", slots = emptyList(), action = "chat.job", aliases = listOf("จอง"))

  /** The text after `@จอง`, or null when [input] is not that command. */
  fun query(input: String): String? = COMMAND.matchEntire(input.trim())?.let { it.groupValues[1].trim() }

  fun isRunNow(input: String): Boolean =
    query(input)?.trim('"', '“', '”', '\'', ' ')?.replace(SPACES, " ").equals(RUN_COMMAND, ignoreCase = true)

  /** The one wording for a job's state, on the to-do list, the card and in chat. */
  fun statusLabel(running: Boolean): String = if (running) "กำลังดำเนินการ" else "รอดำเนินการ"

  /** Null when [prompt] is blank or too long. */
  fun newJob(
    id: String,
    prompt: String,
    nowUtcMs: Long,
    title: String? = null,
    sourceKey: String? = null,
    categoryIds: Set<String> = emptySet(),
  ): AiJobRecord? {
    val text = prompt.trim()
    if (text.length !in 1..MAX_PROMPT_CHARS) return null
    val name = TaskRules.cleanTitle(title ?: text) ?: return null
    return AiJobRecord(id, A2aTaskRules.truncateGraphemeSafe(name, TITLE_CHARS), text, nowUtcMs, sourceKey, categoryIds = categoryIds)
  }

  /** The user's own open tasks: due first, then important, then oldest. Work handed to someone else is not offered. */
  fun suggest(tasks: List<TaskRecord>, jobs: List<AiJobRecord>, snoozedKeys: Set<String>, tzOffsetMinutes: Int): List<AiJobSuggestion> {
    if (jobs.size >= MAX_BOOKED) return emptyList()
    val skip = snoozedKeys + jobs.mapNotNull { job -> job.taskId?.let { TASK_KEY + it } }
    return tasks
      .filter { it.doneUtcMs == null && !it.isDelegated && keyOf(it) !in skip }
      .sortedWith(compareBy({ it.dueUtcMs ?: Long.MAX_VALUE }, { !it.important }, { it.createdUtcMs }, { it.id }))
      .take(MAX_SUGGESTIONS)
      .map { task ->
        val due = task.dueUtcMs?.let { TaskRules.dayOf(it, tzOffsetMinutes) }
          ?.let { "กำหนด ${ThaiDateFormat.shortWeekday(it)} ${ThaiDateFormat.shortDate(it)}" }
        AiJobSuggestion(
          key = keyOf(task),
          title = task.title,
          reason = due ?: if (task.important) "งานสำคัญ" else "งานค้าง",
          prompt = listOfNotNull(
            "งาน: ${task.title}",
            due,
            "ช่วยทำงานนี้ให้คืบหน้าที่สุด ถ้าเป็นงานเขียน ส่งร่างที่ใช้ได้เลย ถ้าเป็นงานที่ฉันต้องลงมือเอง สรุปขั้นตอนและสิ่งที่ต้องเตรียม ถ้าข้อมูลไม่พอ บอกว่าขาดอะไร อย่าเดา",
          ).joinToString("\n"),
        )
      }
  }

  /** Without the work booked for the AI, so the day plan does not offer it to the user as well. */
  fun userTasks(tasks: List<TaskRecord>, jobs: List<AiJobRecord>): List<TaskRecord> {
    val aiTaskIds = jobs.filter { it.ownsTask }.mapNotNull { it.taskId }.toSet()
    return tasks.filter { it.id !in aiTaskIds }
  }

  private fun keyOf(task: TaskRecord) = TASK_KEY + task.id

  /** The PC does one job at a time, oldest first. */
  fun nextForPc(jobs: List<AiJobRecord>, nowUtcMs: Long): AiJobRecord? = jobs.firstOrNull { !it.pcFailed && it.isFree(nowUtcMs) }

  init {
    check(MAX_PROMPT_CHARS <= A2aTaskLimits.MAX_PROMPT_CHARS)
  }
}
