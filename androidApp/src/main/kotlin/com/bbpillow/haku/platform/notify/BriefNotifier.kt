package com.bbpillow.haku.platform.notify

import com.bbpillow.haku.TAB_TODAY
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.settings.BriefKind
import com.bbpillow.haku.surface.settings.BriefNoticeOutput
import com.bbpillow.haku.surface.settings.DailyBrief

/** P5.2 posts the daily brief on channel "สรุปประจำวัน". Text is built in core and never leaves the device. */
object BriefNotifier {
  private const val CHANNEL_ID = "daily-brief"
  private const val CHANNEL_NAME = "สรุปประจำวัน"

  internal fun notificationId(kind: BriefKind): Int = when (kind) {
    BriefKind.MORNING -> MORNING_NOTIFICATION_ID
    BriefKind.EVENING -> EVENING_NOTIFICATION_ID
    BriefKind.AFTERNOON -> AFTERNOON_NOTIFICATION_ID
  }

  internal fun publicText(kind: BriefKind): String =
    if (kind == BriefKind.AFTERNOON) DailyBrief.AFTERNOON_PUBLIC_TEXT else DailyBrief.PUBLIC_TEXT

  fun canPost(context: Context): Boolean {
    ensureChannel(context)
    return NotifyAccess.canPost(context, CHANNEL_ID)
  }

  fun cancelAll(context: Context) {
    val nm = NotificationManagerCompat.from(context)
    BriefKind.entries.forEach { nm.cancel(notificationId(it)) }
  }

  @SuppressLint("MissingPermission") // checked by canPost
  fun post(context: Context, kind: BriefKind, notice: BriefNoticeOutput): Boolean {
    if (!canPost(context)) return false
    val id = notificationId(kind)
    // the D11 lock applies as on any start
    val open = PendingIntent.getActivity(
      context,
      id, // not a bare ordinal: the widget's own tap uses 0
      MainActivity.intent(context, TAB_TODAY),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(publicText(kind))
      .build()
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(notice.title)
      .setContentText(notice.text.lineSequence().first())
      .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text))
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .setDeleteIntent(BriefDismissReceiver.pendingIntent(context, kind, id))
      .setAutoCancel(true)
      .addAction(noteReply(context, id))
      .build()
    NotificationManagerCompat.from(context).notify(id, notification)
    return true
  }

  /** Posts the afternoon prep brief that opens Chat directly to [ChatHistoryStore.PROACTIVE_PREP_SESSION_ID] after unlock. */
  @SuppressLint("MissingPermission") // checked by canPost
  fun postAfternoon(
    context: Context,
    title: String,
    body: String,
  ): Boolean {
    if (!canPost(context)) return false
    val id = notificationId(BriefKind.AFTERNOON)
    val open = PendingIntent.getActivity(
      context,
      id,
      MainActivity.chatIntent(context, ChatHistoryStore.PROACTIVE_PREP_SESSION_ID),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(publicText(BriefKind.AFTERNOON))
      .build()
    val preview = body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(title)
      .setContentText(preview)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .setDeleteIntent(BriefDismissReceiver.pendingIntent(context, BriefKind.AFTERNOON, id))
      .setAutoCancel(true)
      .build()
    NotificationManagerCompat.from(context).notify(id, notification)
    return true
  }

  /** P3.5 inline "จดเพิ่ม": the reply is saved as today's user note (NoteReplyReceiver). Hidden on the lock screen with the rest. */
  private fun noteReply(context: Context, notificationId: Int) =
    NotificationCompat.Action.Builder(R.drawable.ic_stat_haku, "จดเพิ่ม", NoteReplyReceiver.pendingIntent(context, notificationId))
      .addRemoteInput(RemoteInput.Builder(NoteReplyReceiver.KEY_TEXT).setLabel("เล่าเพิ่มสั้น ๆ").build())
      .setAllowGeneratedReplies(false) // no smart replies: the note must be the user's own words
      .build()

  private fun ensureChannel(context: Context) {
    val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
      lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
    }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel) // no-op once it exists
  }

  private const val MORNING_NOTIFICATION_ID = 7300
  private const val EVENING_NOTIFICATION_ID = 7301
  private const val AFTERNOON_NOTIFICATION_ID = 7302
}
