package com.bbpillow.haku.platform.voice

import android.Manifest
import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.BuildConfig
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.platform.LiteRtLocalModel
import com.bbpillow.haku.platform.SharedEngines
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.meeting.MeetingPhase
import com.bbpillow.haku.surface.meeting.MeetingRecorderUiState
import com.bbpillow.haku.surface.meeting.formatMeetingDuration
import com.bbpillow.haku.thinking.GenerateEvent
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.voice.MeetingFailureReason
import com.bbpillow.haku.voice.MeetingPageBuilder
import com.bbpillow.haku.voice.MeetingPageSaver
import com.bbpillow.haku.voice.MeetingPipeline
import com.bbpillow.haku.voice.MeetingPipelineInput
import com.bbpillow.haku.voice.MeetingPipelineOutput
import com.bbpillow.haku.voice.MeetingProgressEvent
import com.bbpillow.haku.voice.PcmSampleSource
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Microphone foreground service that streams 16 kHz mono 16-bit PCM directly to disk and then runs
 * on-device Gemma transcription, summarization, and [MeetingPageSaver] persistence before stopping.
 */
class MeetingRecorderService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private var activeJob: Job? = null
  private var latestStartId = 0

  private val wakeLockLock = Any()
  private var wakeLock: PowerManager.WakeLock? = null

  @Volatile private var lastOngoingNotification: Notification? = null

  /** A start/retry that arrived while the previous job was tearing down; main thread only. */
  private var queuedAction: String? = null

  private val recordingStopRequested = AtomicBoolean(false)
  private val cancelRequested = AtomicBoolean(false)
  @Volatile private var inProcessing = false
  @Volatile private var activeClient: LocalModelClient? = null

  private val graph: AppGraph get() = (application as HakuApplication).graph
  private val controller: MeetingRecorderController get() = graph.meetingRecorder

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    latestStartId = startId
    when (intent?.action) {
      ACTION_START -> {
        ensureChannels()
        if (activeJob?.isActive == true) {
          val notif = lastOngoingNotification ?: buildOngoingNotification("กำลังอัดประชุม…", 0, 0, indeterminate = false)
          startForegroundWithMic(notif, controller.currentEpoch(), startId)
          // the old job already published its final state and is only tearing down: run this right after it
          if (controller.isSettled()) queuedAction = ACTION_START
          return START_NOT_STICKY
        }
        val epoch = controller.currentEpoch()
        recordingStopRequested.set(false)
        cancelRequested.set(false)
        val notif = buildOngoingNotification("กำลังเริ่มอัดประชุม…", 0, 0, indeterminate = false)
        if (!startForegroundWithMic(notif, epoch, startId)) return START_NOT_STICKY
        val previousJob = activeJob
        activeJob = serviceScope.launch { runRecordThenProcess(epoch, previousJob) }
      }
      ACTION_STOP_AND_PROCESS -> {
        if (activeJob?.isActive == true) {
          recordingStopRequested.set(true)
        } else {
          controller.reconcileLostJob()
          stopSelf(startId)
        }
      }
      ACTION_CANCEL -> {
        queuedAction = null
        cancelRequested.set(true)
        recordingStopRequested.set(true)
        activeClient?.cancel()
        if (activeJob?.isActive != true) {
          val epoch = controller.currentEpoch()
          controller.deletePendingFilesIfEpoch(epoch)
          controller.setState(epoch, MeetingRecorderUiState())
          stopForegroundSafely()
          stopSelf(startId)
        } else if (inProcessing) {
          activeJob?.cancel()
        }
      }
      ACTION_RETRY -> {
        ensureChannels()
        if (activeJob?.isActive == true) {
          val notif = lastOngoingNotification ?: buildOngoingNotification("กำลังเตรียมโมเดล AI ในเครื่อง…", 0, 0, indeterminate = true)
          startForegroundWithMic(notif, controller.currentEpoch(), startId)
          if (controller.isSettled()) queuedAction = ACTION_RETRY
          return START_NOT_STICKY
        }
        val epoch = controller.currentEpoch()
        recordingStopRequested.set(false)
        cancelRequested.set(false)
        val notif = buildOngoingNotification("กำลังเตรียมโมเดล AI ในเครื่อง…", 0, 0, indeterminate = true)
        if (!startForegroundWithMic(notif, epoch, startId)) return START_NOT_STICKY
        val previousJob = activeJob
        activeJob = serviceScope.launch { runProcessPending(epoch, previousJob) }
      }
      else -> {
        if (activeJob?.isActive != true) stopSelf(startId)
      }
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    serviceScope.cancel()
    releaseWakeLock()
    stopForegroundSafely()
    super.onDestroy()
  }

  private fun startForegroundWithMic(notification: Notification, epoch: Long, startId: Int): Boolean = try {
    ServiceCompat.startForeground(this, FG_NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    true
  } catch (_: ForegroundServiceStartNotAllowedException) {
    val hasPending = controller.hasPendingPcm()
    controller.setState(
      epoch,
      MeetingRecorderUiState(
        phase = MeetingPhase.FAILED,
        errorMessage = "ไม่สามารถเริ่มทำงานในพื้นหลังได้ กรุณาเปิดแอปแล้วลองอีกครั้ง",
        canRetry = hasPending,
        hasPendingRecording = hasPending,
      ),
    )
    stopSelf(startId)
    false
  } catch (_: SecurityException) {
    val hasPending = controller.hasPendingPcm()
    controller.setState(
      epoch,
      MeetingRecorderUiState(
        phase = MeetingPhase.FAILED,
        errorMessage = "ต้องอนุญาตไมโครโฟนก่อนจึงจะดำเนินการได้",
        canRetry = hasPending,
        hasPendingRecording = hasPending,
      ),
    )
    stopSelf(startId)
    false
  }

  private suspend fun runRecordThenProcess(epoch: Long, previousJob: Job?) {
    previousJob?.join()
    acquireWakeLock()
    try {
      val startedUtcMs = System.currentTimeMillis()
      val recorded = recordToDisk(epoch, startedUtcMs)
      if (!recorded) {
        if (cancelRequested.get() && controller.isCurrentEpoch(epoch)) {
          controller.deletePendingFilesIfEpoch(epoch)
          controller.setState(epoch, MeetingRecorderUiState())
        }
        return
      }
      processPending(epoch, startedUtcMs)
    } catch (ce: CancellationException) {
      if (cancelRequested.get() && controller.isCurrentEpoch(epoch)) {
        withContext(NonCancellable) {
          controller.deletePendingFilesIfEpoch(epoch)
          controller.setState(epoch, MeetingRecorderUiState())
        }
      }
      throw ce
    } catch (e: OutOfMemoryError) {
      handleFailure(epoch, e)
    } catch (e: Exception) {
      handleFailure(epoch, e)
    } finally {
      teardownIfOwner()
    }
  }

  private suspend fun runProcessPending(epoch: Long, previousJob: Job?) {
    previousJob?.join()
    acquireWakeLock()
    try {
      val startedUtcMs = readStartedUtcMs()
      processPending(epoch, startedUtcMs)
    } catch (ce: CancellationException) {
      if (cancelRequested.get() && controller.isCurrentEpoch(epoch)) {
        withContext(NonCancellable) {
          controller.deletePendingFilesIfEpoch(epoch)
          controller.setState(epoch, MeetingRecorderUiState())
        }
      }
      throw ce
    } catch (e: OutOfMemoryError) {
      handleFailure(epoch, e)
    } catch (e: Exception) {
      handleFailure(epoch, e)
    } finally {
      teardownIfOwner()
    }
  }

  private suspend fun teardownIfOwner() {
    val selfJob = currentCoroutineContext()[Job]
    withContext(Dispatchers.Main.immediate + NonCancellable) {
      if (activeJob === selfJob) {
        activeJob = null
        val next = queuedAction
        queuedAction = null
        if (next != null) {
          onStartCommand(Intent(this@MeetingRecorderService, MeetingRecorderService::class.java).setAction(next), 0, latestStartId)
          return@withContext
        }
        releaseWakeLock()
        stopForegroundSafely()
        stopSelf(latestStartId)
      }
    }
  }

  @SuppressLint("MissingPermission") // checked explicitly right before AudioRecord construction
  private suspend fun recordToDisk(epoch: Long, startedUtcMs: Long): Boolean {
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
      throw MeetingUserException("ต้องอนุญาตไมโครโฟนก่อนจึงจะอัดประชุมได้")
    }
    if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) return false

    val minBuf = AudioRecord.getMinBufferSize(
      MeetingPipeline.SAMPLE_RATE,
      AudioFormat.CHANNEL_IN_MONO,
      AudioFormat.ENCODING_PCM_16BIT,
    )
    if (minBuf <= 0) throw MeetingUserException("ไม่สามารถเปิดไมโครโฟนได้")
    // Keep buffer even-sized for 16-bit samples and responsive to stop/cancel (~128 ms max read block).
    val bufSize = (maxOf(minBuf, MIN_RECORD_BUFFER_BYTES) + 1) and 1.inv()

    val recorder = AudioRecord(
      MediaRecorder.AudioSource.MIC,
      MeetingPipeline.SAMPLE_RATE,
      AudioFormat.CHANNEL_IN_MONO,
      AudioFormat.ENCODING_PCM_16BIT,
      bufSize,
    )
    if (recorder.state != AudioRecord.STATE_INITIALIZED) {
      runCatching { recorder.release() }
      throw MeetingUserException("ไม่สามารถเริ่มอัดเสียงจากไมโครโฟนได้")
    }

    var out: BufferedOutputStream? = null
    try {
      out = withContext(Dispatchers.IO) { controller.openRecordingOutput(epoch, startedUtcMs) }
      if (out == null || !controller.isCurrentEpoch(epoch)) return false

      val startElapsedMs = SystemClock.elapsedRealtime()
      controller.setState(epoch, MeetingRecorderUiState(phase = MeetingPhase.RECORDING, elapsedSec = 0L))
      if (!controller.isCurrentEpoch(epoch)) return false
      postOngoingNotification("กำลังอัดประชุม · ${formatMeetingDuration(0L)}", 0, 0, indeterminate = false)

      recorder.startRecording()
      coroutineScope {
        val ticker = launch {
          while (isActive && !recordingStopRequested.get() && controller.isCurrentEpoch(epoch)) {
            delay(TICK_INTERVAL_MS)
            if (recordingStopRequested.get() || !controller.isCurrentEpoch(epoch)) break
            val elapsedSec = ((SystemClock.elapsedRealtime() - startElapsedMs) / 1000L).coerceAtLeast(0L)
            controller.updateState(epoch) { current ->
              if (current.phase == MeetingPhase.RECORDING) current.copy(elapsedSec = elapsedSec) else current
            }
            if (controller.isCurrentEpoch(epoch)) {
              postOngoingNotification(
                title = "กำลังอัดประชุม · ${formatMeetingDuration(elapsedSec)}",
                done = 0,
                total = 0,
                indeterminate = false,
              )
            }
          }
        }
        try {
          withContext(Dispatchers.IO) {
            val buffer = ByteArray(bufSize)
            while (isActive && !recordingStopRequested.get() && controller.isCurrentEpoch(epoch)) {
              val read = recorder.read(buffer, 0, buffer.size)
              if (read > 0) {
                out.write(buffer, 0, read)
              } else if (read < 0) {
                throw MeetingUserException("การอัดเสียงขัดข้อง กรุณาลองใหม่อีกครั้ง")
              }
            }
            out.flush()
          }
        } finally {
          ticker.cancelAndJoin()
        }
      }
      return !cancelRequested.get() && controller.isCurrentEpoch(epoch)
    } finally {
      runCatching { out?.close() }
      runCatching {
        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
      }
      runCatching { recorder.release() }
    }
  }

  private suspend fun processPending(epoch: Long, startedUtcMs: Long) {
    if (cancelRequested.get()) throw CancellationException("cancelled by user")
    if (!controller.isCurrentEpoch(epoch)) return
    inProcessing = true
    acquireWakeLock() // a long recording may have used most of the first timeout
    val pcmFile = controller.pendingPcmFile()
    val hasAudio = withContext(Dispatchers.IO) { pcmFile.isFile && pcmFile.length() >= 2L }
    if (!hasAudio) {
      inProcessing = false
      if (cancelRequested.get() && controller.isCurrentEpoch(epoch)) {
        controller.deletePendingFilesIfEpoch(epoch)
        controller.setState(epoch, MeetingRecorderUiState())
      } else if (controller.isCurrentEpoch(epoch)) {
        controller.deletePendingFilesIfEpoch(epoch)
        controller.setState(
          epoch,
          MeetingRecorderUiState(
            phase = MeetingPhase.FAILED,
            errorMessage = "ไม่พบเสียงที่บันทึกไว้",
            canRetry = false,
            hasPendingRecording = false,
          ),
        )
      }
      return
    }

    updatePhaseState(
      epoch = epoch,
      state = MeetingRecorderUiState(phase = MeetingPhase.LOADING_MODEL, hasPendingRecording = true),
      title = "กำลังเตรียมไฟล์เสียง…",
      done = 0,
      total = 0,
      indeterminate = true,
    )

    val source = FilePcmSampleSource(pcmFile)

    var client: LocalModelClient? = null
    var lastTotalClips = 0
    var hadSpeechSpans = false
    val output = try {
      val pipeline = MeetingPipeline(
        transcribe = { wav ->
          if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) {
            throw CancellationException("cancelled by user")
          }
          val modelClient = checkNotNull(client) { "audio model not loaded" }
          generateWithTimeout(modelClient, GenerateInput(MeetingPipeline.TRANSCRIBE_PROMPT, audio = wav)).also {
            if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) {
              throw CancellationException("cancelled by user")
            }
          }
        },
        generateText = { prompt ->
          if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) {
            throw CancellationException("cancelled by user")
          }
          val modelClient = checkNotNull(client) { "audio model not loaded" }
          generateWithTimeout(modelClient, GenerateInput(prompt)).also {
            if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) {
              throw CancellationException("cancelled by user")
            }
          }
        },
        newBlockId = { UUID.randomUUID().toString() },
        onBeforeTranscribe = {
          if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) {
            throw CancellationException("cancelled by user")
          }
          hadSpeechSpans = true
          updatePhaseState(
            epoch = epoch,
            state = MeetingRecorderUiState(phase = MeetingPhase.LOADING_MODEL, hasPendingRecording = true),
            title = "กำลังเตรียมโมเดล AI ในเครื่อง…",
            done = 0,
            total = 0,
            indeterminate = true,
          )
          val opened = openAudioClient()
          client = opened
          activeClient = opened
          if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) {
            throw CancellationException("cancelled by user")
          }
        },
      )

      pipeline.run(
        input = MeetingPipelineInput(
          source = source,
          sampleRate = MeetingPipeline.SAMPLE_RATE,
          startedUtcMs = startedUtcMs,
          tzOffsetMinutes = graph.tzOffsetMinutes,
          pageId = UUID.randomUUID().toString(),
          categoryId = null,
          createdUtcMs = System.currentTimeMillis(),
        ),
        onProgress = { event ->
          if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) {
            throw CancellationException("cancelled by user")
          }
          when (event) {
            MeetingProgressEvent.Chunking -> {
              updatePhaseState(
                epoch = epoch,
                state = MeetingRecorderUiState(phase = MeetingPhase.LOADING_MODEL, hasPendingRecording = true),
                title = "กำลังเตรียมไฟล์เสียง…",
                done = 0,
                total = 0,
                indeterminate = true,
              )
            }
            is MeetingProgressEvent.Transcribing -> {
              lastTotalClips = event.total
              updatePhaseState(
                epoch = epoch,
                state = MeetingRecorderUiState(
                  phase = MeetingPhase.TRANSCRIBING,
                  doneClips = event.done,
                  totalClips = event.total,
                  hasPendingRecording = true,
                ),
                title = "กำลังถอดความ ${event.done}/${event.total} ช่วง…",
                done = event.done,
                total = event.total,
                indeterminate = event.total <= 0,
              )
            }
            MeetingProgressEvent.Summarizing -> {
              updatePhaseState(
                epoch = epoch,
                state = MeetingRecorderUiState(
                  phase = MeetingPhase.SUMMARIZING,
                  doneClips = lastTotalClips,
                  totalClips = lastTotalClips,
                  hasPendingRecording = true,
                ),
                title = "กำลังสรุปใจความสำคัญ…",
                done = 0,
                total = 0,
                indeterminate = true,
              )
            }
          }
        },
      )
    } finally {
      withContext(NonCancellable) {
        try {
          activeClient = null
          runCatching { client?.unload() }
        } finally {
          controller.setAudioModelBusy(false)
          inProcessing = false
        }
      }
    }

    currentCoroutineContext().ensureActive()
    if (cancelRequested.get()) throw CancellationException("cancelled by user")
    if (!controller.isCurrentEpoch(epoch)) return

    when (output) {
      MeetingPipelineOutput.NoSpeech -> {
        if (hadSpeechSpans) {
          val message = "ถอดความไม่สำเร็จทุกช่วง กรุณาลองใหม่อีกครั้ง"
          val hasPending = controller.hasPendingPcm()
          controller.setState(
            epoch,
            MeetingRecorderUiState(
              phase = MeetingPhase.FAILED,
              errorMessage = message,
              canRetry = hasPending,
              hasPendingRecording = hasPending,
            ),
          )
          postResultNotification(
            epoch = epoch,
            title = "ถอดความประชุมไม่สำเร็จ",
            text = message,
            intent = MainActivity.meetingIntent(this),
          )
        } else {
          controller.deletePendingFilesIfEpoch(epoch)
          val message = "ไม่พบเสียงพูดในการบันทึก ลบไฟล์เสียงแล้ว"
          controller.setState(
            epoch,
            MeetingRecorderUiState(
              phase = MeetingPhase.FAILED,
              errorMessage = message,
              canRetry = false,
              hasPendingRecording = false,
            ),
          )
          postResultNotification(
            epoch = epoch,
            title = "ไม่พบเสียงพูดในการบันทึก",
            text = "ลบไฟล์เสียงแล้ว",
            intent = MainActivity.meetingIntent(this),
          )
        }
      }
      is MeetingPipelineOutput.Failed -> {
        val message = when (output.reason) {
          MeetingFailureReason.ALL_CLIPS_FAILED -> "ถอดความไม่สำเร็จทุกช่วง กรุณาลองใหม่อีกครั้ง"
        }
        controller.setState(
          epoch,
          MeetingRecorderUiState(
            phase = MeetingPhase.FAILED,
            errorMessage = message,
            canRetry = true,
            hasPendingRecording = true,
          ),
        )
        postResultNotification(
          epoch = epoch,
          title = "ถอดความประชุมไม่สำเร็จ",
          text = message,
          intent = MainActivity.meetingIntent(this),
        )
      }
      is MeetingPipelineOutput.SavedDraft -> {
        updatePhaseState(
          epoch = epoch,
          state = MeetingRecorderUiState(
            phase = MeetingPhase.SAVING,
            doneClips = output.totalClips,
            totalClips = output.totalClips,
            failedClips = output.failedClips,
            hasPendingRecording = true,
          ),
          title = "กำลังบันทึกหน้าประชุม…",
          done = 0,
          total = 0,
          indeterminate = true,
        )
        val savedPage = graph.io {
          if (cancelRequested.get() || !controller.isCurrentEpoch(epoch)) return@io null
          MeetingPageSaver.save(
            pages = pages,
            indexer = pageIndexer,
            draft = output,
            nowUtcMs = System.currentTimeMillis(),
            newId = { UUID.randomUUID().toString() },
          )
        } ?: run {
          if (cancelRequested.get() && controller.isCurrentEpoch(epoch)) {
            controller.deletePendingFilesIfEpoch(epoch)
            controller.setState(epoch, MeetingRecorderUiState())
          }
          return
        }
        if (cancelRequested.get() && controller.isCurrentEpoch(epoch)) {
          // Save already committed; still delete pending audio as requested.
          controller.deletePendingFilesIfEpoch(epoch)
          controller.setState(epoch, MeetingRecorderUiState())
          return
        }
        if (!controller.isCurrentEpoch(epoch)) return
        // Delete temporary audio only after PageStore + PageIndexer persistence succeeds.
        controller.deletePendingFilesIfEpoch(epoch)
        controller.setState(
          epoch,
          MeetingRecorderUiState(
            phase = MeetingPhase.DONE,
            doneClips = output.totalClips,
            totalClips = output.totalClips,
            failedClips = output.failedClips,
            savedPageId = savedPage.id,
            savedTitle = savedPage.title,
            hasPendingRecording = false,
            canRetry = false,
          ),
        )
        postResultNotification(
          epoch = epoch,
          title = "บันทึกหน้าประชุมแล้ว",
          text = "แตะเพื่อเปิดหน้าประชุม",
          intent = MainActivity.pageIntent(this, savedPage.id),
        )
      }
    }
  }

  private suspend fun openAudioClient(): LocalModelClient {
    controller.setAudioModelBusy(true)
    try {
      graph.warmth.stop()
      val released = withTimeoutOrNull(WAIT_ENGINE_MS) {
        while (!SharedEngines.noneOpen()) delay(ENGINE_POLL_MS)
        true
      } ?: false
      if (!released) {
        throw MeetingUserException("โมเดลแชทยังไม่ปิดการทำงาน กรุณาลองใหม่อีกครั้ง")
      }
      val baseConfig = graph.modelConfig()
        ?: throw MeetingUserException("ยังไม่มีโมเดล AI ในเครื่อง กรุณาดาวน์โหลด Gemma ในตั้งค่า → จัดการโมเดลก่อน")
      val config = baseConfig.copy(
        audio = true,
        vision = false,
        speculativeDecoding = false,
        maxTokens = maxOf(baseConfig.maxTokens, MeetingPipeline.MIN_TOKENS),
        temperature = MeetingPipeline.TEMPERATURE,
      )
      val client = LocalModelClient(LiteRtLocalModel())
      try {
        client.load(config)
      } catch (ce: CancellationException) {
        withContext(NonCancellable) { runCatching { client.unload() } }
        throw ce
      } catch (e: Exception) {
        withContext(NonCancellable) { runCatching { client.unload() } }
        throw e
      }
      return client
    } catch (t: Throwable) {
      controller.setAudioModelBusy(false)
      throw t
    }
  }

  private suspend fun generateWithTimeout(client: LocalModelClient, input: GenerateInput): String = try {
    withTimeout(CLIP_TIMEOUT_MS) {
      client.generate(input).filterIsInstance<GenerateEvent.Finished>().first().output.text.trim()
    }
  } catch (_: TimeoutCancellationException) {
    throw IllegalStateException("timeout")
  }

  private fun handleFailure(epoch: Long, t: Throwable) {
    if (BuildConfig.DEBUG) Log.e(TAG, "meeting recorder failed", t)
    else Log.e(TAG, "meeting recorder failed: ${t::class.simpleName}")
    if (!controller.isCurrentEpoch(epoch)) return
    if (cancelRequested.get()) {
      controller.deletePendingFilesIfEpoch(epoch)
      controller.setState(epoch, MeetingRecorderUiState())
      return
    }
    val hasPending = controller.hasPendingPcm()
    val message = when (t) {
      is MeetingUserException -> t.message
      is OutOfMemoryError -> "หน่วยความจำไม่พอสำหรับการถอดความ ไฟล์เสียงยังเก็บไว้ ลองปิดแอปอื่นแล้วลองใหม่"
      else -> "ถอดความประชุมไม่สำเร็จ กรุณาลองใหม่อีกครั้ง"
    }
    controller.setState(
      epoch,
      MeetingRecorderUiState(
        phase = MeetingPhase.FAILED,
        errorMessage = message,
        canRetry = hasPending,
        hasPendingRecording = hasPending,
      ),
    )
    postResultNotification(
      epoch = epoch,
      title = "ถอดความประชุมไม่สำเร็จ",
      text = message,
      intent = MainActivity.meetingIntent(this),
    )
  }

  private suspend fun readStartedUtcMs(): Long = withContext(Dispatchers.IO) {
    controller.pendingMetaFile().takeIf { it.isFile }?.runCatching { readText(Charsets.UTF_8).trim().toLongOrNull() }?.getOrNull()
      ?: controller.pendingPcmFile().takeIf { it.isFile }?.lastModified()?.takeIf { it > 0L }
      ?: System.currentTimeMillis()
  }

  private fun updatePhaseState(
    epoch: Long,
    state: MeetingRecorderUiState,
    title: String,
    done: Int,
    total: Int,
    indeterminate: Boolean,
  ) {
    controller.setState(epoch, state)
    if (controller.isCurrentEpoch(epoch)) {
      postOngoingNotification(title, done, total, indeterminate)
    }
  }

  private fun acquireWakeLock() {
    synchronized(wakeLockLock) {
      wakeLock?.takeIf { it.isHeld }?.let { it.acquire(WAKE_LOCK_TIMEOUT_MS); return } // renew the timeout for the next phase
      val pm = getSystemService(PowerManager::class.java) ?: return
      wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
        setReferenceCounted(false)
        acquire(WAKE_LOCK_TIMEOUT_MS)
      }
    }
  }

  private fun releaseWakeLock() {
    synchronized(wakeLockLock) {
      wakeLock?.let { wl -> runCatching { if (wl.isHeld) wl.release() } }
      wakeLock = null
    }
  }

  private fun stopForegroundSafely() {
    runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
  }

  private fun ensureChannels() {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, CHANNEL_ONGOING_NAME, NotificationManager.IMPORTANCE_LOW).apply {
        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
      },
    )
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_RESULT_ID, CHANNEL_RESULT_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
      },
    )
  }

  @SuppressLint("MissingPermission") // guarded by NotifyAccess.canPost
  private fun postOngoingNotification(title: String, done: Int, total: Int, indeterminate: Boolean) {
    if (!NotifyAccess.canPost(this, CHANNEL_ID)) return
    NotificationManagerCompat.from(this).notify(
      FG_NOTIF_ID,
      buildOngoingNotification(title, done, total, indeterminate),
    )
  }

  @SuppressLint("MissingPermission") // guarded by NotifyAccess.canPost
  private fun postResultNotification(epoch: Long, title: String, text: String, intent: Intent) {
    if (!controller.isCurrentEpoch(epoch) || !NotifyAccess.canPost(this, CHANNEL_RESULT_ID)) return
    val open = PendingIntent.getActivity(
      this,
      RESULT_NOTIF_ID,
      intent,
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(this, CHANNEL_RESULT_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(PUBLIC_TEXT)
      .build()
    val notification = NotificationCompat.Builder(this, CHANNEL_RESULT_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(title)
      .setContentText(text)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .setAutoCancel(true)
      .build()
    NotificationManagerCompat.from(this).notify(RESULT_NOTIF_ID, notification)
  }

  private fun buildOngoingNotification(
    title: String,
    done: Int,
    total: Int,
    indeterminate: Boolean,
  ): Notification {
    val open = PendingIntent.getActivity(
      this,
      FG_NOTIF_ID,
      MainActivity.meetingIntent(this),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(PUBLIC_TEXT)
      .build()
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(title)
      .apply {
        if (indeterminate || total > 0) setProgress(total, done, indeterminate)
      }
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .build()
      .also { lastOngoingNotification = it }
  }

  private class FilePcmSampleSource(private val file: File) : PcmSampleSource {
    override val sampleCount: Long = file.length() / 2L

    override suspend fun read(startSample: Long, maxSamples: Int): ShortArray = withContext(Dispatchers.IO) {
      if (maxSamples <= 0 || startSample < 0L) return@withContext ShortArray(0)
      val available = (sampleCount - startSample).coerceAtLeast(0L)
      val count = minOf(maxSamples.toLong(), available).toInt()
      if (count <= 0) return@withContext ShortArray(0)

      val out = ShortArray(count)
      val buf = ByteArray(READ_BUF_BYTES)
      var written = 0
      var hasCarry = false
      var carryByte: Byte = 0

      RandomAccessFile(file, "r").use { raf ->
        raf.seek(startSample * 2L)
        while (written < count) {
          val neededBytes = (count - written) * 2 - if (hasCarry) 1 else 0
          val offset = if (hasCarry) {
            buf[0] = carryByte
            1
          } else {
            0
          }
          val toRead = minOf(buf.size - offset, neededBytes)
          val n = raf.read(buf, offset, toRead)
          if (n <= 0) break
          val totalBytes = offset + n
          val decoded = MeetingPageBuilder.decodePcm16LeInto(buf, totalBytes, out, written)
          written += decoded
          if ((totalBytes and 1) == 1) {
            hasCarry = true
            carryByte = buf[totalBytes - 1]
          } else {
            hasCarry = false
          }
        }
      }
      if (written == count) out else out.copyOf(written)
    }

    private companion object {
      const val READ_BUF_BYTES = 64 * 1024
    }
  }

  private class MeetingUserException(override val message: String) : IllegalStateException(message)

  companion object {
    private const val TAG = "HakuMeeting"
    private const val CHANNEL_ID = "meeting_recording"
    private const val CHANNEL_ONGOING_NAME = "กำลังอัดและถอดความประชุม"
    private const val CHANNEL_RESULT_ID = "meeting_recording_result"
    private const val CHANNEL_RESULT_NAME = "ผลการบันทึกประชุม"
    private const val PUBLIC_TEXT = "อัดประชุม"
    private const val FG_NOTIF_ID = 7701
    private const val RESULT_NOTIF_ID = 7702

    private const val WAKE_LOCK_TAG = "haku:meeting"
    private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L
    private const val WAIT_ENGINE_MS = 20_000L
    private const val ENGINE_POLL_MS = 200L
    private const val CLIP_TIMEOUT_MS = 120_000L
    private const val TICK_INTERVAL_MS = 1_000L
    private const val MIN_RECORD_BUFFER_BYTES = 4096

    const val ACTION_START = "com.bbpillow.haku.meeting.START"
    const val ACTION_STOP_AND_PROCESS = "com.bbpillow.haku.meeting.STOP_AND_PROCESS"
    const val ACTION_CANCEL = "com.bbpillow.haku.meeting.CANCEL"
    const val ACTION_RETRY = "com.bbpillow.haku.meeting.RETRY"

    fun startIntent(context: Context): Intent = Intent(context, MeetingRecorderService::class.java).setAction(ACTION_START)

    fun stopAndProcessIntent(context: Context): Intent = Intent(context, MeetingRecorderService::class.java).setAction(ACTION_STOP_AND_PROCESS)

    fun cancelIntent(context: Context): Intent = Intent(context, MeetingRecorderService::class.java).setAction(ACTION_CANCEL)

    fun retryIntent(context: Context): Intent = Intent(context, MeetingRecorderService::class.java).setAction(ACTION_RETRY)
  }
}
