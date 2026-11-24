package com.bbpillow.haku.surface.chat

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
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * Proposed appointment card shown when user mentions an appointment in chat.
 * Tapping "เพิ่มลงปฏิทิน" adds it to the device calendar; nothing is written before that (PDPA).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppointmentCard(
  proposal: AppointmentProposal,
  onAdd: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isProposed = proposal.status == AppointmentStatus.PENDING ||
    proposal.status == AppointmentStatus.SAVING ||
    proposal.status == AppointmentStatus.NEEDS_PERMISSION
  val calloutModifier = modifier.fillMaxWidth().animateContentSize()
  val cardModifier = modifier.widthIn(max = 340.dp).fillMaxWidth().animateContentSize()

  val body: @Composable () -> Unit = {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        imageVector = HakuIcons.Calendar,
        contentDescription = "นัดหมาย",
        tint = HakuColors.Body,
        modifier = Modifier.padding(top = 2.dp).size(20.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = proposal.title,
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = "${proposal.dayLabel}  ·  ${proposal.timeLabel}",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        proposal.conflict?.let { conflict ->
          Spacer(Modifier.height(8.dp))
          StatusChip(conflict, SemanticTone.ORANGE)
        }
      }
    }

    AnimatedContent(
      targetState = proposal.status,
      label = "AppointmentStatus",
      modifier = Modifier.fillMaxWidth(),
    ) { status ->
      when (status) {
        AppointmentStatus.PENDING -> {
          FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            CapsuleButton(text = "เพิ่มลงปฏิทิน", onClick = onAdd)
            CapsuleButton(text = "ไม่ใช่", onClick = onDismiss, outline = true)
          }
        }
        AppointmentStatus.SAVING -> {
          FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            StatusChip("กำลังบันทึก", SemanticTone.GREEN)
            CapsuleButton(text = "ไม่ใช่", onClick = {}, outline = true, enabled = false)
          }
        }
        AppointmentStatus.ADDED -> {
          FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            StatusChip(
              text = "เพิ่มแล้ว",
              tone = SemanticTone.GREY,
              showCheck = true,
              modifier = Modifier.semantics { contentDescription = "สำเร็จ" },
            )
            Text(
              text = "เพิ่มลงปฏิทินแล้ว · เตือนก่อน 15 นาที",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Ink,
            )
          }
        }
        AppointmentStatus.DISMISSED -> {
          BoxStatus(Modifier.padding(top = 10.dp)) {
            StatusChip("ไม่ได้เพิ่ม", SemanticTone.GREY)
          }
        }
        AppointmentStatus.NEEDS_PERMISSION -> {
          Column(
            modifier = Modifier.padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = "ต้องอนุญาตให้ Haku เขียนปฏิทินก่อน",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
            )
            CapsuleButton(text = "อนุญาต", onClick = onAdd)
          }
        }
        AppointmentStatus.FAILED -> {
          FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            StatusChip("เพิ่มไม่สำเร็จ", SemanticTone.ORANGE)
            CapsuleButton(text = "ลองอีกครั้ง", onClick = onAdd, outline = true)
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

@Composable
private fun BoxStatus(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) { content() }
}
