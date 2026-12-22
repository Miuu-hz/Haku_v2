package com.bbpillow.haku.platform

import android.os.SystemClock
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
 * Unknown/failed checks are never cached as permanent [GeminiNanoStatus.UNAVAILABLE], and external
 * [GeminiNanoStatus.DOWNLOADING] is re-checked rather than trusted indefinitely.
 */
class GeminiNanoAvailability(private val scope: CoroutineScope) {
  private enum class ProbeStatus {
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
    UNKNOWN;

    fun toPublicStatus(): GeminiNanoStatus = when (this) {
      AVAILABLE -> GeminiNanoStatus.AVAILABLE
      DOWNLOADABLE -> GeminiNanoStatus.DOWNLOADABLE
      DOWNLOADING -> GeminiNanoStatus.DOWNLOADING
      UNAVAILABLE, UNKNOWN -> GeminiNanoStatus.UNAVAILABLE
    }
  }

  private val lock = Mutex()
  @Volatile private var lastProbe: ProbeStatus? = null
  @Volatile private var lastProbeAtMs: Long = 0L
  @Volatile private var downloadJob: Job? = null

  private val _state = MutableStateFlow(GeminiNanoDownloadInput(GeminiNanoStatus.UNAVAILABLE))
  val state: StateFlow<GeminiNanoDownloadInput> = _state.asStateFlow()

  private val _hasCollector = MutableStateFlow(false)
  val hasCollector: StateFlow<Boolean> = _hasCollector.asStateFlow()

  private fun usableCache(): GeminiNanoStatus? {
    val probe = lastProbe ?: return null
    return when (probe) {
      ProbeStatus.AVAILABLE -> GeminiNanoStatus.AVAILABLE
      ProbeStatus.DOWNLOADABLE -> GeminiNanoStatus.DOWNLOADABLE
      ProbeStatus.DOWNLOADING -> if (downloadJob?.isActive == true) GeminiNanoStatus.DOWNLOADING else null
      ProbeStatus.UNAVAILABLE ->
        if (SystemClock.elapsedRealtime() - lastProbeAtMs < UNAVAILABLE_CACHE_MS) GeminiNanoStatus.UNAVAILABLE else null
      ProbeStatus.UNKNOWN -> null
    }
  }

  suspend fun status(forceRefresh: Boolean = false): GeminiNanoStatus {
    if (!forceRefresh) usableCache()?.let { return it }
    return lock.withLock {
      if (!forceRefresh) usableCache()?.let { return@withLock it }
      val probe = queryProbe()
      lastProbe = probe
      lastProbeAtMs = SystemClock.elapsedRealtime()
      val resolved = probe.toPublicStatus()
      if (downloadJob?.isActive != true) {
        _state.update { prev -> GeminiNanoDownloadInput(resolved, fraction = 0f, error = prev.error) }
      }
      resolved
    }
  }

  fun startDownload(onComplete: (() -> Unit)? = null) {
    if (downloadJob?.isActive == true) return
    _hasCollector.value = true
    downloadJob = scope.launch(Dispatchers.Default) {
      try {
        val client = runCatching { Generation.getClient() }.getOrElse { e ->
          if (e is CancellationException) throw e
          Log.w(TAG, "Gemini Nano client init failed: ${e::class.simpleName}")
          lastProbe = ProbeStatus.UNKNOWN
          _state.value = GeminiNanoDownloadInput(GeminiNanoStatus.UNAVAILABLE, fraction = 0f, error = DOWNLOAD_FAILED_TEXT)
          return@launch
        }
        var totalBytes = 0L
        var completed = false
        var failureText: String? = null
        try {
          lastProbe = ProbeStatus.DOWNLOADING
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
                lastProbe = ProbeStatus.AVAILABLE
                lastProbeAtMs = SystemClock.elapsedRealtime()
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
          val probe = queryProbe()
          lastProbe = probe
          lastProbeAtMs = SystemClock.elapsedRealtime()
          _state.value = GeminiNanoDownloadInput(probe.toPublicStatus(), fraction = 0f, error = failureText)
        } else if (!completed && _state.value.status == GeminiNanoStatus.DOWNLOADING) {
          val probe = queryProbe()
          lastProbe = probe
          lastProbeAtMs = SystemClock.elapsedRealtime()
          _state.value = GeminiNanoDownloadInput(probe.toPublicStatus(), fraction = 0f)
        }
      } finally {
        _hasCollector.value = false
      }
    }
  }

  fun clearError() {
    _state.update { if (it.error == null) it else it.copy(error = null) }
  }

  fun markUnavailable(error: String? = null) {
    lastProbe = ProbeStatus.UNAVAILABLE
    lastProbeAtMs = SystemClock.elapsedRealtime()
    _state.value = GeminiNanoDownloadInput(GeminiNanoStatus.UNAVAILABLE, fraction = 0f, error = error)
  }

  private suspend fun queryProbe(): ProbeStatus = withContext(Dispatchers.Default) {
    var client: com.google.mlkit.genai.prompt.GenerativeModel? = null
    try {
      client = Generation.getClient()
      when (client.checkStatus()) {
        FeatureStatus.AVAILABLE -> ProbeStatus.AVAILABLE
        FeatureStatus.DOWNLOADABLE -> ProbeStatus.DOWNLOADABLE
        FeatureStatus.DOWNLOADING -> ProbeStatus.DOWNLOADING
        else -> ProbeStatus.UNAVAILABLE
      }
    } catch (e: CancellationException) {
      throw e
    } catch (t: Throwable) {
      Log.d(TAG, "Gemini Nano status check unavailable: ${t::class.simpleName}")
      ProbeStatus.UNKNOWN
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
    const val UNAVAILABLE_CACHE_MS = 15_000L
    const val DOWNLOAD_FAILED_TEXT = "ดาวน์โหลด Gemini Nano ไม่สำเร็จ ลองใหม่อีกครั้ง"
  }
}
