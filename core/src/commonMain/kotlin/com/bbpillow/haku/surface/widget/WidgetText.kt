package com.bbpillow.haku.surface.widget

import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRules

/** "ผ่านไปแล้ว {pct}% ของปี · เหลืออีก {daysLeft} วัน". Today counts as passed. */
data class YearProgress(val year: Int, val pct: Int, val daysLeft: Int) {
  val passedText: String get() = "ผ่านไปแล้ว $pct% ของปี"
  val leftText: String get() = "เหลืออีก $daysLeft วัน"
}

/** One calendar month for the widget. [weeks] rows start on Sunday; 0 = blank cell. */
data class MonthGrid(
  val monthName: String,
  val weeks: List<List<Int>>,
  val todayDay: Int,
  val eventDays: Set<Int>,
  /** Days from today to month end with nothing in the calendar. */
  val freeDays: Int,
)

/** One day of the week strip. */
data class WeekCell(val weekday: String, val day: Int, val epochDay: Long, val isToday: Boolean)

/** The "นัดถัดไป" widget lines; [line] and [more] null = hidden. */
data class NextAppointmentText(val title: String, val line: String?, val more: String?)

data class AppointmentSlot(val startUtcMs: Long, val endUtcMs: Long?, val title: String)

/** What the task widget shows: one box, or all four counts. */
sealed interface TaskWidgetChoice {
  data object All : TaskWidgetChoice
  data class One(val quadrant: TaskQuadrant) : TaskWidgetChoice
}

/** Pure text and date maths for the home-screen widgets. No data access. */
object WidgetText {
  const val ALL_FIELDS = "ALL"
  private const val DAY_MS = 86_400_000L
  private const val MIN_MS = 60_000L
  private val MONTHS = listOf(
    "มกราคม", "กุมภาพันธ์", "มีนาคม", "เมษายน", "พฤษภาคม", "มิถุนายน",
    "กรกฎาคม", "สิงหาคม", "กันยายน", "ตุลาคม", "พฤศจิกายน", "ธันวาคม",
  )
  private val WEEKDAYS = listOf("อา", "จ", "อ", "พ", "พฤ", "ศ", "ส")

  fun epochDayOf(nowUtcMs: Long, tzOffsetMinutes: Int): Long = (nowUtcMs + tzOffsetMinutes * MIN_MS).floorDiv(DAY_MS)

  private fun civil(epochDay: Long): Triple<Int, Int, Int> {
    val (y, m, d) = MemoryFormat.dayOf(epochDay * DAY_MS).split("-").map { it.toInt() }
    return Triple(y, m, d)
  }

  /** Days since 1970-01-01 of a civil date (Hinnant). */
  fun epochDayOf(year: Int, month: Int, day: Int): Long {
    val y = if (month <= 2) year - 1 else year
    val era = y.floorDiv(400)
    val yoe = y - era * 400
    val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146_097L + doe - 719_468L
  }

  /** 0 = Sunday. 1970-01-01 was a Thursday. */
  fun weekdayOf(epochDay: Long): Int = (epochDay + 4).mod(7L).toInt()

  fun daysInMonth(year: Int, month: Int): Int =
    (epochDayOf(if (month == 12) year + 1 else year, if (month == 12) 1 else month + 1, 1) - epochDayOf(year, month, 1)).toInt()

  fun yearProgress(nowUtcMs: Long, tzOffsetMinutes: Int): YearProgress {
    val today = epochDayOf(nowUtcMs, tzOffsetMinutes)
    val year = civil(today).first
    val first = epochDayOf(year, 1, 1)
    val length = (epochDayOf(year + 1, 1, 1) - first).toInt()
    val passed = (today - first).toInt() + 1
    return YearProgress(year, passed * 100 / length, length - passed)
  }

  /** The seven days of this week, Sunday first. */
  fun weekCells(nowUtcMs: Long, tzOffsetMinutes: Int): List<WeekCell> {
    val today = epochDayOf(nowUtcMs, tzOffsetMinutes)
    val sunday = today - weekdayOf(today)
    return (0 until 7).map { i ->
      val e = sunday + i
      WeekCell(WEEKDAYS[i], civil(e).third, e, e == today)
    }
  }

  /**
   * Local epoch days an event touches. All-day events are stored at UTC midnight, so they ignore the zone; the end is
   * exclusive (an event ending exactly at midnight does not touch the next day).
   */
  fun daysOf(startUtcMs: Long, endUtcMs: Long, allDay: Boolean, tzOffsetMinutes: Int): LongRange {
    val offset = if (allDay) 0 else tzOffsetMinutes
    val first = (startUtcMs + offset * MIN_MS).floorDiv(DAY_MS)
    val last = (maxOf(startUtcMs, endUtcMs - 1) + offset * MIN_MS).floorDiv(DAY_MS)
    return first..last
  }

  /** [eventEpochDays] = every local day that has an event. */
  fun monthGrid(nowUtcMs: Long, tzOffsetMinutes: Int, eventEpochDays: Set<Long>): MonthGrid {
    val today = epochDayOf(nowUtcMs, tzOffsetMinutes)
    val (year, month, todayDay) = civil(today)
    val first = epochDayOf(year, month, 1)
    val length = daysInMonth(year, month)
    val cells = List(weekdayOf(first)) { 0 } + (1..length).toList()
    val weeks = cells.chunked(7).map { it + List(7 - it.size) { 0 } }
    val events = (1..length).filter { (first + it - 1) in eventEpochDays }.toSet()
    return MonthGrid(MONTHS[month - 1], weeks, todayDay, events, (todayDay..length).count { it !in events })
  }

  /** The first appointment not yet ended, and how many come after it today. */
  fun nextAppointment(todays: List<AppointmentSlot>, nowUtcMs: Long, tzOffsetMinutes: Int): NextAppointmentText {
    val ahead = todays.sortedBy { it.startUtcMs }.filter { (it.endUtcMs ?: it.startUtcMs) > nowUtcMs }
    val next = ahead.firstOrNull() ?: return NextAppointmentText("วันนี้ไม่มีนัดแล้ว", null, null)
    val hhmm = MemoryFormat.formatUtc(next.startUtcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)
    val rest = ahead.size - 1
    return NextAppointmentText("นัดถัดไป", "$hhmm · ${next.title}", if (rest > 0) "อีก $rest นัดวันนี้" else null)
  }

  /** One saved quadrant name picks that box; anything else (ALL, the CSV default, junk) is all four. */
  fun taskChoice(fields: String): TaskWidgetChoice =
    TaskQuadrant.entries.firstOrNull { it.name == fields.trim() }?.let { TaskWidgetChoice.One(it) } ?: TaskWidgetChoice.All

  fun taskTitle(quadrant: TaskQuadrant, count: Int): String = "${TaskRules.label(quadrant)} $count"
}
