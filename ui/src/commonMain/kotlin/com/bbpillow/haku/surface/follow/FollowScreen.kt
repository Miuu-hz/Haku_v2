package com.bbpillow.haku.surface.follow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.AccentRow
import com.bbpillow.haku.surface.components.ConfirmDialog
import com.bbpillow.haku.surface.components.DecisionsSection
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.ScreenTitle
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.home.HomeDecisionRow
import com.bbpillow.haku.surface.intent.IntentItem
import com.bbpillow.haku.surface.tasks.FlatTaskRow
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskQuadrant

private val CheckboxShape = RoundedCornerShape(4.dp)

/** Follow tab: pending decisions, overdue tasks, and standing intentions Haku is watching. State-hoisted. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FollowScreen(
  decisions: List<HomeDecisionRow>,
  decisionMessage: String?,
  onConfirmDecision: (String) -> Unit,
  onDismissDecision: (String) -> Unit,
  overdueTasks: List<FlatTaskRow>,
  onToggleTaskDone: (String) -> Unit,
  onOpenTask: (String) -> Unit,
  intentions: List<IntentItem>,
  onCancelIntention: (IntentItem) -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var cancelling by remember { mutableStateOf<IntentItem?>(null) }

  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = contentPadding,
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      ScreenTitle("ตามงาน", eyebrow = "เรื่องที่รอคุณตัดสิน และเรื่องที่ Haku ตามให้")
    }

    if (decisions.isEmpty() && overdueTasks.isEmpty() && intentions.isEmpty()) {
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          Text(
            text = "ยังไม่มีเรื่องที่รอคุณตัดสิน งานเลยกำหนด หรือเรื่องที่ Haku ตามให้",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
          )
        }
      }
    }

    if (decisions.isNotEmpty()) {
      item {
        DecisionsSection(
          decisions = decisions,
          decisionMessage = decisionMessage,
          onConfirm = onConfirmDecision,
          onDismiss = onDismissDecision,
        )
      }
    }

    if (overdueTasks.isNotEmpty()) {
      item { SectionHeader("เลยกำหนด", trailing = "${overdueTasks.size}") }
      item {
        SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
          overdueTasks.forEachIndexed { index, task ->
            OverdueTaskRow(
              task = task,
              divider = index < overdueTasks.lastIndex,
              onToggleDone = { onToggleTaskDone(task.id) },
              onOpen = { onOpenTask(task.id) },
            )
          }
        }
      }
    }

    if (intentions.isNotEmpty()) {
      item { SectionHeader("Haku ตามให้", trailing = "${intentions.size}") }
      item {
        SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
          intentions.forEachIndexed { index, item ->
            Row(
              modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (item.active) HakuColors.Ink else HakuColors.Muted,
                  )
                  StatusChip(
                    text = if (item.active) "กำลังเฝ้าดู" else "จบแล้ว",
                    tone = if (item.active) SemanticTone.GREEN else SemanticTone.GREY,
                  )
                }
                Text(item.detail, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
              }
              Box(
                modifier = Modifier
                  .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                  .clip(HakuRadius.Button)
                  .clickable(role = Role.Button) { cancelling = item }
                  .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text("ยกเลิก", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
              }
            }
            if (index < intentions.lastIndex) HorizontalDivider(color = HakuColors.Line)
          }
        }
      }
    }
  }

  cancelling?.let { item ->
    ConfirmDialog(
      title = "ยกเลิกรายการนี้?",
      message = "${item.title} จะถูกลบจากเครื่องทันที และจะไม่เตือนอีก",
      confirmText = "ยกเลิกรายการ",
      onConfirm = { onCancelIntention(item); cancelling = null },
      onDismiss = { cancelling = null },
      dismissText = "ไม่ยกเลิก",
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverdueTaskRow(
  task: FlatTaskRow,
  divider: Boolean,
  onToggleDone: () -> Unit,
  onOpen: () -> Unit,
) {
  val desc = if (task.isDone) "ยกเลิกเสร็จ ${task.title}" else "ทำเสร็จ ${task.title}"
  AccentRow(leftBar = HakuColors.Red, divider = divider) {
    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onToggleDone)
        .semantics { contentDescription = desc },
      contentAlignment = Alignment.Center,
    ) {
      Box(
        modifier = Modifier
          .size(18.dp)
          .clip(CheckboxShape)
          .background(if (task.isDone) HakuColors.Ink else Color.Transparent, CheckboxShape)
          .then(if (!task.isDone) Modifier.border(1.6.dp, HakuColors.Grey, CheckboxShape) else Modifier),
        contentAlignment = Alignment.Center,
      ) {
        if (task.isDone) {
          Icon(HakuIcons.Check, contentDescription = null, tint = HakuColors.Surface, modifier = Modifier.size(12.dp))
        }
      }
    }

    Column(
      modifier = Modifier
        .weight(1f)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onOpen)
        .padding(horizontal = 4.dp, vertical = 4.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = task.title,
        style = MaterialTheme.typography.bodyMedium.copy(
          textDecoration = if (task.isDone) TextDecoration.LineThrough else TextDecoration.None,
        ),
        color = if (task.isDone) HakuColors.Muted else HakuColors.Ink,
      )
      task.dueText?.let { due ->
        Text(
          text = "เลย $due",
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.Bold,
          color = HakuColors.RedInk,
        )
      }
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (task.quadrant == TaskQuadrant.IMPORTANT_URGENT) {
          ImportanceFlag("ด่วน", SemanticTone.RED)
          ImportanceFlag("สำคัญ", SemanticTone.BLUE)
        } else if (task.quadrant == TaskQuadrant.IMPORTANT) {
          ImportanceFlag("สำคัญ", SemanticTone.BLUE)
        }
        StatusChip("เลยกำหนด", SemanticTone.RED)
      }
    }
  }
}
