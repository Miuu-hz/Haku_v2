package com.bbpillow.haku.surface.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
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
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskQuadrant

private val CheckboxShape = RoundedCornerShape(4.dp)

private enum class BoardTaskFilter(val label: String) {
  ALL("ทั้งหมด"),
  URGENT("ด่วน"),
  IMPORTANT("สำคัญ"),
  NORMAL("สักวันหนึ่ง"),
}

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
) {
  val isUrgent = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.URGENT
  val isImportant = quadrant == TaskQuadrant.IMPORTANT_URGENT || quadrant == TaskQuadrant.IMPORTANT
  FlowRow(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (isDone) {
      StatusChip("เสร็จ", SemanticTone.GREY, showCheck = true)
    } else {
      if (isUrgent) ImportanceFlag("ด่วน", SemanticTone.RED)
      if (isImportant) ImportanceFlag("สำคัญ", SemanticTone.BLUE)
      if (!isUrgent && !isImportant && showNormalChip) StatusChip("สักวันหนึ่ง", SemanticTone.GREY)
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

/** Reusable four-quadrant task board content without its own scroll container or screen title. */
@Composable
fun TaskBoardContent(
  state: TasksUiState,
  onToggleDone: (String) -> Unit,
  onOpenTask: (String) -> Unit,
  modifier: Modifier = Modifier,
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

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (openTotal > 0) {
      SurfaceCard(Modifier.fillMaxWidth()) {
        StackedBar(
          segments = listOf(
            BarSegment("ด่วน", openUrgent.toFloat(), "$openUrgent", HakuColors.Red),
            BarSegment("สำคัญ", openImportant.toFloat(), "$openImportant", HakuColors.Blue),
            BarSegment("สักวันหนึ่ง", openNormal.toFloat(), "$openNormal", HakuColors.Grey),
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
        if (row.isDone || isUrgent || isImportant || row.isOverdue || row.fromCalendar) {
          TaskFlagsFlow(
            quadrant = quadrant,
            isDone = row.isDone,
            isOverdue = row.isOverdue,
            showOverdueChip = true,
            fromCalendar = row.fromCalendar,
          )
        }
      }
    }
  }
}
