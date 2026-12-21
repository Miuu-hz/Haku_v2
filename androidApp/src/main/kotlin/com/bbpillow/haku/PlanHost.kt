package com.bbpillow.haku

import android.widget.Toast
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
import com.bbpillow.haku.platform.signals.CalendarReader
import com.bbpillow.haku.surface.plan.PlanCalendarMode
import com.bbpillow.haku.surface.plan.PlanMonthUiState
import com.bbpillow.haku.surface.plan.PlanScreen
import com.bbpillow.haku.surface.plan.PlanView
import com.bbpillow.haku.surface.plan.PlanWeekPresenter
import com.bbpillow.haku.surface.plan.PlanWeekUiState
import com.bbpillow.haku.surface.tasks.TasksUiState
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PlanTab(
  graph: AppGraph,
  tasksVersion: Int,
  onOpenTask: (String) -> Unit,
  onAddTask: () -> Unit,
  onTasksChanged: () -> Unit,
  contentPadding: PaddingValues,
  initialView: PlanView = PlanView.TABLE,
) {
  var calendarModeName by rememberSaveable { mutableStateOf(PlanCalendarMode.WEEK.name) }
  val calendarMode = PlanCalendarMode.entries.firstOrNull { it.name == calendarModeName } ?: PlanCalendarMode.WEEK
  var weekOffset by rememberSaveable { mutableIntStateOf(0) }
  var monthOffset by rememberSaveable { mutableIntStateOf(0) }
  var focusedDay by rememberSaveable { mutableStateOf<String?>(null) }
  var tasksState by remember { mutableStateOf<TasksUiState?>(null) }
  var weekState by remember { mutableStateOf<PlanWeekUiState?>(null) }
  var monthState by remember { mutableStateOf<PlanMonthUiState?>(null) }
  val offersVersion by graph.offersVersion.collectAsState()
  val decisionsHandler = rememberOfferDecisionHandler(graph)
  var snoozeVersion by remember { mutableIntStateOf(0) }
  var resumes by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val appContext = context.applicationContext

  LaunchedEffect(decisionsHandler.message) {
    decisionsHandler.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
  }

  LaunchedEffect(tasksVersion, weekOffset, monthOffset, calendarMode, offersVersion, snoozeVersion, resumes) {
    val now = System.currentTimeMillis()
    val loaded = graph.safeIo {
      syncCalendar(now)
      Triple(
        tasksPresenter.load(),
        planWeek.load(now, weekOffset),
        if (calendarMode == PlanCalendarMode.MONTH || monthState == null) planWeek.loadMonth(now, monthOffset) else monthState,
      )
    } ?: return@LaunchedEffect
    tasksState = loaded.first
    weekState = loaded.second
    monthState = loaded.third
  }

  val ts = tasksState ?: return
  val ws = weekState ?: return
  val ms = monthState ?: return
  PlanScreen(
    initialView = initialView,
    tasksState = ts,
    weekState = ws,
    monthState = ms,
    onToggleDone = { id ->
      scope.launch {
        if (graph.safeIo { tasksPresenter.toggleDone(id) } != null) onTasksChanged() else context.toastNotSaved()
      }
    },
    onOpenTask = onOpenTask,
    onAddTask = onAddTask,
    onChangeWeek = { next ->
      focusedDay = null
      weekOffset = next
    },
    calendarMode = calendarMode,
    focusedDay = focusedDay,
    onChangeCalendarMode = { next ->
      if (next == PlanCalendarMode.MONTH && calendarMode == PlanCalendarMode.WEEK) {
        val midDay = ws.days.getOrNull(3)?.day ?: ws.days.first().day
        monthOffset = PlanWeekPresenter.monthOffsetForDay(System.currentTimeMillis(), graph.tzOffsetMinutes, midDay)
      }
      calendarModeName = next.name
    },
    onChangeMonth = { next -> monthOffset = next },
    onSelectMonthDay = { day ->
      weekOffset = PlanWeekPresenter.weekOffsetForDay(System.currentTimeMillis(), graph.tzOffsetMinutes, day)
      focusedDay = day
      calendarModeName = PlanCalendarMode.WEEK.name
    },
    loadDetail = { eventId -> withContext(Dispatchers.IO) { CalendarReader.readDetail(appContext, eventId) } },
    openEvent = { eventId, beginUtcMs, endUtcMs ->
      // Samsung Calendar ignores a bare events/<id> view and lands on the month: the begin/end extras make it open the event.
      val intent = android.content.Intent(
        android.content.Intent.ACTION_VIEW,
        android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, eventId),
      ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
      beginUtcMs?.let { intent.putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
      endUtcMs?.let { intent.putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, it) }
      runCatching { appContext.startActivity(intent) }
    },
    onAcceptSuggestion = { item ->
      scope.launch {
        val scheduled = graph.safeIo {
          planWeek.scheduleSuggestion(item, System.currentTimeMillis(), UUID.randomUUID().toString())
        }
        if (scheduled != null) graph.offersVersion.update { it + 1 } else context.toastNotSaved()
      }
    },
    onSnoozeSuggestion = { item ->
      scope.launch {
        if (graph.safeIo { planWeek.snoozeSuggestion(item, System.currentTimeMillis()) } == true) {
          snoozeVersion++
        } else {
          context.toastNotSaved()
        }
      }
    },
    onAcceptOffer = decisionsHandler.onConfirm,
    onDeclineOffer = decisionsHandler.onDismiss,
    contentPadding = contentPadding,
  )
}
