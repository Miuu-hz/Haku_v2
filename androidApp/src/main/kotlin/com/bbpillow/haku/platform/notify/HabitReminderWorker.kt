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
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.logFailure
import com.bbpillow.haku.safeIo
import com.bbpillow.haku.thinking.prep.CalendarRowInput
import com.bbpillow.haku.thinking.prep.HabitNudgeInput
import com.bbpillow.haku.thinking.prep.HabitNudgeOutput
import com.bbpillow.haku.thinking.prep.HabitNudgePlanner
import com.bbpillow.haku.thinking.prep.HabitSignal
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

    postDue(
      applicationContext,
      HabitNudgeInput(
        habits = habitsToday,
        nowUtcMs = now,
        tzOffsetMinutes = graph.tzOffsetMinutes,
        profile = profile,
        postedTodayCount = 0, // postDue reads the live count and state
        todayAppointments = todayAppointments,
      ),
      today,
    )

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

    /** A habit was just ticked: say a milestone now if there is one, then set the next wake-up. */
    fun runNow(context: Context) {
      WorkManager.getInstance(context)
        .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<HabitReminderWorker>().build())
    }

    fun clearAndCancel(context: Context) {
      synchronized(prefsLock) {
        prefs(context).edit().clear().commit()
      }
      WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    /** Posts everything [base] makes due. Locked: the timed wake-up and a live signal must not both post one habit. */
    private fun postDue(context: Context, base: HabitNudgeInput, today: String): Unit = synchronized(prefsLock) {
      for (ignored in base.habits.indices) {
        if (!HabitNotifier.canPost(context)) break
        val state = readState(context, today)
        val nudge = HabitNudgePlanner.plan(
          base.copy(
            postedTodayCount = BriefWorker.postedCountToday(context, today),
            notifiedHabitIdsToday = state.notifiedIdsToday,
            missedNudgedKeys = state.missedKeys,
            celebratedKeys = state.celebratedKeys,
          ),
        ) ?: break
        if (!HabitNotifier.post(context, nudge, today)) break
        BriefWorker.recordExternalNudgePosted(context, today)
        recordPosted(context, today, nudge)
        if (BuildConfig.DEBUG) Log.i(TAG, "posted kind=${nudge.kind}")
      }
    }

    /** "ปลดล็อก" cue. Only heard while the process lives (DeviceSignalReceiver). Capture thread only. */
    fun onUnlock(context: Context) = onSignal(context) { _, _ -> HabitSignal.Unlock }

    /** "ถึงที่" cue: new capture rows, possibly a stay that just began. Capture thread only. */
    fun onCapture(context: Context, events: List<CaptureEvent>) {
      if (events.none { it.source == CaptureSource.DwellStart }) return
      onSignal(context) { data, now -> HabitNudgePlanner.arrivalSignal(events, data.places.list(), now) }
    }

    private fun onSignal(context: Context, signalOf: (AppGraph.Data, Long) -> HabitSignal?) {
      val app = context.applicationContext as HakuApplication
      try {
        val graph = app.graph
        val data = graph.onCaptureThread()
        val profile = data.profile.load()
        if (!profile.onboarded) return
        val now = System.currentTimeMillis()
        val signal = signalOf(data, now) ?: return
        val today = graph.today(now)
        val habits = HabitDay.habitsOf(data.goals, today)
        val input = HabitNudgeInput(habits, now, graph.tzOffsetMinutes, profile, postedTodayCount = 0, signal = signal)
        postDue(app, input, today)
      } catch (e: Exception) {
        logFailure(TAG, "habit signal failed", e)
      }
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
