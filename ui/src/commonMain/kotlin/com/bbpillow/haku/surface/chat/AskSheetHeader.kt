package com.bbpillow.haku.surface.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/** Header of the "ถาม Haku" sheet: title, grey "ในเครื่อง" chip, 44dp close, and the page the question is about. */
@Composable
internal fun AskSheetHeader(contextLabel: String?, onClose: () -> Unit, modifier: Modifier = Modifier) {
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        "ถาม Haku",
        style = MaterialTheme.typography.headlineMedium,
        color = HakuColors.Ink,
        modifier = Modifier.semantics { heading() },
      )
      StatusChip("ในเครื่อง", SemanticTone.GREY)
      Box(Modifier.weight(1f))
      Box(
        Modifier
          .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "ปิด", onClick = onClose)
          .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text("ปิด", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
      }
    }
    if (contextLabel != null) {
      Text("หน้านี้: $contextLabel", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
  }
}
