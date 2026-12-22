package com.bbpillow.haku

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.platform.map.GoogleMapsPin
import com.bbpillow.haku.platform.map.OfflineDayMap
import com.bbpillow.haku.platform.map.OfflineMaps
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.surface.note.QuickNote
import com.bbpillow.haku.surface.timeline.PlainDayMap
import com.bbpillow.haku.surface.timeline.TimelinePresenter
import com.bbpillow.haku.surface.timeline.TimelineScreen
import com.bbpillow.haku.surface.timeline.TimelineUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val NOT_SAVED = "บันทึกไม่สำเร็จ ลองอีกครั้ง"

/** A change that did not reach the store: the screen still shows the old value, so say why. */
internal fun Context.toastNotSaved() = Toast.makeText(this, NOT_SAVED, Toast.LENGTH_SHORT).show()

@Composable
internal fun TimelineTab(
  graph: AppGraph,
  selected: String?,
  onSelectDay: (String) -> Unit,
  onBack: () -> Unit,
  contentPadding: PaddingValues,
  draft: MutableState<String>? = null,
) {
  var today by remember { mutableStateOf(graph.today(System.currentTimeMillis())) }
  val day = selected ?: today
  val currentSelected by rememberUpdatedState(selected)
  var reload by remember { mutableIntStateOf(0) }
  // recompute today's view whenever the screen returns to foreground, even on the same date
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    var active = false
    val observer = LifecycleEventObserver { _, e ->
      if (e == Lifecycle.Event.ON_RESUME) {
        val nowToday = graph.today(System.currentTimeMillis())
        today = nowToday
        if (active && (currentSelected ?: nowToday) == nowToday) reload++
        active = true
      }
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  val scope = rememberCoroutineScope()
  var state by remember { mutableStateOf<TimelineUiState?>(null) }
  var savingNote by remember { mutableStateOf(false) }
  var noteMessage by remember { mutableStateOf<String?>(null) }
  // the presenter keeps the last deleted line; another day or another change ends the offer to bring it back
  var canUndo by remember { mutableStateOf(false) }
  var message by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(day, today, reload) {
    canUndo = false
    message = null
    if (day == today) {
      try {
        graph.recordSteps()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logFailure("HakuTimeline", "recordSteps failed", e)
      }
    }
    val now = System.currentTimeMillis()
    state = graph.safeIo {
      compose(day)
      timeline.load(day, today, nowUtcMs = now, steps = dailySteps.forDay(day))
    }
  }
  val s = state ?: return
  fun change(undoAfter: Boolean, block: TimelinePresenter.() -> TimelineUiState) {
    scope.launch {
      val next = graph.safeIo { timeline.block() }
      message = if (next == null) NOT_SAVED else null
      if (next != null) {
        state = next
        canUndo = undoAfter
      }
    }
  }
  val context = LocalContext.current
  var mapBroken by remember { mutableStateOf(false) }
  val mapFile by produceState<java.io.File?>(null, s.map) {
    value = s.map?.let { m -> withContext(Dispatchers.IO) { OfflineMaps.fileFor(context, m) } }
  }
  TimelineScreen(
    s,
    onSelectDay = onSelectDay,
    onEdit = { line, text -> change(undoAfter = false) { edit(s, line, text) } },
    onDelete = { line -> change(undoAfter = true) { delete(s, line) } },
    onBack = onBack,
    mapDrawing = { m, mod ->
      val file = mapFile
      if (file != null && !mapBroken) OfflineDayMap(m, file, mod) { mapBroken = true } else PlainDayMap(m, mod)
    },
    onOpenPin = { GoogleMapsPin.open(context, it.lat, it.lon) },
    contentPadding = contentPadding,
    onUndoDelete = if (canUndo) ({ change(undoAfter = false) { undoDelete(s) } }) else null,
    message = message,
    draft = draft?.value.orEmpty(),
    onDraftChange = { draft?.value = it },
    onSaveQuickNote = if (draft != null) ({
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
              if (day != today) onSelectDay(today) else reload++
            }
          }
        }
      }
    }) else null,
    savingNote = savingNote,
    noteMessage = noteMessage,
  )
}
