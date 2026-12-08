package com.bbpillow.haku.surface.widget

import com.bbpillow.haku.language.ThaiDateFormat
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

/** Detailed year progress for compact (2x2) and wide (4x1) year widgets. */
data class YearProgressDetail(
  val year: Int,
  val pctTenths: Int,
  val passedDays: Int,
  val daysLeft: Int,
  val quarter: Int,
  val weekOfYear: Int,
) {
  val pctText: String get() = "${pctTenths / 10}.${pctTenths % 10}%"
  val compactPassedText: String get() = "ผ่านมา $passedDays วัน"
  val wideMetaText: String get() = "ผ่านไปแล้ว $passedDays วัน · ไตรมาส $quarter · สัปดาห์ที่ $weekOfYear"
  val leftText: String get() = "เหลืออีก $daysLeft วัน"
}

/** Detailed card model for the "นัดถัดไป" 3x2 widget. */
data class NextAppointmentCard(
  val hasAppointment: Boolean,
  val countdownText: String?,
  val title: String,
  val timePlaceText: String?,
  val remainingText: String?,
)

/** Formatted task due label and overdue flag for the 2x2 task widget. */
data class TaskDueDisplay(val text: String?, val isOverdue: Boolean)

/** One day cell in the 5-week calendar widget. */
data class FiveWeekCell(val epochDay: Long, val day: Int, val isToday: Boolean, val isPast: Boolean)

/** Five-week calendar grid starting on the Sunday of the current week. */
data class FiveWeekGrid(
  val rangeLabel: String,
  val weeks: List<List<FiveWeekCell>>,
  val startEpochDay: Long,
  val endEpochDay: Long,
)

data class AppointmentSlot(
  val startUtcMs: Long,
  val endUtcMs: Long?,
  val title: String,
  val location: String? = null,
)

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

  fun yearProgressDetail(nowUtcMs: Long, tzOffsetMinutes: Int): YearProgressDetail {
    val today = epochDayOf(nowUtcMs, tzOffsetMinutes)
    val (year, month, _) = civil(today)
    val first = epochDayOf(year, 1, 1)
    val length = (epochDayOf(year + 1, 1, 1) - first).toInt()
    val passed = (today - first).toInt() + 1
    val pctTenths = ((passed * 1000L + length / 2) / length).toInt().coerceIn(0, 1000)
    val quarter = (month - 1) / 3 + 1
    val weekOfYear = (passed - 1) / 7 + 1
    return YearProgressDetail(year, pctTenths, passed, length - passed, quarter, weekOfYear)
  }

  private fun hhmm(utcMs: Long, tzOffsetMinutes: Int): String =
    MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)

  fun nextAppointmentCard(todays: List<AppointmentSlot>, nowUtcMs: Long, tzOffsetMinutes: Int): NextAppointmentCard {
    val ahead = todays.sortedBy { it.startUtcMs }.filter { (it.endUtcMs ?: it.startUtcMs) > nowUtcMs }
    val next = ahead.firstOrNull()
      ?: return NextAppointmentCard(false, null, "วันนี้ไม่มีนัดแล้ว", null, null)
    val countdownText = if (next.startUtcMs <= nowUtcMs) {
      "กำลังเกิดขึ้น"
    } else {
      val mins = ((next.startUtcMs - nowUtcMs + MIN_MS - 1L) / MIN_MS).toInt()
      when {
        mins < 60 -> "อีก $mins นาที"
        mins % 60 == 0 -> "อีก ${mins / 60} ชม."
        else -> "อีก ${mins / 60} ชม. ${mins % 60} นาที"
      }
    }
    val startHhmm = hhmm(next.startUtcMs, tzOffsetMinutes)
    val endHhmm = next.endUtcMs?.takeIf { it > next.startUtcMs }?.let { hhmm(it, tzOffsetMinutes) }
    val timeSpan = if (endHhmm != null) "$startHhmm–$endHhmm" else startHhmm
    val loc = next.location?.trim()?.takeIf { it.isNotEmpty() }
    val timePlaceText = if (loc != null) "$timeSpan · $loc" else timeSpan
    val rest = ahead.size - 1
    val remainingText = if (rest > 0) "เหลืออีก $rest นัดวันนี้" else null
    return NextAppointmentCard(true, countdownText, next.title, timePlaceText, remainingText)
  }

  fun summaryHeader(nowUtcMs: Long, tzOffsetMinutes: Int): String {
    val localMs = nowUtcMs + tzOffsetMinutes * MIN_MS
    val hour = (localMs.mod(DAY_MS) / 3_600_000L).toInt()
    val part = when (hour) {
      in 4..10 -> "เช้า"
      in 11..16 -> "บ่าย"
      in 17..21 -> "เย็น"
      else -> "วันนี้"
    }
    val day = MemoryFormat.dayOf(localMs)
    return "$part · ${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}"
  }

  fun summaryHeadline(appointmentCount: Int, waitingReplyCount: Int): String = when {
    appointmentCount > 0 && waitingReplyCount > 0 -> "$appointmentCount นัด · รอตอบ $waitingReplyCount คน"
    appointmentCount > 0 -> "$appointmentCount นัดวันนี้"
    waitingReplyCount > 0 -> "รอตอบ $waitingReplyCount คน"
    else -> "วันนี้ยังไม่มีนัด"
  }

  private val TIME_PREFIX = Regex("""^\d{2}:\d{2}\s+""")

  fun stripTimePrefix(line: String): String = line.trim().replaceFirst(TIME_PREFIX, "").trim()

  fun quadrantDesignLabel(quadrant: TaskQuadrant): String = when (quadrant) {
    TaskQuadrant.IMPORTANT_URGENT -> "ทำก่อน"
    TaskQuadrant.IMPORTANT -> "วางเวลาให้"
    TaskQuadrant.URGENT -> "มอบแล้ว รอตอบ"
    TaskQuadrant.SOMEDAY -> "สักวันหนึ่ง"
  }

  private val HONORIFICS = listOf("อาจารย์", "คุณ", "พี่", "น้อง", "หมอ", "ดร.")
  private val THAI_FRONT_VOWELS = setOf('เ', 'แ', 'โ', 'ใ', 'ไ')

  fun thaiInitial(name: String): String {
    var s = name.trim()
    for (prefix in HONORIFICS) {
      if (s.startsWith(prefix) && s.length > prefix.length) {
        s = s.substring(prefix.length).trim()
        break
      }
    }
    if (s.isEmpty()) return "?"
    val idx = if (s.length > 1 && s[0] in THAI_FRONT_VOWELS) 1 else 0
    return s[idx].uppercaseChar().toString()
  }

  fun waitingTimeText(sinceUtcMs: Long, nowUtcMs: Long): String {
    val diffMs = (nowUtcMs - sinceUtcMs).coerceAtLeast(0L)
    return when {
      diffMs < 3_600_000L -> "${(diffMs / MIN_MS).coerceAtLeast(1L)} นาที"
      diffMs < DAY_MS -> "${diffMs / 3_600_000L} ชม."
      else -> "${diffMs / DAY_MS} วัน"
    }
  }

  fun taskDueDisplay(dueUtcMs: Long?, hasDueTime: Boolean, nowUtcMs: Long, tzOffsetMinutes: Int): TaskDueDisplay {
    if (dueUtcMs == null) return TaskDueDisplay(null, false)
    val todayDay = epochDayOf(nowUtcMs, tzOffsetMinutes)
    val dueDay = epochDayOf(dueUtcMs, tzOffsetMinutes)
    if (dueUtcMs < nowUtcMs) {
      val lateDays = (todayDay - dueDay).toInt()
      return TaskDueDisplay(if (lateDays >= 1) "เลย $lateDays วัน" else "เลยเวลา", true)
    }
    if (dueDay == todayDay) {
      return TaskDueDisplay(if (hasDueTime) hhmm(dueUtcMs, tzOffsetMinutes) else "วันนี้", false)
    }
    val iso = MemoryFormat.dayOf(dueDay * DAY_MS)
    return TaskDueDisplay(ThaiDateFormat.shortDate(iso), false)
  }

  fun fiveWeekGrid(nowUtcMs: Long, tzOffsetMinutes: Int): FiveWeekGrid {
    val today = epochDayOf(nowUtcMs, tzOffsetMinutes)
    val start = today - weekdayOf(today)
    val end = start + 34L
    val weeks = (0 until 5).map { w ->
      (0 until 7).map { d ->
        val epoch = start + w * 7L + d
        FiveWeekCell(epoch, civil(epoch).third, epoch == today, epoch < today)
      }
    }
    val startIso = MemoryFormat.dayOf(start * DAY_MS)
    val endIso = MemoryFormat.dayOf(end * DAY_MS)
    val rangeLabel = "${ThaiDateFormat.shortDate(startIso)} – ${ThaiDateFormat.shortDate(endIso)}"
    return FiveWeekGrid(rangeLabel, weeks, start, end)
  }
}
