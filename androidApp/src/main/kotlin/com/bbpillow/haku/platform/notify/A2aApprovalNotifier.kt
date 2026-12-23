package com.bbpillow.haku.platform.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.network.external.A2aApprovalKind

/** A2A prompts still waiting for the owner; each may open the A2A screen by itself once. Times are elapsedRealtime. */
internal class PendingPrompts(private val timeoutMs: Long) {
  private val deadlines = HashMap<String, Long>() // 0 = already opened

  @Synchronized
  fun add(id: String, nowMs: Long) {
    deadlines.getOrPut(id) { nowMs + timeoutMs }
  }

  @Synchronized
  fun remove(id: String) {
    deadlines.remove(id)
  }

  /** Forgets everything and returns the ids it held. */
  @Synchronized
  fun clear(): List<String> = deadlines.keys.toList().also { deadlines.clear() }

  /** True when an id not taken before is still inside its time; those are taken now. */
  @Synchronized
  fun takeDue(nowMs: Long): Boolean {
    val due = deadlines.filterValues { nowMs < it }.keys
    due.forEach { deadlines[it] = 0L }
    return due.isNotEmpty()
  }
}

/**
 * High-priority lock-screen-safe wake-up notification for PC workspace edit/write approval requests.
 * Never carries file paths, diffs, or prompts, and intentionally exposes NO "Allow" action button
 * so approval always passes [com.bbpillow.haku.platform.BiometricLock.prompt] inside [MainActivity].
 */
object A2aApprovalNotifier {
  const val CHANNEL_ID = "a2a_approval"
  private const val CHANNEL_NAME = "คำขออนุมัติงานบนคอม"
  private const val PUBLIC_TITLE = "Haku Desktop ขออนุมัติการทำงาน"
  private const val NOTIFICATION_ID = 7960
  private const val TAG = "HakuA2aNotify"
  private const val TIMEOUT_MS = 90_000L

  internal val pending = PendingPrompts(TIMEOUT_MS)

  @SuppressLint("MissingPermission") // checked in canPost
  fun show(
    context: Context,
    taskId: String,
    approvalId: String,
    workspaceName: String? = null,
    kind: A2aApprovalKind? = null,
  ): Boolean {
    pending.add(approvalId, SystemClock.elapsedRealtime()) // before the check: without a notification, opening the app still shows it
    if (!canPost(context)) {
      Log.w(TAG, "approval notification not shown: notifications not permitted or channel muted")
      return false
    }
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(PUBLIC_TITLE)
      .build()

    val openIntent = MainActivity.a2aApprovalIntent(context, taskId, approvalId).apply {
      data = Uri.fromParts("haku-a2a-approval", approvalId, taskId)
    }
    val openPendingIntent = PendingIntent.getActivity(
      context,
      approvalId.hashCode(),
      openIntent,
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    val bodyText = buildUnlockedBody(workspaceName, kind)
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(PUBLIC_TITLE)
      .setContentText(bodyText)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(openPendingIntent)
      .setAutoCancel(true)
      .setTimeoutAfter(TIMEOUT_MS)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
      .setGroup("a2a_approval:$approvalId")
      .build()

    NotificationManagerCompat.from(context).notify(approvalId, NOTIFICATION_ID, notification)
    return true
  }

  fun cancel(context: Context, approvalId: String) {
    if (approvalId.isBlank()) return
    pending.remove(approvalId)
    NotificationManagerCompat.from(context).cancel(approvalId, NOTIFICATION_ID)
  }

  fun cancelAll(context: Context) {
    val nmCompat = NotificationManagerCompat.from(context)
    for (id in pending.clear()) {
      nmCompat.cancel(id, NOTIFICATION_ID)
    }
    val nm = context.getSystemService(NotificationManager::class.java)
    runCatching {
      nm?.activeNotifications
        ?.filter { it.id == NOTIFICATION_ID || it.notification.channelId == CHANNEL_ID }
        ?.forEach { active -> nmCompat.cancel(active.tag, active.id) }
    }
  }

  private fun buildUnlockedBody(workspaceName: String?, kind: A2aApprovalKind?): String {
    val actionLabel = when (kind) {
      A2aApprovalKind.FILE_WRITE -> "สร้างไฟล์ใหม่"
      A2aApprovalKind.FILE_EDIT -> "แก้ไขไฟล์"
      A2aApprovalKind.FILE_READ -> "อ่านไฟล์"
      null -> "ขออนุมัติไฟล์"
    }
    val cleanWs = workspaceName?.trim()?.takeIf { it.isNotEmpty() }
    return if (cleanWs != null) {
      "$actionLabel ใน $cleanWs · แตะเพื่อตรวจดูและปลดล็อกยืนยัน"
    } else {
      "$actionLabel · แตะเพื่อตรวจดูและปลดล็อกยืนยัน"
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
