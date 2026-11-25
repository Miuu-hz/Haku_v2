package com.bbpillow.haku.surface.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.thinking.routing.RoutingCountsOutput
import com.bbpillow.haku.thinking.routing.RoutingLayer

/** Summary card showing how many turns each routing layer answered without storing message content. */
@Composable
fun RoutingStatsCard(
  counts: RoutingCountsOutput,
  modifier: Modifier = Modifier,
) {
  SurfaceCard(modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("สัดส่วนการตอบคำถาม", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        if (counts.total > 0L) {
          Text("${counts.total} ครั้ง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }

      if (counts.total == 0L) {
        Text("ยังไม่มีสถิติ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      } else {
        val segments = listOf(
          Triple(RoutingLayer.RULE, counts.rule, HakuColors.Green),
          Triple(RoutingLayer.EMBEDDING, counts.embedding, HakuColors.Blue),
          Triple(RoutingLayer.MODEL, counts.model, HakuColors.Violet),
        )
        Row(
          Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(HakuRadius.Bar)
            .background(HakuColors.Track),
        ) {
          segments.forEach { (_, count, color) ->
            if (count > 0L) {
              Box(
                Modifier
                  .weight(count.toFloat())
                  .fillMaxHeight()
                  .background(color),
              )
            }
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          LayerRow("กฎ", counts.rule, counts.percent(RoutingLayer.RULE), HakuColors.Green)
          LayerRow("ฝังความหมาย", counts.embedding, counts.percent(RoutingLayer.EMBEDDING), HakuColors.Blue)
          LayerRow("โมเดล", counts.model, counts.percent(RoutingLayer.MODEL), HakuColors.Violet)
        }
      }
    }
  }
}

@Composable
private fun LayerRow(label: String, count: Long, percent: Int, color: Color) {
  Row(
    Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
      Modifier
        .size(8.dp)
        .clip(CircleShape)
        .background(color),
    )
    Text(label, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
    Text("$count ครั้ง ($percent%)", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  }
}
