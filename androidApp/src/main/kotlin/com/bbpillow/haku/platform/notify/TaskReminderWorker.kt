package com.bbpillow.haku.platform.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.TAB_FOLLOW
import com.bbpillow.haku.safeIo
import com.bbpillow.haku.task.TaskNotificationInput
import com.bbpillow.haku.task.TaskReminderFireOutput
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Seam between the notification listener and the task matcher (as [AppointmentOfferHooks]); set in `HakuApplication.onCreate`. */
object TaskNotificationHooks {
  @Volatile var onNotification: ((TaskNotificationInput) -> Unit)? = null
}

/**
 * One pending run at the next task reminder (09:00 the day before / on the due day for waiting tasks, or a custom time).
 * Posts what is due, marks it fired, then enqueues the next. WorkManager persists across kills and reboots.
 * Notification text holds the task title and assignee: never logged.
 */
class TaskReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val graph = (applicationContext as HakuApplication).graph
    val now = System.currentTimeMillis()
    val due = graph.safeIo { TaskRules.dueReminders(tasks.all(), now, graph.tzOffsetMinutes) }
      ?: return Result.retry()
    if (due.isNotEmpty()) {
      if (NotifyAccess.canPost(applicationContext, CHANNEL_ID)) due.forEach(::post)
      // Mark even when posting is blocked, else a past-due reminder would re-wake every second.
      graph.safeIo { due.forEach { markFired(tasks, it) } }
    }
    sync(applicationContext)
    return Result.success()
  }

  @SuppressLint("MissingPermission") // canPost was asked in doWork
  private fun post(fire: TaskReminderFireOutput) {
    val context = applicationContext
    val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
      lockscreenVisibility = Notification.VISIBILITY_PRIVATE
    }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    val open = PendingIntent.getActivity(
      context, NOTIFICATION_ID, MainActivity.intent(context, TAB_FOLLOW),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(context, CHANNEL_ID).setSmallIcon(R.drawable.ic_stat_haku).setContentTitle(PUBLIC_TEXT).build()
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(fire.title)
      .setContentText(fire.text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(fire.text))
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .setAutoCancel(true)
      .build()
    NotificationManagerCompat.from(context).notify(fire.taskId, NOTIFICATION_ID, notification)
  }

  companion object {
    private const val CHANNEL_ID = "task-reminders"
    private const val CHANNEL_NAME = "เตือนงานและตามงาน"
    private const val PUBLIC_TEXT = "Haku มีเรื่องงานเตือนคุณ"
    private const val NOTIFICATION_ID = 7500
    private const val WORK_NAME = "haku-task-reminder"
    private const val MIN_DELAY_MS = 1_000L

    /** Removes the posted reminder of one deleted task. */
    fun cancelFor(context: Context, taskId: String) {
      NotificationManagerCompat.from(context).cancel(taskId, NOTIFICATION_ID)
    }

    private fun markFired(tasks: TaskRepository, fire: TaskReminderFireOutput) {
      val task = tasks.find(fire.taskId) ?: return
      tasks.put(
        task.copy(
          remindedBeforeDay = fire.markBeforeDay ?: task.remindedBeforeDay,
          remindedDueDay = fire.markDueDay ?: task.remindedDueDay,
          remindedCustomUtcMs = fire.markCustomUtcMs ?: task.remindedCustomUtcMs,
        ),
      )
    }

    /** Tasks changed or the app started: one pending run at the next reminder, none when there is nothing to remind. */
    fun sync(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
      val app = context.applicationContext as HakuApplication
      val graph = app.graph
      graph.scope.launch {
        val now = System.currentTimeMillis()
        val next = graph.safeIo { TaskRules.nextReminderWakeUtcMs(tasks.all(), now, graph.tzOffsetMinutes) }
        val work = WorkManager.getInstance(app)
        if (next == null) {
          work.cancelUniqueWork(WORK_NAME)
          return@launch
        }
        val request = OneTimeWorkRequestBuilder<TaskReminderWorker>()
          .setInitialDelay((next - now).coerceAtLeast(MIN_DELAY_MS), TimeUnit.MILLISECONDS)
          .build()
        work.enqueueUniqueWork(WORK_NAME, policy, request)
      }
    }
  }
}
