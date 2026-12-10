package com.bbpillow.haku.surface.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/** Semantic status chip (6dp radius, 13sp SemiBold). Never shows a flag. */
@Composable
fun StatusChip(
  text: String,
  tone: SemanticTone = SemanticTone.GREY,
  modifier: Modifier = Modifier,
  showCheck: Boolean = false,
  icon: ImageVector? = null,
) {
  Row(
    modifier
      .background(tone.soft, HakuRadius.Chip)
      .padding(horizontal = 8.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    val leadingIcon = icon ?: if (showCheck) HakuIcons.Check else null
    if (leadingIcon != null) {
      Icon(leadingIcon, contentDescription = null, tint = tone.ink, modifier = Modifier.size(13.dp))
    }
    Text(text, style = MaterialTheme.typography.labelMedium, color = tone.ink)
  }
}

/** Importance flag chip: draws a filled flag ONLY for [SemanticTone.RED] (urgent) and [SemanticTone.BLUE] (important). */
@Composable
fun ImportanceFlag(
  text: String,
  tone: SemanticTone,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier
      .background(tone.soft, HakuRadius.Chip)
      .padding(horizontal = 8.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (tone == SemanticTone.RED || tone == SemanticTone.BLUE) {
      Icon(HakuIcons.Flag, contentDescription = null, tint = tone.strong, modifier = Modifier.size(12.dp))
    }
    Text(text, style = MaterialTheme.typography.labelMedium, color = tone.ink)
  }
}

/** Selectable filter chip with 44dp min height, 8dp radius, centered content, and selectable semantics. */
@Composable
fun FilterChip(
  text: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  role: Role = Role.Tab,
) {
  val shape = HakuRadius.Button
  val bg = if (selected) HakuColors.Ink else HakuColors.Surface
  val textColor = when {
    selected -> HakuColors.Surface
    enabled -> HakuColors.Ink
    else -> HakuColors.Muted
  }
  Row(
    modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(shape)
      .background(bg, shape)
      .then(if (!selected) Modifier.border(1.dp, HakuColors.LineStrong, shape) else Modifier)
      .selectable(selected = selected, enabled = enabled, role = role, onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
  ) {
    if (selected) {
      Icon(HakuIcons.Check, contentDescription = null, tint = HakuColors.Surface, modifier = Modifier.size(14.dp))
    }
    Text(
      text,
      style = MaterialTheme.typography.labelLarge,
      color = textColor,
      maxLines = 1,
      softWrap = false,
    )
  }
}

/** Where a memory line came from; external data never becomes permanent memory. */
enum class Provenance(val label: String, val tone: SemanticTone) {
  User("คุณพิมพ์เอง", SemanticTone.GREY),
  System("ระบบสรุป", SemanticTone.VIOLET),
  External("ภายนอก", SemanticTone.GREY),
}

/** Semantic provenance badge; External carries a lock icon and stays neutral grey. */
@Composable
fun ProvenanceBadge(provenance: Provenance, modifier: Modifier = Modifier) {
  Row(
    modifier
      .background(provenance.tone.soft, HakuRadius.Chip)
      .padding(horizontal = 8.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (provenance == Provenance.External) {
      Icon(HakuIcons.Lock, contentDescription = null, tint = provenance.tone.ink, modifier = Modifier.size(12.dp))
    }
    Text(provenance.label, style = MaterialTheme.typography.labelMedium, color = provenance.tone.ink)
  }
}

/** Flat card showing data that left the device today: green "อยู่ในเครื่อง" when 0, orange "มีการส่งออก" when > 0. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EgressCounter(count: Int, modifier: Modifier = Modifier) {
  SurfaceCard(modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        "ข้อมูลออกนอกเครื่องวันนี้",
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Body,
        modifier = Modifier.weight(1f),
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        StatusChip(
          text = if (count == 0) "อยู่ในเครื่อง" else "มีการส่งออก",
          tone = if (count == 0) SemanticTone.GREEN else SemanticTone.ORANGE,
        )
        Text(
          "$count ครั้ง",
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
        )
      }
    }
  }
}
