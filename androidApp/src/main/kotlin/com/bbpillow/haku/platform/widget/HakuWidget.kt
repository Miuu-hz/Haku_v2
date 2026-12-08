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
import com.bbpillow.haku.TAB_TODAY
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.surface.home.BriefPeriod
import com.bbpillow.haku.surface.home.CaptureStatus
import com.bbpillow.haku.surface.home.HomeBriefPresenter
import com.bbpillow.haku.surface.home.HomeBriefUiState
import com.bbpillow.haku.surface.note.QuickNoteInput
import com.bbpillow.haku.surface.tasks.TaskDraft
import com.bbpillow.haku.surface.widget.WidgetConfigRecord
import com.bbpillow.haku.surface.widget.WidgetText
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/**
 * Home-screen summary widget (3x2): time-of-day header + recording pill, appointment/waiting headline,
 * up to 2 upcoming appointments, and "จด" / "ถาม Haku" actions.
 */
class HakuWidget : HakuWidgetProvider() {
  companion object {
    private const val TAG = "HakuWidget"
    private const val MIN_MS = 60_000L

    fun refresh(context: Context) {
      val app = context.applicationContext
      (app as HakuApplication).graph.scope.launch { update(app) }
    }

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
        Log.e(TAG, "widget load failed: ${e::class.simpleName}")
        null
      }
      val graph = (app as HakuApplication).graph
      ids.forEach { id ->
        val config = graph.io { widgetConfigs.get(id) }
        manager.updateAppWidget(id, views(app, id, loaded, config))
      }
    }

    private class Loaded(
      val brief: HomeBriefUiState?,
      val lockEnabled: Boolean,
      val onboarded: Boolean,
      val status: CaptureStatus,
      val now: Long,
      val tz: Int,
      val hour: Int,
    )

    private suspend fun load(app: Context): Loaded {
      val graph = (app as HakuApplication).graph
      val now = System.currentTimeMillis()
      val tz = TimeZone.getDefault().getOffset(now) / MIN_MS.toInt()
      val hour = ((now + tz * MIN_MS).floorDiv(3_600_000L) % 24).toInt()
      val capturing = CaptureController.isEnabled(app)
      return graph.io {
        val p = profile.load()
        if (!p.onboarded) return@io Loaded(null, p.lockEnabled, false, CaptureStatus.OFF, now, tz, hour)
        if (p.lockEnabled && !anyShowsWhenLocked(app)) return@io Loaded(null, true, true, CaptureStatus.OFF, now, tz, hour)
        compose(graph.today(now - 86_400_000L))
        compose(graph.today(now))
        val status = when {
          !capturing -> CaptureStatus.OFF
          CaptureController.recorder(app).openDwell(now) != null -> CaptureStatus.STAYING
          else -> CaptureStatus.MOVING
        }
        Loaded(home.load(now, p.style), p.lockEnabled, true, status, now, tz, hour)
      }
    }

    private fun com.bbpillow.haku.AppGraph.Data.anyShowsWhenLocked(app: Context): Boolean {
      val ids = AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, HakuWidget::class.java))
      return ids.any { widgetConfigs.get(it).showWhenLocked }
    }

    private fun views(context: Context, id: Int, loaded: Loaded?, config: WidgetConfigRecord): RemoteViews {
      val p = WidgetPalette.of(config)
      val brief = loaded?.brief
      if (loaded == null || !loaded.onboarded || (loaded.lockEnabled && !config.showWhenLocked) || brief == null) {
        return p.lockedViews(context, id * 10)
      }
      val data = loaded
      return RemoteViews(context.packageName, R.layout.widget_haku).apply {
        p.paintCard(this)
        setTextViewText(R.id.hk_header, WidgetText.summaryHeader(data.now, data.tz))
        p.textColor(this, R.id.hk_header) { it.muted }

        if (data.status == CaptureStatus.OFF) {
          setViewVisibility(R.id.hk_rec_group, View.GONE)
        } else {
          setViewVisibility(R.id.hk_rec_group, View.VISIBLE)
          p.iconTint(this, R.id.hk_rec_dot) { it.greenAccent }
          p.textColor(this, R.id.hk_rec_label) { it.greenText }
        }

        val apptCount = brief.appointments?.let { it.rows.size + it.moreCount } ?: 0
        setTextViewText(R.id.hk_headline, WidgetText.summaryHeadline(apptCount, brief.waitingReplyCount))
        p.textColor(this, R.id.hk_headline) { it.text }

        val upcoming = brief.appointments?.rows?.filter { !it.isPast }.orEmpty()
        bindRows(this, p, upcoming, brief, data.hour)

        p.tint(this, R.id.widget_note) { it.secondaryBtnBg }
        p.iconTint(this, R.id.hk_note_icon) { it.text }
        p.textColor(this, R.id.hk_note_label) { it.text }

        p.tint(this, R.id.widget_ask) { it.buttonBg }
        p.iconTint(this, R.id.hk_ask_icon) { it.buttonText }
        p.textColor(this, R.id.hk_ask_label) { it.buttonText }

        setOnClickPendingIntent(R.id.widget_root, activityIntent(context, id * 10, Intent(context, MainActivity::class.java)))
        setOnClickPendingIntent(R.id.widget_note, activityIntent(context, id * 10 + 1, QuickNoteActivity.intent(context)))
        setOnClickPendingIntent(R.id.widget_ask, activityIntent(context, id * 10 + 2, MainActivity.intent(context, TAB_TODAY)))
      }
    }

    private fun bindRows(
      views: RemoteViews,
      p: WidgetPalette,
      upcoming: List<com.bbpillow.haku.surface.home.AppointmentRow>,
      brief: HomeBriefUiState,
      hour: Int,
    ) {
      val rowIds = intArrayOf(R.id.hk_row0, R.id.hk_row1)
      val timeIds = intArrayOf(R.id.hk_time0, R.id.hk_time1)
      val titleIds = intArrayOf(R.id.hk_title0, R.id.hk_title1)
      rowIds.forEach { views.setViewVisibility(it, View.GONE) }

      if (upcoming.isNotEmpty()) {
        upcoming.take(2).forEachIndexed { i, row ->
          views.setViewVisibility(rowIds[i], View.VISIBLE)
          views.setViewVisibility(timeIds[i], View.VISIBLE)
          views.setTextViewText(timeIds[i], row.timeText)
          p.textColor(views, timeIds[i]) { if (row.isNext) it.redText else it.text }
          views.setTextViewText(titleIds[i], row.title)
          p.textColor(views, titleIds[i]) { it.text }
        }
      } else {
        val lookedBack = brief.period == BriefPeriod.MORNING || hour < HomeBriefPresenter.MORNING_START_HOUR
        val places = brief.stats?.takeIf { lookedBack && it.placeCount > 0 }?.placeCount
        if (places != null) {
          views.setViewVisibility(rowIds[0], View.VISIBLE)
          views.setViewVisibility(timeIds[0], View.GONE)
          views.setTextViewText(titleIds[0], "เมื่อวานออกนอกบ้าน $places แห่ง")
          p.textColor(views, titleIds[0]) { it.muted }
        }
      }
    }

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
