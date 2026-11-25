package com.bbpillow.haku.action

import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.network.ExternalAiClient
import com.bbpillow.haku.network.ExternalAiConfigRepository
import com.bbpillow.haku.network.ExternalAiKeyRepository
import com.bbpillow.haku.network.ExternalAiRequestInput
import com.bbpillow.haku.network.ExternalAiUrls
import kotlin.coroutines.cancellation.CancellationException

/**
 * Builds `external_ai.ask` [ActionRequestInput] cards so the user always sees the destination host, model,
 * PDPA s.28 cross-border warning, and the exact prompt text before confirming.
 */
object ExternalAiArgs {
  const val ACTION = "external_ai.ask"
  const val KEY_HOST = "host"
  const val KEY_MODEL = "model"
  const val KEY_PROMPT = "prompt"
  const val KEY_SYSTEM = "system"
  const val KEY_MAX_TOKENS = "maxTokens"

  fun toRequest(
    host: String,
    model: String,
    prompt: String,
    origin: ActionOrigin,
  ): ActionRequestInput {
    val cleanHost = host.trim()
    val cleanModel = model.trim()
    return ActionRequestInput(
      action = ACTION,
      arguments = mapOf(
        KEY_HOST to cleanHost,
        KEY_MODEL to cleanModel,
        KEY_PROMPT to prompt,
      ),
      title = "ส่งให้ AI ภายนอก · $cleanHost ($cleanModel)",
      detail = prompt,
      origin = origin,
      warning = "ข้อความด้านบนจะถูกส่งออกนอกเครื่องไปที่ $cleanHost (อาจอยู่นอกประเทศไทย)",
    )
  }
}

/**
 * [ActionHandler] for `external_ai.ask`.
 * Always [PermissionLevel.CONFIRM] so no prompt ever leaves the phone without explicit confirmation per send.
 */
class ExternalAiActionHandler(
  private val configRepo: ExternalAiConfigRepository,
  private val keyRepo: ExternalAiKeyRepository,
  private val client: ExternalAiClient,
  private val clock: () -> Long,
) : ActionHandler {

  override val action: String = ExternalAiArgs.ACTION
  override val level: PermissionLevel = PermissionLevel.CONFIRM

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val prompt = arguments[ExternalAiArgs.KEY_PROMPT]?.takeIf { it.isNotBlank() }
      ?: return ActionResultOutput(ok = false, message = INVALID_ARGS_MESSAGE)
    val config = configRepo.load()
      ?: return ActionResultOutput(ok = false, message = CONFIG_MISSING_MESSAGE)
    if (!config.enabled) {
      return ActionResultOutput(ok = false, message = DISABLED_MESSAGE)
    }
    val requestedHost = arguments[ExternalAiArgs.KEY_HOST]?.trim()?.takeIf { it.isNotEmpty() }
    val configuredHost = ExternalAiUrls.hostOf(config.baseUrl)
    if (requestedHost != null && !requestedHost.equals(configuredHost, ignoreCase = true)) {
      return ActionResultOutput(ok = false, message = HOST_MISMATCH_MESSAGE)
    }
    val apiKey = keyRepo.load()?.takeIf { it.isNotBlank() }
      ?: return ActionResultOutput(ok = false, message = KEY_MISSING_MESSAGE)

    val system = arguments[ExternalAiArgs.KEY_SYSTEM]?.takeIf { it.isNotBlank() }
    val maxTokens = arguments[ExternalAiArgs.KEY_MAX_TOKENS]?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_MAX_TOKENS
    val request = ExternalAiRequestInput(prompt = prompt, system = system, maxTokens = maxTokens)

    return try {
      val response = client.complete(config, apiKey, request, clock())
      if (response.provenance != Provenance.EXTERNAL) {
        ActionResultOutput(ok = false, message = FAILED_MESSAGE)
      } else {
        ActionResultOutput(ok = true, message = response.text)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Never surface the raw exception message: it could echo a response body or sensitive detail.
      ActionResultOutput(ok = false, message = FAILED_MESSAGE)
    }
  }

  companion object {
    const val DEFAULT_MAX_TOKENS = 800
    const val INVALID_ARGS_MESSAGE = "ไม่มีข้อความสำหรับส่งให้ AI ภายนอก"
    const val CONFIG_MISSING_MESSAGE = "ยังไม่ได้ตั้งค่า AI ภายนอก"
    const val DISABLED_MESSAGE = "AI ภายนอกถูกปิดอยู่ เปิดใช้ได้ในการตั้งค่า"
    const val KEY_MISSING_MESSAGE = "ยังไม่มีกุญแจ API ของ AI ภายนอก"
    const val HOST_MISMATCH_MESSAGE = "โฮสต์ปลายทางไม่ตรงกับที่ตั้งค่าไว้"
    const val FAILED_MESSAGE = "เรียกใช้ AI ภายนอกไม่สำเร็จ"
  }
}
