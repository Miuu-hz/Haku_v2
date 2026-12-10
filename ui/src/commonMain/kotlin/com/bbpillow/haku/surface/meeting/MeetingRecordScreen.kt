package com.bbpillow.haku.surface.meeting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * On-device meeting recording and transcription screen ("อัดประชุม").
 * State-hoisted; all audio recording and Gemma transcription run in the foreground service.
 */
@Composable
fun MeetingRecordScreen(
  state: MeetingRecorderUiState,
  onStart: () -> Unit,
  onStop: () -> Unit,
  onCancelRecording: () -> Unit,
  onRetry: () -> Unit,
  onDiscardPending: () -> Unit,
  onOpenPage: (String) -> Unit,
  onRecordAgain: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var confirmCancelOpen by rememberSaveable { mutableStateOf(false) }
  var confirmDiscardOpen by rememberSaveable { mutableStateOf(false) }

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    BackTitle("อัดประชุม", onBack = onBack)

    when (state.phase) {
      MeetingPhase.IDLE -> {
        if (state.hasPendingRecording) {
          PendingOrFailedContent(
            message = state.errorMessage?.takeIf { it.isNotBlank() } ?: "มีไฟล์เสียงที่ยังไม่ได้ถอดความ",
            canRetry = true,
            hasPending = true,
            onRetry = onRetry,
            onRequestDiscard = { confirmDiscardOpen = true },
            onStartNew = onStart,
          )
        } else {
          IdleReadyContent(onStart = onStart)
        }
      }

      MeetingPhase.FAILED -> {
        PendingOrFailedContent(
          message = state.errorMessage?.takeIf { it.isNotBlank() } ?: "ถอดความไม่สำเร็จ",
          canRetry = state.canRetry || state.hasPendingRecording,
          hasPending = state.hasPendingRecording,
          onRetry = onRetry,
          onRequestDiscard = { confirmDiscardOpen = true },
          onStartNew = onStart,
        )
      }

      MeetingPhase.RECORDING -> {
        RecordingContent(
          elapsedSec = state.elapsedSec,
          onStop = onStop,
          onRequestCancel = { confirmCancelOpen = true },
        )
      }

      MeetingPhase.LOADING_MODEL,
      MeetingPhase.TRANSCRIBING,
      MeetingPhase.SUMMARIZING,
      MeetingPhase.SAVING,
      -> {
        ProcessingContent(state = state)
      }

      MeetingPhase.DONE -> {
        DoneContent(
          state = state,
          onOpenPage = onOpenPage,
          onRecordAgain = onRecordAgain,
        )
      }
    }
  }

  if (confirmCancelOpen) {
    ConfirmMeetingDialog(
      title = "ยกเลิกการอัดประชุม?",
      body = "ยกเลิกการอัดและลบไฟล์เสียงนี้?",
      confirmText = "ยกเลิกการอัด",
      dismissText = "อัดต่อ",
      onConfirm = {
        confirmCancelOpen = false
        onCancelRecording()
      },
      onDismiss = { confirmCancelOpen = false },
    )
  }

  if (confirmDiscardOpen) {
    ConfirmMeetingDialog(
      title = "ลบไฟล์เสียงที่ค้างอยู่?",
      body = "ไฟล์เสียงนี้จะถูกลบถาวรและไม่สามารถกู้คืนได้",
      confirmText = "ลบไฟล์เสียง",
      dismissText = "ยกเลิก",
      onConfirm = {
        confirmDiscardOpen = false
        onDiscardPending()
      },
      onDismiss = { confirmDiscardOpen = false },
    )
  }
}

@Composable
private fun IdleReadyContent(onStart: () -> Unit) {
  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    padding = PaddingValues(16.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = HakuIcons.Lock,
          contentDescription = null,
          tint = HakuColors.Body,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "ความเป็นส่วนตัว",
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
        )
      }
      Text(
        text = "อัดเสียงและถอดความในเครื่องทั้งหมด ไฟล์เสียงไม่ถูกส่งออกและจะถูกลบทันทีหลังบันทึกหน้าสำเร็จ",
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Body,
      )
    }
  }

  CapsuleButton(
    text = "เริ่มอัดประชุม",
    onClick = onStart,
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun PendingOrFailedContent(
  message: String,
  canRetry: Boolean,
  hasPending: Boolean,
  onRetry: () -> Unit,
  onRequestDiscard: () -> Unit,
  onStartNew: () -> Unit,
) {
  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    padding = PaddingValues(16.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      StatusChip(
        text = if (hasPending) "มีไฟล์เสียงค้างอยู่" else "ไม่สำเร็จ",
        tone = SemanticTone.ORANGE,
        icon = HakuIcons.Mic,
      )
      Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Ink,
      )
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (canRetry) {
      CapsuleButton(
        text = "ลองถอดความอีกครั้ง",
        onClick = onRetry,
        modifier = Modifier.fillMaxWidth(),
      )
    } else {
      CapsuleButton(
        text = "เริ่มอัดประชุม",
        onClick = onStartNew,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (hasPending) {
      CapsuleButton(
        text = "ลบไฟล์เสียง",
        onClick = onRequestDiscard,
        outline = true,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun RecordingContent(
  elapsedSec: Long,
  onStop: () -> Unit,
  onRequestCancel: () -> Unit,
) {
  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    padding = PaddingValues(20.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(
          modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(HakuColors.Red),
        )
        Text(
          text = "กำลังอัดประชุม",
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
        )
      }

      Text(
        text = formatMeetingDuration(elapsedSec),
        style = MaterialTheme.typography.displayLarge,
        color = HakuColors.Ink,
      )

      Text(
        text = "ปิดหน้าจอหรือออกจากหน้านี้ได้ การอัดจะทำงานต่อ",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    CapsuleButton(
      text = "หยุดและถอดความ",
      onClick = onStop,
      modifier = Modifier.fillMaxWidth(),
    )
    CapsuleButton(
      text = "ยกเลิก",
      onClick = onRequestCancel,
      outline = true,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun ProcessingContent(state: MeetingRecorderUiState) {
  val phaseLabel = when (state.phase) {
    MeetingPhase.LOADING_MODEL -> "กำลังเตรียมโมเดล AI ในเครื่อง…"
    MeetingPhase.TRANSCRIBING -> if (state.totalClips > 0) {
      "กำลังถอดความ ${state.doneClips}/${state.totalClips} ช่วง…"
    } else {
      "กำลังถอดความ…"
    }
    MeetingPhase.SUMMARIZING -> "กำลังสรุปใจความสำคัญ…"
    MeetingPhase.SAVING -> "กำลังบันทึกหน้าประชุม…"
    else -> ""
  }

  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    padding = PaddingValues(20.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        text = phaseLabel,
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
      )

      if (state.phase == MeetingPhase.TRANSCRIBING && state.totalClips > 0) {
        val progress = (state.doneClips.toFloat() / state.totalClips).coerceIn(0f, 1f)
        LinearProgressIndicator(
          progress = { progress },
          modifier = Modifier.fillMaxWidth().height(6.dp).clip(HakuRadius.Pill),
          color = HakuColors.Ink,
          trackColor = HakuColors.Track,
        )
      } else {
        LinearProgressIndicator(
          modifier = Modifier.fillMaxWidth().height(6.dp).clip(HakuRadius.Pill),
          color = HakuColors.Ink,
          trackColor = HakuColors.Track,
        )
      }

      Spacer(Modifier.height(2.dp))
      Text(
        text = "ออกจากหน้านี้ได้ Haku จะทำงานต่อและแจ้งเตือนเมื่อเสร็จ",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
}

@Composable
private fun DoneContent(
  state: MeetingRecorderUiState,
  onOpenPage: (String) -> Unit,
  onRecordAgain: () -> Unit,
) {
  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    padding = PaddingValues(20.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      StatusChip(
        text = "บันทึกหน้าประชุมแล้ว",
        tone = SemanticTone.GREEN,
        icon = HakuIcons.Check,
      )
      state.savedTitle?.takeIf { it.isNotBlank() }?.let { title ->
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
        )
      }
      if (state.failedClips > 0) {
        Text(
          text = "มี ${state.failedClips} ช่วงที่ถอดความไม่สำเร็จ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.OrangeInk,
        )
      }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    CapsuleButton(
      text = "เปิดหน้าประชุม",
      onClick = { state.savedPageId?.let(onOpenPage) },
      enabled = state.savedPageId != null,
      modifier = Modifier.fillMaxWidth(),
    )
    CapsuleButton(
      text = "อัดประชุมใหม่",
      onClick = onRecordAgain,
      outline = true,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun ConfirmMeetingDialog(
  title: String,
  body: String,
  confirmText: String,
  dismissText: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
    text = { Text(body, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body) },
    confirmButton = {
      CapsuleButton(text = confirmText, onClick = onConfirm)
    },
    dismissButton = {
      CapsuleButton(text = dismissText, onClick = onDismiss, outline = true)
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}
