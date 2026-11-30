package com.bbpillow.haku.surface.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.action.ScriptRunOutput
import com.bbpillow.haku.action.chartAsText
import com.bbpillow.haku.action.formatChartNumber
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import kotlin.math.max

/**
 * Horizontal bar chart for completed `script.run` turns following DESIGN.md ("สมุดงานเรียบ สีมีความหมาย"):
 * flat paper card, single axis, blue only for the bar the answer is about (unknown = all [HakuColors.Grey]),
 * with every bar's label and numeric value rendered as text (never colour alone).
 */
@Composable
fun ScriptChart(
  chart: ScriptRunOutput.Chart,
  modifier: Modifier = Modifier,
) {
  val summary = remember(chart) { chartAsText(chart) }
  // ponytail: the chart payload does not say which bar the answer is about, so every bar stays grey (-1 = unknown).
  val highlight = -1
  val maxValue = remember(chart.bars) {
    chart.bars.maxOfOrNull { max(0.0, it.value) }?.takeIf { it > 0.0 } ?: 1.0
  }

  SurfaceCard(
    modifier = modifier
      .fillMaxWidth()
      .semantics(mergeDescendants = true) { contentDescription = summary },
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        text = chart.title,
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
      )
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        chart.bars.forEachIndexed { index, bar ->
          val fraction = (bar.value.coerceAtLeast(0.0) / maxValue).toFloat().coerceIn(0f, 1f)
          val fillColor = if (index == highlight) HakuColors.Blue else HakuColors.Grey
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = bar.label,
                style = MaterialTheme.typography.bodySmall,
                color = HakuColors.Body,
                modifier = Modifier.weight(1f),
              )
              Text(
                text = formatChartNumber(bar.value),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = HakuColors.Ink,
              )
            }
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(HakuRadius.Bar)
                .background(HakuColors.Track),
            ) {
              if (fraction > 0f) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(HakuRadius.Bar)
                    .background(fillColor),
                )
              }
            }
          }
        }
      }
      if (chart.note.isNotBlank()) {
        Text(
          text = chart.note,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    }
  }
}
