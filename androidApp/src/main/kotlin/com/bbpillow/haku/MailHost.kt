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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.bbpillow.haku.mail.ImportantMailRecord
import com.bbpillow.haku.mail.MailDraftKind
import com.bbpillow.haku.mail.MailDrafts
import com.bbpillow.haku.platform.notify.TaskReminderWorker
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.surface.mail.ImportantMailCard
import com.bbpillow.haku.surface.mail.MailDayScreen
import com.bbpillow.haku.surface.mail.MailDraftSheet
import com.bbpillow.haku.surface.mail.MailDraftState
import com.bbpillow.haku.surface.tasks.TaskDraft
import com.bbpillow.haku.thinking.ChatBackendKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val DAY_MS = 86_400_000L
private const val MAX_DAY_OFFSET = 7

/** What the Home mail card shows; [hasHistory] keeps its link when only earlier days have mail. */
internal data class TodayMail(val mails: List<ImportantMailRecord>, val hasHistory: Boolean)

/** Null until first read. Home waits for it, so the card's height is there when the list restores its scroll position. */
@Composable
internal fun rememberTodayMail(graph: AppGraph, version: Int): TodayMail? {
  val mailsVersion by graph.mailsVersion.collectAsState()
  var loaded by remember { mutableStateOf<TodayMail?>(null) }
  LaunchedEffect(version, mailsVersion) {
    val now = System.currentTimeMillis()
    val startUtc = graph.dayStartUtcMs(now)
    val fresh = graph.safeIo {
      importantMails.purgeExpired(now)
      TodayMail(importantMails.ofDay(startUtc, startUtc + DAY_MS), importantMails.active(now).isNotEmpty())
    }
    loaded = fresh ?: loaded ?: TodayMail(emptyList(), false) // a failed read must not hold Home back
  }
  return loaded
}

/** Wires user actions and foreground Nano classification on Home. */
@Composable
internal fun MailCard(
  graph: AppGraph,
  today: TodayMail,
  version: Int,
  onOpenAll: () -> Unit,
  onOpenTask: (String) -> Unit,
  onTasksChanged: () -> Unit,
) {
  val (mails, hasHistory) = today
  val actions = rememberMailActions(graph, onOpenTask, onTasksChanged)

  // keyed on the newest mail, not on what is pending: storing one batch must not cancel the next
  LaunchedEffect(version, mails.maxOfOrNull { it.capturedUtcMs }) {
    if (graph.safeIo { importantMails.unclassified(1).isEmpty() } != false) return@LaunchedEffect
    if (!isNanoActive(graph)) return@LaunchedEffect
    classifyPending(graph) { prompt -> mailModelText(graph, prompt, gemmaFallback = false) }
  }

  if (mails.isEmpty() && !hasHistory) return

  val now = System.currentTimeMillis()
  val todayDay = graph.today(now)
  val tomorrowDay = graph.today(now + DAY_MS)

  ImportantMailCard(
    mails = mails,
    todayDay = todayDay,
    tomorrowDay = tomorrowDay,
    addedTaskIds = actions.addedTaskIds,
    onOpenAll = onOpenAll,
    onOpenMail = actions::openMail,
    onAddTask = actions::addTask,
    onDelegate = actions::delegate,
    onDraftReply = { actions.startDraft(it, MailDraftKind.REPLY) },
    onDraftWork = { actions.startDraft(it, MailDraftKind.WORK) },
    onDismiss = actions::dismiss,
  )
}

/** Full-screen host for [MailDayScreen], running Nano or Gemma classification while open. */
@Composable
internal fun MailDayHost(
  graph: AppGraph,
  onOpenTask: (String) -> Unit,
  onTasksChanged: () -> Unit,
  onBack: () -> Unit,
) {
  val mailsVersion by graph.mailsVersion.collectAsState()
  var dayOffset by rememberSaveable { mutableIntStateOf(0) }
  var mails by remember { mutableStateOf<List<ImportantMailRecord>>(emptyList()) }
  var isClassifying by remember { mutableStateOf(false) }
  val actions = rememberMailActions(graph, onOpenTask, onTasksChanged)

  val now = remember(dayOffset, mailsVersion) { System.currentTimeMillis() }
  val todayStartUtc = graph.dayStartUtcMs(now)
  val selectedStartUtc = todayStartUtc - dayOffset * DAY_MS
  val selectedDay = graph.today(selectedStartUtc)
  val todayDay = graph.today(todayStartUtc)
  val tomorrowDay = graph.today(todayStartUtc + DAY_MS)

  LaunchedEffect(dayOffset, mailsVersion) {
    val currentNow = System.currentTimeMillis()
    val startUtc = graph.dayStartUtcMs(currentNow) - dayOffset * DAY_MS
    mails = graph.safeIo {
      importantMails.purgeExpired(currentNow)
      importantMails.ofDay(startUtc, startUtc + DAY_MS)
    }.orEmpty()
  }

  // once per visit, all days: changing the day or storing a batch must not cancel a model that is loading
  LaunchedEffect(Unit) {
    if (graph.safeIo { importantMails.unclassified(1).isEmpty() } != false) return@LaunchedEffect
    val backend = mailChatBackend(graph)
    if (backend.decision.kind == ChatBackendKind.NONE) return@LaunchedEffect
    isClassifying = true
    try {
      when (backend.decision.kind) {
        ChatBackendKind.LITERT -> graph.warmth.use {
          classifyPending(graph) { prompt -> mailModelText(graph, prompt, gemmaFallback = false) }
        }
        ChatBackendKind.GEMINI_NANO -> classifyPending(graph) { prompt -> mailModelText(graph, prompt, gemmaFallback = false) }
        ChatBackendKind.NONE -> Unit
      }
    } finally {
      isClassifying = false
    }
  }

  MailDayScreen(
    selectedDay = selectedDay,
    todayDay = todayDay,
    tomorrowDay = tomorrowDay,
    canGoPrev = dayOffset < MAX_DAY_OFFSET,
    canGoNext = dayOffset > 0,
    onPrevDay = { if (dayOffset < MAX_DAY_OFFSET) dayOffset++ },
    onNextDay = { if (dayOffset > 0) dayOffset-- },
    mails = mails,
    isClassifying = isClassifying,
    addedTaskIds = actions.addedTaskIds,
    onOpenMail = actions::openMail,
    onAddTask = actions::addTask,
    onDelegate = actions::delegate,
    onDraftReply = { actions.startDraft(it, MailDraftKind.REPLY) },
    onDraftWork = { actions.startDraft(it, MailDraftKind.WORK) },
    onDismiss = actions::dismiss,
    onBack = onBack,
    contentPadding = FullScreenPadding,
  )
}

private class MailActionsState(
  private val graph: AppGraph,
  private val context: android.content.Context,
  private val scope: kotlinx.coroutines.CoroutineScope,
  private val onOpenTask: (String) -> Unit,
  private val onTasksChanged: () -> Unit,
) {
  var addedTaskIds by mutableStateOf<Set<String>>(emptySet())
    private set
  var draftTarget by mutableStateOf<Pair<ImportantMailRecord, MailDraftKind>?>(null)
    private set
  var draftState by mutableStateOf<MailDraftState>(MailDraftState.Loading)
    private set
  private var draftJob: Job? = null

  fun openMail(mail: ImportantMailRecord) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(mail.packageName)
    if (launchIntent != null) {
      runCatching { context.startActivity(launchIntent) }
        .onFailure { Toast.makeText(context, "ไม่พบแอป ${mail.appName}", Toast.LENGTH_SHORT).show() }
    } else {
      Toast.makeText(context, "ไม่พบแอป ${mail.appName}", Toast.LENGTH_SHORT).show()
    }
  }

  fun addTask(mail: ImportantMailRecord) {
    saveMailAsTask(mail) {
      Toast.makeText(context, "เพิ่มเป็นงานแล้ว", Toast.LENGTH_SHORT).show()
    }
  }

  fun delegate(mail: ImportantMailRecord) {
    saveMailAsTask(mail) { taskId -> onOpenTask(taskId) }
  }

  private fun saveMailAsTask(mail: ImportantMailRecord, onSaved: (String) -> Unit) {
    if (mail.id in addedTaskIds) return
    addedTaskIds = addedTaskIds + mail.id // before the write: a second tap must not save a second task
    // graph.scope: leaving the screen must not stop between saving the task and hiding the mail
    graph.scope.launch(Dispatchers.Main) {
      val saved = graph.safeIo {
        tasksPresenter.saveAndGet(null, TaskDraft(title = mail.subject, dueDay = mail.dueDay, important = false))
      }
      if (saved != null) {
        // now a task: the row shows "added" until the next reload, then stays gone
        graph.safeIo { importantMails.dismiss(mail.id) }
        TaskReminderWorker.sync(context)
        HakuWidget.refresh(context)
        graph.offersVersion.update { it + 1 }
        onTasksChanged()
        onSaved(saved.id)
      } else {
        addedTaskIds = addedTaskIds - mail.id
        Toast.makeText(context, "เพิ่มงานไม่สำเร็จ ลองอีกครั้ง", Toast.LENGTH_SHORT).show()
      }
    }
  }

  fun dismiss(mail: ImportantMailRecord) {
    graph.scope.launch(Dispatchers.Main) {
      graph.safeIo { importantMails.dismiss(mail.id) }
      graph.mailsVersion.update { it + 1 }
    }
  }

  fun startDraft(mail: ImportantMailRecord, kind: MailDraftKind) {
    draftJob?.cancel()
    draftTarget = mail to kind
    draftState = MailDraftState.Loading
    draftJob = scope.launch {
      val plan = mailChatBackend(graph)
      if (plan.decision.kind == ChatBackendKind.NONE) {
        draftState = MailDraftState.NoModel(
          plan.decision.errorMessage ?: "ยังไม่มีโมเดลในเครื่อง ต้องมีโมเดลก่อนถึงจะให้ Haku ร่างให้ได้",
        )
        return@launch
      }
      val raw = mailModelText(graph, MailDrafts.prompt(kind, mail))
      val cleaned = raw?.let(MailDrafts::clean)
      draftState = if (cleaned != null) {
        MailDraftState.Ready(cleaned)
      } else {
        MailDraftState.Error("ร่างไม่สำเร็จ ลองใหม่อีกครั้ง")
      }
    }
  }

  fun closeDraft() {
    draftJob?.cancel()
    draftJob = null
    draftTarget = null
  }
}

@Composable
private fun rememberMailActions(
  graph: AppGraph,
  onOpenTask: (String) -> Unit,
  onTasksChanged: () -> Unit,
): MailActionsState {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val currentOnOpenTask by rememberUpdatedState(onOpenTask)
  val currentOnTasksChanged by rememberUpdatedState(onTasksChanged)
  val state = remember(graph, context, scope) {
    MailActionsState(
      graph = graph,
      context = context,
      scope = scope,
      onOpenTask = { currentOnOpenTask(it) },
      onTasksChanged = { currentOnTasksChanged() },
    )
  }

  DisposableEffect(state) {
    onDispose { state.closeDraft() }
  }

  state.draftTarget?.let { (mail, kind) ->
    MailDraftSheet(
      mail = mail,
      kind = kind,
      state = state.draftState,
      addedAsTask = mail.id in state.addedTaskIds,
      onRegenerate = { state.startDraft(mail, kind) },
      onOpenMail = { state.openMail(mail) },
      onAddTask = { state.addTask(mail) },
      onDismiss = state::closeDraft,
    )
  }

  return state
}
