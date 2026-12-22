package com.bbpillow.haku.platform.notify

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.BuildConfig
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.safeIo
import com.bbpillow.haku.thinking.prep.CalendarRowInput
import com.bbpillow.haku.thinking.prep.HabitNudgeInput
import com.bbpillow.haku.thinking.prep.HabitNudgeOutput
import com.bbpillow.haku.thinking.prep.HabitNudgePlanner
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Schedules and posts P5.15 small-habit reminders via WorkManager (persists across kills and reboots).
 * Habit notifications share [BriefWorker]'s daily nudge budget. Never logs habit titles or user text.
 */
class HabitReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val app = applicationContext as HakuApplication
    val graph = app.graph
    val profile = graph.safeIo { profile.load() } ?: return Result.retry()
    if (!profile.onboarded) return Result.success()

    val now = System.currentTimeMillis()
    val today = graph.today(now)
    val todayStartUtc = graph.dayStartUtcMs(now)
    val habitsToday = graph.safeIo { HabitDay.habitsOf(goals, today) } ?: return Result.retry()
    val todayAppointments = readTodayAppointmentsIfNeeded(graph, habitsToday, todayStartUtc)

    for (ignored in habitsToday.indices) {
      if (!HabitNotifier.canPost(applicationContext)) break
      val postedCount = BriefWorker.postedCountToday(applicationContext, today)
      val state = readState(applicationContext, today)
      val nudge = HabitNudgePlanner.plan(
        HabitNudgeInput(
          habits = habitsToday,
          nowUtcMs = now,
          tzOffsetMinutes = graph.tzOffsetMinutes,
          profile = profile,
          postedTodayCount = postedCount,
          notifiedHabitIdsToday = state.notifiedIdsToday,
          missedNudgedKeys = state.missedKeys,
          celebratedKeys = state.celebratedKeys,
          todayAppointments = todayAppointments,
        ),
      ) ?: break
      if (!HabitNotifier.post(applicationContext, nudge, today)) break
      BriefWorker.recordExternalNudgePosted(applicationContext, today)
      recordPosted(applicationContext, today, nudge)
      if (BuildConfig.DEBUG) Log.i(TAG, "posted kind=${nudge.kind}")
    }

    scheduleNext(app, ExistingWorkPolicy.APPEND_OR_REPLACE)
    return Result.success()
  }

  private data class NudgeState(
    val notifiedIdsToday: Set<String>,
    val missedKeys: Set<String>,
    val celebratedKeys: Set<String>,
  )

  companion object {
    private const val TAG = "HakuHabit"
    private const val WORK_NAME = "haku-habit-reminder"
    private const val PREFS = "haku-habit-nudges"
    private const val KEY_NOTIFIED_PREFIX = "notified-"
    private const val KEY_MISSED = "missed-keys"
    private const val KEY_CELEBRATED = "celebrated-keys"
    private const val DAY_MS = 86_400_000L
    private const val MIN_DELAY_MS = 1_000L
    private val prefsLock = Any()

    fun sync(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
      val app = context.applicationContext as HakuApplication
      app.graph.scope.launch { scheduleNext(app, policy) }
    }

    fun clearAndCancel(context: Context) {
      synchronized(prefsLock) {
        prefs(context).edit().clear().commit()
      }
      WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    private suspend fun scheduleNext(app: HakuApplication, policy: ExistingWorkPolicy) {
      val graph = app.graph
      val loaded = graph.safeIo { profile.load() } ?: return
      val work = WorkManager.getInstance(app)
      if (!loaded.onboarded) {
        work.cancelUniqueWork(WORK_NAME)
        return
      }
      val now = System.currentTimeMillis()
      val today = graph.today(now)
      val todayStartUtc = graph.dayStartUtcMs(now)
      val tomorrow = graph.today(todayStartUtc + DAY_MS)
      val (habitsToday, habitsTomorrow) = graph.safeIo {
        HabitDay.habitsOf(goals, today) to HabitDay.habitsOf(goals, tomorrow)
      } ?: return
      val todayAppointments = readTodayAppointmentsIfNeeded(graph, habitsToday, todayStartUtc)
      val state = readState(app, today)
      val next = HabitNudgePlanner.nextWakeUtcMs(
        habitsToday = habitsToday,
        habitsTomorrow = habitsTomorrow,
        nowUtcMs = now,
        tzOffsetMinutes = graph.tzOffsetMinutes,
        todayAppointments = todayAppointments,
        notifiedHabitIdsToday = state.notifiedIdsToday,
        missedNudgedKeys = state.missedKeys,
      )
      if (next == null) {
        work.cancelUniqueWork(WORK_NAME)
        return
      }
      val request = OneTimeWorkRequestBuilder<HabitReminderWorker>()
        .setInitialDelay((next - now).coerceAtLeast(MIN_DELAY_MS), TimeUnit.MILLISECONDS)
        .build()
      work.enqueueUniqueWork(WORK_NAME, policy, request)
    }

    private suspend fun readTodayAppointmentsIfNeeded(
      graph: AppGraph,
      habitsToday: List<HabitOfDay>,
      todayStartUtc: Long,
    ): List<CalendarRowInput> {
      if (habitsToday.none { it.cue == HabitCue.AFTER_APPOINTMENT }) return emptyList()
      val raw = withContext(Dispatchers.IO) {
        graph.readLookaheadCalendarChecked(todayStartUtc, todayStartUtc + DAY_MS)
      }
      return BriefWorker.mapLookaheadCalendar(raw.orEmpty())
    }

    private fun prefs(context: Context): SharedPreferences =
      context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readState(context: Context, today: String): NudgeState = synchronized(prefsLock) {
      val p = prefs(context)
      NudgeState(
        notifiedIdsToday = p.getStringSet("$KEY_NOTIFIED_PREFIX$today", null)?.toSet().orEmpty(),
        missedKeys = p.getStringSet(KEY_MISSED, null)?.toSet().orEmpty(),
        celebratedKeys = p.getStringSet(KEY_CELEBRATED, null)?.toSet().orEmpty(),
      )
    }

    private fun recordPosted(context: Context, today: String, nudge: HabitNudgeOutput) {
      synchronized(prefsLock) {
        val p = prefs(context)
        val todayKey = "$KEY_NOTIFIED_PREFIX$today"
        val notified = p.getStringSet(todayKey, null)?.toMutableSet() ?: mutableSetOf()
        notified.add(nudge.minimumId)
        val edit = p.edit().putStringSet(todayKey, notified)
        p.all.keys
          .filter { it.startsWith(KEY_NOTIFIED_PREFIX) && it != todayKey }
          .forEach { edit.remove(it) }
        nudge.missedKey?.let { key ->
          val missed = p.getStringSet(KEY_MISSED, null)?.toMutableSet() ?: mutableSetOf()
          missed.add(key)
          edit.putStringSet(KEY_MISSED, missed)
        }
        nudge.celebrationKey?.let { key ->
          val celebrated = p.getStringSet(KEY_CELEBRATED, null)?.toMutableSet() ?: mutableSetOf()
          celebrated.add(key)
          edit.putStringSet(KEY_CELEBRATED, celebrated)
        }
        edit.commit()
      }
    }
  }
}
