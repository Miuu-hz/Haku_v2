package com.bbpillow.haku

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.surface.intent.IntentListScreen
import com.bbpillow.haku.surface.intent.IntentListUiState
import com.bbpillow.haku.surface.memory.TransparencyScreen
import com.bbpillow.haku.surface.memory.TransparencyUiState
import com.bbpillow.haku.surface.node.HomeNodeScreen
import com.bbpillow.haku.surface.note.NotesScreen
import com.bbpillow.haku.surface.note.NotesUiState
import com.bbpillow.haku.surface.note.QuickNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DAY_MS = 86_400_000L

enum class NotesSub { TIMELINE, MEMORY, STATS }

@Composable
internal fun NotesTab(
  graph: AppGraph,
  sub: NotesSub?,
  timelineDay: String?,
  onTimelineDay: (String?) -> Unit,
  onOpenSub: (NotesSub) -> Unit,
  onCloseSub: () -> Unit,
  onOpenPlus: () -> Unit,
  onOpenSettings: () -> Unit,
  onForgotEverything: () -> Unit,
  contentPadding: PaddingValues,
  draft: MutableState<String> = rememberSaveable { mutableStateOf("") },
) {
  BackHandler(enabled = sub != null) { onCloseSub() }
  val context = LocalContext.current
  var resumes by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  var reload by remember { mutableIntStateOf(0) }
  var state by remember { mutableStateOf<NotesUiState?>(null) }
  var savingNote by remember { mutableStateOf(false) }
  var noteMessage by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(resumes, reload, sub) {
    if (sub != null) return@LaunchedEffect
    val now = System.currentTimeMillis()
    state = graph.safeIo {
      compose(graph.today(now - DAY_MS))
      compose(graph.today(now))
      notes.load(now)
    } ?: state
  }

  when (sub) {
    NotesSub.TIMELINE -> {
      TimelineTab(
        graph = graph,
        selected = timelineDay,
        onSelectDay = { onTimelineDay(it) },
        onBack = onCloseSub,
        contentPadding = contentPadding,
      )
      return
    }
    NotesSub.MEMORY -> {
      MemorySubHost(
        graph = graph,
        onOpenPlus = onOpenPlus,
        onOpenSettings = onOpenSettings,
        onForgotEverything = onForgotEverything,
        onBack = onCloseSub,
        contentPadding = contentPadding,
      )
      return
    }
    NotesSub.STATS -> {
      StatsTab(
        graph = graph,
        onOpenPlus = onOpenPlus,
        onBack = onCloseSub,
        contentPadding = contentPadding,
      )
      return
    }
    null -> Unit
  }

  val s = state ?: return
  NotesScreen(
    state = s,
    draft = draft.value,
    onDraftChange = { draft.value = it },
    onSaveQuickNote = {
      val submitted = draft.value
      if (!savingNote && QuickNote.clean(submitted) != null) {
        savingNote = true
        noteMessage = null
        graph.scope.launch {
          val ok = HakuWidget.saveNote(context, submitted)
          withContext(Dispatchers.Main) {
            savingNote = false
            noteMessage = if (ok) "จดแล้ว" else "จดไม่สำเร็จ ลองอีกครั้ง"
            if (ok) {
              if (draft.value == submitted) draft.value = ""
              reload++
            }
          }
        }
      }
    },
    onOpenTodayTimeline = {
      onTimelineDay(null)
      onOpenSub(NotesSub.TIMELINE)
    },
    onOpenMemory = { onOpenSub(NotesSub.MEMORY) },
    onOpenStats = { onOpenSub(NotesSub.STATS) },
    onOpenSettings = onOpenSettings,
    onOpenDay = { day ->
      onTimelineDay(day)
      onOpenSub(NotesSub.TIMELINE)
    },
    savingNote = savingNote,
    noteMessage = noteMessage,
    contentPadding = contentPadding,
  )
}

@Composable
private fun MemorySubHost(
  graph: AppGraph,
  onOpenPlus: () -> Unit,
  onOpenSettings: () -> Unit,
  onForgotEverything: () -> Unit,
  onBack: () -> Unit,
  contentPadding: PaddingValues,
) {
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  var intentsOpen by rememberSaveable { mutableStateOf(false) }
  var nodeOpen by rememberSaveable { mutableStateOf(false) }

  BackHandler(enabled = intentsOpen) { intentsOpen = false }
  BackHandler(enabled = !intentsOpen && nodeOpen) { nodeOpen = false }

  if (intentsOpen) {
    var list by remember { mutableStateOf<IntentListUiState?>(null) }
    LaunchedEffect(Unit) { list = graph.safeIo { intentList.load() } }
    list?.let { l ->
      IntentListScreen(
        l,
        onCancel = { item -> scope.launch { graph.safeIo { intentList.cancel(item.id) }?.let { list = it } } },
        onBack = { intentsOpen = false },
        contentPadding = contentPadding,
      )
    }
    return
  }

  if (nodeOpen) {
    HomeNodeScreen(onBack = { nodeOpen = false }, contentPadding = contentPadding)
    return
  }

  var state by remember { mutableStateOf<TransparencyUiState?>(null) }
  LaunchedEffect(Unit) { state = graph.safeIo { transparency.load() } }
  // SAF: the user picks where the file goes; nothing is sent anywhere (not egress)
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
    if (uri != null) scope.launch {
      val text = graph.safeIo { transparency.exportMarkdown() } ?: return@launch
      withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } }
    }
  }
  val s = state ?: return
  TransparencyScreen(
    s,
    onForget = { fact -> scope.launch { graph.safeIo { transparency.forget(fact) }?.let { state = it } } },
    onForgetCategory = { slug -> scope.launch { graph.safeIo { transparency.forgetCategory(slug) }?.let { state = it } } },
    onForgetEverything = {
      scope.launch {
        onForgotEverything()
        graph.safeIo { transparency.forgetEverything() }?.let { state = it }
      }
    },
    onExport = { picker.launch("haku-memory.md") },
    onOpenPlus = onOpenPlus,
    onOpenHomeNode = { nodeOpen = true },
    onOpenSettings = onOpenSettings,
    onOpenIntentions = { intentsOpen = true },
    contentPadding = contentPadding,
    onBack = onBack,
    // debug builds only (release DemoTools draws nothing)
    headerAction = { DemoSeedButton(graph, { scope.launch { graph.safeIo { transparency.load() }?.let { state = it } } }) },
  )
}
