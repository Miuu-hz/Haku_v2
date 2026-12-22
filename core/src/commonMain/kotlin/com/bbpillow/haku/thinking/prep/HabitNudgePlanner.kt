package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceRecognizer
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.goal.StreakUnit
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.thinking.intent.IntentService

enum class HabitNudgeKind { CUE, MISSED_SECOND_DAY, CELEBRATE }

/** Something the phone just told us, for the cues no timer can know. */
sealed interface HabitSignal {
  data object Unlock : HabitSignal

  /** A new stay began at this confirmed place. */
  data class Arrival(val place: PlaceRecord) : HabitSignal
}

data class HabitNudgeInput(
  val habits: List<HabitOfDay>,
  val nowUtcMs: Long,
  val tzOffsetMinutes: Int,
  val profile: ProfileRecord,
  val postedTodayCount: Int,
  val notifiedHabitIdsToday: Set<String> = emptySet(),
  val missedNudgedKeys: Set<String> = emptySet(),
  val celebratedKeys: Set<String> = emptySet(),
  val todayAppointments: List<CalendarRowInput> = emptyList(),
  /** Set = only cue reminders for that signal; null = the timed wake-up (time, after-appointment, missed, celebration). */
  val signal: HabitSignal? = null,
)

data class HabitNudgeOutput(
  val minimumId: String,
  val kind: HabitNudgeKind,
  val title: String,
  val text: String,
  val celebrationKey: String? = null,
  val missedKey: String? = null,
  val showActions: Boolean = true,
)

/**
 * Pure planner for P5.15 small-habit reminders. Decides at most one notification to post right now,
 * respecting [NudgeBudget], quiet hours, per-habit daily cap, gentle day-2 nudges, and 7/21/66 celebrations.
 */
object HabitNudgePlanner {
  const val NUDGE_KIND = "HABIT"
  val CELEBRATE_MILESTONES = setOf(7, 21, 66)
  const val AFTER_APPOINTMENT_DELAY_MS = 10L * 60_000L
  const val DEFAULT_MISSED_NUDGE_MINUTE = 9 * 60
  const val MORNING_REFRESH_MINUTE = 8 * 60
  const val UNLOCK_FROM_MINUTE = 5 * 60
  /** An arrival delivered later than this is old news: no reminder. */
  const val ARRIVAL_FRESH_MS = 30L * 60_000L

  private const val MIN_MS = 60_000L
  private const val DAY_MS = 86_400_000L

  fun missedKey(minimumId: String, day: String): String = "$minimumId:$day"

  fun celebrationKey(minimumId: String, streakUnit: StreakUnit, streak: Int): String =
    "$minimumId:${streakUnit.name}:$streak"

  fun plan(input: HabitNudgeInput): HabitNudgeOutput? {
    if (!NudgeBudget.canPost(input.profile, NUDGE_KIND, input.nowUtcMs, input.tzOffsetMinutes, input.postedTodayCount)) {
      return null
    }
    val today = localDay(input.nowUtcMs, input.tzOffsetMinutes)
    val nowMinute = localMinuteOfDay(input.nowUtcMs, input.tzOffsetMinutes)
    val eligible = input.habits.filter { it.minimumId !in input.notifiedHabitIdsToday }

    if (input.signal != null) return pickCue(eligible, input, today, nowMinute)

    return pickCelebration(eligible, input.celebratedKeys)
      ?: pickMissedSecondDay(eligible, today, nowMinute, input.missedNudgedKeys)
      ?: pickCue(eligible, input, today, nowMinute)
  }

  /** The confirmed place the newest fresh stay-start in [events] is at (the nearest one), else null. */
  fun arrivalSignal(events: List<CaptureEvent>, places: List<PlaceRecord>, nowUtcMs: Long): HabitSignal.Arrival? {
    val at = events
      .filter { it.source == CaptureSource.DwellStart && nowUtcMs - it.timeUtcMs <= ARRIVAL_FRESH_MS }
      .maxByOrNull { it.timeUtcMs }?.place ?: return null
    return places.filter { it.confirmed }
      .map { it to PlaceRecognizer.distanceMeters(at.lat, at.lon, it.lat, it.lon) }
      .filter { it.second <= IntentService.ARRIVAL_RADIUS_M }
      .minByOrNull { it.second }
      ?.let { HabitSignal.Arrival(it.first) }
  }

  /**
   * Whether the typed cue names this confirmed place: its whole label, or บ้าน / ที่ทำงาน for the home and work places.
   * ponytail: exact match apart from spaces and case, so "บ้าน" never fires at "บ้านแม่"; the setup screen says when nothing matches.
   */
  fun matchesPlace(cueValue: String?, place: PlaceRecord): Boolean {
    fun key(s: String) = s.filterNot(Char::isWhitespace).lowercase()
    val want = key(cueValue.orEmpty())
    if (want.isEmpty() || !place.confirmed) return false
    if (place.label?.let(::key) == want) return true
    return when (place.category) {
      PlaceCategory.HOME -> want == "บ้าน"
      PlaceCategory.WORK -> want == "ที่ทำงาน"
      PlaceCategory.OTHER -> false
    }
  }

  fun afterAppointmentFireUtc(
    habit: HabitOfDay,
    appointments: List<CalendarRowInput>,
    day: String,
    tzOffsetMinutes: Int,
  ): Long? {
    val keyword = habit.cueValue?.trim()?.takeIf { it.isNotEmpty() }
    val lastEnd = appointments
      .asSequence()
      .filter { !it.allDay }
      .filter { row ->
        val end = row.endUtcMs?.takeIf { it > row.startUtcMs } ?: row.startUtcMs
        localDay(row.startUtcMs, tzOffsetMinutes) == day || localDay(end - 1L, tzOffsetMinutes) == day
      }
      .filter { row -> keyword == null || row.title.contains(keyword, ignoreCase = true) }
      .map { row -> row.endUtcMs?.takeIf { it > row.startUtcMs } ?: row.startUtcMs }
      .maxOrNull()
    return lastEnd?.plus(AFTER_APPOINTMENT_DELAY_MS)
  }

  fun nextWakeUtcMs(
    habitsToday: List<HabitOfDay>,
    habitsTomorrow: List<HabitOfDay>,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
    todayAppointments: List<CalendarRowInput> = emptyList(),
    notifiedHabitIdsToday: Set<String> = emptySet(),
    missedNudgedKeys: Set<String> = emptySet(),
  ): Long? {
    val today = localDay(nowUtcMs, tzOffsetMinutes)
    val todayStartUtc = dayStartUtc(today, tzOffsetMinutes)
    val tomorrowStartUtc = todayStartUtc + DAY_MS
    val candidates = mutableListOf<Long>()

    for (h in habitsToday) {
      if (h.doneToday || h.weekComplete || h.minimumId in notifiedHabitIdsToday) continue
      when (h.cue) {
        HabitCue.TIME -> h.startMinuteOfDay?.let { min ->
          val at = todayStartUtc + min * MIN_MS
          if (at > nowUtcMs) candidates += at
        }
        HabitCue.AFTER_APPOINTMENT -> {
          val at = afterAppointmentFireUtc(h, todayAppointments, today, tzOffsetMinutes)
          if (at != null && at > nowUtcMs) candidates += at
        }
        HabitCue.UNLOCK, HabitCue.PLACE -> Unit
      }
      if (h.perWeek == 7 && h.missedDaysInRow == 2 && h.cue != HabitCue.TIME &&
        missedKey(h.minimumId, today) !in missedNudgedKeys
      ) {
        val at = todayStartUtc + DEFAULT_MISSED_NUDGE_MINUTE * MIN_MS
        if (at > nowUtcMs) candidates += at
      }
    }

    val pendingTomorrow = habitsTomorrow.filter { !it.weekComplete }
    for (h in pendingTomorrow) {
      if (h.cue == HabitCue.TIME) {
        h.startMinuteOfDay?.let { min -> candidates += tomorrowStartUtc + min * MIN_MS }
      }
    }
    if (pendingTomorrow.any { it.cue == HabitCue.AFTER_APPOINTMENT || it.perWeek == 7 }) {
      candidates += tomorrowStartUtc + MORNING_REFRESH_MINUTE * MIN_MS
    }

    return candidates.minOrNull()
  }

  private fun pickCelebration(eligible: List<HabitOfDay>, celebratedKeys: Set<String>): HabitNudgeOutput? {
    for (h in eligible) {
      if (!h.doneToday || h.streak !in CELEBRATE_MILESTONES) continue
      if (h.streakUnit != StreakUnit.DAYS && !h.weekComplete) continue
      val key = celebrationKey(h.minimumId, h.streakUnit, h.streak)
      if (key in celebratedKeys) continue
      val unit = if (h.streakUnit == StreakUnit.DAYS) "วัน" else "สัปดาห์"
      return HabitNudgeOutput(
        minimumId = h.minimumId,
        kind = HabitNudgeKind.CELEBRATE,
        title = h.title,
        text = "${h.title} ครบ ${h.streak} ${unit}แล้ว",
        celebrationKey = key,
        showActions = false,
      )
    }
    return null
  }

  private fun pickMissedSecondDay(
    eligible: List<HabitOfDay>,
    today: String,
    nowMinute: Int,
    missedNudgedKeys: Set<String>,
  ): HabitNudgeOutput? {
    for (h in eligible) {
      if (h.perWeek != 7 || h.missedDaysInRow != 2 || h.doneToday || h.weekComplete) continue
      val key = missedKey(h.minimumId, today)
      if (key in missedNudgedKeys) continue
      if (h.cue == HabitCue.TIME && h.startMinuteOfDay != null && nowMinute < h.startMinuteOfDay) continue
      return HabitNudgeOutput(
        minimumId = h.minimumId,
        kind = HabitNudgeKind.MISSED_SECOND_DAY,
        title = h.title,
        text = "2 วันนี้ยังไม่ได้${h.title} ไม่เป็นไร · ลองรุ่นเล็กกว่านี้ไหม",
        missedKey = key,
        showActions = true,
      )
    }
    return null
  }

  private fun pickCue(
    eligible: List<HabitOfDay>,
    input: HabitNudgeInput,
    today: String,
    nowMinute: Int,
  ): HabitNudgeOutput? {
    for (h in eligible) {
      if (h.doneToday || h.weekComplete) continue
      if (h.perWeek == 7 && h.missedDaysInRow == 2) continue
      val due = when (h.cue) {
        HabitCue.TIME -> input.signal == null && h.startMinuteOfDay != null && nowMinute >= h.startMinuteOfDay
        HabitCue.AFTER_APPOINTMENT -> {
          val fireUtc = afterAppointmentFireUtc(h, input.todayAppointments, today, input.tzOffsetMinutes)
          fireUtc != null && input.nowUtcMs >= fireUtc
        }
        HabitCue.UNLOCK -> input.signal == HabitSignal.Unlock && nowMinute >= UNLOCK_FROM_MINUTE
        HabitCue.PLACE -> input.signal is HabitSignal.Arrival && matchesPlace(h.cueValue, input.signal.place)
      }
      if (!due) continue
      return HabitNudgeOutput(
        minimumId = h.minimumId,
        kind = HabitNudgeKind.CUE,
        title = h.title,
        text = formatCueText(h),
        showActions = true,
      )
    }
    return null
  }

  private fun formatCueText(h: HabitOfDay): String {
    val anchorPart = h.anchor?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
      when {
        raw.startsWith("หลังจาก") -> raw
        raw.startsWith("หลัง") -> "หลังจาก${raw.removePrefix("หลัง").trimStart()}"
        else -> "หลังจาก$raw"
      }
    }
    val progressPart = if (h.perWeek > 0) "สัปดาห์นี้ ${h.weekHits} จาก ${h.perWeek}" else null
    return listOfNotNull(anchorPart, progressPart).joinToString(" · ").ifEmpty { h.rule }
  }

  private fun localDay(utcMs: Long, tzOffsetMinutes: Int): String =
    MemoryFormat.dayOf(utcMs + tzOffsetMinutes * MIN_MS)

  private fun localMinuteOfDay(utcMs: Long, tzOffsetMinutes: Int): Int =
    ((utcMs + tzOffsetMinutes * MIN_MS).mod(DAY_MS) / MIN_MS).toInt()

  private fun dayStartUtc(day: String, tzOffsetMinutes: Int): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } - tzOffsetMinutes * MIN_MS
}
