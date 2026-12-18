package com.bbpillow.haku.surface.a2a

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.bbpillow.haku.network.external.A2aApprovalDetailRecord
import com.bbpillow.haku.network.external.A2aApprovalKind
import com.bbpillow.haku.network.external.A2aTaskRules
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone
import kotlinx.coroutines.delay

/**
 * Full-diff biometric approval dialog/sheet for a PC workspace file edit/write request.
 * Shows the exact [A2aApprovalDetailRecord.relativePath], full diff without truncation,
 * countdown from receive time, and routes "อนุมัติ (ปลดล็อกยืนยัน)"
 * through the host's fail-closed [com.bbpillow.haku.platform.BiometricLock] gate.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun A2aApprovalSheet(
  detail: A2aApprovalDetailRecord,
  nowMs: () -> Long,
  receivedAtMs: Long,
  loading: Boolean = false,
  responding: Boolean = false,
  stopping: Boolean = false,
  error: String? = null,
  onApprove: () -> Unit,
  onDeny: () -> Unit,
  onStopTask: () -> Unit,
  onDismiss: () -> Unit,
  /** Runs inside the dialog window; the Android host uses it to set FLAG_SECURE on that window. */
) {
  // PC expiresAtMs is never compared with the phone clock: count the PC-side lifetime down from receive time
  val lifetimeMs = (detail.expiresAtMs - detail.createdAtMs).coerceAtLeast(0L)
  var remainingMs by remember(detail.approvalId, receivedAtMs) {
    mutableLongStateOf((lifetimeMs - (nowMs() - receivedAtMs)).coerceIn(0L, lifetimeMs))
  }
  LaunchedEffect(detail.approvalId, receivedAtMs) {
    while (true) {
      val left = (lifetimeMs - (nowMs() - receivedAtMs)).coerceIn(0L, lifetimeMs)
      remainingMs = left
      if (left <= 0L) break
      delay(500L)
    }
  }
  val remainingSec = ((remainingMs + 999L) / 1000L).toInt()
  val isExpired = remainingMs <= 0L

  val (kindLabel, kindTone) = when {
    detail.kind == A2aApprovalKind.FILE_WRITE || detail.isNewFile -> "สร้างไฟล์ใหม่" to SemanticTone.GREEN
    detail.kind == A2aApprovalKind.FILE_EDIT -> "แก้ไขไฟล์" to SemanticTone.ORANGE
    else -> "ไม่รองรับ" to SemanticTone.RED
  }
  val supported = detail.kind == A2aApprovalKind.FILE_WRITE || detail.kind == A2aApprovalKind.FILE_EDIT
  val safePath = remember(detail.relativePath) { A2aTaskRules.displaySafe(detail.relativePath) }
  val safeWorkspace = remember(detail.workspaceName) { detail.workspaceName?.let(A2aTaskRules::displaySafe) }

  val diffLines = remember(detail.approvalId, detail.diffText) {
    detail.diffText.split('\n')
  }

  Dialog(
    onDismissRequest = { if (!responding && !stopping) onDismiss() },
    // FLAG_SECURE on the dialog window: no screenshots / recents of the diff
    properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
  ) {
    Surface(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 24.dp),
      shape = HakuRadius.Card,
      color = HakuColors.Surface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          safeWorkspace?.takeIf { it.isNotBlank() }?.let { wsName ->
            Text(
              text = "โฟลเดอร์: $wsName",
              style = MaterialTheme.typography.labelMedium,
              color = HakuColors.Muted,
            )
          }
          Text(
            text = "ขออนุมัติการทำงานบนคอม",
            style = MaterialTheme.typography.titleMedium,
            color = HakuColors.Ink,
          )
        }

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
            .border(1.dp, HakuColors.Line, HakuRadius.Small)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
          Text(
            text = safePath,
            style = MaterialTheme.typography.bodyMedium.copy(
              fontFamily = FontFamily.Monospace,
              fontWeight = FontWeight.SemiBold,
            ),
            color = HakuColors.Ink,
          )
        }

        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          StatusChip(text = kindLabel, tone = kindTone)
          StatusChip(
            text = "+${detail.linesAdded} / -${detail.linesRemoved}",
            tone = SemanticTone.GREY,
          )
          if (detail.replaceAll) {
            StatusChip(text = "แทนที่ทั้งหมด", tone = SemanticTone.ORANGE)
          }
          if (isExpired) {
            StatusChip(text = "หมดเวลาแล้ว (ปฏิเสธอัตโนมัติ)", tone = SemanticTone.RED)
          } else {
            StatusChip(
              text = "เหลือ $remainingSec วิ",
              tone = if (remainingSec <= 15) SemanticTone.ORANGE else SemanticTone.BLUE,
            )
          }
        }

        if (error != null) {
          SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Red) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
          }
        }

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp, max = 300.dp)
            .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
            .border(1.dp, HakuColors.Line, HakuRadius.Small),
        ) {
          if (detail.diffText.isBlank()) {
            Text(
              text = "ไม่มีตัวอย่างการเปลี่ยนแปลง",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
              modifier = Modifier.padding(12.dp),
            )
          } else {
            LazyColumn(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            ) {
              items(diffLines) { line ->
                val (lineBg, lineColor) = when {
                  line.startsWith("+++") || line.startsWith("---") -> Color.Transparent to HakuColors.Muted
                  line.startsWith("@@") -> HakuColors.BlueSoft to HakuColors.BlueInk
                  line.startsWith("+") -> HakuColors.GreenSoft to HakuColors.GreenInk
                  line.startsWith("-") -> HakuColors.RedSoft to HakuColors.RedInk
                  else -> Color.Transparent to HakuColors.Ink
                }
                Text(
                  text = if (line.isEmpty()) " " else line,
                  style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                  color = lineColor,
                  modifier = Modifier
                    .fillMaxWidth()
                    .background(lineBg)
                    .padding(horizontal = 10.dp, vertical = 1.dp),
                )
              }
            }
          }
        }

        if (supported) {
          CapsuleButton(
            text = if (responding) "กำลังส่งคำตอบ…" else "อนุมัติ (ปลดล็อกยืนยัน)",
            enabled = !isExpired && !responding && !stopping && !loading,
            onClick = onApprove,
            modifier = Modifier.fillMaxWidth(),
          )
        } else {
          Text(
            text = "คำขอแบบนี้ยังไม่รองรับ อนุมัติไม่ได้",
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.RedInk,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CapsuleButton(
            text = "ปฏิเสธ",
            enabled = !responding && !stopping,
            outline = true,
            onClick = onDeny,
            modifier = Modifier.weight(1f),
          )
          CapsuleButton(
            text = if (stopping) "กำลังหยุด…" else "หยุดงานทั้งหมด",
            enabled = !responding && !stopping,
            outline = true,
            onClick = onStopTask,
            modifier = Modifier.weight(1f),
          )
        }
      }
    }
  }
}
