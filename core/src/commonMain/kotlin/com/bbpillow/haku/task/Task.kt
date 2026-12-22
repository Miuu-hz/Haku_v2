package com.bbpillow.haku.task

import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat

/*
 * P3.7 shared contract: the four-box task list behind the Home card and the Tasks screen.
 * Extended with delegation, follow-up tracking, due times, and reminders.
 */

/** Urgency is a rule on the due time, importance is the user's own switch. */
enum class TaskQuadrant { IMPORTANT_URGENT, IMPORTANT, URGENT, SOMEDAY }

/** Lifecycle status of a task. [DONE] is paired with a non-null [TaskRecord.doneUtcMs]. */
enum class TaskStatus(val thai: String) {
  NOT_STARTED("ยังไม่เริ่ม"),
  IN_PROGRESS("กำลังทำ"),
  WAITING_REPLY("รอตอบ"),
  ACCEPTED("รับแล้ว"),
  DONE("เสร็จ"),
}

/**
 * One task. Stays on the device, and goes when deleted or with forget-everything.
 *
 * @property dueUtcMs null = no due time, so never urgent.
 * @property doneUtcMs null = still open (single source of truth for done).
 */
data class TaskRecord(
  val id: String,
  val title: String,
  val dueUtcMs: Long?,
  val important: Boolean,
  val createdUtcMs: Long,
  val doneUtcMs: Long? = null,
  val status: TaskStatus = if (doneUtcMs != null) TaskStatus.DONE else TaskStatus.NOT_STARTED,
  val hasDueTime: Boolean = false,
  val reminderUtcMs: Long? = null,
  val assigneeName: String? = null,
  val assigneePhone: String? = null,
  val code: String? = null,
  val sentChannel: String? = null,
  val sentAppPackage: String? = null,
  val sentUtcMs: Long? = null,
  val replyText: String? = null,
  val replyUtcMs: Long? = null,
  val replyApp: String? = null,
  val remindedBeforeDay: String? = null,
  val remindedDueDay: String? = null,
  val remindedCustomUtcMs: Long? = null,
) {
  val isDelegated: Boolean get() = !assigneeName.isNullOrBlank() || !assigneePhone.isNullOrBlank() || sentUtcMs != null
}

/** Enforces `doneUtcMs` as the single source of truth: `doneUtcMs != null` iff `status == TaskStatus.DONE`. */
fun TaskRecord.normalized(): TaskRecord = when {
  doneUtcMs != null && status != TaskStatus.DONE -> copy(status = TaskStatus.DONE)
  doneUtcMs == null && status == TaskStatus.DONE -> copy(status = TaskStatus.NOT_STARTED)
  else -> this
}

/** Incoming unmatched `#tag` SMS/RCS notification proposed for the user to turn into a task. */
data class TaskProposalRecord(
  val id: String,
  val tag: String,
  val title: String,
  val sender: String,
  val appName: String,
  val createdUtcMs: Long,
)

/** How many open tasks sit in each box. */
data class TaskCounts(val importantUrgent: Int = 0, val important: Int = 0, val urgent: Int = 0, val someday: Int = 0) {
  val total: Int get() = importantUrgent + important + urgent + someday
}

/** Reminder notification ready to fire for one task, plus the mark fields to persist after posting. */
data class TaskReminderFireOutput(
  val taskId: String,
  val title: String,
  val text: String,
  val markBeforeDay: String? = null,
  val markDueDay: String? = null,
  val markCustomUtcMs: Long? = null,
)

/** SQL lives in `TaskStore` (same DB as capture; not thread-safe, callers serialize). [clear] is called by ForgetEverything. */
interface TaskRepository {
  /** Every task, open and done, oldest first. */
  fun all(): List<TaskRecord>
  fun find(id: String): TaskRecord?

  /** Insert, or replace the row with the same id. */
  fun put(record: TaskRecord)
  fun delete(id: String)

  /** Removes done tasks finished before [cutoffUtcMs]; returns how many went. Open tasks are never touched. */
  fun deleteDoneBefore(cutoffUtcMs: Long): Int
  fun clear()

  fun proposals(): List<TaskProposalRecord> = emptyList()
  fun findProposal(id: String): TaskProposalRecord? = null
  fun putProposal(record: TaskProposalRecord) {}
  fun deleteProposal(id: String) {}

  /** Atomically writes [task] and deletes the proposal [proposalId]. */
  fun acceptProposal(proposalId: String, task: TaskRecord) {
    put(task)
    deleteProposal(proposalId)
  }
}

object TaskRules {
  /** Title prefix of the task Haku makes for each person invited to an appointment. */
  const val INVITE_TITLE_PREFIX = "ไปนัด: "

  const val URGENT_WINDOW_MS = 48L * 3_600_000L
  const val KEEP_DONE_MS = 30L * 86_400_000L
  const val MAX_TITLE_CHARS = 200
  const val MAX_REPLY_CHARS = 200
  const val MAX_ASSIGNEE_CHARS = 60
  const val MAX_PHONE_CHARS = 30
  const val CODE_LENGTH = 4
  const val CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
  const val REPLY_WINDOW_MS = 14L * 86_400_000L
  const val WAITING_REMINDER_MINUTE = 9 * 60
  const val REMINDER_LATE_LIMIT_MS = 2L * 3_600_000L
  private const val MIN_MS = 60_000L
  private const val DAY_MS = 86_400_000L
  private const val DAY_MINUTES = 24 * 60
  private val LINE_BREAKS = Regex("[\\r\\n]+")
  private val WHITESPACE = Regex("\\s+")

  /** Due within 48 hours, or already past. */
  fun isUrgent(task: TaskRecord, nowUtcMs: Long): Boolean =
    task.dueUtcMs != null && task.dueUtcMs - nowUtcMs <= URGENT_WINDOW_MS

  fun quadrantOf(task: TaskRecord, nowUtcMs: Long): TaskQuadrant = when {
    task.important && isUrgent(task, nowUtcMs) -> TaskQuadrant.IMPORTANT_URGENT
    task.important -> TaskQuadrant.IMPORTANT
    isUrgent(task, nowUtcMs) -> TaskQuadrant.URGENT
    else -> TaskQuadrant.SOMEDAY
  }

  fun label(quadrant: TaskQuadrant): String = when (quadrant) {
    TaskQuadrant.IMPORTANT_URGENT -> "สำคัญและเร่งด่วน"
    TaskQuadrant.IMPORTANT -> "สำคัญ"
    TaskQuadrant.URGENT -> "เร่งด่วน"
    TaskQuadrant.SOMEDAY -> "ปกติ"
  }

  /** Counts open tasks only. */
  fun counts(tasks: List<TaskRecord>, nowUtcMs: Long): TaskCounts {
    val byBox = tasks.filter { it.doneUtcMs == null }.groupingBy { quadrantOf(it, nowUtcMs) }.eachCount()
    return TaskCounts(
      importantUrgent = byBox[TaskQuadrant.IMPORTANT_URGENT] ?: 0,
      important = byBox[TaskQuadrant.IMPORTANT] ?: 0,
      urgent = byBox[TaskQuadrant.URGENT] ?: 0,
      someday = byBox[TaskQuadrant.SOMEDAY] ?: 0,
    )
  }

  /** Trims, joins lines and caps; blank gives null. */
  fun cleanTitle(raw: String): String? =
    raw.replace(LINE_BREAKS, " ").trim().truncateSafe(MAX_TITLE_CHARS).trim().takeIf { it.isNotEmpty() }

  /** Collapses whitespace/newlines, trims, caps at [MAX_REPLY_CHARS] without splitting surrogate pairs. */
  fun cleanReply(raw: String): String? =
    raw.replace(WHITESPACE, " ").trim().truncateSafe(MAX_REPLY_CHARS).trim().takeIf { it.isNotEmpty() }

  /** Collapses newlines, trims, caps at [MAX_ASSIGNEE_CHARS]; returns null if empty or `"ฉัน"`. */
  fun cleanAssignee(raw: String?): String? =
    raw?.replace(LINE_BREAKS, " ")
      ?.trim()
      ?.truncateSafe(MAX_ASSIGNEE_CHARS)
      ?.trim()
      ?.takeIf { it.isNotEmpty() && it != "ฉัน" }

  /** Trims, keeps optional leading `+` and ASCII digits `0..9`, requires >= 3 digits, caps at [MAX_PHONE_CHARS]. */
  fun cleanPhone(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val plus = if (trimmed.startsWith('+')) "+" else ""
    val digits = trimmed.filter { it in '0'..'9' }
    val cleaned = (plus + digits).take(MAX_PHONE_CHARS)
    return cleaned.takeIf { it.count { c -> c in '0'..'9' } >= 3 }
  }

  fun isValidCode(raw: String?): Boolean =
    raw != null && raw.length == CODE_LENGTH && raw.all { it.uppercaseChar() in CODE_ALPHABET }

  /** Deterministic collision-free 4-char code from [CODE_ALPHABET] not in [existingOpenCodes]. */
  fun generateCode(existingOpenCodes: Set<String>, seed: Long): String {
    val used = existingOpenCodes.mapTo(HashSet(existingOpenCodes.size)) { it.uppercase() }
    var state = seed
    val total = 1 shl (5 * CODE_LENGTH)
    repeat(total) {
      state = state * 6364136223846793005L + 1442695040888963407L
      var v = (state ushr 32) xor state
      val code = buildString(CODE_LENGTH) {
        repeat(CODE_LENGTH) {
          append(CODE_ALPHABET[(v and 0x1FL).toInt()])
          v = v ushr 5
        }
      }
      if (code !in used) return code
    }
    for (i in 0 until total) {
      var x = i
      val code = buildString(CODE_LENGTH) {
        repeat(CODE_LENGTH) {
          append(CODE_ALPHABET[x and 0x1F])
          x = x ushr 5
        }
      }
      if (code !in used) return code
    }
    return CODE_ALPHABET.take(CODE_LENGTH)
  }

  /** The last millisecond of local [day] (`YYYY-MM-DD`). */
  fun dueOfDay(day: String, tzOffsetMinutes: Int): Long =
    localMidnightUtc(day, tzOffsetMinutes) + DAY_MS - 1L

  /** Local [day] at [minuteOfDay] (`0..1439`) in UTC ms, or [dueOfDay] when [minuteOfDay] is null. */
  fun dueOfDayAndMinute(day: String, minuteOfDay: Int?, tzOffsetMinutes: Int): Long =
    if (minuteOfDay == null) {
      dueOfDay(day, tzOffsetMinutes)
    } else {
      localMidnightUtc(day, tzOffsetMinutes) + minuteOfDay.coerceIn(0, DAY_MINUTES - 1) * MIN_MS
    }

  /** The local day a due time falls on. */
  fun dayOf(utcMs: Long, tzOffsetMinutes: Int): String = MemoryFormat.dayOf(utcMs + tzOffsetMinutes * MIN_MS)

  /** Local minute of day `0..1439` for [utcMs]. */
  fun minuteOfDay(utcMs: Long, tzOffsetMinutes: Int): Int {
    val localMs = utcMs + tzOffsetMinutes * MIN_MS
    return (localMs.mod(DAY_MS) / MIN_MS).toInt()
  }

  /** Formats the outgoing delegation or follow-up message body carrying `#[code]`. */
  fun composeSendBody(
    code: String,
    title: String,
    dueUtcMs: Long?,
    hasDueTime: Boolean,
    tzOffsetMinutes: Int,
    followUp: Boolean = false,
  ): String {
    val prefix = if (followUp) "ตามงาน: " else ""
    val duePart = if (dueUtcMs == null) {
      ""
    } else {
      val day = dayOf(dueUtcMs, tzOffsetMinutes)
      val timePart = if (hasDueTime) " ${formatHhMm(minuteOfDay(dueUtcMs, tzOffsetMinutes))}" else ""
      " · ภายใน ${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}$timePart"
    }
    return "#$code $prefix$title$duePart — Haku"
  }

  /**
   * Natural Thai message for FollowSend.dc.html, e.g.
   * "คุณบีครับ รบกวนทำสื่อโปรโมตสินค้าใหม่ ส่งภายใน ศ 20 พ.ย. 17:00 นะครับ ถ้าติดอะไรบอกได้เลย #H7K2"
   */
  fun composeNaturalDraft(
    assigneeName: String?,
    title: String,
    dueUtcMs: Long?,
    hasDueTime: Boolean,
    tzOffsetMinutes: Int,
    code: String,
    followUp: Boolean = false,
  ): String {
    val greet = greeting(assigneeName)
    if (title.startsWith(INVITE_TITLE_PREFIX)) {
      // an invite title already carries day, time and place; it is not work with a deadline
      val event = title.removePrefix(INVITE_TITLE_PREFIX)
      val ask = if (followUp) "ขอตามเรื่องนัด $event ว่าสะดวกมาไหมครับ" else "ขอชวนมาร่วม $event สะดวกไหมครับ"
      return ensureCodeInMessage("$greet$ask ตอบกลับได้เลย", code)
    }
    val verb = if (followUp) "ขออนุญาตตามงาน" else "รบกวน"
    val duePart = if (dueUtcMs == null) {
      ""
    } else {
      val day = dayOf(dueUtcMs, tzOffsetMinutes)
      val timePart = if (hasDueTime) " ${formatHhMm(minuteOfDay(dueUtcMs, tzOffsetMinutes))}" else ""
      " ส่งภายใน ${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}$timePart"
    }
    return ensureCodeInMessage("${greet}${verb}$title$duePart นะครับ ถ้าติดอะไรบอกได้เลย", code)
  }

  private fun greeting(assigneeName: String?): String {
    val cleanName = cleanAssignee(assigneeName)
    return when {
      cleanName == null -> ""
      cleanName.startsWith("คุณ") || cleanName.startsWith("พี่") || cleanName.startsWith("น้อง") -> "${cleanName}ครับ "
      else -> "คุณ${cleanName}ครับ "
    }
  }

  /** Short acknowledgement of a reply the assignee sent, ending with `#[code]`. Sending it never changes the task. */
  fun composeReplyAck(assigneeName: String?, code: String): String =
    ensureCodeInMessage("${greeting(assigneeName)}ได้ครับ ขอบคุณครับ", code)

  /** [body] drafted with [draftCode] but the task stored [storedCode]: swap so the message carries the stored one. */
  fun withStoredCode(body: String, draftCode: String?, storedCode: String?): String {
    val stored = storedCode ?: return body
    val draft = draftCode?.trim()?.uppercase().orEmpty()
    if (draft.isEmpty() || draft == stored.trim().uppercase()) return ensureCodeInMessage(body, stored)
    val token = Regex("""#${Regex.escape(draft)}(?=\s|$)""", RegexOption.IGNORE_CASE)
    return ensureCodeInMessage(body.replace(token, "").replace(Regex("[ \t]{2,}"), " "), stored)
  }

  /** Re-appends `#[code]` at the end if the user deleted it while editing the draft message. */
  fun ensureCodeInMessage(text: String, code: String): String {
    val trimmed = text.trim()
    val cleanCode = code.trim().uppercase()
    if (cleanCode.isEmpty()) return trimmed
    val hasCode = Regex("""(?:^|\s)#${Regex.escape(cleanCode)}(?=\s|$)""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
    return if (hasCode) trimmed else if (trimmed.isEmpty()) "#$cleanCode" else "$trimmed #$cleanCode"
  }

  private val RESCHEDULE_CUES = listOf("ขอเป็น", "เลื่อนเป็น", "เปลี่ยนเป็น", "ส่งวันที่", "เป็นวัน")
  private val THAI_MONTH_MAP = mapOf(
    "ม.ค." to 1, "มกราคม" to 1,
    "ก.พ." to 2, "กุมภาพันธ์" to 2,
    "มี.ค." to 3, "มีนาคม" to 3,
    "เม.ย." to 4, "เมษายน" to 4,
    "พ.ค." to 5, "พฤษภาคม" to 5,
    "มิ.ย." to 6, "มิถุนายน" to 6,
    "ก.ค." to 7, "กรกฎาคม" to 7,
    "ส.ค." to 8, "สิงหาคม" to 8,
    "ก.ย." to 9, "กันยายน" to 9,
    "ต.ค." to 10, "ตุลาคม" to 10,
    "พ.ย." to 11, "พฤศจิกายน" to 11,
    "ธ.ค." to 12, "ธันวาคม" to 12,
  )
  private val DAY_MONTH_REGEX = Regex(
    """(\d{1,2})\s*(ม\.ค\.|ก\.พ\.|มี\.ค\.|เม\.ย\.|พ\.ค\.|มิ\.ย\.|ก\.ค\.|ส\.ค\.|ก\.ย\.|ต\.ค\.|พ\.ย\.|ธ\.ค\.|มกราคม|กุมภาพันธ์|มีนาคม|เมษายน|พฤษภาคม|มิถุนายน|กรกฎาคม|สิงหาคม|กันยายน|ตุลาคม|พฤศจิกายน|ธันวาคม)""",
  )
  private val DAY_ONLY_REGEX = Regex(
    """(?:จันทร์|อังคาร|พุธ|พฤหัสบดี|พฤหัส|ศุกร์|เสาร์|อาทิตย์|วันที่|ขอเป็น|เลื่อนเป็น|เปลี่ยนเป็น|เป็นวัน)\s*(\d{1,2})(?!\d)""",
  )
  private val WEEKDAY_MAP = listOf(
    "อาทิตย์" to 0,
    "จันทร์" to 1,
    "อังคาร" to 2,
    "พุธ" to 3,
    "พฤหัส" to 4,
    "ศุกร์" to 5,
    "เสาร์" to 6,
  )

  /**
   * Detects a reschedule request in [replyText] (e.g. "ขอเป็นจันทร์ 23", "เลื่อนเป็น 23 พ.ย.", "ขอเป็นพรุ่งนี้")
   * and resolves it to `YYYY-MM-DD` relative to [anchorUtcMs]. Returns null if no reschedule cue is present.
   */
  fun parseProposedDueDay(replyText: String?, anchorUtcMs: Long, tzOffsetMinutes: Int): String? {
    val text = replyText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val cueIdx = RESCHEDULE_CUES.mapNotNull { cue -> text.indexOf(cue).takeIf { it >= 0 } }.minOrNull() ?: return null
    val slice = text.substring(cueIdx)
    val anchorDay = dayOf(anchorUtcMs, tzOffsetMinutes)

    if ("พรุ่งนี้" in slice) return plusDays(anchorDay, 1)
    if ("มะรืน" in slice) return plusDays(anchorDay, 2)

    val (ay, am, ad) = anchorDay.split('-').map { it.toInt() }

    DAY_MONTH_REGEX.find(slice)?.let { m ->
      val dayNum = m.groupValues[1].toIntOrNull() ?: return@let
      val monthNum = THAI_MONTH_MAP[m.groupValues[2]] ?: return@let
      val year = if (monthNum < am || (monthNum == am && dayNum < ad)) ay + 1 else ay
      validDayOrNull(year, monthNum, dayNum)?.let { return it }
    }

    DAY_ONLY_REGEX.find(slice)?.let { m ->
      val dayNum = m.groupValues[1].toIntOrNull() ?: return@let
      if (dayNum in 1..31) {
        if (dayNum >= ad) {
          validDayOrNull(ay, am, dayNum)?.let { return it }
        }
        val (ny, nm) = if (am == 12) (ay + 1 to 1) else (ay to am + 1)
        validDayOrNull(ny, nm, dayNum)?.let { return it }
      }
    }

    val targetWeekday = WEEKDAY_MAP.firstOrNull { (name, _) -> name in slice }?.second
    if (targetWeekday != null) {
      val anchorMs = requireNotNull(MemoryFormat.parseUtc("${anchorDay}T00:00:00.000Z"))
      val currentWeekday = (anchorMs.floorDiv(DAY_MS) + 4).mod(7L).toInt()
      val delta = (targetWeekday - currentWeekday).let { if (it <= 0) it + 7 else it }
      return plusDays(anchorDay, delta)
    }

    return null
  }

  private fun validDayOrNull(year: Int, month: Int, day: Int): String? {
    if (month !in 1..12 || day !in 1..31) return null
    val iso = "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    val ms = MemoryFormat.parseUtc("${iso}T00:00:00.000Z") ?: return null
    return iso.takeIf { MemoryFormat.dayOf(ms) == iso }
  }

  /** Computes all task reminders that should fire at [nowUtcMs]. */
  fun dueReminders(
    tasks: List<TaskRecord>,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
  ): List<TaskReminderFireOutput> {
    val today = dayOf(nowUtcMs, tzOffsetMinutes)
    val nineAmTodayUtc = dueOfDayAndMinute(today, WAITING_REMINDER_MINUTE, tzOffsetMinutes)
    val inWaitingWindow = (nowUtcMs - nineAmTodayUtc) in 0L..REMINDER_LATE_LIMIT_MS

    val out = mutableListOf<TaskReminderFireOutput>()
    for (raw in tasks) {
      val task = raw.normalized()
      if (task.doneUtcMs != null) continue

      val customAt = task.reminderUtcMs
      if (customAt != null &&
        task.remindedCustomUtcMs != customAt &&
        (nowUtcMs - customAt) in 0L..REMINDER_LATE_LIMIT_MS
      ) {
        val customText = task.assigneeName?.let { "รอ $it ตอบ" }
          ?: task.dueUtcMs?.let { dueMs ->
            val d = dayOf(dueMs, tzOffsetMinutes)
            "กำหนด ${ThaiDateFormat.shortWeekday(d)} ${ThaiDateFormat.shortDate(d)}"
          }
          ?: "ถึงเวลาเตือนที่ตั้งไว้"
        out += TaskReminderFireOutput(
          taskId = task.id,
          title = "เตือนงาน: ${task.title}",
          text = customText,
          markCustomUtcMs = customAt,
        )
      }

      if (inWaitingWindow && task.status == TaskStatus.WAITING_REPLY && task.dueUtcMs != null) {
        val dueDay = dayOf(task.dueUtcMs, tzOffsetMinutes)
        val beforeDay = plusDays(dueDay, -1)
        val assignee = task.assigneeName ?: "ผู้รับ"
        if (today == beforeDay && task.remindedBeforeDay != today) {
          out += TaskReminderFireOutput(
            taskId = task.id,
            title = "พรุ่งนี้ครบกำหนดงานที่รอตอบ",
            text = "${task.title} · รอ $assignee ตอบ",
            markBeforeDay = today,
          )
        } else if (today == dueDay && task.remindedDueDay != today) {
          out += TaskReminderFireOutput(
            taskId = task.id,
            title = "วันนี้ครบกำหนดงานที่รอตอบ",
            text = "${task.title} · รอ $assignee ตอบ",
            markDueDay = today,
          )
        }
      }
    }
    return out
  }

  /**
   * Next UTC wake-up instant across all open tasks, or null if none scheduled. An unfired reminder that is
   * at most [REMINDER_LATE_LIMIT_MS] in the past counts as due now (now + 1) so it still fires.
   */
  fun nextReminderWakeUtcMs(
    tasks: List<TaskRecord>,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
  ): Long? {
    var earliest: Long? = null
    fun consider(raw: Long) {
      val ts = if (raw <= nowUtcMs && nowUtcMs - raw <= REMINDER_LATE_LIMIT_MS) nowUtcMs + 1L else raw
      if (ts > nowUtcMs && (earliest == null || ts < earliest!!)) {
        earliest = ts
      }
    }

    for (raw in tasks) {
      val task = raw.normalized()
      if (task.doneUtcMs != null) continue

      val customAt = task.reminderUtcMs
      if (customAt != null && task.remindedCustomUtcMs != customAt) {
        consider(customAt)
      }

      if (task.status == TaskStatus.WAITING_REPLY && task.dueUtcMs != null) {
        val dueDay = dayOf(task.dueUtcMs, tzOffsetMinutes)
        val beforeDay = plusDays(dueDay, -1)
        if (task.remindedBeforeDay != beforeDay) {
          consider(dueOfDayAndMinute(beforeDay, WAITING_REMINDER_MINUTE, tzOffsetMinutes))
        }
        if (task.remindedDueDay != dueDay) {
          consider(dueOfDayAndMinute(dueDay, WAITING_REMINDER_MINUTE, tzOffsetMinutes))
        }
      }
    }
    return earliest
  }

  private fun localMidnightUtc(day: String, tzOffsetMinutes: Int): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } - tzOffsetMinutes * MIN_MS

  private fun plusDays(day: String, n: Int): String =
    MemoryFormat.dayOf(requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } + n * DAY_MS)

  private fun formatHhMm(minuteOfDay: Int): String {
    val m = minuteOfDay.coerceIn(0, DAY_MINUTES - 1)
    return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
  }

  private fun String.truncateSafe(maxChars: Int): String =
    take(maxChars).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
}
