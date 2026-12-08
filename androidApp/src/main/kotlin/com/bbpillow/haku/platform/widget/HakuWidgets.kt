package com.bbpillow.haku.platform.widget

import android.Manifest
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.QuickNoteActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.TAB_PLAN
import com.bbpillow.haku.TAB_TODAY
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.appointmentTitle
import com.bbpillow.haku.capture.appointmentsOfDay
import com.bbpillow.haku.platform.signals.CalendarReader
import com.bbpillow.haku.surface.home.HomeWidget
import com.bbpillow.haku.surface.tasks.TaskRowUi
import com.bbpillow.haku.surface.widget.AppointmentSlot
import com.bbpillow.haku.surface.widget.TaskWidgetChoice
import com.bbpillow.haku.surface.widget.WidgetConfigRecord
import com.bbpillow.haku.surface.widget.WidgetText
import com.bbpillow.haku.task.TaskQuadrant
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared by every Haku widget: any update redraws all kinds, and a removed widget forgets its settings. */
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

/** Draws the five widgets besides [HakuWidget]. Each reads only what it shows; nothing is read with no widget placed. */
internal object HakuWidgets {
  private const val TAG = "HakuWidgets"
  private const val DAY_MS = 86_400_000L
  private const val MIN_MS = 60_000L
  private const val TASK_ROWS = 3
  private const val WEEK_TITLES = 2
  private const val MONTH_ROWS = 6

  /** What each widget needs to decide whether to hide private text. */
  private class Gate(val lockEnabled: Boolean, val onboarded: Boolean)

  suspend fun updateAll(app: Context) {
    val manager = AppWidgetManager.getInstance(app)
    suspend fun <T : Any> run(cls: Class<T>, draw: suspend (IntArray) -> Unit) {
      val ids = manager.getAppWidgetIds(ComponentName(app, cls))
      if (ids.isEmpty()) return
      try {
        draw(ids)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "${cls.simpleName} failed: ${e::class.simpleName}") // never the text
      }
    }
    run(QuickNoteWidget::class.java) { ids -> ids.forEach { manager.updateAppWidget(it, quickNote(app, config(app, it))) } }
    run(YearProgressWidget::class.java) { ids -> ids.forEach { manager.updateAppWidget(it, year(app, config(app, it))) } }
    run(NextAppointmentWidget::class.java) { ids -> next(app, manager, ids) }
    run(TasksWidget::class.java) { ids -> tasks(app, manager, ids) }
    run(WeekStripWidget::class.java) { ids -> week(app, manager, ids) }
    run(MonthWidget::class.java) { ids -> month(app, manager, ids) }
  }

  private suspend fun config(app: Context, id: Int): WidgetConfigRecord =
    (app as HakuApplication).graph.io { widgetConfigs.get(id) }

  private suspend fun gate(app: Context): Gate = (app as HakuApplication).graph.io {
    val p = profile.load()
    Gate(p.lockEnabled, p.onboarded)
  }

  private fun hidden(gate: Gate, config: WidgetConfigRecord) = (gate.lockEnabled && !config.showWhenLocked) || !gate.onboarded

  private fun tzMinutes(now: Long) = TimeZone.getDefault().getOffset(now) / MIN_MS.toInt()

  private fun open(app: Context, views: RemoteViews, id: Int, tab: Int) =
    views.setOnClickPendingIntent(R.id.widget_root, activityIntent(app, id * 10, MainActivity.intent(app, tab)))

  // ---- จดเร็ว ----
  private fun quickNote(app: Context, config: WidgetConfigRecord) = RemoteViews(app.packageName, R.layout.widget_quicknote).apply {
    val p = WidgetPalette.of(config)
    p.paint(this, listOf(R.id.qn_label))
    p.button(this, R.id.qn_button)
    setOnClickPendingIntent(R.id.widget_root, activityIntent(app, 1, QuickNoteActivity.intent(app)))
  }

  // ---- ความคืบหน้าของปี ----
  private fun year(app: Context, config: WidgetConfigRecord) = RemoteViews(app.packageName, R.layout.widget_year).apply {
    val now = System.currentTimeMillis()
    val y = WidgetText.yearProgress(now, tzMinutes(now))
    WidgetPalette.of(config).paint(this, listOf(R.id.yr_pct, R.id.yr_passed), listOf(R.id.yr_year, R.id.yr_left))
    setTextViewText(R.id.yr_year, y.year.toString())
    setTextViewText(R.id.yr_pct, "${y.pct}%")
    setTextViewText(R.id.yr_passed, y.passedText)
    setTextViewText(R.id.yr_left, y.leftText)
    setOnClickPendingIntent(R.id.widget_root, activityIntent(app, 2, MainActivity.intent(app, TAB_PLAN)))
  }

  // ---- นัดถัดไป ----
  private suspend fun next(app: Context, manager: AppWidgetManager, ids: IntArray) {
    val graph = (app as HakuApplication).graph
    val now = System.currentTimeMillis()
    val tz = tzMinutes(now)
    val gate = gate(app)
    val slots = graph.io {
      val dayStart = now.plus(tz * MIN_MS).floorDiv(DAY_MS) * DAY_MS - tz * MIN_MS
      events.appointmentsOfDay(dayStart).map { AppointmentSlot(it.timeUtcMs, it.endUtcMs, it.appointmentTitle()) }
    }
    ids.forEach { id ->
      val cfg = config(app, id)
      val p = WidgetPalette.of(cfg)
      val views = RemoteViews(app.packageName, R.layout.widget_next)
      p.paint(views, listOf(R.id.nx_line), listOf(R.id.nx_label, R.id.nx_more))
      if (hidden(gate, cfg)) {
        views.setTextViewText(R.id.nx_label, HomeWidget.BARE_TITLE)
        views.setTextViewText(R.id.nx_line, if (gate.onboarded) HomeWidget.LOCKED_LINE else "")
        views.setViewVisibility(R.id.nx_more, View.GONE)
      } else {
        val t = WidgetText.nextAppointment(slots, now, tz)
        views.setTextViewText(R.id.nx_label, t.title)
        views.setTextViewText(R.id.nx_line, t.line.orEmpty())
        views.setTextViewText(R.id.nx_more, t.more.orEmpty())
        views.setViewVisibility(R.id.nx_more, if (t.more == null) View.GONE else View.VISIBLE)
      }
      open(app, views, id, TAB_TODAY)
      manager.updateAppWidget(id, views)
    }
  }

  // ---- งานสำคัญ ----
  private suspend fun tasks(app: Context, manager: AppWidgetManager, ids: IntArray) {
    val graph = (app as HakuApplication).graph
    val gate = gate(app)
    val quadrants = graph.io { tasksPresenter.load().quadrants }
    ids.forEach { id ->
      val cfg = config(app, id)
      val p = WidgetPalette.of(cfg)
      val views = RemoteViews(app.packageName, R.layout.widget_tasks)
      p.paint(views, listOf(R.id.tk_title))
      (0 until 4).forEach { views.setViewVisibility(rowId(it), View.GONE) }
      if (hidden(gate, cfg)) {
        views.setTextViewText(R.id.tk_title, HomeWidget.BARE_TITLE)
        showLine(views, p, 0, if (gate.onboarded) HomeWidget.LOCKED_LINE else "") { it.muted }
      } else {
        when (val choice = WidgetText.taskChoice(cfg.fields)) {
          is TaskWidgetChoice.All -> allBoxes(views, p, quadrants.associate { q -> q.quadrant to q.rows.count { !it.isDone } })
          is TaskWidgetChoice.One -> oneBox(app, views, p, id, choice.quadrant, quadrants.first { it.quadrant == choice.quadrant }.rows.filter { !it.isDone })
        }
      }
      open(app, views, id, TAB_PLAN)
      manager.updateAppWidget(id, views)
    }
  }

  private fun rowId(i: Int) = intArrayOf(R.id.tk_row0, R.id.tk_row1, R.id.tk_row2, R.id.tk_row3)[i]
  private fun tickId(i: Int) = intArrayOf(R.id.tk_tick0, R.id.tk_tick1, R.id.tk_tick2, R.id.tk_tick3)[i]
  private fun nameId(i: Int) = intArrayOf(R.id.tk_name0, R.id.tk_name1, R.id.tk_name2, R.id.tk_name3)[i]
  private fun dueId(i: Int) = intArrayOf(R.id.tk_due0, R.id.tk_due1, R.id.tk_due2, R.id.tk_due3)[i]

  /** A text-only row: no tick, no due line. */
  private fun showLine(views: RemoteViews, p: WidgetPalette, i: Int, text: String, color: (WidgetPalette.Colors) -> Int) {
    views.setViewVisibility(rowId(i), View.VISIBLE)
    views.setViewVisibility(tickId(i), View.GONE)
    views.setViewVisibility(dueId(i), View.GONE)
    views.setTextViewText(nameId(i), text)
    p.textColor(views, nameId(i), color)
  }

  private fun quadrantColor(q: TaskQuadrant): (WidgetPalette.Colors) -> Int = when (q) {
    TaskQuadrant.IMPORTANT_URGENT -> { c -> c.red }
    TaskQuadrant.IMPORTANT -> { c -> c.blue }
    else -> { c -> c.text }
  }

  private fun allBoxes(views: RemoteViews, p: WidgetPalette, counts: Map<TaskQuadrant, Int>) {
    views.setTextViewText(R.id.tk_title, "งานของฉัน")
    TaskQuadrant.entries.forEachIndexed { i, q ->
      showLine(views, p, i, WidgetText.taskTitle(q, counts[q] ?: 0), quadrantColor(q))
    }
  }

  private fun oneBox(app: Context, views: RemoteViews, p: WidgetPalette, widgetId: Int, q: TaskQuadrant, open: List<TaskRowUi>) {
    views.setTextViewText(R.id.tk_title, WidgetText.taskTitle(q, open.size))
    p.textColor(views, R.id.tk_title, quadrantColor(q))
    if (open.isEmpty()) return showLine(views, p, 0, "ไม่มีงานค้าง") { it.muted }
    open.take(TASK_ROWS).forEachIndexed { i, row ->
      views.setViewVisibility(rowId(i), View.VISIBLE)
      views.setTextViewText(nameId(i), row.title)
      p.textColor(views, nameId(i)) { it.text }
      val due = row.dueText?.let { if (row.isOverdue) "เลยกำหนด $it" else it }
      views.setTextViewText(dueId(i), due.orEmpty())
      p.textColor(views, dueId(i)) { if (row.isOverdue) it.red else it.muted }
      views.setViewVisibility(dueId(i), if (due == null) View.GONE else View.VISIBLE)
      if (row.fromCalendar) {
        views.setViewVisibility(tickId(i), View.INVISIBLE) // today's appointments are changed in the calendar
      } else {
        views.setViewVisibility(tickId(i), View.VISIBLE)
        p.textColor(views, tickId(i)) { it.text }
        views.setContentDescription(tickId(i), "ทำเสร็จ ${row.title}")
        val toggle = Intent(app, WidgetActionReceiver::class.java)
          .setAction(WidgetActionReceiver.ACTION_TOGGLE)
          .putExtra(WidgetActionReceiver.EXTRA_TASK_ID, row.id)
        views.setOnClickPendingIntent(
          tickId(i),
          PendingIntent.getBroadcast(app, row.id.hashCode(), toggle, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
      }
      // ponytail: a task row opens the Tasks tab, not that task's editor (no deep link without touching MainShell)
      views.setOnClickPendingIntent(nameId(i), activityIntent(app, widgetId * 10 + 1 + i, MainActivity.intent(app, TAB_PLAN)))
    }
  }

  // ---- calendar helpers ----
  private fun canReadCalendar(app: Context) = app.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

  private suspend fun calendarRows(app: Context, fromDay: Long, toDay: Long, tz: Int): List<CalendarRowInput> = withContext(Dispatchers.IO) {
    CalendarReader.read(app, fromDay * DAY_MS - tz * MIN_MS, toDay * DAY_MS - tz * MIN_MS)
      .filter { !it.canceled && !it.declined }
  }

  // ---- แถบสัปดาห์ ----
  private val WEEK_IDS = listOf(
    intArrayOf(R.id.wk_wd0, R.id.wk_n0, R.id.wk_a0, R.id.wk_b0), intArrayOf(R.id.wk_wd1, R.id.wk_n1, R.id.wk_a1, R.id.wk_b1),
    intArrayOf(R.id.wk_wd2, R.id.wk_n2, R.id.wk_a2, R.id.wk_b2), intArrayOf(R.id.wk_wd3, R.id.wk_n3, R.id.wk_a3, R.id.wk_b3),
    intArrayOf(R.id.wk_wd4, R.id.wk_n4, R.id.wk_a4, R.id.wk_b4), intArrayOf(R.id.wk_wd5, R.id.wk_n5, R.id.wk_a5, R.id.wk_b5),
    intArrayOf(R.id.wk_wd6, R.id.wk_n6, R.id.wk_a6, R.id.wk_b6),
  )

  private suspend fun week(app: Context, manager: AppWidgetManager, ids: IntArray) {
    val now = System.currentTimeMillis()
    val tz = tzMinutes(now)
    val gate = gate(app)
    val cells = WidgetText.weekCells(now, tz)
    val rows = calendarRows(app, cells.first().epochDay, cells.last().epochDay + 1, tz)
    ids.forEach { id ->
      val cfg = config(app, id)
      val p = WidgetPalette.of(cfg)
      val views = RemoteViews(app.packageName, R.layout.widget_week)
      p.paint(views, listOf(R.id.wk_title))
      val hide = hidden(gate, cfg)
      views.setTextViewText(R.id.wk_title, if (hide && gate.onboarded) "Haku · ${HomeWidget.LOCKED_LINE}" else "สัปดาห์นี้")
      cells.forEachIndexed { i, cell ->
        val (wd, n, a, b) = WEEK_IDS[i].toList()
        views.setTextViewText(wd, cell.weekday)
        p.textColor(views, wd) { it.muted }
        views.setTextViewText(n, cell.day.toString())
        p.chip(views, n, cell.isToday)
        val titles = if (hide) emptyList() else rows.filter { cell.epochDay in WidgetText.daysOf(it.beginUtcMs, it.endUtcMs, it.allDay, tz) }
          .sortedBy { it.beginUtcMs }.map { it.title?.trim().orEmpty().ifEmpty { "นัด" } }
        views.setTextViewText(a, titles.getOrNull(0).orEmpty())
        views.setTextViewText(b, if (titles.size > WEEK_TITLES) "+${titles.size - 1}" else titles.getOrNull(1).orEmpty())
        p.textColor(views, a) { it.text }
        p.textColor(views, b) { it.text }
      }
      open(app, views, id, TAB_PLAN)
      manager.updateAppWidget(id, views)
    }
  }

  // ---- ปฏิทินเดือน ----
  private suspend fun month(app: Context, manager: AppWidgetManager, ids: IntArray) {
    val now = System.currentTimeMillis()
    val tz = tzMinutes(now)
    val gate = gate(app)
    val today = WidgetText.epochDayOf(now, tz)
    val firstOfMonth = today - (WidgetText.monthGrid(now, tz, emptySet()).todayDay - 1)
    val length = WidgetText.daysInMonth(civilYear(now, tz), civilMonth(now, tz))
    val rows = calendarRows(app, firstOfMonth, firstOfMonth + length, tz)
    val eventDays = rows.flatMapTo(HashSet()) { WidgetText.daysOf(it.beginUtcMs, it.endUtcMs, it.allDay, tz).toList() }
    val canRead = canReadCalendar(app)
    ids.forEach { id ->
      val cfg = config(app, id)
      val p = WidgetPalette.of(cfg)
      val hide = hidden(gate, cfg)
      val grid = WidgetText.monthGrid(now, tz, if (hide) emptySet() else eventDays)
      val views = RemoteViews(app.packageName, R.layout.widget_month)
      p.paint(views, listOf(R.id.m_title), listOf(R.id.m_free))
      views.setTextViewText(R.id.m_title, grid.monthName)
      val showFree = !hide && canRead
      views.setTextViewText(R.id.m_free, "ว่าง ${grid.freeDays} วัน")
      views.setViewVisibility(R.id.m_free, if (showFree) View.VISIBLE else View.GONE)
      listOf("อา", "จ", "อ", "พ", "พฤ", "ศ", "ส").forEachIndexed { i, d ->
        val hid = intArrayOf(R.id.m_h0, R.id.m_h1, R.id.m_h2, R.id.m_h3, R.id.m_h4, R.id.m_h5, R.id.m_h6)[i]
        views.setTextViewText(hid, d)
        p.textColor(views, hid) { it.muted }
      }
      views.removeAllViews(R.id.m_rows)
      grid.weeks.take(MONTH_ROWS).forEach { week -> views.addView(R.id.m_rows, monthRow(app, p, grid, week)) }
      open(app, views, id, TAB_PLAN)
      manager.updateAppWidget(id, views)
    }
  }

  private fun civilYear(now: Long, tz: Int) = WidgetText.yearProgress(now, tz).year
  private fun civilMonth(now: Long, tz: Int): Int =
    com.bbpillow.haku.memory.MemoryFormat.dayOf(now + tz * MIN_MS).substring(5, 7).toInt()

  private fun monthRow(app: Context, p: WidgetPalette, grid: com.bbpillow.haku.surface.widget.MonthGrid, week: List<Int>): RemoteViews {
    val row = RemoteViews(app.packageName, R.layout.widget_month_row)
    val cellIds = intArrayOf(R.id.m_c0, R.id.m_c1, R.id.m_c2, R.id.m_c3, R.id.m_c4, R.id.m_c5, R.id.m_c6)
    val dotIds = intArrayOf(R.id.m_d0, R.id.m_d1, R.id.m_d2, R.id.m_d3, R.id.m_d4, R.id.m_d5, R.id.m_d6)
    week.forEachIndexed { i, day ->
      row.setTextViewText(cellIds[i], if (day == 0) "" else day.toString())
      p.chip(row, cellIds[i], day == grid.todayDay)
      p.tint(row, dotIds[i]) { it.text }
      row.setViewVisibility(dotIds[i], if (day in grid.eventDays) View.VISIBLE else View.INVISIBLE)
    }
    return row
  }
}
