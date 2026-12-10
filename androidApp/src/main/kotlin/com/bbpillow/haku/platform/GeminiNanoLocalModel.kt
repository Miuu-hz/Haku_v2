package com.bbpillow.haku.platform

import android.util.Log
import com.bbpillow.haku.thinking.ChatBackendPolicy
import com.bbpillow.haku.thinking.GeminiNanoPrompt
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModel
import com.bbpillow.haku.thinking.ModelConfig
import com.bbpillow.haku.thinking.NanoFailureAction
import com.bbpillow.haku.thinking.NanoFailureInput
import com.bbpillow.haku.thinking.NanoFailureKind
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/**
 * Interactive-chat [LocalModel] backed by on-device Gemini Nano via ML Kit GenAI Prompt API.
 * Stateless per request: multi-turn history is formatted into the prompt via [GeminiNanoPrompt].
 */
class GeminiNanoLocalModel : LocalModel {
  private val loading = Mutex()
  @Volatile private var client: GenerativeModel? = null
  @Volatile private var promptTokenBudget: Int = GeminiNanoPrompt.DEFAULT_MAX_PROMPT_TOKENS
  @Volatile private var activeJob: Job? = null
  private val cancelled = AtomicBoolean(false)

  override suspend fun load(config: ModelConfig) = loading.withLock {
    withContext(Dispatchers.Default) {
      runCatching { client?.close() }
      val next = Generation.getClient()
      val limit = runCatching { next.getTokenLimit() }.getOrNull()
      promptTokenBudget = if (limit != null && limit > 0) {
        (limit * 3 / 4).coerceAtLeast(MIN_PROMPT_BUDGET)
      } else {
        GeminiNanoPrompt.DEFAULT_MAX_PROMPT_TOKENS
      }
      client = next
    }
  }

  override fun generate(input: GenerateInput): Flow<String> = channelFlow {
    if (input.image != null) {
      throw UnsupportedOperationException("Gemini Nano ไม่รองรับการอ่านรูปภาพ")
    }
    val model = checkNotNull(client) { "Gemini Nano not loaded" }
    cancelled.set(false)
    val prompt = GeminiNanoPrompt.build(input, promptTokenBudget)
    val request = generateContentRequest(TextPart(prompt)) {
      candidateCount = 1
      enableThinking = false
    }
    val job = launch {
      try {
        model.generateContentStream(request).collect { response ->
          if (cancelled.get()) return@collect
          val chunk = response.candidates.firstOrNull()?.text
          if (!chunk.isNullOrEmpty()) send(chunk)
        }
      } catch (e: CancellationException) {
        if (!cancelled.get()) throw e
      } catch (e: GenAiException) {
        if (cancelled.get() && e.errorCode == GenAiException.ErrorCode.CANCELLED) return@launch
        throw e
      }
    }
    activeJob = job
    try {
      job.join()
    } finally {
      activeJob = null
    }
  }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.Default)

  override fun cancel() {
    cancelled.set(true)
    activeJob?.cancel()
  }

  override suspend fun unload() = withContext(NonCancellable) {
    loading.withLock {
      withContext(Dispatchers.Default + NonCancellable) {
        activeJob?.cancel()
        activeJob = null
        val c = client
        client = null
        runCatching { c?.close() }
        Unit
      }
    }
  }

  private companion object {
    const val MIN_PROMPT_BUDGET = 512
  }
}

/**
 * Interactive-chat [LocalModel] wrapper that runs Gemini Nano first, retries [GenAiException.ErrorCode.BUSY] with backoff
 * via [ChatBackendPolicy], and falls back to Gemma ([LiteRtLocalModel]) when available or records a Thai error message.
 */
class NanoFallbackLocalModel(
  private val gemmaConfig: ModelConfig?,
  private val onNotice: (String) -> Unit,
  private val onNanoSuccess: () -> Unit = {},
  private val onNanoUnavailable: () -> Unit = {},
  private val nanoFactory: () -> LocalModel = { GeminiNanoLocalModel() },
  private val gemmaFactory: () -> LocalModel = { LiteRtLocalModel() },
) : LocalModel {
  @Volatile private var loadedConfig: ModelConfig? = null
  @Volatile private var activeDelegate: LocalModel? = null
  @Volatile private var backoffSignal: CompletableDeferred<Unit>? = null
  private val cancelled = AtomicBoolean(false)

  /** Set when Nano failed terminally and no Gemma fallback was installed so chat can display it in the bubble. */
  @Volatile var terminalError: String? = null
    private set

  override suspend fun load(config: ModelConfig) {
    loadedConfig = config
    terminalError = null
    cancelled.set(false)
  }

  override fun generate(input: GenerateInput): Flow<String> = flow {
    val cfg = checkNotNull(loadedConfig) { "model not loaded" }
    terminalError = null
    cancelled.set(false)

    var retriesDone = 0
    while (true) {
      val nano = nanoFactory()
      activeDelegate = nano
      var emittedAny = false
      try {
        nano.load(cfg)
        nano.generate(input).collect { chunk ->
          if (chunk.isNotEmpty()) emittedAny = true
          emit(chunk)
        }
        if (!cancelled.get()) onNanoSuccess()
        return@flow
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (cancelled.get()) return@flow
        val (kind, retryDelayMs) = classifyNanoException(e)
        if (kind == NanoFailureKind.UNAVAILABLE) onNanoUnavailable()
        if (emittedAny) throw e

        when (val action = ChatBackendPolicy.onNanoFailure(NanoFailureInput(kind, retriesDone, gemmaConfig != null, retryDelayMs))) {
          is NanoFailureAction.Retry -> {
            retriesDone++
            Log.w(TAG, "Gemini Nano busy, retry $retriesDone/${ChatBackendPolicy.MAX_BUSY_RETRIES} after ${action.delayMillis} ms")
            val signal = CompletableDeferred<Unit>()
            backoffSignal = signal
            withTimeoutOrNull(action.delayMillis) { signal.await() }
            backoffSignal = null
            if (cancelled.get()) return@flow
          }
          is NanoFailureAction.FallbackToGemma -> {
            Log.w(TAG, "Gemini Nano failed ($kind), falling back to Gemma", e)
            onNotice(action.notice)
            runFallbackGemma(checkNotNull(gemmaConfig), input) { emit(it) }
            return@flow
          }
          is NanoFailureAction.ShowError -> {
            Log.w(TAG, "Gemini Nano failed ($kind) with no Gemma fallback", e)
            terminalError = action.message
            throw e
          }
        }
      } finally {
        activeDelegate = null
        withContext(NonCancellable) { runCatching { nano.unload() } }
      }
    }
  }

  private suspend fun runFallbackGemma(config: ModelConfig, input: GenerateInput, emitChunk: suspend (String) -> Unit) {
    val gemma = gemmaFactory()
    activeDelegate = gemma
    try {
      gemma.load(config)
      gemma.generate(input).collect { emitChunk(it) }
    } finally {
      activeDelegate = null
      withContext(NonCancellable) { runCatching { gemma.unload() } }
    }
  }

  override fun cancel() {
    cancelled.set(true)
    backoffSignal?.complete(Unit)
    activeDelegate?.cancel()
  }

  override suspend fun unload() = withContext(NonCancellable) {
    activeDelegate?.let { runCatching { it.unload() } }
    activeDelegate = null
    loadedConfig = null
  }

  private companion object {
    const val TAG = "HakuNano"

    fun classifyNanoException(e: Throwable): Pair<NanoFailureKind, Long?> {
      if (e !is GenAiException) return NanoFailureKind.OTHER to null
      val delayMs = runCatching { e.retryDelay?.toMillis()?.takeIf { it > 0L } }.getOrNull()
      val kind = when (e.errorCode) {
        GenAiException.ErrorCode.BUSY -> NanoFailureKind.BUSY
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> NanoFailureKind.BACKGROUND_USE_BLOCKED
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> NanoFailureKind.QUOTA_EXCEEDED
        GenAiException.ErrorCode.REQUEST_TOO_LARGE -> NanoFailureKind.REQUEST_TOO_LARGE
        GenAiException.ErrorCode.NOT_AVAILABLE,
        GenAiException.ErrorCode.NOT_SUPPORTED,
        GenAiException.ErrorCode.FEATURE_NOT_FOUND,
        GenAiException.ErrorCode.AICORE_INCOMPATIBLE,
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE -> NanoFailureKind.UNAVAILABLE
        else -> NanoFailureKind.OTHER
      }
      return kind to delayMs
    }
  }
}
