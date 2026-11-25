package com.bbpillow.haku.network

import com.bbpillow.haku.memory.Provenance

/**
 * User-configured OpenAI-compatible external AI endpoint (P4.8).
 * Never carries the API key; that lives separately in [ExternalAiKeyRepository].
 */
data class ExternalAiConfig(
  val baseUrl: String,
  val model: String,
  val enabled: Boolean = false,
)

/** Prompt payload sent to an external AI provider only after explicit user confirmation. */
data class ExternalAiRequestInput(
  val prompt: String,
  val system: String? = null,
  val maxTokens: Int = 800,
)

/**
 * Response from an external AI provider.
 * Tagged [Provenance.EXTERNAL] so it can never be promoted to permanent memory.
 */
data class ExternalAiResponseOutput(
  val text: String,
  val host: String,
  val model: String,
  val provenance: Provenance = Provenance.EXTERNAL,
)

/** Persists [ExternalAiConfig] in D11 sealed storage; kept across forget-everything as a setting. */
interface ExternalAiConfigRepository {
  fun load(): ExternalAiConfig?
  fun save(config: ExternalAiConfig)
  fun clear()
}

/**
 * Persists the user's own API key in D11 sealed storage, apart from [ExternalAiConfig].
 * Never logged, never included in exceptions, and never returned to the UI.
 */
interface ExternalAiKeyRepository {
  fun load(): String?
  fun save(key: String)
  fun clear()
}

/**
 * Calls an OpenAI-compatible `/chat/completions` endpoint and logs every attempt to `ConnectionStore`.
 */
interface ExternalAiClient {
  suspend fun complete(
    config: ExternalAiConfig,
    apiKey: String,
    request: ExternalAiRequestInput,
    nowUtcMs: Long,
  ): ExternalAiResponseOutput
}
