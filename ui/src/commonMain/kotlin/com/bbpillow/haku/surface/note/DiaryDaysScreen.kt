package com.bbpillow.haku.surface.note

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/** Sub-screen opened by the fixed "บันทึกประจำวัน" row: lists recent diary days to open in Timeline. */
@Composable
fun DiaryDaysScreen(
  days: List<NoteDayRow>,
  onOpenDay: (String) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = contentPadding,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item(key = "diary/title") {
      BackTitle("บันทึกประจำวัน", onBack = onBack, eyebrow = "Haku จดทุกวัน")
    }
    item(key = "diary/label") {
      SectionLabel("บันทึกล่าสุด")
    }
    item(key = "diary/days") {
      SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
        days.forEachIndexed { index, row ->
          DiaryDayListRow(
            row = row,
            onClick = { onOpenDay(row.day) },
            divider = index < days.lastIndex,
          )
        }
      }
    }
  }
}

@Composable
private fun DiaryDayListRow(
  row: NoteDayRow,
  onClick: () -> Unit,
  divider: Boolean,
) {
  Column(Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 52.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(row.dateLabel, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink, modifier = Modifier.weight(1f))
        if (row.lineCount > 0) {
          Text("${row.lineCount} รายการ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
        Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(18.dp))
      }
      Text(
        text = row.preview ?: "ยังไม่มีบันทึก",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (divider) HorizontalDivider(color = HakuColors.Line)
  }
}
