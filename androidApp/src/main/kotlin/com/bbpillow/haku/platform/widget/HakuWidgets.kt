package com.bbpillow.haku.platform.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.QuickNoteActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.TAB_PLAN
import com.bbpillow.haku.TAB_TODAY
import com.bbpillow.haku.capture.appointmentTitle
import com.bbpillow.haku.capture.appointmentsOfDay
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.platform.signals.CalendarReader
import com.bbpillow.haku.surface.widget.AppointmentSlot
import com.bbpillow.haku.surface.widget.WidgetConfigRecord
import com.bbpillow.haku.surface.widget.WidgetText
import com.bbpillow.haku.surface.widget.YearProgressDetail
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared by every Haku widget: any update redraws all kinds, resize re-renders, and delete clears config. */
abstract class HakuWidgetProvider : AppWidgetProvider() {
  override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
    val pending = goAsync()
    val app = context.applicationContext
    (app as HakuApplication).graph.scope.launch {
      try {
        HakuWidget.update(app)
      } finally {
        pending.finish()
      }
    }
  }

  override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
    onUpdate(context, manager, intArrayOf(appWidgetId))
  }

  override fun onDeleted(context: Context, appWidgetIds: IntArray) {
    val pending = goAsync()
    val graph = (context.applicationContext as HakuApplication).graph
    graph.scope.launch {
      try {
        graph.io { appWidgetIds.forEach { widgetConfigs.delete(it) } }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("HakuWidgets", "config delete failed: ${e::class.simpleName}")
      } finally {
        pending.finish()
      }
    }
  }
}

class NextAppointmentWidget : HakuWidgetProvider()
class QuickNoteWidget : HakuWidgetProvider()
class YearProgressWidget : HakuWidgetProvider()
class TasksWidget : HakuWidgetProvider()
class WeekStripWidget : HakuWidgetProvider()
class MonthWidget : HakuWidgetProvider()

/** The done tick on the task widget: a PendingIntent of ours only, runs the Tasks screen's own toggle, then redraws. */
class WidgetActionReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != ACTION_TOGGLE) return
    val id = intent.getStringExtra(EXTRA_TASK_ID) ?: return
    val pending = goAsync()
    val app = context.applicationContext
    val graph = (app as HakuApplication).graph
    graph.scope.launch {
      try {
        graph.io { tasksPresenter.toggleDone(id) }
        HakuWidget.update(app)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("HakuWidgets", "toggle failed: ${e::class.simpleName}")
      } finally {
        pending.finish()
      }
    }
  }

  companion object {
    const val ACTION_TOGGLE = "com.bbpillow.haku.widget.TOGGLE_TASK"
    const val EXTRA_TASK_ID = "task_id"
  }
}

/** Coordinates all widgets besides [HakuWidget]. Each reads only what it shows when placed. */
internal object HakuWidgets {
  private const val TAG = "HakuWidgets"
  private const val DAY_MS = 86_400_000L
  private const val MIN_MS = 60_000L
  private const val RECENT_NOTE_DAYS = 7

  private class Gate(val lockEnabled: Boolean, val onboarded: Boolean)

  suspend fun updateAll(app: Context) {
    val manager = AppWidgetManager.getInstance(app)
    val now = System.currentTimeMillis()
    val tz = tzMinutes(now)
    suspend fun <T : Any> run(cls: Class<T>, draw: suspend (IntArray) -> Unit) {
      val ids = manager.getAppWidgetIds(ComponentName(app, cls))
      if (ids.isEmpty()) return
      try {
        draw(ids)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "${cls.simpleName} failed: ${e::class.simpleName}")
      }
    }
    run(QuickNoteWidget::class.java) { ids -> quickNote(app, manager, ids, now, tz) }
    run(YearProgressWidget::class.java) { ids -> year(app, manager, ids, now, tz) }
    run(NextAppointmentWidget::class.java) { ids -> next(app, manager, ids, now, tz) }
    run(TasksWidget::class.java) { ids -> TasksWidgetRenderer.update(app, manager, ids, now, tz) }
    run(WeekStripWidget::class.java) { ids -> CalendarWidgetsRenderer.updateWeek(app, manager, ids, now, tz) }
    run(MonthWidget::class.java) { ids -> CalendarWidgetsRenderer.updateMonth(app, manager, ids, now, tz) }
  }

  private fun hidden(gate: Gate, config: WidgetConfigRecord) = (gate.lockEnabled && !config.showWhenLocked) || !gate.onboarded

  private fun tzMinutes(now: Long) = TimeZone.getDefault().getOffset(now) / MIN_MS.toInt()

  // ---- จดเร็ว ----
  private suspend fun quickNote(app: Context, manager: AppWidgetManager, ids: IntArray, now: Long, tz: Int) {
    val graph = (app as HakuApplication).graph
    val todayEpoch = WidgetText.epochDayOf(now, tz)
    val (gate, cfgs, latestNote) = graph.io {
      val prof = profile.load()
      val g = Gate(prof.lockEnabled, prof.onboarded)
      val c = ids.associateWith { widgetConfigs.get(it) }
      val allowRead = c.values.any { !hidden(g, it) }
      val note = if (allowRead) {
        (0 until RECENT_NOTE_DAYS).firstNotNullOfOrNull { offset ->
          val day = MemoryFormat.dayOf((todayEpoch - offset) * DAY_MS)
          diary.readDay(day, tz).lastOrNull { it.provenance == Provenance.USER_TYPED }?.text
        }?.let(WidgetText::stripTimePrefix)?.takeIf { it.isNotEmpty() }
      } else {
        null
      }
      Triple(g, c, note)
    }

    ids.forEach { id ->
      val cfg = cfgs.getValue(id)
      val p = WidgetPalette.of(cfg)
      val views = RemoteViews(app.packageName, R.layout.widget_quicknote).apply {
        p.paintCard(this)
        p.textColor(this, R.id.qn_label) { it.text }
        p.textColor(this, R.id.qn_latest) { it.muted }
        val line = when {
          hidden(gate, cfg) -> "แตะเพื่อจดเร็ว"
          latestNote != null -> "ล่าสุด: $latestNote"
          else -> "แตะเพื่อจดไว้ก่อนลืม"
        }
        setTextViewText(R.id.qn_latest, line)

        p.tint(this, R.id.qn_type) { it.buttonBg }
        p.iconTint(this, R.id.qn_type_icon) { it.buttonText }
        p.tint(this, R.id.qn_voice) { it.secondaryBtnBg }
        p.iconTint(this, R.id.qn_voice_icon) { it.text }

        val openNote = activityIntent(app, id * 10 + 1, QuickNoteActivity.intent(app))
        setOnClickPendingIntent(R.id.widget_root, openNote)
        setOnClickPendingIntent(R.id.qn_type, openNote)
        setOnClickPendingIntent(R.id.qn_voice, activityIntent(app, id * 10 + 2, QuickNoteActivity.intent(app)))
      }
      manager.updateAppWidget(id, views)
    }
  }

  // ---- ความคืบหน้าของปี (2x2 + 4x1 responsive) ----
  private suspend fun year(app: Context, manager: AppWidgetManager, ids: IntArray, now: Long, tz: Int) {
    val graph = (app as HakuApplication).graph
    val cfgs = graph.io { ids.associateWith { widgetConfigs.get(it) } }
    val detail = WidgetText.yearProgressDetail(now, tz)

    ids.forEach { id ->
      val p = WidgetPalette.of(cfgs.getValue(id))
      val compact = buildYearView(app, p, id, R.layout.widget_year, detail, wide = false)
      val wide = buildYearView(app, p, id, R.layout.widget_year_wide, detail, wide = true)
      val responsive = RemoteViews(mapOf(SizeF(100f, 100f) to compact, SizeF(220f, 50f) to wide))
      manager.updateAppWidget(id, responsive)
    }
  }

  private fun buildYearView(
    app: Context,
    p: WidgetPalette,
    id: Int,
    layoutId: Int,
    y: YearProgressDetail,
    wide: Boolean,
  ): RemoteViews = RemoteViews(app.packageName, layoutId).apply {
    p.paintCard(this)
    if (wide) {
      setTextViewText(R.id.yr_year, y.year.toString())
      p.textColor(this, R.id.yr_year) { it.text }
      p.textColor(this, R.id.yr_pct) { it.text }
      p.textColor(this, R.id.yr_passed) { it.muted }
      p.textColor(this, R.id.yr_left) { it.muted }
      setTextViewText(R.id.yr_passed, y.wideMetaText)
      intArrayOf(R.id.yr_tick1, R.id.yr_tick2, R.id.yr_tick3).forEach { tid ->
        p.tint(this, tid) { it.progressTick }
      }
    } else {
      setTextViewText(R.id.yr_year, "ปี ${y.year}")
      p.textColor(this, R.id.yr_year) { it.muted }
      p.textColor(this, R.id.yr_pct) { it.text }
      p.textColor(this, R.id.yr_passed) { it.text }
      p.textColor(this, R.id.yr_left) { it.muted }
      setTextViewText(R.id.yr_passed, y.compactPassedText)
    }
    setTextViewText(R.id.yr_pct, y.pctText)
    setProgressBar(R.id.yr_progress, 1000, y.pctTenths, false)
    p.progress(this, R.id.yr_progress)
    setTextViewText(R.id.yr_left, y.leftText)
    setOnClickPendingIntent(R.id.widget_root, activityIntent(app, id * 10, MainActivity.intent(app, TAB_PLAN)))
  }

  // ---- นัดถัดไป (3x2) ----
  private suspend fun next(app: Context, manager: AppWidgetManager, ids: IntArray, now: Long, tz: Int) {
    val graph = (app as HakuApplication).graph
    val dayStart = now.plus(tz * MIN_MS).floorDiv(DAY_MS) * DAY_MS - tz * MIN_MS
    val (gate, cfgs, rawSlots, offer) = graph.io {
      val prof = profile.load()
      val g = Gate(prof.lockEnabled, prof.onboarded)
      val c = ids.associateWith { widgetConfigs.get(it) }
      if (!prof.onboarded) {
        Tuple4(g, c, emptyList(), null)
      } else {
        val appts = events.appointmentsOfDay(dayStart)
        val actOffer = pendingOffers.active(now).firstOrNull()
        Tuple4(g, c, appts, actOffer)
      }
    }

    val liveLocations = if (gate.onboarded) {
      withContext(Dispatchers.IO) {
        CalendarReader.read(app, dayStart, dayStart + DAY_MS)
          .filter { !it.canceled && !it.declined && !it.location.isNullOrBlank() }
          .associate { (it.beginUtcMs to it.title?.trim().orEmpty()) to it.location!!.trim() }
      }
    } else {
      emptyMap()
    }

    val slots = rawSlots.map { ev ->
      val title = ev.appointmentTitle()
      val loc = liveLocations[ev.timeUtcMs to title]
      AppointmentSlot(ev.timeUtcMs, ev.endUtcMs, title, loc)
    }

    ids.forEach { id ->
      val cfg = cfgs.getValue(id)
      val p = WidgetPalette.of(cfg)
      val views = if (hidden(gate, cfg)) {
        p.lockedViews(app, id * 10)
      } else {
        val card = WidgetText.nextAppointmentCard(slots, now, tz)
        RemoteViews(app.packageName, R.layout.widget_next).apply {
          p.paintCard(this)
          p.textColor(this, R.id.nx_label) { it.muted }

          if (card.countdownText == null) {
            setViewVisibility(R.id.nx_countdown, View.GONE)
          } else {
            setViewVisibility(R.id.nx_countdown, View.VISIBLE)
            setTextViewText(R.id.nx_countdown, card.countdownText)
            p.textColor(this, R.id.nx_countdown) { it.redText }
          }

          if (card.hasAppointment) {
            setViewVisibility(R.id.nx_bar, View.VISIBLE)
            p.tint(this, R.id.nx_bar) { it.redAccent }
          } else {
            setViewVisibility(R.id.nx_bar, View.GONE)
          }

          setTextViewText(R.id.nx_title, card.title)
          p.textColor(this, R.id.nx_title) { it.text }

          if (card.timePlaceText == null) {
            setViewVisibility(R.id.nx_sub, View.GONE)
          } else {
            setViewVisibility(R.id.nx_sub, View.VISIBLE)
            setTextViewText(R.id.nx_sub, card.timePlaceText)
            p.textColor(this, R.id.nx_sub) { it.muted }
          }

          if (offer == null) {
            setViewVisibility(R.id.nx_offer, View.GONE)
          } else {
            val hhmm = MemoryFormat.formatUtc(offer.startUtcMs + tz * MIN_MS).substring(11, 16)
            setViewVisibility(R.id.nx_offer, View.VISIBLE)
            setInt(R.id.nx_offer, "setBackgroundResource", p.offerBoxRes())
            setTextViewText(R.id.nx_offer, "Haku เสนอ $hhmm · ${offer.title}")
            p.textColor(this, R.id.nx_offer) { it.purpleText }
          }

          if (card.remainingText == null) {
            setViewVisibility(R.id.nx_more, View.GONE)
          } else {
            setViewVisibility(R.id.nx_more, View.VISIBLE)
            setTextViewText(R.id.nx_more, card.remainingText)
            p.textColor(this, R.id.nx_more) { it.muted }
          }

          setOnClickPendingIntent(R.id.widget_root, activityIntent(app, id * 10, MainActivity.intent(app, TAB_TODAY)))
        }
      }
      manager.updateAppWidget(id, views)
    }
  }

  private data class Tuple4<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
