package com.bbpillow.haku.platform.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.TAB_PLAN
import com.bbpillow.haku.thinking.prep.HabitNudgeOutput

/** Posts P5.15 small-habit reminders on silent channel "สร้างนิสัยที่ดี" (private on the lock screen). */
object HabitNotifier {
  const val CHANNEL_ID = "small-habits"
  private const val CHANNEL_NAME = "สร้างนิสัยที่ดี"
  private const val PUBLIC_TEXT = "Haku มีเรื่องนิสัยเตือนคุณ"
  private const val NOTIFICATION_ID = 7600

  const val ACTION_DONE = "com.bbpillow.haku.action.HABIT_DONE"
  const val ACTION_LIGHT = "com.bbpillow.haku.action.HABIT_LIGHT"
  const val ACTION_REST = "com.bbpillow.haku.action.HABIT_REST"
  const val EXTRA_MINIMUM_ID = "minimum_id"
  const val EXTRA_DAY = "day"

  fun canPost(context: Context): Boolean {
    ensureChannel(context)
    return NotifyAccess.canPost(context, CHANNEL_ID)
  }

  fun cancel(context: Context, minimumId: String) {
    NotificationManagerCompat.from(context).cancel(minimumId, NOTIFICATION_ID)
  }

  @SuppressLint("MissingPermission") // checked by canPost
  fun post(context: Context, nudge: HabitNudgeOutput, day: String): Boolean {
    if (!canPost(context)) return false
    val openIntent = MainActivity.intent(context, TAB_PLAN)
      .setData(Uri.fromParts("haku-habit-open", nudge.minimumId, null))
    val open = PendingIntent.getActivity(
      context,
      nudge.minimumId.hashCode(),
      openIntent,
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(PUBLIC_TEXT)
      .build()
    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(nudge.title)
      .setContentText(nudge.text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(nudge.text))
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .setAutoCancel(true)
    // Folded, Android shows the bar in place of the text, so the count also goes in the header.
    nudge.bar?.let { (filled, goal) -> builder.setProgress(goal, filled, false).setSubText("$filled/$goal วัน") }
    if (nudge.showActions) {
      if (nudge.canLight && nudge.lightFirst) {
        builder.addAction(0, "เบาแล้ว", HabitActionReceiver.lightIntent(context, nudge.minimumId, day))
        builder.addAction(0, "ทำแล้ว", HabitActionReceiver.doneIntent(context, nudge.minimumId, day))
      } else {
        builder.addAction(0, "ทำแล้ว", HabitActionReceiver.doneIntent(context, nudge.minimumId, day))
        if (nudge.canLight) {
          builder.addAction(0, "เบาแล้ว", HabitActionReceiver.lightIntent(context, nudge.minimumId, day))
        }
      }
      if (nudge.canRest) builder.addAction(0, "พัก", HabitActionReceiver.restIntent(context, nudge.minimumId, day))
    }
    NotificationManagerCompat.from(context).notify(nudge.minimumId, NOTIFICATION_ID, builder.build())
    return true
  }

  private fun ensureChannel(context: Context) {
    val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
      lockscreenVisibility = Notification.VISIBILITY_PRIVATE
      setSound(null, null)
    }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
  }
}
