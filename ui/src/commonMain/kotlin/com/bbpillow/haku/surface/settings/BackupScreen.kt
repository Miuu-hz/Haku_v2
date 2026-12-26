package com.bbpillow.haku.surface.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.ConfirmDialog
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private const val RECOVERY_WARNING_THAI = "จดไว้ ถ้าลืมรหัสและเครื่องหาย กู้คืนไม่ได้"

data class BackupScreenState(
  val hasRecoveryCode: Boolean = false,
  val busyMessage: String? = null, // non-null disables actions & shows progress
  val notice: String? = null,      // success or error (e.g. "รหัสไม่ถูก หรือไฟล์เสีย")
  val isError: Boolean = false,
)

/**
 * State-hoisted backup & restore screen ("สำรองและกู้คืน").
 * All crypto, file picking, and OS actions are delegated to callbacks.
 */
@Composable
fun BackupScreen(
  state: BackupScreenState,
  onBack: () -> Unit,
  onBackupClick: () -> Unit,
  onViewCodeClick: () -> Unit,
  onNewCodeClick: () -> Unit,
  onRestoreClick: () -> Unit,
  // Dialog slots controlled by BackupHost (or driven via state)
  revealedCode: String? = null,
  onCopyCode: (String) -> Unit = {},
  onDismissRevealedCode: () -> Unit = {},
  setupCodePreview: String? = null,           // non-null = first-time or regenerate dialog open
  setupIsFirstBackup: Boolean = false,        // true -> confirm says "จดไว้แล้ว เลือกที่เก็บไฟล์"
  onRegeneratePreview: () -> Unit = {},
  validatePassphrase: (String) -> String? = { null }, // null = valid, else Thai error
  onConfirmCode: (code: String, isCustom: Boolean) -> Unit = { _, _ -> },
  onDismissSetupCode: () -> Unit = {},
  restorePromptOpen: Boolean = false,         // picker succeeded -> ask for code
  restoreError: String? = null,               // e.g. "รหัสไม่ถูก หรือไฟล์เสีย"
  onSubmitRestoreCode: (String) -> Unit = {}, // moves to confirm-replace step
  onDismissRestorePrompt: () -> Unit = {},
  restoreConfirmOpen: Boolean = false,        // explicit confirm-replace dialog
  onConfirmRestoreReplace: () -> Unit = {},
  onDismissRestoreConfirm: () -> Unit = {},
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  val isBusy = state.busyMessage != null

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("สำรองและกู้คืน", onBack)

    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (state.hasRecoveryCode) {
            StatusChip("มีรหัสกู้คืนแล้ว", SemanticTone.GREEN, showCheck = true)
          } else {
            StatusChip("ยังไม่มีรหัสกู้คืน", SemanticTone.GREY)
          }
        }
        Text(
          "ไฟล์สำรองจะถูกเข้ารหัสในเครื่องก่อนส่งออก ต้องใช้รหัสกู้คืนทุกครั้งที่นำข้อมูลกลับมา",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    }

    state.notice?.let { msg ->
      SurfaceCard(
        Modifier.fillMaxWidth(),
        leftBar = if (state.isError) HakuColors.Red else HakuColors.Green,
      ) {
        Text(
          msg,
          style = MaterialTheme.typography.bodySmall,
          color = if (state.isError) HakuColors.RedInk else HakuColors.GreenInk,
        )
      }
    }

    SectionLabel("สำรองข้อมูล", Modifier.padding(top = 4.dp))
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          "บันทึกข้อมูลความจำ ไดอารี และการตั้งค่าเป็นไฟล์เข้ารหัสเก็บไว้ในที่ปลอดภัยของคุณ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        CapsuleButton(
          text = "สำรองข้อมูล",
          onClick = onBackupClick,
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth(),
        )
        if (state.hasRecoveryCode) {
          Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            CapsuleButton(
              text = "ดูรหัสกู้คืน",
              onClick = onViewCodeClick,
              outline = true,
              enabled = !isBusy,
              modifier = Modifier.weight(1f),
            )
            CapsuleButton(
              text = "สร้างรหัสใหม่",
              onClick = onNewCodeClick,
              outline = true,
              enabled = !isBusy,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }

    SectionLabel("กู้คืนข้อมูล", Modifier.padding(top = 4.dp))
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          "เลือกไฟล์สำรองจากเครื่องเพื่อกู้คืนข้อมูลกลับมา กุญแจของบริการภายนอกและ AI ภายนอกไม่ได้อยู่ในไฟล์สำรอง ต้องใส่ใหม่หลังกู้คืน",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        CapsuleButton(
          text = "กู้คืนจากไฟล์",
          onClick = onRestoreClick,
          outline = true,
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
  }

  if (state.busyMessage != null) {
    BusyProgressDialog(state.busyMessage)
  }

  if (revealedCode != null) {
    RevealedCodeDialog(
      code = revealedCode,
      onCopy = { onCopyCode(revealedCode) },
      onDismiss = onDismissRevealedCode,
    )
  }

  if (setupCodePreview != null) {
    SetupCodeDialog(
      previewCode = setupCodePreview,
      isFirstBackup = setupIsFirstBackup,
      isBusy = isBusy,
      onRegenerate = onRegeneratePreview,
      validatePassphrase = validatePassphrase,
      onConfirm = onConfirmCode,
      onDismiss = onDismissSetupCode,
    )
  }

  if (restorePromptOpen) {
    RestoreCodePromptDialog(
      restoreError = restoreError,
      isBusy = isBusy,
      onSubmit = onSubmitRestoreCode,
      onDismiss = onDismissRestorePrompt,
    )
  }

  if (restoreConfirmOpen) {
    ConfirmDialog(
      title = "แทนที่ข้อมูลทั้งหมดในเครื่อง?",
      message = "ข้อมูลทั้งหมดในเครื่องนี้จะถูกแทนที่ด้วยไฟล์สำรอง และแอปจะเริ่มใหม่",
      confirmText = "แทนที่และเริ่มใหม่",
      onConfirm = onConfirmRestoreReplace,
      onDismiss = onDismissRestoreConfirm,
    )
  }
}

@Composable
private fun BusyProgressDialog(message: String) {
  AlertDialog(
    onDismissRequest = {},
    properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    confirmButton = {},
    text = {
      Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        CircularProgressIndicator(
          modifier = Modifier.size(28.dp),
          color = HakuColors.Ink,
          strokeWidth = 2.5.dp,
        )
        Text(message, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
      }
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun RevealedCodeDialog(
  code: String,
  onCopy: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    confirmButton = { CapsuleButton("ปิด", onDismiss) },
    dismissButton = { CapsuleButton("คัดลอก", onCopy, outline = true) },
    title = { Text("รหัสกู้คืนของคุณ", style = MaterialTheme.typography.titleMedium) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RecoveryCodeDisplay(code)
        Text(RECOVERY_WARNING_THAI, style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk)
      }
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun SetupCodeDialog(
  previewCode: String,
  isFirstBackup: Boolean,
  isBusy: Boolean,
  onRegenerate: () -> Unit,
  validatePassphrase: (String) -> String?,
  onConfirm: (code: String, isCustom: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  var useCustom by remember { mutableStateOf(false) }
  var customInput by remember { mutableStateOf("") }
  val validationError = if (useCustom && customInput.isNotEmpty()) validatePassphrase(customInput) else null
  val canConfirm = !isBusy && (!useCustom || (customInput.isNotEmpty() && validationError == null))

  AlertDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      CapsuleButton(
        text = if (isFirstBackup) "จดไว้แล้ว เลือกที่เก็บไฟล์" else "บันทึกรหัสใหม่",
        onClick = { onConfirm(if (useCustom) customInput else previewCode, useCustom) },
        enabled = canConfirm,
      )
    },
    dismissButton = {
      CapsuleButton("ยกเลิก", onDismiss, outline = true, enabled = !isBusy)
    },
    title = {
      Text(
        if (isFirstBackup) "ตั้งรหัสกู้คืน" else "สร้างรหัสกู้คืนใหม่",
        style = MaterialTheme.typography.titleMedium,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            text = "รหัส 6 คำ",
            selected = !useCustom,
            onClick = { useCustom = false },
            modifier = Modifier.weight(1f),
            role = Role.RadioButton,
          )
          FilterChip(
            text = "ตั้งรหัสเอง",
            selected = useCustom,
            onClick = { useCustom = true },
            modifier = Modifier.weight(1f),
            role = Role.RadioButton,
          )
        }

        if (!useCustom) {
          RecoveryCodeDisplay(previewCode)
          CapsuleButton(
            text = "สุ่มใหม่",
            onClick = onRegenerate,
            outline = true,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth(),
          )
        } else {
          OutlinedTextField(
            value = customInput,
            onValueChange = { customInput = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("รหัสผ่านของคุณ") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            textStyle = MaterialTheme.typography.bodyMedium,
          )
          if (validationError != null) {
            Text(validationError, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
          }
        }

        Text(RECOVERY_WARNING_THAI, style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk)
        if (!isFirstBackup) {
          Text("ไฟล์สำรองเก่ายังต้องใช้รหัสเดิม", style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk)
        }
      }
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun RestoreCodePromptDialog(
  restoreError: String?,
  isBusy: Boolean,
  onSubmit: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var codeInput by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      CapsuleButton(
        text = "ถัดไป",
        onClick = { onSubmit(codeInput) },
        enabled = codeInput.isNotBlank() && !isBusy,
      )
    },
    dismissButton = {
      CapsuleButton("ยกเลิก", onDismiss, outline = true, enabled = !isBusy)
    },
    title = { Text("ใส่รหัสกู้คืน", style = MaterialTheme.typography.titleMedium) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          "ใส่รหัส 6 คำ หรือรหัสผ่านที่ตั้งไว้สำหรับไฟล์สำรองนี้",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        OutlinedTextField(
          value = codeInput,
          onValueChange = { codeInput = it },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("รหัสกู้คืน") },
          singleLine = false,
          maxLines = 3,
          keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
          textStyle = MaterialTheme.typography.bodyMedium,
        )
        if (restoreError != null) {
          Text(restoreError, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
        }
      }
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun RecoveryCodeDisplay(code: String) {
  val words = code.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
  if (words.size == 6) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      for (row in 0 until 3) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          for (col in 0 until 2) {
            val idx = row * 2 + col
            Row(
              Modifier
                .weight(1f)
                .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
                .border(1.dp, HakuColors.Line, HakuRadius.Small)
                .padding(horizontal = 10.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Text("${idx + 1}.", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
              Text(
                words[idx],
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = HakuColors.Ink,
              )
            }
          }
        }
      }
    }
  } else {
    SurfaceCard(Modifier.fillMaxWidth(), color = HakuColors.SurfaceSubtle) {
      Text(
        code,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        color = HakuColors.Ink,
      )
    }
  }
}
