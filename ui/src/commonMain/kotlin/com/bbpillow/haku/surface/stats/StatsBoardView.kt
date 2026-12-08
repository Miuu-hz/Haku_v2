package com.bbpillow.haku.surface.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.components.drawHatch
import com.bbpillow.haku.surface.theme.HakuColors

private val ChartHeight = 80.dp
private val BarShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
private const val FULL_BAR_HOURS = 24.0

/** Stats.dc.html layout from measured data only: time away from home per day (today blue, rest grey, unknown hatched) and count tiles. */
@Composable
fun StatsBoardView(board: StatsBoard, modifier: Modifier = Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (board.days.isNotEmpty()) SurfaceCard(Modifier.fillMaxWidth()) { AwayChart(board) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      // no distance tile: the stats data holds travel time, never kilometres
      CountTile("${board.places}", "สถานที่", Modifier.weight(1f))
      CountTile("${board.appointments}", "นัด", Modifier.weight(1f))
    }
  }
}

@Composable
private fun AwayChart(board: StatsBoard) {
  val summary = board.days.joinToString(", ") { "${it.label} ${if (it.hours == null) "ไม่มีข้อมูล" else "${it.valueText} ชม."}" }
  Column(Modifier.clearAndSetSemantics { contentDescription = "เวลานอกบ้าน $summary" }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("เวลานอกบ้าน", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
    board.avgText?.let { Text("เฉลี่ย $it ชม./วัน", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
      board.days.forEach { day -> DayBar(day, Modifier.weight(1f)) }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(HakuColors.Ink))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      board.days.forEach { day ->
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
          Text(day.label, style = MaterialTheme.typography.bodySmall, color = if (day.isToday) HakuColors.Ink else HakuColors.Muted, maxLines = 1)
        }
      }
    }
    Text("ลายทแยง = ไม่มีข้อมูลวันนั้น", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  }
}

@Composable
private fun DayBar(day: StatsDay, modifier: Modifier) {
  Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(day.valueText, style = MaterialTheme.typography.bodySmall, color = if (day.hours != null) HakuColors.Ink else HakuColors.Muted, maxLines = 1)
    Box(Modifier.fillMaxWidth().height(ChartHeight), contentAlignment = Alignment.BottomCenter) {
      val hours = day.hours
      if (hours == null) {
        val trackColor = HakuColors.Track
        val surfaceColor = HakuColors.Surface
        Canvas(Modifier.fillMaxWidth().height(ChartHeight * 0.65f).clip(BarShape)) { drawHatch(trackColor, surfaceColor) }
      } else {
        val h = (ChartHeight * (hours / FULL_BAR_HOURS).toFloat().coerceIn(0f, 1f)).coerceAtLeast(4.dp)
        Box(Modifier.fillMaxWidth().height(h).background(if (day.isToday) HakuColors.Blue else HakuColors.Grey, BarShape))
      }
    }
  }
}

@Composable
private fun CountTile(number: String, label: String, modifier: Modifier) {
  SurfaceCard(modifier) {
    Text(number, style = MaterialTheme.typography.titleLarge, color = HakuColors.Ink)
    Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 2.dp))
  }
}
