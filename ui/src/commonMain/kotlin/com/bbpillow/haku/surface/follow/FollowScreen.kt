package com.bbpillow.haku.surface.follow

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.AccentRow
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.ConfirmDialog
import com.bbpillow.haku.surface.components.DecisionsSection
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.ScreenTitle
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.home.HomeDecisionRow
import com.bbpillow.haku.surface.intent.IntentItem
import com.bbpillow.haku.surface.tasks.FlatTaskRow
import com.bbpillow.haku.surface.tasks.FollowBoardUiState
import com.bbpillow.haku.surface.tasks.FollowProposalUi
import com.bbpillow.haku.surface.tasks.FollowTaskCardUi
import com.bbpillow.haku.surface.tasks.TaskCheckbox
import com.bbpillow.haku.surface.tasks.TaskDueText
import com.bbpillow.haku.surface.tasks.TaskFlagsFlow
import com.bbpillow.haku.surface.tasks.TaskStatusBadge
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskStatus

/** Follow tab: delegated task follow-up board (`NFollowBoard`), pending decisions, overdue tasks, and standing intentions. State-hoisted. */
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
  followBoard: FollowBoardUiState = FollowBoardUiState(null, emptyList(), emptyList(), emptyList(), emptyList(), 0, emptyList()),
  onMarkTaskReplied: (String) -> Unit = {},
  onFollowUpAgain: (FollowTaskCardUi) -> Unit = {},
  onAcceptTaskProposal: (String) -> Unit = {},
  onDismissTaskProposal: (String) -> Unit = {},
) {
  var cancelling by remember { mutableStateOf<IntentItem?>(null) }
  var doneExpanded by remember { mutableStateOf(false) }

  val boardOverdueIds = remember(followBoard.overdue) { followBoard.overdue.mapTo(HashSet()) { it.id } }
  val remainingOverdue = remember(overdueTasks, boardOverdueIds) {
    overdueTasks.filter { it.id !in boardOverdueIds }
  }
  val totalOverdueCount = followBoard.overdue.size + remainingOverdue.size

  val isEverythingEmpty = followBoard.reminderBanner == null &&
    followBoard.proposals.isEmpty() &&
    followBoard.waiting.isEmpty() &&
    followBoard.accepted.isEmpty() &&
    totalOverdueCount == 0 &&
    followBoard.doneCount == 0 &&
    decisions.isEmpty() &&
    decisionMessage == null &&
    intentions.isEmpty()

  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = contentPadding,
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      ScreenTitle("ตามงาน", eyebrow = "งานที่คุณสั่งคนอื่น · Haku อ่านคำตอบจากแจ้งเตือน")
    }

    if (isEverythingEmpty) {
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          Text(
            text = "ยังไม่มีงานที่มอบหมาย เรื่องที่รอคุณตัดสิน งานเลยกำหนด หรือเรื่องที่ Haku ตามให้",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
          )
        }
      }
    }

    followBoard.reminderBanner?.let { banner ->
      item {
        HakuCallout(Modifier.fillMaxWidth(), label = "Haku") {
          Text(banner, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        }
      }
    }

    if (followBoard.proposals.isNotEmpty()) {
      items(followBoard.proposals, key = { "proposal_${it.id}" }) { proposal ->
        TaskProposalCard(
          proposal = proposal,
          onAccept = { onAcceptTaskProposal(proposal.id) },
          onDismiss = { onDismissTaskProposal(proposal.id) },
        )
      }
    }

    if (followBoard.waiting.isNotEmpty()) {
      item {
        BoardSectionHeader(
          label = "รอตอบ",
          tone = SemanticTone.ORANGE,
          count = followBoard.waiting.size,
        )
      }
      items(followBoard.waiting, key = { "wait_${it.id}" }) { card ->
        FollowDelegatedCard(
          card = card,
          leftBar = HakuColors.Orange,
          showMarkReplied = true,
          showFollowUp = true,
          onOpen = { onOpenTask(card.id) },
          onMarkReplied = { onMarkTaskReplied(card.id) },
          onFollowUpAgain = { onFollowUpAgain(card) },
          onToggleDone = { onToggleTaskDone(card.id) },
        )
      }
    }

    if (followBoard.accepted.isNotEmpty()) {
      item {
        BoardSectionHeader(
          label = "รับแล้ว",
          tone = SemanticTone.GREEN,
          count = followBoard.accepted.size,
        )
      }
      items(followBoard.accepted, key = { "acc_${it.id}" }) { card ->
        FollowDelegatedCard(
          card = card,
          leftBar = HakuColors.Green,
          showMarkReplied = false,
          showFollowUp = false,
          onOpen = { onOpenTask(card.id) },
          onMarkReplied = {},
          onFollowUpAgain = {},
          onToggleDone = { onToggleTaskDone(card.id) },
        )
      }
    }

    if (totalOverdueCount > 0) {
      item {
        BoardSectionHeader(
          label = "เลยกำหนด",
          tone = SemanticTone.RED,
          count = totalOverdueCount,
        )
      }
      items(followBoard.overdue, key = { "ov_${it.id}" }) { card ->
        val isDelegated = card.assigneeName != "ฉัน"
        val isWaiting = card.statusLine.startsWith("รอตอบ")
        FollowDelegatedCard(
          card = card,
          leftBar = HakuColors.Red,
          showMarkReplied = isDelegated && isWaiting,
          showFollowUp = isDelegated,
          forceRedDue = true,
          onOpen = { onOpenTask(card.id) },
          onMarkReplied = { onMarkTaskReplied(card.id) },
          onFollowUpAgain = { onFollowUpAgain(card) },
          onToggleDone = { onToggleTaskDone(card.id) },
        )
      }
      if (remainingOverdue.isNotEmpty()) {
        item {
          SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
            remainingOverdue.forEachIndexed { index, task ->
              OverdueTaskRow(
                task = task,
                divider = index < remainingOverdue.lastIndex,
                onToggleDone = { onToggleTaskDone(task.id) },
                onOpen = { onOpenTask(task.id) },
              )
            }
          }
        }
      }
    }

    if (followBoard.doneCount > 0) {
      item {
        SurfaceCard(
          modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clip(HakuRadius.Card)
            .clickable(role = Role.Button) { doneExpanded = !doneExpanded },
        ) {
          Text(
            text = "${if (doneExpanded) "▾" else "▸"} เสร็จ ${followBoard.doneCount} งาน",
            style = MaterialTheme.typography.titleSmall,
            color = HakuColors.Muted,
          )
        }
      }
      if (doneExpanded && followBoard.doneTasks.isNotEmpty()) {
        item {
          SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
            followBoard.doneTasks.forEachIndexed { index, task ->
              DoneBoardRow(
                task = task,
                divider = index < followBoard.doneTasks.lastIndex,
                onToggleDone = { onToggleTaskDone(task.id) },
                onOpen = { onOpenTask(task.id) },
              )
            }
          }
        }
      }
    }

    if (decisions.isNotEmpty() || decisionMessage != null) {
      item {
        DecisionsSection(
          decisions = decisions,
          decisionMessage = decisionMessage,
          onConfirm = onConfirmDecision,
          onDismiss = onDismissDecision,
        )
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

@Composable
private fun BoardSectionHeader(label: String, tone: SemanticTone, count: Int) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    StatusChip(text = label, tone = tone)
    Text(
      text = "$count",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskProposalCard(
  proposal: FollowProposalUi,
  onAccept: () -> Unit,
  onDismiss: () -> Unit,
) {
  HakuCallout(Modifier.fillMaxWidth(), label = "Haku เสนอ", dashed = true) {
    Text(
      text = "เพิ่มเป็นงาน?",
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.Bold,
      color = HakuColors.Ink,
    )
    Text(
      text = "#${proposal.tag} ${proposal.title} · ${proposal.subtitle}",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
    FlowRow(
      modifier = Modifier.padding(top = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      CapsuleButton("เพิ่มเป็นงาน", onAccept)
      CapsuleButton("ไม่ใช่", onDismiss, outline = true)
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FollowDelegatedCard(
  card: FollowTaskCardUi,
  leftBar: androidx.compose.ui.graphics.Color,
  showMarkReplied: Boolean,
  showFollowUp: Boolean,
  forceRedDue: Boolean = false,
  onOpen: () -> Unit,
  onMarkReplied: () -> Unit,
  onFollowUpAgain: () -> Unit,
  onToggleDone: () -> Unit,
) {
  SurfaceCard(
    modifier = Modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .clickable(role = Role.Button, onClick = onOpen),
    leftBar = leftBar,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = card.title,
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
          modifier = Modifier.weight(1f),
        )
        card.channel?.let { ch ->
          StatusChip(ch, SemanticTone.GREY)
        }
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          modifier = Modifier.align(Alignment.CenterVertically),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(
            modifier = Modifier
              .size(22.dp)
              .clip(CircleShape)
              .background(HakuColors.GreySoft, CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Text(card.assigneeInitial, style = HakuText.micro, color = HakuColors.GreyInk)
          }
          Text(card.assigneeName, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
        }

        if (card.dueText != null) {
          val dueLabel = if (forceRedDue || card.isOverdue) "เลย ${card.dueText}" else card.dueText!!
          val dueTone = if (forceRedDue || card.isOverdue) SemanticTone.RED else SemanticTone.GREY
          StatusChip(dueLabel, dueTone)
        } else if (forceRedDue) {
          StatusChip("เลยกำหนด", SemanticTone.RED)
        }
      }

      val detailText = card.replyQuote?.let { "“$it”" } ?: card.statusLine
      Text(
        text = detailText,
        style = MaterialTheme.typography.bodySmall,
        color = if (card.replyQuote != null) HakuColors.Body else HakuColors.Muted,
      )

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (showMarkReplied) {
          CapsuleButton("ตอบแล้ว", onMarkReplied)
        }
        if (showFollowUp) {
          CapsuleButton("ตามอีกครั้ง", onFollowUpAgain, outline = true)
        }
        CapsuleButton("เสร็จ", onToggleDone, outline = true)
      }
    }
  }
}

@Composable
private fun DoneBoardRow(
  task: FlatTaskRow,
  divider: Boolean,
  onToggleDone: () -> Unit,
  onOpen: () -> Unit,
) {
  val desc = "ยกเลิกเสร็จ ${task.title}"
  AccentRow(leftBar = null, divider = divider) {
    TaskCheckbox(
      checked = task.isDone,
      description = desc,
      onToggle = onToggleDone,
    )
    Row(
      modifier = Modifier
        .weight(1f)
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onOpen)
        .padding(horizontal = 4.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = task.title,
          style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
          color = HakuColors.Muted,
        )
        if (task.assigneeText != "ฉัน") {
          Text(task.assigneeText, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }
      TaskStatusBadge(TaskStatus.DONE, isOverdue = false)
    }
  }
}

@Composable
private fun OverdueTaskRow(
  task: FlatTaskRow,
  divider: Boolean,
  onToggleDone: () -> Unit,
  onOpen: () -> Unit,
) {
  val desc = if (task.isDone) "ยกเลิกเสร็จ ${task.title}" else "ทำเสร็จ ${task.title}"
  AccentRow(leftBar = HakuColors.Red, divider = divider) {
    TaskCheckbox(
      checked = task.isDone,
      description = desc,
      onToggle = onToggleDone,
    )

    Column(
      modifier = Modifier
        .weight(1f)
        .defaultMinSize(minHeight = 44.dp)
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
      TaskDueText(
        dueText = task.dueText,
        isOverdue = true,
        quadrant = task.quadrant,
        isDone = task.isDone,
      )
      TaskFlagsFlow(
        quadrant = task.quadrant,
        isDone = task.isDone,
        isOverdue = true,
        showOverdueChip = true,
      )
    }
  }
}
