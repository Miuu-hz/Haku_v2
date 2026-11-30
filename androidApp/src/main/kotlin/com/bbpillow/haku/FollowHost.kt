package com.bbpillow.haku

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.platform.notify.TaskReminderWorker
import com.bbpillow.haku.surface.follow.FollowScreen
import com.bbpillow.haku.surface.tasks.FollowBoardUiState
import com.bbpillow.haku.surface.home.HomeDecisionRow
import com.bbpillow.haku.surface.intent.IntentItem
import com.bbpillow.haku.surface.tasks.FlatTaskRow
import kotlinx.coroutines.launch

private data class FollowLoaded(
  val decisions: List<HomeDecisionRow>,
  val overdueTasks: List<FlatTaskRow>,
  val intentions: List<IntentItem>,
  val followBoard: FollowBoardUiState,
)

@Composable
internal fun FollowTab(
  graph: AppGraph,
  tasksVersion: Int,
  onOpenTask: (String) -> Unit,
  onTasksChanged: () -> Unit,
  contentPadding: PaddingValues,
) {
  val decisionsHandler = rememberOfferDecisionHandler(graph)
  val offersVersion by graph.offersVersion.collectAsState()
  var intentReload by remember { mutableIntStateOf(0) }
  var resumes by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  var loaded by remember { mutableStateOf<FollowLoaded?>(null) }

  LaunchedEffect(offersVersion, tasksVersion, intentReload, resumes) {
    val now = System.currentTimeMillis()
    loaded = graph.safeIo {
      FollowLoaded(
        decisions = home.loadDecisions(now),
        overdueTasks = tasksPresenter.load().flatRows.filter { !it.isDone && it.isOverdue },
        intentions = intentList.load().items.filter { it.active },
        followBoard = tasksPresenter.loadFollowBoard(),
      )
    } ?: loaded
  }

  val data = loaded ?: return
  FollowScreen(
    decisions = data.decisions,
    decisionMessage = decisionsHandler.message,
    onConfirmDecision = decisionsHandler.onConfirm,
    onDismissDecision = decisionsHandler.onDismiss,
    overdueTasks = data.overdueTasks,
    onToggleTaskDone = { id ->
      scope.launch {
        if (graph.safeIo { tasksPresenter.toggleDone(id) } != null) {
          TaskReminderWorker.sync(context)
          onTasksChanged()
        } else context.toastNotSaved()
      }
    },
    onOpenTask = onOpenTask,
    followBoard = data.followBoard,
    onMarkTaskReplied = { id ->
      scope.launch {
        if (graph.safeIo { tasksPresenter.markReplied(id) } == true) {
          TaskReminderWorker.sync(context)
          onTasksChanged()
        } else context.toastNotSaved()
      }
    },
    onFollowUpAgain = { card -> onOpenTask(card.id) }, // the task page holds the drafted follow-up and the send buttons
    onAcceptTaskProposal = { propId ->
      scope.launch {
        if (graph.safeIo { tasksPresenter.acceptProposal(propId) } != null) onTasksChanged() else context.toastNotSaved()
      }
    },
    onDismissTaskProposal = { propId ->
      scope.launch {
        graph.safeIo { tasksPresenter.dismissProposal(propId) }
        onTasksChanged()
      }
    },
    intentions = data.intentions,
    onCancelIntention = { item ->
      scope.launch {
        if (graph.safeIo { intentList.cancel(item.id) } != null) intentReload++ else context.toastNotSaved()
      }
    },
    contentPadding = contentPadding,
  )
}
