package com.bbpillow.haku.surface.plan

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.AccentRow
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.ScreenTitle
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.tasks.FlatTaskRow
import com.bbpillow.haku.surface.tasks.TaskBoardContent
import com.bbpillow.haku.surface.tasks.TaskCheckbox
import com.bbpillow.haku.surface.tasks.TaskDueText
import com.bbpillow.haku.surface.tasks.TaskFlagsFlow
import com.bbpillow.haku.surface.tasks.TasksUiState
import com.bbpillow.haku.surface.tasks.taskLeftBar
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskQuadrant

enum class PlanView(val label: String) { TABLE("ตาราง"), BOARD("บอร์ด"), CALENDAR("ปฏิทิน") }

private enum class TableFilter(val label: String) {
  ALL("ทั้งหมด"),
  URGENT("ด่วน"),
  IMPORTANT("สำคัญ"),
  SOMEDAY("สักวันหนึ่ง"),
}

private val SwatchRadius = RoundedCornerShape(3.dp)

@Composable
fun PlanScreen(
  tasksState: TasksUiState,
  weekState: PlanWeekUiState,
  onToggleDone: (String) -> Unit,
  onOpenTask: (String) -> Unit,
  onAddTask: () -> Unit,
  onChangeWeek: (Int) -> Unit,
  modifier: Modifier = Modifier,
  initialView: PlanView = PlanView.TABLE,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var viewName by rememberSaveable { mutableStateOf(initialView.name) }
  val view = PlanView.entries.firstOrNull { it.name == viewName } ?: initialView

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      ScreenTitle("แผน", Modifier.weight(1f))
      CapsuleButton("+ เพิ่มงาน", onAddTask)
    }

    PlanViewTabBar(
      selected = view,
      onSelect = { viewName = it.name },
    )

    when (view) {
      PlanView.TABLE -> PlanTableContent(
        flatRows = tasksState.flatRows,
        onToggleDone = onToggleDone,
        onOpenTask = onOpenTask,
      )
      PlanView.BOARD -> TaskBoardContent(
        state = tasksState,
        onToggleDone = onToggleDone,
        onOpenTask = onOpenTask,
      )
      PlanView.CALENDAR -> PlanCalendarContent(
        weekState = weekState,
        onOpenTask = onOpenTask,
        onChangeWeek = onChangeWeek,
      )
    }
  }
}

@Composable
private fun PlanViewTabBar(
  selected: PlanView,
  onSelect: (PlanView) -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth()) {
      PlanView.entries.forEach { item ->
        val on = item == selected
        val color = if (on) HakuColors.Ink else HakuColors.Muted
        val icon = when (item) {
          PlanView.TABLE -> HakuIcons.Table
          PlanView.BOARD -> HakuIcons.Board
          PlanView.CALENDAR -> HakuIcons.Calendar
        }
        Column(
          modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 44.dp)
            .clip(HakuRadius.Small)
            .selectable(selected = on, role = Role.Tab, onClick = { onSelect(item) }),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Text(
              text = item.label,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
              color = color,
              maxLines = 1,
            )
          }
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(2.dp)
              .background(if (on) HakuColors.Ink else Color.Transparent),
          )
        }
      }
    }
    HorizontalDivider(color = HakuColors.Line)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanTableContent(
  flatRows: List<FlatTaskRow>,
  onToggleDone: (String) -> Unit,
  onOpenTask: (String) -> Unit,
) {
  var filter by remember { mutableStateOf(TableFilter.ALL) }

  val openRows = flatRows.filter { !it.isDone }
  val allCount = openRows.size
  val urgentCount = openRows.count { it.quadrant == TaskQuadrant.IMPORTANT_URGENT || it.quadrant == TaskQuadrant.URGENT }
  val importantCount = openRows.count { it.quadrant == TaskQuadrant.IMPORTANT }
  val somedayCount = openRows.count { it.quadrant == TaskQuadrant.SOMEDAY }

  val filteredRows = flatRows.filter { row ->
    when (filter) {
      TableFilter.ALL -> true
      TableFilter.URGENT -> row.quadrant == TaskQuadrant.IMPORTANT_URGENT || row.quadrant == TaskQuadrant.URGENT
      TableFilter.IMPORTANT -> row.quadrant == TaskQuadrant.IMPORTANT
      TableFilter.SOMEDAY -> row.quadrant == TaskQuadrant.SOMEDAY
    }
  }

  FlowRow(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    TableFilter.entries.forEach { item ->
      val count = when (item) {
        TableFilter.ALL -> allCount
        TableFilter.URGENT -> urgentCount
        TableFilter.IMPORTANT -> importantCount
        TableFilter.SOMEDAY -> somedayCount
      }
      FilterChip(
        text = "${item.label} $count",
        selected = filter == item,
        onClick = { filter = item },
      )
    }
  }

  if (filteredRows.isEmpty()) {
    SurfaceCard(Modifier.fillMaxWidth()) {
      Text("ยังไม่มีงานในหมวดนี้", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
    }
    return
  }

  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val wide = maxWidth >= 400.dp
      Column(Modifier.fillMaxWidth()) {
        if (wide) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text("ชื่องาน", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.weight(1f))
            Text("กำหนด", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.width(84.dp))
            Text("ความสำคัญ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.width(156.dp))
          }
          HorizontalDivider(color = HakuColors.Line)
        }
        filteredRows.forEachIndexed { index, row ->
          PlanTableRow(
            row = row,
            wide = wide,
            divider = index < filteredRows.lastIndex,
            onToggleDone = { onToggleDone(row.id) },
            onOpen = { onOpenTask(row.id) },
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanTableRow(
  row: FlatTaskRow,
  wide: Boolean,
  divider: Boolean,
  onToggleDone: () -> Unit,
  onOpen: () -> Unit,
) {
  val desc = if (row.isDone) "ยกเลิกเสร็จ ${row.title}" else "ทำเสร็จ ${row.title}"
  AccentRow(
    leftBar = taskLeftBar(row.quadrant, row.isOverdue, row.isDone),
    divider = divider,
  ) {
    TaskCheckbox(
      checked = row.isDone,
      description = desc,
      onToggle = onToggleDone,
    )
    if (wide) {
      Row(
        modifier = Modifier
          .weight(1f)
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Small)
          .clickable(role = Role.Button, onClick = onOpen)
          .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = row.title,
          style = MaterialTheme.typography.bodyMedium.copy(
            textDecoration = if (row.isDone) TextDecoration.LineThrough else TextDecoration.None,
          ),
          color = if (row.isDone) HakuColors.Muted else HakuColors.Ink,
          modifier = Modifier.weight(1f),
        )
        TaskDueText(
          dueText = row.dueText,
          isOverdue = row.isOverdue,
          quadrant = row.quadrant,
          isDone = row.isDone,
          modifier = Modifier.width(84.dp),
          emptyPlaceholder = "—",
        )
        Box(Modifier.width(156.dp)) {
          TaskFlagsFlow(
            quadrant = row.quadrant,
            isDone = row.isDone,
            showNormalChip = true,
          )
        }
      }
    } else {
      Box(
        modifier = Modifier
          .weight(1f)
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Small)
          .clickable(role = Role.Button, onClick = onOpen)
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
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (row.dueText != null) {
              TaskDueText(
                dueText = row.dueText,
                isOverdue = row.isOverdue,
                quadrant = row.quadrant,
                isDone = row.isDone,
                modifier = Modifier.align(Alignment.CenterVertically),
              )
            }
            TaskFlagsFlow(
              quadrant = row.quadrant,
              isDone = row.isDone,
              showNormalChip = true,
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanCalendarContent(
  weekState: PlanWeekUiState,
  onOpenTask: (String) -> Unit,
  onChangeWeek: (Int) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = "สัปดาห์ก่อน") { onChangeWeek(weekState.weekOffset - 1) },
      contentAlignment = Alignment.Center,
    ) {
      Icon(HakuIcons.Back, contentDescription = "สัปดาห์ก่อน", tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
    }
    Column(
      modifier = Modifier.weight(1f),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(weekState.rangeLabel, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      if (weekState.weekOffset != 0) {
        Box(
          modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button) { onChangeWeek(0) }
            .padding(horizontal = 10.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text("สัปดาห์นี้", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
        }
      }
    }
    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = "สัปดาห์ถัดไป") { onChangeWeek(weekState.weekOffset + 1) },
      contentAlignment = Alignment.Center,
    ) {
      Icon(HakuIcons.Chevron, contentDescription = "สัปดาห์ถัดไป", tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
    }
  }

  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
    weekState.days.forEachIndexed { index, day ->
      PlanDayAgendaRow(day = day, onOpenTask = onOpenTask)
      if (index < weekState.days.lastIndex) {
        HorizontalDivider(
          color = HakuColors.Line,
          modifier = Modifier.padding(vertical = 10.dp),
        )
      }
    }
  }

  val counts = weekState.counts
  FlowRow(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    LegendItem(color = HakuColors.Red, label = "ด่วน ${counts.urgent}")
    LegendItem(color = HakuColors.Blue, label = "สำคัญ ${counts.important}")
    LegendItem(color = HakuColors.Grey, label = "นัดและงานอื่น ${counts.normal}")
    DashedOfferLegendItem(label = "Haku เสนอ ${counts.offered}")
  }

  if (counts.offered > 0) {
    Text(
      text = "ข้อเสนอของ Haku ยืนยันหรือปฏิเสธได้ที่หน้า วันนี้ หรือ ตามงาน",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
  }
}

@Composable
private fun PlanDayAgendaRow(
  day: PlanDayUi,
  onOpenTask: (String) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Column(
      modifier = Modifier.width(40.dp).padding(top = 2.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = day.weekday,
        style = HakuText.micro,
        color = if (day.isToday) HakuColors.Ink else HakuColors.Muted,
      )
      Box(
        modifier = Modifier
          .size(28.dp)
          .clip(CircleShape)
          .background(if (day.isToday) HakuColors.Ink else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "${day.dayOfMonth}",
          style = HakuText.micro,
          color = if (day.isToday) HakuColors.Surface else HakuColors.Ink,
        )
      }
    }

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (day.items.isEmpty()) {
        Text(
          text = "ว่าง",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          modifier = Modifier.padding(top = 6.dp),
        )
      } else {
        day.items.forEach { item ->
          PlanCalendarItemBlock(item = item, onOpenTask = onOpenTask)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanCalendarItemBlock(
  item: PlanCalendarItem,
  onOpenTask: (String) -> Unit,
) {
  when (item.kind) {
    PlanItemKind.APPOINTMENT -> {
      LeftBarBlock(
        bg = HakuColors.GreySoft,
        bar = HakuColors.Grey,
      ) {
        item.timeText?.let {
          Text(it, style = HakuText.micro, color = HakuColors.GreyInk)
        }
        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = HakuColors.GreyInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
    }
    PlanItemKind.TASK -> {
      val tone = when (item.tone) {
        PlanItemTone.URGENT -> SemanticTone.RED
        PlanItemTone.IMPORTANT -> SemanticTone.BLUE
        PlanItemTone.NORMAL, PlanItemTone.OFFERED -> SemanticTone.GREY
      }
      val isUrgent = item.tone == PlanItemTone.URGENT
      val isImportant = item.isImportant || item.tone == PlanItemTone.IMPORTANT
      LeftBarBlock(
        bg = tone.soft,
        bar = tone.strong,
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clickable(role = Role.Button) { onOpenTask(item.id) },
      ) {
        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        if (item.timeText != null || item.isOverdue || isUrgent || isImportant) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            item.timeText?.let {
              Text(
                text = it,
                style = HakuText.micro,
                color = tone.ink,
                modifier = Modifier.align(Alignment.CenterVertically),
              )
            }
            if (isUrgent) ImportanceFlag("ด่วน", SemanticTone.RED)
            if (isImportant) ImportanceFlag("สำคัญ", SemanticTone.BLUE)
            if (item.isOverdue) StatusChip("เลยกำหนด", SemanticTone.RED)
          }
        }
      }
    }
    PlanItemKind.OFFER -> {
      HakuCallout(
        modifier = Modifier.fillMaxWidth(),
        label = "Haku เสนอ",
        dashed = true,
      ) {
        item.timeText?.let {
          Text(it, style = HakuText.micro, color = HakuColors.VioletInk)
        }
        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
      }
    }
  }
}

@Composable
private fun LeftBarBlock(
  bg: Color,
  bar: Color,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(HakuRadius.Bar)
      .background(bg, HakuRadius.Bar)
      .then(modifier)
      .drawBehind {
        drawRect(bar, topLeft = Offset.Zero, size = Size(4.dp.toPx(), size.height))
      }
      .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    content()
  }
}

@Composable
private fun LegendItem(color: Color, label: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Box(Modifier.size(12.dp).background(color, SwatchRadius))
    Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
  }
}

@Composable
private fun DashedOfferLegendItem(label: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Box(
      modifier = Modifier
        .size(12.dp)
        .clip(SwatchRadius)
        .background(HakuColors.VioletSoft, SwatchRadius)
        .drawBehind {
          val strokePx = 1.3.dp.toPx()
          val half = strokePx / 2f
          val r = 3.dp.toPx()
          drawRoundRect(
            color = HakuColors.Violet,
            topLeft = Offset(half, half),
            size = Size(size.width - strokePx, size.height - strokePx),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(
              width = strokePx,
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())),
            ),
          )
        },
    )
    Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
  }
}
