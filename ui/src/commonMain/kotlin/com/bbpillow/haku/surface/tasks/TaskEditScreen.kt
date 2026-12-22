package com.bbpillow.haku.surface.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.components.BackIconButton
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus

private const val DAY_MS = 86_400_000L
private val PRESET_MINUTES = listOf(9 * 60, 12 * 60, 17 * 60, 18 * 60)
private val CHANNELS = listOf("LINE", "SMS", "RCS")

private const val ROW_ASSIGNEE = "assignee"
private const val ROW_DUE = "due"
private const val ROW_REMINDER = "reminder"
private const val ROW_STATUS = "status"

/**
 * The task page (`ThC2` delegate draft / `ThC3` incoming reply): a document with a title, a flat property list
 * (empty or default properties stay folded), the Haku-drafted message and the reply review. State-hoisted.
 */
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
  assigneeEmail: String? = null,
  onSendMail: ((TaskDraft, String) -> Unit)? = null,
  /** Launches the composer with a reply draft; must not change the task. */
  onSendReply: ((channel: String, phone: String?, body: String) -> Unit)? = null,
  onClearReply: (() -> Unit)? = null,
  onRejectReply: (() -> Unit)? = null,
  /** The reply part, kept apart from [initial] so it can change without resetting the form. */
  reply: TaskReplyState = TaskReplyState.of(initial),
  nowUtcMs: Long = 0L,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var title by remember(initial) { mutableStateOf(initial?.title.orEmpty()) }
  var status by remember(initial) { mutableStateOf(initial?.status ?: TaskStatus.NOT_STARTED) }
  var dueDay by remember(initial) { mutableStateOf(initial?.dueDay) }
  var dueMinuteOfDay by remember(initial) { mutableStateOf(initial?.dueMinuteOfDay) }
  var reminderUtcMs by remember(initial) { mutableStateOf(initial?.reminderUtcMs) }
  var important by remember(initial) { mutableStateOf(initial?.important ?: false) }
  var assigneeName by remember(initial) { mutableStateOf(initial?.assigneeName.orEmpty()) }
  var assigneePhone by remember(initial) { mutableStateOf(initial?.assigneePhone.orEmpty()) }
  var code by remember(initial) { mutableStateOf(initial?.code) }
  var replyCleared by remember(reply) { mutableStateOf(false) }
  var proposalHandled by remember(reply) { mutableStateOf(false) }
  var reminderError by remember { mutableStateOf<String?>(null) }

  var channelChoice by remember(initial) { mutableStateOf(mapChannel(initial?.sentChannel)) }
  var draftOverride by remember(initial) { mutableStateOf<String?>(null) }
  var editingMessage by remember(initial) { mutableStateOf(false) }
  var showDraftReplyBox by remember(initial) { mutableStateOf(false) }

  var selectingRows by remember(initial) { mutableStateOf(false) }
  var applyStatusChecked by remember(initial) { mutableStateOf(true) }
  var applyDueChecked by remember(initial) { mutableStateOf(true) }

  var dueTimeExpanded by remember(initial) { mutableStateOf(initial?.dueMinuteOfDay != null) }
  var assigneeMode by remember(initial) {
    mutableStateOf(!initial?.assigneeName.isNullOrBlank() || !initial?.assigneePhone.isNullOrBlank())
  }
  var expandedRow by remember(initial) { mutableStateOf<String?>(null) }
  var showAllProps by remember(initial) { mutableStateOf(false) }
  var menuOpen by remember { mutableStateOf(false) }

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
      assigneeMode = true
      expandedRow = ROW_ASSIGNEE
      onConsumePickedContact()
    }
  }

  val isDone = status == TaskStatus.DONE
  val cleanAssigneeName = TaskRules.cleanAssignee(assigneeName)
  val cleanPhone = TaskRules.cleanPhone(assigneePhone)
  val hasDelegate = cleanAssigneeName != null || cleanPhone != null
  val cleanTitle = TaskRules.cleanTitle(title)
  val displayName = cleanAssigneeName ?: assigneePhone.trim().ifBlank { "ผู้รับ" }

  LaunchedEffect(hasDelegate) {
    if (hasDelegate && code == null) {
      val seed = (MemoryFormat.parseUtc("${todayDay}T00:00:00.000Z") ?: 1L) xor
        assigneeName.hashCode().toLong() xor
        title.hashCode().toLong()
      code = TaskRules.generateCode(emptySet(), seed)
    }
  }

  val activeCode: String? = code ?: if (hasDelegate) {
    TaskRules.generateCode(
      emptySet(),
      (MemoryFormat.parseUtc("${todayDay}T00:00:00.000Z") ?: 1L) xor assigneeName.hashCode().toLong(),
    )
  } else {
    null
  }

  val cleanEmail = assigneeEmail?.trim()?.takeIf { it.isNotEmpty() }
  val availableChannels = if (cleanEmail != null) CHANNELS + "อีเมล" else CHANNELS
  val selectedChannel = channelChoice?.takeIf { it in availableChannels } ?: when {
    cleanPhone != null -> "SMS"
    cleanEmail != null -> "อีเมล"
    else -> "LINE"
  }
  val sentUtcMs = initial?.sentUtcMs
  val replyText = reply.text
  val replyApp = reply.app
  val replyUtcMs = reply.utcMs
  val sentChannel = initial?.sentChannel
  val hasReply = !replyCleared && replyText != null
  val proposedDue = reply.proposedDueDay
  val pendingProposal = hasReply && !proposalHandled
  val statusProposed = pendingProposal && status != TaskStatus.ACCEPTED && status != TaskStatus.DONE
  val dueProposed = pendingProposal && proposedDue != null && proposedDue != dueDay
  val isDraftStatus = hasDelegate && sentUtcMs == null && status == TaskStatus.NOT_STARTED

  fun buildDraft(
    cleanedTitle: String,
    draftCode: String? = activeCode,
    statusOverride: TaskStatus = status,
    dueDayOverride: String? = dueDay,
  ): TaskDraft {
    val assigneeOut = cleanAssigneeName
    val delegated = hasDelegate
    return TaskDraft(
      title = cleanedTitle,
      dueDay = dueDayOverride,
      important = important,
      status = statusOverride,
      dueMinuteOfDay = if (dueDayOverride != null) dueMinuteOfDay else null,
      reminderUtcMs = reminderUtcMs,
      assigneeName = assigneeOut,
      assigneePhone = if (delegated) cleanPhone else null,
      code = if (delegated) draftCode else null,
      sentChannel = sentChannel,
      sentUtcMs = sentUtcMs,
      replyText = if (replyCleared) null else replyText,
      replyUtcMs = if (replyCleared) null else replyUtcMs,
      replyApp = if (replyCleared) null else replyApp,
      proposedDueDay = null,
      nextReminderDayText = reply.nextReminderDayText,
    )
  }

  fun toggleDone() {
    status = if (isDone) TaskStatus.NOT_STARTED else TaskStatus.DONE
  }

  fun toggleRow(key: String) {
    expandedRow = if (expandedRow == key) null else key
  }

  fun applyProposal(applyStatus: Boolean, applyDue: Boolean) {
    val newDue = if (applyDue) proposedDue else null
    val newStatus = if (applyStatus) TaskStatus.ACCEPTED else status
    status = newStatus
    if (newDue != null) dueDay = newDue
    proposalHandled = true
    selectingRows = false
    // the whole current form is saved with the accepted rows, so other edits are kept; the host then closes the page
    if (cleanTitle != null) {
      onSave(buildDraft(cleanTitle, activeCode, statusOverride = newStatus, dueDayOverride = newDue ?: dueDay))
    }
  }

  val foldedAssignee = !(hasDelegate || assigneeMode || showAllProps || expandedRow == ROW_ASSIGNEE)
  val foldedDue = !(dueDay != null || dueProposed || showAllProps || expandedRow == ROW_DUE)
  val foldedReminder = !(
    reminderUtcMs != null || (hasDelegate && dueDay != null) || showAllProps || expandedRow == ROW_REMINDER
    )
  val anyFolded = foldedAssignee || foldedDue || foldedReminder

  val dueUtcMs = dueDay?.let { TaskRules.dueOfDayAndMinute(it, dueMinuteOfDay, tzOffsetMinutes) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    // Top bar: back · breadcrumb · on-device badge · overflow menu
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      BackIconButton(onClick = onBack, label = "กลับ")
      Text(
        text = "งาน / ${title.trim().ifEmpty { "งานใหม่" }}",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      StatusChip("ในเครื่อง", SemanticTone.GREY)
      Box {
        Box(
          modifier = Modifier
            .size(44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button, onClickLabel = "เมนูหน้า") { menuOpen = true },
          contentAlignment = Alignment.Center,
        ) {
          Icon(HakuIcons.More, contentDescription = "เมนูหน้า", tint = HakuColors.Body, modifier = Modifier.size(22.dp))
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
          DropdownMenuItem(
            text = { Text("บันทึก") },
            enabled = cleanTitle != null,
            onClick = {
              menuOpen = false
              if (cleanTitle != null) onSave(buildDraft(cleanTitle))
            },
          )
          DropdownMenuItem(
            text = { Text(if (isDone) "ยังไม่เสร็จ" else "ทำเสร็จแล้ว") },
            onClick = {
              menuOpen = false
              toggleDone()
            },
          )
          if (onDelete != null) {
            DropdownMenuItem(
              text = { Text("ลบงาน") },
              onClick = {
                menuOpen = false
                showDeleteDialog = true
              },
            )
          }
        }
      }
    }

    // H1 title + done checkbox
    OutlinedTextField(
      value = title,
      onValueChange = { title = it.take(TaskRules.MAX_TITLE_CHARS) },
      label = { Text("ชื่องาน") },
      maxLines = 3,
      modifier = Modifier.fillMaxWidth(),
      textStyle = MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp, lineHeight = 34.sp),
      colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = HakuColors.Ink,
        unfocusedBorderColor = HakuColors.Line,
        focusedLabelColor = HakuColors.Ink,
      ),
    )
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Checkbox) { toggleDone() },
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TaskCheckbox(checked = isDone, description = "ทำเสร็จแล้ว", onToggle = { toggleDone() })
      Text(
        text = "ทำเสร็จแล้ว",
        style = MaterialTheme.typography.bodyMedium,
        color = if (isDone) HakuColors.Muted else HakuColors.Ink,
      )
    }

    // ---- Property list ----
    Column(Modifier.fillMaxWidth()) {
      HorizontalDivider(color = HakuColors.Line)

      if (!foldedAssignee) {
        PropertyRow(HakuIcons.Walk, "ผู้รับ", onClick = { toggleRow(ROW_ASSIGNEE) }) {
          Box(
            modifier = Modifier.size(22.dp).clip(CircleShape).background(HakuColors.GreySoft, CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = if (hasDelegate) initialOf(displayName) else "ฉ",
              style = HakuText.micro,
              color = HakuColors.GreyInk,
            )
          }
          Text(
            text = if (hasDelegate) displayName else "ฉัน",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Ink,
            modifier = Modifier.align(Alignment.CenterVertically),
          )
        }
        if (expandedRow == ROW_ASSIGNEE) {
          InlineEditor {
            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              FilterChip(
                "ฉัน",
                selected = !hasDelegate && !assigneeMode,
                onClick = {
                  assigneeName = ""
                  assigneePhone = ""
                  assigneeMode = false
                  code = null
                },
                role = Role.Button,
              )
              FilterChip(
                "+ มอบให้คนอื่น",
                selected = hasDelegate || assigneeMode,
                onClick = { assigneeMode = true },
                role = Role.Button,
              )
            }
            if (hasDelegate || assigneeMode) {
              Spacer(Modifier.height(10.dp))
              OutlinedTextField(
                value = assigneeName,
                onValueChange = { assigneeName = it.take(TaskRules.MAX_ASSIGNEE_CHARS) },
                label = { Text("ชื่อผู้รับ") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium,
                colors = fieldColors(),
              )
              Spacer(Modifier.height(10.dp))
              OutlinedTextField(
                value = assigneePhone,
                onValueChange = { assigneePhone = it.take(TaskRules.MAX_PHONE_CHARS) },
                label = { Text("เบอร์โทร (สำหรับ SMS / RCS)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium,
                colors = fieldColors(),
              )
              if (onPickContact != null) {
                Spacer(Modifier.height(10.dp))
                CapsuleButton("เลือกจากรายชื่อ", onClick = onPickContact, outline = true)
              }
            }
          }
        }
        HorizontalDivider(color = HakuColors.Line)
      }

      if (!foldedDue) {
        PropertyRow(HakuIcons.Calendar, "กำหนด", onClick = { toggleRow(ROW_DUE) }) {
          val currentLabel = dueDay?.let { dueChipLabel(it, dueMinuteOfDay) }
          if (dueProposed && proposedDue != null) {
            if (currentLabel != null) StatusChip(currentLabel, SemanticTone.GREY)
            Text("→", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.align(Alignment.CenterVertically))
            DarkChip(dueChipLabel(proposedDue, dueMinuteOfDay))
          } else if (currentLabel != null) {
            StatusChip(currentLabel, SemanticTone.GREY)
          } else {
            Text("ไม่มี", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, modifier = Modifier.align(Alignment.CenterVertically))
          }
        }
        if (expandedRow == ROW_DUE) {
          InlineEditor {
            DueEditor(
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
          }
        }
        HorizontalDivider(color = HakuColors.Line)
      }

      if (!foldedReminder) {
        PropertyRow(HakuIcons.Spark, "เตือน", onClick = { toggleRow(ROW_REMINDER) }) {
          if (hasDelegate && dueDay != null) {
            StatusChip("ก่อน 1 วัน", SemanticTone.GREY)
            StatusChip("วันครบ", SemanticTone.GREY)
          }
          val r = reminderUtcMs
          if (r != null) {
            val rDay = TaskRules.dayOf(r, tzOffsetMinutes)
            val rMin = TaskRules.minuteOfDay(r, tzOffsetMinutes)
            val dayLabel = when (rDay) {
              todayDay -> "วันนี้"
              tomorrowDay -> "พรุ่งนี้"
              else -> ThaiDateFormat.shortDate(rDay)
            }
            StatusChip("$dayLabel ${formatHhMm(rMin)}", SemanticTone.GREY)
          } else if (!(hasDelegate && dueDay != null)) {
            Text("ไม่เตือน", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, modifier = Modifier.align(Alignment.CenterVertically))
          }
        }
        if (expandedRow == ROW_REMINDER) {
          InlineEditor {
            ReminderEditor(
              reminderUtcMs = reminderUtcMs,
              dueDay = dueDay,
              todayDay = todayDay,
              tomorrowDay = tomorrowDay,
              tzOffsetMinutes = tzOffsetMinutes,
              nowUtcMs = nowUtcMs,
              onSelectReminder = { reminderUtcMs = it; reminderError = null },
              onPickCustomReminder = { showReminderDatePicker = true },
            )
            reminderError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted) }
          }
        }
        HorizontalDivider(color = HakuColors.Line)
      }

      PropertyRow(HakuIcons.Board, "สถานะ", onClick = { toggleRow(ROW_STATUS) }) {
        if (statusProposed) {
          TaskStatusBadge(status, isOverdue = false)
          Text("→", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.align(Alignment.CenterVertically))
          StatusChip("รับแล้ว", SemanticTone.GREEN)
        } else if (isDraftStatus) {
          StatusChip("ร่าง", SemanticTone.GREY)
        } else {
          TaskStatusBadge(status, isOverdue = false)
        }
      }
      if (expandedRow == ROW_STATUS) {
        InlineEditor {
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            TaskStatus.entries.forEach { s ->
              StatusOptionChip(status = s, selected = s == status, onClick = { status = s })
            }
          }
        }
      }
      HorizontalDivider(color = HakuColors.Line)

      PropertyRow(HakuIcons.Flag, "ความสำคัญ", onClick = { important = !important }) {
        if (important) ImportanceFlag("สำคัญ", SemanticTone.BLUE) else StatusChip("ปกติ", SemanticTone.GREY)
      }
      HorizontalDivider(color = HakuColors.Line)

      if (hasDelegate) {
        PropertyRow(HakuIcons.Chat, "ช่องทาง", onClick = null) {
          availableChannels.forEach { ch ->
            ChannelChip(text = ch, selected = ch == selectedChannel, onClick = { channelChoice = ch })
          }
        }
        HorizontalDivider(color = HakuColors.Line)
      }

      val origin = displayChannel(replyApp ?: sentChannel)
      if (origin != null) {
        PropertyRow(HakuIcons.File, "ที่มา", onClick = null) {
          Text(
            text = "แจ้งเตือน $origin",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Ink,
            modifier = Modifier.align(Alignment.CenterVertically),
          )
        }
        HorizontalDivider(color = HakuColors.Line)
      }

      if (anyFolded) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clickable(role = Role.Button) {
              expandedRow = when {
                foldedAssignee -> ROW_ASSIGNEE
                foldedDue -> ROW_DUE
                else -> ROW_REMINDER
              }
              showAllProps = true
            },
          contentAlignment = Alignment.CenterStart,
        ) {
          Text("+ เพิ่มคุณสมบัติ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }

      Text(
        text = "ถ้ากำหนดส่งเหลือไม่ถึง 48 ชม. จะอยู่ในช่องเร่งด่วน",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(top = 4.dp),
      )
    }

    // ---- ThC2: message draft ----
    if (hasDelegate && activeCode != null && (!hasReply || showDraftReplyBox)) {
      val autoDraft = if (hasReply) {
        TaskRules.composeReplyAck(cleanAssigneeName, activeCode)
      } else {
        TaskRules.composeNaturalDraft(
          assigneeName = cleanAssigneeName,
          title = title.trim().ifBlank { "..." },
          dueUtcMs = dueUtcMs,
          hasDueTime = dueDay != null && dueMinuteOfDay != null,
          tzOffsetMinutes = tzOffsetMinutes,
          code = activeCode,
          followUp = sentUtcMs != null,
        )
      }
      val draftMessage = draftOverride ?: autoDraft
      val canSend = cleanTitle != null && when {
        hasReply && selectedChannel == "อีเมล" -> onSendReply != null && cleanEmail != null
        hasReply -> onSendReply != null && (selectedChannel == "LINE" || cleanPhone != null)
        selectedChannel == "อีเมล" -> cleanEmail != null && onSendMail != null
        selectedChannel == "LINE" -> onShareText != null
        else -> cleanPhone != null && onSendSms != null
      }

      Text(
        text = "ข้อความ",
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
        modifier = Modifier.padding(top = 10.dp),
      )
      HakuCallout(Modifier.fillMaxWidth(), label = "Haku") {
        if (editingMessage) {
          OutlinedTextField(
            value = draftMessage,
            onValueChange = { draftOverride = it },
            modifier = Modifier.fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyMedium,
            colors = fieldColors(),
          )
        } else {
          Text(draftMessage, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        }
        FlowRow(
          modifier = Modifier.padding(top = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CapsuleButton(
            text = "แก้",
            onClick = {
              if (editingMessage) {
                draftOverride?.let { draftOverride = TaskRules.ensureCodeInMessage(it, activeCode) }
              }
              editingMessage = !editingMessage
            },
            outline = true,
          )
          CapsuleButton(
            text = "ร่างใหม่",
            onClick = {
              draftOverride = null
              editingMessage = false
            },
            outline = true,
          )
          CapsuleButton(
            text = "ส่งทาง $selectedChannel",
            enabled = canSend,
            onClick = {
              val clean = cleanTitle ?: return@CapsuleButton
              val finalBody = TaskRules.ensureCodeInMessage(draftMessage, activeCode)
              val base = buildDraft(clean, activeCode)
              if (hasReply && selectedChannel == "อีเมล") {
                onSendReply?.invoke("MAIL", cleanEmail, finalBody)
              } else if (hasReply) {
                onSendReply?.invoke(selectedChannel, cleanPhone, finalBody)
              } else if (selectedChannel == "อีเมล") {
                onSendMail?.invoke(base, finalBody)
              } else if (selectedChannel == "LINE") {
                onShareText?.invoke(base, finalBody)
              } else {
                onSendSms?.invoke(base.copy(sentChannel = selectedChannel), finalBody)
              }
            },
          )
        }
      }
      HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(top = 4.dp))
      Text(
        text = "คุณกดส่งเอง · ${cleanAssigneeName ?: "ผู้รับ"}ไม่ต้องมี Haku · Haku อ่านคำตอบจากแจ้งเตือน เก็บในเครื่อง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(top = 4.dp),
      )
    }

    // ---- ThC3: comments + proposal ----
    if (hasReply && replyText != null) {
      Text(
        text = "ความคิดเห็น",
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
        modifier = Modifier.padding(top = 10.dp),
      )
      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          modifier = Modifier.size(22.dp).clip(CircleShape).background(HakuColors.GreySoft, CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Text(initialOf(displayName), style = HakuText.micro, color = HakuColors.GreyInk)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = HakuColors.Ink)
            val timeSuffix = replyUtcMs?.let { " · ${formatHhMm(TaskRules.minuteOfDay(it, tzOffsetMinutes))}" }.orEmpty()
            Text(
              text = "${replyApp ?: sentChannel ?: "แชท"}$timeSuffix",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
            )
          }
          Text(replyText, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        }
      }

      val proposalCount = (if (statusProposed) 1 else 0) + (if (dueProposed) 1 else 0)
      if (pendingProposal && proposalCount > 0) {
        HakuCallout(Modifier.fillMaxWidth(), label = "Haku") {
          Text("เสนอแก้ $proposalCount ช่อง", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        }
        ProposalTableRow("ช่อง", "เดิม", "ใหม่", header = true)
        if (statusProposed) {
          ProposalTableRow(
            label = "สถานะ",
            old = status.thai,
            new = TaskStatus.ACCEPTED.thai,
            checkable = selectingRows,
            checked = applyStatusChecked,
            onCheck = { applyStatusChecked = !applyStatusChecked },
          )
        }
        if (dueProposed && proposedDue != null) {
          ProposalTableRow(
            label = "กำหนด",
            old = dueDay?.let { dueChipLabel(it, dueMinuteOfDay) } ?: "ไม่มี",
            new = dueChipLabel(proposedDue, dueMinuteOfDay),
            checkable = selectingRows,
            checked = applyDueChecked,
            onCheck = { applyDueChecked = !applyDueChecked },
          )
        }
        FlowRow(
          modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CapsuleButton("รับทั้งหมด", onClick = { applyProposal(statusProposed, dueProposed) })
          CapsuleButton(
            text = "เลือกรับ",
            outline = true,
            enabled = !selectingRows || (statusProposed && applyStatusChecked) || (dueProposed && applyDueChecked),
            onClick = {
              if (!selectingRows) {
                selectingRows = true
              } else {
                applyProposal(statusProposed && applyStatusChecked, dueProposed && applyDueChecked)
              }
            },
          )
          CapsuleButton("ร่างคำตอบ", onClick = { showDraftReplyBox = true }, outline = true)
          RejectReplyButton(onRejectReply) { replyCleared = true; status = TaskStatus.WAITING_REPLY }
        }
      } else {
        FlowRow(
          modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CapsuleButton("ร่างคำตอบ", onClick = { showDraftReplyBox = true }, outline = true)
          RejectReplyButton(onRejectReply) { replyCleared = true; status = TaskStatus.WAITING_REPLY }
          if (onClearReply != null) {
            CapsuleButton(
              text = "ลบคำตอบ",
              outline = true,
              onClick = {
                replyCleared = true
                onClearReply()
              },
            )
          }
        }
      }
    }

    // ---- Activity ----
    val activityRows = buildList {
      sentUtcMs?.let { add("สั่งงานทาง ${displayChannel(sentChannel) ?: "แชท"}" to ThaiDateFormat.shortDate(TaskRules.dayOf(it, tzOffsetMinutes))) }
      if (hasReply) {
        replyUtcMs?.let { add("${cleanAssigneeName ?: "ผู้รับ"}ตอบ" to ThaiDateFormat.shortDate(TaskRules.dayOf(it, tzOffsetMinutes))) }
      }
      reply.nextReminderDayText?.let { add("เตือนครั้งถัดไป" to it) }
    }
    if (activityRows.isNotEmpty()) {
      Text(
        text = "กิจกรรม",
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
        modifier = Modifier.padding(top = 10.dp),
      )
      activityRows.forEach { (label, date) ->
        Row(
          modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 36.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text("•", color = HakuColors.Muted)
          Text(label, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
          Text(date, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }
      if (hasReply) {
        Text(
          text = "ข้อความของ${cleanAssigneeName ?: "ผู้รับ"}เป็นข้อมูลของบุคคลอื่น · เก็บเฉพาะที่เกี่ยวกับงานนี้ · ลบได้",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    }

    // ---- Save / delete ----
    Column(
      modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      CapsuleButton(
        text = "บันทึก",
        onClick = { cleanTitle?.let { onSave(buildDraft(it)) } },
        modifier = Modifier.fillMaxWidth(),
        enabled = cleanTitle != null,
      )
      if (onDelete != null) {
        CapsuleButton(text = "ลบงาน", onClick = { showDeleteDialog = true }, outline = true)
      }
    }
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
        val picked = TaskRules.dueOfDayAndMinute(day, minute, tzOffsetMinutes)
        if (picked <= nowUtcMs) {
          reminderError = "เวลานี้ผ่านไปแล้ว เลือกเวลาที่ยังไม่ถึง"
        } else {
          reminderUtcMs = picked
          reminderError = null
        }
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
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
  focusedBorderColor = HakuColors.Ink,
  unfocusedBorderColor = HakuColors.Line,
  focusedLabelColor = HakuColors.Ink,
)

/** One flat property row: 16dp icon, 104dp muted label, value chips; tapping folds/unfolds its inline editor. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PropertyRow(
  icon: ImageVector,
  label: String,
  onClick: (() -> Unit)?,
  value: @Composable FlowRowScope.() -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
      .padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(icon, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(16.dp))
    Text(label, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, modifier = Modifier.width(104.dp))
    FlowRow(
      modifier = Modifier.weight(1f),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
      content = value,
    )
  }
}

@Composable
private fun InlineEditor(content: @Composable () -> Unit) {
  Column(Modifier.fillMaxWidth().padding(start = 24.dp, top = 4.dp, bottom = 12.dp)) { content() }
}

@Composable
private fun DarkChip(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelMedium,
    color = HakuColors.Surface,
    modifier = Modifier
      .background(HakuColors.Ink, HakuRadius.Chip)
      .padding(horizontal = 8.dp, vertical = 3.dp),
  )
}

@Composable
private fun ChannelChip(text: String, selected: Boolean, onClick: () -> Unit) {
  val shape = HakuRadius.Chip
  Row(
    modifier = Modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(shape)
      .background(if (selected) HakuColors.Ink else HakuColors.GreySoft, shape)
      .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (selected) {
      Icon(HakuIcons.Check, contentDescription = null, tint = HakuColors.Surface, modifier = Modifier.size(13.dp))
    }
    Text(
      text = text,
      style = MaterialTheme.typography.labelMedium,
      color = if (selected) HakuColors.Surface else HakuColors.GreyInk,
    )
  }
}

@Composable
private fun ProposalTableRow(
  label: String,
  old: String,
  new: String,
  header: Boolean = false,
  checkable: Boolean = false,
  checked: Boolean = false,
  onCheck: () -> Unit = {},
) {
  Column(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (checkable) {
        TaskCheckbox(checked = checked, description = "รับช่อง$label", onToggle = onCheck)
      }
      Text(label, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, modifier = Modifier.width(if (checkable) 66.dp else 110.dp))
      Text(
        text = old,
        style = MaterialTheme.typography.bodyMedium.copy(
          textDecoration = if (header) TextDecoration.None else TextDecoration.LineThrough,
        ),
        color = HakuColors.Muted,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = new,
        style = MaterialTheme.typography.bodyMedium,
        color = if (header) HakuColors.Muted else HakuColors.Ink,
        modifier = Modifier.weight(1f),
      )
    }
    HorizontalDivider(color = HakuColors.Line)
  }
}

@OptIn(ExperimentalLayoutApi::class)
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
private fun DueEditor(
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
      FlowRow { FilterChip(text = "+ เวลา", selected = false, onClick = onExpandDueTime, role = Role.Button) }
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
        FilterChip(text = customTimeLabel, selected = isCustomTime, onClick = onOpenTimePicker, role = Role.Button)
        FilterChip(text = "ลบเวลา", selected = false, onClick = { onSelectMinute(null) }, role = Role.Button)
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderEditor(
  reminderUtcMs: Long?,
  dueDay: String?,
  todayDay: String,
  tomorrowDay: String,
  tzOffsetMinutes: Int,
  nowUtcMs: Long,
  onSelectReminder: (Long?) -> Unit,
  onPickCustomReminder: () -> Unit,
) {
  val todayNineAm = TaskRules.dueOfDayAndMinute(todayDay, 9 * 60, tzOffsetMinutes)
  val tomorrowNineAm = TaskRules.dueOfDayAndMinute(tomorrowDay, 9 * 60, tzOffsetMinutes)
  val beforeDueNineAm = dueDay?.let { TaskRules.dueOfDayAndMinute(plusDays(it, -1), 9 * 60, tzOffsetMinutes) }
  val dueDayNineAm = dueDay?.let { TaskRules.dueOfDayAndMinute(it, 9 * 60, tzOffsetMinutes) }
  val presets = listOfNotNull(todayNineAm, tomorrowNineAm, beforeDueNineAm, dueDayNineAm)
  val isCustom = reminderUtcMs != null && reminderUtcMs !in presets

  FlowRow(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    FilterChip("ไม่เตือน", selected = reminderUtcMs == null, onClick = { onSelectReminder(null) }, role = Role.Button)
    if (todayNineAm > nowUtcMs) {
      FilterChip("วันนี้ 09:00", selected = reminderUtcMs == todayNineAm, onClick = { onSelectReminder(todayNineAm) }, role = Role.Button)
    }
    if (tomorrowNineAm > nowUtcMs) {
      FilterChip("พรุ่งนี้ 09:00", selected = reminderUtcMs == tomorrowNineAm, onClick = { onSelectReminder(tomorrowNineAm) }, role = Role.Button)
    }
    if (beforeDueNineAm != null && beforeDueNineAm > nowUtcMs) {
      FilterChip("ก่อนกำหนด 1 วัน 09:00", selected = reminderUtcMs == beforeDueNineAm, onClick = { onSelectReminder(beforeDueNineAm) }, role = Role.Button)
    }
    if (dueDayNineAm != null && dueDayNineAm > nowUtcMs) {
      FilterChip("วันครบกำหนด 09:00", selected = reminderUtcMs == dueDayNineAm, onClick = { onSelectReminder(dueDayNineAm) }, role = Role.Button)
    }
    FilterChip("เลือกเวลาเตือน", selected = isCustom, onClick = onPickCustomReminder, role = Role.Button)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DueDatePickerDialog(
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

/** `LINE` / `SMS` / `RCS` / `อีเมล` from a stored channel label (`SMS/RCS` counts as SMS); null when unknown. */
private fun mapChannel(raw: String?): String? = when (raw?.trim()?.uppercase()) {
  "LINE" -> "LINE"
  "SMS", "SMS/RCS" -> "SMS"
  "RCS" -> "RCS"
  "MAIL", "EMAIL", "อีเมล" -> "อีเมล"
  else -> null
}

private fun displayChannel(raw: String?): String? = when {
  raw.isNullOrBlank() -> null
  raw.trim().equals("MAIL", ignoreCase = true) -> "อีเมล"
  else -> raw
}

/** Avatar initial: first letter of the name, skipping the `คุณ` honorific. */
private fun initialOf(name: String): String =
  name.trim().removePrefix("คุณ").trim().firstOrNull()?.uppercase() ?: name.trim().firstOrNull()?.uppercase() ?: "ฉ"

/** `2026-11-20` + 17:00 -> `ศ 20 พ.ย. 17:00` (time omitted when null). */
private fun dueChipLabel(day: String, minuteOfDay: Int?): String {
  val base = "${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}"
  return if (minuteOfDay == null) base else "$base ${formatHhMm(minuteOfDay)}"
}

private fun formatHhMm(minuteOfDay: Int): String {
  val m = minuteOfDay.coerceIn(0, 24 * 60 - 1)
  return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
}

private fun plusDays(day: String, delta: Int): String {
  val ms = requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" }
  return MemoryFormat.dayOf(ms + delta * DAY_MS)
}

@Composable
private fun RejectReplyButton(onReject: (() -> Unit)?, onLocal: () -> Unit) {
  if (onReject == null) return
  CapsuleButton(text = "ไม่ใช่", outline = true, onClick = { onLocal(); onReject() })
}
