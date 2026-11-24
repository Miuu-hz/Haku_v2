package com.bbpillow.haku.surface.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/** Screen title area with optional muted eyebrow over a 28sp Bold headline. */
@Composable
fun ScreenTitle(title: String, modifier: Modifier = Modifier, eyebrow: String? = null) {
  Column(
    modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (eyebrow != null) Text(eyebrow, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    Text(title, style = MaterialTheme.typography.headlineMedium, color = HakuColors.Ink)
  }
}

/** Back icon button paired with an optional eyebrow, heading-marked title, and optional trailing slot. */
@Composable
fun BackTitle(
  title: String,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  eyebrow: String? = null,
  backLabel: String = "กลับ",
  trailing: (@Composable () -> Unit)? = null,
) {
  Row(
    modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    BackIconButton(onClick = onBack, label = backLabel)
    Column(
      Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (eyebrow != null) {
        Text(eyebrow, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
      Text(
        title,
        style = MaterialTheme.typography.headlineMedium,
        color = HakuColors.Ink,
        modifier = Modifier.semantics { heading() },
      )
    }
    trailing?.invoke()
  }
}

/** Section header (18sp Bold) with an optional muted trailing note (13sp). */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: String? = null) {
  Row(
    modifier.fillMaxWidth().padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
    if (trailing != null) Text(trailing, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  }
}

/** Small group label above a list card (13sp SemiBold, natural case). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
  Text(text, style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted, modifier = modifier.padding(start = 4.dp))
}

/** 44dp minimum touch target back icon button. */
@Composable
fun BackIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, label: String = "กลับ") {
  Box(
    modifier
      .size(44.dp)
      .clip(HakuRadius.Button)
      .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(HakuIcons.Back, contentDescription = label, tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
  }
}
