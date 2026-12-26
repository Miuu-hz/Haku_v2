package com.bbpillow.haku.platform.notify

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R

/** "Your PC task ended": a tap opens the chat that asked. Never carries the task or its result. */
object PcTaskNotifier {
  private const val CHANNEL_ID = "pc_task_done"
  private const val CHANNEL_NAME = "งานบนคอมเสร็จ"
  private const val NOTIFICATION_ID = 7962

  @SuppressLint("MissingPermission") // checked just above
  fun show(context: Context, sessionId: Long, topicId: Long, title: String = "งานบนคอมจบแล้ว") {
    context.getSystemService(NotificationManager::class.java)
      .createNotificationChannel(NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT))
    if (!NotifyAccess.canPost(context, CHANNEL_ID)) return
    val tag = "$sessionId:$topicId" // one per topic: a newer one replaces it
    val open = PendingIntent.getActivity(
      context,
      NOTIFICATION_ID,
      MainActivity.chatIntent(context, sessionId, topicId).apply { data = Uri.fromParts("haku-pc-task", tag, null) }, // one intent per topic
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(title)
      .setContentText("แตะเพื่อดูผลในแชท")
      .setContentIntent(open)
      .setAutoCancel(true)
      .build()
    NotificationManagerCompat.from(context).notify(tag, NOTIFICATION_ID, notification)
  }

  fun cancel(context: Context, sessionId: Long, topicId: Long) =
    NotificationManagerCompat.from(context).cancel("$sessionId:$topicId", NOTIFICATION_ID)

  /** Every topic of one chat, or with no [sessionId] every one. */
  fun cancelAll(context: Context, sessionId: Long? = null) {
    val nm = NotificationManagerCompat.from(context)
    nm.activeNotifications
      .filter { it.id == NOTIFICATION_ID && (sessionId == null || it.tag?.startsWith("$sessionId:") == true) }
      .forEach { nm.cancel(it.tag, it.id) }
  }
}
