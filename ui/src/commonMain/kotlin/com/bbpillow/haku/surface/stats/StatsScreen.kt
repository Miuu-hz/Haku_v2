package com.bbpillow.haku.surface.stats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.stats.PeriodKind
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ScreenTitle
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * P2.8 statistics: period tabs, the period's measured lines, and the comparison with the previous period. State-hoisted:
 * [state] comes from StatsPresenter. A locked tab or comparison (FREE) opens the existing Haku Plus screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(
  state: StatsUiState,
  onSelect: (PeriodKind) -> Unit,
  onOpenPlus: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
    item {
      Row(
        Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClick = onBack)
          .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(HakuIcons.Back, contentDescription = null, tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
        Text("หน้าแรก", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
      }
    }
    item { ScreenTitle("สถิติ", eyebrow = "นับจากที่บันทึกไว้จริงเท่านั้น") }
    item {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        state.tabs.forEach { tab ->
          FilterChip(
            text = if (tab.locked) "${tab.label} · Plus" else tab.label,
            selected = tab.kind == state.selected,
            onClick = { onSelect(tab.kind) },
          )
        }
      }
    }
    val lines = state.lines
    if (lines == null) {
      item { LockedBoard(onOpenPlus) }
      return@LazyColumn
    }
    item {
      SurfaceCard(Modifier.fillMaxWidth()) {
        SectionHeader(state.tabs.first { it.kind == state.selected }.label)
        Spacer(Modifier.height(6.dp))
        lines.forEach {
          Text(
            it,
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Body,
            modifier = Modifier.padding(vertical = 2.dp),
          )
        }
      }
    }
    state.comparison?.let { rows ->
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          SectionHeader("เทียบกับ${state.previousLabel}")
          Spacer(Modifier.height(6.dp))
          rows.forEach {
            Text(
              it,
              style = MaterialTheme.typography.bodyMedium,
              color = HakuColors.Body,
              modifier = Modifier.padding(vertical = 2.dp),
            )
          }
        }
      }
    }
    if (state.comparisonLocked) {
      item {
        CapsuleButton("เทียบกับ${state.previousLabel}ใน Haku Plus", onOpenPlus, outline = true)
      }
    }
  }
}

/** Month/year on FREE: says plainly that nothing is lost, then offers the Plus screen. */
@Composable
private fun LockedBoard(onOpenPlus: () -> Unit) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
      Text("สถิติรายเดือนและรายปีอยู่ใน Haku Plus", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink, modifier = Modifier.weight(1f))
      StatusChip("Haku Plus", SemanticTone.GREY)
    }
    Text(
      "ข้อมูลของคุณยังบันทึกอยู่ครบ ไม่มีอะไรถูกล็อกหรือลบ สัปดาห์นี้ดูได้ฟรีตลอด",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(top = 10.dp),
    )
    CapsuleButton("ดู Haku Plus", onOpenPlus, Modifier.padding(top = 12.dp))
  }
}
