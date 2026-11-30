package com.bbpillow.haku.platform.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.QuickNoteActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.surface.home.CaptureStatus
import com.bbpillow.haku.surface.home.HomeWidget
import com.bbpillow.haku.surface.home.HomeBriefUiState
import com.bbpillow.haku.surface.home.HomeWidgetOutput
import com.bbpillow.haku.surface.widget.WidgetConfigRecord
import java.util.TimeZone
import com.bbpillow.haku.surface.note.QuickNoteInput
import com.bbpillow.haku.surface.tasks.TaskDraft
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/**
 * P3.5 home-screen widget: 1–2 lines of the Home brief for this part of the day, what capture is doing, and a
 * "บันทึกด่วน" button. With the D11 lock on it shows only "Haku" + the button (core HomeWidget decides).
 * Redrawn hourly by the system (morning/midday/evening), after nightly/brief runs, on a note save, when the open stay
 * changes and when the app goes to the background.
 */
class HakuWidget : HakuWidgetProvider() {
  companion object {
    private const val TAG = "HakuWidget"

    /** Fire-and-forget [update], for callers that are not suspending. */
    fun refresh(context: Context) {
      val app = context.applicationContext
      (app as HakuApplication).graph.scope.launch { update(app) }
    }

    /** Redraws every placed Haku widget of every kind. No widget placed = nothing read. Never throws; a failed read draws the bare widget. */
    suspend fun update(context: Context) {
      val app = context.applicationContext
      HakuWidgets.updateAll(app)
      val manager = AppWidgetManager.getInstance(app)
      val ids = manager.getAppWidgetIds(ComponentName(app, HakuWidget::class.java))
      if (ids.isEmpty()) return
      val loaded = try {
        load(app)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "widget load failed: ${e::class.simpleName}") // never the text
        null
      }
      val graph = (app as HakuApplication).graph
      ids.forEach { id ->
        val config = graph.io { widgetConfigs.get(id) }
        val content = loaded?.let {
          HomeWidget.content(it.brief, it.lockEnabled, it.status, it.hour, config.showWhenLocked)
        } ?: HomeWidget.content(null, false, CaptureStatus.OFF)
        manager.updateAppWidget(id, views(app, content, config))
      }
    }

    private class Loaded(val brief: HomeBriefUiState?, val lockEnabled: Boolean, val onboarded: Boolean, val status: CaptureStatus, val hour: Int)

    private suspend fun load(app: Context): Loaded {
      val graph = (app as HakuApplication).graph
      val now = System.currentTimeMillis()
      val hour = ((now + TimeZone.getDefault().getOffset(now)).floorDiv(3_600_000L) % 24).toInt()
      val capturing = CaptureController.isEnabled(app)
      return graph.io {
        val p = profile.load()
        // locked (and not "show when locked") or not onboarded: the diary is not even read here; the decision of what
        // the launcher's process may see is made again in HomeWidget.content per widget
        if (!p.onboarded) return@io Loaded(null, p.lockEnabled, false, CaptureStatus.OFF, hour)
        if (p.lockEnabled && !anyShowsWhenLocked(app)) return@io Loaded(null, true, true, CaptureStatus.OFF, hour)
        compose(graph.today(now - 86_400_000L)) // the diary exists even if nobody opened the app (as Home does)
        compose(graph.today(now))
        val status = when {
          !capturing -> CaptureStatus.OFF
          CaptureController.recorder(app).openDwell(now) != null -> CaptureStatus.STAYING
          else -> CaptureStatus.MOVING
        }
        Loaded(home.load(now, p.style), p.lockEnabled, true, status, hour)
      }
    }

    /** True when any placed summary widget has "show when locked" on. Called on the DB thread. */
    private fun com.bbpillow.haku.AppGraph.Data.anyShowsWhenLocked(app: Context): Boolean {
      val ids = AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, HakuWidget::class.java))
      return ids.any { widgetConfigs.get(it).showWhenLocked }
    }

    private fun views(context: Context, content: HomeWidgetOutput, config: WidgetConfigRecord) =
      RemoteViews(context.packageName, R.layout.widget_haku).apply {
        val p = WidgetPalette.of(config)
        p.paint(this, listOf(R.id.widget_title, R.id.widget_body), listOf(R.id.widget_status))
        p.button(this, R.id.widget_note)
        setTextViewText(R.id.widget_title, content.title)
        setTextViewText(R.id.widget_body, content.body.orEmpty())
        setViewVisibility(R.id.widget_body, if (content.body == null) View.GONE else View.VISIBLE)
        setTextViewText(R.id.widget_status, content.status.orEmpty())
        setViewVisibility(R.id.widget_status, if (content.status == null) View.GONE else View.VISIBLE)
        // the app opens through its own D11 lock, as from the launcher
        setOnClickPendingIntent(R.id.widget_root, activityIntent(context, 0, Intent(context, MainActivity::class.java)))
        setOnClickPendingIntent(R.id.widget_note, activityIntent(context, 1, QuickNoteActivity.intent(context)))
      }

    /** QuickNoteActivity and the notification reply: saves one line as today's user note, then redraws. False = not saved. */
    suspend fun saveNote(context: Context, text: String): Boolean {
      val graph = (context.applicationContext as HakuApplication).graph
      val saved = try {
        graph.io { quickNote.save(QuickNoteInput(text, System.currentTimeMillis())) } != null
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "quick note failed: ${e::class.simpleName}")
        false
      }
      if (saved) update(context)
      return saved
    }

    /** QuickNoteActivity "ทำเป็นงาน": the text becomes an open task (no due day), then redraws. False = not saved. */
    suspend fun saveTask(context: Context, title: String): Boolean {
      val graph = (context.applicationContext as HakuApplication).graph
      val saved = try {
        graph.io { tasksPresenter.saveAndGet(null, TaskDraft(title = title, dueDay = null, important = false)) } != null
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "quick task failed: ${e::class.simpleName}")
        false
      }
      if (saved) update(context)
      return saved
    }
  }
}
