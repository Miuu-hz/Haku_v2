package com.bbpillow.haku.surface.note

import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat

/** One recent local day on the Note hub screen. */
data class NoteDayRow(
  val day: String,
  val dateLabel: String,
  val lineCount: Int,
  val preview: String?,
)

/** State for the Note hub screen, newest day first. */
data class NotesUiState(
  val days: List<NoteDayRow>,
)

/** Builds the recent-days note summary from [DiaryComposer] without touching Android APIs. */
class NotesPresenter(
  private val diary: DiaryComposer,
  private val tzOffsetMinutes: Int,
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
    return NotesUiState(days = days)
  }

  private fun plusDays(day: String, n: Int): String =
    MemoryFormat.dayOf(requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } + n * DAY_MS)

  companion object {
    const val RECENT_DAYS = 7
    private const val MIN_MS = 60_000L
    private const val DAY_MS = 86_400_000L
  }
}
