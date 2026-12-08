package com.bbpillow.haku.platform

import android.util.Log
import com.bbpillow.haku.thinking.GeminiNanoDownloadInput
import com.bbpillow.haku.thinking.GeminiNanoStatus
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Process-cached availability and system-managed AICore download coordinator for built-in Gemini Nano.
 * Any check failure (device lacks AICore, Play Services unavailable, unlocked bootloader) maps to [GeminiNanoStatus.UNAVAILABLE].
 */
class GeminiNanoAvailability(private val scope: CoroutineScope) {
  private val lock = Mutex()
  @Volatile private var cachedStatus: GeminiNanoStatus? = null
  @Volatile private var downloadJob: Job? = null

  private val _state = MutableStateFlow(GeminiNanoDownloadInput(GeminiNanoStatus.UNAVAILABLE))
  val state: StateFlow<GeminiNanoDownloadInput> = _state.asStateFlow()

  suspend fun status(forceRefresh: Boolean = false): GeminiNanoStatus {
    if (!forceRefresh) cachedStatus?.let { return it }
    return lock.withLock {
      if (!forceRefresh) cachedStatus?.let { return@withLock it }
      val resolved = queryStatus()
      cachedStatus = resolved
      if (downloadJob?.isActive != true) {
        _state.update { prev -> GeminiNanoDownloadInput(resolved, fraction = 0f, error = prev.error) }
      }
      resolved
    }
  }

  fun startDownload(onComplete: (() -> Unit)? = null) {
    if (downloadJob?.isActive == true) return
    downloadJob = scope.launch(Dispatchers.Default) {
      val client = runCatching { Generation.getClient() }.getOrElse { e ->
        if (e is CancellationException) throw e
        Log.w(TAG, "Gemini Nano client init failed: ${e::class.simpleName}")
        markUnavailable(DOWNLOAD_FAILED_TEXT)
        return@launch
      }
      var totalBytes = 0L
      var completed = false
      var failureText: String? = null
      try {
        cachedStatus = GeminiNanoStatus.DOWNLOADING
        _state.value = GeminiNanoDownloadInput(GeminiNanoStatus.DOWNLOADING, fraction = 0f)
        client.download().collect { dl ->
          when (dl) {
            is DownloadStatus.DownloadStarted -> {
              totalBytes = dl.bytesToDownload
              _state.value = GeminiNanoDownloadInput(GeminiNanoStatus.DOWNLOADING, fraction = 0f)
            }
            is DownloadStatus.DownloadProgress -> {
              val fraction = if (totalBytes > 0L) (dl.totalBytesDownloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
              _state.value = GeminiNanoDownloadInput(GeminiNanoStatus.DOWNLOADING, fraction = fraction)
            }
            DownloadStatus.DownloadCompleted -> {
              completed = true
              cachedStatus = GeminiNanoStatus.AVAILABLE
              _state.value = GeminiNanoDownloadInput(GeminiNanoStatus.AVAILABLE, fraction = 1f)
              onComplete?.invoke()
            }
            is DownloadStatus.DownloadFailed -> {
              failureText = downloadErrorText(dl.e)
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Gemini Nano download failed: ${e::class.simpleName}")
        failureText = downloadErrorText(e as? GenAiException)
      } finally {
        runCatching { client.close() }
      }
      if (!completed && failureText != null) {
        val refreshed = queryStatus()
        cachedStatus = refreshed
        _state.value = GeminiNanoDownloadInput(refreshed, fraction = 0f, error = failureText)
      } else if (!completed && _state.value.status == GeminiNanoStatus.DOWNLOADING) {
        val refreshed = queryStatus()
        cachedStatus = refreshed
        _state.value = GeminiNanoDownloadInput(refreshed, fraction = 0f)
      }
    }
  }

  fun clearError() {
    _state.update { if (it.error == null) it else it.copy(error = null) }
  }

  fun markUnavailable(error: String? = null) {
    cachedStatus = GeminiNanoStatus.UNAVAILABLE
    _state.value = GeminiNanoDownloadInput(GeminiNanoStatus.UNAVAILABLE, fraction = 0f, error = error)
  }

  private suspend fun queryStatus(): GeminiNanoStatus = withContext(Dispatchers.Default) {
    var client: com.google.mlkit.genai.prompt.GenerativeModel? = null
    try {
      client = Generation.getClient()
      when (client.checkStatus()) {
        FeatureStatus.AVAILABLE -> GeminiNanoStatus.AVAILABLE
        FeatureStatus.DOWNLOADABLE -> GeminiNanoStatus.DOWNLOADABLE
        FeatureStatus.DOWNLOADING -> GeminiNanoStatus.DOWNLOADING
        else -> GeminiNanoStatus.UNAVAILABLE
      }
    } catch (e: CancellationException) {
      throw e
    } catch (t: Throwable) {
      Log.d(TAG, "Gemini Nano status check unavailable: ${t::class.simpleName}")
      GeminiNanoStatus.UNAVAILABLE
    } finally {
      runCatching { client?.close() }
    }
  }

  private fun downloadErrorText(e: GenAiException?): String = when (e?.errorCode) {
    GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> "พื้นที่ในเครื่องไม่พอสำหรับดาวน์โหลด Gemini Nano"
    GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE -> "ต้องอัปเดตระบบหรือบริการ Google ก่อนใช้ Gemini Nano"
    else -> DOWNLOAD_FAILED_TEXT
  }

  private companion object {
    const val TAG = "HakuNano"
    const val DOWNLOAD_FAILED_TEXT = "ดาวน์โหลด Gemini Nano ไม่สำเร็จ ลองใหม่อีกครั้ง"
  }
}
