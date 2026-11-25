package com.bbpillow.haku.surface.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.health.ReadinessScoreOutput
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private val StripeLight = Color(0xFFFFFFFF)
private val StripeBase = Color(0xFFE3E3DF)
private val SwatchRadius = RoundedCornerShape(3.dp)
private val ChartHeight = 76.dp
private val MissingBarHeight = 54.dp

/**
 * Daily readiness summary card with numeric 0..100 score, concrete Thai reasons,
 * and a single-axis 7-day bar chart (hatched bars for missing days, never interpolated).
 */
@Composable
fun ReadinessCard(
  today: ReadinessScoreOutput?,
  weekScores: List<Pair<String, Int?>>,
  onOpenConsent: () -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = "ความพร้อมวันนี้",
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
          modifier = Modifier.weight(1f),
        )
        Box(
          Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button, onClickLabel = "ตั้งค่าข้อมูลสุขภาพ", onClick = onOpenConsent)
            .padding(horizontal = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text("สิทธิ์ข้อมูล", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
        }
      }

      if (today == null) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("ยังไม่มีคะแนนความพร้อม", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
          Text(
            "ต้องมีข้อมูลสุขภาพอย่างน้อย 1 ประเภทวันนี้ และข้อมูลย้อนหลังอย่างน้อย 3 วันในช่วง 14 วัน",
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
          CapsuleButton("จัดการข้อมูลสุขภาพ", onOpenConsent, outline = true, modifier = Modifier.padding(top = 4.dp))
        }
      } else {
        ScoreSection(today)
      }

      if (weekScores.isNotEmpty()) {
        HorizontalDivider(color = HakuColors.Line)
        WeekReadinessChart(weekScores.takeLast(7))
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScoreSection(today: ReadinessScoreOutput) {
  val (label, tone) = when {
    today.score >= 75 -> "พร้อมมาก" to SemanticTone.GREEN
    today.score >= 50 -> "ปานกลาง" to SemanticTone.GREY
    else -> "ควรพักเพิ่ม" to SemanticTone.ORANGE
  }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        Modifier.align(Alignment.CenterVertically),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text("${today.score}", style = MaterialTheme.typography.displayLarge, color = HakuColors.Ink)
        Text("/ 100", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, modifier = Modifier.padding(bottom = 6.dp))
      }
      StatusChip(label, tone, Modifier.align(Alignment.CenterVertically))
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      today.reasons.forEach { reason ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("•", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
          Text(reason, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body, modifier = Modifier.weight(1f))
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeekReadinessChart(days: List<Pair<String, Int?>>) {
  val summary = days.joinToString(", ") { (day, score) ->
    "$day: ${score?.toString() ?: "ไม่มีข้อมูล"}"
  }

  Column(
    Modifier
      .fillMaxWidth()
      .clearAndSetSemantics { contentDescription = "ความพร้อม 7 วันล่าสุด: $summary" },
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("ความพร้อม 7 วันล่าสุด (0–100)", style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted)

    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
      ) {
        days.forEachIndexed { index, (_, score) ->
          val isLatest = index == days.lastIndex
          val barColor = if (isLatest) HakuColors.Blue else HakuColors.Grey
          Column(
            Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              text = score?.toString() ?: "—",
              style = MaterialTheme.typography.bodySmall,
              color = if (score != null) HakuColors.Ink else HakuColors.Muted,
              maxLines = 1,
            )
            Box(
              Modifier
                .fillMaxWidth()
                .height(ChartHeight),
              contentAlignment = Alignment.BottomCenter,
            ) {
              if (score == null) {
                HatchedBar(
                  Modifier
                    .fillMaxWidth()
                    .height(MissingBarHeight),
                )
              } else {
                val fraction = (score.coerceIn(0, 100) / 100f)
                val barHeight = (ChartHeight * fraction).coerceAtLeast(4.dp)
                Box(
                  Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .background(barColor, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                )
              }
            }
          }
        }
      }

      // Single baseline axis in Ink (DESIGN.md)
      HorizontalDivider(color = HakuColors.Ink, thickness = 1.dp)

      Row(
        Modifier
          .fillMaxWidth()
          .padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        days.forEach { (day, _) ->
          Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(
              text = shortDayLabel(day),
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
              maxLines = 1,
            )
          }
        }
      }
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      LegendSwatch(color = HakuColors.Blue, hatched = false, label = "วันนี้")
      LegendSwatch(color = HakuColors.Grey, hatched = false, label = "วันก่อนหน้า")
      LegendSwatch(color = StripeBase, hatched = true, label = "ไม่มีข้อมูล")
    }
  }
}

@Composable
private fun HatchedBar(modifier: Modifier = Modifier) {
  Canvas(modifier.clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))) {
    drawRect(StripeBase, topLeft = Offset.Zero, size = size)
    clipRect {
      val step = 6.dp.toPx()
      val stroke = 2.dp.toPx()
      var sx = -size.height
      while (sx < size.width + size.height) {
        drawLine(
          color = StripeLight,
          start = Offset(sx, size.height),
          end = Offset(sx + size.height, 0f),
          strokeWidth = stroke,
        )
        sx += step
      }
    }
  }
}

@Composable
private fun LegendSwatch(color: Color, hatched: Boolean, label: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    if (hatched) {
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
      Box(Modifier.size(12.dp).background(color, SwatchRadius))
    }
    Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
  }
}

private fun shortDayLabel(day: String): String {
  if (Regex("""\d{4}-\d{2}-\d{2}""").matches(day)) {
    return (day.takeLast(2).toIntOrNull() ?: day).toString()
  }
  return day
}
