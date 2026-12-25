package com.bbpillow.haku.platform.notify

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.BuildConfig
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.capture.CaptureIds
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.job.AiJobRules
import com.bbpillow.haku.mail.MailDay
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.readinessOf
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import com.bbpillow.haku.surface.chat.TurnSourceRef
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.settings.BriefKind
import com.bbpillow.haku.surface.settings.DailyBrief
import com.bbpillow.haku.thinking.prep.BriefMetric
import com.bbpillow.haku.thinking.prep.CalendarRowInput
import com.bbpillow.haku.thinking.prep.NudgeBudget
import com.bbpillow.haku.thinking.prep.TomorrowPrepComposer
import com.bbpillow.haku.thinking.prep.TomorrowPrepInput
import com.bbpillow.haku.thinking.prep.TomorrowPrepSelector
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * P5.1/P5.2 one run per brief per day: a one-time work at the local time that posts the brief, then enqueues itself for
 * tomorrow. WorkManager persists it across app kills and reboots.
 * ponytail: WorkManager may run some minutes late in Doze; switch to an exact alarm if users notice.
 */
class BriefWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val kind = BriefKind.entries.firstOrNull { it.name == inputData.getString(KEY_KIND) } ?: return Result.failure()
    val graph = (applicationContext as HakuApplication).graph
    val profile = try {
      graph.io { profile.load() }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "profile unavailable: ${e::class.simpleName}")
      return Result.retry()
    }
    if (!profile.onboarded || !DailyBrief.isOn(profile, kind)) return Result.success() // turned off: chain ends
    val minute = DailyBrief.minuteOf(profile, kind)
    try {
      if (DailyBrief.isOnTime(System.currentTimeMillis(), graph.tzOffsetMinutes, minute)) postOncePerDay(applicationContext, kind, force = false)
      else log("$kind late, skipped")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "brief failed: ${e::class.simpleName}") // today's brief is lost; tomorrow's is still enqueued below
    }
    enqueue(applicationContext, kind, minute, ExistingWorkPolicy.APPEND_OR_REPLACE) // runs after this one finishes
    HakuWidget.update(applicationContext) // P3.5: the brief just composed the diary; show it on the widget too
    return Result.success()
  }

  companion object {
    private const val TAG = "HakuBrief"
    private const val KEY_KIND = "kind"
    private const val PREFS = "haku-brief"
    private const val KEY_POSTED_COUNT_PREFIX = "posted-count-"
    private const val DAY_MS = 86_400_000L
    private const val LOOKAHEAD_DAYS = 15L
    private val prefsLock = Any()

    private fun name(kind: BriefKind) = "haku-brief-${kind.name.lowercase()}"

    /** Settings changed (REPLACE) or the main screen started (KEEP): one pending run per brief that is on, none otherwise. */
    fun sync(context: Context, profile: ProfileRecord, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
      BriefKind.entries.forEach { kind ->
        if (profile.onboarded && DailyBrief.isOn(profile, kind)) enqueue(context, kind, DailyBrief.minuteOf(profile, kind), policy)
        else WorkManager.getInstance(context).cancelUniqueWork(name(kind))
      }
      HabitReminderWorker.sync(context, policy)
    }

    private fun enqueue(context: Context, kind: BriefKind, minute: Int, policy: ExistingWorkPolicy) {
      val graph = (context.applicationContext as HakuApplication).graph
      val now = System.currentTimeMillis()
      val delay = DailyBrief.nextFireUtc(now, graph.tzOffsetMinutes, minute) - now
      val request = OneTimeWorkRequestBuilder<BriefWorker>()
        .setInitialDelay(delay, TimeUnit.MILLISECONDS)
        .setInputData(workDataOf(KEY_KIND to kind.name))
        .build()
      WorkManager.getInstance(context).enqueueUniqueWork(name(kind), policy, request)
    }

    /**
     * Builds and posts the brief. At most one per kind per local day (P5.5) unless [force] (debug trigger); nothing to say
     * = no notification. Enforces [NudgeBudget] for non-forced [BriefKind.AFTERNOON] runs. Returns what happened, for the debug log.
     */
    suspend fun postOncePerDay(context: Context, kind: BriefKind, force: Boolean): String {
      val graph = (context.applicationContext as HakuApplication).graph
      val now = System.currentTimeMillis()
      val today = graph.today(now)
      val loadedProfile = graph.io { profile.load() }
      // a 23:30 brief that Doze delays past midnight still counts for the day it was due, or the next one is skipped
      val minute = DailyBrief.minuteOf(loadedProfile, kind)
      val dueDay = graph.today(DailyBrief.lastFireUtc(now, graph.tzOffsetMinutes, minute))
      val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      if (kind == BriefKind.AFTERNOON) {
        return postAfternoonOnce(context, graph, loadedProfile, now, today, dueDay, prefs, force)
      }
      val postedDayInPrefs = synchronized(prefsLock) { prefs.getString(kind.name, null) }
      if (!force && postedDayInPrefs == dueDay) return "already posted today".also(::log)
      graph.tidyHealth(now) // a withdrawn permission must not show in the notification
      val notice = graph.io {
        if (kind == BriefKind.MORNING) syncCalendar(now)
        val style = profile.load().style
        compose(graph.today(now - DAY_MS)) // the diary exists even if nobody opened the app (as Home does)
        compose(today)
        val homeState = home.load(now, style)
        val mailLine = if (kind == BriefKind.MORNING) {
          val todayStartUtc = graph.dayStartUtcMs(now)
          MailDay.briefLine(importantMails.ofDay(todayStartUtc, todayStartUtc + DAY_MS))
        } else null
        DailyBrief.compose(kind, homeState, style, DailyBrief.readinessLine(readinessOf(graph, today), tasks.all(), now), mailLine)
      } ?: return "nothing to say".also(::log)
      if (!BriefNotifier.canPost(context)) return "notifications off".also(::log)
      graph.io {
        // no notice title: a greeting of that hour reads wrong when the chat is opened later
        val answer = ChatAnswerOutput("", DailyBrief.chatText(kind, notice), emptyList(), ChatAnswerSource.RETRIEVAL)
        chatHistory.appendProactive(atMs = now, answer = answer, refs = emptyList())
        briefMetrics.increment(kind, BriefMetric.GENERATED)
      }
      graph.mainChatVersion.update { it + 1 }
      markPosted(prefs, kind, dueDay, today) // as soon as it is in the chat: a second run must not repeat it there
      if (!BriefNotifier.post(context, kind, notice)) return "notifications off".also(::log)
      graph.io { briefMetrics.increment(kind, BriefMetric.POSTED) }
      return "posted".also { log("$kind $it") }
    }

    private suspend fun postAfternoonOnce(
      context: Context,
      graph: AppGraph,
      loadedProfile: ProfileRecord,
      now: Long,
      today: String,
      dueDay: String,
      prefs: SharedPreferences,
      force: Boolean,
    ): String {
      val todayStartUtc = graph.dayStartUtcMs(now)
      val todayEndUtc = todayStartUtc + DAY_MS
      val postedDayInPrefs = synchronized(prefsLock) { prefs.getString(BriefKind.AFTERNOON.name, null) }
      if (!force && postedDayInPrefs == dueDay) return "already posted today".also(::log)
      val postedTodayCount = synchronized(prefsLock) { postedCountForDay(prefs, today) }
      if (!force && !NudgeBudget.canPost(loadedProfile, BriefKind.AFTERNOON, now, graph.tzOffsetMinutes, postedTodayCount)) {
        graph.io { briefMetrics.increment(BriefKind.AFTERNOON, BriefMetric.SUPPRESSED) }
        return "suppressed by budget".also(::log)
      }
      val (fromUtcMs, toUtcMs) = lookaheadWindowUtc(todayStartUtc)
      val rawCalendar = withContext(Dispatchers.IO) { graph.readLookaheadCalendarChecked(fromUtcMs, toUtcMs) }
      val calendarReadable = rawCalendar != null
      val calendarRows = mapLookaheadCalendar(rawCalendar.orEmpty())
      val tomorrow = graph.today(todayStartUtc + DAY_MS)
      val plan = graph.io {
        syncCalendar(now)
        notificationCues.purgeExpired(now)
        pendingOffers.deleteExpired(now)
        TomorrowPrepSelector.select(
          TomorrowPrepInput(
            nowUtcMs = now,
            tzOffsetMinutes = graph.tzOffsetMinutes,
            calendar = calendarRows,
            tasks = AiJobRules.userTasks(tasks.all(), aiJobs.all()),
            offers = pendingOffers.active(now),
            intentions = intents.all().mapNotNull { it.second },
            cues = notificationCues.recent(now),
            calendarReadable = calendarReadable,
            snoozedSuggestionKeys = suggestionSnoozes.activeKeys(now),
            todayHabits = HabitDay.habitsOf(goals, today),
            tomorrowHabits = HabitDay.habitsOf(goals, tomorrow),
          ),
        )
      }
      if (plan.isEmpty) return "nothing to say".also(::log)
      if (!BriefNotifier.canPost(context)) return "notifications off".also(::log)
      val output = TomorrowPrepComposer.compose(plan, loadedProfile.style)
      val mailLine = graph.io { MailDay.briefLine(importantMails.ofDay(todayStartUtc, todayEndUtc)) }
      val offered = graph.bookedJobs.load()?.suggestions?.size ?: 0
      val jobLine = if (offered > 0) "มี $offered งานที่ให้ AI ช่วยทำได้ เลือกได้จากการ์ดใต้ข้อความนี้" else null
      val body = listOfNotNull(output.body, mailLine, jobLine).joinToString("\n\n")
      val refs = output.refs.map { TurnSourceRef(it.kind, it.refId, it.label, it.summary, it.day) }
      val answer = ChatAnswerOutput(
        question = "",
        text = body,
        citations = emptyList(),
        source = ChatAnswerSource.RETRIEVAL,
      )
      graph.io {
        chatHistory.appendProactive(
          atMs = now,
          answer = answer,
          refs = refs,
          onWrittenInTx = { notificationCues.deleteByIdsInCurrentTx(plan.surfacedCueIds) },
        )
        briefMetrics.increment(BriefKind.AFTERNOON, BriefMetric.GENERATED)
      }
      graph.mainChatVersion.update { it + 1 }
      markPosted(prefs, BriefKind.AFTERNOON, dueDay, today) // the chat also holds the other briefs, so its turns cannot tell
      if (!BriefNotifier.postAfternoon(context, output.title, body)) {
        return "notifications off".also(::log)
      }
      graph.io { briefMetrics.increment(BriefKind.AFTERNOON, BriefMetric.POSTED) }
      return "posted".also { log("${BriefKind.AFTERNOON} $it") }
    }

    internal fun lookaheadWindowUtc(todayStartUtcMs: Long): Pair<Long, Long> =
      (todayStartUtcMs + DAY_MS) to (todayStartUtcMs + LOOKAHEAD_DAYS * DAY_MS)

    internal fun mapLookaheadCalendar(rows: List<com.bbpillow.haku.capture.CalendarRowInput>): List<CalendarRowInput> =
      rows.filter { !it.canceled && !it.declined && !it.title.isNullOrBlank() }
        .map {
          CalendarRowInput(
            id = CaptureIds.calendar(it.eventId, it.beginUtcMs),
            title = it.title!!.trim(),
            startUtcMs = it.beginUtcMs,
            endUtcMs = it.endUtcMs,
            allDay = it.allDay,
          )
        }

    internal fun postedCountToday(context: Context, today: String): Int =
      synchronized(prefsLock) {
        postedCountForDay(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), today)
      }

    internal fun recordExternalNudgePosted(context: Context, today: String) {
      synchronized(prefsLock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val prevCount = postedCountForDay(prefs, today)
        val todayKey = postedCountKey(today)
        val edit = prefs.edit().putInt(todayKey, prevCount + 1)
        prefs.all.keys
          .filter { it.startsWith(KEY_POSTED_COUNT_PREFIX) && it != todayKey }
          .forEach { edit.remove(it) }
        edit.commit()
      }
    }

    fun clearPrefs(context: Context) {
      synchronized(prefsLock) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
      }
    }

    private fun postedCountKey(today: String) = "$KEY_POSTED_COUNT_PREFIX$today"

    private fun postedCountForDay(prefs: SharedPreferences, today: String): Int =
      prefs.getInt(postedCountKey(today), 0)

    private fun markPosted(prefs: SharedPreferences, kind: BriefKind, dueDay: String, today: String) {
      synchronized(prefsLock) {
        val prevCount = postedCountForDay(prefs, today)
        val todayKey = postedCountKey(today)
        val edit = prefs.edit()
          .putString(kind.name, dueDay)
          .putInt(todayKey, prevCount + 1)
        prefs.all.keys
          .filter { it.startsWith(KEY_POSTED_COUNT_PREFIX) && it != todayKey }
          .forEach { edit.remove(it) }
        edit.commit()
      }
    }

    private fun log(msg: String) {
      if (BuildConfig.DEBUG) Log.i(TAG, msg) // never the text: it is the user's day
    }
  }
}
