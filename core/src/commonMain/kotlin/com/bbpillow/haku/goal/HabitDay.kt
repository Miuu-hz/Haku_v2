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
  val tiny: String? = null,
  val plan: HabitPlan? = null,
  /** Asked every day and shown with a bar of days in a row; [perWeek] is then 7, also after the first 21 days. */
  val daily: Boolean = false,
  /** Still in the first [HabitDay.TRAINING_DAYS] days in a row: every day counts, light is fine, no rest yet. */
  val training: Boolean = false,
  /** Longest run before today, so a restart can say how far the user already got. */
  val bestRun: Int = 0,
) {
  val resting: Boolean get() = plan == HabitPlan.REST && !doneToday && !training
  /** The day of the 21 being worked on, or just done. */
  val trainingDay: Int get() = if (doneToday) streak else streak + 1
  /** The bar: [streak] of [barGoal] days. A miss empties it; a rest day (after the 21) keeps it. */
  val barGoal: Int get() = if (streak <= HabitDay.TRAINING_DAYS) HabitDay.TRAINING_DAYS else HabitDay.NEXT_GOAL_DAYS
  val barFilled: Int get() = streak.coerceAtMost(barGoal)
  val finishedTraining: Boolean get() = training && doneToday && streak == HabitDay.TRAINING_DAYS
  val progressText: String get() = when {
    !daily -> "สัปดาห์นี้ $weekHits จาก $perWeek"
    finishedTraining -> "ครบ ${HabitDay.TRAINING_DAYS} วันติดกันแล้ว"
    streak == 0 && bestRun > 0 -> "แถบหมดแล้ว เริ่มใหม่ วันที่ 1 จาก ${HabitDay.TRAINING_DAYS} · เคยทำได้ $bestRun วันติดกัน"
    !training && streak >= HabitDay.NEXT_GOAL_DAYS -> "ติดกัน $streak วัน"
    !training && streak >= HabitDay.TRAINING_DAYS -> "ติดกัน $streak วัน · เป้าถัดไป ${HabitDay.NEXT_GOAL_DAYS} วัน"
    else -> "วันที่ $trainingDay จาก ${HabitDay.TRAINING_DAYS}"
  }
  val weekComplete: Boolean get() = weekHits >= perWeek
  val show: Boolean get() = doneToday || !weekComplete
}

/** Pure calculator and toggle helper over [GoalRepository] for small habits (`MinimumRecord.isHabit`). */
object HabitDay {
  /** Days in a row until a habit counts as formed (owner's choice, 2026-12-26). A miss starts over. */
  const val TRAINING_DAYS = 21
  const val NEXT_GOAL_DAYS = 66
  private const val DAY_MS = 86_400_000L

  /** Only cues that come up every day can ask for days in a row. 0 a week = only counting. */
  fun isDaily(cue: HabitCue?, perWeek: Int): Boolean = perWeek > 0 && (cue == HabitCue.TIME || cue == HabitCue.UNLOCK)

  fun dayBefore(day: String): String = MemoryFormat.dayOf((parseEpochDay(day) - 1L) * DAY_MS)

  fun habitsOf(repo: GoalRepository, day: String): List<HabitOfDay> {
    val dayEpoch = parseEpochDay(day)
    val areaNames = repo.areas().associate { it.id to it.name }
    return repo.allMinimums()
      .asSequence()
      .filter { it.isHabit && (it.startedDay == null || it.startedDay <= day) }
      .map { toHabitOfDay(it, areaNames[it.areaId] ?: "", repo.hits(it.id), repo.habitDays(it.id), dayEpoch) }
      .sortedWith(habitOrder)
      .toList()
  }

  fun toggle(repo: GoalRepository, minimumId: String, day: String, source: HitSource = HitSource.USER) {
    val exists = repo.hits(minimumId).any { it.day == day }
    if (exists) {
      repo.deleteHit(minimumId, day)
    } else {
      val light = repo.habitDays(minimumId).any { it.day == day && it.plan == HabitPlan.LIGHT }
      markDone(repo, minimumId, day, light, source)
    }
  }

  /** Idempotent: marking a done day again only changes [light]. */
  fun markDone(repo: GoalRepository, minimumId: String, day: String, light: Boolean, source: HitSource = HitSource.USER) {
    val old = repo.hits(minimumId).firstOrNull { it.day == day }
    repo.putHit(old?.copy(light = light) ?: MinimumHitRecord(minimumId, day, source, light))
  }

  /** Plans [day] as a rest day, keeping its start time. Never removes a hit. */
  fun rest(repo: GoalRepository, minimumId: String, day: String) {
    val old = repo.habitDays(minimumId).firstOrNull { it.day == day }
    repo.putHabitDay(old?.copy(plan = HabitPlan.REST) ?: HabitDayRecord(minimumId, day, plan = HabitPlan.REST))
  }

  private fun toHabitOfDay(
    m: MinimumRecord,
    areaName: String,
    hits: List<MinimumHitRecord>,
    days: List<HabitDayRecord>,
    dayEpoch: Long,
  ): HabitOfDay {
    val cue = requireNotNull(m.cue)
    val hitDays = hits.mapTo(HashSet()) { parseEpochDay(it.day) }
    val doneToday = dayEpoch in hitDays
    val weekMon = mondayOf(dayEpoch)
    val weekHits = hitDays.count { it in weekMon..dayEpoch }
    // Up to yesterday: the 21st day itself is still training, and is when Haku says it is done.
    val longest = longestRun(hitDays, dayEpoch)
    val daily = isDaily(cue, m.perWeek)
    val training = daily && longest < TRAINING_DAYS
    val perWeek = if (daily) 7 else m.perWeek
    val restDays = if (training) emptySet() else days.filter { it.plan == HabitPlan.REST }.mapTo(HashSet()) { parseEpochDay(it.day) }
    val (streak, unit) = computeStreak(perWeek, hitDays, restDays, dayEpoch, weekMon, weekHits)
    val startedEpoch = m.startedDay?.let(::parseEpochDay)
    // A daily habit keeps its normal reminder; the empty bar already says a day was missed.
    val missed = if (daily) 0 else computeMissedDaysInRow(perWeek, hitDays, restDays, dayEpoch, startedEpoch)
    val choice = days.firstOrNull { parseEpochDay(it.day) == dayEpoch }
    val tiny = m.tiny?.takeIf { it.isNotBlank() }
    val doneLight = hits.any { it.light && parseEpochDay(it.day) == dayEpoch }
    val showTiny = if (doneToday) doneLight else choice?.plan == HabitPlan.LIGHT
    return HabitOfDay(
      minimumId = m.id,
      areaName = areaName,
      title = if (showTiny) tiny ?: m.rule else m.rule,
      rule = m.rule,
      anchor = m.anchor,
      cue = cue,
      cueValue = m.cueValue,
      startMinuteOfDay = if (cue == HabitCue.TIME) {
        choice?.minute?.takeIf { it in 0..1439 } ?: parseMinuteOfDay(m.cueValue)
      } else {
        null
      },
      doneToday = doneToday,
      weekHits = weekHits,
      perWeek = perWeek,
      streak = streak,
      streakUnit = unit,
      missedDaysInRow = missed,
      tiny = tiny,
      plan = choice?.plan,
      daily = daily,
      training = training,
      bestRun = longest,
    )
  }

  /** Longest run of days in a row in [hitDays] that ends before [dayEpoch]. */
  private fun longestRun(hitDays: Set<Long>, dayEpoch: Long): Int {
    var best = 0
    var run = 0
    var previous: Long? = null
    for (d in hitDays.filter { it < dayEpoch }.sorted()) {
      run = if (previous == d - 1L) run + 1 else 1
      best = maxOf(best, run)
      previous = d
    }
    return best
  }

  private fun computeStreak(
    perWeek: Int,
    hitDays: Set<Long>,
    restDays: Set<Long>,
    dayEpoch: Long,
    weekMon: Long,
    weekHits: Int,
  ): Pair<Int, StreakUnit> {
    if (perWeek == 0) return 0 to StreakUnit.WEEKS
    if (perWeek == 7) {
      var cursor = if (dayEpoch in hitDays) dayEpoch else dayEpoch - 1L
      var count = 0
      // A rest day bridges the streak without adding to it.
      while (cursor in hitDays || cursor in restDays) {
        if (cursor in hitDays) count++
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
    restDays: Set<Long>,
    dayEpoch: Long,
    startedEpoch: Long?,
  ): Int {
    if (perWeek != 7) return 0
    // Stop at startedDay when known; without startedDay, stop at the latest prior hit (or 0 if never hit).
    val minEpoch = startedEpoch ?: hitDays.filter { it < dayEpoch }.maxOrNull() ?: dayEpoch
    var cursor = dayEpoch - 1L
    var count = 0
    while (cursor >= minEpoch && cursor !in hitDays) {
      if (cursor !in restDays) count++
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
