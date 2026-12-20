package com.bbpillow.haku

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.net.Uri
import android.os.PersistableBundle
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import com.bbpillow.haku.platform.BiometricLock
import com.bbpillow.haku.platform.backup.AppRestarter
import com.bbpillow.haku.platform.backup.BackupManager
import com.bbpillow.haku.platform.backup.BackupRestoreStageOutput
import com.bbpillow.haku.security.backup.BackupCrypto
import com.bbpillow.haku.security.backup.BackupNoticeText
import com.bbpillow.haku.security.backup.PassphraseValidation
import com.bbpillow.haku.security.backup.RecoveryCode
import com.bbpillow.haku.security.backup.RecoveryCodeKind
import com.bbpillow.haku.security.backup.RecoveryCodeRecord
import com.bbpillow.haku.surface.settings.BackupScreen
import com.bbpillow.haku.surface.settings.BackupScreenState
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@Composable
internal fun BackupHost(
  graph: AppGraph,
  activity: FragmentActivity,
  onBack: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  var state by remember { mutableStateOf(BackupScreenState()) }
  var revealedCode by remember { mutableStateOf<String?>(null) }
  var setupCodePreview by remember { mutableStateOf<String?>(null) }
  var setupIsFirstBackup by remember { mutableStateOf(false) }
  var pendingBackupPassphrase by remember { mutableStateOf<String?>(null) }
  var restorePromptOpen by remember { mutableStateOf(false) }
  var restoreError by remember { mutableStateOf<String?>(null) }
  var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
  var pendingRestoreCode by remember { mutableStateOf<String?>(null) }
  var restoreConfirmOpen by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    val hasCode = graph.safeIo { recoveryCode.load() != null } == true
    state = state.copy(hasRecoveryCode = hasCode)
  }

  val codeVisible = revealedCode != null || setupCodePreview != null
  DisposableEffect(activity, codeVisible) {
    if (!codeVisible) return@DisposableEffect onDispose {}
    val wasSecure = (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
    if (!wasSecure) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    onDispose {
      if (!wasSecure) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
  }

  BackHandler(enabled = state.busyMessage != null) {}

  val createBackupLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument(BackupManager.MIME_TYPE),
  ) { uri ->
    val passphrase = pendingBackupPassphrase
    pendingBackupPassphrase = null
    if (uri == null || passphrase == null) return@rememberLauncherForActivityResult
    scope.launch {
      state = state.copy(busyMessage = "กำลังสำรองข้อมูล…", notice = null, isError = false)
      try {
        val output = graph.backup.createBackup(uri, passphrase)
        state = state.copy(
          busyMessage = null,
          notice = BackupNoticeText.thaiBackupResult(
            fileCount = output.fileCount,
            attachmentFileCount = output.attachmentFileCount,
            unreadableCount = output.unreadableFileCount,
          ),
          isError = false,
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("HakuBackup", "createBackup failed: ${e::class.simpleName}")
        state = state.copy(
          busyMessage = null,
          notice = "สำรองข้อมูลไม่สำเร็จ",
          isError = true,
        )
      }
    }
  }

  val openBackupLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    pendingRestoreUri = uri
    pendingRestoreCode = null
    restoreError = null
    restoreConfirmOpen = false
    restorePromptOpen = true
  }

  BackupScreen(
    state = state,
    onBack = onBack,
    onBackupClick = {
      if (state.busyMessage != null) return@BackupScreen
      scope.launch {
        val existing = graph.safeIo { recoveryCode.load() }
        if (existing != null) {
          pendingBackupPassphrase = existing.code
          createBackupLauncher.launch(BackupManager.defaultFileName(graph.today(System.currentTimeMillis())))
        } else {
          setupIsFirstBackup = true
          setupCodePreview = BackupCrypto.generateRecoveryCode()
        }
      }
    },
    onViewCodeClick = {
      if (state.busyMessage != null) return@BackupScreen
      scope.launch {
        if (!askBackupBiometric(activity, "ดูรหัสกู้คืน")) return@launch
        val rec = graph.safeIo { recoveryCode.load() }
        if (rec != null) {
          revealedCode = rec.code
        } else {
          state = state.copy(hasRecoveryCode = false)
        }
      }
    },
    onNewCodeClick = {
      if (state.busyMessage != null) return@BackupScreen
      scope.launch {
        if (!askBackupBiometric(activity, "สร้างรหัสกู้คืนใหม่")) return@launch
        setupIsFirstBackup = false
        setupCodePreview = BackupCrypto.generateRecoveryCode()
      }
    },
    onRestoreClick = {
      if (state.busyMessage != null) return@BackupScreen
      openBackupLauncher.launch(arrayOf("*/*"))
    },
    revealedCode = revealedCode,
    onCopyCode = { code ->
      val clipboard = activity.getSystemService(ClipboardManager::class.java)
      val clip = ClipData.newPlainText("Haku recovery code", code).apply {
        description.extras = PersistableBundle().apply {
          putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
      }
      clipboard?.setPrimaryClip(clip)
      Toast.makeText(activity, "คัดลอกรหัสกู้คืนแล้ว", Toast.LENGTH_SHORT).show()
    },
    onDismissRevealedCode = { revealedCode = null },
    setupCodePreview = setupCodePreview,
    setupIsFirstBackup = setupIsFirstBackup,
    onRegeneratePreview = { setupCodePreview = BackupCrypto.generateRecoveryCode() },
    validatePassphrase = { raw ->
      when (val res = RecoveryCode.validateCustomPassphrase(raw)) {
        PassphraseValidation.Valid -> null
        is PassphraseValidation.Invalid -> res.thaiMessage
      }
    },
    onConfirmCode = { rawCode, isCustom ->
      if (isCustom && RecoveryCode.validateCustomPassphrase(rawCode) !is PassphraseValidation.Valid) {
        return@BackupScreen
      }
      val normalized = RecoveryCode.normalize(rawCode)
      val kind = if (isCustom) RecoveryCodeKind.CUSTOM_PASSPHRASE else RecoveryCodeKind.GENERATED_WORDS
      val wasFirstBackup = setupIsFirstBackup
      scope.launch {
        val saved = graph.safeIo {
          recoveryCode.save(
            RecoveryCodeRecord(
              code = normalized,
              kind = kind,
              createdUtcMs = System.currentTimeMillis(),
            ),
          )
          true
        } == true
        if (!saved) {
          state = state.copy(notice = "บันทึกรหัสกู้คืนไม่สำเร็จ", isError = true)
          return@launch
        }
        setupCodePreview = null
        setupIsFirstBackup = false
        state = state.copy(hasRecoveryCode = true)
        if (wasFirstBackup) {
          pendingBackupPassphrase = normalized
          createBackupLauncher.launch(BackupManager.defaultFileName(graph.today(System.currentTimeMillis())))
        } else {
          state = state.copy(notice = "บันทึกรหัสกู้คืนใหม่แล้ว", isError = false)
        }
      }
    },
    onDismissSetupCode = {
      setupCodePreview = null
      setupIsFirstBackup = false
    },
    restorePromptOpen = restorePromptOpen,
    restoreError = restoreError,
    onSubmitRestoreCode = { code ->
      pendingRestoreCode = code
      restoreError = null
      restorePromptOpen = false
      restoreConfirmOpen = true
    },
    onDismissRestorePrompt = {
      restorePromptOpen = false
      restoreError = null
      pendingRestoreCode = null
      pendingRestoreUri = null
    },
    restoreConfirmOpen = restoreConfirmOpen,
    onConfirmRestoreReplace = {
      val uri = pendingRestoreUri ?: return@BackupScreen
      val code = pendingRestoreCode ?: return@BackupScreen
      restoreConfirmOpen = false
      scope.launch {
        state = state.copy(busyMessage = "กำลังตรวจไฟล์…", notice = null, isError = false)
        when (val result = graph.backup.stageRestore(uri, code)) {
          BackupRestoreStageOutput.Staged -> {
            pendingRestoreUri = null
            pendingRestoreCode = null
            state = state.copy(busyMessage = null)
            AppRestarter.restart(activity)
          }
          is BackupRestoreStageOutput.Failed -> {
            pendingRestoreCode = null
            state = state.copy(busyMessage = null)
            restoreError = result.thaiMessage
            restorePromptOpen = true
          }
        }
      }
    },
    onDismissRestoreConfirm = {
      restoreConfirmOpen = false
      pendingRestoreCode = null
      pendingRestoreUri = null
    },
    contentPadding = FullScreenPadding,
  )
}

/** Safe from any dispatcher: the system prompt only works from the main thread. */
internal suspend fun askBackupBiometric(activity: FragmentActivity, title: String): Boolean = withContext(Dispatchers.Main.immediate) {
  if (!BiometricLock.available(activity)) {
    Toast.makeText(activity, "ตั้งล็อกหน้าจอหรือสแกนนิ้วในการตั้งค่าเครื่องก่อน", Toast.LENGTH_LONG).show()
    return@withContext false
  }
  suspendCancellableCoroutine { done ->
    BiometricLock.prompt(activity, title) { ok -> if (done.isActive) done.resume(ok) }
  }
}
