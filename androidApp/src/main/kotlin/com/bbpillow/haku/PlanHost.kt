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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.surface.plan.PlanScreen
import com.bbpillow.haku.surface.plan.PlanWeekUiState
import com.bbpillow.haku.surface.tasks.TasksUiState
import kotlinx.coroutines.launch

@Composable
internal fun PlanTab(
  graph: AppGraph,
  tasksVersion: Int,
  onOpenTask: (String) -> Unit,
  onAddTask: () -> Unit,
  onTasksChanged: () -> Unit,
  contentPadding: PaddingValues,
) {
  var weekOffset by rememberSaveable { mutableIntStateOf(0) }
  var tasksState by remember { mutableStateOf<TasksUiState?>(null) }
  var weekState by remember { mutableStateOf<PlanWeekUiState?>(null) }
  val offersVersion by graph.offersVersion.collectAsState()
  var resumes by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current

  LaunchedEffect(tasksVersion, weekOffset, offersVersion, resumes) {
    val now = System.currentTimeMillis()
    val loaded = graph.safeIo {
      syncCalendar(now)
      tasksPresenter.load() to planWeek.load(now, weekOffset)
    } ?: return@LaunchedEffect
    tasksState = loaded.first
    weekState = loaded.second
  }

  val ts = tasksState ?: return
  val ws = weekState ?: return
  PlanScreen(
    tasksState = ts,
    weekState = ws,
    onToggleDone = { id ->
      scope.launch {
        if (graph.safeIo { tasksPresenter.toggleDone(id) } != null) onTasksChanged() else context.toastNotSaved()
      }
    },
    onOpenTask = onOpenTask,
    onAddTask = onAddTask,
    onChangeWeek = { weekOffset = it },
    contentPadding = contentPadding,
  )
}
