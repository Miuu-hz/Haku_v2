package com.bbpillow.haku.surface.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private const val DESCRIPTION_PREVIEW_LINES = 6

@Composable
internal fun PlanItemDetailDialog(
  day: PlanDayUi,
  item: PlanCalendarItem,
  tzOffsetMinutes: Int = 0,
  loadDetail: suspend (Long) -> CalendarEventDetail? = { null },
  loadInvites: suspend (Long) -> List<AppointmentInviteUi> = { emptyList() },
  loadNoteSummary: suspend (Long) -> AppointmentNoteSummaryUi? = { null },
  openEvent: (Long, Long?, Long?) -> Unit = { _, _, _ -> },
  onAcceptSuggestion: (PlanCalendarItem) -> Unit = {},
  onSnoozeSuggestion: (PlanCalendarItem) -> Unit = {},
  onAcceptOffer: (String) -> Unit = {},
  onDeclineOffer: (String) -> Unit = {},
  canToggleHabit: Boolean = false,
  onToggleHabit: (habitId: String, day: String) -> Unit = { _, _ -> },
  onEditHabits: () -> Unit = {},
  onSetAppointmentImportance: (Long, AppointmentImportance) -> Unit = { _, _ -> },
  onOpenInviteTask: (String) -> Unit = {},
  onOpenNotePage: (String) -> Unit = {},
  onCreateNotePage: (eventId: Long, title: String, day: String) -> Unit = { _, _, _ -> },
  onDismiss: () -> Unit,
) {
  when (item.kind) {
    PlanItemKind.APPOINTMENT -> AppointmentDetailDialog(
      day = day,
      item = item,
      tzOffsetMinutes = tzOffsetMinutes,
      loadDetail = loadDetail,
      loadInvites = loadInvites,
      loadNoteSummary = loadNoteSummary,
      openEvent = openEvent,
      onSetImportance = onSetAppointmentImportance,
      onOpenInviteTask = onOpenInviteTask,
      onOpenNotePage = onOpenNotePage,
      onCreateNotePage = onCreateNotePage,
      onDismiss = onDismiss,
    )
    PlanItemKind.SUGGESTION -> SuggestionDetailDialog(
      day = day,
      item = item,
      tzOffsetMinutes = tzOffsetMinutes,
      onAccept = {
        onAcceptSuggestion(item)
        onDismiss()
      },
      onSnooze = {
        onSnoozeSuggestion(item)
        onDismiss()
      },
      onDismiss = onDismiss,
    )
    PlanItemKind.OFFER -> OfferDetailDialog(
      day = day,
      item = item,
      tzOffsetMinutes = tzOffsetMinutes,
      onAccept = {
        onAcceptOffer(item.id)
        onDismiss()
      },
      onDecline = {
        onDeclineOffer(item.id)
        onDismiss()
      },
      onDismiss = onDismiss,
    )
    PlanItemKind.TASK -> TaskDetailDialog(day = day, item = item, onDismiss = onDismiss)
    PlanItemKind.HABIT -> HabitDetailDialog(
      day = day,
      item = item,
      canToggle = canToggleHabit,
      onToggle = {
        item.habitId?.let { onToggleHabit(it, day.day) }
        onDismiss()
      },
      onEdit = {
        onDismiss()
        onEditHabits()
      },
      onDismiss = onDismiss,
    )
  }
}

@Composable
private fun HabitDetailDialog(
  day: PlanDayUi,
  item: PlanCalendarItem,
  canToggle: Boolean,
  onToggle: () -> Unit,
  onEdit: () -> Unit,
  onDismiss: () -> Unit,
) {
  val showTick = canToggle && item.habitId != null
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = item.title, style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink)
        StatusChip(
          text = "นิสัยเล็ก",
          tone = if (item.habitDone) SemanticTone.GREY else SemanticTone.GREEN,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item.habitSub?.takeIf { it.isNotBlank() }?.let { sub ->
          Text(text = sub, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
        }
        Text(text = habitWhenText(day, item), style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        item.habitStreakText?.takeIf { it.isNotBlank() }?.let { streak ->
          Text(text = streak, style = MaterialTheme.typography.bodySmall, color = HakuColors.GreenInk)
        }
      }
    },
    dismissButton = {
      CapsuleButton(text = "แก้นิสัย", onClick = onEdit, outline = true)
    },
    confirmButton = {
      if (showTick) {
        CapsuleButton(text = if (item.habitDone) "ยกเลิกทำแล้ว" else "ทำแล้ว", onClick = onToggle)
      } else {
        TextButton(onClick = onDismiss, modifier = Modifier.defaultMinSize(minHeight = 44.dp)) {
          Text(text = "ปิด", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
        }
      }
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

private fun habitWhenText(day: PlanDayUi, item: PlanCalendarItem): String {
  val raw = item.timeText.orEmpty().trim()
  if (item.allDay || raw.isEmpty() || raw == "ทั้งวัน") return "ทั้งวัน"
  if (raw == "หลังนัดสุดท้าย") return "หลังนัดสุดท้าย"
  val dayLabel = if (day.isToday) "วันนี้" else runCatching { ThaiDateFormat.weekdayShortDate(day.day) }
    .getOrElse { "${day.weekday} ${day.dayOfMonth}" }
  return "$dayLabel $raw"
}

@Composable
private fun SuggestionDetailDialog(
  day: PlanDayUi,
  item: PlanCalendarItem,
  tzOffsetMinutes: Int,
  onAccept: () -> Unit,
  onSnooze: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = item.title,
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = formatDateLabel(day), style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        Text(text = timeRangeText(item, tzOffsetMinutes), style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
        item.reason?.takeIf { it.isNotBlank() }?.let { reason ->
          Text(
            text = reason,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.VioletInk,
          )
        }
      }
    },
    dismissButton = {
      CapsuleButton(text = "ไม่ใช่ตอนนี้", onClick = onSnooze, outline = true)
    },
    confirmButton = {
      CapsuleButton(text = "ใส่ตาราง", onClick = onAccept)
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun OfferDetailDialog(
  day: PlanDayUi,
  item: PlanCalendarItem,
  tzOffsetMinutes: Int,
  onAccept: () -> Unit,
  onDecline: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = item.title,
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = formatDateLabel(day), style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        Text(text = timeRangeText(item, tzOffsetMinutes), style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
        Text(
          text = "Haku เสนอ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.VioletInk,
        )
      }
    },
    dismissButton = {
      CapsuleButton(text = "ไม่ใช่", onClick = onDecline, outline = true)
    },
    confirmButton = {
      CapsuleButton(text = "เพิ่ม", onClick = onAccept)
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun TaskDetailDialog(
  day: PlanDayUi,
  item: PlanCalendarItem,
  onDismiss: () -> Unit,
) {
  val dateLabel = formatDateLabel(day)
  val timeLabel = if (item.startMinuteOfDay == null) "ทั้งวัน" else item.timeText.orEmpty().ifBlank { "ทั้งวัน" }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = item.title,
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = dateLabel, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        Text(text = timeLabel, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
        Text(text = "งาน", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(text = "ปิด", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
      }
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun AppointmentDetailDialog(
  day: PlanDayUi,
  item: PlanCalendarItem,
  tzOffsetMinutes: Int,
  loadDetail: suspend (Long) -> CalendarEventDetail?,
  loadInvites: suspend (Long) -> List<AppointmentInviteUi>,
  loadNoteSummary: suspend (Long) -> AppointmentNoteSummaryUi?,
  openEvent: (Long, Long?, Long?) -> Unit,
  onSetImportance: (Long, AppointmentImportance) -> Unit,
  onOpenInviteTask: (String) -> Unit,
  onOpenNotePage: (String) -> Unit,
  onCreateNotePage: (eventId: Long, title: String, day: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val uriHandler = LocalUriHandler.current
  val eventId = item.eventId
  var detail by remember(item.id, eventId) { mutableStateOf<CalendarEventDetail?>(null) }
  var invites by remember(item.id, eventId) { mutableStateOf<List<AppointmentInviteUi>>(emptyList()) }
  var noteSummary by remember(item.id, eventId) { mutableStateOf<AppointmentNoteSummaryUi?>(null) }
  var noteLoaded by remember(item.id, eventId) { mutableStateOf(false) }
  var loading by remember(item.id, eventId) { mutableStateOf(eventId != null) }
  var selectedImportance by remember(item.id, eventId) { mutableStateOf(importanceOf(item.tone)) }

  LaunchedEffect(item.id, eventId) {
    if (eventId == null) {
      detail = null
      invites = emptyList()
      noteSummary = null
      noteLoaded = false
      loading = false
      return@LaunchedEffect
    }
    loading = true
    invites = runCatching { loadInvites(eventId) }.getOrDefault(emptyList())
    noteSummary = runCatching { loadNoteSummary(eventId) }.getOrNull()
    noteLoaded = true
    detail = runCatching { loadDetail(eventId) }.getOrNull()
    loading = false
  }

  val displayTone = toneForImportance(selectedImportance)
  val colors = itemColors(item.copy(tone = displayTone), toneOf(displayTone))
  val calendarLabel = detail?.calendarName?.takeIf { it.isNotBlank() } ?: "นัดในปฏิทินเครื่อง"

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = item.title,
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Box(
            modifier = Modifier
              .size(10.dp)
              .background(colors.strong, RoundedCornerShape(3.dp)),
          )
          Text(
            text = calendarLabel,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
        }
      }
    },
    text = {
      AppointmentDetailBody(
        dateLabel = formatDateLabel(day),
        timeLabel = timeRangeText(item, tzOffsetMinutes),
        location = (detail?.location ?: item.location)?.trim()?.takeIf { it.isNotEmpty() },
        detail = detail,
        loading = loading,
        selectedImportance = if (eventId != null) selectedImportance else null,
        onSelectImportance = eventId?.let { id ->
          { value ->
            if (value != selectedImportance) {
              selectedImportance = value
              onSetImportance(id, value)
            }
          }
        },
        onOpenUri = { uri -> runCatching { uriHandler.openUri(uri) } },
        invites = invites,
        onOpenInviteTask = { taskId ->
          onDismiss()
          onOpenInviteTask(taskId)
        },
        showNoteSection = eventId != null && noteLoaded,
        noteSummary = noteSummary,
        onOpenNotePage = { pageId ->
          onDismiss()
          onOpenNotePage(pageId)
        },
        onCreateNotePage = {
          if (eventId != null) {
            onDismiss()
            onCreateNotePage(eventId, item.title, day.day)
          }
        },
      )
    },
    dismissButton = if (eventId != null) {
      {
        TextButton(
          onClick = { openEvent(eventId, item.beginUtcMs, item.endUtcMs) },
        ) {
          Text(
            text = "เปิดในปฏิทินเครื่อง",
            style = MaterialTheme.typography.labelLarge,
            color = HakuColors.BlueInk,
          )
        }
      }
    } else {
      null
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(text = "ปิด", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
      }
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun AppointmentDetailBody(
  dateLabel: String,
  timeLabel: String,
  location: String?,
  detail: CalendarEventDetail?,
  loading: Boolean,
  selectedImportance: AppointmentImportance?,
  onSelectImportance: ((AppointmentImportance) -> Unit)?,
  onOpenUri: (String) -> Unit,
  invites: List<AppointmentInviteUi> = emptyList(),
  onOpenInviteTask: (String) -> Unit = {},
  showNoteSection: Boolean = false,
  noteSummary: AppointmentNoteSummaryUi? = null,
  onOpenNotePage: (String) -> Unit = {},
  onCreateNotePage: () -> Unit = {},
) {
  val meetingUrl = detail?.meetingUrl ?: findMeetingUrl(location)
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(text = dateLabel, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
      Text(text = timeLabel, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
    }

    if (location != null) {
      LocationRow(location = location, onOpen = { onOpenUri("geo:0,0?q=${encodeUriQueryComponent(location)}") })
    }

    if (selectedImportance != null && onSelectImportance != null) {
      AppointmentImportanceSection(
        selected = selectedImportance,
        isRecurring = detail?.isRecurring == true,
        onSelect = onSelectImportance,
      )
    }

    if (meetingUrl != null) {
      CapsuleButton(
        text = "เข้าประชุม",
        onClick = { onOpenUri(meetingUrl) },
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (loading) {
      LoadingDetailRow()
    }

    if (detail != null) {
      DetailMetadataSection(detail = detail)
      detail.description?.takeIf { it.isNotBlank() }?.let { description ->
        DescriptionSection(description = description)
      }
    }

    if (invites.isNotEmpty()) {
      AppointmentInvitesSection(invites = invites, onOpenTask = onOpenInviteTask)
    }

    if (showNoteSection) {
      AppointmentNoteSection(
        summary = noteSummary,
        onOpenNotePage = onOpenNotePage,
        onCreateNotePage = onCreateNotePage,
      )
    }
  }
}

@Composable
private fun AppointmentNoteSection(
  summary: AppointmentNoteSummaryUi?,
  onOpenNotePage: (String) -> Unit,
  onCreateNotePage: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    HorizontalDivider(color = HakuColors.Line)
    Text(
      text = "บันทึก",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
    if (summary != null) {
      summary.previewText?.takeIf { it.isNotBlank() }?.let { preview ->
        Text(
          text = preview,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      summary.attachmentsLabel()?.let { label ->
        Text(
          text = label,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
      CapsuleButton(
        text = "เปิดบันทึก",
        onClick = { onOpenNotePage(summary.pageId) },
        outline = true,
      )
    } else {
      CapsuleButton(
        text = "เขียนบันทึก",
        onClick = onCreateNotePage,
        outline = true,
      )
    }
  }
}

@Composable
private fun AppointmentInvitesSection(
  invites: List<AppointmentInviteUi>,
  onOpenTask: (String) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    HorizontalDivider(color = HakuColors.Line)
    Text(
      text = "คนที่ชวน",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(top = 6.dp),
    )
    invites.forEachIndexed { index, invite ->
      val statusColor = when {
        invite.statusText.startsWith("ตอบแล้ว") -> HakuColors.GreenInk
        invite.statusText.endsWith("รอตอบ") -> HakuColors.OrangeInk
        else -> HakuColors.Muted
      }
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Small)
          .clickable(role = Role.Button, onClick = { onOpenTask(invite.taskId) })
          .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = invite.assigneeName,
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = invite.statusText,
            style = MaterialTheme.typography.bodySmall,
            color = statusColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Icon(
          imageVector = HakuIcons.Chevron,
          contentDescription = null,
          tint = HakuColors.Muted,
          modifier = Modifier.size(16.dp),
        )
      }
      if (index < invites.lastIndex) {
        HorizontalDivider(color = HakuColors.Line)
      }
    }
  }
}

@Composable
private fun LocationRow(location: String, onOpen: () -> Unit) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Small)
      .clickable(role = Role.Button, onClickLabel = "เปิดแผนที่", onClick = onOpen)
      .padding(vertical = 4.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = "สถานที่",
      style = calendarMicroTextStyle(),
      color = HakuColors.Muted,
    )
    Text(
      text = location,
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.BlueInk,
    )
  }
}

@Composable
private fun LoadingDetailRow() {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(16.dp),
      strokeWidth = 2.dp,
      color = HakuColors.Muted,
    )
    Text(
      text = "กำลังโหลดรายละเอียด…",
      style = calendarMicroTextStyle(),
      color = HakuColors.Muted,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailMetadataSection(detail: CalendarEventDetail) {
  val organizer = detail.organizer?.takeIf { it.isNotBlank() }
  val statusLabel = detail.selfStatus.thaiLabel()
  val hasAny = organizer != null || detail.attendeeCount > 0 || statusLabel != null || detail.isRecurring
  if (!hasAny) return

  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (organizer != null) {
      Text(
        text = "ผู้จัด: $organizer",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Body,
      )
    }
    if (detail.attendeeCount > 0) {
      Text(
        text = "ผู้เข้าร่วม ${detail.attendeeCount} คน",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Body,
      )
    }
    if (statusLabel != null || detail.isRecurring) {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (statusLabel != null) {
          StatusChip(
            text = statusLabel,
            tone = selfStatusTone(detail.selfStatus),
            showCheck = detail.selfStatus == SelfStatus.ACCEPTED,
          )
        }
        if (detail.isRecurring) {
          StatusChip(text = "นัดซ้ำ", tone = SemanticTone.GREY)
        }
      }
    }
  }
}

@Composable
private fun DescriptionSection(description: String) {
  var expanded by remember(description) { mutableStateOf(false) }
  var hasOverflow by remember(description) { mutableStateOf(false) }

  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    HorizontalDivider(color = HakuColors.Line)
    Text(
      text = description,
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Body,
      maxLines = if (expanded) Int.MAX_VALUE else DESCRIPTION_PREVIEW_LINES,
      overflow = TextOverflow.Ellipsis,
      onTextLayout = { result ->
        if (!expanded) hasOverflow = result.hasVisualOverflow
      },
      modifier = Modifier.padding(top = 6.dp),
    )
    if (hasOverflow || expanded) {
      TextButton(onClick = { expanded = !expanded }) {
        Text(
          text = if (expanded) "ย่อ" else "ดูทั้งหมด",
          style = MaterialTheme.typography.labelLarge,
          color = HakuColors.Ink,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppointmentImportanceSection(
  selected: AppointmentImportance,
  isRecurring: Boolean,
  onSelect: (AppointmentImportance) -> Unit,
) {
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
      AppointmentImportanceChip(
        label = "ด่วน",
        tone = SemanticTone.RED,
        selected = selected == AppointmentImportance.URGENT,
        onClick = { onSelect(AppointmentImportance.URGENT) },
      )
      AppointmentImportanceChip(
        label = "สำคัญ",
        tone = SemanticTone.BLUE,
        selected = selected == AppointmentImportance.IMPORTANT,
        onClick = { onSelect(AppointmentImportance.IMPORTANT) },
      )
      AppointmentImportanceChip(
        label = "ปกติ",
        tone = SemanticTone.GREY,
        selected = selected == AppointmentImportance.NORMAL,
        onClick = { onSelect(AppointmentImportance.NORMAL) },
      )
    }
    Text(
      text = "เก็บใน Haku เท่านั้น ไม่แก้ปฏิทินเครื่อง",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
    if (isRecurring) {
      Text(
        text = "ใช้กับนัดนี้ทุกครั้งที่ซ้ำ",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
}

@Composable
private fun AppointmentImportanceChip(
  label: String,
  tone: SemanticTone,
  selected: Boolean,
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
      .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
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

private fun importanceOf(tone: PlanItemTone): AppointmentImportance = when (tone) {
  PlanItemTone.URGENT -> AppointmentImportance.URGENT
  PlanItemTone.IMPORTANT -> AppointmentImportance.IMPORTANT
  PlanItemTone.NORMAL, PlanItemTone.OFFERED -> AppointmentImportance.NORMAL
}

private fun toneForImportance(importance: AppointmentImportance): PlanItemTone = when (importance) {
  AppointmentImportance.URGENT -> PlanItemTone.URGENT
  AppointmentImportance.IMPORTANT -> PlanItemTone.IMPORTANT
  AppointmentImportance.NORMAL -> PlanItemTone.NORMAL
}

private fun selfStatusTone(status: SelfStatus): SemanticTone = when (status) {
  SelfStatus.ACCEPTED -> SemanticTone.GREEN
  SelfStatus.DECLINED -> SemanticTone.RED
  SelfStatus.TENTATIVE -> SemanticTone.ORANGE
  SelfStatus.NO_REPLY, SelfStatus.NONE -> SemanticTone.GREY
}

private fun formatDateLabel(day: PlanDayUi): String =
  runCatching { ThaiDateFormat.dayHeader(day.day) }
    .getOrElse { "${day.weekday} ${day.dayOfMonth}" }
