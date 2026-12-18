package com.bbpillow.haku.platform.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import java.util.Collections

/**
 * Private wake-up notification for "Claude asks the owner". Carries no question text and no action buttons;
 * a tap opens the A2A screen where the question sheet shows. Auto-dismisses after the 5 minute question timeout.
 */
object A2aQuestionNotifier {
  const val CHANNEL_ID = "a2a_question"
  private const val CHANNEL_NAME = "Claude ถามบนมือถือ"
  private const val TITLE = "Claude ถามคุณ"
  private const val BODY = "แตะเพื่อดูคำถามและตอบ"
  private const val NOTIFICATION_ID = 7961
  private const val TAG = "HakuA2aNotify"
  private const val TIMEOUT_MS = 300_000L

  private val activeQuestionIds: MutableSet<String> = Collections.synchronizedSet(HashSet())

  @SuppressLint("MissingPermission") // checked in canPost
  fun show(context: Context, taskId: String, questionId: String): Boolean {
    if (!canPost(context)) {
      Log.w(TAG, "question notification not shown: notifications not permitted or channel muted")
      return false
    }
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(TITLE)
      .build()
    val openIntent = MainActivity.a2aOpenIntent(context).apply {
      data = Uri.fromParts("haku-a2a-question", questionId, taskId)
    }
    val openPendingIntent = PendingIntent.getActivity(
      context,
      questionId.hashCode(),
      openIntent,
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(TITLE)
      .setContentText(BODY)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(openPendingIntent)
      .setAutoCancel(true)
      .setTimeoutAfter(TIMEOUT_MS)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_MESSAGE)
      .build()
    activeQuestionIds.add(questionId)
    NotificationManagerCompat.from(context).notify(questionId, NOTIFICATION_ID, notification)
    return true
  }

  fun cancel(context: Context, questionId: String) {
    if (questionId.isBlank()) return
    activeQuestionIds.remove(questionId)
    NotificationManagerCompat.from(context).cancel(questionId, NOTIFICATION_ID)
  }

  fun cancelAll(context: Context) {
    val nmCompat = NotificationManagerCompat.from(context)
    val snapshot = synchronized(activeQuestionIds) {
      activeQuestionIds.toList().also { activeQuestionIds.clear() }
    }
    for (id in snapshot) nmCompat.cancel(id, NOTIFICATION_ID)
    val nm = context.getSystemService(NotificationManager::class.java)
    runCatching {
      nm?.activeNotifications
        ?.filter { it.id == NOTIFICATION_ID || it.notification.channelId == CHANNEL_ID }
        ?.forEach { active -> nmCompat.cancel(active.tag, active.id) }
    }
  }

  private fun canPost(context: Context): Boolean {
    val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
      lockscreenVisibility = Notification.VISIBILITY_PRIVATE
    }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    return NotifyAccess.canPost(context, CHANNEL_ID)
  }
}
