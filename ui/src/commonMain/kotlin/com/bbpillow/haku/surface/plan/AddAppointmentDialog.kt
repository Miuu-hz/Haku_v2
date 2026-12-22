package com.bbpillow.haku.surface.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.tasks.DueDatePickerDialog
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddAppointmentDialog(
  draft: NewAppointmentDraft,
  onDraftChange: (NewAppointmentDraft) -> Unit,
  conflictText: String?,
  saving: Boolean,
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  var showDatePicker by remember { mutableStateOf(false) }
  var showStartPicker by remember { mutableStateOf(false) }
  var showEndPicker by remember { mutableStateOf(false) }

  val invalidTimeRange = !draft.allDay && draft.endMinute <= draft.startMinute
  val fieldColors = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = HakuColors.Ink,
    unfocusedBorderColor = HakuColors.Line,
    focusedLabelColor = HakuColors.Ink,
  )

  AlertDialog(
    onDismissRequest = { if (!saving) onDismiss() },
    title = {
      Text(
        text = "เพิ่มนัด",
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        OutlinedTextField(
          value = draft.title,
          onValueChange = { onDraftChange(draft.copy(title = it)) },
          label = { Text("ชื่อนัด") },
          singleLine = true,
          enabled = !saving,
          modifier = Modifier.fillMaxWidth(),
          textStyle = MaterialTheme.typography.bodyMedium,
          colors = fieldColors,
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = "วัน",
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
          val dayLabel = runCatching { ThaiDateFormat.dayHeader(draft.day) }.getOrElse { draft.day }
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .defaultMinSize(minHeight = 44.dp)
              .clip(HakuRadius.Button)
              .background(HakuColors.Surface, HakuRadius.Button)
              .border(1.dp, HakuColors.LineStrong, HakuRadius.Button)
              .clickable(enabled = !saving, role = Role.Button, onClick = { showDatePicker = true })
              .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = HakuIcons.Calendar,
              contentDescription = null,
              tint = HakuColors.Muted,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = dayLabel,
              style = MaterialTheme.typography.bodyMedium,
              color = HakuColors.Ink,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "ทั้งวัน",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Ink,
          )
          HakuSwitch(
            checked = draft.allDay,
            onCheckedChange = { onDraftChange(draft.copy(allDay = it)) },
            enabled = !saving,
          )
        }

        if (!draft.allDay) {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              TimeFieldButton(
                label = "เริ่ม",
                value = NewAppointment.formatMinute(draft.startMinute),
                isError = false,
                enabled = !saving,
                onClick = { showStartPicker = true },
                modifier = Modifier.weight(1f),
              )
              TimeFieldButton(
                label = "จบ",
                value = NewAppointment.formatMinute(draft.endMinute),
                isError = invalidTimeRange,
                enabled = !saving,
                onClick = { showEndPicker = true },
                modifier = Modifier.weight(1f),
              )
            }
            if (invalidTimeRange) {
              Text(
                text = "เวลาจบต้องหลังเวลาเริ่ม",
                style = MaterialTheme.typography.bodySmall,
                color = HakuColors.RedInk,
              )
            } else if (!conflictText.isNullOrBlank()) {
              Text(
                text = conflictText,
                style = MaterialTheme.typography.bodySmall,
                color = HakuColors.Muted,
              )
            }
          }
        }

        OutlinedTextField(
          value = draft.location,
          onValueChange = { onDraftChange(draft.copy(location = it)) },
          label = { Text("สถานที่") },
          singleLine = true,
          enabled = !saving,
          modifier = Modifier.fillMaxWidth(),
          textStyle = MaterialTheme.typography.bodyMedium,
          colors = fieldColors,
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = "ความสำคัญ",
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            ImportanceOptionChip(
              label = "ด่วน",
              tone = SemanticTone.RED,
              selected = draft.importance == AppointmentImportance.URGENT,
              enabled = !saving,
              onClick = { onDraftChange(draft.copy(importance = AppointmentImportance.URGENT)) },
            )
            ImportanceOptionChip(
              label = "สำคัญ",
              tone = SemanticTone.BLUE,
              selected = draft.importance == AppointmentImportance.IMPORTANT,
              enabled = !saving,
              onClick = { onDraftChange(draft.copy(importance = AppointmentImportance.IMPORTANT)) },
            )
            ImportanceOptionChip(
              label = "ปกติ",
              tone = SemanticTone.GREY,
              selected = draft.importance == AppointmentImportance.NORMAL,
              enabled = !saving,
              onClick = { onDraftChange(draft.copy(importance = AppointmentImportance.NORMAL)) },
            )
          }
        }
      }
    },
    dismissButton = {
      CapsuleButton(
        text = "ยกเลิก",
        onClick = onDismiss,
        outline = true,
        enabled = !saving,
      )
    },
    confirmButton = {
      CapsuleButton(
        text = "บันทึก",
        onClick = onSave,
        enabled = !saving && NewAppointment.canSave(draft),
      )
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )

  if (showDatePicker) {
    DueDatePickerDialog(
      initialDay = draft.day,
      onSelectDay = { selectedDay -> onDraftChange(draft.copy(day = selectedDay)) },
      onDismiss = { showDatePicker = false },
    )
  }

  if (showStartPicker) {
    AppointmentTimePickerDialog(
      initialMinute = draft.startMinute,
      onSelectMinute = { pickedMinute ->
        onDraftChange(NewAppointment.moveStart(draft, pickedMinute))
      },
      onDismiss = { showStartPicker = false },
    )
  }

  if (showEndPicker) {
    AppointmentTimePickerDialog(
      initialMinute = draft.endMinute,
      onSelectMinute = { pickedMinute ->
        onDraftChange(draft.copy(endMinute = pickedMinute))
      },
      onDismiss = { showEndPicker = false },
    )
  }
}

@Composable
private fun TimeFieldButton(
  label: String,
  value: String,
  isError: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val borderColor = if (isError) HakuColors.Red else HakuColors.LineStrong
  val valueColor = if (isError) HakuColors.RedInk else HakuColors.Ink
  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .background(HakuColors.Surface, HakuRadius.Button)
        .border(1.dp, borderColor, HakuRadius.Button)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Text(
        text = value,
        style = MaterialTheme.typography.labelLarge,
        color = valueColor,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}

@Composable
private fun ImportanceOptionChip(
  label: String,
  tone: SemanticTone,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val shape = HakuRadius.Button
  val bg = if (selected) tone.soft else HakuColors.Surface
  val borderColor = if (selected) {
    if (tone == SemanticTone.GREY) HakuColors.Ink else tone.strong
  } else {
    HakuColors.LineStrong
  }
  val borderWidth = if (selected) 1.5.dp else 1.dp
  Row(
    modifier = Modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(shape)
      .background(bg, shape)
      .border(borderWidth, borderColor, shape)
      .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    if (selected) {
      Icon(
        imageVector = HakuIcons.Check,
        contentDescription = null,
        tint = tone.ink,
        modifier = Modifier.size(14.dp),
      )
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge,
      color = if (selected) tone.ink else HakuColors.Ink,
      maxLines = 1,
      softWrap = false,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppointmentTimePickerDialog(
  initialMinute: Int,
  onSelectMinute: (Int) -> Unit,
  onDismiss: () -> Unit,
) {
  val clamped = initialMinute.coerceIn(0, NewAppointment.MAX_START_MINUTE)
  val timeState = rememberTimePickerState(
    initialHour = clamped / 60,
    initialMinute = clamped % 60,
    is24Hour = true,
  )
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = "เลือกเวลา",
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
      )
    },
    text = { TimePicker(state = timeState) },
    confirmButton = {
      CapsuleButton(
        text = "เลือก",
        onClick = {
          onSelectMinute(timeState.hour * 60 + timeState.minute)
          onDismiss()
        },
      )
    },
    dismissButton = {
      CapsuleButton(
        text = "ยกเลิก",
        onClick = onDismiss,
        outline = true,
      )
    },
    shape = HakuRadius.Card,
    containerColor = HakuColors.Surface,
  )
}
