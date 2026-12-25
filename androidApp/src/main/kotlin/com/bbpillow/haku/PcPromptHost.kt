package com.bbpillow.haku

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.platform.BiometricLock
import com.bbpillow.haku.surface.a2a.A2aApprovalSheet
import com.bbpillow.haku.surface.a2a.A2aTasksUiState
import com.bbpillow.haku.surface.a2a.PcApprovalCard
import com.bbpillow.haku.surface.a2a.PcQuestionCard
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val A2A_POLL_INTERVAL_MS = 2_000L

internal fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000L

/** Bumps on every `ON_RESUME`, to key refreshes. */
@Composable
internal fun rememberResumeTick(): Int {
  var resumeTick by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) resumeTick++
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  return resumeTick
}

/**
 * The approval sheet with its biometric gate, for whichever host is composed. Call it even with nothing to show, and pass
 * the host's own [scope]: both must outlive the sheet.
 */
@Composable
internal fun PcApprovalSheetHost(
  graph: AppGraph,
  activity: FragmentActivity,
  uiState: A2aTasksUiState,
  scope: CoroutineScope,
  shown: Boolean = true,
  onDismiss: (approvalId: String) -> Unit,
) {
  var biometricInFlight by remember { mutableStateOf(false) }
  val detail = uiState.activeApprovalDetail?.takeIf { shown } ?: return
  A2aApprovalSheet(
    detail = detail,
    nowMs = ::monotonicNowMs,
    receivedAtMs = uiState.approvalReceivedAtMs,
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
    onDismiss = { onDismiss(detail.approvalId) },
  )
}

// ponytail: the task summary has no receive time, so the card counts from when it first saw the request (an upper bound,
// hence "ไม่เกิน"); record the receive time in the state store if it must be exact. A few entries per process.
private val approvalFirstSeenMs = HashMap<String, Long>()

/**
 * The first task waiting on the user, as a card for the chat; null when nothing waits. A question is answered on the card,
 * never in the sheet. An approval only opens [A2aApprovalSheet] after a tap or a notification (`pendingApprovalTarget`).
 */
@Composable
internal fun rememberPcChatPrompt(graph: AppGraph, activity: FragmentActivity): (@Composable () -> Unit)? {
  val scope = rememberCoroutineScope()
  val pcState by graph.pcConnect.state.collectAsState()
  val uiState by graph.a2aTasks.state.collectAsState()
  val target by graph.a2aTasks.pendingApprovalTarget.collectAsState()
  val connected = pcState.status == PcLinkConnStatus.CONNECTED
  val resumeTick = rememberResumeTick()

  LaunchedEffect(connected, resumeTick) {
    if (connected) graph.a2aTasks.refreshTasks(silent = true)
  }
  val hasActive = remember(uiState.tasks) { graph.a2aTasks.hasActiveTasks() }
  LaunchedEffect(connected, hasActive) {
    if (!connected || !hasActive) return@LaunchedEffect
    while (true) {
      delay(A2A_POLL_INTERVAL_MS)
      graph.a2aTasks.refreshTasks(silent = true)
    }
  }

  val waiting = uiState.tasks.firstOrNull {
    (it.state == A2aTaskState.WAITING_ANSWER && it.pendingQuestion != null) ||
      (it.state == A2aTaskState.WAITING_APPROVAL && it.pendingApproval != null)
  }

  val question = waiting?.takeIf { it.state == A2aTaskState.WAITING_ANSWER }
    ?.let { task -> task.pendingQuestion?.let { task.taskId to it.questionId } }
  val questionDetail = uiState.activeQuestionDetail?.takeIf { it.questionId == question?.second }
  LaunchedEffect(connected, question, questionDetail != null) {
    val (taskId, questionId) = question ?: return@LaunchedEffect
    if (!connected || questionDetail != null) return@LaunchedEffect
    while (graph.a2aTasks.loadQuestionDetail(taskId, questionId) == null) delay(A2A_POLL_INTERVAL_MS)
  }

  // the detail can also be loaded by a push wakeup: the sheet opens only for the approval the user asked to see
  var wanted by remember { mutableStateOf<Pair<String, String>?>(null) }
  var openedApprovalId by rememberSaveable { mutableStateOf<String?>(null) }
  LaunchedEffect(connected, target) {
    val asked = target ?: return@LaunchedEffect
    if (!connected) return@LaunchedEffect
    // nothing suspends here: consuming the target restarts this effect
    wanted = asked
    graph.a2aTasks.consumePendingApprovalTarget(asked)
  }
  LaunchedEffect(connected, wanted) {
    val (taskId, approvalId) = wanted ?: return@LaunchedEffect
    if (!connected) return@LaunchedEffect
    graph.a2aTasks.refreshTasks(silent = true)
    while (graph.a2aTasks.state.value.activeApprovalDetail?.approvalId != approvalId) {
      if (graph.a2aTasks.loadApprovalDetail(taskId, approvalId) != null) break
      val task = graph.a2aTasks.state.value.tasks.firstOrNull { it.taskId == taskId }
      if (task != null && task.pendingApproval?.approvalId != approvalId) break // answered or expired meanwhile
      delay(A2A_POLL_INTERVAL_MS)
    }
    openedApprovalId = approvalId
    wanted = null
  }
  PcApprovalSheetHost(
    graph,
    activity,
    uiState,
    scope,
    shown = uiState.activeApprovalDetail?.approvalId == openedApprovalId,
  ) {
    openedApprovalId = null
    graph.a2aTasks.dismissApprovalSheet()
  }

  if (questionDetail != null) {
    return ({
      PcQuestionCard(
        detail = questionDetail,
        nowMs = ::monotonicNowMs,
        receivedAtMs = uiState.questionReceivedAtMs,
        responding = uiState.respondingQuestionId == questionDetail.questionId,
        stopping = questionDetail.taskId in uiState.stoppingTaskIds,
        error = uiState.error,
        onChoose = { index ->
          scope.launch { graph.a2aTasks.answerQuestion(questionDetail.taskId, questionDetail.questionId, choiceIndex = index) }
        },
        onSendText = { text ->
          scope.launch { graph.a2aTasks.answerQuestion(questionDetail.taskId, questionDetail.questionId, text = text) }
        },
        onStopTask = { scope.launch { graph.a2aTasks.stopTask(questionDetail.taskId) } },
      )
    })
  }
  val task = waiting?.takeIf { it.state == A2aTaskState.WAITING_APPROVAL } ?: return null
  val approval = task.pendingApproval ?: return null
  val seenAtMs = approvalFirstSeenMs.getOrPut(approval.approvalId, ::monotonicNowMs)
  return ({
    PcApprovalCard(
      approval = approval,
      nowMs = ::monotonicNowMs,
      receivedAtMs = seenAtMs,
      loading = approval.approvalId in uiState.loadingApprovalIds,
      error = uiState.error,
      onOpen = { wanted = task.taskId to approval.approvalId },
    )
  })
}
