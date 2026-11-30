package com.bbpillow.haku

import com.bbpillow.haku.surface.places.PlacesUiState
import com.bbpillow.haku.surface.places.PlacesScreen
import android.widget.Toast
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
import com.bbpillow.haku.surface.note.NoteSearchHit
import com.bbpillow.haku.surface.note.NotesScreen
import com.bbpillow.haku.surface.note.NotesUiState
import com.bbpillow.haku.surface.note.QuickNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DAY_MS = 86_400_000L
private const val NOT_FORGOTTEN = "ลบไม่สำเร็จ ข้อมูลยังอยู่ ลองอีกครั้ง"
private const val NOT_ALL_FORGOTTEN = "ลบได้ไม่ครบ กดลืมทุกอย่างอีกครั้งเพื่อลบส่วนที่เหลือ"

enum class NotesSub { TIMELINE, MEMORY, PLACES, STATS }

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
  draft: MutableState<String>,
  /** Opens the tasks list; MainShell wires it, default does nothing. */
  onOpenTasks: () -> Unit = {},
  /** Opens the Plan calendar; MainShell wires it, default does nothing. */
  onOpenPlan: () -> Unit = {},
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
  var query by rememberSaveable { mutableStateOf("") }
  var hits by remember { mutableStateOf<List<NoteSearchHit>>(emptyList()) }

  LaunchedEffect(resumes, reload, sub) {
    if (sub != null) return@LaunchedEffect
    val now = System.currentTimeMillis()
    state = graph.safeIo {
      compose(graph.today(now - DAY_MS))
      compose(graph.today(now))
      notes.load(now)
    } ?: state
  }

  LaunchedEffect(query, reload) {
    hits = if (query.isBlank()) emptyList() else graph.safeIo { notes.search(query, System.currentTimeMillis()) }.orEmpty()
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
    NotesSub.PLACES -> {
      PlacesSubHost(graph, onBack = onCloseSub, contentPadding = contentPadding)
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
    onOpenPlaces = { onOpenSub(NotesSub.PLACES) },
    onOpenStats = { onOpenSub(NotesSub.STATS) },
    onOpenSettings = onOpenSettings,
    onOpenDay = { day ->
      onTimelineDay(day)
      onOpenSub(NotesSub.TIMELINE)
    },
    savingNote = savingNote,
    noteMessage = noteMessage,
    contentPadding = contentPadding,
    query = query,
    onQueryChange = { query = it },
    hits = hits,
    onOpenTasks = onOpenTasks,
    onOpenPlan = onOpenPlan,
  )
}

@Composable
private fun PlacesSubHost(graph: AppGraph, onBack: () -> Unit, contentPadding: PaddingValues) {
  val scope = rememberCoroutineScope()
  var state by remember { mutableStateOf<PlacesUiState?>(null) }
  var message by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(Unit) { state = graph.safeIo { placeNames.load(System.currentTimeMillis()) } }
  val s = state ?: return
  PlacesScreen(
    s,
    onRename = { id, name, category ->
      scope.launch {
        val next = graph.safeIo {
          if (placeNames.rename(id, name, category, profile.load().style)) placeNames.load(System.currentTimeMillis()) else null
        }
        message = if (next == null) NOT_SAVED else null
        state = next ?: state
      }
    },
    onLifeArea = { id, area ->
      scope.launch {
        val next = graph.safeIo { if (placeNames.setLifeArea(id, area)) placeNames.load(System.currentTimeMillis()) else null }
        message = if (next == null) NOT_SAVED else null
        state = next ?: state
      }
    },
    onBack = onBack,
    message = message,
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
  var message by remember { mutableStateOf<String?>(null) }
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
        onCancel = { item -> scope.launch { list = graph.safeIo { intentList.cancel(item.id) } ?: list.also { context.toastNotSaved() } } },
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
      val text = graph.safeIo { transparency.exportMarkdown() }
      val written = text != null && withContext(Dispatchers.IO) {
        // the place the user picked can be gone, full or refuse writing (a cloud drive offline)
        runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null }.getOrDefault(false)
      }
      message = if (written) null else "ส่งออกไม่สำเร็จ ลองเลือกที่เก็บอื่น"
      if (written) Toast.makeText(context, "ส่งออกแล้ว", Toast.LENGTH_SHORT).show()
    }
  }
  val s = state ?: return
  // a delete that failed must never look done (PDPA s.33): the page keeps the old rows and says so
  fun change(failed: String = NOT_SAVED, block: suspend () -> TransparencyUiState?) {
    scope.launch {
      val next = block()
      message = if (next == null) failed else null
      state = next ?: state
    }
  }
  TransparencyScreen(
    s,
    onForget = { fact -> change(NOT_FORGOTTEN) { graph.safeIo { transparency.forget(fact) } } },
    onBack = onBack,
    onForgetCategory = { slug -> change(NOT_FORGOTTEN) { graph.safeIo { transparency.forgetCategory(slug) } } },
    onForgetEverything = {
      change(NOT_ALL_FORGOTTEN) {
        onForgotEverything()
        graph.forgetEverything()
      }
    },
    onAddStanding = { text -> change { graph.safeIo { transparency.addStanding(text) } } },
    onDeleteStanding = { item -> change(NOT_FORGOTTEN) { graph.safeIo { transparency.deleteStanding(item.id) } } },
    onResumeLine = { line -> change { graph.safeIo { transparency.resumeLine(line.typeKey) } } },
    message = message,
    onExport = { picker.launch("haku-memory.md") },
    onOpenPlus = onOpenPlus,
    onOpenHomeNode = { nodeOpen = true },
    onOpenSettings = onOpenSettings,
    onOpenIntentions = { intentsOpen = true },
    contentPadding = contentPadding,
    // debug builds only (release DemoTools draws nothing)
    headerAction = { DemoSeedButton(graph, { scope.launch { graph.safeIo { transparency.load() }?.let { state = it } } }) },
  )
}
