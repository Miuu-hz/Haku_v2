package com.bbpillow.haku

import android.util.Log
import com.bbpillow.haku.mail.MailClassifier
import com.bbpillow.haku.platform.LiteRtLocalModel
import com.bbpillow.haku.platform.NanoFallbackLocalModel
import com.bbpillow.haku.thinking.ChatBackendKind
import com.bbpillow.haku.thinking.ChatBackendOutput
import com.bbpillow.haku.thinking.GenerateEvent
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModel
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.ModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "HakuMail"
private const val MAX_CLASSIFY_BATCHES = 3
private val classifyLock = Mutex()

/** Selects the active on-device chat backend safely without logging personal data. */
internal suspend fun mailChatBackend(graph: AppGraph): AppGraph.ChatBackendPlan = try {
  graph.chatBackend()
} catch (e: CancellationException) {
  throw e
} catch (e: Exception) {
  Log.e(TAG, "mail backend unavailable: ${e::class.simpleName}")
  AppGraph.ChatBackendPlan(ChatBackendOutput(ChatBackendKind.NONE), null)
}

/** True when Gemini Nano is the currently active ready backend. */
internal suspend fun isNanoActive(graph: AppGraph): Boolean =
  mailChatBackend(graph).decision.kind == ChatBackendKind.GEMINI_NANO

/**
 * Generates plain text for a mail prompt using the active on-device model (Nano or Gemma via [AppGraph.warmth]).
 * With [gemmaFallback] off, a failing Nano gives null instead of loading the multi-GB Gemma (sorting mail is not worth it).
 * Unloads in `finally`, rethrows [CancellationException], and never logs mail content.
 */
internal suspend fun mailModelText(graph: AppGraph, prompt: String, gemmaFallback: Boolean = true): String? {
  val plan = mailChatBackend(graph)
  return when (plan.decision.kind) {
    ChatBackendKind.NONE -> null
    ChatBackendKind.LITERT -> {
      val config = plan.gemmaConfig ?: return null
      graph.warmth.use { generateMailOnce(LiteRtLocalModel(), config, prompt) }
    }
    ChatBackendKind.GEMINI_NANO -> {
      val config = plan.gemmaConfig ?: graph.llmSettings.load().toModelConfig("", graph.app.cacheDir.path)
      val nano = NanoFallbackLocalModel(
        gemmaConfig = plan.gemmaConfig.takeIf { gemmaFallback },
        onNotice = {},
        onNanoSuccess = {},
        onNanoUnavailable = { graph.nanoAvailability.markUnavailable() },
      )
      generateMailOnce(nano, config, prompt)
    }
  }
}

/**
 * Classifies pending non-NEWS mails in batches of [MailClassifier.BATCH] (at most [MAX_CLASSIFY_BATCHES] per run).
 * One run at a time; a second caller waits, because the first may be a closed screen that is still unloading. Stops early if a batch returns nothing usable.
 */
internal suspend fun classifyPending(
  graph: AppGraph,
  generate: suspend (String) -> String?,
) {
  classifyLock.withLock {
    repeat(MAX_CLASSIFY_BATCHES) {
      val batch = graph.safeIo { importantMails.unclassified(MailClassifier.BATCH) }.orEmpty()
      if (batch.isEmpty()) return
      val prompt = MailClassifier.prompt(batch)
      val raw = try {
        generate(prompt)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "mail classify failed: ${e::class.simpleName}")
        null
      } ?: return
      val parsed = MailClassifier.parse(raw, batch)
      if (parsed.isEmpty()) return
      graph.safeIo { importantMails.setCategories(parsed) } ?: return
      graph.mailsVersion.update { it + 1 }
    }
  }
}

private suspend fun generateMailOnce(
  model: LocalModel,
  config: ModelConfig,
  prompt: String,
): String? = try {
  val client = LocalModelClient(model)
  client.load(config)
  try {
    client.generate(GenerateInput(prompt))
      .filterIsInstance<GenerateEvent.Finished>()
      .first()
      .output
      .text
  } catch (e: CancellationException) {
    client.cancel()
    throw e
  }
} catch (e: CancellationException) {
  throw e
} catch (e: Exception) {
  Log.e(TAG, "mail model failed: ${e::class.simpleName}")
  null
} finally {
  withContext(NonCancellable) { runCatching { model.unload() } }
}
