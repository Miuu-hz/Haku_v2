package com.bbpillow.haku.surface.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.stats.PLUS_FOR_SALE
import com.bbpillow.haku.surface.components.AccentRow
import com.bbpillow.haku.surface.components.BarSegment
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DecisionsSection
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.StackedBar
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.tasks.AiTaskBadge
import com.bbpillow.haku.surface.tasks.FlatTaskRow
import com.bbpillow.haku.surface.tasks.TaskDueText
import com.bbpillow.haku.surface.tasks.TaskStatusBadge
import com.bbpillow.haku.surface.tasks.taskLeftBar
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskCounts

private val MAX_CONTENT_WIDTH = 640.dp

private fun Modifier.documentWidth(): Modifier = widthIn(max = MAX_CONTENT_WIDTH).fillMaxWidth()

@Composable
fun HomeBriefScreen(
  state: HomeBriefUiState,
  isCapturing: Boolean,
  onOpenDay: (String) -> Unit,
  modifier: Modifier = Modifier,
  /** The weekly card's Plus upsell (P9.4). */
  onOpenPlus: () -> Unit = {},
  /** The stats row opens the stats screen (P2.8: week/month/year + comparison). */
  onOpenStats: () -> Unit = {},
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  onOpenTasks: () -> Unit = {},
  onConfirmDecision: (String) -> Unit = {},
  onDismissDecision: (String) -> Unit = {},
  /** Result of the last tap on a decision, e.g. a calendar permission problem; null = nothing to say. */
  decisionMessage: String? = null,
  onOpenTask: (String) -> Unit = {},
  onOpenBoard: () -> Unit = onOpenTasks,
  onOpenCalendar: () -> Unit = onOpenTasks,
  onEnableAfternoonInvite: () -> Unit = {},
  onDismissAfternoonInvite: () -> Unit = {},
  /** P5.10 important mails; draws nothing when there are none. */
  mailCard: @Composable () -> Unit = {},
) {
  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = contentPadding,
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(0.dp),
  ) {
    if (state.isDayOne) {
      item { DayOne(state, isCapturing) }
      return@LazyColumn
    }
    item { HomeHeader(state.todayLabel.ifEmpty { state.headline }, onOpenStats = onOpenStats, onOpenPlus = onOpenPlus) }
    if (state.showAfternoonInvite) {
      item {
        AfternoonInviteCallout(
          onEnable = onEnableAfternoonInvite,
          onDismiss = onDismissAfternoonInvite,
        )
      }
    }
    val apptCount = state.appointments?.let { it.rows.size + it.moreCount } ?: 0
    if (apptCount > 0 || state.waitingReplyCount > 0 || state.activeGoals.isNotEmpty()) {
      item { HomeProperties(state, apptCount, onOpenCalendar) }
    }
    if (state.taskCounts.total > 0) {
      item { HomeTasksBar(state.taskCounts) }
    }
    item {
      TopTasksSection(
        topTasks = state.topTasks,
        onOpenTask = onOpenTask,
        onOpenTasks = onOpenTasks,
        onOpenBoard = onOpenBoard,
        onOpenCalendar = onOpenCalendar,
      )
    }
    val hasDecisions = state.decisions.isNotEmpty() || decisionMessage != null
    if (hasDecisions) {
      item {
        Box(Modifier.documentWidth().padding(top = 12.dp, bottom = 4.dp)) {
          DecisionsSection(
            decisions = state.decisions,
            decisionMessage = decisionMessage,
            onConfirm = onConfirmDecision,
            onDismiss = onDismissDecision,
            showHeader = false,
            dashed = false, // ThC1: a left-bar callout on the page, not a dashed box
          )
        }
      }
    }
    item { Box(Modifier.documentWidth()) { mailCard() } }
    val topTasksEndedWithDivider = state.topTasks.isNotEmpty() && !hasDecisions
    item { YesterdaySection(state, onOpenDay, showTopDivider = !topTasksEndedWithDivider) }
    // the design has no capture line; it stays only for the case the user must act on
    if (!isCapturing) item { CaptureStatus(isCapturing = false) }
  }
}

@Composable
private fun HomeHeader(title: String, onOpenStats: () -> Unit, onOpenPlus: () -> Unit) {
  Column(
    modifier = Modifier.documentWidth().padding(top = 4.dp, bottom = 6.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "พื้นที่ของฉัน / วันนี้",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.weight(1f),
      )
      StatusChip("ในเครื่อง", SemanticTone.GREY)
      HomePageMenu(onOpenStats, onOpenPlus)
    }
    Text(
      text = title,
      style = MaterialTheme.typography.headlineMedium,
      color = HakuColors.Ink,
      modifier = Modifier.fillMaxWidth().semantics { heading() },
    )
  }
}

/** ThC1's ⋯ page menu: what used to be the weekly card and its Plus upsell. */
@Composable
private fun HomePageMenu(onOpenStats: () -> Unit, onOpenPlus: () -> Unit) {
  var open by remember { mutableStateOf(false) }
  Box {
    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(CircleShape)
        .clickable(role = Role.Button, onClickLabel = "เมนูหน้า") { open = true },
      contentAlignment = Alignment.Center,
    ) {
      Icon(HakuIcons.More, contentDescription = "เมนูหน้า", tint = HakuColors.Body, modifier = Modifier.size(20.dp))
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      DropdownMenuItem(text = { Text("สถิติสัปดาห์นี้") }, onClick = { open = false; onOpenStats() })
      if (PLUS_FOR_SALE) {
        DropdownMenuItem(text = { Text("เทียบกับสัปดาห์ก่อน · Haku Plus") }, onClick = { open = false; onOpenPlus() })
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeProperties(state: HomeBriefUiState, apptCount: Int, onOpenCalendar: () -> Unit) {
  Column(
    modifier = Modifier.documentWidth().padding(top = 2.dp, bottom = 4.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    if (apptCount > 0) {
      PropertyRow(HakuIcons.Calendar, "นัด", onClick = onOpenCalendar) {
        StatusChip("$apptCount รายการ", SemanticTone.GREY)
      }
    }
    if (state.waitingReplyCount > 0) {
      PropertyRow(HakuIcons.Chat, "รอตอบ") {
        StatusChip("${state.waitingReplyCount} คน", SemanticTone.ORANGE)
      }
    }
    if (state.activeGoals.isNotEmpty()) {
      PropertyRow(HakuIcons.Flag, "เป้าฤดูนี้") {
        state.activeGoals.forEach { goalTitle ->
          ImportanceFlag(goalTitle, SemanticTone.BLUE)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PropertyRow(
  icon: ImageVector,
  label: String,
  onClick: (() -> Unit)? = null,
  chips: @Composable () -> Unit,
) {
  val tap = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
  Row(
    modifier = Modifier.fillMaxWidth().then(tap).defaultMinSize(minHeight = if (onClick != null) 44.dp else 36.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(icon, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(16.dp))
    Text(label, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, modifier = Modifier.width(104.dp))
    FlowRow(
      modifier = Modifier.weight(1f),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      chips()
    }
  }
}

@Composable
private fun HomeTasksBar(taskCounts: TaskCounts) {
  val total = taskCounts.total
  val urgentTotal = taskCounts.importantUrgent + taskCounts.urgent
  StackedBar(
    segments = listOf(
      BarSegment("ด่วน", urgentTotal.toFloat(), "$urgentTotal", HakuColors.Red),
      BarSegment("สำคัญ", taskCounts.important.toFloat(), "${taskCounts.important}", HakuColors.Blue),
      BarSegment("ปกติ", taskCounts.someday.toFloat(), "${taskCounts.someday}", HakuColors.LineStrong),
    ),
    totalLabel = "งานค้าง $total",
    modifier = Modifier.documentWidth().padding(top = 12.dp, bottom = 4.dp),
  )
}

@Composable
private fun TopTasksSection(
  topTasks: List<FlatTaskRow>,
  onOpenTask: (String) -> Unit,
  onOpenTasks: () -> Unit,
  onOpenBoard: () -> Unit,
  onOpenCalendar: () -> Unit,
) {
  val rows = topTasks.take(HomeBriefPresenter.TOP_TASKS)
  Column(modifier = Modifier.documentWidth().padding(top = 14.dp)) {
    SectionActionHeader(title = "งาน", actionText = "ดูทั้งหมด", onAction = onOpenTasks)
    TaskViewTabs(onOpenBoard = onOpenBoard, onOpenCalendar = onOpenCalendar)
    HorizontalDivider(color = HakuColors.Line)
    if (rows.isEmpty()) {
      Text(
        text = "ไม่มีงานค้าง",
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Muted,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
      )
      return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val full = maxWidth >= FULL_TABLE_MIN_WIDTH
      Column(Modifier.fillMaxWidth()) {
        TaskTableHeader(full)
        HorizontalDivider(color = HakuColors.Line)
        rows.forEach { row ->
          HomeTopTaskRow(row, full, divider = true, onClick = { onOpenTask(row.id) })
        }
      }
    }
  }
}

@Composable
private fun TaskViewTabs(
  onOpenBoard: () -> Unit,
  onOpenCalendar: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(18.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    TaskViewTab(label = "ตาราง", icon = HakuIcons.Table, selected = true, onClick = {})
    TaskViewTab(label = "บอร์ด", icon = HakuIcons.Board, selected = false, onClick = onOpenBoard)
    TaskViewTab(label = "ปฏิทิน", icon = HakuIcons.Calendar, selected = false, onClick = onOpenCalendar)
  }
}

@Composable
private fun TaskViewTab(
  label: String,
  icon: ImageVector,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val ink = HakuColors.Ink
  val color = if (selected) ink else HakuColors.Muted
  Row(
    modifier = Modifier
      .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
      .clip(HakuRadius.Small)
      .selectable(selected = selected, role = Role.Tab, onClick = onClick)
      .then(
        if (selected) {
          Modifier.drawBehind {
            val h = 2.dp.toPx()
            drawRect(ink, topLeft = Offset(0f, size.height - h), size = Size(size.width, h))
          }
        } else {
          Modifier
        },
      )
      .padding(horizontal = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      color = color,
      maxLines = 1,
    )
  }
}

// width below this (outer screen about 344dp or narrower) drops ผู้รับ and ความสำคัญ
private val FULL_TABLE_MIN_WIDTH = 520.dp
private val StatusColWidth = 108.dp
private val AssigneeColWidth = 72.dp
private val DueColWidth = 80.dp
private val ImportanceColWidth = 76.dp

@Composable
private fun HeaderCell(text: String, modifier: Modifier) {
  Text(text, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = modifier)
}

@Composable
private fun TaskTableHeader(full: Boolean) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    HeaderCell("ชื่องาน", Modifier.weight(1f))
    HeaderCell("สถานะ", Modifier.width(StatusColWidth))
    if (full) HeaderCell("ผู้รับ", Modifier.width(AssigneeColWidth))
    HeaderCell("กำหนด", Modifier.width(DueColWidth))
    if (full) HeaderCell("ความสำคัญ", Modifier.width(ImportanceColWidth))
  }
}

@Composable
private fun HomeTopTaskRow(row: FlatTaskRow, full: Boolean, divider: Boolean, onClick: () -> Unit) {
  AccentRow(
    modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    leftBar = taskLeftBar(row.quadrant, row.isOverdue, row.isDone),
    divider = divider,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).padding(end = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        text = row.title,
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Ink,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Box(Modifier.width(StatusColWidth)) { RowStatusChip(row) }
      if (full) AssigneeCell(row, Modifier.width(AssigneeColWidth))
      TaskDueText(
        dueText = row.dueText,
        isOverdue = row.isOverdue,
        quadrant = row.quadrant,
        isDone = row.isDone,
        modifier = Modifier.width(DueColWidth),
        emptyPlaceholder = "—",
      )
      if (full) Box(Modifier.width(ImportanceColWidth)) { RowImportanceChip(row) }
    }
  }
}

/** "ร่าง" (grey: the user's own unsent task; violet is only Haku speaking) for a delegated task never sent, else the same badge the task table uses. */
@Composable
private fun RowStatusChip(row: FlatTaskRow) {
  val aiRunning = row.aiRunning
  when {
    aiRunning != null -> AiTaskBadge(aiRunning)
    row.isDraft -> StatusChip("ร่าง", SemanticTone.GREY)
    else -> TaskStatusBadge(row.status, row.isOverdue)
  }
}

@Composable
private fun RowImportanceChip(row: FlatTaskRow) {
  when {
    row.isUrgent -> ImportanceFlag("ด่วน", SemanticTone.RED)
    row.important -> ImportanceFlag("สำคัญ", SemanticTone.BLUE)
    else -> StatusChip("ปกติ", SemanticTone.GREY)
  }
}

@Composable
private fun AssigneeCell(row: FlatTaskRow, modifier: Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Box(Modifier.size(20.dp).background(HakuColors.GreySoft, CircleShape), contentAlignment = Alignment.Center) {
      Text(row.assigneeInitial, style = HakuText.micro, color = HakuColors.GreyInk)
    }
    Text(
      text = row.assigneeText,
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Body,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun SectionActionHeader(
  title: String,
  actionText: String,
  onAction: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      color = HakuColors.Ink,
      modifier = Modifier.weight(1f).semantics { heading() },
    )
    Box(
      modifier = Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClick = onAction)
        .padding(horizontal = 8.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(actionText, style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
    }
  }
}

@Composable
private fun YesterdaySection(
  state: HomeBriefUiState,
  onOpenDay: (String) -> Unit,
  showTopDivider: Boolean,
) {
  val day = state.yesterdayDay.ifEmpty { state.storyDay }
  val lines = if (state.yesterdayDay.isNotEmpty()) state.yesterdayLines else state.storyLines

  Column(modifier = Modifier.documentWidth()) {
    if (showTopDivider) {
      Spacer(Modifier.height(10.dp))
      HorizontalDivider(color = HakuColors.Line)
      Spacer(Modifier.height(14.dp))
    } else {
      Spacer(Modifier.height(14.dp))
    }
    SectionActionHeader(
      title = "Haku จดให้เมื่อวาน",
      actionText = "ดูทั้งหมด",
      onAction = { if (day.isNotEmpty()) onOpenDay(day) },
    )
    if (lines.isEmpty()) {
      Text(
        text = "ยังไม่มีบันทึกของเมื่อวาน",
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Muted,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
      )
    } else {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Small)
          .then(if (day.isNotEmpty()) Modifier.clickable(role = Role.Button) { onOpenDay(day) } else Modifier),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        lines.forEach { line ->
          BulletLine(line)
        }
      }
    }
  }
}

@Composable
private fun BulletLine(text: String) {
  Row(
    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 36.dp).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("•", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
  }
}

/** A6: day one, nothing recorded yet. */
@Composable
private fun DayOne(state: HomeBriefUiState, isCapturing: Boolean) {
  Column(Modifier.documentWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(HakuIcons.Box, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(40.dp))
    Text(state.greeting, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, modifier = Modifier.padding(top = 32.dp))
    Text(state.headline, style = MaterialTheme.typography.headlineMedium, color = HakuColors.Ink, textAlign = TextAlign.Center)
    Text(
      "ใช้ชีวิตตามปกติ แล้วเย็นนี้กลับมาดูเรื่องราวของวันนี้",
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Muted,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
    )
    CaptureStatus(isCapturing)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptureStatus(isCapturing: Boolean) {
  FlowRow(
    modifier = Modifier.documentWidth().padding(top = 10.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    StatusChip(
      text = if (isCapturing) "กำลังบันทึก" else "ปิดอยู่",
      tone = if (isCapturing) SemanticTone.GREEN else SemanticTone.ORANGE,
    )
    Text(
      text = if (isCapturing) "กำลังบันทึกการเดินทาง" else "ยังไม่ได้เปิดการบันทึกการเดินทาง",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Body,
      modifier = Modifier.align(Alignment.CenterVertically),
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AfternoonInviteCallout(
  onEnable: () -> Unit,
  onDismiss: () -> Unit,
) {
  HakuCallout(
    modifier = Modifier.documentWidth().padding(top = 12.dp, bottom = 4.dp),
    label = "Haku เสนอ",
  ) {
    Text(
      text = "ให้ Haku ทักเตรียมงานพรุ่งนี้ตอน 14:00 ไหม",
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Ink,
    )
    FlowRow(
      modifier = Modifier.padding(top = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      CapsuleButton("เปิดใช้งาน", onEnable)
      CapsuleButton("ไว้ทีหลัง", onDismiss, outline = true)
    }
  }
}
