package com.bbpillow.haku

import java.util.UUID
import com.bbpillow.haku.platform.network.PcConnectController
import com.bbpillow.haku.surface.places.PlacesUiState
import com.bbpillow.haku.surface.places.PlacesScreen
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.DeletedPageHolder
import com.bbpillow.haku.page.DeletedPageSnapshot
import com.bbpillow.haku.page.HakuBlocks
import com.bbpillow.haku.page.attachment.formatImportToast
import com.bbpillow.haku.surface.note.UndoBar
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.index.SearchQueryInput
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.surface.intent.IntentListScreen
import com.bbpillow.haku.surface.intent.IntentListUiState
import com.bbpillow.haku.surface.memory.TransparencyScreen
import com.bbpillow.haku.surface.memory.TransparencyUiState
import com.bbpillow.haku.surface.node.HomeNodeScreen
import com.bbpillow.haku.surface.note.DiaryDaysScreen
import com.bbpillow.haku.surface.note.NotesUiState
import com.bbpillow.haku.surface.note.WorkspaceScreen
import com.bbpillow.haku.surface.note.WorkspaceUiState
import com.bbpillow.haku.surface.meeting.MeetingPhase
import com.bbpillow.haku.surface.meeting.MeetingRecorderUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DAY_MS = 86_400_000L
private const val NOT_FORGOTTEN = "ลบไม่สำเร็จ ข้อมูลยังอยู่ ลองอีกครั้ง"
private const val NOT_ALL_FORGOTTEN = "ลบได้ไม่ครบ กดลืมทุกอย่างอีกครั้งเพื่อลบส่วนที่เหลือ"

enum class NotesSub { DIARY_DAYS, TIMELINE, MEMORY, PLACES, STATS }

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
  onOpenGoals: () -> Unit,
  onForgotEverything: () -> Unit,
  contentPadding: PaddingValues,
  draft: MutableState<String>,
  /** Opens the tasks list; MainShell wires it, default does nothing. */
  onOpenTasks: () -> Unit = {},
  /** Opens the Plan calendar; MainShell wires it, default does nothing. */
  onOpenPlan: () -> Unit = {},
  pagesVersion: Int = 0,
  onNewPage: () -> Unit = {},
  onOpenPage: (String) -> Unit = {},
  onOpenMeeting: () -> Unit = {},
  meetingState: MeetingRecorderUiState? = null,
) {
  var returnToDiaryDays by rememberSaveable { mutableStateOf(false) }
  // the menu and the day list keep their scroll (and open categories) while a sub-page covers them
  val subPages = rememberSaveableStateHolder()
  LaunchedEffect(sub) {
    if (sub == null) {
      returnToDiaryDays = false
      subPages.removeState(NotesSub.DIARY_DAYS)
    }
  }
  val closeTimeline: () -> Unit = {
    if (returnToDiaryDays) {
      returnToDiaryDays = false
      onTimelineDay(null)
      onOpenSub(NotesSub.DIARY_DAYS)
    } else {
      onCloseSub()
    }
  }
  BackHandler(enabled = sub != null) {
    if (sub == NotesSub.TIMELINE) closeTimeline() else onCloseSub()
  }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var resumes by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  var reload by remember { mutableIntStateOf(0) }
  var pendingImportCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
  val pickCategoryFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
    val catId = pendingImportCategoryId
    pendingImportCategoryId = null
    if (catId == null || uris.isEmpty()) return@rememberLauncherForActivityResult
    scope.launch {
      val summary = graph.importFilesToCategory(catId, uris)
      withContext(Dispatchers.Main) {
        Toast.makeText(context, formatImportToast(summary), Toast.LENGTH_SHORT).show()
        if (summary.added > 0) reload++
      }
    }
  }
  var state by remember { mutableStateOf<WorkspaceUiState?>(null) }
  var diaryDaysState by remember { mutableStateOf<NotesUiState?>(null) }
  var query by rememberSaveable { mutableStateOf("") }
  var contentMatchIds by remember { mutableStateOf(emptySet<String>()) }
  LaunchedEffect(query) {
    val q = query.trim()
    if (q.isEmpty()) { contentMatchIds = emptySet(); return@LaunchedEffect }
    delay(250)
    // body text and tags live only in the PAGE index (B3), not in the page list
    contentMatchIds = graph.safeIo {
      searchIndex.search(SearchQueryInput(text = q, limit = 50, levels = setOf(MemoryLevel.PAGE)))
        .mapNotNull { it.memory?.ref?.group }
        .toSet()
    } ?: emptySet()
  }

  LaunchedEffect(meetingState?.phase) {
    if (meetingState?.phase == MeetingPhase.DONE) reload++
  }

  // the app can stay open past midnight with no resume: reload once the local day turns (E2E 18 Dec: card kept Thursday)
  var dayTurn by remember { mutableIntStateOf(0) }
  LaunchedEffect(dayTurn) {
    val local = System.currentTimeMillis() + graph.tzOffsetMinutes * 60_000L
    delay(DAY_MS - local.mod(DAY_MS) + 1_000L)
    dayTurn++
  }

  LaunchedEffect(resumes, reload, sub, pagesVersion, dayTurn) {
    val now = System.currentTimeMillis()
    when (sub) {
      null -> {
        state = graph.safeIo {
          compose(graph.today(now - DAY_MS))
          compose(graph.today(now))
          workspace.load(now)
        }
      }
      NotesSub.DIARY_DAYS -> {
        diaryDaysState = graph.safeIo {
          compose(graph.today(now - DAY_MS))
          compose(graph.today(now))
          notes.load(now)
        }
      }
      else -> Unit
    }
  }

  when (sub) {
    NotesSub.DIARY_DAYS -> {
      val ds = diaryDaysState ?: return
      subPages.SaveableStateProvider(NotesSub.DIARY_DAYS) {
        DiaryDaysScreen(
          days = ds.days,
          onOpenDay = { day ->
            returnToDiaryDays = true
            onTimelineDay(day)
            onOpenSub(NotesSub.TIMELINE)
          },
          onBack = onCloseSub,
          contentPadding = contentPadding,
        )
      }
      return
    }
    NotesSub.TIMELINE -> {
      TimelineTab(
        graph = graph,
        selected = timelineDay,
        onSelectDay = { onTimelineDay(it) },
        onBack = closeTimeline,
        contentPadding = contentPadding,
        draft = draft,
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

  // the page just deleted in the editor stays undoable for 10 s (kept in RAM only, see AppGraph.deletedPages)
  var undoSnapshot by remember { mutableStateOf<DeletedPageSnapshot?>(null) }
  LaunchedEffect(pagesVersion) {
    val snap = graph.deletedPages.peekFresh(System.currentTimeMillis())
    undoSnapshot = snap
    if (snap != null) {
      delay((snap.deletedAtUtcMs + DeletedPageHolder.WINDOW_MS - System.currentTimeMillis()).coerceAtLeast(0L))
      graph.deletedPages.expire(snap.page.id)
      undoSnapshot = null
    }
  }
  Box(Modifier.fillMaxSize()) {
  subPages.SaveableStateProvider("menu") {
    WorkspaceScreen(
      state = s,
      query = query,
      onQueryChange = { query = it },
      contentMatchIds = contentMatchIds,
      // today = the JOURNAL page (one per day, made on first open); the diary timeline stays under "บันทึกประจำวัน"
      onOpenTodayTimeline = {
        scope.launch {
          val now = System.currentTimeMillis()
          val id = graph.safeIo { HakuBlocks.openJournal(pages, graph.today(now), now) { UUID.randomUUID().toString() }.id }
          if (id == null) context.toastNotSaved() else onOpenPage(id)
        }
      },
      onOpenDiaryList = { onOpenSub(NotesSub.DIARY_DAYS) },
      onOpenPage = onOpenPage,
      onNewPage = onNewPage,
      onNewPageInCategory = { categoryId ->
        scope.launch {
          val created = graph.safeIo { workspace.createPageInCategory(categoryId, System.currentTimeMillis()) }
          if (created == null) context.toastNotSaved() else onOpenPage(created.id)
        }
      },
      onCreateCategory = { name ->
        scope.launch {
          val created = graph.safeIo { workspace.createCategory(name, System.currentTimeMillis()) }
          if (created == null) context.toastNotSaved() else reload++
        }
      },
      onRenameCategory = { categoryId, newName ->
        scope.launch {
          // the index text of every page below the category holds its name, so those pages are reindexed
          val affected = graph.safeIo { if (workspace.renameCategory(categoryId, newName)) workspace.pageIdsUnderCategory(categoryId) else null }
          if (affected == null) context.toastNotSaved() else {
            affected.forEach(graph::schedulePageReindex)
            reload++
          }
        }
      },
      onDeleteCategory = { categoryId ->
        scope.launch {
          val ok = graph.safeIo { workspace.deleteCategory(categoryId) } == true
          if (!ok) context.toastNotSaved() else reload++
        }
      },
      onOpenTasks = onOpenTasks,
      onOpenPlan = onOpenPlan,
      onOpenMemory = { onOpenSub(NotesSub.MEMORY) },
      onOpenPlaces = { onOpenSub(NotesSub.PLACES) },
      onOpenStats = { onOpenSub(NotesSub.STATS) },
      onOpenSettings = onOpenSettings,
      onOpenGoals = onOpenGoals,
      contentPadding = contentPadding,
      onOpenMeeting = onOpenMeeting,
      meetingState = meetingState,
      onAddFilesToCategory = { categoryId ->
        pendingImportCategoryId = categoryId
        pickCategoryFiles.launch(CATEGORY_IMPORT_TYPES)
      },
    )
  }
  undoSnapshot?.let {
    UndoBar(
      message = "ลบหน้าแล้ว",
      actionLabel = "ยกเลิก",
      onAction = {
        scope.launch {
          val taken = graph.deletedPages.take(System.currentTimeMillis())
          undoSnapshot = null
          if (taken != null) {
            val ok = graph.safeIo { graph.deletedPages.restore(taken, pages); true } == true
            if (ok) {
              graph.schedulePageReindex(taken.page.id)
              reload++
            } else {
              graph.deletedPages.hold(taken)
              context.toastNotSaved()
            }
          }
        }
      },
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(bottom = contentPadding.calculateBottomPadding() + 8.dp, start = 20.dp, end = 20.dp),
    )
  }
  }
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
  // "forget everything" does not wait for the PC: say so here if it could not be told
  val pcState by graph.pcConnect.state.collectAsState()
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
    message = message ?: pcState.error?.takeIf { it == PcConnectController.UNPAIR_NOT_TOLD },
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
