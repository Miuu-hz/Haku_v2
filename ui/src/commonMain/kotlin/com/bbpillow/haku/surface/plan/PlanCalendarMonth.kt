package com.bbpillow.haku.surface.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone

private val MonthWeekdays = listOf("จ", "อ", "พ", "พฤ", "ศ", "ส", "อา")
private val MonthPillRadius = RoundedCornerShape(4.dp)

@Composable
internal fun PlanCalendarMonthSection(
  monthState: PlanMonthUiState,
  onChangeMonth: (Int) -> Unit,
  onSelectDay: (String) -> Unit,
  showNavigation: Boolean = true,
) {
  if (showNavigation) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "เดือนก่อน") { onChangeMonth(monthState.monthOffset - 1) },
        contentAlignment = Alignment.Center,
      ) {
        Icon(HakuIcons.Back, contentDescription = "เดือนก่อน", tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
      }
      Text(
        text = monthState.monthLabel,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = HakuColors.Ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = Modifier.weight(1f),
      )
      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "เดือนถัดไป") { onChangeMonth(monthState.monthOffset + 1) },
        contentAlignment = Alignment.Center,
      ) {
        Icon(HakuIcons.Chevron, contentDescription = "เดือนถัดไป", tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
      }
    }
  }

  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val wide = maxWidth >= 400.dp
      val rows = monthState.cells.chunked(7)
      Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
          MonthWeekdays.forEach { label ->
            Text(
              text = label,
              style = HakuText.micro,
              color = HakuColors.Muted,
              textAlign = TextAlign.Center,
              modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp),
            )
          }
        }
        HorizontalDivider(color = HakuColors.Line)

        rows.forEachIndexed { rowIndex, weekCells ->
          Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            weekCells.forEachIndexed { colIndex, cell ->
              PlanMonthDayCell(
                cell = cell,
                wide = wide,
                onClick = { onSelectDay(cell.day) },
                modifier = Modifier
                  .weight(1f)
                  .fillMaxHeight(),
              )
              if (colIndex < weekCells.lastIndex) {
                Box(
                  modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(HakuColors.Line),
                )
              }
            }
          }
          if (rowIndex < rows.lastIndex) {
            HorizontalDivider(color = HakuColors.Line)
          }
        }
      }
    }
  }
}

@Composable
private fun PlanMonthDayCell(
  cell: PlanMonthCellUi,
  wide: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val contentAlpha = if (cell.isCurrentMonth) 1f else 0.65f
  Column(
    modifier = modifier
      .defaultMinSize(minHeight = if (wide) 84.dp else 56.dp)
      .background(if (cell.isToday) HakuColors.SurfaceSubtle else HakuColors.Surface)
      .clickable(
        role = Role.Button,
        onClickLabel = "เปิดสัปดาห์วันที่ ${cell.dayOfMonth}",
        onClick = onClick,
      )
      .padding(horizontal = if (wide) 4.dp else 2.dp, vertical = 6.dp),
    horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Box(
      modifier = Modifier
        .size(24.dp)
        .clip(CircleShape)
        .background(if (cell.isToday) HakuColors.Ink else Color.Transparent, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = "${cell.dayOfMonth}",
        style = HakuText.micro,
        fontWeight = if (cell.isToday || cell.isCurrentMonth) FontWeight.SemiBold else FontWeight.Medium,
        color = when {
          cell.isToday -> HakuColors.Surface
          cell.isCurrentMonth -> HakuColors.Ink
          else -> HakuColors.Grey
        },
      )
    }

    if (cell.items.isNotEmpty()) {
      if (wide) {
        Column(
          modifier = Modifier.fillMaxWidth().alpha(contentAlpha),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          cell.items.take(3).forEach { item ->
            MonthItemPill(item = item)
          }
          if (cell.items.size > 3) {
            Text(
              text = "+${cell.items.size - 3}",
              style = HakuText.micro,
              color = HakuColors.Muted,
              modifier = Modifier.padding(horizontal = 2.dp),
            )
          }
        }
      } else {
        Column(
          modifier = Modifier.alpha(contentAlpha),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            cell.items.take(3).forEach { item ->
              MonthToneDot(item = item)
            }
          }
          Text(
            text = if (cell.items.size <= 3) "${cell.items.size}" else "+${cell.items.size - 3}",
            style = HakuText.micro,
            color = HakuColors.Muted,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
private fun MonthItemPill(item: PlanCalendarItem) {
  val isOffer = item.kind == PlanItemKind.OFFER || item.tone == PlanItemTone.OFFERED
  val tone = monthToneOf(item.tone)
  val colors = itemColors(item, tone)
  val violet = HakuColors.Violet
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .clip(MonthPillRadius)
      .background(if (isOffer) HakuColors.VioletSoft else colors.soft, MonthPillRadius)
      .drawBehind {
        if (isOffer) {
          val strokePx = 1.dp.toPx()
          val half = strokePx / 2f
          val r = 4.dp.toPx()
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
        } else {
          drawRect(colors.strong, topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
        }
      }
      .padding(start = if (isOffer) 4.dp else 5.dp, end = 3.dp, top = 1.dp, bottom = 1.dp),
  ) {
    Text(
      text = item.title,
      style = calendarMicroTextStyle(),
      fontWeight = FontWeight.Medium,
      color = if (isOffer) HakuColors.VioletInk else colors.ink,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun MonthToneDot(item: PlanCalendarItem) {
  val isOffer = item.kind == PlanItemKind.OFFER || item.tone == PlanItemTone.OFFERED
  val tone = monthToneOf(item.tone)
  val colors = itemColors(item, tone)
  if (isOffer) {
    val violet = HakuColors.Violet
    Box(
      modifier = Modifier
        .size(6.dp)
        .drawBehind {
          drawCircle(
            color = violet,
            style = Stroke(width = 1.2.dp.toPx()),
          )
        },
    )
  } else {
    Box(
      modifier = Modifier
        .size(6.dp)
        .background(colors.strong, CircleShape),
    )
  }
}

private fun monthToneOf(tone: PlanItemTone): SemanticTone = when (tone) {
  PlanItemTone.URGENT -> SemanticTone.RED
  PlanItemTone.IMPORTANT -> SemanticTone.BLUE
  PlanItemTone.NORMAL -> SemanticTone.GREY
  PlanItemTone.OFFERED -> SemanticTone.VIOLET
}
