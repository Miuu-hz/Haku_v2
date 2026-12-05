package com.bbpillow.haku.surface.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.home.HomeDecisionRow
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

/** Shared pending-offer decisions section used by HomeBriefScreen and FollowScreen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DecisionsSection(
  decisions: List<HomeDecisionRow>,
  decisionMessage: String?,
  onConfirm: (String) -> Unit,
  onDismiss: (String) -> Unit,
  modifier: Modifier = Modifier,
  showHeader: Boolean = true,
  dashed: Boolean = true,
) {
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (decisions.isNotEmpty()) {
      if (showHeader) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "รอคุณตัดสิน",
            style = MaterialTheme.typography.titleMedium,
            color = HakuColors.Ink,
            modifier = Modifier.weight(1f),
          )
          StatusChip("${decisions.size}", SemanticTone.ORANGE)
        }
      }
      decisions.forEach { row ->
        HakuCallout(modifier = Modifier.fillMaxWidth(), label = "Haku เสนอ", dashed = dashed) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              HakuIcons.Calendar,
              contentDescription = null,
              tint = HakuColors.VioletInk,
              modifier = Modifier.padding(top = 2.dp).size(20.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(row.heading, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = HakuColors.Ink)
              Text(row.detail, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
              row.warning?.let { StatusChip(it, SemanticTone.ORANGE, Modifier.padding(top = 4.dp)) }
            }
          }
          FlowRow(
            modifier = Modifier.padding(start = 32.dp, top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            CapsuleButton("เพิ่ม", { onConfirm(row.id) })
            CapsuleButton("ไม่ใช่", { onDismiss(row.id) }, outline = true)
          }
        }
      }
    }
    if (decisionMessage != null) {
      Text(
        text = decisionMessage,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Body,
      )
    }
  }
}
