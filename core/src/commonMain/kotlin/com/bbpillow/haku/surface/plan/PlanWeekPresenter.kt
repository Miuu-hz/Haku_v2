package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.action.PendingOfferRepository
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

/** Aggregates a Monday–Sunday local week of appointments, open due tasks, and active offers. */
class PlanWeekPresenter(
  private val events: CaptureEventRepository,
  private val tasks: TaskRepository,
  private val offers: PendingOfferRepository,
  private val tzOffsetMinutes: Int,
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

    val days = weekDays.map { day ->
      val dayStartUtc = dayStartUtc(day)
      val appointmentItems = events.appointmentsOfDay(dayStartUtc).map { event ->
        PlanCalendarItem(
          id = event.id,
          kind = PlanItemKind.APPOINTMENT,
          title = event.appointmentTitle(),
          timeText = hhmm(event.timeUtcMs),
          tone = PlanItemTone.NORMAL,
        )
      }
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
          timeText = if (offer.allDay) "ทั้งวัน" else hhmm(offer.startUtcMs),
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

  private fun dayStartUtc(day: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } - tzOffsetMinutes * MIN_MS

  private fun hhmm(utcMs: Long): String =
    MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)

  private companion object {
    const val DAYS_IN_WEEK = 7
    const val MIN_MS = 60_000L
    const val DAY_MS = 86_400_000L
  }
}
