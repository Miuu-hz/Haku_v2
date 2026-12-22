package com.bbpillow.haku.surface.timeline

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.ActivityKind
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText

/**
 * Summary card under the mini map showing day totals and the ordered stay/move/gap timeline.
 * Uses wrapping [FlowRow]s so rows stay readable at narrow widths and 1.3x font scale.
 */
@Composable
fun DayMovementCard(movement: DayMovement, modifier: Modifier = Modifier) {
  SurfaceCard(
    modifier = modifier.fillMaxWidth(),
    padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
  ) {
    TotalsLine(movement.totals)
    HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(vertical = 10.dp))
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      movement.segments.forEach { segment ->
        when (segment) {
          is DaySegment.Stay -> StayRow(segment)
          is DaySegment.Move -> MoveRow(segment)
          is DaySegment.Gap -> GapRow(segment)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TotalsLine(totals: DayMovementTotals) {
  val parts = buildList {
    add("${totals.placesVisited} แห่ง")
    // no recorded trip is not "0 minutes": the phone may only have lost the location after leaving
    if (totals.movingMs > 0L) add("เดินทาง ${DayMovement.formatDuration(totals.movingMs)}")
    if (totals.distanceMeters > 0.0) {
      add("เส้นตรงราว ${DayMovement.formatDistance(totals.distanceMeters)}")
    }
    if (totals.steps > 0L) {
      add("${DayMovement.formatSteps(totals.steps)} ก้าว")
    }
  }
  val description = "สรุปวันนี้ " + parts.joinToString(" ")
  FlowRow(
    modifier = Modifier
      .fillMaxWidth()
      .clearAndSetSemantics { contentDescription = description },
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    parts.forEachIndexed { i, text ->
      if (i > 0) Text("·", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      Text(
        text = text,
        style = if (i == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall,
        color = if (i == 0) HakuColors.Ink else HakuColors.Body,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StayRow(stay: DaySegment.Stay) {
  val durationText = DayMovement.formatDuration(stay.durationMs)
  val rangeText = "${stay.from}–${stay.to}"
  val description = buildString {
    stay.mapNumber?.let { append("จุดที่ ").append(it).append(' ') }
    append(stay.placeLabel)
    append(" เวลา ").append(stay.from)
    if (stay.isCurrent) append(" ").append(stay.to) else append(" ถึง ").append(stay.to)
    append(" นาน ").append(durationText)
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 4.dp)
      .clearAndSetSemantics { contentDescription = description },
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Box(Modifier.width(24.dp).padding(top = 1.dp), contentAlignment = Alignment.Center) {
      if (stay.mapNumber != null) {
        val markerModifier = Modifier
          .size(24.dp)
          .background(HakuColors.Ink, CircleShape)
          .then(if (stay.isCurrent) Modifier.border(1.5.dp, HakuColors.Surface, CircleShape) else Modifier)
        Box(markerModifier, contentAlignment = Alignment.Center) {
          Text("${stay.mapNumber}", style = HakuText.micro, color = HakuColors.Surface)
        }
      } else {
        Box(Modifier.size(10.dp).background(HakuColors.Ink, CircleShape))
      }
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        val icon = when (stay.category) {
          PlaceCategory.HOME -> HakuIcons.Home
          PlaceCategory.WORK -> HakuIcons.Work
          PlaceCategory.OTHER -> null
        }
        if (icon != null) {
          Icon(icon, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(15.dp))
        }
        Text(
          text = stay.placeLabel,
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
        )
      }
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(rangeText, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
        Text("·", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        Text(durationText, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoveRow(move: DaySegment.Move) {
  val durationText = DayMovement.formatDuration(move.durationMs)
  val knownModeText = move.mode?.takeIf { it != ActivityKind.STILL }?.let(DayMovement::modeLabel)
  val leadText = if (move.isRoundTrip) "ออกไปแล้วกลับมา" else DayMovement.modeLabel(move.mode)
  val distanceText = if (move.isRoundTrip) null else "เส้นตรงราว ${DayMovement.formatDistance(move.distanceMeters)}"
  val description = if (move.isRoundTrip) {
    listOfNotNull(leadText, knownModeText, durationText).joinToString(" ")
  } else {
    "$leadText $durationText ระยะทาง$distanceText"
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(IntrinsicSize.Min)
      .clearAndSetSemantics { contentDescription = description },
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.width(24.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
      Box(Modifier.width(2.dp).fillMaxHeight().background(HakuColors.LineStrong, HakuRadius.Bar))
    }
    FlowRow(
      modifier = Modifier
        .weight(1f)
        .background(HakuColors.SurfaceSubtle, HakuRadius.Chip)
        .padding(horizontal = 10.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(leadText, style = MaterialTheme.typography.labelMedium, color = HakuColors.Ink)
      if (move.isRoundTrip && knownModeText != null) {
        Text("·", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        Text(knownModeText, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
      }
      Text("·", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      Text(durationText, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
      if (distanceText != null) {
        Text("·", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        Text(distanceText, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GapRow(gap: DaySegment.Gap) {
  val durationText = DayMovement.formatDuration(gap.durationMs)
  val description = "${gap.label} $durationText"
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(IntrinsicSize.Min)
      .clearAndSetSemantics { contentDescription = description },
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.width(24.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
      Box(Modifier.width(2.dp).fillMaxHeight().background(HakuColors.Line, HakuRadius.Bar))
    }
    FlowRow(
      modifier = Modifier.weight(1f).padding(vertical = 3.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(gap.label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      Text("·", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      Text(durationText, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
  }
}
