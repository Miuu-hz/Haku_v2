package com.bbpillow.haku.surface.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors

/** Donut progress ring with solid Blue arc over Track. [fraction] is 0..1. */
@Composable
fun DonutChart(fraction: Float, modifier: Modifier = Modifier, size: Dp = 112.dp, label: String = "${(fraction * 100).toInt()}%") {
  Box(modifier.size(size), contentAlignment = Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) {
      val w = this.size.width * 0.125f
      val inset = this.size.width * 0.125f
      val arcSize = Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
      val topLeft = Offset(inset, inset)
      drawArc(HakuColors.Track, 0f, 360f, false, topLeft, arcSize, style = Stroke(w))
      drawArc(
        HakuColors.Blue,
        -90f,
        360f * fraction.coerceIn(0f, 1f),
        false,
        topLeft,
        arcSize,
        style = Stroke(w, cap = StrokeCap.Round),
      )
    }
    Text(label, style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink)
  }
}
