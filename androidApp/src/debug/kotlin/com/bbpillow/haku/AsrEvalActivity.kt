package com.bbpillow.haku

import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.platform.LiteRtLocalModel
import com.bbpillow.haku.platform.SharedEngines
import com.bbpillow.haku.surface.theme.HakuTheme
import com.bbpillow.haku.thinking.GenerateEvent
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.WavPcm
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.coroutines.resume

// P6.1 debug-only Thai ASR eval runner (measurement only, not product UI).
// adb shell am start -n com.bbpillow.haku/.AsrEvalActivity --es engine gemma|android --ei limit 50 --ei offset 0
class AsrEvalActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    val engine = intent.getStringExtra("engine")?.trim()?.lowercase().orEmpty().ifEmpty { ENGINE_GEMMA }
    val offset = intent.getIntExtra("offset", 0).coerceAtLeast(0)
    val limit = intent.getIntExtra("limit", Int.MAX_VALUE).coerceAtLeast(0)

    setContent {
      var done by remember { mutableIntStateOf(0) }
      var total by remember { mutableIntStateOf(0) }
      var status by remember { mutableStateOf("starting...") }
      var lastResult by remember { mutableStateOf("") }

      LaunchedEffect(engine, offset, limit) {
        if (engine != ENGINE_GEMMA && engine != ENGINE_ANDROID) {
          val msg = "invalid engine '$engine' (expected '$ENGINE_GEMMA' or '$ENGINE_ANDROID')"
          Log.e(TAG, msg)
          status = "ERROR: $msg"
          return@LaunchedEffect
        }

        val baseDir = getExternalFilesDir(null)
        if (baseDir == null) {
          val msg = "external files dir unavailable"
          Log.e(TAG, msg)
          status = "ERROR: $msg"
          return@LaunchedEffect
        }

        val inDir = File(baseDir, "asr-eval/in")
        val outDir = File(baseDir, "asr-eval/out").apply { mkdirs() }
        val outFile = File(outDir, "$engine.jsonl")

        val files = withContext(Dispatchers.IO) {
          inDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".wav", ignoreCase = true) }
            .sortedBy { it.name }
            .drop(offset)
            .take(limit)
        }
        total = files.size

        val completedIds = withContext(Dispatchers.IO) { loadCompletedIds(outFile) }
        Log.i(TAG, "start engine=$engine total=${files.size} offset=$offset limit=$limit resumed=${completedIds.size}")

        if (files.isEmpty()) {
          status = "DONE (no wav files in ${inDir.absolutePath})"
          Log.i(TAG, "HakuAsr DONE $engine 0")
          return@LaunchedEffect
        }

        var written = 0
        var skipped = 0
        var errors = 0

        try {
          if (engine == ENGINE_GEMMA) {
            status = "releasing chat engine & loading Gemma..."
            val outcome = runGemmaBatch(
              files = files,
              completedIds = completedIds,
              outFile = outFile,
              onSkip = { done++ ; skipped++ },
              onClip = { id, text, ms, error ->
                done++
                written++
                if (error != null) errors++
                status = "running"
                lastResult = formatResult(id, ms, error, text)
                Log.i(TAG, "[$done/$total] id=$id engine=$engine ms=$ms err=$error text=$text")
              },
            )
            if (outcome != null) {
              status = outcome
              Log.e(TAG, outcome)
              Log.i(TAG, "HakuAsr DONE $engine $written")
              return@LaunchedEffect
            }
          } else {
            status = "running"
            runAndroidBatch(
              files = files,
              completedIds = completedIds,
              outFile = outFile,
              onSkip = { done++ ; skipped++ },
              onClip = { id, text, ms, error ->
                done++
                written++
                if (error != null) errors++
                lastResult = formatResult(id, ms, error, text)
                Log.i(TAG, "[$done/$total] id=$id engine=$engine ms=$ms err=$error text=$text")
              },
            )
          }

          status = "DONE (written=$written skipped=$skipped errors=$errors)"
          Log.i(TAG, "summary engine=$engine written=$written skipped=$skipped errors=$errors total=$total")
          Log.i(TAG, "HakuAsr DONE $engine $written")
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          Log.e(TAG, "asr eval failed", t)
          status = "ERROR: ${t::class.simpleName}: ${t.message}"
        }
      }

      HakuTheme {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text("$engine: $done / $total")
          Text("Status: $status")
          if (lastResult.isNotEmpty()) {
            Text(lastResult)
          }
        }
      }
    }
  }

  private suspend fun runGemmaBatch(
    files: List<File>,
    completedIds: Set<String>,
    outFile: File,
    onSkip: () -> Unit,
    onClip: (id: String, text: String, ms: Long, error: String?) -> Unit,
  ): String? {
    val graph = (application as HakuApplication).graph
    graph.warmth.stop()
    withTimeoutOrNull(WAIT_ENGINE_MS) { while (!SharedEngines.noneOpen()) delay(200) }
      ?: return "ERROR: existing Gemma engine did not release within ${WAIT_ENGINE_MS}ms"

    val baseConfig = graph.modelConfig() ?: return "ERROR: no active model in AppGraph.modelConfig()"
    // --es model <path> tries another .litertlm without changing the app's active model
    val modelPath = intent.getStringExtra("model")?.takeIf { File(it).isFile } ?: baseConfig.modelPath
    Log.i(TAG, "model=${File(modelPath).name}")
    // --es prompt "…" or, for Thai text that adb mangles on Windows, a UTF-8 file asr-eval/prompt.txt
    val promptFile = File(outFile.parentFile?.parentFile, "prompt.txt")
    val prompt = intent.getStringExtra("prompt") ?: promptFile.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null } ?: GEMMA_PROMPT
    Log.i(TAG, "prompt=${if (prompt == GEMMA_PROMPT) "default" else "custom ${prompt.length} chars"}")
    val config = baseConfig.copy(
      modelPath = modelPath,
      audio = true,
      vision = false,
      speculativeDecoding = false,
      maxTokens = maxOf(baseConfig.maxTokens, GEMMA_MIN_TOKENS),
      temperature = GEMMA_TEMPERATURE,
    )

    val model = LiteRtLocalModel()
    val client = LocalModelClient(model)
    val loadOut = client.load(config)
    Log.i(TAG, "loaded Gemma audio engine in ${loadOut.loadMillis} ms")

    try {
      for (file in files) {
        val id = file.nameWithoutExtension
        if (id in completedIds) {
          onSkip()
          continue
        }
        val wavBytes = withContext(Dispatchers.IO) { file.readBytes() }
        val t0 = SystemClock.elapsedRealtime()
        var text = ""
        var error: String? = null
        try {
          text = withTimeout(GEMMA_CLIP_TIMEOUT_MS) {
            client.generate(GenerateInput(prompt, audio = wavBytes))
              .filterIsInstance<GenerateEvent.Finished>()
              .first()
              .output.text
              .trim()
          }
        } catch (_: TimeoutCancellationException) {
          client.cancel()
          error = "timeout"
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          error = "${t::class.simpleName}: ${t.message}"
        }
        val ms = SystemClock.elapsedRealtime() - t0
        withContext(Dispatchers.IO) { appendJsonLine(outFile, id, ENGINE_GEMMA, text, ms, error) }
        onClip(id, text, ms, error)
      }
    } finally {
      withContext(NonCancellable) { runCatching { client.unload() } }
    }
    return null
  }

  private suspend fun runAndroidBatch(
    files: List<File>,
    completedIds: Set<String>,
    outFile: File,
    onSkip: () -> Unit,
    onClip: (id: String, text: String, ms: Long, error: String?) -> Unit,
  ) {
    for (file in files) {
      val id = file.nameWithoutExtension
      if (id in completedIds) {
        onSkip()
        continue
      }

      val t0 = SystemClock.elapsedRealtime()
      var text = ""
      var error: String? = null

      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        error = "requires_api_33"
      } else {
        val available = withContext(Dispatchers.Main) {
          SpeechRecognizer.isOnDeviceRecognitionAvailable(this@AsrEvalActivity)
        }
        if (!available) {
          error = "on_device_unavailable"
        } else {
          val tempPcm = File(cacheDir, "asr_eval_clip.pcm")
          try {
            val parsed = withContext(Dispatchers.IO) {
              WavPcm.parse(file.readBytes()).also {
                require(it.bitsPerSample == 16) { "expected 16-bit PCM, got ${it.bitsPerSample}" }
                tempPcm.writeBytes(it.pcm)
              }
            }
            val (transcript, speechErr) = withTimeout(ANDROID_CLIP_TIMEOUT_MS) {
              recognizeOnDeviceApi33(tempPcm, parsed.channelCount, parsed.sampleRateHz)
            }
            text = transcript
            error = speechErr
          } catch (_: TimeoutCancellationException) {
            error = "timeout"
          } catch (ce: CancellationException) {
            throw ce
          } catch (t: Throwable) {
            error = "${t::class.simpleName}: ${t.message}"
          } finally {
            withContext(Dispatchers.IO + NonCancellable) { runCatching { tempPcm.delete() } }
          }
        }
      }

      val ms = SystemClock.elapsedRealtime() - t0
      withContext(Dispatchers.IO) { appendJsonLine(outFile, id, ENGINE_ANDROID, text, ms, error) }
      onClip(id, text, ms, error)
    }
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private suspend fun recognizeOnDeviceApi33(
    pcmFile: File,
    channelCount: Int,
    sampleRateHz: Int,
  ): Pair<String, String?> = withContext(Dispatchers.Main) {
    val pfd = ParcelFileDescriptor.open(pcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
    val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this@AsrEvalActivity)
    try {
      suspendCancellableCoroutine { cont ->
        val settled = AtomicBoolean(false)
        recognizer.setRecognitionListener(object : RecognitionListener {
          override fun onReadyForSpeech(params: Bundle?) {}
          override fun onBeginningOfSpeech() {}
          override fun onRmsChanged(rmsdB: Float) {}
          override fun onBufferReceived(buffer: ByteArray?) {}
          override fun onEndOfSpeech() {}
          override fun onPartialResults(partialResults: Bundle?) {}
          override fun onEvent(eventType: Int, params: Bundle?) {}

          override fun onError(error: Int) {
            if (settled.compareAndSet(false, true)) {
              cont.resume("" to "${speechErrorName(error)}($error)")
            }
          }

          override fun onResults(results: Bundle?) {
            if (settled.compareAndSet(false, true)) {
              val transcript = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
                .trim()
              cont.resume(transcript to null)
            }
          }
        })

        cont.invokeOnCancellation {
          runCatching { recognizer.cancel() }
        }

        val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
          putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
          putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
          putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
          putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd)
          putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
          putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, channelCount)
          putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, sampleRateHz)
        }
        recognizer.startListening(recIntent)
      }
    } finally {
      withContext(Dispatchers.Main + NonCancellable) {
        runCatching { recognizer.destroy() }
        runCatching { pfd.close() }
      }
    }
  }

  private fun loadCompletedIds(outFile: File): Set<String> {
    if (!outFile.exists()) return emptySet()
    val ids = HashSet<String>()
    outFile.forEachLine(Charsets.UTF_8) { raw ->
      val line = raw.trim()
      if (line.isEmpty()) return@forEachLine
      runCatching {
        Json.parseToJsonElement(line).jsonObject["id"]?.jsonPrimitive?.content
      }.getOrNull()?.let { ids.add(it) }
    }
    return ids
  }

  private fun appendJsonLine(
    outFile: File,
    id: String,
    engine: String,
    text: String,
    ms: Long,
    error: String?,
  ) {
    val json = buildJsonObject {
      put("id", JsonPrimitive(id))
      put("engine", JsonPrimitive(engine))
      put("text", JsonPrimitive(text))
      put("ms", JsonPrimitive(ms))
      put("error", error?.let(::JsonPrimitive) ?: JsonNull)
    }.toString()
    outFile.appendText("$json\n", Charsets.UTF_8)
  }

  private fun formatResult(id: String, ms: Long, error: String?, text: String): String = buildString {
    append("Last: ").append(id).append(" (").append(ms).append(" ms)")
    if (error != null) append("\nError: ").append(error)
    if (text.isNotEmpty()) append("\nText: ").append(text)
  }

  private fun speechErrorName(code: Int): String = when (code) {
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
    SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
    SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
    SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
    SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
    SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
    SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "ERROR_TOO_MANY_REQUESTS"
    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "ERROR_SERVER_DISCONNECTED"
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "ERROR_LANGUAGE_NOT_SUPPORTED"
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "ERROR_LANGUAGE_UNAVAILABLE"
    SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "ERROR_CANNOT_CHECK_SUPPORT"
    SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS -> "ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS"
    else -> "ERROR_UNKNOWN"
  }

  private companion object {
    const val TAG = "HakuAsr"
    const val ENGINE_GEMMA = "gemma"
    const val ENGINE_ANDROID = "android"
    const val GEMMA_PROMPT = "ถอดเสียงพูดภาษาไทยในไฟล์เสียงนี้เป็นข้อความ ตอบเฉพาะข้อความที่ได้ยิน ไม่ต้องอธิบาย"
    const val GEMMA_MIN_TOKENS = 2048
    const val GEMMA_TEMPERATURE = 0.1
    const val WAIT_ENGINE_MS = 20_000L
    const val GEMMA_CLIP_TIMEOUT_MS = 120_000L
    const val ANDROID_CLIP_TIMEOUT_MS = 60_000L
  }
}
