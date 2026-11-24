package com.bbpillow.haku.surface.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText

private val CardPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)

/** Subtle neutral elevation reserved for floating nav / popups only. */
fun Modifier.hakuShadow(shape: Shape = HakuRadius.Card, color: Color = HakuColors.Shadow, elevation: Dp = 10.dp) =
  shadow(elevation, shape, clip = false, ambientColor = color.copy(alpha = 0.06f), spotColor = color.copy(alpha = 0.14f))

/** Flat workspace card with 1dp hairline border and optional 4dp flush semantic left bar. */
@Composable
fun SurfaceCard(
  modifier: Modifier = Modifier,
  color: Color = HakuColors.Surface,
  padding: PaddingValues = CardPadding,
  leftBar: Color? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    modifier
      .clip(HakuRadius.Card)
      .background(color, HakuRadius.Card)
      .border(1.dp, HakuColors.Line, HakuRadius.Card)
      .then(
        if (leftBar != null) {
          Modifier.drawBehind {
            drawRect(leftBar, topLeft = Offset.Zero, size = Size(4.dp.toPx(), size.height))
          }
        } else {
          Modifier
        },
      )
      .padding(padding)
      .then(if (leftBar != null) Modifier.padding(start = 4.dp) else Modifier),
    content = content,
  )
}

/** Flat table/list row with optional 4dp flush left bar and 1dp bottom hairline divider. */
@Composable
fun AccentRow(
  modifier: Modifier = Modifier,
  leftBar: Color? = null,
  divider: Boolean = true,
  content: @Composable RowScope.() -> Unit,
) {
  Column(modifier.fillMaxWidth()) {
    Row(
      Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .then(
          if (leftBar != null) {
            Modifier.drawBehind {
              drawRect(leftBar, topLeft = Offset.Zero, size = Size(4.dp.toPx(), size.height))
            }
          } else {
            Modifier
          },
        )
        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      content = content,
    )
    if (divider) HorizontalDivider(color = HakuColors.Line)
  }
}

/** Violet callout reserved strictly for Haku speech, drafts, and unconfirmed proposals. */
@Composable
fun HakuCallout(
  modifier: Modifier = Modifier,
  label: String? = "Haku",
  dashed: Boolean = false,
  content: @Composable ColumnScope.() -> Unit,
) {
  val shape = if (dashed) HakuRadius.Card else RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp)
  Column(
    modifier
      .clip(shape)
      .background(HakuColors.VioletSoft, shape)
      .drawBehind {
        if (dashed) {
          val strokePx = 1.5.dp.toPx()
          val half = strokePx / 2f
          val r = 8.dp.toPx()
          drawRoundRect(
            color = HakuColors.Violet,
            topLeft = Offset(half, half),
            size = Size(size.width - strokePx, size.height - strokePx),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = strokePx, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))),
          )
        } else {
          drawRect(HakuColors.Violet, topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
        }
      }
      .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (label != null) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(HakuIcons.Spark, contentDescription = null, tint = HakuColors.Violet, modifier = Modifier.size(12.dp))
        Text(label, style = HakuText.micro, color = HakuColors.VioletInk)
      }
    }
    content()
  }
}

/** Highlighted / selected card: flat surface with 1.5dp Ink border. */
@Composable
fun HighlightCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Column(
    modifier
      .clip(HakuRadius.Card)
      .background(HakuColors.Surface, HakuRadius.Card)
      .border(1.5.dp, HakuColors.Ink, HakuRadius.Card)
      .padding(CardPadding),
    content = content,
  )
}

/** Subtle workspace board; legacy [color] parameter is ignored to preserve flat monochrome paper. */
@Suppress("UNUSED_PARAMETER")
@Composable
fun PastelBoard(color: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Column(
    modifier
      .clip(HakuRadius.Card)
      .background(HakuColors.SurfaceSubtle, HakuRadius.Card)
      .border(1.dp, HakuColors.Line, HakuRadius.Card)
      .padding(16.dp),
    content = content,
  )
}

/** Plain paper screen background without decorative gradients. */
@Composable
fun ScreenBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
  Box(modifier.background(HakuColors.Bg), content = content)
}
