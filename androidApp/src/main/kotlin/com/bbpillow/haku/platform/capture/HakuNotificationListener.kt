package com.bbpillow.haku.platform.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.bbpillow.haku.capture.notification.NotificationAppointmentRule
import com.bbpillow.haku.capture.notification.NotificationApps
import com.bbpillow.haku.capture.notification.NotificationTextEvent
import com.bbpillow.haku.mail.ImportantMailDraft
import com.bbpillow.haku.mail.ImportantMailInput
import com.bbpillow.haku.mail.ImportantMailRule
import com.bbpillow.haku.platform.NotificationAppsPrefs
import com.bbpillow.haku.platform.notify.AppointmentOfferHooks
import com.bbpillow.haku.platform.notify.TaskNotificationHooks
import com.bbpillow.haku.task.TaskNotificationInput
import com.bbpillow.haku.thinking.prep.NotificationCueDraft
import com.bbpillow.haku.thinking.prep.NotificationWorkRule
import java.util.TimeZone

/** Seam between the notification listener and the work-cue staging store; set in `HakuApplication.onCreate`. */
object WorkCueNotificationHooks {
  @Volatile var onCue: ((NotificationCueDraft) -> Unit)? = null
}

/** Seam between the notification listener and the important-mail store; set in `HakuApplication.onCreate`. */
object ImportantMailHooks {
  @Volatile var onMail: ((ImportantMailDraft) -> Unit)? = null
}

/**
 * P5.8: reads chat notifications only of the apps the user turned on one by one, looks for an appointment, and hands any
 * offer to [AppointmentOfferHooks.onOffer]. Notification access is off until the user enables it in system settings (PDPA ม.19).
 *
 * Besides appointment offers it matches incoming messages against open delegated tasks (`#code` or the assignee within
 * 14 days; at most 200 chars of the reply are kept, encrypted in haku.db) and unmatched `#tag` SMS proposals via
 * [TaskNotificationHooks]. Nothing else is stored and nothing is logged: no text, titles, names, numbers or package
 * names, in any build type.
 *
 * Reads just EXTRA_TITLE + the last message (and its sender name, for task matching) or EXTRA_TEXT, plus
 * EXTRA_BIG_TEXT for mail.
 */
class HakuNotificationListener : NotificationListenerService() {
  private val apps by lazy { NotificationAppsPrefs(this) }

  override fun onNotificationPosted(sbn: StatusBarNotification) {
    if (!NotificationApps.mayRead(sbn.packageName, apps.enabled())) return // before touching any extras
    val n = sbn.notification ?: return
    if (sbn.isOngoing || (n.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT)) != 0) return
    val last = runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)?.messages?.lastOrNull() }.getOrNull()
    // social apps also post likes/follows/posts: only real messages may become offers
    if (sbn.packageName in NotificationAppointmentRule.MESSAGE_ONLY_APPS && n.category != Notification.CATEGORY_MESSAGE && last == null) return
    val extras = n.extras ?: return
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    val body = last?.text?.toString() ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    if (body.isNullOrBlank()) return
    val postedUtcMs = last?.timestamp?.takeIf { it > 0 } ?: n.`when`.takeIf { it > 0 } ?: sbn.postTime
    val event = NotificationTextEvent(sbn.packageName, postedUtcMs, "$title\n$body") // first line = sender, see the rule
    val tzOffsetMinutes = TimeZone.getDefault().getOffset(postedUtcMs) / 60_000
    val appMeta = NotificationApps.ALL.firstOrNull { it.packageName == sbn.packageName }
    val appName = appMeta?.name
    val bigText = if (appMeta?.isMail == true) {
      extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    } else {
      null
    }
    val taskBody = if (appMeta?.isMail == true) {
      when {
        bigText == null -> body
        bigText.contains(body) -> bigText
        else -> "$body\n$bigText"
      }
    } else {
      body
    }
    val taskSender = resolveTaskSender(last?.person?.name, title)
    TaskNotificationHooks.onNotification?.invoke(TaskNotificationInput(sbn.packageName, appName ?: sbn.packageName, taskSender, taskBody, postedUtcMs))
    NotificationWorkRule.extract(
      packageName = sbn.packageName,
      appName = appName ?: sbn.packageName,
      sender = title,
      body = body,
      postedUtcMs = postedUtcMs,
      tzOffsetMinutes = tzOffsetMinutes,
    )?.let { draft -> WorkCueNotificationHooks.onCue?.invoke(draft) }
    if (appMeta?.isMail == true) {
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = sbn.packageName,
          appName = appName ?: sbn.packageName,
          sender = title,
          subject = body,
          preview = bigText,
          postedUtcMs = postedUtcMs,
          tzOffsetMinutes = tzOffsetMinutes,
        ),
      )?.let { draft -> ImportantMailHooks.onMail?.invoke(draft) }
    }
    if (appMeta?.isMail != true) {
      rule.offer(event, tzOffsetMinutes)?.let { AppointmentOfferHooks.onOffer?.invoke(it, appName) }
    }
  }

  internal companion object {
    // One rule for the process so the re-post guard survives the system rebinding the service. Callbacks arrive on the main thread.
    val rule = NotificationAppointmentRule { System.currentTimeMillis() }

    internal fun resolveTaskSender(personName: CharSequence?, title: String): String =
      personName?.toString()?.takeIf { it.isNotBlank() } ?: title
  }
}
