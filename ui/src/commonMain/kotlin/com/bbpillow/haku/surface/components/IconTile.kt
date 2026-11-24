package com.bbpillow.haku.surface.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuTone

/** Plain monoline icon centered inside [size]. [tone] is kept only for legacy signature compatibility. */
@Suppress("UNUSED_PARAMETER")
@Composable
fun IconTile(icon: ImageVector, tone: HakuTone, modifier: Modifier = Modifier, size: Dp = 46.dp) {
  Box(
    modifier.size(size),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      icon,
      contentDescription = null,
      tint = HakuColors.Body,
      modifier = Modifier.size((size * 0.55f).coerceIn(18.dp, 28.dp)),
    )
  }
}
