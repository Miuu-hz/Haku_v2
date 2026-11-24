package com.bbpillow.haku.surface.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

data class BarSegment(
  val label: String,
  val value: Float,
  val countText: String,
  val color: Color,
  val hatched: Boolean = false,
)

private val SwatchRadius = RoundedCornerShape(3.dp)
private val StripeLight = Color(0xFFFFFFFF)
private val StripeBase = Color(0xFFE3E3DF)

/** Horizontal stacked bar with 2dp segment gaps, optional diagonal hatched segment, and wrapping legend. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StackedBar(
  segments: List<BarSegment>,
  modifier: Modifier = Modifier,
  totalLabel: String? = null,
  barHeight: Dp = 14.dp,
) {
  val active = segments.filter { it.value > 0f }
  val total = active.sumOf { it.value.toDouble() }.toFloat()
  val summary = buildString {
    if (totalLabel != null) append(totalLabel).append(": ")
    append(segments.joinToString(", ") { "${it.label} ${it.countText}" })
  }

  Column(
    modifier.clearAndSetSemantics { contentDescription = summary },
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Canvas(
      Modifier
        .fillMaxWidth()
        .height(barHeight)
        .clip(HakuRadius.Bar),
    ) {
      if (total <= 0f) {
        drawRect(HakuColors.Track, size = size)
        return@Canvas
      }
      val gapPx = 2.dp.toPx()
      val totalGap = gapPx * (active.size - 1).coerceAtLeast(0)
      val usableWidth = (size.width - totalGap).coerceAtLeast(0f)
      var x = 0f
      active.forEachIndexed { index, seg ->
        val w = usableWidth * (seg.value / total)
        if (seg.hatched) {
          drawRect(StripeBase, topLeft = Offset(x, 0f), size = Size(w, size.height))
          clipRect(left = x, top = 0f, right = x + w, bottom = size.height) {
            val step = 6.dp.toPx()
            val stroke = 2.dp.toPx()
            var sx = x - size.height
            while (sx < x + w + size.height) {
              drawLine(
                color = StripeLight,
                start = Offset(sx, size.height),
                end = Offset(sx + size.height, 0f),
                strokeWidth = stroke,
              )
              sx += step
            }
          }
        } else {
          drawRect(seg.color, topLeft = Offset(x, 0f), size = Size(w, size.height))
        }
        x += w + if (index < active.lastIndex) gapPx else 0f
      }
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (totalLabel != null) {
        Text(totalLabel, style = MaterialTheme.typography.labelMedium, color = HakuColors.Ink)
      }
      segments.forEach { seg ->
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          if (seg.hatched) {
            Canvas(Modifier.size(12.dp).clip(SwatchRadius)) {
              drawRect(StripeBase)
              val step = 5.dp.toPx()
              var sx = -size.height
              while (sx < size.width + size.height) {
                drawLine(StripeLight, Offset(sx, size.height), Offset(sx + size.height, 0f), strokeWidth = 1.5.dp.toPx())
                sx += step
              }
            }
          } else {
            Box(Modifier.size(12.dp).background(seg.color, SwatchRadius))
          }
          Text("${seg.label} ${seg.countText}", style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
        }
      }
    }
  }
}
