package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.memory.MemoryFormat

data class NewAppointmentDraft(
  val title: String = "",
  val day: String,
  val allDay: Boolean = false,
  val startMinute: Int = NewAppointment.DEFAULT_START_MINUTE,
  val endMinute: Int = NewAppointment.DEFAULT_END_MINUTE,
  val location: String = "",
  val importance: AppointmentImportance = AppointmentImportance.NORMAL,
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
  const val MINUTES_PER_DAY = 24 * 60
  const val MAX_START_MINUTE = 24 * 60 - 1
  private const val MIN_MS = 60_000L
  private const val DAY_MS = 86_400_000L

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

  fun canSave(draft: NewAppointmentDraft): Boolean {
    if (draft.title.isBlank()) return false
    if (MemoryFormat.parseUtc("${draft.day}T00:00:00.000Z") == null) return false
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

  fun formatMinute(minute: Int): String {
    val clamped = minute.coerceIn(0, MINUTES_PER_DAY)
    return "${(clamped / 60).toString().padStart(2, '0')}:${(clamped % 60).toString().padStart(2, '0')}"
  }
}
