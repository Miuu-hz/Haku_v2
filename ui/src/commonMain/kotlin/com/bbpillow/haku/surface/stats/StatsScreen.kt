package com.bbpillow.haku.surface.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.stats.PLUS_FOR_SALE
import com.bbpillow.haku.capture.stats.PeriodKind
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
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
@Composable
fun StatsScreen(
  state: StatsUiState,
  onSelect: (PeriodKind) -> Unit,
  onOpenPlus: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  backLabel: String = "กลับ",
  extra: @Composable (() -> Unit)? = null,
) {
  LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
    item {
      BackTitle(
        title = "สถิติ",
        onBack = onBack,
        eyebrow = "นับจากที่บันทึกไว้จริงเท่านั้น",
        backLabel = backLabel,
      )
    }
    item { PeriodSegments(state, onSelect) }
    val lines = state.lines
    if (lines == null) {
      if (PLUS_FOR_SALE) item { LockedBoard(onOpenPlus) }
      extra?.let { item { it() } }
      return@LazyColumn
    }
    state.board?.let { item { StatsBoardView(it) } }
    // the week is fully drawn by the board; month and year keep their measured lines
    if (state.board?.days.isNullOrEmpty()) {
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          SectionHeader(state.tabs.first { it.kind == state.selected }.label)
          Spacer(Modifier.height(6.dp))
          lines.forEach {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body, modifier = Modifier.padding(vertical = 2.dp))
          }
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
    if (PLUS_FOR_SALE && state.comparisonLocked) {
      item {
        CapsuleButton("เทียบกับ${state.previousLabel}ใน Haku Plus", onOpenPlus, outline = true)
      }
    }
    extra?.let { item { it() } }
  }
}

/** "สัปดาห์ · เดือน · ปี" as one segmented control; Plus-only periods carry a lock icon. */
@Composable
private fun PeriodSegments(state: StatsUiState, onSelect: (PeriodKind) -> Unit) {
  Row(
    Modifier.fillMaxWidth().clip(HakuRadius.Button).background(HakuColors.SurfaceSelected).padding(3.dp),
    horizontalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    state.tabs.forEach { tab ->
      val selected = tab.kind == state.selected
      Row(
        Modifier
          .weight(1f)
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Chip)
          .background(if (selected) HakuColors.Surface else HakuColors.SurfaceSelected)
          .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab.kind) }),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(tab.label, style = MaterialTheme.typography.labelLarge, color = if (selected) HakuColors.Ink else HakuColors.Muted)
        if (PLUS_FOR_SALE && tab.locked) {
          Icon(HakuIcons.Lock, contentDescription = "ต้องใช้ Haku Plus", tint = HakuColors.Muted, modifier = Modifier.padding(start = 4.dp).size(14.dp))
        }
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
