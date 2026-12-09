package com.bbpillow.haku.platform.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.TAB_FOLLOW
import com.bbpillow.haku.TAB_PLAN
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.widget.TaskWidgetChoice
import com.bbpillow.haku.surface.widget.WidgetConfigRecord
import com.bbpillow.haku.surface.widget.WidgetText
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.task.normalized

/** Renders the 2x2 task widget (one chosen quadrant or all-quadrants overview). */
internal object TasksWidgetRenderer {
  private const val MIN_MS = 60_000L

  private data class QuadrantStyle(
    val iconRes: Int,
    val accent: (WidgetPalette.Colors) -> Int,
    val titleColor: (WidgetPalette.Colors) -> Int,
    val pillTint: (WidgetPalette.Colors) -> Int,
  )

  private fun styleOf(q: TaskQuadrant): QuadrantStyle = when (q) {
    TaskQuadrant.IMPORTANT_URGENT -> QuadrantStyle(R.drawable.widget_ic_flame, { it.redAccent }, { it.redText }, { it.redTint })
    TaskQuadrant.IMPORTANT -> QuadrantStyle(R.drawable.widget_ic_calendar, { it.blueAccent }, { it.blueText }, { it.blueTint })
    TaskQuadrant.URGENT -> QuadrantStyle(R.drawable.widget_ic_people, { it.amberAccent }, { it.amberText }, { it.amberTint })
    TaskQuadrant.SOMEDAY -> QuadrantStyle(R.drawable.widget_ic_list, { it.neutralAccent }, { it.neutralText }, { it.neutralTint })
  }

  private val OPEN_ORDER = Comparator<TaskRecord> { a, b ->
    val ad = a.dueUtcMs
    val bd = b.dueUtcMs
    when {
      ad == null && bd == null -> a.createdUtcMs.compareTo(b.createdUtcMs)
      ad == null -> 1
      bd == null -> -1
      ad != bd -> ad.compareTo(bd)
      else -> a.createdUtcMs.compareTo(b.createdUtcMs)
    }
  }

  private val ROW_IDS = intArrayOf(R.id.tk_row0, R.id.tk_row1, R.id.tk_row2, R.id.tk_row3)
  private val TICK_IDS = intArrayOf(R.id.tk_tick0, R.id.tk_tick1, R.id.tk_tick2, R.id.tk_tick3)
  private val AVATAR_IDS = intArrayOf(R.id.tk_avatar0, R.id.tk_avatar1, R.id.tk_avatar2, R.id.tk_avatar3)
  private val NAME_IDS = intArrayOf(R.id.tk_name0, R.id.tk_name1, R.id.tk_name2, R.id.tk_name3)
  private val DUE_IDS = intArrayOf(R.id.tk_due0, R.id.tk_due1, R.id.tk_due2, R.id.tk_due3)
  private val BADGE_IDS = intArrayOf(R.id.tk_badge0, R.id.tk_badge1, R.id.tk_badge2, R.id.tk_badge3)

  suspend fun update(app: Context, manager: AppWidgetManager, ids: IntArray, now: Long, tz: Int) {
    val graph = (app as HakuApplication).graph
    val data = graph.io {
      val profile = profile.load()
      val open = if (!profile.onboarded) {
        emptyList()
      } else {
        tasks.all().map { it.normalized() }.filter { it.doneUtcMs == null }.sortedWith(OPEN_ORDER)
      }
      val offer = if (!profile.onboarded) null else pendingOffers.active(now).firstOrNull()
      val cfgs = ids.associateWith { widgetConfigs.get(it) }
      Triple(profile, open to offer, cfgs)
    }
    val profile = data.first
    val (openTasks, activeOffer) = data.second
    val configs = data.third

    ids.forEach { id ->
      val cfg = configs.getValue(id)
      val p = WidgetPalette.of(cfg)
      val hidden = !profile.onboarded || (profile.lockEnabled && !cfg.showWhenLocked)
      val views = if (hidden) {
        p.lockedViews(app, id * 10)
      } else {
        render(app, p, id, cfg, openTasks, activeOffer, now, tz)
      }
      manager.updateAppWidget(id, views)
    }
  }

  private fun render(
    app: Context,
    p: WidgetPalette,
    widgetId: Int,
    cfg: WidgetConfigRecord,
    openTasks: List<TaskRecord>,
    activeOffer: PendingOfferRecord?,
    now: Long,
    tz: Int,
  ): RemoteViews {
    val views = RemoteViews(app.packageName, R.layout.widget_tasks)
    p.paintCard(views)
    ROW_IDS.forEach { views.setViewVisibility(it, View.GONE) }
    views.setViewVisibility(R.id.tk_offer, View.GONE)
    views.setViewVisibility(R.id.tk_footer, View.GONE)

    var targetTab = TAB_PLAN
    when (val choice = WidgetText.taskChoice(cfg.fields)) {
      is TaskWidgetChoice.All -> bindAll(views, p, openTasks, now)
      is TaskWidgetChoice.One -> {
        if (choice.quadrant == TaskQuadrant.URGENT) {
          val delegated = openTasks.filter { it.isDelegated }
            .sortedWith(compareBy<TaskRecord>({ it.status != TaskStatus.WAITING_REPLY }, { it.dueUtcMs ?: Long.MAX_VALUE }, { it.createdUtcMs }))
          if (delegated.isNotEmpty()) {
            targetTab = TAB_FOLLOW
            bindDelegated(app, views, p, widgetId, delegated, now)
          } else {
            val list = openTasks.filter { TaskRules.quadrantOf(it, now) == TaskQuadrant.URGENT }
            bindQuadrantTasks(app, views, p, widgetId, TaskQuadrant.URGENT, list, null, now, tz)
          }
        } else {
          val list = openTasks.filter { TaskRules.quadrantOf(it, now) == choice.quadrant }
          val offer = if (choice.quadrant == TaskQuadrant.IMPORTANT) activeOffer else null
          bindQuadrantTasks(app, views, p, widgetId, choice.quadrant, list, offer, now, tz)
        }
      }
    }

    views.setOnClickPendingIntent(
      R.id.widget_root,
      activityIntent(app, widgetId * 10, MainActivity.intent(app, targetTab)),
    )
    return views
  }

  private fun bindAll(views: RemoteViews, p: WidgetPalette, openTasks: List<TaskRecord>, now: Long) {
    views.setImageViewResource(R.id.tk_icon, R.drawable.widget_ic_list)
    p.iconTint(views, R.id.tk_icon) { it.text }
    views.setTextViewText(R.id.tk_title, "งานสี่ช่อง")
    p.textColor(views, R.id.tk_title) { it.text }
    views.setTextViewText(R.id.tk_count, openTasks.size.toString())
    p.tint(views, R.id.tk_count) { it.neutralTint }
    p.textColor(views, R.id.tk_count) { it.neutralText }

    val byBox = openTasks.groupBy { TaskRules.quadrantOf(it, now) }
    val delegatedCount = openTasks.count { it.isDelegated }

    TaskQuadrant.entries.forEachIndexed { i, q ->
      val style = styleOf(q)
      val count = if (q == TaskQuadrant.URGENT && delegatedCount > 0) delegatedCount else byBox[q]?.size ?: 0
      views.setViewVisibility(ROW_IDS[i], View.VISIBLE)
      views.setViewVisibility(TICK_IDS[i], View.GONE)
      views.setViewVisibility(AVATAR_IDS[i], View.GONE)
      views.setViewVisibility(DUE_IDS[i], View.GONE)
      views.setViewVisibility(BADGE_IDS[i], View.VISIBLE)

      views.setTextViewText(NAME_IDS[i], WidgetText.quadrantDesignLabel(q))
      p.textColor(views, NAME_IDS[i], style.titleColor)

      views.setTextViewText(BADGE_IDS[i], count.toString())
      p.tint(views, BADGE_IDS[i], style.pillTint)
      p.textColor(views, BADGE_IDS[i], style.titleColor)
    }
  }

  private fun bindDelegated(
    app: Context,
    views: RemoteViews,
    p: WidgetPalette,
    widgetId: Int,
    delegated: List<TaskRecord>,
    now: Long,
  ) {
    val style = styleOf(TaskQuadrant.URGENT)
    bindHeader(views, p, style, WidgetText.quadrantDesignLabel(TaskQuadrant.URGENT), delegated.size)

    delegated.take(2).forEachIndexed { i, task ->
      val assignee = task.assigneeName?.trim()?.takeIf { it.isNotEmpty() } ?: "ผู้รับ"
      views.setViewVisibility(ROW_IDS[i], View.VISIBLE)
      views.setViewVisibility(TICK_IDS[i], View.GONE)
      views.setViewVisibility(BADGE_IDS[i], View.GONE)
      views.setViewVisibility(AVATAR_IDS[i], View.VISIBLE)
      views.setViewVisibility(DUE_IDS[i], View.VISIBLE)

      views.setTextViewText(AVATAR_IDS[i], WidgetText.thaiInitial(assignee))
      p.tint(views, AVATAR_IDS[i]) { it.avatarBg }
      p.textColor(views, AVATAR_IDS[i]) { it.text }

      views.setTextViewText(NAME_IDS[i], "$assignee · ${task.title}")
      p.textColor(views, NAME_IDS[i]) { it.text }

      views.setTextViewText(DUE_IDS[i], WidgetText.waitingTimeText(task.sentUtcMs ?: task.createdUtcMs, now))
      p.textColor(views, DUE_IDS[i]) { it.amberText }

      views.setOnClickPendingIntent(
        ROW_IDS[i],
        activityIntent(app, widgetId * 10 + 1 + i, MainActivity.taskIntent(app, TAB_FOLLOW, task.id)),
      )
    }

    views.setViewVisibility(R.id.tk_footer, View.VISIBLE)
    views.setTextViewText(R.id.tk_footer, "Haku ตามให้อัตโนมัติ")
    p.textColor(views, R.id.tk_footer) { it.muted }
  }

  private fun bindQuadrantTasks(
    app: Context,
    views: RemoteViews,
    p: WidgetPalette,
    widgetId: Int,
    q: TaskQuadrant,
    list: List<TaskRecord>,
    offer: PendingOfferRecord?,
    now: Long,
    tz: Int,
  ) {
    val style = styleOf(q)
    bindHeader(views, p, style, WidgetText.quadrantDesignLabel(q), list.size)

    if (list.isEmpty() && offer == null) {
      views.setViewVisibility(ROW_IDS[0], View.VISIBLE)
      views.setViewVisibility(TICK_IDS[0], View.GONE)
      views.setViewVisibility(AVATAR_IDS[0], View.GONE)
      views.setViewVisibility(DUE_IDS[0], View.GONE)
      views.setViewVisibility(BADGE_IDS[0], View.GONE)
      views.setTextViewText(NAME_IDS[0], "ไม่มีงานค้าง")
      p.textColor(views, NAME_IDS[0]) { it.muted }
      return
    }

    val maxRows = if (offer != null) 2 else 3
    list.take(maxRows).forEachIndexed { i, task ->
      views.setViewVisibility(ROW_IDS[i], View.VISIBLE)
      views.setViewVisibility(TICK_IDS[i], View.VISIBLE)
      views.setViewVisibility(AVATAR_IDS[i], View.GONE)
      views.setViewVisibility(BADGE_IDS[i], View.GONE)

      p.iconTint(views, TICK_IDS[i], style.accent)
      views.setContentDescription(TICK_IDS[i], "ทำเสร็จ ${task.title}")
      val toggle = Intent(app, WidgetActionReceiver::class.java)
        .setAction(WidgetActionReceiver.ACTION_TOGGLE)
        .putExtra(WidgetActionReceiver.EXTRA_TASK_ID, task.id)
      views.setOnClickPendingIntent(
        TICK_IDS[i],
        PendingIntent.getBroadcast(app, task.id.hashCode(), toggle, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
      )

      views.setTextViewText(NAME_IDS[i], task.title)
      p.textColor(views, NAME_IDS[i]) { it.text }
      views.setOnClickPendingIntent(
        NAME_IDS[i],
        activityIntent(app, widgetId * 10 + 1 + i, MainActivity.taskIntent(app, TAB_PLAN, task.id)),
      )

      val due = WidgetText.taskDueDisplay(task.dueUtcMs, task.hasDueTime, now, tz)
      if (due.text == null) {
        views.setViewVisibility(DUE_IDS[i], View.GONE)
      } else {
        views.setViewVisibility(DUE_IDS[i], View.VISIBLE)
        views.setTextViewText(DUE_IDS[i], due.text)
        p.textColor(views, DUE_IDS[i]) { if (due.isOverdue) it.redText else it.muted }
      }
    }

    if (offer != null) {
      val localDay = MemoryFormat.dayOf(offer.startUtcMs + tz * MIN_MS)
      val hhmm = MemoryFormat.formatUtc(offer.startUtcMs + tz * MIN_MS).substring(11, 16)
      val wd = ThaiDateFormat.shortWeekday(localDay)
      views.setViewVisibility(R.id.tk_offer, View.VISIBLE)
      views.setInt(R.id.tk_offer, "setBackgroundResource", p.offerBoxRes())
      views.setTextViewText(R.id.tk_offer, "Haku เสนอ $wd $hhmm ${offer.title}")
      p.textColor(views, R.id.tk_offer) { it.purpleText }
    }

    val shown = minOf(list.size, maxRows)
    val overflow = list.size - shown
    if (overflow > 0) {
      views.setViewVisibility(R.id.tk_footer, View.VISIBLE)
      views.setTextViewText(R.id.tk_footer, "+$overflow รายการ")
      p.textColor(views, R.id.tk_footer) { it.muted }
    }
  }

  private fun bindHeader(
    views: RemoteViews,
    p: WidgetPalette,
    style: QuadrantStyle,
    title: String,
    count: Int,
  ) {
    views.setImageViewResource(R.id.tk_icon, style.iconRes)
    p.iconTint(views, R.id.tk_icon, style.accent)
    views.setTextViewText(R.id.tk_title, title)
    p.textColor(views, R.id.tk_title, style.titleColor)
    views.setTextViewText(R.id.tk_count, count.toString())
    p.tint(views, R.id.tk_count, style.pillTint)
    p.textColor(views, R.id.tk_count, style.titleColor)
  }
}
