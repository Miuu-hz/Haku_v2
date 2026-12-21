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
 * Handles "ทำแล้ว" (marks hit via [HabitDay.toggle] for that day) and "ไว้พรุ่งนี้" (dismiss, no hit)
 * on [HabitNotifier] notifications. Non-exported in AndroidManifest.xml.
 */
class HabitActionReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val minimumId = intent.getStringExtra(HabitNotifier.EXTRA_MINIMUM_ID) ?: return
    val app = context.applicationContext
    when (intent.action) {
      HabitNotifier.ACTION_DISMISS -> HabitNotifier.cancel(app, minimumId)
      HabitNotifier.ACTION_DONE -> {
        val pending = goAsync()
        val graph = (app as HakuApplication).graph
        val day = intent.getStringExtra(HabitNotifier.EXTRA_DAY) ?: graph.today(System.currentTimeMillis())
        graph.scope.launch {
          try {
            graph.safeIo {
              if (goals.hits(minimumId).none { it.day == day }) {
                HabitDay.toggle(goals, minimumId, day, HitSource.USER)
              }
            }
            HabitNotifier.cancel(app, minimumId)
            HakuWidget.refresh(app)
            HabitReminderWorker.sync(app)
          } finally {
            pending.finish()
          }
        }
      }
    }
  }

  companion object {
    fun doneIntent(context: Context, minimumId: String, day: String): PendingIntent {
      val intent = Intent(context, HabitActionReceiver::class.java)
        .setAction(HabitNotifier.ACTION_DONE)
        .setData(Uri.fromParts("haku-habit", "${HabitNotifier.ACTION_DONE}/$minimumId/$day", null))
        .putExtra(HabitNotifier.EXTRA_MINIMUM_ID, minimumId)
        .putExtra(HabitNotifier.EXTRA_DAY, day)
      return PendingIntent.getBroadcast(
        context,
        "${HabitNotifier.ACTION_DONE}:$minimumId:$day".hashCode(),
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    }

    fun dismissIntent(context: Context, minimumId: String): PendingIntent {
      val intent = Intent(context, HabitActionReceiver::class.java)
        .setAction(HabitNotifier.ACTION_DISMISS)
        .setData(Uri.fromParts("haku-habit", "${HabitNotifier.ACTION_DISMISS}/$minimumId", null))
        .putExtra(HabitNotifier.EXTRA_MINIMUM_ID, minimumId)
      return PendingIntent.getBroadcast(
        context,
        "${HabitNotifier.ACTION_DISMISS}:$minimumId".hashCode(),
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    }
  }
}
