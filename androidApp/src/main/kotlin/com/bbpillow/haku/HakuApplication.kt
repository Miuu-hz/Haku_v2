package com.bbpillow.haku

import com.bbpillow.haku.action.ActionDecision
import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.CalendarAddArgs
import com.bbpillow.haku.capture.notification.NotificationAppointmentRule
import com.bbpillow.haku.platform.signals.CalendarWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.bbpillow.haku.platform.notify.AppointmentOfferHooks
import com.bbpillow.haku.platform.notify.AppointmentOfferNotifier
import com.bbpillow.haku.platform.notify.TaskNotificationHooks
import com.bbpillow.haku.platform.notify.TaskReminderWorker
import com.bbpillow.haku.task.TaskMatchOutput
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import android.app.Application
import com.bbpillow.haku.platform.AttachmentSharer
import com.bbpillow.haku.platform.backup.BackupManager
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.platform.capture.ImportantMailHooks
import com.bbpillow.haku.platform.capture.WorkCueNotificationHooks
import com.bbpillow.haku.thinking.prep.NotificationCueRecord
import java.util.UUID

class HakuApplication : Application() {
  /** The app's stores and presenters (manual DI). Cheap to build: nothing opens until first use. */
  lateinit var graph: AppGraph
    private set

  override fun onCreate() {
    super.onCreate()
    if (Application.getProcessName().endsWith(":phoenix")) return
    BackupManager.applyPendingRestore(this)
    BackupManager.cleanupOrphanSnapshots(this)
    graph = AppGraph(this)
    graph.scope.launch(Dispatchers.IO) {
      AttachmentSharer.cleanupStale(this@HakuApplication)
      graph.meetingRecorder.purgeExpiredPending() // meeting audio a failure or crash left behind: 24 h at most
    }
    // P5.8 chat notifications / selected text -> the action gate -> heads-up offer; the user's tap confirms.
    AppointmentOfferHooks.onOffer = { request, appName ->
      graph.scope.launch {
        // as the chat card: an overlap goes on the heads-up as "ชนกับ …" (warning is the card's conflict line)
        val args = CalendarAddArgs.parse(request.arguments)?.takeIf { request.action == CalendarAddArgs.ACTION && request.warning == null }
        // the same post again after the user already added it: nothing to ask
        val alreadyThere = args != null && request.origin == ActionOrigin.NOTIFICATION_RULE && withContext(Dispatchers.IO) {
          runCatching { CalendarWriter.conflicts(this@HakuApplication, args.startUtcMs, args.endUtcMs, args.allDay) }.getOrDefault(emptyList())
            .any { it.beginUtcMs == args.startUtcMs && NotificationAppointmentRule.isSameTitle(it.title.orEmpty(), args.title) }
        }
        if (alreadyThere) return@launch
        val conflict = args?.let {
          withContext(Dispatchers.IO) { runCatching { CalendarWriter.conflictLine(this@HakuApplication, it.startUtcMs, it.endUtcMs, graph.tzOffsetMinutes, it.allDay) }.getOrNull() }
        }
        val checked = if (conflict != null) request.copy(warning = conflict) else request
        (graph.actionGate.submit(checked) as? ActionDecision.AwaitingUser)?.let {
          graph.keepOffer(it.proposal, appName) // kept even when notifications are off: Home still asks
          AppointmentOfferNotifier.post(this@HakuApplication, it.proposal)
        }
      }
    }
    AppointmentOfferHooks.confirm = { id -> graph.confirmOffer(id) } // also writes the "นัด …" diary line, as the chat card
    AppointmentOfferHooks.dismiss = { id -> graph.scope.launch { graph.dismissOffer(id) } }
    // incoming chat/SMS -> reply to an open delegated task, or a #tag proposal on the follow board
    TaskNotificationHooks.onNotification = { input ->
      graph.scope.launch {
        val out = graph.safeIo { tasksPresenter.onNotification(input) }
        if (out != null && out !is TaskMatchOutput.Ignored) {
          graph.offersVersion.update { it + 1 }
          TaskReminderWorker.sync(this@HakuApplication)
        }
      }
    }
    // incoming chat/mail -> RAM-only work cue persisted into notificationCues (never log text/sender)
    WorkCueNotificationHooks.onCue = { draft ->
      graph.scope.launch {
        graph.safeIo {
          if (!profile.load().afternoonBriefOn) return@safeIo
          notificationCues.put(
            NotificationCueRecord(
              id = UUID.randomUUID().toString(),
              packageName = draft.packageName,
              appName = draft.appName,
              senderLabel = draft.senderLabel,
              actionSummary = draft.actionSummary,
              dueDay = draft.dueDay,
              capturedUtcMs = draft.capturedUtcMs,
              expiresUtcMs = draft.expiresUtcMs,
            ),
          )
        }
      }
    }
    // incoming important mail -> persisted into importantMails (works whether afternoon brief is on or off; never log text/sender)
    ImportantMailHooks.onMail = { draft ->
      graph.scope.launch {
        val saved = graph.safeIo { importantMails.put(draft.toRecord()) }
        if (saved == true) graph.mailsVersion.update { it + 1 }
      }
    }
    // No-op until capture was explicitly started once (end of onboarding, CaptureController.start).
    CaptureController.resumeIfEnabled(this)
  }

  /** 5ข: UI hidden or worse frees the chat's models (the chat tab warms them again when shown). */
  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    if (::graph.isInitialized && level >= TRIM_MEMORY_UI_HIDDEN) graph.warmth.stop()
  }
}
