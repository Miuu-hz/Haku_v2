package com.bbpillow.haku.goal

enum class GoalKind { WORK, LIFE }

/** PARKED = "เก็บไว้รอบหน้า": kept for the next season, not shown as active. */
enum class GoalStatus { ACTIVE, PARKED, DONE }

enum class DelegateState { SELF, OPEN, DELEGATED }

/** The user's own answer about one life area. Null on a record until the user answers; Haku never fills it in. */
enum class LifeRate { GOOD, OK, CHECK }

enum class AreaSource { USER, SUGGESTED }

enum class HitSource { USER, CALENDAR, PLACE }

/** What the user chose for one habit on one day. */
enum class HabitPlan { FULL, LIGHT, REST }

/** When or where a small habit is cued. */
enum class HabitCue { TIME, PLACE, AFTER_APPOINTMENT, UNLOCK }

/** A 90-day goal. [startsDay]/[endsDay] are local `YYYY-MM-DD`. */
data class GoalRecord(
  val id: String,
  val kind: GoalKind,
  val title: String,
  val seasonKey: String,
  val startsDay: String,
  val endsDay: String,
  val createdUtcMs: Long,
  val updatedUtcMs: Long,
  val reason: String = "",
  val weeklyHours: Double? = null,
  val status: GoalStatus = GoalStatus.ACTIVE,
)

/** A milestone under a goal. [taskId] points at a row in `tasks` when the step was handed to a task; the title is not copied. */
data class GoalStepRecord(
  val id: String,
  val goalId: String,
  val title: String,
  val dueDay: String? = null,
  val doneUtcMs: Long? = null,
  val delegateState: DelegateState = DelegateState.SELF,
  val delegateName: String? = null,
  val taskId: String? = null,
  val sort: Int = 0,
)

data class LifeAreaRecord(
  val id: String,
  val name: String,
  val enabled: Boolean = true,
  val rate: LifeRate? = null,
  val ratedUtcMs: Long? = null,
  val source: AreaSource = AreaSource.USER,
)

/**
 * A minimum to keep in an area, e.g. "กินข้าวเย็นด้วยกัน" [perWeek] times a week (0..7).
 * When [cue] is non-null, the minimum is also a small habit with optional [anchor] ("after ..."),
 * 2-minute [tiny] version, [cueValue] (TIME = "HH:mm" 24h; PLACE = place label; AFTER_APPOINTMENT = null for last
 * appointment of the day or a title keyword; UNLOCK = null), and [startedDay] ("yyyy-MM-dd").
 */
data class MinimumRecord(
  val id: String,
  val areaId: String,
  val rule: String,
  val perWeek: Int = 1,
  val anchor: String? = null,
  val tiny: String? = null,
  val cue: HabitCue? = null,
  val cueValue: String? = null,
  val startedDay: String? = null,
) {
  val isHabit: Boolean get() = cue != null
}

/** One day the minimum was kept. [day] is a local `YYYY-MM-DD`; at most one hit per minimum per day. */
data class MinimumHitRecord(val minimumId: String, val day: String, val source: HitSource, val light: Boolean = false)

/** The user's choice for one habit on one day. [minute] is that day's start time (0..1439); null = the habit's own. */
data class HabitDayRecord(val minimumId: String, val day: String, val minute: Int? = null, val plan: HabitPlan = HabitPlan.FULL)

/** [weekKey] is chosen by the caller (the Monday of the week is the natural choice). */
data class WeeklyReviewRecord(val weekKey: String, val reviewedUtcMs: Long? = null, val skipped: Boolean = false, val note: String? = null)

/**
 * Goals, steps, life areas, minimums and weekly reviews. Child rows are deleted by the repository, never by the
 * database: the app never turns on foreign keys, so a delete here removes the children explicitly.
 */
interface GoalRepository {
  fun goals(): List<GoalRecord>
  fun putGoal(record: GoalRecord)

  /** Also deletes the goal's steps. */
  fun deleteGoal(id: String)

  fun steps(goalId: String): List<GoalStepRecord>
  fun putStep(record: GoalStepRecord)
  fun deleteStep(id: String)

  fun areas(): List<LifeAreaRecord>
  fun putArea(record: LifeAreaRecord)

  /** Also deletes the area's minimums, their hits and day plans. */
  fun deleteArea(id: String)

  fun minimums(areaId: String): List<MinimumRecord>
  fun allMinimums(): List<MinimumRecord>
  fun putMinimum(record: MinimumRecord)

  /** Also deletes the minimum's hits and day plans. */
  fun deleteMinimum(id: String)

  fun hits(minimumId: String): List<MinimumHitRecord>
  fun putHit(record: MinimumHitRecord)
  fun deleteHit(minimumId: String, day: String)

  fun habitDays(minimumId: String): List<HabitDayRecord>
  fun putHabitDay(record: HabitDayRecord)

  /** Hits of [minimumId] in the Monday-start week that contains [dayInWeek] (a local `YYYY-MM-DD`). */
  fun weekHitCount(minimumId: String, dayInWeek: String): Int

  fun reviews(): List<WeeklyReviewRecord>
  fun putReview(record: WeeklyReviewRecord)
  fun deleteReview(weekKey: String)

  /** Forget everything in this group. */
  fun clear()
}
