package com.bbpillow.haku.surface.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/** Primary dark button or outlined secondary button with 44dp minimum touch height and 8dp radius. */
@Composable
fun CapsuleButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  outline: Boolean = false,
  enabled: Boolean = true,
) {
  val shape = HakuRadius.Button
  val bg = when {
    !enabled -> HakuColors.Track
    outline -> HakuColors.Surface
    else -> HakuColors.Ink
  }
  val contentColor = when {
    !enabled -> HakuColors.Muted
    outline -> HakuColors.Ink
    else -> HakuColors.Surface
  }
  Box(
    modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(shape)
      .background(bg, shape)
      .then(if (outline && enabled) Modifier.border(1.dp, HakuColors.LineStrong, shape) else Modifier)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 10.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = contentColor)
  }
}
