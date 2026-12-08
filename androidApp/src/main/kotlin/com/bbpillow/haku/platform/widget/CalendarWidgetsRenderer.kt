package com.bbpillow.haku.platform.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.TAB_PLAN
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.CaptureTypes
import com.bbpillow.haku.capture.appointmentTitle
import com.bbpillow.haku.platform.signals.CalendarReader
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.widget.WidgetConfigRecord
import com.bbpillow.haku.surface.widget.WidgetText
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.normalized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Renders the 4x2 Week Strip widget and 4x4 5-Week Calendar widget. */
internal object CalendarWidgetsRenderer {
  private const val DAY_MS = 86_400_000L
  private const val MIN_MS = 60_000L
  private const val WEEK_CHIPS = 2
  private const val MONTH_CHIPS = 3

  private data class CalChip(val sortKey: Long, val label: String, val tone: ChipTone)

  private val WEEK_IDS = listOf(
    intArrayOf(R.id.wk_wd0, R.id.wk_n0, R.id.wk_a0, R.id.wk_b0, R.id.wk_m0),
    intArrayOf(R.id.wk_wd1, R.id.wk_n1, R.id.wk_a1, R.id.wk_b1, R.id.wk_m1),
    intArrayOf(R.id.wk_wd2, R.id.wk_n2, R.id.wk_a2, R.id.wk_b2, R.id.wk_m2),
    intArrayOf(R.id.wk_wd3, R.id.wk_n3, R.id.wk_a3, R.id.wk_b3, R.id.wk_m3),
    intArrayOf(R.id.wk_wd4, R.id.wk_n4, R.id.wk_a4, R.id.wk_b4, R.id.wk_m4),
    intArrayOf(R.id.wk_wd5, R.id.wk_n5, R.id.wk_a5, R.id.wk_b5, R.id.wk_m5),
    intArrayOf(R.id.wk_wd6, R.id.wk_n6, R.id.wk_a6, R.id.wk_b6, R.id.wk_m6),
  )

  private val MONTH_HEADERS = intArrayOf(R.id.m_h0, R.id.m_h1, R.id.m_h2, R.id.m_h3, R.id.m_h4, R.id.m_h5, R.id.m_h6)
  private val MONTH_CELL_IDS = intArrayOf(R.id.m_c0, R.id.m_c1, R.id.m_c2, R.id.m_c3, R.id.m_c4, R.id.m_c5, R.id.m_c6)
  private val MONTH_OVERFLOW_IDS = intArrayOf(R.id.m_o0, R.id.m_o1, R.id.m_o2, R.id.m_o3, R.id.m_o4, R.id.m_o5, R.id.m_o6)
  private val MONTH_CHIP_IDS = arrayOf(
    intArrayOf(R.id.m_e0_0, R.id.m_e0_1, R.id.m_e0_2),
    intArrayOf(R.id.m_e1_0, R.id.m_e1_1, R.id.m_e1_2),
    intArrayOf(R.id.m_e2_0, R.id.m_e2_1, R.id.m_e2_2),
    intArrayOf(R.id.m_e3_0, R.id.m_e3_1, R.id.m_e3_2),
    intArrayOf(R.id.m_e4_0, R.id.m_e4_1, R.id.m_e4_2),
    intArrayOf(R.id.m_e5_0, R.id.m_e5_1, R.id.m_e5_2),
    intArrayOf(R.id.m_e6_0, R.id.m_e6_1, R.id.m_e6_2),
  )

  private suspend fun loadData(
    app: Context,
    ids: IntArray,
    fromEpoch: Long,
    toEpochInclusive: Long,
    todayEpoch: Long,
    now: Long,
    tz: Int,
  ): Triple<ProfileRecord, Map<Int, WidgetConfigRecord>, Map<Long, List<CalChip>>> {
    val graph = (app as HakuApplication).graph
    val fromUtc = fromEpoch * DAY_MS - tz * MIN_MS
    val toUtc = (toEpochInclusive + 1L) * DAY_MS - tz * MIN_MS

    val (profile, cfgs, dbItems) = graph.io {
      val p = profile.load()
      val c = ids.associateWith { widgetConfigs.get(it) }
      if (!p.onboarded) {
        Triple(p, c, Triple(emptyList(), emptyList(), emptyList()))
      } else {
        val stored = events.query(CaptureQueryInput(fromUtc, toUtc, setOf(CaptureTypes.CALENDAR)))
          .filter { it.source is CaptureSource.CalendarEntry }
        val dueTasks = tasks.all().map { it.normalized() }
          .filter { it.doneUtcMs == null && it.dueUtcMs != null }
        val offers = pendingOffers.active(now)
        Triple(p, c, Triple(stored, dueTasks, offers))
      }
    }

    if (!profile.onboarded) return Triple(profile, cfgs, emptyMap())

    val live = withContext(Dispatchers.IO) {
      CalendarReader.read(app, fromUtc, toUtc).filter { !it.canceled && !it.declined && !it.title.isNullOrBlank() }
    }

    val (storedEvents, dueTasks, offers) = dbItems
    val buckets = HashMap<Long, MutableList<CalChip>>()
    val seenPerDay = HashMap<Long, MutableSet<Pair<Long, String>>>()

    fun addChip(epoch: Long, sortKey: Long, label: String, tone: ChipTone) {
      if (epoch !in fromEpoch..toEpochInclusive) return
      val finalTone = if (epoch < todayEpoch) ChipTone.DONE else tone
      val finalLabel = if (epoch < todayEpoch) "✓ $label" else label
      buckets.getOrPut(epoch) { mutableListOf() }.add(CalChip(sortKey, finalLabel, finalTone))
    }

    storedEvents.forEach { ev ->
      val epoch = WidgetText.epochDayOf(ev.timeUtcMs, tz)
      val title = ev.appointmentTitle()
      seenPerDay.getOrPut(epoch) { mutableSetOf() }.add(ev.timeUtcMs to title)
      addChip(epoch, ev.timeUtcMs, title, ChipTone.NORMAL)
    }

    live.forEach { row ->
      val title = row.title!!.trim()
      val days = WidgetText.daysOf(row.beginUtcMs, row.endUtcMs, row.allDay, tz)
      val isMultiDayAllDay = row.allDay && days.first != days.last
      val tone = when {
        isMultiDayAllDay -> if (isGreenHoliday(title, row)) ChipTone.ALL_DAY_GREEN else ChipTone.ALL_DAY_BLUE
        row.allDay -> ChipTone.IMPORTANT
        else -> ChipTone.NORMAL
      }
      for (d in days) {
        if (d < todayEpoch || d !in fromEpoch..toEpochInclusive) continue
        if (!row.allDay && !seenPerDay.getOrPut(d) { mutableSetOf() }.add(row.beginUtcMs to title)) continue
        addChip(d, if (row.allDay) d * DAY_MS - 1 else row.beginUtcMs, title, tone)
      }
    }

    dueTasks.forEach { task ->
      val dueMs = task.dueUtcMs ?: return@forEach
      val epoch = WidgetText.epochDayOf(dueMs, tz)
      val tone = when (TaskRules.quadrantOf(task, now)) {
        TaskQuadrant.IMPORTANT_URGENT -> ChipTone.URGENT
        TaskQuadrant.IMPORTANT -> ChipTone.IMPORTANT
        TaskQuadrant.URGENT -> if (task.isDelegated) ChipTone.DELEGATED else ChipTone.URGENT
        TaskQuadrant.SOMEDAY -> ChipTone.NORMAL
      }
      addChip(epoch, dueMs, task.title, tone)
    }

    offers.forEach { offer ->
      val epoch = WidgetText.epochDayOf(offer.startUtcMs, tz)
      addChip(epoch, offer.startUtcMs, offer.title, ChipTone.OFFER)
    }

    val sorted = buckets.mapValues { (_, list) -> list.sortedBy { it.sortKey } }
    return Triple(profile, cfgs, sorted)
  }

  private fun isGreenHoliday(title: String, row: CalendarRowInput): Boolean =
    "หยุด" in title || "ปีใหม่" in title || "holiday" in title.lowercase() || (row.eventId % 2L == 1L)

  suspend fun updateWeek(app: Context, manager: AppWidgetManager, ids: IntArray, now: Long, tz: Int) {
    val cells = WidgetText.weekCells(now, tz)
    val todayEpoch = WidgetText.epochDayOf(now, tz)
    val (profile, configs, itemsByDay) = loadData(app, ids, cells.first().epochDay, cells.last().epochDay, todayEpoch, now, tz)

    ids.forEach { id ->
      val cfg = configs.getValue(id)
      val p = WidgetPalette.of(cfg)
      val hidden = !profile.onboarded || (profile.lockEnabled && !cfg.showWhenLocked)
      val views = if (hidden) {
        p.lockedViews(app, id * 10)
      } else {
        RemoteViews(app.packageName, R.layout.widget_week).apply {
          p.paintCard(this)
          cells.forEachIndexed { i, cell ->
            val (wd, n, a, b, m) = WEEK_IDS[i].toList()
            setTextViewText(wd, cell.weekday)
            p.textColor(this, wd) { it.muted }
            setTextViewText(n, cell.day.toString())
            p.chip(this, n, cell.isToday)

            val items = itemsByDay[cell.epochDay].orEmpty()
            bindChipSlot(this, p, a, items.getOrNull(0), invisibleWhenEmpty = true)
            bindChipSlot(this, p, b, items.getOrNull(1), invisibleWhenEmpty = true)

            if (items.size > WEEK_CHIPS) {
              setViewVisibility(m, View.VISIBLE)
              setTextViewText(m, "+${items.size - WEEK_CHIPS}")
              p.textColor(this, m) { it.muted }
            } else {
              setViewVisibility(m, View.GONE)
            }
          }
          setOnClickPendingIntent(R.id.widget_root, activityIntent(app, id * 10, MainActivity.intent(app, TAB_PLAN)))
        }
      }
      manager.updateAppWidget(id, views)
    }
  }

  suspend fun updateMonth(app: Context, manager: AppWidgetManager, ids: IntArray, now: Long, tz: Int) {
    val grid = WidgetText.fiveWeekGrid(now, tz)
    val todayEpoch = WidgetText.epochDayOf(now, tz)
    val (profile, configs, itemsByDay) = loadData(app, ids, grid.startEpochDay, grid.endEpochDay, todayEpoch, now, tz)

    ids.forEach { id ->
      val cfg = configs.getValue(id)
      val p = WidgetPalette.of(cfg)
      val hidden = !profile.onboarded || (profile.lockEnabled && !cfg.showWhenLocked)
      val views = if (hidden) {
        p.lockedViews(app, id * 10)
      } else {
        RemoteViews(app.packageName, R.layout.widget_month).apply {
          p.paintCard(this)
          setTextViewText(R.id.m_title, grid.rangeLabel)
          p.textColor(this, R.id.m_title) { it.text }
          p.textColor(this, R.id.m_today_label) { it.muted }

          val todayCount = itemsByDay[todayEpoch]?.size ?: 0
          setTextViewText(R.id.m_today_count, todayCount.toString())
          p.tint(this, R.id.m_today_count) { it.neutralTint }
          p.textColor(this, R.id.m_today_count) { it.neutralText }

          MONTH_HEADERS.forEach { hid -> p.textColor(this, hid) { it.muted } }

          removeAllViews(R.id.m_rows)
          grid.weeks.forEach { week ->
            addView(R.id.m_rows, buildMonthRow(app, p, week, itemsByDay))
          }

          paintLegend(this, p)
          setOnClickPendingIntent(R.id.widget_root, activityIntent(app, id * 10, MainActivity.intent(app, TAB_PLAN)))
        }
      }
      manager.updateAppWidget(id, views)
    }
  }

  private fun buildMonthRow(
    app: Context,
    p: WidgetPalette,
    week: List<com.bbpillow.haku.surface.widget.FiveWeekCell>,
    itemsByDay: Map<Long, List<CalChip>>,
  ): RemoteViews {
    val row = RemoteViews(app.packageName, R.layout.widget_month_row)
    week.forEachIndexed { col, cell ->
      row.setTextViewText(MONTH_CELL_IDS[col], cell.day.toString())
      p.chip(row, MONTH_CELL_IDS[col], cell.isToday)

      val items = itemsByDay[cell.epochDay].orEmpty()
      MONTH_CHIP_IDS[col].forEachIndexed { slot, viewId ->
        bindChipSlot(row, p, viewId, items.getOrNull(slot), invisibleWhenEmpty = false)
      }
      val overflowId = MONTH_OVERFLOW_IDS[col]
      if (items.size > MONTH_CHIPS) {
        row.setViewVisibility(overflowId, View.VISIBLE)
        row.setTextViewText(overflowId, "+${items.size - MONTH_CHIPS}")
        p.textColor(row, overflowId) { it.muted }
      } else {
        row.setViewVisibility(overflowId, View.GONE)
      }
    }
    return row
  }

  private fun bindChipSlot(
    views: RemoteViews,
    p: WidgetPalette,
    viewId: Int,
    chip: CalChip?,
    invisibleWhenEmpty: Boolean,
  ) {
    if (chip == null) {
      views.setViewVisibility(viewId, if (invisibleWhenEmpty) View.INVISIBLE else View.GONE)
      return
    }
    views.setViewVisibility(viewId, View.VISIBLE)
    views.setInt(viewId, "setBackgroundResource", p.chipBgRes(chip.tone))
    views.setTextViewText(viewId, chip.label)
    p.textColor(views, viewId, p.chipTextColor(chip.tone))
  }

  private fun paintLegend(views: RemoteViews, p: WidgetPalette) {
    p.tint(views, R.id.m_leg_red) { it.redAccent }
    p.tint(views, R.id.m_leg_blue) { it.blueAccent }
    p.tint(views, R.id.m_leg_amber) { it.amberAccent }
    p.tint(views, R.id.m_leg_neutral) { it.neutralAccent }
    p.tint(views, R.id.m_leg_offer) { it.purpleAccent }
    intArrayOf(R.id.m_leg_t0, R.id.m_leg_t1, R.id.m_leg_t2, R.id.m_leg_t3, R.id.m_leg_t4).forEach {
      p.textColor(views, it) { c -> c.muted }
    }
  }
}
