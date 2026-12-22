package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus

enum class AppointmentRepeat { NONE, DAILY, WEEKLY, MONTHLY, YEARLY }

data class Invitee(
  val name: String,
  val phone: String? = null,
  val email: String? = null,
)

data class AppointmentInviteUi(
  val taskId: String,
  val assigneeName: String,
  val statusText: String,
)

data class NewAppointmentDraft(
  val title: String = "",
  val day: String,
  val allDay: Boolean = false,
  val startMinute: Int = NewAppointment.DEFAULT_START_MINUTE,
  val endMinute: Int = NewAppointment.DEFAULT_END_MINUTE,
  val location: String = "",
  val importance: AppointmentImportance = AppointmentImportance.NORMAL,
  val repeat: AppointmentRepeat = AppointmentRepeat.NONE,
  val repeatUntilDay: String? = null,
  val reminderMinutes: Int? = NewAppointment.DEFAULT_REMINDER_MINUTES,
  val invitees: List<Invitee> = emptyList(),
  val note: String = "",
)

data class AppointmentTimeOutput(
  val startUtcMs: Long,
  val endUtcMs: Long,
)

/** Pure defaults, validation, and local-to-UTC conversions for creating a phone-calendar appointment. */
object NewAppointment {
  const val DEFAULT_START_MINUTE = 9 * 60
  const val DEFAULT_END_MINUTE = 10 * 60
  const val DEFAULT_DURATION_MINUTES = 60
  const val DEFAULT_REMINDER_MINUTES = 30
  const val MINUTES_PER_DAY = 24 * 60
  const val MAX_START_MINUTE = 24 * 60 - 1
  private const val MIN_MS = 60_000L
  private const val DAY_MS = 86_400_000L
  private const val MAX_REPLY_PREVIEW_CHARS = 40

  fun defaultDay(visibleWeekDays: List<String>, today: String): String =
    if (today in visibleWeekDays) today else visibleWeekDays.firstOrNull() ?: today

  fun defaultTimes(
    day: String,
    today: String,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
  ): Pair<Int, Int> {
    if (day != today) return DEFAULT_START_MINUTE to DEFAULT_END_MINUTE
    val nowMinuteOfDay = ((nowUtcMs + tzOffsetMinutes * MIN_MS).mod(DAY_MS) / MIN_MS).toInt()
    val startMinute = ((nowMinuteOfDay / 60) + 1).coerceAtMost(23) * 60
    val endMinute = (startMinute + DEFAULT_DURATION_MINUTES).coerceAtMost(MINUTES_PER_DAY)
    return startMinute to endMinute
  }

  fun defaultDraft(
    day: String,
    today: String,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
  ): NewAppointmentDraft {
    val (startMinute, endMinute) = defaultTimes(day, today, nowUtcMs, tzOffsetMinutes)
    return NewAppointmentDraft(
      day = day,
      startMinute = startMinute,
      endMinute = endMinute,
    )
  }

  fun moveStart(draft: NewAppointmentDraft, newStartMinute: Int): NewAppointmentDraft {
    val clampedStart = newStartMinute.coerceIn(0, MAX_START_MINUTE)
    val duration = (draft.endMinute - draft.startMinute).takeIf { it > 0 } ?: DEFAULT_DURATION_MINUTES
    val endMinute = (clampedStart + duration).coerceAtMost(MINUTES_PER_DAY)
    return draft.copy(startMinute = clampedStart, endMinute = endMinute)
  }

  fun isUntilBeforeDay(draft: NewAppointmentDraft): Boolean {
    if (draft.repeat == AppointmentRepeat.NONE) return false
    val untilDay = draft.repeatUntilDay ?: return false
    val dayMs = MemoryFormat.parseUtc("${draft.day}T00:00:00.000Z") ?: return false
    val untilMs = MemoryFormat.parseUtc("${untilDay}T00:00:00.000Z") ?: return true
    return untilMs < dayMs
  }

  fun canSave(draft: NewAppointmentDraft): Boolean {
    if (draft.title.isBlank()) return false
    if (MemoryFormat.parseUtc("${draft.day}T00:00:00.000Z") == null) return false
    if (isUntilBeforeDay(draft)) return false
    return draft.allDay || (
      draft.startMinute in 0 until MINUTES_PER_DAY &&
        draft.endMinute in 1..MINUTES_PER_DAY &&
        draft.endMinute > draft.startMinute
      )
  }

  fun toUtcRange(draft: NewAppointmentDraft, tzOffsetMinutes: Int): AppointmentTimeOutput? {
    val utcMidnight = MemoryFormat.parseUtc("${draft.day}T00:00:00.000Z") ?: return null
    val dayStartUtc = utcMidnight - tzOffsetMinutes * MIN_MS
    if (draft.allDay) {
      return AppointmentTimeOutput(
        startUtcMs = dayStartUtc,
        endUtcMs = dayStartUtc + DAY_MS,
      )
    }
    if (draft.startMinute !in 0 until MINUTES_PER_DAY ||
      draft.endMinute !in 1..MINUTES_PER_DAY ||
      draft.endMinute <= draft.startMinute
    ) {
      return null
    }
    return AppointmentTimeOutput(
      startUtcMs = dayStartUtc + draft.startMinute * MIN_MS,
      endUtcMs = dayStartUtc + draft.endMinute * MIN_MS,
    )
  }

  fun rrule(draft: NewAppointmentDraft, tzOffsetMinutes: Int): String? {
    if (draft.repeat == AppointmentRepeat.NONE) return null
    val base = "FREQ=${draft.repeat.name}"
    val untilDay = draft.repeatUntilDay ?: return base
    val localEndUtc = MemoryFormat.parseUtc("${untilDay}T23:59:59.000Z") ?: return null
    val untilUtcMs = localEndUtc - tzOffsetMinutes * MIN_MS
    val iso = MemoryFormat.formatUtc(untilUtcMs)
    val compact = iso.substring(0, 19).replace("-", "").replace(":", "") + "Z"
    return "$base;UNTIL=$compact"
  }

  fun duration(startUtcMs: Long, endUtcMs: Long, allDay: Boolean): String {
    if (allDay) return "P1D"
    val minutes = ((endUtcMs - startUtcMs) / MIN_MS).coerceAtLeast(1L)
    return "PT${minutes}M"
  }

  fun addInvitee(
    draft: NewAppointmentDraft,
    name: String,
    phone: String? = null,
    email: String? = null,
  ): NewAppointmentDraft {
    val cleanName = name.trim()
    val trimmedPhone = phone?.trim()?.takeIf { it.isNotEmpty() }
    val trimmedEmail = email?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanName.isEmpty() && trimmedPhone == null && trimmedEmail == null) return draft
    val normalizedPhone = TaskRules.cleanPhone(trimmedPhone)
    if (normalizedPhone != null && draft.invitees.any { TaskRules.cleanPhone(it.phone) == normalizedPhone }) {
      return draft
    }
    if (trimmedEmail != null && draft.invitees.any { it.email?.trim()?.equals(trimmedEmail, ignoreCase = true) == true }) {
      return draft
    }
    val added = Invitee(
      name = cleanName.ifEmpty { trimmedPhone ?: trimmedEmail.orEmpty() },
      phone = trimmedPhone,
      email = trimmedEmail,
    )
    return draft.copy(invitees = draft.invitees + added)
  }

  fun inviteTaskTitle(draft: NewAppointmentDraft): String {
    val cleanTitle = draft.title.trim()
    val dayPart = "${ThaiDateFormat.shortWeekday(draft.day)} ${ThaiDateFormat.shortDate(draft.day)}"
    val timePart = if (draft.allDay) "ทั้งวัน" else formatMinute(draft.startMinute)
    val locPart = draft.location.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
    return "${TaskRules.INVITE_TITLE_PREFIX}$cleanTitle · $dayPart $timePart$locPart"
  }

  fun inviteStatusText(task: TaskRecord): String {
    val reply = task.replyText?.trim()?.takeIf { it.isNotEmpty() }
    if (reply != null) {
      val snippet = reply.take(MAX_REPLY_PREVIEW_CHARS).let {
        if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it
      }
      return "ตอบแล้ว: $snippet"
    }
    return when {
      task.sentUtcMs != null && task.status == TaskStatus.ACCEPTED -> "ตอบแล้ว"
      task.sentUtcMs != null -> inviteChannelLabel(task.sentChannel)?.let { "ส่งทาง $it แล้ว รอตอบ" } ?: "ส่งแล้ว รอตอบ"
      else -> "ยังไม่ส่ง"
    }
  }

  private fun inviteChannelLabel(sentChannel: String?): String? = when (sentChannel?.trim()?.uppercase()) {
    "SMS", "RCS", "SMS/RCS" -> "SMS"
    "LINE" -> "LINE"
    "MAIL" -> "อีเมล"
    else -> null
  }

  fun formatMinute(minute: Int): String {
    val clamped = minute.coerceIn(0, MINUTES_PER_DAY)
    return "${(clamped / 60).toString().padStart(2, '0')}:${(clamped % 60).toString().padStart(2, '0')}"
  }
}
