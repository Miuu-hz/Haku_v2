package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.appointmentTitle
import com.bbpillow.haku.capture.appointmentsOfDay
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules

enum class PlanItemKind { APPOINTMENT, TASK, OFFER }

enum class PlanItemTone { URGENT, IMPORTANT, NORMAL, OFFERED }

data class PlanCalendarItem(
  val id: String,
  val kind: PlanItemKind,
  val title: String,
  val timeText: String?,
  val tone: PlanItemTone,
  val isOverdue: Boolean = false,
  val isImportant: Boolean = false,
)

data class PlanDayUi(
  val day: String,
  val weekday: String,
  val dayOfMonth: Int,
  val isToday: Boolean,
  val items: List<PlanCalendarItem>,
)

data class PlanWeekCounts(
  val urgent: Int = 0,
  val important: Int = 0,
  val normal: Int = 0,
  val offered: Int = 0,
)

data class PlanWeekUiState(
  val rangeLabel: String,
  val weekOffset: Int,
  val days: List<PlanDayUi>,
  val counts: PlanWeekCounts,
)

/**
 * Aggregates a Monday–Sunday local week of appointments, open due tasks, and active offers. Capture stores appointments
 * only up to tomorrow, so from today on the shown week also reads [calendar] live; those rows are drawn and never stored.
 */
class PlanWeekPresenter(
  private val events: CaptureEventRepository,
  private val tasks: TaskRepository,
  private val offers: PendingOfferRepository,
  private val tzOffsetMinutes: Int,
  /** The phone calendar between two UTC times; empty when the user has not allowed it or turned capture off. */
  private val calendar: (fromUtcMs: Long, toUtcMs: Long) -> List<CalendarRowInput> = { _, _ -> emptyList() },
) {
  fun load(nowUtcMs: Long, weekOffset: Int = 0): PlanWeekUiState {
    val today = MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
    val todayMidnightUtc = requireNotNull(MemoryFormat.parseUtc("${today}T00:00:00.000Z")) { "bad day: $today" }
    val epochDay = todayMidnightUtc.floorDiv(DAY_MS)
    // 1970-01-01 (epochDay 0) was Thursday: (epochDay + 3) mod 7 gives 0 for Monday..6 for Sunday.
    val mondayOffset = -((epochDay + 3).mod(7L).toInt()) + weekOffset * 7
    val weekDays = (0 until DAYS_IN_WEEK).map { i ->
      MemoryFormat.dayOf(todayMidnightUtc + (mondayOffset + i) * DAY_MS)
    }

    val openDueTasksByDay = tasks.all()
      .filter { it.doneUtcMs == null && it.dueUtcMs != null }
      .sortedWith(compareBy<TaskRecord>({ it.dueUtcMs!! }, { it.createdUtcMs }))
      .groupBy { TaskRules.dayOf(it.dueUtcMs!!, tzOffsetMinutes) }

    val activeOffersByDay = offers.active(nowUtcMs)
      .groupBy { MemoryFormat.dayOf(it.startUtcMs + tzOffsetMinutes * MIN_MS) }

    val weekStartUtc = dayStartUtc(weekDays.first())
    val rowsByDay = calendar(weekStartUtc, weekStartUtc + DAYS_IN_WEEK * DAY_MS)
      .filter { !it.canceled && !it.declined && !it.title.isNullOrBlank() }
      .flatMap { row -> daysOf(row).map { it to row } }
      .groupBy({ it.first }, { it.second })

    val days = weekDays.map { day ->
      val dayStartUtc = dayStartUtc(day)
      val stored = events.appointmentsOfDay(dayStartUtc).map { Triple(it.id, it.timeUtcMs, it.appointmentTitle()) }
      // past days are what the diary kept: a line the user deleted there does not come back from the calendar
      val live = if (day < today) emptyList() else rowsByDay[day].orEmpty()
      val timed = (stored + live.filter { !it.allDay }.map { Triple("cal-${it.eventId}-${it.beginUtcMs}", it.beginUtcMs, it.title!!.trim()) })
        .distinctBy { it.second to it.third }
        .sortedBy { it.second }
      val appointmentItems = live.filter { it.allDay }.map { appointment("cal-${it.eventId}-$day", it.title!!.trim(), ALL_DAY) } +
        timed.map { (id, startUtcMs, title) -> appointment(id, title, hhmm(startUtcMs)) }
      val taskItems = openDueTasksByDay[day].orEmpty().map { task ->
        val tone = when (TaskRules.quadrantOf(task, nowUtcMs)) {
          TaskQuadrant.IMPORTANT_URGENT, TaskQuadrant.URGENT -> PlanItemTone.URGENT
          TaskQuadrant.IMPORTANT -> PlanItemTone.IMPORTANT
          TaskQuadrant.SOMEDAY -> PlanItemTone.NORMAL
        }
        PlanCalendarItem(
          id = task.id,
          kind = PlanItemKind.TASK,
          title = task.title,
          timeText = null,
          tone = tone,
          isOverdue = task.dueUtcMs!! < nowUtcMs,
          isImportant = task.important,
        )
      }
      val offerItems = activeOffersByDay[day].orEmpty().map { offer ->
        PlanCalendarItem(
          id = offer.id,
          kind = PlanItemKind.OFFER,
          title = offer.title,
          timeText = if (offer.allDay) ALL_DAY else hhmm(offer.startUtcMs),
          tone = PlanItemTone.OFFERED,
        )
      }

      PlanDayUi(
        day = day,
        weekday = ThaiDateFormat.shortWeekday(day),
        dayOfMonth = day.takeLast(2).toInt(),
        isToday = day == today,
        items = appointmentItems + taskItems + offerItems,
      )
    }

    val monDay = weekDays.first()
    val sunDay = weekDays.last()
    val rangeLabel = if (monDay.substring(0, 7) == sunDay.substring(0, 7)) {
      "${monDay.takeLast(2).toInt()}–${sunDay.takeLast(2).toInt()} ${ThaiDateFormat.shortDate(sunDay).substringAfter(' ')}"
    } else {
      "${ThaiDateFormat.shortDate(monDay)} – ${ThaiDateFormat.shortDate(sunDay)}"
    }

    val allItems = days.flatMap { it.items }
    val counts = PlanWeekCounts(
      urgent = allItems.count { it.tone == PlanItemTone.URGENT },
      important = allItems.count { it.tone == PlanItemTone.IMPORTANT },
      normal = allItems.count { it.tone == PlanItemTone.NORMAL },
      offered = allItems.count { it.tone == PlanItemTone.OFFERED },
    )

    return PlanWeekUiState(
      rangeLabel = rangeLabel,
      weekOffset = weekOffset,
      days = days,
      counts = counts,
    )
  }

  private fun appointment(id: String, title: String, timeText: String) =
    PlanCalendarItem(id, PlanItemKind.APPOINTMENT, title, timeText, PlanItemTone.NORMAL)

  /** The local days a row is drawn on. All-day rows are stored as UTC midnights, end exclusive, and cover each of their days. */
  private fun daysOf(row: CalendarRowInput): List<String> {
    if (!row.allDay) return listOf(MemoryFormat.dayOf(row.beginUtcMs + tzOffsetMinutes * MIN_MS))
    val count = ((row.endUtcMs - row.beginUtcMs) / DAY_MS).coerceIn(1, MAX_ALL_DAY_DAYS)
    return (0 until count).map { MemoryFormat.dayOf(row.beginUtcMs + it * DAY_MS) }
  }

  private fun dayStartUtc(day: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } - tzOffsetMinutes * MIN_MS

  private fun hhmm(utcMs: Long): String =
    MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)

  private companion object {
    const val DAYS_IN_WEEK = 7
    const val MAX_ALL_DAY_DAYS = 366L
    const val ALL_DAY = "ทั้งวัน"
    const val MIN_MS = 60_000L
    const val DAY_MS = 86_400_000L
  }
}
