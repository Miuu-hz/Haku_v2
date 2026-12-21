package com.bbpillow.haku.goal

import com.bbpillow.haku.memory.MemoryFormat

enum class StreakUnit { DAYS, WEEKS }

/**
 * Computed state of one small-habit minimum for a single local day (`YYYY-MM-DD`).
 * Shared by the calendar and task list so both read the same rules and counts.
 */
data class HabitOfDay(
  val minimumId: String,
  val areaName: String,
  val title: String,
  val rule: String,
  val anchor: String?,
  val cue: HabitCue,
  val cueValue: String?,
  val startMinuteOfDay: Int?,
  val doneToday: Boolean,
  val weekHits: Int,
  val perWeek: Int,
  val streak: Int,
  val streakUnit: StreakUnit,
  val missedDaysInRow: Int,
) {
  val weekComplete: Boolean get() = weekHits >= perWeek
  val show: Boolean get() = doneToday || !weekComplete
}

/** Pure calculator and toggle helper over [GoalRepository] for small habits (`MinimumRecord.isHabit`). */
object HabitDay {
  private const val DAY_MS = 86_400_000L

  fun habitsOf(repo: GoalRepository, day: String): List<HabitOfDay> {
    val dayEpoch = parseEpochDay(day)
    val areaNames = repo.areas().associate { it.id to it.name }
    return repo.allMinimums()
      .asSequence()
      .filter { it.isHabit && (it.startedDay == null || it.startedDay <= day) }
      .map { toHabitOfDay(it, areaNames[it.areaId] ?: "", repo.hits(it.id), dayEpoch) }
      .sortedWith(habitOrder)
      .toList()
  }

  fun toggle(repo: GoalRepository, minimumId: String, day: String, source: HitSource = HitSource.USER) {
    val exists = repo.hits(minimumId).any { it.day == day }
    if (exists) repo.deleteHit(minimumId, day) else repo.putHit(MinimumHitRecord(minimumId, day, source))
  }

  private fun toHabitOfDay(
    m: MinimumRecord,
    areaName: String,
    hits: List<MinimumHitRecord>,
    dayEpoch: Long,
  ): HabitOfDay {
    val cue = requireNotNull(m.cue)
    val hitDays = hits.mapTo(HashSet()) { parseEpochDay(it.day) }
    val doneToday = dayEpoch in hitDays
    val weekMon = mondayOf(dayEpoch)
    val weekHits = hitDays.count { it in weekMon..dayEpoch }
    val (streak, unit) = computeStreak(m.perWeek, hitDays, dayEpoch, weekMon, weekHits)
    val startedEpoch = m.startedDay?.let(::parseEpochDay)
    val missed = computeMissedDaysInRow(m.perWeek, hitDays, dayEpoch, startedEpoch)
    return HabitOfDay(
      minimumId = m.id,
      areaName = areaName,
      title = m.tiny ?: m.rule,
      rule = m.rule,
      anchor = m.anchor,
      cue = cue,
      cueValue = m.cueValue,
      startMinuteOfDay = if (cue == HabitCue.TIME) parseMinuteOfDay(m.cueValue) else null,
      doneToday = doneToday,
      weekHits = weekHits,
      perWeek = m.perWeek,
      streak = streak,
      streakUnit = unit,
      missedDaysInRow = missed,
    )
  }

  private fun computeStreak(
    perWeek: Int,
    hitDays: Set<Long>,
    dayEpoch: Long,
    weekMon: Long,
    weekHits: Int,
  ): Pair<Int, StreakUnit> {
    if (perWeek == 0) return 0 to StreakUnit.WEEKS
    if (perWeek == 7) {
      var cursor = if (dayEpoch in hitDays) dayEpoch else dayEpoch - 1L
      var count = 0
      while (cursor in hitDays) {
        count++
        cursor--
      }
      return count to StreakUnit.DAYS
    }
    val byWeek = hitDays.groupingBy(::mondayOf).eachCount()
    var count = if (weekHits >= perWeek) 1 else 0
    var prevMon = weekMon - 7L
    while ((byWeek[prevMon] ?: 0) >= perWeek) {
      count++
      prevMon -= 7L
    }
    return count to StreakUnit.WEEKS
  }

  private fun computeMissedDaysInRow(
    perWeek: Int,
    hitDays: Set<Long>,
    dayEpoch: Long,
    startedEpoch: Long?,
  ): Int {
    if (perWeek != 7) return 0
    // Stop at startedDay when known; without startedDay, stop at the latest prior hit (or 0 if never hit).
    val minEpoch = startedEpoch ?: hitDays.filter { it < dayEpoch }.maxOrNull() ?: dayEpoch
    var cursor = dayEpoch - 1L
    var count = 0
    while (cursor >= minEpoch && cursor !in hitDays) {
      count++
      cursor--
    }
    return count
  }

  private val habitOrder = compareBy<HabitOfDay>(
    { cueRank(it.cue) },
    { if (it.cue == HabitCue.TIME) it.startMinuteOfDay ?: Int.MAX_VALUE else 0 },
    { it.title },
    { it.minimumId },
  )

  private fun cueRank(cue: HabitCue): Int = when (cue) {
    HabitCue.TIME -> 0
    HabitCue.UNLOCK -> 1
    HabitCue.PLACE -> 2
    HabitCue.AFTER_APPOINTMENT -> 3
  }

  // Matches GoalStore.weekHitCount: Monday-start week (1970-01-01 was Thursday -> +3 mod 7 gives Mon=0..Sun=6).
  private fun mondayOf(epochDay: Long): Long = epochDay - (epochDay + 3L).mod(7L)

  private fun parseEpochDay(day: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" }.floorDiv(DAY_MS)

  private fun parseMinuteOfDay(raw: String?): Int? {
    val s = raw?.trim() ?: return null
    val colon = s.indexOf(':')
    if (colon !in 1..2 || s.length - colon - 1 != 2) return null
    val hh = s.substring(0, colon)
    val mm = s.substring(colon + 1)
    if (!hh.all(Char::isDigit) || !mm.all(Char::isDigit)) return null
    val h = hh.toInt()
    val m = mm.toInt()
    return if (h in 0..23 && m in 0..59) h * 60 + m else null
  }
}
