package com.bbpillow.haku.surface.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.ConfirmDialog
import com.bbpillow.haku.surface.components.DatePill
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.components.TimelineRow
import com.bbpillow.haku.surface.components.timelineBadge
import com.bbpillow.haku.surface.note.QuickNote
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/**
 * Screen 2 of haku-mockup.html (asset C1-C3): date strip, BE header, mini map of the day's stops, the day's diary lines. Tap a line to edit or
 * delete it. State-hoisted: the caller owns [state] (from TimelinePresenter) and applies the callbacks.
 */
@Composable
fun TimelineScreen(
  state: TimelineUiState,
  onSelectDay: (String) -> Unit,
  onEdit: (TimelineLine, String) -> Unit,
  onDelete: (TimelineLine) -> Unit,
  onBack: () -> Unit,
  mapDrawing: @Composable (TimelineMapState, Modifier) -> Unit = { m, mod -> PlainDayMap(m, mod) },
  onOpenPin: ((TimelineMapPoint) -> Unit)? = null,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  /** The line just deleted can come back; null = nothing to undo. */
  onUndoDelete: (() -> Unit)? = null,
  /** A save or delete that failed, in Thai; null = nothing to say. */
  message: String? = null,
  draft: String = "",
  onDraftChange: (String) -> Unit = {},
  onSaveQuickNote: (() -> Unit)? = null,
  savingNote: Boolean = false,
  noteMessage: String? = null,
) {
  var editing by remember { mutableStateOf<TimelineLine?>(null) }
  var deleting by remember { mutableStateOf<TimelineLine?>(null) }

  LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    item { BackTitle("บันทึกประจำวัน", onBack = onBack, eyebrow = state.header) }
    item { DateStrip(state, onSelectDay) }
    // quick notes always go to today's diary, so the box shows only on today
    if (onSaveQuickNote != null && state.day == state.today) {
      item(key = "quick_note") {
        QuickNoteBox(
          draft = draft,
          onDraftChange = onDraftChange,
          onSaveQuickNote = onSaveQuickNote,
          savingNote = savingNote,
          noteMessage = noteMessage,
        )
      }
    }
    if (message != null || onUndoDelete != null) {
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              message ?: "ลบรายการแล้ว",
              style = MaterialTheme.typography.bodyMedium,
              color = if (message != null) HakuColors.OrangeInk else HakuColors.Ink,
              modifier = Modifier.weight(1f),
            )
            onUndoDelete?.let { CapsuleButton("เลิกทำ", it, outline = true, onClickLabel = "เอารายการที่ลบกลับมา") }
          }
        }
      }
    }
    val map = state.map
    if (map != null) {
      item { TimelineMiniMap(map, Modifier.padding(top = 4.dp), mapDrawing, onOpenPin) }
    } else {
      val message = when (state.mapEmpty) {
        TimelineMapEmpty.CAPTURE_OFF -> "การบันทึกตำแหน่งปิดอยู่ แผนที่จึงยังไม่มีจุด"
        TimelineMapEmpty.NO_STAYS, null -> if (state.day == state.today) "วันนี้ยังไม่มีการเดินทางที่บันทึกไว้" else "วันนั้นไม่มีการเดินทางที่บันทึกไว้"
      }
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          Text(message, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
        }
      }
    }
    state.movement?.let { movement ->
      item(key = "day_movement") {
        DayMovementCard(movement, Modifier.padding(top = 4.dp))
      }
    }
    // stops come from rows, so a map with no rows can only be the stay in progress
    if (state.lines.isEmpty() && map != null) {
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          Text("Haku จะเขียนบันทึกเมื่อคุณออกจากที่นี่", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
        }
      }
    }
    val (mine, logged) = state.lines.partition { it.isUserWritten }
    lineGroup("จดให้แล้ว", "จากตำแหน่ง ปฏิทิน แจ้งเตือน", logged) { editing = it }
    lineGroup("ที่ฉันเขียน", "แตะรายการเพื่อแก้หรือลบ", mine) { editing = it }
  }

  editing?.let { line ->
    EditLineDialog(
      line,
      onSave = { onEdit(line, it); editing = null },
      onDelete = { deleting = line; editing = null },
      onDismiss = { editing = null },
    )
  }
  deleting?.let { line ->
    ConfirmDialog(
      title = "ลบรายการนี้?",
      message = "ลบแล้ว Haku จะจำไว้ และจะไม่เขียนรายการนี้ขึ้นมาอีก",
      confirmText = "ลบ",
      onConfirm = { onDelete(line); deleting = null },
      onDismiss = { deleting = null },
    )
  }
}

private fun LazyListScope.lineGroup(title: String, subtitle: String, lines: List<TimelineLine>, onEdit: (TimelineLine) -> Unit) {
  if (lines.isEmpty()) return
  item(key = "group/$title") {
    Column(Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp)) {
      Text("$title · ${lines.size}", style = MaterialTheme.typography.labelMedium, color = HakuColors.Ink)
      Text(subtitle, style = MaterialTheme.typography.labelSmall, color = HakuColors.Muted)
    }
  }
  items(lines, key = { l -> "${l.memoryDay}/${l.recordId}" }) { line ->
    val dot = line.mapNumber?.let { mapDot(it) } ?: HakuColors.Grey
    TimelineRow(line.time, line.text, dot, line.provenance.timelineBadge(), onClick = { onEdit(line) }, marker = line.mapNumber)
  }
}

@Composable
private fun DateStrip(state: TimelineUiState, onSelectDay: (String) -> Unit, modifier: Modifier = Modifier) {
  val selected = state.dates.indexOfFirst { it.day == state.day }.takeIf { it >= 0 } ?: state.dates.lastIndex
  val list = androidx.compose.foundation.lazy.rememberLazyListState((selected - 4).coerceAtLeast(0))
  LazyRow(modifier.fillMaxWidth(), state = list, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    items(state.dates, key = { it.day }) { d ->
      DatePill(d.weekday, d.dayOfMonth, d.day == state.day, onClick = { onSelectDay(d.day) })
    }
  }
}

/** Asset C2: text field, primary dark "บันทึก", outlined "ลบ" (which then asks for confirmation). */
@Composable
private fun EditLineDialog(line: TimelineLine, onSave: (String) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
  var text by remember(line) { mutableStateOf(line.text) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("แก้ไขรายการ ${line.time}", style = MaterialTheme.typography.titleMedium) },
    text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodyMedium) },
    confirmButton = { CapsuleButton("บันทึก", { onSave(text) }) },
    dismissButton = { CapsuleButton("ลบ", onDelete, outline = true) },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun QuickNoteBox(
  draft: String,
  onDraftChange: (String) -> Unit,
  onSaveQuickNote: () -> Unit,
  savingNote: Boolean,
  noteMessage: String?,
) {
  val canSave = !savingNote && QuickNote.clean(draft) != null
  val submit = { if (canSave) onSaveQuickNote() }
  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      OutlinedTextField(
        value = draft,
        onValueChange = { onDraftChange(it.take(QuickNote.MAX_CHARS)) },
        modifier = Modifier.weight(1f),
        placeholder = { Text("จดอะไรสั้น ๆ…", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = HakuColors.Ink),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = HakuColors.Ink,
          unfocusedBorderColor = HakuColors.Line,
        ),
      )
      CapsuleButton(
        text = "จด",
        onClick = submit,
        enabled = canSave,
      )
    }
    if (noteMessage != null) {
      val isError = noteMessage.contains("ไม่สำเร็จ") || noteMessage.contains("ไม่ได้")
      Text(
        text = noteMessage,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) HakuColors.RedInk else HakuColors.Muted,
        modifier = Modifier.padding(top = 8.dp),
      )
    }
  }
}
