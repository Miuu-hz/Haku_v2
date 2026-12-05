package com.bbpillow.haku.surface.note

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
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

/** Short-lived bar at the bottom of the Notes tab: a message and one action (e.g. "ลบหน้าแล้ว" / "ยกเลิก"). */
@Composable
fun UndoBar(
  message: String,
  actionLabel: String,
  onAction: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .background(HakuColors.Ink, HakuRadius.Card)
      .padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = message,
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Surface,
      modifier = Modifier.weight(1f).padding(vertical = 12.dp),
    )
    Box(
      modifier = Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = actionLabel, onClick = onAction)
        .padding(horizontal = 12.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(text = actionLabel, style = MaterialTheme.typography.labelLarge, color = HakuColors.Surface)
    }
  }
}
