package com.bbpillow.haku.platform

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.network.DownloadQueue
import com.bbpillow.haku.network.DownloadResponseInput
import com.bbpillow.haku.network.DownloadResume
import com.bbpillow.haku.network.ResumeDecision
import com.bbpillow.haku.surface.onboarding.ModelChoice
import com.bbpillow.haku.surface.onboarding.ModelKind
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Download state for a catalog model (onboarding + model manager). [error] is set when it stopped on its own (network, space). */
data class DownloadState(
  val choice: ModelChoice,
  val fraction: Float,
  val paused: Boolean,
  val done: Boolean = false,
  val error: String? = null,
)

/**
 * Resumable HTTP download of a chosen Gemma file into app-specific storage (P3.6, D7). Writes `<name>.part`, resumes
 * with a Range request, renames when the size matches the server's. Pause = cancel the job; the partial file stays and
 * the next queued download starts automatically (FIFO via [DownloadQueue]).
 *
 * Every HTTP request it opens is handed to [onConnection] (E3 connection log), redirect hops included.
 *
 * Mobile data: a download only runs on a metered network when the user said so for that start ([allowMetered]).
 * Otherwise it stops before connecting, or mid-file when Wi-Fi drops, and keeps the `.part` (a 3.7 GB file over
 * mobile data cost ~570 mAh on the Fold8, 2026-12-01).
 */
class ModelDownloader(
  private val appContext: Context,
  private val dir: File,
  private val scope: CoroutineScope,
  private val isMetered: () -> Boolean,
  private val onConnection: suspend (ConnectionRecord) -> Unit,
) {
  private val stateLock = Any()
  private val _state = MutableStateFlow<DownloadState?>(null)
  val state: StateFlow<DownloadState?> = _state.asStateFlow()
  private val _queued = MutableStateFlow<List<ModelChoice>>(emptyList())
  val queued: StateFlow<List<ModelChoice>> = _queued.asStateFlow()
  private val _errors = MutableStateFlow<Map<ModelChoice, String>>(emptyMap())
  val errors: StateFlow<Map<ModelChoice, String>> = _errors.asStateFlow()

  private val _busy = MutableStateFlow(false)
  /** True while a download runs or waits; [ModelDownloadService] stops itself when it turns false. */
  val busy: StateFlow<Boolean> = _busy.asStateFlow()
  private val _finishedChat = MutableStateFlow<ModelChoice?>(null)
  /** Last chat model that finished. [state] moves on to the next queued model at once, so its `done` can be missed. */
  val finishedChat: StateFlow<ModelChoice?> = _finishedChat.asStateFlow()

  private var activeChoice: ModelChoice? = null
  private var job: Job? = null
  /** Newest job per model, downloads and deletes alike. Each waits for the one before it, so only one touches the files. */
  private val lastJobByChoice = mutableMapOf<ModelChoice, Job>()
  private var queue = DownloadQueue()
  private val pausedChoices = mutableSetOf<ModelChoice>()

  fun file(choice: ModelChoice) = File(dir, choice.fileName)

  fun hasActiveOrQueued(): Boolean = synchronized(stateLock) {
    (activeChoice != null && job?.isActive == true) || !queue.isEmpty
  }

  /** Starts or resumes [choice], or enqueues it FIFO if another model is downloading. */
  fun start(choice: ModelChoice, allowMetered: Boolean = false): Boolean {
    synchronized(stateLock) {
      pausedChoices.remove(choice)
      _errors.update { it - choice }
      val currentJob = job
      if (activeChoice == choice && currentJob?.isActive == true && !currentJob.isCancelled) {
        return true
      }
      if (activeChoice != null && currentJob?.isActive == true && !currentJob.isCancelled) {
        queue = queue.enqueue(choice, allowMetered)
        _queued.value = queue.choices
      } else {
        startLocked(choice, allowMetered)
      }
    }
    syncService()
    return true
  }

  /** Pauses the running download (or only if [choice] matches when given), keeping its `.part`, and starts the next queued one. */
  fun pause(choice: ModelChoice? = null) {
    synchronized(stateLock) {
      val currentChoice = activeChoice ?: return
      if (choice != null && choice != currentChoice) return
      pausedChoices.add(currentChoice)
      runCatching { pausedMark(currentChoice).createNewFile() } // kept across restarts: a pause by the user stays a pause
      _state.value?.takeIf { it.choice == currentChoice && !it.done }?.let {
        _state.value = it.copy(paused = true)
      }
      val toCancel = job
      activeChoice = null
      job = null
      toCancel?.cancel()
      popAndStartNextLocked()
    }
    syncService()
  }

  /** Pauses any running download and clears pending queue items (used on FGS timeout). */
  fun pauseAll() {
    synchronized(stateLock) {
      queue = DownloadQueue()
      _queued.value = emptyList()
      val currentChoice = activeChoice ?: return@synchronized
      pausedChoices.add(currentChoice)
      _state.value?.takeIf { it.choice == currentChoice && !it.done }?.let {
        _state.value = it.copy(paused = true)
      }
      val toCancel = job
      activeChoice = null
      job = null
      toCancel?.cancel()
    }
    syncService()
  }

  /** Removes [choice] from the pending queue while keeping any `.part` on disk. */
  fun cancelQueued(choice: ModelChoice) {
    synchronized(stateLock) {
      queue = queue.remove(choice)
      _queued.value = queue.choices
    }
    syncService()
  }

  fun clearError(choice: ModelChoice? = null) {
    synchronized(stateLock) {
      if (choice != null) {
        _errors.update { it - choice }
        val cur = _state.value
        if (cur?.choice == choice && cur.error != null) {
          _state.value = if (cur.paused && cur.fraction > 0f) cur.copy(error = null) else null
        }
      } else {
        _errors.value = emptyMap()
        val cur = _state.value ?: return
        if (cur.error != null) {
          _state.value = if (cur.paused && cur.fraction > 0f) cur.copy(error = null) else null
        }
      }
    }
  }

  /** Cancels any active/queued download for [choice] and removes both the model file and its `.part`. */
  @OptIn(ExperimentalCoroutinesApi::class)
  suspend fun delete(choice: ModelChoice) {
    val deletion = synchronized(stateLock) {
      pausedChoices.remove(choice)
      _finishedChat.update { it.takeIf { done -> done != choice } }
      _errors.update { it - choice }
      queue = queue.remove(choice)
      _queued.value = queue.choices
      if (_state.value?.choice == choice) _state.value = null
      val previous = lastJobByChoice[choice]
      if (activeChoice == choice) {
        job?.cancel()
        activeChoice = null
        job = null
      }
      // on the app scope: closing the screen that asked must not leave the files or a waiting queue behind
      scope.launch(Dispatchers.IO, CoroutineStart.ATOMIC) {
        val selfJob = coroutineContext[Job]!!
        try {
          withContext(NonCancellable) { previous?.join() }
          file(choice).delete()
          partOf(choice).delete()
          pausedMark(choice).delete()
        } finally {
          onJobFinished(choice, selfJob, isDelete = true)
        }
      }.also { lastJobByChoice[choice] = it }
    }
    deletion.join()
  }

  /** App start after onboarding: continue a download the process lost, on Wi-Fi only. No-op when nothing was started. */
  fun resumeIfPartial(choice: ModelChoice) {
    synchronized(stateLock) {
      if (_state.value?.choice == choice && _state.value?.paused == true) return
      if (choice in pausedChoices || isMetered()) return
      if (activeChoice == choice && job?.isActive == true && job?.isCancelled == false) return
    }
    scope.launch(Dispatchers.IO) {
      // check and start under one lock: a pause in between must win
      synchronized(stateLock) {
        val isPaused = (_state.value?.choice == choice && _state.value?.paused == true) || choice in pausedChoices
        if (isPaused || choice in lastJobByChoice || pausedMark(choice).exists()) return@launch // a job still there may be its delete
        if (!file(choice).exists() && partOf(choice).exists()) start(choice)
      }
    }
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  private fun startLocked(choice: ModelChoice, allowMetered: Boolean) {
    queue = queue.remove(choice)
    _queued.value = queue.choices
    pausedMark(choice).delete()
    val previousSameChoice = lastJobByChoice[choice]
    val current = _state.value
    val initialFraction = if (current?.choice == choice && !current.done) current.fraction else partFraction(choice)
    activeChoice = choice
    _state.value = DownloadState(choice, initialFraction, paused = false, error = null)
    // ATOMIC: a job cancelled before it ran must still wait its turn, or the next one would skip ahead
    val launched = scope.launch(Dispatchers.IO, CoroutineStart.ATOMIC) {
      val selfJob = coroutineContext[Job]!!
      try {
        // a paused job may still be writing its last chunk: never two writers on the .part file, even if this one is paused too
        withContext(NonCancellable) { previousSameChoice?.join() }
        coroutineContext.ensureActive()
        download(choice, allowMetered, selfJob)
      } catch (e: CancellationException) {
        synchronized(stateLock) {
          if (job === selfJob) {
            _state.value = _state.value?.takeIf { it.choice == choice && !it.done }?.copy(paused = true) ?: _state.value
          }
        }
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "model download stopped", e)
        val have = partOf(choice).takeIf { it.exists() }?.length() ?: 0L
        if (have <= 0L) partOf(choice).delete()
        val fraction = if (have > 0L) DownloadResume.fraction(have, choice.bytes) else 0f
        val errText = e.message ?: e.javaClass.simpleName
        synchronized(stateLock) {
          _errors.update { it + (choice to errText) }
          if (job === selfJob) {
            _state.value = DownloadState(
              choice = choice,
              fraction = fraction,
              paused = have > 0L,
              error = errText,
            )
          }
        }
      } finally {
        withContext(NonCancellable) {
          onJobFinished(choice, selfJob)
        }
      }
    }
    job = launched
    lastJobByChoice[choice] = launched
  }

  private fun popAndStartNextLocked() {
    val (nextItem, restQueue) = queue.next()
    queue = restQueue
    _queued.value = queue.choices
    if (nextItem != null) {
      pausedChoices.remove(nextItem.choice)
      _errors.update { it - nextItem.choice }
      startLocked(nextItem.choice, nextItem.allowMetered)
    }
  }

  private fun onJobFinished(choice: ModelChoice, selfJob: Job, isDelete: Boolean = false) {
    synchronized(stateLock) {
      if (lastJobByChoice[choice] === selfJob) {
        lastJobByChoice.remove(choice)
      }
      if (job === selfJob || (isDelete && job == null)) {
        activeChoice = null
        job = null
        popAndStartNextLocked()
      }
    }
    syncService()
  }

  private fun syncService() {
    val isBusy = synchronized(stateLock) { hasActiveOrQueued().also { _busy.value = it } }
    // never stopService() here: stopping before onStartCommand ran crashes the app, so the service watches [busy]
    if (!isBusy) return
    try {
      ContextCompat.startForegroundService(appContext, ModelDownloadService.startIntent(appContext))
    } catch (_: ForegroundServiceStartNotAllowedException) {
      // Background restriction: download continues on the app scope without foreground service.
    } catch (_: IllegalStateException) {
      // App backgrounded before service start: download continues on the app scope.
    } catch (_: SecurityException) {
      // Ignore safely so the download still proceeds.
    }
  }

  private fun updateStateIfActive(choice: ModelChoice, selfJob: Job?, next: DownloadState) {
    synchronized(stateLock) {
      if (job === selfJob && activeChoice == choice) {
        _state.value = next
      }
    }
  }

  private suspend fun download(choice: ModelChoice, allowMetered: Boolean, selfJob: Job?) {
    val out = file(choice)
    val part = partOf(choice)
    if (out.exists()) return finished(choice, selfJob)
    if (!allowMetered && isMetered()) throw IOException(WAIT_WIFI)
    dir.mkdirs()
    // one retry from zero when the partial file turns out to belong to another version of the file
    repeat(2) {
      val have = if (part.exists()) part.length() else 0L
      updateStateIfActive(choice, selfJob, DownloadState(choice, DownloadResume.fraction(have, choice.bytes), paused = false))
      val needed = (choice.bytes - have).coerceAtLeast(0L)
      if (dir.usableSpace < needed) throw IOException("พื้นที่ไม่พอ ต้องว่างอีก ${needed / 1_000_000_000 + 1} GB")
      val conn = URL(choice.url).openConnection() as HttpURLConnection
      val startedAt = System.currentTimeMillis()
      var received = 0L
      var result = FAILED
      try {
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
        val decision = DownloadResume.decide(
          DownloadResponseInput(have, conn.responseCode, conn.contentLengthLong, conn.getHeaderField("Content-Range")),
        )
        val finalUrl = conn.url.toString()
        if (finalUrl != choice.url) log(startedAt, choice.url, null, "ส่งต่อไปที่ ${ConnectionRecord.hostAndPath(finalUrl).first}")
        when (decision) {
          is ResumeDecision.Complete -> {
            rename(choice, part, out, selfJob)
            result = OK
            return
          }
          is ResumeDecision.StartOver -> {
            part.delete()
            result = "ไฟล์ในเครื่องไม่ตรง เริ่มใหม่"
          }
          is ResumeDecision.Failed -> {
            result = "$FAILED (HTTP ${decision.status})"
            throw IOException("HTTP ${decision.status}")
          }
          is ResumeDecision.Write -> {
            write(choice, conn, part, decision, allowMetered, selfJob) { received += it }
            if (!DownloadResume.isComplete(part.length(), decision.totalBytes)) throw IOException("ไฟล์ไม่ครบ")
            rename(choice, part, out, selfJob)
            result = OK
            return
          }
        }
      } catch (e: CancellationException) {
        result = "หยุดไว้"
        throw e
      } catch (e: Exception) {
        if (result == FAILED) result = "$FAILED (${e.javaClass.simpleName})" // class name only: messages can hold a URL
        throw e
      } finally {
        conn.disconnect()
        log(startedAt, conn.url.toString(), received, result)
      }
    }
    throw IOException("เซิร์ฟเวอร์ส่งไฟล์ไม่ตรงกัน")
  }

  /** Records one connection; runs even while the job is being cancelled (pause), and never fails the download. */
  private suspend fun log(atMs: Long, url: String, bytesIn: Long?, result: String) = withContext(NonCancellable) {
    try {
      onConnection(ConnectionRecord.of(atMs, url, ConnectionPurpose.MODEL_DOWNLOAD, bytesIn, null, result))
    } catch (e: Exception) {
      Log.w(TAG, "connection log write failed: ${e.javaClass.simpleName}")
    }
  }

  private suspend fun write(
    choice: ModelChoice,
    conn: HttpURLConnection,
    part: File,
    decision: ResumeDecision.Write,
    allowMetered: Boolean,
    selfJob: Job?,
    onBytes: (Int) -> Unit,
  ) {
    var have = decision.fromByte
    var lastReported = -1
    var chunks = 0
    conn.inputStream.use { input ->
      FileOutputStream(part, decision.fromByte > 0).use { output ->
        val buf = ByteArray(BUFFER)
        while (true) {
          coroutineContext.ensureActive() // pause
          val n = input.read(buf)
          if (n < 0) break
          output.write(buf, 0, n)
          have += n
          onBytes(n)
          // ponytail: polls every ~16 MB instead of a NetworkCallback; at most 16 MB more leaks onto mobile data
          if (!allowMetered && ++chunks % NETWORK_CHECK_CHUNKS == 0 && isMetered()) throw IOException(WAIT_WIFI)
          coroutineContext.ensureActive()
          val fraction = DownloadResume.fraction(have, decision.totalBytes)
          val permille = (fraction * 1000).toInt()
          if (permille != lastReported) {
            lastReported = permille
            updateStateIfActive(choice, selfJob, DownloadState(choice, fraction, paused = false))
          }
        }
      }
    }
  }

  private fun rename(choice: ModelChoice, part: File, out: File, selfJob: Job?) {
    if (!part.renameTo(out)) throw IOException("rename failed")
    finished(choice, selfJob)
  }

  private fun finished(choice: ModelChoice, selfJob: Job?) {
    synchronized(stateLock) {
      _errors.update { it - choice }
      if (choice.kind == ModelKind.CHAT) _finishedChat.value = choice
      if (job === selfJob && activeChoice == choice) {
        _state.value = DownloadState(choice, 1f, paused = false, done = true)
      }
    }
  }

  private fun partFraction(choice: ModelChoice): Float {
    val have = partOf(choice).takeIf { it.exists() }?.length() ?: 0L
    return if (have > 0L) DownloadResume.fraction(have, choice.bytes) else 0f
  }

  private fun pausedMark(choice: ModelChoice) = File(dir, choice.fileName + ".paused")

  private fun partOf(choice: ModelChoice) = File(dir, choice.fileName + ".part")

  private companion object {
    const val TAG = "HakuModel"
    const val OK = "สำเร็จ"
    const val FAILED = "ไม่สำเร็จ"
    const val TIMEOUT_MS = 30_000
    const val BUFFER = 256 * 1024
    const val NETWORK_CHECK_CHUNKS = 64
    const val WAIT_WIFI = "ไม่ได้ต่อ Wi-Fi หยุดรอไว้ก่อน กดโหลดต่อเมื่อต่อ Wi-Fi แล้ว"
  }
}
