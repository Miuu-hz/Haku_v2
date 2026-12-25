package com.bbpillow.haku.surface.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.job.AiJobRules
import com.bbpillow.haku.surface.components.AccentRow
import com.bbpillow.haku.surface.components.BarSegment
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StackedBar
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus

private val CheckboxShape = RoundedCornerShape(4.dp)
private val SwatchShape = RoundedCornerShape(3.dp)

private enum class TaskBoardViewMode(val label: String) {
  TABLE("ตาราง"),
  QUADRANT("บอร์ด 4 ช่อง"),
}

private enum class TableTaskFilter(val label: String) {
  ALL("ทั้งหมด"),
  IMPORTANT("สำคัญ"),
  MINE("ของฉัน"),
}

private enum class BoardTaskFilter(val label: String) {
  ALL("ทั้งหมด"),
  URGENT("ด่วน"),
  IMPORTANT("สำคัญ"),
  NORMAL(TaskRules.label(TaskQuadrant.SOMEDAY)),
}

@Composable
@ReadOnlyComposable
internal fun taskLeftBar(quadrant: TaskQuadrant, isOverdue: Boolean, isDone: Boolean = false): Color? {
  if (isDone) return null
  val isUrgent = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.URGENT
  val isImportant = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.IMPORTANT
  return when {
    isUrgent || isOverdue -> HakuColors.Red
    isImportant -> HakuColors.Blue
    else -> null
  }
}

@Composable
fun TaskStatusBadge(status: TaskStatus, isOverdue: Boolean) {
  when {
    status == TaskStatus.DONE -> StatusChip("เสร็จ", SemanticTone.GREY, showCheck = true)
    isOverdue -> StatusChip("เลยกำหนด", SemanticTone.RED)
    else -> when (status) {
      TaskStatus.NOT_STARTED -> StatusChip("ยังไม่เริ่ม", SemanticTone.GREY)
      TaskStatus.IN_PROGRESS -> StatusChip("กำลังทำ", SemanticTone.GREEN)
      TaskStatus.WAITING_REPLY -> StatusChip("รอตอบ", SemanticTone.ORANGE)
      TaskStatus.ACCEPTED -> StatusChip("รับแล้ว", SemanticTone.GREEN)
      TaskStatus.DONE -> StatusChip("เสร็จ", SemanticTone.GREY, showCheck = true)
    }
  }
}

/** "AI ทำ" work: grey while it waits, green while the PC or an AI chat is on it. */
@Composable
internal fun AiTaskBadge(running: Boolean) =
  StatusChip(AiJobRules.statusLabel(running), if (running) SemanticTone.GREEN else SemanticTone.GREY)

@Composable
internal fun TaskCheckbox(
  checked: Boolean,
  description: String,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .size(44.dp)
      .clip(HakuRadius.Small)
      .clickable(role = Role.Button, onClick = onToggle)
      .semantics { contentDescription = description },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .size(18.dp)
        .clip(CheckboxShape)
        .background(if (checked) HakuColors.Ink else Color.Transparent, CheckboxShape)
        .then(if (!checked) Modifier.border(1.6.dp, HakuColors.Grey, CheckboxShape) else Modifier),
      contentAlignment = Alignment.Center,
    ) {
      if (checked) {
        Icon(HakuIcons.Check, contentDescription = null, tint = HakuColors.Surface, modifier = Modifier.size(12.dp))
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskFlagsFlow(
  quadrant: TaskQuadrant,
  modifier: Modifier = Modifier,
  isDone: Boolean = false,
  isOverdue: Boolean = false,
  showNormalChip: Boolean = false,
  showOverdueChip: Boolean = false,
  fromCalendar: Boolean = false,
  aiRunning: Boolean? = null,
) {
  val isUrgent = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.URGENT
  val isImportant = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.IMPORTANT
  FlowRow(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (aiRunning != null) {
      StatusChip("AI ทำ", SemanticTone.GREY)
      AiTaskBadge(aiRunning)
    }
    if (isDone) {
      StatusChip("เสร็จ", SemanticTone.GREY, showCheck = true)
    } else {
      if (isUrgent) ImportanceFlag("ด่วน", SemanticTone.RED)
      if (isImportant) ImportanceFlag("สำคัญ", SemanticTone.BLUE)
      if (!isUrgent && !isImportant && showNormalChip) StatusChip(TaskRules.label(TaskQuadrant.SOMEDAY), SemanticTone.GREY)
      if (showOverdueChip && isOverdue) StatusChip("เลยกำหนด", SemanticTone.RED)
    }
    if (fromCalendar) {
      StatusChip("ปฏิทิน", SemanticTone.GREY)
    }
  }
}

@Composable
internal fun TaskDueText(
  dueText: String?,
  isOverdue: Boolean,
  quadrant: TaskQuadrant,
  isDone: Boolean,
  modifier: Modifier = Modifier,
  emptyPlaceholder: String? = null,
) {
  val text = dueText?.let { if (isOverdue) "เลย $it" else it } ?: emptyPlaceholder ?: return
  val isUrgent = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.URGENT
  val urgentDue = !isDone && dueText != null && (isOverdue || isUrgent)
  Text(
    text = text,
    style = MaterialTheme.typography.bodySmall,
    fontWeight = if (urgentDue) FontWeight.SemiBold else FontWeight.Normal,
    color = if (urgentDue) HakuColors.RedInk else HakuColors.Muted,
    modifier = modifier,
  )
}

/** Reusable task board content supporting the 5-column task database table (`NTaskDb`) and 4-quadrant view. */
@Composable
fun TaskBoardContent(
  state: TasksUiState,
  onToggleDone: (String) -> Unit,
  onOpenTask: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var viewMode by remember { mutableStateOf(TaskBoardViewMode.TABLE) }

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      TaskBoardViewMode.entries.forEach { mode ->
        FilterChip(
          text = mode.label,
          selected = viewMode == mode,
          onClick = { viewMode = mode },
        )
      }
    }

    when (viewMode) {
      TaskBoardViewMode.TABLE -> TaskDatabaseTable(
        state = state,
        onToggleDone = onToggleDone,
        onOpenTask = onOpenTask,
      )
      TaskBoardViewMode.QUADRANT -> QuadrantBoardContent(
        state = state,
        onToggleDone = onToggleDone,
        onOpenTask = onOpenTask,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskDatabaseTable(
  state: TasksUiState,
  onToggleDone: (String) -> Unit,
  onOpenTask: (String) -> Unit,
) {
  var tableFilter by remember { mutableStateOf(TableTaskFilter.ALL) }
  var sortByDue by remember { mutableStateOf(true) }
  var showDone by remember { mutableStateOf(false) }

  val sourceRows = state.allTableRows.ifEmpty { state.flatRows }
  val filteredRows = sourceRows.filter { row ->
    when (tableFilter) {
      TableTaskFilter.ALL -> true
      TableTaskFilter.IMPORTANT -> row.important
      TableTaskFilter.MINE -> row.isMine
    }
  }
  val openFiltered = filteredRows.filter { !it.isDone }
  val doneFiltered = filteredRows.filter { it.isDone }

  val orderedOpen = if (sortByDue) {
    openFiltered
  } else {
    openFiltered.sortedWith(
      compareByDescending<FlatTaskRow> { it.isUrgent }
        .thenByDescending { it.important },
    )
  }
  val visibleRows = if (showDone) orderedOpen + doneFiltered else orderedOpen

  FlowRow(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    FilterChip(
      text = TableTaskFilter.ALL.label,
      selected = tableFilter == TableTaskFilter.ALL,
      onClick = { tableFilter = TableTaskFilter.ALL },
    )
    ImportantFilterChip(
      selected = tableFilter == TableTaskFilter.IMPORTANT,
      onClick = { tableFilter = TableTaskFilter.IMPORTANT },
    )
    FilterChip(
      text = TableTaskFilter.MINE.label,
      selected = tableFilter == TableTaskFilter.MINE,
      onClick = { tableFilter = TableTaskFilter.MINE },
    )
    FilterChip(
      text = "เรียง: กำหนด",
      selected = sortByDue,
      onClick = { sortByDue = !sortByDue },
      role = Role.Button,
    )
  }

  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val tableWidth = maxOf(maxWidth, 546.dp)
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
      ) {
        Column(Modifier.width(tableWidth)) {
          TableHeaderRow()
          HorizontalDivider(color = HakuColors.Line)
          if (visibleRows.isEmpty()) {
            Text(
              text = "ยังไม่มีงานในหมวดนี้",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
          } else {
            visibleRows.forEachIndexed { index, row ->
              TableTaskRow(
                row = row,
                divider = index < visibleRows.lastIndex,
                onToggleDone = { onToggleDone(row.id) },
                onOpen = { onOpenTask(row.id) },
              )
            }
          }
        }
      }
    }
  }

  FlowRow(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.defaultMinSize(minHeight = 44.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      LegendSwatch(HakuColors.Red, "ด่วน")
      LegendSwatch(HakuColors.Blue, "สำคัญไม่ด่วน")
      LegendSwatch(HakuColors.Grey, "ปกติ")
    }

    val toggleText = if (showDone) {
      "แสดงที่เสร็จ ${state.hiddenDoneCount}"
    } else {
      "แสดง ${orderedOpen.size} · ซ่อนที่เสร็จ ${state.hiddenDoneCount}"
    }
    Box(
      modifier = Modifier
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .background(if (showDone) HakuColors.SurfaceSelected else HakuColors.SurfaceSubtle, HakuRadius.Button)
        .border(1.dp, HakuColors.Line, HakuRadius.Button)
        .clickable(role = Role.Button) { showDone = !showDone }
        .padding(horizontal = 12.dp, vertical = 8.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = toggleText,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Body,
      )
    }
  }
}

@Composable
private fun ImportantFilterChip(selected: Boolean, onClick: () -> Unit) {
  val shape = HakuRadius.Button
  val bg = if (selected) HakuColors.Ink else HakuColors.Surface
  val textColor = if (selected) HakuColors.Surface else HakuColors.Ink
  Row(
    modifier = Modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(shape)
      .background(bg, shape)
      .then(if (!selected) Modifier.border(1.dp, HakuColors.LineStrong, shape) else Modifier)
      .selectable(selected = selected, role = Role.Tab, onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(
      imageVector = HakuIcons.Flag,
      contentDescription = null,
      tint = if (selected) HakuColors.Surface else HakuColors.Blue,
      modifier = Modifier.size(13.dp),
    )
    Text(
      text = "สำคัญ",
      style = MaterialTheme.typography.labelLarge,
      color = textColor,
      maxLines = 1,
      softWrap = false,
    )
  }
}

@Composable
private fun TableHeaderRow() {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("ชื่องาน", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.weight(1f))
    Text("สถานะ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.width(112.dp))
    Text("ผู้รับ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.width(88.dp))
    Text("กำหนด", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.width(84.dp))
    Text("ความสำคัญ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.width(78.dp))
  }
}

@Composable
private fun TableTaskRow(
  row: FlatTaskRow,
  divider: Boolean,
  onToggleDone: () -> Unit,
  onOpen: () -> Unit,
) {
  val desc = if (row.isDone) "ยกเลิกเสร็จ ${row.title}" else "ทำเสร็จ ${row.title}"
  AccentRow(leftBar = taskLeftBar(row.quadrant, row.isOverdue, row.isDone), divider = divider) {
    Row(
      modifier = Modifier.weight(1f),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      TaskCheckbox(
        checked = row.isDone,
        description = desc,
        onToggle = onToggleDone,
      )
      Box(
        modifier = Modifier
          .weight(1f)
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Small)
          .clickable(role = Role.Button, onClick = onOpen)
          .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
      ) {
        Text(
          text = row.title,
          style = MaterialTheme.typography.bodyMedium.copy(
            textDecoration = if (row.isDone) TextDecoration.LineThrough else TextDecoration.None,
          ),
          color = if (row.isDone) HakuColors.Muted else HakuColors.Ink,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Box(Modifier.width(112.dp), contentAlignment = Alignment.CenterStart) {
      row.aiRunning?.let { AiTaskBadge(it) } ?: TaskStatusBadge(status = row.status, isOverdue = row.isOverdue)
    }

    Row(
      modifier = Modifier.width(88.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier = Modifier
          .size(22.dp)
          .clip(CircleShape)
          .background(HakuColors.GreySoft, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = row.assigneeInitial,
          style = HakuText.micro,
          color = HakuColors.GreyInk,
        )
      }
      Text(
        text = row.assigneeText,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Body,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    TaskDueText(
      dueText = row.dueText,
      isOverdue = row.isOverdue,
      quadrant = row.quadrant,
      isDone = row.isDone,
      modifier = Modifier.width(84.dp),
      emptyPlaceholder = "—",
    )

    Box(Modifier.width(78.dp), contentAlignment = Alignment.CenterStart) {
      when {
        row.isUrgent -> ImportanceFlag("ด่วน", SemanticTone.RED)
        row.important -> ImportanceFlag("สำคัญ", SemanticTone.BLUE)
        else -> StatusChip("ปกติ", SemanticTone.GREY)
      }
    }
  }
}

@Composable
private fun LegendSwatch(color: Color, label: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Box(Modifier.size(12.dp).background(color, SwatchShape))
    Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
  }
}

@Composable
private fun QuadrantBoardContent(
  state: TasksUiState,
  onToggleDone: (String) -> Unit,
  onOpenTask: (String) -> Unit,
) {
  var filter by remember { mutableStateOf(BoardTaskFilter.ALL) }

  val openUrgent = state.quadrants
    .filter { it.quadrant == TaskQuadrant.IMPORTANT_URGENT || it.quadrant == TaskQuadrant.URGENT }
    .sumOf { q -> q.rows.count { !it.isDone } }
  val openImportant = state.quadrants
    .filter { it.quadrant == TaskQuadrant.IMPORTANT }
    .sumOf { q -> q.rows.count { !it.isDone } }
  val openNormal = state.quadrants
    .filter { it.quadrant == TaskQuadrant.SOMEDAY }
    .sumOf { q -> q.rows.count { !it.isDone } }
  val openTotal = openUrgent + openImportant + openNormal

  val visibleQuadrants = state.quadrants.filter { q ->
    when (filter) {
      BoardTaskFilter.ALL -> true
      BoardTaskFilter.URGENT -> q.quadrant == TaskQuadrant.IMPORTANT_URGENT || q.quadrant == TaskQuadrant.URGENT
      BoardTaskFilter.IMPORTANT -> q.quadrant == TaskQuadrant.IMPORTANT
      BoardTaskFilter.NORMAL -> q.quadrant == TaskQuadrant.SOMEDAY
    }
  }

  if (openTotal > 0) {
    SurfaceCard(Modifier.fillMaxWidth()) {
      StackedBar(
        segments = listOf(
          BarSegment("ด่วน", openUrgent.toFloat(), "$openUrgent", HakuColors.Red),
          BarSegment("สำคัญ", openImportant.toFloat(), "$openImportant", HakuColors.Blue),
          BarSegment(TaskRules.label(TaskQuadrant.SOMEDAY), openNormal.toFloat(), "$openNormal", HakuColors.Grey),
        ),
        totalLabel = "งานค้าง $openTotal",
      )
    }
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    BoardTaskFilter.entries.forEach { item ->
      FilterChip(
        text = item.label,
        selected = filter == item,
        onClick = { filter = item },
      )
    }
  }

  visibleQuadrants.forEach { quadrantUi ->
    SectionHeader(quadrantUi.label, trailing = "${quadrantUi.rows.size}")
    SurfaceCard(
      modifier = Modifier.fillMaxWidth(),
      padding = PaddingValues(0.dp),
    ) {
      if (quadrantUi.rows.isEmpty()) {
        Text(
          text = "ว่าง",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        )
      } else {
        quadrantUi.rows.forEachIndexed { index, row ->
          TaskRowItem(
            row = row,
            quadrant = quadrantUi.quadrant,
            divider = index < quadrantUi.rows.lastIndex,
            onToggleDone = onToggleDone,
            onOpenTask = onOpenTask,
          )
        }
      }
    }
  }

  Text(
    text = "เร่งด่วน = กำหนดส่งใน 48 ชม. หรือเลยแล้ว · นัดวันนี้มาจากปฏิทิน แก้ในปฏิทิน · ความสำคัญแตะเปลี่ยนได้ในงาน",
    style = MaterialTheme.typography.bodySmall,
    color = HakuColors.Muted,
    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
  )
}

@Composable
private fun TaskRowItem(
  row: TaskRowUi,
  quadrant: TaskQuadrant,
  divider: Boolean,
  onToggleDone: (String) -> Unit,
  onOpenTask: (String) -> Unit,
) {
  val desc = if (row.isDone) "ยกเลิกเสร็จ ${row.title}" else "ทำเสร็จ ${row.title}"
  val isUrgent = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.URGENT
  val isImportant = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.IMPORTANT

  AccentRow(leftBar = taskLeftBar(quadrant, row.isOverdue, row.isDone), divider = divider) {
    if (row.fromCalendar) {
      Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Icon(HakuIcons.Calendar, contentDescription = "นัดจากปฏิทิน", tint = HakuColors.Body, modifier = Modifier.size(20.dp))
      }
    } else {
      TaskCheckbox(
        checked = row.isDone,
        description = desc,
        onToggle = { onToggleDone(row.id) },
      )
    }

    Box(
      modifier = Modifier
        .weight(1f)
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Small)
        .then(if (row.fromCalendar) Modifier else Modifier.clickable(role = Role.Button, onClick = { onOpenTask(row.id) }))
        .padding(horizontal = 4.dp, vertical = 4.dp),
      contentAlignment = Alignment.CenterStart,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = row.title,
          style = MaterialTheme.typography.bodyMedium.copy(
            textDecoration = if (row.isDone) TextDecoration.LineThrough else TextDecoration.None,
          ),
          color = if (row.isDone) HakuColors.Muted else HakuColors.Ink,
        )
        TaskDueText(
          dueText = row.dueText,
          isOverdue = row.isOverdue,
          quadrant = quadrant,
          isDone = row.isDone,
        )
        if (row.isDone || isUrgent || isImportant || row.isOverdue || row.fromCalendar || row.aiRunning != null) {
          TaskFlagsFlow(
            quadrant = quadrant,
            isDone = row.isDone,
            isOverdue = row.isOverdue,
            showOverdueChip = true,
            fromCalendar = row.fromCalendar,
            aiRunning = row.aiRunning,
          )
        }
      }
    }
  }
}
