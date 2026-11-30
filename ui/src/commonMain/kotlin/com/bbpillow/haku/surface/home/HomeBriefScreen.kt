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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.AccentRow
import com.bbpillow.haku.surface.components.BarSegment
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DecisionsSection
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.StackedBar
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.tasks.FlatTaskRow
import com.bbpillow.haku.surface.tasks.TaskDueText
import com.bbpillow.haku.surface.tasks.TaskStatusBadge
import com.bbpillow.haku.surface.tasks.taskLeftBar
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskCounts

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
  /** e.g. "Gemma E2B พร้อม · ย่อยความจำตอนชาร์จ"; null = line hidden. */
  modelLine: String? = null,
  onOpenTasks: () -> Unit = {},
  onConfirmDecision: (String) -> Unit = {},
  onDismissDecision: (String) -> Unit = {},
  /** Result of the last tap on a decision, e.g. a calendar permission problem; null = nothing to say. */
  decisionMessage: String? = null,
  onOpenTask: (String) -> Unit = {},
) {
  LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    if (state.isDayOne) {
      item { DayOne(state, isCapturing) }
      return@LazyColumn
    }
    item { HomeHeader(state.todayLabel.ifEmpty { state.headline }) }
    val apptCount = state.appointments?.let { it.rows.size + it.moreCount } ?: 0
    if (apptCount > 0 || state.waitingReplyCount > 0 || state.decisions.isNotEmpty()) {
      item { HomeProperties(state, apptCount) }
    }
    item { HomeTasksBar(state.taskCounts) }
    item { TopTasksSection(state.topTasks, onOpenTask = onOpenTask, onOpenTasks = onOpenTasks) }
    if (state.decisions.isNotEmpty() || decisionMessage != null) {
      item {
        DecisionsSection(
          decisions = state.decisions,
          decisionMessage = decisionMessage,
          onConfirm = onConfirmDecision,
          onDismiss = onDismissDecision,
        )
      }
    }
    item { AppointmentsCard(state.appointments) }
    item { StorySection(state, onOpenDay) }
    state.weekly?.let { weekly ->
      item { WeeklySection(weekly, onOpenStats, onOpenPlus) }
    }
    modelLine?.let { line -> item { ModelLineStatus(line) } }
    // the design has no capture line; it stays only for the case the user must act on
    if (!isCapturing) item { CaptureStatus(isCapturing = false) }
  }
}

@Composable
private fun HomeHeader(title: String) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text("พื้นที่ของฉัน / วันนี้", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      StatusChip("ในเครื่อง", SemanticTone.GREY)
    }
    Text(
      text = title,
      style = MaterialTheme.typography.headlineMedium,
      color = HakuColors.Ink,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun HomeProperties(state: HomeBriefUiState, apptCount: Int) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (apptCount > 0) {
      PropertyRow(HakuIcons.Calendar, "นัด", "$apptCount รายการ", SemanticTone.GREY)
    }
    if (state.waitingReplyCount > 0) {
      PropertyRow(HakuIcons.Chat, "รอตอบ", "${state.waitingReplyCount} คน", SemanticTone.ORANGE)
    }
    if (state.decisions.isNotEmpty()) {
      PropertyRow(HakuIcons.Spark, "รอคุณตัดสิน", "${state.decisions.size}", SemanticTone.ORANGE)
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PropertyRow(
  icon: ImageVector,
  label: String,
  chipText: String,
  tone: SemanticTone,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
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
      StatusChip(chipText, tone)
    }
  }
}

@Composable
private fun HomeTasksBar(taskCounts: TaskCounts) {
  val total = taskCounts.total
  val urgentTotal = taskCounts.importantUrgent + taskCounts.urgent
  if (total > 0) {
    SurfaceCard(Modifier.fillMaxWidth()) {
      StackedBar(
        segments = listOf(
          BarSegment("ด่วน", urgentTotal.toFloat(), "$urgentTotal", HakuColors.Red),
          BarSegment("สำคัญ", taskCounts.important.toFloat(), "${taskCounts.important}", HakuColors.Blue),
          BarSegment("ปกติ", taskCounts.someday.toFloat(), "${taskCounts.someday}", HakuColors.Grey),
        ),
        totalLabel = "งานค้าง $total",
      )
    }
  } else {
    Text(
      text = "ไม่มีงานค้าง",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
  }
}

@Composable
private fun TopTasksSection(
  topTasks: List<FlatTaskRow>,
  onOpenTask: (String) -> Unit,
  onOpenTasks: () -> Unit,
) {
  val rows = topTasks.take(HomeBriefPresenter.TOP_TASKS)
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SectionActionHeader(title = "งาน", actionText = "ดูทั้งหมด", onAction = onOpenTasks)
    if (rows.isEmpty()) {
      SurfaceCard(Modifier.fillMaxWidth()) {
        Text("ไม่มีงานค้าง", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
      }
      return
    }
    SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
      BoxWithConstraints(Modifier.fillMaxWidth()) {
        val full = maxWidth >= FULL_TABLE_MIN_WIDTH
        Column(Modifier.fillMaxWidth()) {
          TaskTableHeader(full)
          HorizontalDivider(color = HakuColors.Line)
          rows.forEachIndexed { index, row ->
            HomeTopTaskRow(row, full, divider = index < rows.lastIndex, onClick = { onOpenTask(row.id) })
          }
        }
      }
    }
  }
}

// card width below this (outer screen about 344dp or narrower) drops ผู้รับ and ความสำคัญ
private val FULL_TABLE_MIN_WIDTH = 340.dp
private val StatusColWidth = 72.dp
private val AssigneeColWidth = 66.dp
private val DueColWidth = 52.dp
private val ImportanceColWidth = 50.dp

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
  if (row.isDraft) StatusChip("ร่าง", SemanticTone.GREY) else TaskStatusBadge(row.status, row.isOverdue)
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
  subtitle: String? = null,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink)
      if (subtitle != null) {
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
    }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorySection(state: HomeBriefUiState, onOpenDay: (String) -> Unit) {
  val title = if (state.period == BriefPeriod.MORNING || state.storyTitle.contains("เมื่อวาน")) {
    "Haku จดให้เมื่อวาน"
  } else {
    "Haku จดให้วันนี้"
  }
  val clickModifier = Modifier
    .fillMaxWidth()
    .clip(HakuRadius.Card)
    .clickable(role = Role.Button) { onOpenDay(state.storyDay) }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SectionActionHeader(
      title = title,
      subtitle = state.storyHeader,
      actionText = "ดูทั้งหมด",
      onAction = { onOpenDay(state.storyDay) },
    )
    val summary = state.storySummary
    when {
      summary != null -> {
        HakuCallout(modifier = clickModifier, label = "Haku") {
          Text(summary, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
          if (state.storyLineCount > 0) {
            FlowRow(
              modifier = Modifier.padding(top = 8.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              StatusChip("จากบันทึก ${state.storyLineCount} รายการ", SemanticTone.GREY)
            }
          }
        }
      }
      state.storyLines.isNotEmpty() -> {
        SurfaceCard(modifier = clickModifier) {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            state.storyLines.forEach { line ->
              BulletLine(line)
            }
          }
          if (state.storyLineCount > 0) {
            FlowRow(
              modifier = Modifier.padding(top = 10.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              StatusChip("จากบันทึก ${state.storyLineCount} รายการ", SemanticTone.GREY)
            }
          }
        }
      }
      else -> {
        SurfaceCard(modifier = clickModifier) {
          Text("ยังไม่มีสรุป", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
        }
      }
    }
  }
}

@Composable
private fun WeeklySection(
  weekly: WeeklyCard,
  onOpenStats: () -> Unit,
  onOpenPlus: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SectionActionHeader(title = "สรุปสัปดาห์นี้", actionText = "ดูสถิติ", onAction = onOpenStats)
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        weekly.lines.forEach { line ->
          BulletLine(line)
        }
      }
    }
    if (weekly.comparisonLocked) {
      CapsuleButton("เทียบกับสัปดาห์ก่อนใน Haku Plus", onOpenPlus, outline = true)
    }
  }
}

@Composable
private fun BulletLine(text: String) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("•", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body, modifier = Modifier.weight(1f))
  }
}

/** Today's calendar: past rows muted, the next one in bold Ink with a grey chip, the rest as "อีก N นัด". */
@Composable
private fun AppointmentsCard(today: TodayAppointments?) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    if (today == null) {
      Text("วันนี้ไม่มีนัด", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      return@SurfaceCard
    }
    Text("วันนี้มีนัด", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
    Spacer(Modifier.height(6.dp))
    today.rows.forEach { row ->
      val color = if (row.isPast) HakuColors.Muted else HakuColors.Ink
      Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(row.timeText, style = MaterialTheme.typography.bodySmall, color = color)
        Text(
          text = row.title,
          style = if (row.isNext) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
          fontWeight = if (row.isNext) FontWeight.Bold else null,
          color = color,
          modifier = Modifier.weight(1f),
        )
        if (row.isNext) StatusChip("ถัดไป", SemanticTone.GREY)
      }
    }
    if (today.moreCount > 0) StatusChip("อีก ${today.moreCount} นัด", SemanticTone.GREY, Modifier.padding(top = 8.dp))
  }
}

@Composable
private fun ModelLineStatus(line: String) {
  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(HakuIcons.Box, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(18.dp))
      Text(line, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body, modifier = Modifier.weight(1f))
    }
  }
}

/** A6: day one, nothing recorded yet. */
@Composable
private fun DayOne(state: HomeBriefUiState, isCapturing: Boolean) {
  Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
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
  SurfaceCard(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
    FlowRow(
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
}

private fun durationText(minutes: Int): String {
  val h = minutes / 60
  val m = minutes % 60
  return when {
    h == 0 -> "$m นาที"
    m == 0 -> "$h ชม."
    else -> "$h ชม. $m นาที"
  }
}
