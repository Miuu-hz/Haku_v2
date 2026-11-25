package com.bbpillow.haku.surface.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.thinking.context.AssembledContext
import com.bbpillow.haku.thinking.context.ContextItem
import com.bbpillow.haku.thinking.context.ContextSection
import com.bbpillow.haku.thinking.context.RetrievalTier

/**
 * E5 Design-C inspector: shows the exact last [AssembledContext] sent to the model,
 * grouped by section with token counts, retrieval tiers, reasons, dropped items, and trace.
 */
@Composable
fun ContextInspectorScreen(
  context: AssembledContext?,
  onBack: () -> Unit,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  modifier: Modifier = Modifier,
) {
  var showDropped by remember { mutableStateOf(false) }
  var showTrace by remember { mutableStateOf(false) }

  LazyColumn(
    modifier = modifier
      .fillMaxSize()
      .background(HakuColors.Bg),
    contentPadding = contentPadding,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      BackTitle("ตรวจบริบทล่าสุด", onBack)
    }

    if (context == null) {
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          Text(
            "ยังไม่มีบริบทที่ส่งให้โมเดล",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
          )
        }
      }
      return@LazyColumn
    }

    item {
      SurfaceCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("โทเค็นที่ใช้", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
            StatusChip("${context.usedTokens} / ${context.budgetTokens}", SemanticTone.BLUE)
          }
          if (context.question.isNotBlank()) {
            Text(
              "คำถาม: ${context.question}",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Body,
            )
          }
          Text(
            "ส่ง ${context.items.size} รายการ · ตัดออก ${context.dropped.size} รายการ",
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
        }
      }
    }

    val grouped = ContextSection.entries.mapNotNull { section ->
      val list = context.items.filter { it.section == section }
      if (list.isEmpty()) null else section to list
    }

    grouped.forEach { (section, items) ->
      item {
        SectionHeader(
          sectionTitle(section),
          Modifier.padding(top = 4.dp),
          trailing = "${items.sumOf { it.tokens }} โทเค็น",
        )
      }
      item {
        SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
          items.forEachIndexed { index, item ->
            InspectorItemRow(item, divider = index < items.lastIndex)
          }
        }
      }
    }

    if (context.dropped.isNotEmpty()) {
      item {
        CollapsibleHeader(
          title = "รายการที่ถูกตัดออก (${context.dropped.size})",
          expanded = showDropped,
          onToggle = { showDropped = !showDropped },
        )
      }
      if (showDropped) {
        item {
          SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
            context.dropped.forEachIndexed { index, item ->
              InspectorItemRow(item, divider = index < context.dropped.lastIndex)
            }
          }
        }
      }
    }

    if (context.trace.isNotEmpty()) {
      item {
        CollapsibleHeader(
          title = "บันทึกการทำงาน (${context.trace.size})",
          expanded = showTrace,
          onToggle = { showTrace = !showTrace },
        )
      }
      if (showTrace) {
        itemsIndexed(context.trace) { index, line ->
          if (index == 0) {
            SectionLabel("Trace")
          }
          SurfaceCard(Modifier.fillMaxWidth()) {
            Text(line, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InspectorItemRow(item: ContextItem, divider: Boolean) {
  Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(item.text, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      StatusChip("${item.tokens} tok", SemanticTone.GREY)
      item.tiers.forEach { tier ->
        StatusChip(tierLabel(tier), tierTone(tier))
      }
    }
    Text(item.reason, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    if (divider) HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(top = 4.dp))
  }
}

@Composable
private fun CollapsibleHeader(title: String, expanded: Boolean, onToggle: () -> Unit) {
  SurfaceCard(
    Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Card)
      .clickable(role = Role.Button, onClickLabel = title, onClick = onToggle),
  ) {
    Row(
      Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      Icon(
        HakuIcons.Chevron,
        contentDescription = if (expanded) "ซ่อน" else "แสดง",
        tint = HakuColors.Muted,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

private fun sectionTitle(section: ContextSection): String = when (section) {
  ContextSection.STANDING -> "STANDING · คำสั่งประจำ"
  ContextSection.NOW -> "NOW · ตอนนี้"
  ContextSection.CORE -> "CORE · ความจำหลัก"
  ContextSection.RECALL -> "RECALL · บันทึกประจำวัน"
}

private fun tierLabel(tier: RetrievalTier): String = when (tier) {
  RetrievalTier.ALWAYS -> "ALWAYS"
  RetrievalTier.STRUCTURAL -> "STRUCTURAL"
  RetrievalTier.WORDS -> "WORDS"
  RetrievalTier.SEMANTIC -> "SEMANTIC"
  RetrievalTier.LINK -> "LINK"
  RetrievalTier.CATEGORY -> "CATEGORY"
}

private fun tierTone(tier: RetrievalTier): SemanticTone = when (tier) {
  RetrievalTier.ALWAYS -> SemanticTone.GREY
  RetrievalTier.STRUCTURAL -> SemanticTone.BLUE
  RetrievalTier.WORDS -> SemanticTone.GREEN
  RetrievalTier.SEMANTIC -> SemanticTone.VIOLET
  RetrievalTier.LINK -> SemanticTone.ORANGE
  RetrievalTier.CATEGORY -> SemanticTone.BLUE
}
