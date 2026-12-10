package com.bbpillow.haku.surface.note.page

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.editor.SlashMenuItem
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private val MenuMaxHeight = 264.dp

/**
 * The "/" menu panel, shown right above the editing toolbar. Items still unbuilt are greyed with
 * "เร็ว ๆ นี้" and cannot be tapped. Tapping a row never takes focus away from the block's text field
 * (rows are plain clickables, not focusable fields), so the keyboard stays up.
 */
@Composable
internal fun SlashMenuPanel(
  items: List<SlashMenuItem>,
  onPick: (SlashMenuItem) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 6.dp)
      .clip(HakuRadius.Card)
      .background(HakuColors.Surface, HakuRadius.Card)
      .border(1.dp, HakuColors.Line, HakuRadius.Card)
      .heightIn(max = MenuMaxHeight)
      .verticalScroll(rememberScrollState())
      .padding(vertical = 4.dp),
  ) {
    if (items.isEmpty()) {
      Text(
        text = "ไม่พบรายการที่ตรงกัน",
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Muted,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
      )
    }
    items.forEach { item -> SlashMenuRow(item = item, onPick = { onPick(item) }) }
  }
}

@Composable
private fun SlashMenuRow(item: SlashMenuItem, onPick: () -> Unit) {
  val enabled = !item.comingSoon
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 48.dp)
      .then(
        if (enabled) {
          Modifier.clickable(role = Role.Button, onClickLabel = item.label, onClick = onPick)
        } else {
          Modifier.semantics { disabled() }
        },
      )
      .padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier
        .size(32.dp)
        .background(if (enabled) HakuColors.SurfaceSubtle else HakuColors.Bg, HakuRadius.Button)
        .border(1.dp, HakuColors.Line, HakuRadius.Button),
      contentAlignment = Alignment.Center,
    ) {
      SlashGlyph(key = item.key, enabled = enabled)
    }
    Text(
      text = item.label,
      style = MaterialTheme.typography.bodyLarge,
      color = if (enabled) HakuColors.Ink else HakuColors.Muted,
      maxLines = 1,
      modifier = Modifier.weight(1f),
    )
    if (!enabled) StatusChip(text = "เร็ว ๆ นี้", tone = SemanticTone.GREY)
  }
}

@Composable
private fun SlashGlyph(key: String, enabled: Boolean) {
  val tint = if (enabled) HakuColors.Ink else HakuColors.Muted
  when (key) {
    "todo" -> Icon(HakuIcons.Check, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
    "toggle" -> Icon(HakuIcons.Chevron, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
    else -> Text(
      text = when (key) {
        "text" -> "Aa"
        "h1" -> "H1"
        "h2" -> "H2"
        else -> "·"
      },
      style = MaterialTheme.typography.labelMedium,
      color = tint,
    )
  }
}
