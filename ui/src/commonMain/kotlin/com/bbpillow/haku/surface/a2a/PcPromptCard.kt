package com.bbpillow.haku.surface.a2a

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.network.external.A2aApprovalKind
import com.bbpillow.haku.network.external.A2aApprovalSummaryRecord
import com.bbpillow.haku.network.external.A2aQuestionDetailRecord
import com.bbpillow.haku.network.external.A2aTaskRules
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone
import kotlinx.coroutines.delay

/** The PC's question in the chat, answered on the card. Same clock rules as [A2aQuestionSheet]. */
@Composable
fun PcQuestionCard(
  detail: A2aQuestionDetailRecord,
  nowMs: () -> Long,
  receivedAtMs: Long,
  responding: Boolean = false,
  stopping: Boolean = false,
  error: String? = null,
  onChoose: (index: Int) -> Unit,
  onSendText: (text: String) -> Unit,
  onStopTask: () -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      PromptHeading("คอมถามคุณ")
      A2aQuestionBody(detail, nowMs, receivedAtMs, false, responding, stopping, error, onChoose, onSendText, onStopTask)
    }
  }
}

/**
 * The PC asks to change a file. The card never approves and never shows the diff: [onOpen] leads to [A2aApprovalSheet],
 * which blocks screenshots and needs the biometric unlock.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PcApprovalCard(
  approval: A2aApprovalSummaryRecord,
  nowMs: () -> Long,
  receivedAtMs: Long,
  loading: Boolean = false,
  error: String? = null,
  onOpen: () -> Unit,
) {
  val lifetimeMs = (approval.expiresAtMs - approval.createdAtMs).coerceAtLeast(0L)
  var remainingMs by remember(approval.approvalId, receivedAtMs) {
    mutableLongStateOf((lifetimeMs - (nowMs() - receivedAtMs)).coerceIn(0L, lifetimeMs))
  }
  LaunchedEffect(approval.approvalId, receivedAtMs) {
    while (true) {
      val left = (lifetimeMs - (nowMs() - receivedAtMs)).coerceIn(0L, lifetimeMs)
      remainingMs = left
      if (left <= 0L) break
      delay(500L)
    }
  }
  val remainingSec = ((remainingMs + 999L) / 1000L).toInt()
  val isExpired = remainingMs <= 0L
  val isNewFile = approval.kind == A2aApprovalKind.FILE_WRITE || approval.isNewFile
  val safePath = remember(approval.relativePath) { A2aTaskRules.displaySafe(approval.relativePath) }

  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      PromptHeading(if (isNewFile) "คอมขอสร้างไฟล์" else "คอมขอแก้ไฟล์")
      Text(
        safePath,
        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        color = HakuColors.Ink,
      )
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusChip(text = "+${approval.linesAdded} / -${approval.linesRemoved}", tone = SemanticTone.GREY)
        if (isExpired) {
          StatusChip(text = "หมดเวลาแล้ว", tone = SemanticTone.RED)
        } else {
          StatusChip(
            text = "เหลือไม่เกิน $remainingSec วิ",
            tone = if (remainingSec <= 15) SemanticTone.ORANGE else SemanticTone.BLUE,
          )
        }
      }
      if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
      CapsuleButton(
        text = if (loading) "กำลังเปิด…" else "ดูและอนุญาต",
        onClick = onOpen,
        enabled = !loading && !isExpired,
        onClickLabel = "ดูการเปลี่ยนแปลงก่อนอนุญาต $safePath",
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

/** The live region sits on the heading, not the whole card: the countdown would be read out every second. */
@Composable
private fun PromptHeading(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = HakuColors.Ink,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
  )
}
