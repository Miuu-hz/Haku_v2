package com.bbpillow.haku

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.network.external.A2aTaskAttachmentInput
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.a2a.A2aTaskScreen
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val A2A_POLL_INTERVAL_MS = 2_000L

/**
 * Host for [A2aTaskScreen]: binds [AppGraph.a2aTasks] and [AppGraph.pcConnect], polls active
 * tasks every 2s while connected, and refreshes on `ON_RESUME` and `CONNECTED` transitions.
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

  LaunchedEffect(pcState.status, resumeTick) {
    if (pcState.status == PcLinkConnStatus.CONNECTED) {
      graph.a2aTasks.refreshTasks(silent = true)
    }
  }

  val hasActive = uiState.tasks.any { task ->
    task.state == A2aTaskState.QUEUED ||
      task.state == A2aTaskState.RUNNING ||
      task.proposalState.isInFlight
  }

  LaunchedEffect(pcState.status, hasActive) {
    if (pcState.status != PcLinkConnStatus.CONNECTED || !hasActive) return@LaunchedEffect
    while (true) {
      delay(A2A_POLL_INTERVAL_MS)
      graph.a2aTasks.refreshTasks(silent = true)
    }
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
    onConfirmSend = { prompt, attachment ->
      scope.launch {
        graph.a2aTasks.startTask(
          A2aTaskStartInput(
            clientTaskId = UUID.randomUUID().toString(),
            prompt = prompt,
            project = A2aTaskLimits.DEFAULT_PROJECT,
            attachment = attachment?.let { A2aTaskAttachmentInput(title = it.title, text = it.text) },
          ),
        )
      }
    },
    onRefreshTasks = {
      scope.launch {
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
    onOpenProposals = onOpenProposals,
    contentPadding = FullScreenPadding,
  )
}
