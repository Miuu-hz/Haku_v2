package com.bbpillow.haku.surface.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors

/** Diagonal hatch = "unknown data" (DESIGN.md). One helper shared by every chart. */
fun DrawScope.drawHatch(
  left: Float = 0f,
  width: Float = size.width,
  step: Dp = 6.dp,
  stroke: Dp = 2.dp,
) {
  drawRect(HakuColors.Track, topLeft = Offset(left, 0f), size = Size(width, size.height))
  clipRect(left = left, top = 0f, right = left + width, bottom = size.height) {
    val stepPx = step.toPx()
    var sx = left - size.height
    while (sx < left + width + size.height) {
      drawLine(Color.White, Offset(sx, size.height), Offset(sx + size.height, 0f), strokeWidth = stroke.toPx())
      sx += stepPx
    }
  }
}
