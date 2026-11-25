package com.bbpillow.haku.platform.notify

import com.bbpillow.haku.TAB_FOLLOW
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.thinking.intent.IntentFireOutput

/** P5.3 posts a fired intention on channel "เตือนตามเงื่อนไข" (as [BriefNotifier]: private on the lock screen). */
object IntentNotifier {
  private const val CHANNEL_ID = "intent-reminders"
  private const val CHANNEL_NAME = "เตือนตามเงื่อนไข"
  private const val PUBLIC_TEXT = "Haku มีเรื่องเตือนตามที่คุณตั้งไว้"
  private const val NOTIFICATION_ID = 7400

  /** Asked before an intention is checked: one that cannot be shown must not use up its turns. */
  fun canPost(context: Context): Boolean = NotifyAccess.canPost(context, CHANNEL_ID)

  @SuppressLint("MissingPermission") // callers ask canPost first
  fun post(context: Context, fired: IntentFireOutput) {
    val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
      lockscreenVisibility = Notification.VISIBILITY_PRIVATE
    }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel) // no-op once it exists
    val open = PendingIntent.getActivity(
      context,
      NOTIFICATION_ID,
      MainActivity.intent(context, TAB_FOLLOW),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID).setSmallIcon(R.drawable.ic_stat_haku).setContentTitle(PUBLIC_TEXT).build()
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(fired.title)
      .setContentText(fired.text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(fired.text))
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .setAutoCancel(true)
      .build()
    NotificationManagerCompat.from(context).notify(fired.intentionId, NOTIFICATION_ID, notification) // the tag keeps reminders and offers apart
  }
}
