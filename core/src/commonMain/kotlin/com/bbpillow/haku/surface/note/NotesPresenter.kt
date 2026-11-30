package com.bbpillow.haku.surface.note

import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.appointmentsOfDay
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules

/** One recent local day on the Note hub screen. */
data class NoteDayRow(
  val day: String,
  val dateLabel: String,
  val lineCount: Int,
  val preview: String?,
)

/** One diary line that matched a search, with the day it belongs to. */
data class NoteSearchHit(val day: String, val dateLabel: String, val line: String)

/**
 * State for the Note hub screen, newest day first. [todayLineCount] = today's real diary lines.
 * [openTaskCount] / [importantNotUrgentCount] = open tasks, and those in the important-not-urgent box.
 * [weekAppointmentCount] = calendar appointments from Monday to Sunday of the current local week.
 */
data class NotesUiState(
  val days: List<NoteDayRow>,
  val todayLineCount: Int = 0,
  val openTaskCount: Int = 0,
  val importantNotUrgentCount: Int = 0,
  val weekAppointmentCount: Int = 0,
)

/** Builds the recent-days note summary from [DiaryComposer] without touching Android APIs. */
class NotesPresenter(
  private val diary: DiaryComposer,
  private val tzOffsetMinutes: Int,
  /** Null only in tests that predate it. */
  private val tasks: TaskRepository? = null,
  /** Null only in tests that predate it. */
  private val events: CaptureEventRepository? = null,
) {
  fun load(nowUtcMs: Long): NotesUiState {
    val today = MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
    val days = (0 until RECENT_DAYS).map { offset ->
      val day = plusDays(today, -offset)
      val records = diary.readDay(day, tzOffsetMinutes)
      val dateLabel = when (offset) {
        0 -> "วันนี้ · ${ThaiDateFormat.shortDate(day)}"
        1 -> "เมื่อวาน · ${ThaiDateFormat.shortDate(day)}"
        else -> "${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}"
      }
      NoteDayRow(
        day = day,
        dateLabel = dateLabel,
        lineCount = records.size,
        preview = records.firstOrNull()?.text,
      )
    }
    val counts = TaskRules.counts(tasks?.all().orEmpty(), nowUtcMs)
    return NotesUiState(
      days = days,
      todayLineCount = days.first().lineCount,
      openTaskCount = counts.total,
      importantNotUrgentCount = counts.important,
      weekAppointmentCount = weekAppointments(today),
    )
  }

  /**
   * Diary lines of the last [SEARCH_DAYS] days containing [query] (case-insensitive), newest first, at most [MAX_HITS].
   * ponytail: re-reads each day's file per keystroke batch; add an index if the window grows.
   */
  fun search(query: String, nowUtcMs: Long): List<NoteSearchHit> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val today = MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
    return (0 until SEARCH_DAYS).asSequence()
      .map { plusDays(today, -it) }
      .flatMap { day ->
        val label = "${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}"
        diary.readDay(day, tzOffsetMinutes).asSequence()
          .filter { it.text.contains(q, ignoreCase = true) }
          .map { NoteSearchHit(day, label, it.text) }
      }
      .take(MAX_HITS)
      .toList()
  }

  /** Appointments from Monday to Sunday of the week holding [today]. */
  private fun weekAppointments(today: String): Int {
    val repo = events ?: return 0
    val todayMs = requireNotNull(MemoryFormat.parseUtc("${today}T00:00:00.000Z")) { "bad day: $today" }
    // epoch day 0 (1970-01-01) was a Thursday, so +3 makes Monday 0
    val sinceMonday = (((todayMs / DAY_MS) + 3) % 7).toInt()
    val mondayLocalMs = todayMs - sinceMonday * DAY_MS
    return (0 until 7).sumOf { repo.appointmentsOfDay(mondayLocalMs + it * DAY_MS - tzOffsetMinutes * MIN_MS).size }
  }

  private fun plusDays(day: String, n: Int): String =
    MemoryFormat.dayOf(requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } + n * DAY_MS)

  companion object {
    const val RECENT_DAYS = 7
    const val SEARCH_DAYS = 30
    const val MAX_HITS = 20
    private const val MIN_MS = 60_000L
    private const val DAY_MS = 86_400_000L
  }
}
