package com.bbpillow.haku.platform.voice

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import com.bbpillow.haku.surface.meeting.MeetingPhase
import com.bbpillow.haku.surface.meeting.MeetingRecorderUiState
import com.bbpillow.haku.voice.isPendingAudioExpired
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Coordinates the meeting recording foreground service and exposes [MeetingRecorderUiState] to the UI.
 * Pending audio stays in `noBackupFilesDir/meetings/` until the resulting page is saved and indexed.
 */
class MeetingRecorderController(private val app: Application) {
  private val _state = MutableStateFlow(MeetingRecorderUiState())
  val state: StateFlow<MeetingRecorderUiState> = _state.asStateFlow()

  private val audioModelBusy = AtomicBoolean(false)
  private val sessionEpoch = AtomicLong(0L)
  private val fileLock = Any()
  private val startLock = Any()

  /** True only while the audio Gemma engine is loading, open, or unloading. */
  val isAudioModelBusy: Boolean get() = audioModelBusy.get()

  /** Purges pending audio older than 24 h when idle or failed, then updates pending flags. */
  fun refreshPending() {
    purgeExpiredPending()
    val hasPending = hasPendingPcm()
    _state.update { current ->
      when (current.phase) {
        MeetingPhase.IDLE -> current.copy(hasPendingRecording = hasPending, canRetry = hasPending)
        MeetingPhase.FAILED -> if (!hasPending) current.copy(hasPendingRecording = false, canRetry = false) else current
        else -> current
      }
    }
  }

  /** Deletes pending audio left by a failure, crash, or kill once 24 h have elapsed since recording started. */
  fun purgeExpiredPending() {
    purgeExpiredPendingAt(System.currentTimeMillis())
  }

  internal fun purgeExpiredPendingAt(nowUtcMs: Long) {
    synchronized(startLock) {
      val phase = _state.value.phase
      if (phase != MeetingPhase.IDLE && phase != MeetingPhase.FAILED) return
      val expiredDeleted = synchronized(fileLock) {
        val pcm = pendingPcmFile()
        val meta = pendingMetaFile()
        if (!pcm.exists() && !meta.exists()) return@synchronized false
        val startedUtcMs = meta.takeIf { it.isFile }
          ?.runCatching { readText(Charsets.UTF_8).trim().toLongOrNull() }
          ?.getOrNull()
        val fileModifiedUtcMs = pcm.takeIf { it.isFile }?.lastModified()?.takeIf { it > 0L }
          ?: meta.takeIf { it.isFile }?.lastModified()?.takeIf { it > 0L }
          ?: return@synchronized false
        if (isPendingAudioExpired(startedUtcMs, fileModifiedUtcMs, nowUtcMs)) {
          deletePendingFiles()
          true
        } else {
          false
        }
      }
      if (expiredDeleted) {
        _state.update { current ->
          when (current.phase) {
            MeetingPhase.IDLE -> current.copy(hasPendingRecording = false, canRetry = false)
            MeetingPhase.FAILED -> if (current.hasPendingRecording) MeetingRecorderUiState() else current.copy(canRetry = false)
            else -> current
          }
        }
      }
    }
  }

  fun startRecording() {
    synchronized(startLock) {
      if (isActivePhase(_state.value.phase)) return
      _state.value = MeetingRecorderUiState(phase = MeetingPhase.RECORDING, elapsedSec = 0L)
    }
    startForegroundServiceSafely(MeetingRecorderService.startIntent(app))
  }

  fun stopAndProcess() {
    runCatching { app.startService(MeetingRecorderService.stopAndProcessIntent(app)) }
  }

  fun cancelRecording() {
    runCatching { app.startService(MeetingRecorderService.cancelIntent(app)) }
  }

  fun retryProcessing() {
    synchronized(startLock) {
      if (isActivePhase(_state.value.phase)) return
      _state.value = MeetingRecorderUiState(phase = MeetingPhase.LOADING_MODEL, hasPendingRecording = true)
    }
    startForegroundServiceSafely(MeetingRecorderService.retryIntent(app))
  }

  /** Deletes pending PCM/meta files when not actively recording or processing, and resets state to [MeetingPhase.IDLE]. */
  fun discardPending() {
    synchronized(startLock) {
      if (isActivePhase(_state.value.phase)) return
      synchronized(fileLock) { deletePendingFiles() }
      _state.value = MeetingRecorderUiState()
    }
  }

  /** Resets [MeetingPhase.DONE] back to [MeetingPhase.IDLE]. */
  fun resetIfDone() {
    _state.update { if (it.phase == MeetingPhase.DONE) MeetingRecorderUiState() else it }
  }

  /** Stops any active service, removes all pending meeting audio files, and resets state to [MeetingPhase.IDLE]. */
  fun purgeAllForForget() {
    synchronized(fileLock) {
      sessionEpoch.incrementAndGet()
      runCatching { meetingsDir().deleteRecursively() }
    }
    runCatching { app.stopService(Intent(app, MeetingRecorderService::class.java)) }
    _state.value = MeetingRecorderUiState()
  }

  internal fun currentEpoch(): Long = sessionEpoch.get()

  internal fun isCurrentEpoch(epoch: Long): Boolean = sessionEpoch.get() == epoch

  internal fun setAudioModelBusy(busy: Boolean) {
    audioModelBusy.set(busy)
  }

  internal fun setState(epoch: Long, newState: MeetingRecorderUiState) {
    if (isCurrentEpoch(epoch)) _state.value = newState
  }

  internal fun updateState(epoch: Long, transform: (MeetingRecorderUiState) -> MeetingRecorderUiState) {
    if (isCurrentEpoch(epoch)) _state.update(transform)
  }

  internal fun openRecordingOutput(epoch: Long, startedUtcMs: Long): BufferedOutputStream? = synchronized(fileLock) {
    if (!isCurrentEpoch(epoch)) return null
    ensureMeetingsDir()
    pendingMetaFile().writeText(startedUtcMs.toString(), Charsets.UTF_8)
    // Schedule only once the old audio is replaced: a failed start must not push back its deletion.
    BufferedOutputStream(FileOutputStream(pendingPcmFile(), false)).also { PendingAudioPurgeWorker.schedule(app) }
  }

  internal fun deletePendingFilesIfEpoch(epoch: Long) {
    synchronized(fileLock) {
      if (isCurrentEpoch(epoch)) deletePendingFiles()
    }
  }

  internal fun meetingsDir(): File = File(app.noBackupFilesDir, MEETINGS_DIR)

  internal fun ensureMeetingsDir(): File = meetingsDir().apply { mkdirs() }

  internal fun pendingPcmFile(): File = File(meetingsDir(), PENDING_PCM)

  internal fun pendingMetaFile(): File = File(meetingsDir(), PENDING_META)

  internal fun hasPendingPcm(): Boolean = pendingPcmFile().let { it.isFile && it.length() > 0L }

  internal fun deletePendingFiles() {
    runCatching { pendingPcmFile().delete() }
    runCatching { pendingMetaFile().delete() }
  }

  private fun startForegroundServiceSafely(intent: Intent) {
    try {
      ContextCompat.startForegroundService(app, intent)
    } catch (_: SecurityException) {
      failBack("ต้องอนุญาตไมโครโฟนก่อนจึงจะดำเนินการได้")
    } catch (_: RuntimeException) {
      // ForegroundServiceStartNotAllowedException and anything else: never leave the optimistic active phase stuck
      failBack("ไม่สามารถเริ่มทำงานในพื้นหลังได้ กรุณาเปิดแอปแล้วลองอีกครั้ง")
    }
  }

  private fun failBack(message: String) {
    val hasPending = hasPendingPcm()
    _state.value = MeetingRecorderUiState(
      phase = MeetingPhase.FAILED,
      errorMessage = message,
      canRetry = hasPending,
      hasPendingRecording = hasPending,
    )
  }

  /** True when the UI shows no running work (idle, done or failed). */
  internal fun isSettled(): Boolean = !isActivePhase(_state.value.phase)

  /** The service got a request for work it no longer has: put the UI back to something the user can act on. */
  internal fun reconcileLostJob() {
    if (isSettled()) return
    if (hasPendingPcm()) failBack("การทำงานหยุดไปก่อนเสร็จ ไฟล์เสียงยังเก็บไว้ ลองถอดความอีกครั้งได้")
    else _state.value = MeetingRecorderUiState()
  }

  private fun isActivePhase(phase: MeetingPhase): Boolean = when (phase) {
    MeetingPhase.RECORDING,
    MeetingPhase.LOADING_MODEL,
    MeetingPhase.TRANSCRIBING,
    MeetingPhase.SUMMARIZING,
    MeetingPhase.SAVING -> true
    MeetingPhase.IDLE,
    MeetingPhase.DONE,
    MeetingPhase.FAILED -> false
  }

  private companion object {
    const val MEETINGS_DIR = "meetings"
    const val PENDING_PCM = "pending.pcm"
    const val PENDING_META = "pending.meta"
  }
}
