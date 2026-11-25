package com.bbpillow.haku.surface.action

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.action.ActionProposalRecord
import com.bbpillow.haku.action.ActionStatus
import com.bbpillow.haku.action.CalendarAddArgs
import com.bbpillow.haku.action.PermissionLevel
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * Generalized P4.1 action proposal card for [PermissionLevel.CONFIRM] and [PermissionLevel.BIOMETRIC] actions.
 * Nothing runs until the user taps confirm ([onConfirm]). State-hoisted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActionCard(
  proposal: ActionProposalRecord,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isCalendar = proposal.request.action == CalendarAddArgs.ACTION
  val confirmLabel = when {
    isCalendar -> "เพิ่มลงปฏิทิน"
    proposal.level == PermissionLevel.BIOMETRIC -> "ยืนยันด้วยลายนิ้วมือ"
    else -> "ยืนยัน"
  }
  val isProposed = proposal.status == ActionStatus.PENDING ||
    proposal.status == ActionStatus.RUNNING ||
    proposal.status == ActionStatus.NEEDS_PERMISSION
  val calloutModifier = modifier.fillMaxWidth().animateContentSize()
  val cardModifier = modifier.widthIn(max = 340.dp).fillMaxWidth().animateContentSize()

  val body: @Composable () -> Unit = {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        imageVector = if (isCalendar) HakuIcons.Calendar else HakuIcons.Spark,
        contentDescription = "คำสั่งที่รอยืนยัน",
        tint = HakuColors.Body,
        modifier = Modifier.padding(top = 2.dp).size(20.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = proposal.request.title,
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
        )
        if (proposal.request.detail.isNotBlank()) {
          Spacer(Modifier.height(4.dp))
          Text(
            text = proposal.request.detail,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
        }
        proposal.request.warning?.let { warning ->
          Spacer(Modifier.height(8.dp))
          StatusChip(warning, SemanticTone.ORANGE)
        }
      }
    }

    AnimatedContent(
      targetState = proposal.status,
      label = "ActionStatus",
      modifier = Modifier.fillMaxWidth(),
    ) { status ->
      when (status) {
        ActionStatus.PENDING -> {
          FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            CapsuleButton(text = confirmLabel, onClick = onConfirm)
            CapsuleButton(text = "ไม่ใช่", onClick = onDismiss, outline = true)
          }
        }
        ActionStatus.RUNNING -> {
          FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            StatusChip("กำลังทำ", SemanticTone.GREEN)
            CapsuleButton(text = "ไม่ใช่", onClick = {}, outline = true, enabled = false)
          }
        }
        ActionStatus.DONE -> {
          FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            StatusChip(
              text = "สำเร็จ",
              tone = SemanticTone.GREY,
              showCheck = true,
              modifier = Modifier.semantics { contentDescription = "สำเร็จ" },
            )
            Text(
              text = proposal.message ?: if (isCalendar) "เพิ่มลงปฏิทินแล้ว · เตือนก่อน 15 นาที" else "ทำเสร็จแล้ว",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Ink,
              maxLines = 4,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        ActionStatus.DISMISSED -> {
          Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusChip(proposal.message ?: "ไม่ได้ทำ", SemanticTone.GREY)
          }
        }
        ActionStatus.NEEDS_PERMISSION -> {
          Column(
            modifier = Modifier.padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = proposal.message ?: if (isCalendar) "ต้องอนุญาตให้ Haku เขียนปฏิทินก่อน" else "ต้องให้สิทธิ์ก่อนจึงทำได้",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
            )
            CapsuleButton(text = "อนุญาต", onClick = onConfirm)
          }
        }
        ActionStatus.FAILED -> {
          FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            StatusChip(proposal.message ?: if (isCalendar) "เพิ่มไม่สำเร็จ" else "ทำไม่สำเร็จ", SemanticTone.ORANGE)
            CapsuleButton(text = "ลองอีกครั้ง", onClick = onConfirm, outline = true)
          }
        }
        ActionStatus.BLOCKED -> {
          Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusChip(proposal.message ?: "ระงับคำสั่งนี้ไว้", SemanticTone.ORANGE)
          }
        }
      }
    }
  }

  if (isProposed) {
    HakuCallout(modifier = calloutModifier, label = "Haku เสนอ", dashed = true) { body() }
  } else {
    SurfaceCard(modifier = cardModifier) { body() }
  }
}
