package com.bbpillow.haku

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.network.external.A2aPageAttachmentOutput
import com.bbpillow.haku.network.external.A2aTaskAttachmentInput
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.platform.BiometricLock
import com.bbpillow.haku.platform.network.A2aTaskController
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.a2a.A2aApprovalSheet
import com.bbpillow.haku.surface.a2a.A2aQuestionSheet
import com.bbpillow.haku.surface.a2a.A2aTaskScreen
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val A2A_POLL_INTERVAL_MS = 2_000L

/**
 * Host for [A2aTaskScreen]: binds [AppGraph.a2aTasks] and [AppGraph.pcConnect], polls active
 * tasks every 2s while connected, revalidates any attached page on open/resume/send, and
 * refreshes on `ON_RESUME` and `CONNECTED` transitions.
 */
@Composable
internal fun A2aTaskHost(
  graph: AppGraph,
  activity: FragmentActivity,
  onBack: () -> Unit,
  onOpenProposals: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val pcState by graph.pcConnect.state.collectAsState()
  val uiState by graph.a2aTasks.state.collectAsState()
  val pendingApprovalTarget by graph.a2aTasks.pendingApprovalTarget.collectAsState()
  val dataVersion by graph.externalDataVersion.collectAsState()

  var resumeTick by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) resumeTick++
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }

  var pendingProposalsCount by remember { mutableIntStateOf(0) }
  LaunchedEffect(dataVersion, resumeTick) {
    pendingProposalsCount = graph.safeIo { externalNoteAcceptor.listPending().size } ?: 0
  }

  LaunchedEffect(resumeTick) {
    val outcome = graph.a2aTasks.revalidateDraftAttachment()
    if (outcome != null && outcome !is A2aPageAttachmentOutput.Ready) {
      toastRejectedAttachment(activity, outcome)
    }
  }

  LaunchedEffect(pcState.status, resumeTick) {
    if (pcState.status == PcLinkConnStatus.CONNECTED) {
      graph.a2aTasks.refreshWorkspaceInfo(silent = true)
      graph.a2aTasks.refreshTasks(silent = true)
    }
  }

  val hasActive = remember(uiState.tasks) {
    graph.a2aTasks.hasActiveTasks()
  }

  LaunchedEffect(pcState.status, hasActive) {
    if (pcState.status != PcLinkConnStatus.CONNECTED || !hasActive) return@LaunchedEffect
    while (true) {
      delay(A2A_POLL_INTERVAL_MS)
      graph.a2aTasks.refreshTasks(silent = true)
    }
  }

  var autoOpenedApprovalId by remember { mutableStateOf<String?>(null) }
  var autoOpenedQuestionId by remember { mutableStateOf<String?>(null) }
  var biometricInFlight by remember { mutableStateOf(false) }

  LaunchedEffect(pcState.status, pendingApprovalTarget) {
    val target = pendingApprovalTarget ?: return@LaunchedEffect
    if (pcState.status != PcLinkConnStatus.CONNECTED) return@LaunchedEffect
    graph.a2aTasks.consumePendingApprovalTarget(target)
    graph.a2aTasks.refreshTasks(silent = true)
    // marked opened only after a successful load, so a transient failure can retry
    if (graph.a2aTasks.loadApprovalDetail(target.first, target.second) != null) autoOpenedApprovalId = target.second
  }

  val waitingApproval = remember(uiState.tasks) {
    uiState.tasks.firstNotNullOfOrNull { task ->
      if (task.state == A2aTaskState.WAITING_APPROVAL) {
        task.pendingApproval?.let { task.taskId to it.approvalId }
      } else {
        null
      }
    }
  }
  LaunchedEffect(pcState.status, waitingApproval) {
    if (pcState.status != PcLinkConnStatus.CONNECTED) return@LaunchedEffect
    val (taskId, approvalId) = waitingApproval ?: run {
      autoOpenedApprovalId = null
      return@LaunchedEffect
    }
    if (autoOpenedApprovalId == approvalId) return@LaunchedEffect
    if (uiState.activeApprovalDetail?.approvalId == approvalId) {
      autoOpenedApprovalId = approvalId
      return@LaunchedEffect
    }
    if (graph.a2aTasks.loadApprovalDetail(taskId, approvalId) != null) autoOpenedApprovalId = approvalId
  }

  val waitingQuestion = remember(uiState.tasks) {
    uiState.tasks.firstNotNullOfOrNull { task ->
      if (task.state == A2aTaskState.WAITING_ANSWER) {
        task.pendingQuestion?.let { task.taskId to it.questionId }
      } else {
        null
      }
    }
  }
  LaunchedEffect(pcState.status, waitingQuestion) {
    if (pcState.status != PcLinkConnStatus.CONNECTED) return@LaunchedEffect
    val (taskId, questionId) = waitingQuestion ?: run {
      autoOpenedQuestionId = null
      return@LaunchedEffect
    }
    if (autoOpenedQuestionId == questionId) return@LaunchedEffect
    if (uiState.activeQuestionDetail?.questionId == questionId) {
      autoOpenedQuestionId = questionId
      return@LaunchedEffect
    }
    if (graph.a2aTasks.loadQuestionDetail(taskId, questionId) != null) autoOpenedQuestionId = questionId
  }

  A2aTaskScreen(
    state = uiState,
    connStatus = pcState.status,
    pairedDesktopName = pcState.pairedDesktopName,
    pendingProposalsCount = pendingProposalsCount,
    onBack = onBack,
    onEnablePcConnect = {
      if (!NotifyAccess.granted(activity)) graph.needNotifications.value = true
      graph.pcConnect.start()
    },
    onPromptChange = graph.a2aTasks::setDraftPrompt,
    onRemoveAttachment = graph.a2aTasks::clearDraftAttachment,
    onSelectMode = graph.a2aTasks::setSelectedMode,
    onConfirmSend = { prompt, attachment, mode ->
      scope.launch {
        graph.a2aTasks.startTask(
          input = A2aTaskStartInput(
            clientTaskId = UUID.randomUUID().toString(),
            prompt = prompt,
            project = A2aTaskLimits.DEFAULT_PROJECT,
            mode = mode,
            attachment = attachment?.let { A2aTaskAttachmentInput(title = it.title, text = it.text) },
          ),
          attachmentPageId = attachment?.pageId,
          onAttachmentRejected = { outcome -> toastRejectedAttachment(activity, outcome) },
        )
      }
    },
    onRefreshTasks = {
      scope.launch {
        graph.a2aTasks.refreshWorkspaceInfo(silent = true)
        graph.a2aTasks.refreshTasks(silent = false)
      }
    },
    onStopTask = { taskId ->
      scope.launch {
        graph.a2aTasks.stopTask(taskId)
      }
    },
    onViewResult = { taskId ->
      scope.launch {
        graph.a2aTasks.fetchResult(taskId)
      }
    },
    onOpenApproval = { taskId, approvalId ->
      scope.launch {
        if (graph.a2aTasks.loadApprovalDetail(taskId, approvalId) != null) autoOpenedApprovalId = approvalId
      }
    },
    onOpenQuestion = { taskId, questionId ->
      scope.launch {
        if (graph.a2aTasks.loadQuestionDetail(taskId, questionId) != null) autoOpenedQuestionId = questionId
      }
    },
    onOpenProposals = onOpenProposals,
    contentPadding = FullScreenPadding,
  )

  uiState.activeApprovalDetail?.let { detail ->
    A2aApprovalSheet(
      detail = detail,
      nowMs = ::monotonicNowMs,
      receivedAtMs = uiState.approvalReceivedAtMs,
      windowEffect = { SecureDialogWindow() },
      loading = detail.approvalId in uiState.loadingApprovalIds,
      responding = uiState.respondingApprovalId == detail.approvalId,
      stopping = detail.taskId in uiState.stoppingTaskIds,
      error = uiState.error,
      onApprove = {
        if (biometricInFlight) return@A2aApprovalSheet
        graph.a2aTasks.approveWithBiometricGate(
          taskId = detail.taskId,
          approvalId = detail.approvalId,
          isBiometricAvailable = { BiometricLock.available(activity) },
          promptBiometric = { onResult ->
            biometricInFlight = true
            BiometricLock.prompt(activity, "ปลดล็อกเพื่ออนุมัติการแก้ไขไฟล์") { passed ->
              biometricInFlight = false
              onResult(passed)
            }
          },
          onUnavailable = {
            Toast.makeText(
              activity,
              "ต้องตั้งค่าล็อกหน้าจอบนเครื่องก่อน จึงจะอนุมัติการแก้ไขไฟล์ได้",
              Toast.LENGTH_LONG,
            ).show()
          },
          scope = scope,
        )
      },
      onDeny = {
        scope.launch {
          graph.a2aTasks.denyApproval(detail.taskId, detail.approvalId)
        }
      },
      onStopTask = {
        scope.launch {
          graph.a2aTasks.stopTask(detail.taskId)
        }
      },
      onDismiss = {
        autoOpenedApprovalId = detail.approvalId
        graph.a2aTasks.dismissApprovalSheet()
      },
    )
  }

  uiState.activeQuestionDetail?.let { q ->
    A2aQuestionSheet(
      detail = q,
      nowMs = ::monotonicNowMs,
      receivedAtMs = uiState.questionReceivedAtMs,
      loading = q.questionId in uiState.loadingQuestionIds,
      responding = uiState.respondingQuestionId == q.questionId,
      stopping = q.taskId in uiState.stoppingTaskIds,
      error = uiState.error,
      onChoose = { index ->
        scope.launch { graph.a2aTasks.answerQuestion(q.taskId, q.questionId, choiceIndex = index) }
      },
      onSendText = { text ->
        scope.launch { graph.a2aTasks.answerQuestion(q.taskId, q.questionId, text = text) }
      },
      onStopTask = {
        scope.launch { graph.a2aTasks.stopTask(q.taskId) }
      },
      onDismiss = {
        autoOpenedQuestionId = q.questionId
        graph.a2aTasks.dismissQuestionSheet()
      },
    )
  }
}

private fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000L

/** Keeps the approval diff out of screenshots and the recents thumbnail while its dialog window is shown. */
@Composable
private fun SecureDialogWindow() {
  val view = LocalView.current
  SideEffect {
    (view.parent as? DialogWindowProvider)?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }
}

private fun toastRejectedAttachment(activity: FragmentActivity, outcome: A2aPageAttachmentOutput) {
  val msg = when (outcome) {
    is A2aPageAttachmentOutput.Locked -> A2aTaskController.MSG_ATTACHMENT_LOCKED
    is A2aPageAttachmentOutput.Empty -> A2aTaskController.MSG_ATTACHMENT_EMPTY
    is A2aPageAttachmentOutput.NotFound -> A2aTaskController.MSG_ATTACHMENT_NOT_FOUND
    is A2aPageAttachmentOutput.Ready -> return
  }
  Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
}
