package com.bbpillow.haku.surface.note

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ScreenTitle
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/** Notes hub tab: quick note input, sub-page shortcuts, and recent diary days. State-hoisted. */
@Composable
fun NotesScreen(
  state: NotesUiState,
  onSaveQuickNote: (String) -> Unit,
  onOpenTodayTimeline: () -> Unit,
  onOpenMemory: () -> Unit,
  onOpenStats: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenDay: (String) -> Unit,
  modifier: Modifier = Modifier,
  savingNote: Boolean = false,
  noteMessage: String? = null,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var draft by remember { mutableStateOf("") }
  val canSave = !savingNote && QuickNote.clean(draft) != null
  val submit = {
    if (canSave) {
      onSaveQuickNote(draft)
      draft = ""
    }
  }

  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = contentPadding,
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item { ScreenTitle("โน้ต") }

    item {
      SurfaceCard(Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.take(QuickNote.MAX_CHARS) },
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
            color = if (isError) HakuColors.OrangeInk else HakuColors.Muted,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
      }
    }

    item { SectionLabel("หน้า") }
    item {
      SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
        PageShortcutRow(HakuIcons.Book, "บันทึกประจำวัน", "เปิดดูและแก้บันทึกของวันนี้", onOpenTodayTimeline)
        PageShortcutRow(HakuIcons.Grid, "ความจำของ Haku", "สิ่งที่จำ การเชื่อมต่อ ส่งออก และลืมข้อมูล", onOpenMemory)
        PageShortcutRow(HakuIcons.Chart, "สรุปสัปดาห์", "สถิติจากข้อมูลที่บันทึกไว้จริง", onOpenStats)
        PageShortcutRow(HakuIcons.Settings, "ตั้งค่า", "AI ในเครื่อง คำลงท้าย สรุป และความเป็นส่วนตัว", onOpenSettings, divider = false)
      }
    }

    item { SectionLabel("วันล่าสุด") }
    item {
      SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
        state.days.forEachIndexed { index, row ->
          DaySummaryRow(
            row = row,
            onClick = { onOpenDay(row.day) },
            divider = index < state.days.lastIndex,
          )
        }
      }
    }
  }
}

@Composable
private fun PageShortcutRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  divider: Boolean = true,
) {
  Column(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(icon, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(18.dp))
    }
    if (divider) HorizontalDivider(color = HakuColors.Line)
  }
}

@Composable
private fun DaySummaryRow(
  row: NoteDayRow,
  onClick: () -> Unit,
  divider: Boolean,
) {
  Column(Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 52.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(row.dateLabel, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink, modifier = Modifier.weight(1f))
        if (row.lineCount > 0) {
          Text("${row.lineCount} รายการ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
        Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(18.dp))
      }
      Text(
        text = row.preview ?: "ยังไม่มีบันทึก",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (divider) HorizontalDivider(color = HakuColors.Line)
  }
}
