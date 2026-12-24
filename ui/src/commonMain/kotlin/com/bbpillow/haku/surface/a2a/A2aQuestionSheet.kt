package com.bbpillow.haku.surface.a2a

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bbpillow.haku.network.external.A2aQuestionDetailRecord
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone
import kotlinx.coroutines.delay

/**
 * "Claude ถาม": a question Claude on the PC asked mid-task. Answering needs no unlock (an answer is not a permission).
 * The countdown runs from (expiresAtMs - createdAtMs) starting at [receivedAtMs] on the [nowMs] monotonic clock,
 * never against the phone's wall clock. Text and options are already display-safe (core).
 */
@Composable
fun A2aQuestionSheet(
  detail: A2aQuestionDetailRecord,
  nowMs: () -> Long,
  receivedAtMs: Long,
  loading: Boolean = false,
  responding: Boolean = false,
  stopping: Boolean = false,
  error: String? = null,
  onChoose: (index: Int) -> Unit,
  onSendText: (text: String) -> Unit,
  onStopTask: () -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(
    onDismissRequest = { if (!responding && !stopping) onDismiss() },
    properties = DialogProperties(usePlatformDefaultWidth = false),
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
          .verticalScroll(rememberScrollState())
          .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text("Claude ถาม", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink)
        A2aQuestionBody(detail, nowMs, receivedAtMs, loading, responding, stopping, error, onChoose, onSendText, onStopTask)
      }
    }
  }
}

/** Countdown, question, answer controls and stop button, shared by the sheet and [PcQuestionCard]. Emits into the caller's column. */
@Composable
internal fun A2aQuestionBody(
  detail: A2aQuestionDetailRecord,
  nowMs: () -> Long,
  receivedAtMs: Long,
  loading: Boolean,
  responding: Boolean,
  stopping: Boolean,
  error: String?,
  onChoose: (index: Int) -> Unit,
  onSendText: (text: String) -> Unit,
  onStopTask: () -> Unit,
) {
  val lifetimeMs = (detail.expiresAtMs - detail.createdAtMs).coerceAtLeast(0L)
  var remainingMs by remember(detail.questionId, receivedAtMs) {
    mutableLongStateOf((lifetimeMs - (nowMs() - receivedAtMs)).coerceIn(0L, lifetimeMs))
  }
  LaunchedEffect(detail.questionId, receivedAtMs) {
    while (true) {
      val left = (lifetimeMs - (nowMs() - receivedAtMs)).coerceIn(0L, lifetimeMs)
      remainingMs = left
      if (left <= 0L) break
      delay(500L)
    }
  }
  val remainingSec = ((remainingMs + 999L) / 1000L).toInt()
  val isExpired = remainingMs <= 0L
  val canAnswer = !isExpired && !responding && !stopping && !loading

  // saveable: the chat card is a lazy list item and must keep the typed answer when scrolled away
  var draft by rememberSaveable(detail.questionId) { mutableStateOf("") }
  val trimmed = draft.trim()

  if (isExpired) {
    StatusChip(text = "หมดเวลาแล้ว", tone = SemanticTone.RED)
  } else {
    StatusChip(
      text = "เหลือ $remainingSec วิ",
      tone = if (remainingSec <= 30) SemanticTone.ORANGE else SemanticTone.BLUE,
    )
  }

  Text(detail.text, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)

  if (error != null) {
    SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Red) {
      Text(error, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
    }
  }

  detail.options.forEachIndexed { index, option ->
    CapsuleButton(
      text = option,
      enabled = canAnswer,
      onClick = { onChoose(index) },
      modifier = Modifier.fillMaxWidth(),
    )
  }

  if (detail.allowFreeText) {
    OutlinedTextField(
      value = draft,
      onValueChange = { draft = it.take(A2aTaskLimits.MAX_QUESTION_TEXT_CHARS) },
      enabled = canAnswer,
      label = { Text("พิมพ์คำตอบ") },
      // the button can sit under the keyboard, so Enter sends too
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
      keyboardActions = KeyboardActions(onSend = { if (canAnswer && trimmed.isNotEmpty()) onSendText(trimmed) }),
      modifier = Modifier.fillMaxWidth(),
    )
    CapsuleButton(
      text = if (responding) "กำลังส่ง…" else "ส่งคำตอบ",
      enabled = canAnswer && trimmed.isNotEmpty(),
      onClick = { onSendText(trimmed) },
      modifier = Modifier.fillMaxWidth(),
    )
  }

  CapsuleButton(
    text = if (stopping) "กำลังหยุด…" else "หยุดงาน",
    enabled = !responding && !stopping,
    outline = true,
    onClick = onStopTask,
    modifier = Modifier.fillMaxWidth(),
  )
}
