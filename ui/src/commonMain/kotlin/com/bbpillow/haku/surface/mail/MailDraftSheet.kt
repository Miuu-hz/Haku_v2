package com.bbpillow.haku.surface.mail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.mail.ImportantMailRecord
import com.bbpillow.haku.mail.MailDraftKind
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/** Generation state for [MailDraftSheet]. */
sealed interface MailDraftState {
  data object Loading : MailDraftState
  data class Ready(val text: String) : MailDraftState
  data class NoModel(val message: String) : MailDraftState
  data class Error(val message: String) : MailDraftState
}

/**
 * Bottom sheet for on-device reply drafting ([MailDraftKind.REPLY]) or next-step help ([MailDraftKind.WORK]).
 * Never sends mail; closing the sheet cancels any active model generation in the host.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MailDraftSheet(
  mail: ImportantMailRecord,
  kind: MailDraftKind,
  state: MailDraftState,
  addedAsTask: Boolean,
  onRegenerate: () -> Unit,
  onOpenMail: () -> Unit,
  onAddTask: () -> Unit,
  onDismiss: () -> Unit,
) {
  val clipboard = LocalClipboardManager.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var copied by remember(state) { mutableStateOf(false) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = HakuColors.Surface,
    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .imePadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = if (kind == MailDraftKind.REPLY) "ร่างคำตอบ" else "ให้ Haku ช่วยเริ่ม",
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
          modifier = Modifier.weight(1f).semantics { heading() },
        )
        Box(
          modifier = Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button, onClick = onDismiss)
            .padding(horizontal = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text("ปิด", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
        }
      }

      Text(
        text = "${mail.sender} · ${mail.subject}",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )

      when (state) {
        MailDraftState.Loading -> {
          HakuCallout(modifier = Modifier.fillMaxWidth()) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.padding(vertical = 4.dp),
            ) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = HakuColors.VioletInk,
              )
              Text(
                text = "Haku กำลังร่างให้…",
                style = MaterialTheme.typography.bodyMedium,
                color = HakuColors.Ink,
              )
            }
          }
        }
        is MailDraftState.NoModel -> {
          Text(
            text = state.message,
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Body,
          )
          CapsuleButton(
            text = "เปิดเมล",
            onClick = onOpenMail,
            outline = true,
            modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
          )
        }
        is MailDraftState.Error -> {
          Text(
            text = state.message,
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.OrangeInk,
          )
          CapsuleButton(
            text = "ร่างใหม่",
            onClick = onRegenerate,
            modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
          )
        }
        is MailDraftState.Ready -> {
          var text by remember(state) { mutableStateOf(state.text) }
          OutlinedTextField(
            value = text,
            onValueChange = {
              text = it
              copied = false
            },
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            maxLines = 10,
            textStyle = MaterialTheme.typography.bodyLarge,
            colors = OutlinedTextFieldDefaults.colors(
              focusedBorderColor = HakuColors.Ink,
              unfocusedBorderColor = HakuColors.LineStrong,
              focusedLabelColor = HakuColors.Ink,
            ),
          )
          if (copied) {
            Text(
              text = "คัดลอกแล้ว",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
            )
          }
          val buttonMod = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            CapsuleButton(
              text = "คัดลอกแล้วเปิดเมล",
              onClick = {
                clipboard.setText(AnnotatedString(text))
                copied = true
                onOpenMail()
              },
              modifier = buttonMod,
            )
            CapsuleButton(
              text = "คัดลอก",
              onClick = {
                clipboard.setText(AnnotatedString(text))
                copied = true
              },
              outline = true,
              modifier = buttonMod,
            )
            CapsuleButton(
              text = "ร่างใหม่",
              onClick = onRegenerate,
              outline = true,
              modifier = buttonMod,
            )
            if (kind == MailDraftKind.WORK) {
              CapsuleButton(
                text = if (addedAsTask) "เพิ่มแล้ว" else "เพิ่มเป็นงาน",
                onClick = onAddTask,
                outline = true,
                enabled = !addedAsTask,
                modifier = buttonMod,
              )
            }
          }
        }
      }

      Text(
        text = "Haku ไม่ส่งเมลให้เอง ตรวจก่อนใช้ทุกครั้ง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(bottom = 8.dp),
      )
    }
  }
}
