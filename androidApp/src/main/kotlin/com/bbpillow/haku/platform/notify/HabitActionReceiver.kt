package com.bbpillow.haku.platform.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.goal.HitSource
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.safeIo
import kotlinx.coroutines.launch

/**
 * Handles "ทำแล้ว", "เบาแล้ว" ([HabitDay.markDone]), and "พัก" ([HabitDay.rest])
 * on [HabitNotifier] notifications. Non-exported in AndroidManifest.xml.
 */
class HabitActionReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val action = intent.action
    if (action != HabitNotifier.ACTION_DONE &&
      action != HabitNotifier.ACTION_LIGHT &&
      action != HabitNotifier.ACTION_REST
    ) return
    val minimumId = intent.getStringExtra(HabitNotifier.EXTRA_MINIMUM_ID) ?: return
    val app = context.applicationContext
    val pending = goAsync()
    val graph = (app as HakuApplication).graph
    val day = intent.getStringExtra(HabitNotifier.EXTRA_DAY) ?: graph.today(System.currentTimeMillis())
    graph.scope.launch {
      try {
        val saved = graph.safeIo {
          when (action) {
            HabitNotifier.ACTION_DONE -> HabitDay.markDone(goals, minimumId, day, light = false, HitSource.USER)
            HabitNotifier.ACTION_LIGHT -> HabitDay.markDone(goals, minimumId, day, light = true, HitSource.USER)
            HabitNotifier.ACTION_REST -> HabitDay.rest(goals, minimumId, day)
          }
        }
        // Keep the notification on failure so the user can retry.
        if (saved != null) {
          HabitNotifier.cancel(app, minimumId)
          HakuWidget.refresh(app)
          HabitReminderWorker.runNow(app)
        }
      } finally {
        pending.finish()
      }
    }
  }

  companion object {
    fun doneIntent(context: Context, minimumId: String, day: String): PendingIntent =
      actionIntent(context, HabitNotifier.ACTION_DONE, minimumId, day)

    fun lightIntent(context: Context, minimumId: String, day: String): PendingIntent =
      actionIntent(context, HabitNotifier.ACTION_LIGHT, minimumId, day)

    fun restIntent(context: Context, minimumId: String, day: String): PendingIntent =
      actionIntent(context, HabitNotifier.ACTION_REST, minimumId, day)

    private fun actionIntent(
      context: Context,
      action: String,
      minimumId: String,
      day: String,
    ): PendingIntent {
      val intent = Intent(context, HabitActionReceiver::class.java)
        .setAction(action)
        .setData(Uri.fromParts("haku-habit", "$action/$minimumId/$day", null))
        .putExtra(HabitNotifier.EXTRA_MINIMUM_ID, minimumId)
        .putExtra(HabitNotifier.EXTRA_DAY, day)
      return PendingIntent.getBroadcast(
        context,
        "$action:$minimumId:$day".hashCode(),
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    }
  }
}
