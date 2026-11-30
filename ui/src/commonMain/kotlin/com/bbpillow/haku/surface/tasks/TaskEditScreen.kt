package com.bbpillow.haku.surface.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus

private const val DAY_MS = 86_400_000L
private val PRESET_MINUTES = listOf(9 * 60, 12 * 60, 17 * 60, 18 * 60)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskEditScreen(
  initial: TaskDraft?,
  todayDay: String,
  tomorrowDay: String,
  onSave: (TaskDraft) -> Unit,
  onDelete: (() -> Unit)?,
  onBack: () -> Unit,
  tzOffsetMinutes: Int = 7 * 60,
  pickedContact: Pair<String, String?>? = null,
  onConsumePickedContact: () -> Unit = {},
  onPickContact: (() -> Unit)? = null,
  onSendSms: ((TaskDraft, String) -> Unit)? = null,
  onShareText: ((TaskDraft, String) -> Unit)? = null,
  onClearReply: (() -> Unit)? = null,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var title by remember(initial) { mutableStateOf(initial?.title.orEmpty()) }
  var status by remember(initial) { mutableStateOf(initial?.status ?: TaskStatus.NOT_STARTED) }
  var isDone by remember(initial) { mutableStateOf(initial?.isDone ?: (initial?.status == TaskStatus.DONE)) }
  var dueDay by remember(initial) { mutableStateOf(initial?.dueDay) }
  var dueMinuteOfDay by remember(initial) { mutableStateOf(initial?.dueMinuteOfDay) }
  var reminderUtcMs by remember(initial) { mutableStateOf(initial?.reminderUtcMs) }
  var important by remember(initial) { mutableStateOf(initial?.important ?: false) }
  var assigneeName by remember(initial) { mutableStateOf(initial?.assigneeName.orEmpty()) }
  var assigneePhone by remember(initial) { mutableStateOf(initial?.assigneePhone.orEmpty()) }
  var code by remember(initial) { mutableStateOf(initial?.code) }
  var replyCleared by remember(initial) { mutableStateOf(false) }

  var dueTimeExpanded by remember(initial) { mutableStateOf(initial?.dueMinuteOfDay != null) }
  var reminderExpanded by remember(initial) { mutableStateOf(initial?.reminderUtcMs != null) }
  var assigneeExpanded by remember(initial) {
    mutableStateOf(!initial?.assigneeName.isNullOrBlank() || !initial?.assigneePhone.isNullOrBlank())
  }

  var showDueDatePicker by remember { mutableStateOf(false) }
  var showDueTimePicker by remember { mutableStateOf(false) }
  var showReminderDatePicker by remember { mutableStateOf(false) }
  var showReminderTimePicker by remember { mutableStateOf(false) }
  var pendingReminderDay by remember { mutableStateOf<String?>(null) }
  var showDeleteDialog by remember { mutableStateOf(false) }

  LaunchedEffect(pickedContact) {
    if (pickedContact != null) {
      assigneeName = pickedContact.first
      assigneePhone = pickedContact.second.orEmpty()
      assigneeExpanded = true
      onConsumePickedContact()
    }
  }

  val hasAssignee = TaskRules.cleanAssignee(assigneeName) != null
  LaunchedEffect(hasAssignee) {
    if (hasAssignee && code == null) {
      val seed = (MemoryFormat.parseUtc("${todayDay}T00:00:00.000Z") ?: 1L) xor
        assigneeName.hashCode().toLong() xor
        title.hashCode().toLong()
      code = TaskRules.generateCode(emptySet(), seed)
    }
  }

  val activeCode = code ?: if (hasAssignee) {
    TaskRules.generateCode(
      emptySet(),
      (MemoryFormat.parseUtc("${todayDay}T00:00:00.000Z") ?: 1L) xor assigneeName.hashCode().toLong(),
    )
  } else {
    null
  }

  fun buildDraft(cleanTitle: String, draftCode: String? = activeCode): TaskDraft {
    val cleanAssignee = TaskRules.cleanAssignee(assigneeName)
    val cleanPhone = if (cleanAssignee != null) TaskRules.cleanPhone(assigneePhone) else null
    val effectiveDueMinute = if (dueDay != null) dueMinuteOfDay else null
    return TaskDraft(
      title = cleanTitle,
      dueDay = dueDay,
      important = important,
      status = status,
      isDone = isDone,
      dueMinuteOfDay = effectiveDueMinute,
      reminderUtcMs = reminderUtcMs,
      assigneeName = cleanAssignee,
      assigneePhone = cleanPhone,
      code = if (cleanAssignee != null) draftCode else null,
      sentChannel = initial?.sentChannel,
      sentUtcMs = initial?.sentUtcMs,
      replyText = if (replyCleared) null else initial?.replyText,
      replyUtcMs = if (replyCleared) null else initial?.replyUtcMs,
      replyApp = if (replyCleared) null else initial?.replyApp,
    )
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle(
      title = if (initial == null) "เพิ่มงาน" else "แก้งาน",
      onBack = onBack,
    )

    TitleAndDoneCard(
      title = title,
      isDone = isDone,
      onTitleChange = { title = it },
      onToggleDone = {
        val newDone = !isDone
        isDone = newDone
        status = if (newDone) TaskStatus.DONE else TaskStatus.NOT_STARTED
      },
    )

    StatusCard(
      selected = status,
      onSelect = { chosen ->
        status = chosen
        isDone = (chosen == TaskStatus.DONE)
      },
    )

    DueDateAndTimeCard(
      dueDay = dueDay,
      dueMinuteOfDay = dueMinuteOfDay,
      dueTimeExpanded = dueTimeExpanded,
      todayDay = todayDay,
      tomorrowDay = tomorrowDay,
      onSelectDay = { selected ->
        dueDay = selected
        if (selected == null) {
          dueMinuteOfDay = null
          dueTimeExpanded = false
        }
      },
      onOpenDatePicker = { showDueDatePicker = true },
      onExpandDueTime = { dueTimeExpanded = true },
      onSelectMinute = { minute ->
        dueMinuteOfDay = minute
        if (minute == null) dueTimeExpanded = false
      },
      onOpenTimePicker = { showDueTimePicker = true },
    )

    if (!reminderExpanded && reminderUtcMs == null) {
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          text = "+ เตือน",
          selected = false,
          onClick = { reminderExpanded = true },
          role = Role.Button,
        )
      }
    } else {
      ReminderCard(
        reminderUtcMs = reminderUtcMs,
        dueDay = dueDay,
        todayDay = todayDay,
        tomorrowDay = tomorrowDay,
        tzOffsetMinutes = tzOffsetMinutes,
        onSelectReminder = { chosen ->
          reminderUtcMs = chosen
          if (chosen == null) reminderExpanded = false
        },
        onPickCustomReminder = { showReminderDatePicker = true },
      )
    }

    ImportantCard(important = important, onToggle = { important = it })

    AssigneeCard(
      assigneeName = assigneeName,
      assigneePhone = assigneePhone,
      expanded = assigneeExpanded || hasAssignee,
      onSelectMine = {
        assigneeName = ""
        assigneePhone = ""
        assigneeExpanded = false
        code = null
      },
      onExpandDelegate = { assigneeExpanded = true },
      onNameChange = { assigneeName = it.take(TaskRules.MAX_ASSIGNEE_CHARS) },
      onPhoneChange = { assigneePhone = it.take(TaskRules.MAX_PHONE_CHARS) },
      onPickContact = onPickContact,
    )

    if (hasAssignee && activeCode != null) {
      val cleanTitle = TaskRules.cleanTitle(title)
      val cleanPhone = TaskRules.cleanPhone(assigneePhone)
      val dueUtcMs = dueDay?.let { TaskRules.dueOfDayAndMinute(it, dueMinuteOfDay, tzOffsetMinutes) }
      val sendBody = TaskRules.composeSendBody(
        code = activeCode,
        title = title.trim().ifBlank { "..." },
        dueUtcMs = dueUtcMs,
        hasDueTime = dueDay != null && dueMinuteOfDay != null,
        tzOffsetMinutes = tzOffsetMinutes,
      )
      SendDelegateCard(
        code = activeCode,
        body = sendBody,
        canSendSms = onSendSms != null && cleanTitle != null && cleanPhone != null,
        canShare = onShareText != null && cleanTitle != null,
        onSendSms = {
          if (cleanTitle != null && onSendSms != null) {
            onSendSms(buildDraft(cleanTitle, activeCode), sendBody)
          }
        },
        onShareText = {
          if (cleanTitle != null && onShareText != null) {
            onShareText(buildDraft(cleanTitle, activeCode), sendBody)
          }
        },
      )
    }

    val existingReplyText = initial?.replyText
    if (!replyCleared && existingReplyText != null) {
      CapturedReplyCard(
        replyText = existingReplyText,
        replyApp = initial.replyApp,
        replyUtcMs = initial.replyUtcMs,
        tzOffsetMinutes = tzOffsetMinutes,
        onClearReply = onClearReply?.let { clear ->
          {
            replyCleared = true
            clear()
          }
        },
      )
    }

    ActionButtons(
      title = title,
      onSave = { cleanTitle -> onSave(buildDraft(cleanTitle)) },
      onDelete = onDelete?.let { { showDeleteDialog = true } },
    )
  }

  if (showDueDatePicker) {
    DueDatePickerDialog(
      initialDay = dueDay,
      onSelectDay = { dueDay = it },
      onDismiss = { showDueDatePicker = false },
    )
  }

  if (showDueTimePicker) {
    TimePickerDialog(
      initialMinute = dueMinuteOfDay ?: (9 * 60),
      onSelectMinute = {
        dueMinuteOfDay = it
        dueTimeExpanded = true
      },
      onDismiss = { showDueTimePicker = false },
    )
  }

  if (showReminderDatePicker) {
    val initialReminderDay = reminderUtcMs?.let { TaskRules.dayOf(it, tzOffsetMinutes) } ?: dueDay ?: todayDay
    DueDatePickerDialog(
      initialDay = initialReminderDay,
      onSelectDay = { selectedDay ->
        pendingReminderDay = selectedDay
        showReminderTimePicker = true
      },
      onDismiss = { showReminderDatePicker = false },
    )
  }

  if (showReminderTimePicker) {
    val initialMin = reminderUtcMs?.let { TaskRules.minuteOfDay(it, tzOffsetMinutes) } ?: (9 * 60)
    TimePickerDialog(
      initialMinute = initialMin,
      onSelectMinute = { minute ->
        val day = pendingReminderDay ?: dueDay ?: todayDay
        reminderUtcMs = TaskRules.dueOfDayAndMinute(day, minute, tzOffsetMinutes)
        reminderExpanded = true
        pendingReminderDay = null
      },
      onDismiss = {
        showReminderTimePicker = false
        pendingReminderDay = null
      },
    )
  }

  if (showDeleteDialog && onDelete != null) {
    DeleteConfirmationDialog(
      onConfirm = {
        showDeleteDialog = false
        onDelete()
      },
      onDismiss = { showDeleteDialog = false },
    )
  }
}

@Composable
private fun TitleAndDoneCard(
  title: String,
  isDone: Boolean,
  onTitleChange: (String) -> Unit,
  onToggleDone: () -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    OutlinedTextField(
      value = title,
      onValueChange = { onTitleChange(it.take(TaskRules.MAX_TITLE_CHARS)) },
      label = { Text("ชื่องาน") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
      textStyle = MaterialTheme.typography.bodyLarge,
      colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = HakuColors.Ink,
        unfocusedBorderColor = HakuColors.Line,
        focusedLabelColor = HakuColors.Ink,
      ),
    )
    Spacer(Modifier.height(6.dp))
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .clip(HakuRadius.Small)
        .toggleable(
          value = isDone,
          role = Role.Checkbox,
          onValueChange = { onToggleDone() },
        ),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TaskCheckbox(
        checked = isDone,
        description = "ทำเสร็จแล้ว",
        onToggle = onToggleDone,
      )
      Text(
        text = "ทำเสร็จแล้ว",
        style = MaterialTheme.typography.bodyMedium,
        color = if (isDone) HakuColors.Muted else HakuColors.Ink,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusCard(
  selected: TaskStatus,
  onSelect: (TaskStatus) -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Text("สถานะ", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
    Spacer(Modifier.height(10.dp))
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      TaskStatus.entries.forEach { status ->
        StatusOptionChip(
          status = status,
          selected = status == selected,
          onClick = { onSelect(status) },
        )
      }
    }
  }
}

@Composable
private fun StatusOptionChip(
  status: TaskStatus,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val tone = when (status) {
    TaskStatus.NOT_STARTED -> SemanticTone.GREY
    TaskStatus.IN_PROGRESS -> SemanticTone.GREEN
    TaskStatus.WAITING_REPLY -> SemanticTone.ORANGE
    TaskStatus.ACCEPTED -> SemanticTone.GREEN
    TaskStatus.DONE -> SemanticTone.GREY
  }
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
      .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    if (selected || status == TaskStatus.DONE) {
      Icon(
        imageVector = HakuIcons.Check,
        contentDescription = null,
        tint = if (selected) tone.ink else HakuColors.Muted,
        modifier = Modifier.size(14.dp),
      )
    }
    Text(
      text = status.thai,
      style = MaterialTheme.typography.labelLarge,
      color = if (selected) tone.ink else HakuColors.Ink,
      maxLines = 1,
      softWrap = false,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DueDateAndTimeCard(
  dueDay: String?,
  dueMinuteOfDay: Int?,
  dueTimeExpanded: Boolean,
  todayDay: String,
  tomorrowDay: String,
  onSelectDay: (String?) -> Unit,
  onOpenDatePicker: () -> Unit,
  onExpandDueTime: () -> Unit,
  onSelectMinute: (Int?) -> Unit,
  onOpenTimePicker: () -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Text("กำหนดส่ง", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
    Spacer(Modifier.height(10.dp))
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val isCustomDay = dueDay != null && dueDay != todayDay && dueDay != tomorrowDay
      val customLabel = if (isCustomDay) ThaiDateFormat.shortDate(dueDay) else "เลือกวัน"

      FilterChip("ไม่มี", selected = dueDay == null, onClick = { onSelectDay(null) }, role = Role.Button)
      FilterChip("วันนี้", selected = dueDay == todayDay, onClick = { onSelectDay(todayDay) }, role = Role.Button)
      FilterChip("พรุ่งนี้", selected = dueDay == tomorrowDay, onClick = { onSelectDay(tomorrowDay) }, role = Role.Button)
      FilterChip(customLabel, selected = isCustomDay, onClick = onOpenDatePicker, role = Role.Button)
    }

    if (dueDay != null) {
      Spacer(Modifier.height(10.dp))
      if (!dueTimeExpanded && dueMinuteOfDay == null) {
        FilterChip(
          text = "+ เวลา",
          selected = false,
          onClick = onExpandDueTime,
          role = Role.Button,
        )
      } else {
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          PRESET_MINUTES.forEach { preset ->
            FilterChip(
              text = formatHhMm(preset),
              selected = dueMinuteOfDay == preset,
              onClick = { onSelectMinute(preset) },
              role = Role.Button,
            )
          }
          val isCustomTime = dueMinuteOfDay != null && dueMinuteOfDay !in PRESET_MINUTES
          val customTimeLabel = if (isCustomTime) "เวลา ${formatHhMm(dueMinuteOfDay)}" else "เลือกเวลา"
          FilterChip(
            text = customTimeLabel,
            selected = isCustomTime,
            onClick = onOpenTimePicker,
            role = Role.Button,
          )
          FilterChip(
            text = "ลบเวลา",
            selected = false,
            onClick = { onSelectMinute(null) },
            role = Role.Button,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderCard(
  reminderUtcMs: Long?,
  dueDay: String?,
  todayDay: String,
  tomorrowDay: String,
  tzOffsetMinutes: Int,
  onSelectReminder: (Long?) -> Unit,
  onPickCustomReminder: () -> Unit,
) {
  val todayNineAm = TaskRules.dueOfDayAndMinute(todayDay, 9 * 60, tzOffsetMinutes)
  val tomorrowNineAm = TaskRules.dueOfDayAndMinute(tomorrowDay, 9 * 60, tzOffsetMinutes)
  val beforeDueNineAm = dueDay?.let { TaskRules.dueOfDayAndMinute(plusDays(it, -1), 9 * 60, tzOffsetMinutes) }
  val dueDayNineAm = dueDay?.let { TaskRules.dueOfDayAndMinute(it, 9 * 60, tzOffsetMinutes) }
  val presets = listOfNotNull(todayNineAm, tomorrowNineAm, beforeDueNineAm, dueDayNineAm)
  val isCustom = reminderUtcMs != null && reminderUtcMs !in presets

  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text("เตือน", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      if (reminderUtcMs != null) {
        val rDay = TaskRules.dayOf(reminderUtcMs, tzOffsetMinutes)
        val rMin = TaskRules.minuteOfDay(reminderUtcMs, tzOffsetMinutes)
        val dayLabel = when (rDay) {
          todayDay -> "วันนี้"
          tomorrowDay -> "พรุ่งนี้"
          else -> ThaiDateFormat.shortDate(rDay)
        }
        StatusChip("$dayLabel ${formatHhMm(rMin)}", SemanticTone.GREY)
      }
    }
    Spacer(Modifier.height(10.dp))
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FilterChip("ไม่เตือน", selected = reminderUtcMs == null, onClick = { onSelectReminder(null) }, role = Role.Button)
      FilterChip("วันนี้ 09:00", selected = reminderUtcMs == todayNineAm, onClick = { onSelectReminder(todayNineAm) }, role = Role.Button)
      FilterChip("พรุ่งนี้ 09:00", selected = reminderUtcMs == tomorrowNineAm, onClick = { onSelectReminder(tomorrowNineAm) }, role = Role.Button)
      if (beforeDueNineAm != null) {
        FilterChip("ก่อนกำหนด 1 วัน 09:00", selected = reminderUtcMs == beforeDueNineAm, onClick = { onSelectReminder(beforeDueNineAm) }, role = Role.Button)
      }
      if (dueDayNineAm != null) {
        FilterChip("วันครบกำหนด 09:00", selected = reminderUtcMs == dueDayNineAm, onClick = { onSelectReminder(dueDayNineAm) }, role = Role.Button)
      }
      FilterChip("เลือกเวลาเตือน", selected = isCustom, onClick = onPickCustomReminder, role = Role.Button)
    }
  }
}

@Composable
private fun ImportantCard(important: Boolean, onToggle: (Boolean) -> Unit) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .toggleable(
          value = important,
          role = Role.Switch,
          onValueChange = onToggle,
        ),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = "สำคัญ",
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
        )
        if (important) {
          ImportanceFlag("สำคัญ", SemanticTone.BLUE)
        }
      }
      HakuSwitch(
        checked = important,
        onCheckedChange = null,
      )
    }
    Spacer(Modifier.height(4.dp))
    Text(
      text = "ถ้ากำหนดส่งเหลือไม่ถึง 48 ชม. จะอยู่ในช่องเร่งด่วน",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssigneeCard(
  assigneeName: String,
  assigneePhone: String,
  expanded: Boolean,
  onSelectMine: () -> Unit,
  onExpandDelegate: () -> Unit,
  onNameChange: (String) -> Unit,
  onPhoneChange: (String) -> Unit,
  onPickContact: (() -> Unit)?,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Text("ผู้รับ", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
    Spacer(Modifier.height(10.dp))
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FilterChip("ฉัน", selected = !expanded, onClick = onSelectMine, role = Role.Button)
      FilterChip("+ มอบให้คนอื่น", selected = expanded, onClick = onExpandDelegate, role = Role.Button)
    }

    if (expanded) {
      Spacer(Modifier.height(10.dp))
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = assigneeName,
          onValueChange = onNameChange,
          label = { Text("ชื่อผู้รับ") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
          textStyle = MaterialTheme.typography.bodyMedium,
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = HakuColors.Ink,
            unfocusedBorderColor = HakuColors.Line,
            focusedLabelColor = HakuColors.Ink,
          ),
        )
        OutlinedTextField(
          value = assigneePhone,
          onValueChange = onPhoneChange,
          label = { Text("เบอร์โทร (สำหรับ SMS / RCS)") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
          modifier = Modifier.fillMaxWidth(),
          textStyle = MaterialTheme.typography.bodyMedium,
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = HakuColors.Ink,
            unfocusedBorderColor = HakuColors.Line,
            focusedLabelColor = HakuColors.Ink,
          ),
        )
        if (onPickContact != null) {
          CapsuleButton("เลือกจากรายชื่อ", onClick = onPickContact, outline = true)
        }
      }
    }
  }
}

@Composable
private fun SendDelegateCard(
  code: String,
  body: String,
  canSendSms: Boolean,
  canShare: Boolean,
  onSendSms: () -> Unit,
  onShareText: () -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text("ส่งงาน", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      StatusChip("#$code", SemanticTone.GREY)
    }
    Spacer(Modifier.height(10.dp))
    HakuCallout(Modifier.fillMaxWidth(), label = "Haku") {
      Text(body, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
    }
    Spacer(Modifier.height(10.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      CapsuleButton(
        text = "ส่งทางข้อความ (RCS / SMS)",
        onClick = onSendSms,
        modifier = Modifier.fillMaxWidth(),
        enabled = canSendSms,
      )
      CapsuleButton(
        text = "แชร์ไป LINE / อื่นๆ",
        onClick = onShareText,
        modifier = Modifier.fillMaxWidth(),
        outline = true,
        enabled = canShare,
      )
    }
    Spacer(Modifier.height(8.dp))
    Text(
      text = "คุณกดส่งเองผ่านแอปข้อความ · ผู้รับไม่ต้องมี Haku · Haku อ่านคำตอบจากแจ้งเตือนที่มีรหัส #$code หรือชื่อผู้รับ",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
  }
}

@Composable
private fun CapturedReplyCard(
  replyText: String,
  replyApp: String?,
  replyUtcMs: Long?,
  tzOffsetMinutes: Int,
  onClearReply: (() -> Unit)?,
) {
  val timeSuffix = replyUtcMs?.let { " · ${formatHhMm(TaskRules.minuteOfDay(it, tzOffsetMinutes))}" }.orEmpty()
  SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Green) {
    Text(
      text = "จากแจ้งเตือน ${replyApp ?: "แชท"}$timeSuffix",
      style = MaterialTheme.typography.titleSmall,
      color = HakuColors.Ink,
    )
    Spacer(Modifier.height(6.dp))
    Text(
      text = "“$replyText”",
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Body,
    )
    Spacer(Modifier.height(6.dp))
    Text(
      text = "ข้อความของบุคคลอื่น · เก็บเฉพาะที่เกี่ยวกับงานนี้ · ลบได้",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
    if (onClearReply != null) {
      Spacer(Modifier.height(10.dp))
      CapsuleButton("ลบคำตอบ", onClick = onClearReply, outline = true)
    }
  }
}

@Composable
private fun ActionButtons(
  title: String,
  onSave: (String) -> Unit,
  onDelete: (() -> Unit)?,
) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    val cleanTitle = TaskRules.cleanTitle(title)
    val canSave = cleanTitle != null
    CapsuleButton(
      text = "บันทึก",
      onClick = { cleanTitle?.let(onSave) },
      modifier = Modifier.fillMaxWidth(),
      enabled = canSave,
    )

    if (onDelete != null) {
      CapsuleButton(text = "ลบงาน", onClick = onDelete, outline = true)
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DueDatePickerDialog(
  initialDay: String?,
  onSelectDay: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val initialMillis = remember(initialDay) {
    initialDay?.let { MemoryFormat.parseUtc("${it}T00:00:00.000Z") }
  }
  val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
  DatePickerDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      CapsuleButton(
        text = "เลือก",
        onClick = {
          datePickerState.selectedDateMillis?.let { millis ->
            onSelectDay(MemoryFormat.dayOf(millis))
          }
          onDismiss()
        },
      )
    },
    dismissButton = {
      CapsuleButton(text = "ยกเลิก", onClick = onDismiss, outline = true)
    },
    shape = HakuRadius.Card,
  ) {
    DatePicker(state = datePickerState)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerDialog(
  initialMinute: Int,
  onSelectMinute: (Int) -> Unit,
  onDismiss: () -> Unit,
) {
  val clamped = initialMinute.coerceIn(0, 24 * 60 - 1)
  val timeState = rememberTimePickerState(
    initialHour = clamped / 60,
    initialMinute = clamped % 60,
    is24Hour = true,
  )
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("เลือกเวลา", style = MaterialTheme.typography.titleMedium) },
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
      CapsuleButton(text = "ยกเลิก", onClick = onDismiss, outline = true)
    },
    shape = HakuRadius.Card,
    containerColor = HakuColors.Surface,
  )
}

@Composable
private fun DeleteConfirmationDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("ลบงานนี้ไหม", style = MaterialTheme.typography.titleMedium) },
    text = { Text("ลบแล้วจะไม่สามารถกู้คืนได้", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted) },
    confirmButton = { CapsuleButton("ลบ", onConfirm) },
    dismissButton = { CapsuleButton("ยกเลิก", onDismiss, outline = true) },
    shape = HakuRadius.Card,
    containerColor = HakuColors.Surface,
  )
}

private fun formatHhMm(minuteOfDay: Int): String {
  val m = minuteOfDay.coerceIn(0, 24 * 60 - 1)
  return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
}

private fun plusDays(day: String, delta: Int): String {
  val ms = requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" }
  return MemoryFormat.dayOf(ms + delta * DAY_MS)
}
