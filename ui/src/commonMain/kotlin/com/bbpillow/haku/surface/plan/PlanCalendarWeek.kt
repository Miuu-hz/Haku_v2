package com.bbpillow.haku.surface.plan

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone

private val TimeAxisWidth = 44.dp
private val HourHeight = 44.dp
private val EventBlockRadius = RoundedCornerShape(5.dp)
private val SwatchRadius = RoundedCornerShape(3.dp)
internal val CalendarMicroLineHeight = 17.sp

@Composable
internal fun calendarMicroTextStyle(): TextStyle = HakuText.micro.copy(
  lineHeight = CalendarMicroLineHeight,
  lineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
  ),
)

@Composable
internal fun PlanCalendarNavBar(
  label: String,
  prevLabel: String,
  nextLabel: String,
  onPrev: () -> Unit,
  onNext: () -> Unit,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp, Alignment.CenterHorizontally),
  ) {
    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = prevLabel, onClick = onPrev),
      contentAlignment = Alignment.Center,
    ) {
      Icon(HakuIcons.Back, contentDescription = prevLabel, tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
    }
    Text(
      text = label,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.SemiBold,
      color = HakuColors.Ink,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      textAlign = TextAlign.Center,
      modifier = if (compact) Modifier.weight(1f, fill = false) else Modifier.weight(1f),
    )
    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = nextLabel, onClick = onNext),
      contentAlignment = Alignment.Center,
    ) {
      Icon(HakuIcons.Chevron, contentDescription = nextLabel, tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
    }
  }
}

@Composable
internal fun PlanCalendarWeekSection(
  weekState: PlanWeekUiState,
  focusedDay: String?,
  onOpenTask: (String) -> Unit,
  onChangeWeek: (Int) -> Unit,
  bottomScrollPadding: Dp = 0.dp,
  showHeader: Boolean = true,
  loadDetail: suspend (Long) -> CalendarEventDetail? = { null },
  loadInvites: suspend (Long) -> List<AppointmentInviteUi> = { emptyList() },
  loadNoteSummary: suspend (Long) -> AppointmentNoteSummaryUi? = { null },
  openEvent: (Long, Long?, Long?) -> Unit = { _, _, _ -> },
  onAcceptSuggestion: (PlanCalendarItem) -> Unit = {},
  onSnoozeSuggestion: (PlanCalendarItem) -> Unit = {},
  onAcceptOffer: (String) -> Unit = {},
  onDeclineOffer: (String) -> Unit = {},
  onToggleHabit: (habitId: String, day: String) -> Unit = { _, _ -> },
  onEditHabits: () -> Unit = {},
  onSetAppointmentImportance: (Long, AppointmentImportance) -> Unit = { _, _ -> },
  onOpenInviteTask: (String) -> Unit = onOpenTask,
  onOpenNotePage: (String) -> Unit = {},
  onCreateNotePage: (eventId: Long, title: String, day: String) -> Unit = { _, _, _ -> },
  modifier: Modifier = Modifier,
) {
  var detail by remember { mutableStateOf<Pair<PlanDayUi, PlanCalendarItem>?>(null) }
  val todayDay = weekState.days.firstOrNull { it.isToday }?.day
  val onItemClick: (PlanDayUi, PlanCalendarItem) -> Unit = { day, item ->
    when (item.kind) {
      PlanItemKind.TASK -> onOpenTask(item.id)
      PlanItemKind.APPOINTMENT, PlanItemKind.OFFER, PlanItemKind.SUGGESTION, PlanItemKind.HABIT -> detail = day to item
    }
  }

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (showHeader) {
      PlanCalendarNavBar(
        label = "สัปดาห์ ${weekState.rangeLabel}",
        prevLabel = "สัปดาห์ก่อน",
        nextLabel = "สัปดาห์ถัดไป",
        onPrev = { onChangeWeek(weekState.weekOffset - 1) },
        onNext = { onChangeWeek(weekState.weekOffset + 1) },
        modifier = Modifier.fillMaxWidth(),
      )

      PlanCalendarLegend(counts = weekState.counts)
    }

    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
      if (maxWidth >= 400.dp) {
        PlanWeekHourGrid(
          weekState = weekState,
          focusedDay = focusedDay,
          onItemClick = onItemClick,
          bottomScrollPadding = bottomScrollPadding,
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        PlanWeekAgendaList(
          weekState = weekState,
          focusedDay = focusedDay,
          onItemClick = onItemClick,
          bottomScrollPadding = bottomScrollPadding,
          modifier = Modifier.fillMaxSize(),
        )
      }
    }
  }

  detail?.let { (day, item) ->
    PlanItemDetailDialog(
      day = day,
      item = item,
      tzOffsetMinutes = weekState.tzOffsetMinutes,
      loadDetail = loadDetail,
      loadInvites = loadInvites,
      loadNoteSummary = loadNoteSummary,
      openEvent = openEvent,
      onAcceptSuggestion = onAcceptSuggestion,
      onSnoozeSuggestion = onSnoozeSuggestion,
      onAcceptOffer = onAcceptOffer,
      onDeclineOffer = onDeclineOffer,
      canToggleHabit = weekState.weekOffset == 0 && todayDay != null && day.day <= todayDay,
      onToggleHabit = onToggleHabit,
      onEditHabits = onEditHabits,
      onSetAppointmentImportance = onSetAppointmentImportance,
      onOpenInviteTask = onOpenInviteTask,
      onOpenNotePage = onOpenNotePage,
      onCreateNotePage = onCreateNotePage,
      onDismiss = { detail = null },
    )
  }
}

@Composable
private fun PlanWeekHourGrid(
  weekState: PlanWeekUiState,
  focusedDay: String?,
  onItemClick: (PlanDayUi, PlanCalendarItem) -> Unit,
  bottomScrollPadding: Dp,
  modifier: Modifier = Modifier,
) {
  val hasUntimed = weekState.days.any { day -> day.items.any { it.startMinuteOfDay == null } }
  val lineColor = HakuColors.Line
  val surfaceSubtle = HakuColors.SurfaceSubtle

  SurfaceCard(modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
    // 7-day column header (Mon..Sun)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
      Spacer(Modifier.width(TimeAxisWidth))
      weekState.days.forEach { day ->
        val isFocused = day.day == focusedDay && !day.isToday
        Column(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .background(if (day.isToday) HakuColors.SurfaceSubtle else Color.Transparent)
            .padding(vertical = 8.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(3.dp),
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
              .background(if (day.isToday) HakuColors.Ink else Color.Transparent, CircleShape)
              .then(if (isFocused) Modifier.border(1.5.dp, HakuColors.Ink, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "${day.dayOfMonth}",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              color = if (day.isToday) HakuColors.Surface else HakuColors.Ink,
            )
          }
        }
      }
    }

    // All-day appointments & untimed tasks strip above the hour grid
    if (hasUntimed) {
      HorizontalDivider(color = HakuColors.Line)
      Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(
          modifier = Modifier
            .width(TimeAxisWidth)
            .fillMaxHeight()
            .padding(end = 6.dp, top = 6.dp, bottom = 6.dp),
          contentAlignment = Alignment.TopEnd,
        ) {
          Text("ทั้งวัน", style = HakuText.micro, color = HakuColors.Muted)
        }
        weekState.days.forEach { day ->
          val untimed = day.items.filter { it.startMinuteOfDay == null }
          Column(
            modifier = Modifier
              .weight(1f)
              .fillMaxHeight()
              .background(if (day.isToday) HakuColors.SurfaceSubtle else Color.Transparent)
              .drawBehind {
                drawLine(lineColor, Offset.Zero, Offset(0f, size.height), strokeWidth = 1.dp.toPx())
              }
              .padding(horizontal = 2.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            untimed.forEach { item ->
              WeekGridBlock(
                item = item,
                maxLines = 2,
                onClick = { onItemClick(day, item) },
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
        }
      }
    }

    HorizontalDivider(color = HakuColors.Line)

    // Scrollable 24-hour grid (opens at 07:00 so 07:00-17:00+ is immediately visible)
    val gridScroll = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(weekState.rangeLabel, focusedDay) {
      var targetHour = 7
      if (focusedDay != null) {
        val earliest = weekState.days.firstOrNull { it.day == focusedDay }
          ?.items.orEmpty()
          .mapNotNull { it.startMinuteOfDay }
          .minOrNull()
        if (earliest != null && (earliest < 7 * 60 || earliest >= 17 * 60)) {
          targetHour = (earliest / 60 - 1).coerceIn(0, 14)
        }
      }
      gridScroll.scrollTo(with(density) { (HourHeight * targetHour).roundToPx() })
    }

    BoxWithConstraints(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f)
        .verticalScroll(gridScroll),
    ) {
      val dayColWidth = (maxWidth - TimeAxisWidth) / 7
      val todayIndex = weekState.days.indexOfFirst { it.isToday }

      Column(Modifier.fillMaxWidth()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(HourHeight * 24)
            .drawBehind {
              val axisPx = TimeAxisWidth.toPx()
              val colPx = dayColWidth.toPx()
              val hourPx = HourHeight.toPx()
              val strokePx = 1.dp.toPx()
              if (todayIndex >= 0) {
                drawRect(
                  color = surfaceSubtle,
                  topLeft = Offset(axisPx + colPx * todayIndex, 0f),
                  size = Size(colPx, size.height),
                )
              }
              for (col in 0..6) {
                val x = axisPx + colPx * col
                drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = strokePx)
              }
              for (hour in 0..23) {
                val y = hourPx * hour
                drawLine(lineColor, Offset(axisPx, y), Offset(size.width, y), strokeWidth = strokePx)
              }
            },
        ) {
          for (hour in 0..23) {
            val label = "${hour.toString().padStart(2, '0')}:00"
            Box(
              modifier = Modifier
                .offset(y = HourHeight * hour)
                .width(TimeAxisWidth)
                .padding(end = 6.dp, top = 2.dp),
              contentAlignment = Alignment.TopEnd,
            ) {
              Text(label, style = HakuText.micro, color = HakuColors.Muted, maxLines = 1)
            }
          }

          val lineHeightDp = with(density) { CalendarMicroLineHeight.toDp() }
          weekState.days.forEachIndexed { dayIndex, day ->
            val timed = day.items.filter { it.startMinuteOfDay != null }
            val placed = layoutDayLanes(timed)
            placed.forEach { block ->
              val topDp = HourHeight * (block.startMin / 60f)
              val minHeight = if (block.item.kind == PlanItemKind.TASK) 44.dp else 30.dp
              val rawHeight = HourHeight * ((block.endMin - block.startMin) / 60f)
              val blockHeight = maxOf(rawHeight, minHeight)
              val blockWidth = ((dayColWidth - 3.dp) / block.laneCount).coerceAtLeast(12.dp)
              val xOffset = TimeAxisWidth + dayColWidth * dayIndex + 1.5.dp + blockWidth * block.lane
              val lines = floor(((blockHeight - 6.dp) / lineHeightDp).toDouble()).toInt().coerceAtLeast(1)
              val showTitle = blockWidth >= 28.dp

              WeekGridBlock(
                item = block.item,
                maxLines = lines,
                onClick = { onItemClick(day, block.item) },
                showTitle = showTitle,
                modifier = Modifier
                  .offset(x = xOffset, y = topDp)
                  .width(blockWidth)
                  .height(blockHeight),
              )
            }
          }
        }
        if (bottomScrollPadding > 0.dp) {
          HorizontalDivider(color = HakuColors.Line)
          Spacer(Modifier.height(bottomScrollPadding))
        }
      }
    }
  }
}

@Composable
private fun WeekGridBlock(
  item: PlanCalendarItem,
  maxLines: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  showTitle: Boolean = true,
) {
  val isOffer = item.kind == PlanItemKind.OFFER ||
    item.kind == PlanItemKind.SUGGESTION ||
    item.tone == PlanItemTone.OFFERED
  val isTask = item.kind == PlanItemKind.TASK
  val tone = toneOf(item.tone)
  val colors = itemColors(item, tone)
  val violet = HakuColors.Violet

  val baseModifier = modifier
    .then(if (isTask) Modifier.defaultMinSize(minHeight = 44.dp) else Modifier)
    .clip(EventBlockRadius)
    .background(if (isOffer) HakuColors.VioletSoft else colors.soft, EventBlockRadius)
    .drawBehind {
      if (isOffer) {
        val strokePx = 1.5.dp.toPx()
        val half = strokePx / 2f
        val r = 5.dp.toPx()
        drawRoundRect(
          color = violet,
          topLeft = Offset(half, half),
          size = Size(size.width - strokePx, size.height - strokePx),
          cornerRadius = CornerRadius(r, r),
          style = Stroke(
            width = strokePx,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
          ),
        )
      } else {
        drawRect(colors.strong, topLeft = Offset.Zero, size = Size(4.dp.toPx(), size.height))
      }
    }
    .then(if (!showTitle) Modifier.semantics { contentDescription = item.title } else Modifier)
    .clickable(role = Role.Button, onClickLabel = "ดูรายละเอียด", onClick = onClick)
    .padding(start = if (isOffer) 5.dp else 7.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)

  Box(modifier = baseModifier) {
    if (showTitle) {
      WeekGridBlockLabel(
        item = item,
        color = if (isOffer) HakuColors.VioletInk else colors.ink,
        maxLines = maxLines,
      )
    }
  }
}

@Composable
private fun WeekGridBlockLabel(
  item: PlanCalendarItem,
  color: Color,
  maxLines: Int,
) {
  if (item.kind == PlanItemKind.HABIT && item.habitDone) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Icon(
        imageVector = HakuIcons.Check,
        contentDescription = null,
        tint = color,
        modifier = Modifier.size(12.dp),
      )
      Text(
        text = item.title,
        style = calendarMicroTextStyle(),
        fontWeight = FontWeight.Medium,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
      )
    }
  } else {
    Text(
      text = item.title,
      style = calendarMicroTextStyle(),
      fontWeight = FontWeight.Medium,
      color = color,
      maxLines = maxLines,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

private data class PlacedBlock(
  val item: PlanCalendarItem,
  val startMin: Int,
  val endMin: Int,
  val lane: Int,
  val laneCount: Int,
)

private fun layoutDayLanes(items: List<PlanCalendarItem>): List<PlacedBlock> {
  if (items.isEmpty()) return emptyList()
  val sorted = items.sortedWith(
    compareBy<PlanCalendarItem>({ it.startMinuteOfDay ?: 0 }, { it.endMinuteOfDay ?: 0 }),
  )
  val result = mutableListOf<PlacedBlock>()
  val cluster = mutableListOf<Triple<PlanCalendarItem, Pair<Int, Int>, Int>>()
  val laneEnds = mutableListOf<Int>()
  var clusterMaxEnd = -1

  fun flushCluster() {
    if (cluster.isEmpty()) return
    val count = laneEnds.size.coerceAtLeast(1)
    cluster.forEach { (item, bounds, lane) ->
      result += PlacedBlock(item, bounds.first, bounds.second, lane, count)
    }
    cluster.clear()
    laneEnds.clear()
    clusterMaxEnd = -1
  }

  for (item in sorted) {
    val startMin = (item.startMinuteOfDay ?: 0).coerceIn(0, 1439)
    val endMin = (item.endMinuteOfDay ?: (startMin + 60)).coerceIn(startMin + 15, 1440)
    val visualEnd = maxOf(endMin, startMin + 30)
    if (cluster.isNotEmpty() && startMin >= clusterMaxEnd) {
      flushCluster()
    }
    var lane = laneEnds.indexOfFirst { it <= startMin }
    if (lane < 0) {
      lane = laneEnds.size
      laneEnds += visualEnd
    } else {
      laneEnds[lane] = visualEnd
    }
    clusterMaxEnd = maxOf(clusterMaxEnd, visualEnd)
    cluster += Triple(item, startMin to endMin, lane)
  }
  flushCluster()
  return result
}

internal fun toneOf(tone: PlanItemTone): SemanticTone = when (tone) {
  PlanItemTone.URGENT -> SemanticTone.RED
  PlanItemTone.IMPORTANT -> SemanticTone.BLUE
  PlanItemTone.NORMAL -> SemanticTone.GREY
  PlanItemTone.OFFERED -> SemanticTone.VIOLET
}

@Composable
private fun PlanWeekAgendaList(
  weekState: PlanWeekUiState,
  focusedDay: String?,
  onItemClick: (PlanDayUi, PlanCalendarItem) -> Unit,
  bottomScrollPadding: Dp,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(bottom = bottomScrollPadding),
  ) {
    SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
      weekState.days.forEachIndexed { index, day ->
        PlanDayAgendaRow(
          day = day,
          isFocused = day.day == focusedDay,
          onItemClick = onItemClick,
        )
        if (index < weekState.days.lastIndex) {
          HorizontalDivider(
            color = HakuColors.Line,
            modifier = Modifier.padding(vertical = 10.dp),
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlanDayAgendaRow(
  day: PlanDayUi,
  isFocused: Boolean,
  onItemClick: (PlanDayUi, PlanCalendarItem) -> Unit,
) {
  val bringIntoViewRequester = remember { BringIntoViewRequester() }
  LaunchedEffect(isFocused) {
    if (isFocused) bringIntoViewRequester.bringIntoView()
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .bringIntoViewRequester(bringIntoViewRequester)
      .clip(HakuRadius.Small)
      .background(if (day.isToday || isFocused) HakuColors.SurfaceSubtle else Color.Transparent)
      .padding(horizontal = 4.dp, vertical = 4.dp),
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
          .background(if (day.isToday) HakuColors.Ink else Color.Transparent, CircleShape)
          .then(if (isFocused && !day.isToday) Modifier.border(1.5.dp, HakuColors.Ink, CircleShape) else Modifier),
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
          PlanCalendarItemBlock(item = item, onClick = { onItemClick(day, item) })
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanCalendarItemBlock(
  item: PlanCalendarItem,
  onClick: () -> Unit,
) {
  when (item.kind) {
    PlanItemKind.APPOINTMENT -> {
      val colors = itemColors(item, toneOf(item.tone))
      LeftBarBlock(
        bg = colors.soft,
        bar = colors.strong,
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clickable(role = Role.Button, onClickLabel = "ดูรายละเอียด", onClick = onClick),
      ) {
        item.timeText?.let {
          Text(it, style = HakuText.micro, color = colors.ink)
        }
        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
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
          .clickable(role = Role.Button, onClickLabel = "ดูรายละเอียด", onClick = onClick),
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
    PlanItemKind.OFFER, PlanItemKind.SUGGESTION -> {
      HakuCallout(
        modifier = Modifier
          .fillMaxWidth()
          .clip(HakuRadius.Card)
          .clickable(role = Role.Button, onClickLabel = "ดูรายละเอียด", onClick = onClick),
        label = "Haku เสนอ",
        dashed = true,
      ) {
        item.timeText?.let {
          Text(it, style = HakuText.micro, color = HakuColors.VioletInk)
        }
        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
      }
    }
    PlanItemKind.HABIT -> {
      val colors = itemColors(item, SemanticTone.GREEN)
      LeftBarBlock(
        bg = colors.soft,
        bar = colors.strong,
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clickable(role = Role.Button, onClickLabel = "ดูรายละเอียด", onClick = onClick),
      ) {
        item.timeText?.let {
          Text(it, style = HakuText.micro, color = colors.ink)
        }
        if (item.habitDone) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(HakuIcons.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(14.dp))
            Text(item.title, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
          }
        } else {
          Text(item.title, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
        }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanCalendarLegendItems(
  counts: PlanWeekCounts,
  modifier: Modifier = Modifier,
  horizontalAlignment: Alignment.Horizontal = Alignment.Start,
  horizontalSpacing: Dp = 12.dp,
  verticalSpacing: Dp = 6.dp,
) {
  FlowRow(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(horizontalSpacing, horizontalAlignment),
    verticalArrangement = Arrangement.spacedBy(verticalSpacing),
  ) {
    LegendItem(color = HakuColors.Red, label = "ด่วน ${counts.urgent}")
    LegendItem(color = HakuColors.Blue, label = "สำคัญ ${counts.important}")
    LegendItem(color = HakuColors.Grey, label = "ปกติ ${counts.normal}")
    DashedOfferLegendItem(label = "Haku เสนอ ${counts.offered}")
  }
}

@Composable
internal fun PlanCalendarOfferHint(modifier: Modifier = Modifier) {
  Text(
    text = "แตะข้อเสนอของ Haku เพื่อจัดการได้ทันที",
    style = MaterialTheme.typography.bodySmall,
    color = HakuColors.Muted,
    modifier = modifier.padding(horizontal = 4.dp),
  )
}

@Composable
internal fun PlanCalendarLegend(counts: PlanWeekCounts) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    PlanCalendarLegendItems(
      counts = counts,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    )

    if (counts.offered > 0) {
      PlanCalendarOfferHint()
    }
  }
}

@Composable
private fun LegendItem(color: Color, label: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Box(Modifier.size(12.dp).background(color, SwatchRadius))
    Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body, maxLines = 1, softWrap = false)
  }
}

@Composable
private fun DashedOfferLegendItem(label: String) {
  val violet = HakuColors.Violet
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
            color = violet,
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
    Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body, maxLines = 1, softWrap = false)
  }
}

internal data class ItemColors(val strong: Color, val soft: Color, val ink: Color)

/**
 * Appointments with URGENT/IMPORTANT tone use semantic colours (red/blue);
 * NORMAL appointments take the colour the device calendar app gives them;
 * tasks keep their meaning colours (red urgent, blue important, grey normal).
 */
@Composable
@ReadOnlyComposable
internal fun itemColors(item: PlanCalendarItem, tone: SemanticTone): ItemColors {
  if (item.kind == PlanItemKind.HABIT) {
    val habitTone = if (item.habitDone) SemanticTone.GREY else SemanticTone.GREEN
    return ItemColors(habitTone.strong, habitTone.soft, habitTone.ink)
  }
  if (item.kind == PlanItemKind.APPOINTMENT &&
    (item.tone == PlanItemTone.URGENT || item.tone == PlanItemTone.IMPORTANT)
  ) {
    val semantic = toneOf(item.tone)
    return ItemColors(semantic.strong, semantic.soft, semantic.ink)
  }
  val argb = item.colorArgb
  if (item.kind != PlanItemKind.APPOINTMENT || argb == null) return ItemColors(tone.strong, tone.soft, tone.ink)
  val strong = Color(argb).copy(alpha = 1f)
  return ItemColors(strong, strong.copy(alpha = 0.16f).compositeOver(HakuColors.Surface), HakuColors.Ink)
}
