package com.bbpillow.haku.platform.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.network.external.ExternalConsentPromptOutput

/**
 * X1b: heads-up "AI ภายนอกขอเข้าถึงข้อมูล" with [อนุญาตครั้งเดียว] [อนุญาต 1 ชม.] [ไม่อนุญาต]; an AI chat's read request
 * offers [อนุญาต 1 ชม.] [อนุญาตวันนี้] [ไม่อนุญาต] instead.
 * Private on the lock screen (the public version has no content). The buttons carry only the request id; no query text is logged.
 */
class ExternalConsentNotifier(private val context: Context) {
  /** Silently does nothing when notifications are not allowed; the request stays pending. */
  @SuppressLint("MissingPermission") // checked in canPost
  fun show(prompt: ExternalConsentPromptOutput) {
    if (!canPost(context)) {
      Log.w("ExternalConsent", "consent notification not shown: notifications not permitted or channel muted")
      return
    }
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(lockScreenTitle(prompt))
      .setContentText(prompt.publicBody)
      .build()
    val open = PendingIntent.getActivity(
      context,
      NOTIFICATION_BASE_ID,
      MainActivity.pcConnectIntent(context),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(prompt.title)
      .setContentText(prompt.body.lineSequence().first())
      .setStyle(NotificationCompat.BigTextStyle().bigText(prompt.body))
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .setAutoCancel(true)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
      // own group: otherwise the system bundles it under the "connected" notice and the buttons need a second tap
      .setGroup("consent:${prompt.requestId}")
      .apply {
        for ((title, action) in allowActions(prompt)) {
          addAction(allowAction(title, action, prompt))
        }
      }
      .addAction(0, "ไม่อนุญาต", actionIntent(ACTION_DENY, prompt.requestId))
      .build()
    NotificationManagerCompat.from(context).notify(prompt.requestId, NOTIFICATION_ID, notification)
  }

  /** An ALLOW button. For the cloud AI chat the phone must be unlocked first, so a lock-screen tap cannot share data. */
  private fun allowAction(title: String, action: String, prompt: ExternalConsentPromptOutput): NotificationCompat.Action =
    NotificationCompat.Action.Builder(0, title, actionIntent(action, prompt.requestId))
      .setAuthenticationRequired(prompt.cloud)
      .build()

  /** Generic lock-screen-safe notice for new proposed notes; zero note content. */
  @SuppressLint("MissingPermission") // checked in canPost
  fun showProposalNotice(fromAiChat: Boolean = false) {
    val source = if (fromAiChat) PROPOSAL_SOURCE_AI_CHAT else PROPOSAL_SOURCE_DESKTOP
    val tag = if (fromAiChat) PROPOSAL_TAG_AI_CHAT else PROPOSAL_TAG
    if (!canPost(context)) {
      Log.w("ExternalConsent", "proposal notification not shown: notifications not permitted or channel muted")
      return
    }
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(source)
      .setContentText("มีข้อเสนอใหม่จาก $source รอคุณกดรับ")
      .build()
    val open = PendingIntent.getActivity(
      context,
      PROPOSAL_NOTIFICATION_ID,
      MainActivity.pcConnectIntent(context),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(source)
      .setContentText("มีข้อเสนอใหม่จาก $source รอคุณกดรับ")
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .setAutoCancel(true)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
      .setGroup(tag)
      .build()
    NotificationManagerCompat.from(context).notify(tag, PROPOSAL_NOTIFICATION_ID, notification)
  }

  /** Explicit to our own non-exported receiver; the data URI and request code keep one PendingIntent per (request, button). */
  private fun actionIntent(action: String, requestId: String): PendingIntent = PendingIntent.getBroadcast(
    context,
    (requestId + action).hashCode(),
    Intent(context, ExternalConsentReceiver::class.java)
      .setAction(action)
      .setData(Uri.fromParts("haku-external", requestId, action))
      .putExtra(EXTRA_REQUEST_ID, requestId),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
  )

  companion object {
    private const val CHANNEL_ID = "external_access"
    private const val CHANNEL_NAME = "คำขอเข้าถึงจาก AI ภายนอก"
    private const val NOTIFICATION_BASE_ID = 7900
    private const val PROPOSAL_NOTIFICATION_ID = 7901
    private const val PROPOSAL_TAG = "proposal"
    private const val PROPOSAL_TAG_AI_CHAT = "proposal-ai-chat"
    private const val PROPOSAL_SOURCE_DESKTOP = "Haku Desktop"
    private const val PROPOSAL_SOURCE_AI_CHAT = "แชท AI"

    internal const val ACTION_ALLOW_ONCE = "com.bbpillow.haku.external.ALLOW_ONCE"
    internal const val ACTION_ALLOW_HOUR = "com.bbpillow.haku.external.ALLOW_HOUR"
    internal const val ACTION_ALLOW_TODAY = "com.bbpillow.haku.external.ALLOW_TODAY"
    internal const val ACTION_ALLOW_UNLOCK = "com.bbpillow.haku.external.ALLOW_UNLOCK"
    internal const val ACTION_DENY = "com.bbpillow.haku.external.DENY"
    internal const val EXTRA_REQUEST_ID = "requestId"

    /** Lock-screen public title never exposes locked page titles or unlock reasons. */
    internal fun lockScreenTitle(prompt: ExternalConsentPromptOutput): String =
      if (prompt.pageId != null) "${prompt.connectionLabel} ขอเข้าถึงข้อมูลของคุณ" else prompt.title

    /** Allow actions shown before the fixed "ไม่อนุญาต" button. */
    internal fun allowActions(prompt: ExternalConsentPromptOutput): List<Pair<String, String>> = when {
      prompt.pageId != null -> listOf("อนุญาต 30 นาที" to ACTION_ALLOW_UNLOCK)
      prompt.chatRead -> listOf("อนุญาต 1 ชม." to ACTION_ALLOW_HOUR, "อนุญาตวันนี้" to ACTION_ALLOW_TODAY)
      else -> listOf("อนุญาตครั้งเดียว" to ACTION_ALLOW_ONCE, "อนุญาต 1 ชม." to ACTION_ALLOW_HOUR)
    }

    /** One fixed id, tagged with the request id: (tag, id) is unique per request, so two pending prompts never replace each other. */
    private const val NOTIFICATION_ID = NOTIFICATION_BASE_ID

    fun cancel(context: Context, requestId: String) = NotificationManagerCompat.from(context).cancel(requestId, NOTIFICATION_ID)

    fun cancelProposalNotice(context: Context) {
      NotificationManagerCompat.from(context).cancel(PROPOSAL_TAG, PROPOSAL_NOTIFICATION_ID)
      NotificationManagerCompat.from(context).cancel(PROPOSAL_TAG_AI_CHAT, PROPOSAL_NOTIFICATION_ID)
    }

    private fun canPost(context: Context): Boolean {
      val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
      }
      context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel) // no-op once it exists
      return NotifyAccess.canPost(context, CHANNEL_ID)
    }
  }
}
