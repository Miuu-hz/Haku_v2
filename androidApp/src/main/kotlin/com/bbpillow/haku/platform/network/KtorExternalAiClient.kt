package com.bbpillow.haku.platform.network

import android.util.Log
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.network.ExternalAiClient
import com.bbpillow.haku.network.ExternalAiConfig
import com.bbpillow.haku.network.ExternalAiRequestInput
import com.bbpillow.haku.network.ExternalAiResponseOutput
import com.bbpillow.haku.network.ExternalAiUrls
import com.bbpillow.haku.skill.McpKeys
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Android [ExternalAiClient] calling an OpenAI-compatible `/chat/completions` endpoint over Ktor Android.
 *
 * Security invariants: HTTPS only, redirects disabled so the Bearer key never leaks across hops, 60 s timeout,
 * response capped at [MAX_RESPONSE_CHARS], every attempt logged via [onConnection], and errors never include
 * the API key or raw response body.
 */
class KtorExternalAiClient(
  private val onConnection: suspend (ConnectionRecord) -> Unit = {},
  // Advisor Wiring adds ConnectionPurpose.EXTERNAL_AI to ConnectionRepository.kt and passes/sets it here.
  private val purpose: ConnectionPurpose = ConnectionPurpose.MCP,
) : ExternalAiClient {

  private val httpClient = HttpClient(Android) {
    followRedirects = false // API key must never leak across HTTP redirects
    engine {
      connectTimeout = TIMEOUT_MS
      socketTimeout = TIMEOUT_MS
    }
  }

  override suspend fun complete(
    config: ExternalAiConfig,
    apiKey: String,
    request: ExternalAiRequestInput,
    nowUtcMs: Long,
  ): ExternalAiResponseOutput {
    val cleanBase = ExternalAiUrls.validateBaseUrl(config.baseUrl)
    val uri = runCatching { URI(cleanBase).normalize() }.getOrElse {
      throw IllegalArgumentException("รูปแบบ URL ไม่ถูกต้อง")
    }
    if (uri.scheme?.lowercase() != "https" || uri.host.isNullOrBlank()) {
      throw IllegalArgumentException("ต้องใช้ https:// เท่านั้น")
    }
    val cleanKey = McpKeys.clean(apiKey)
    require(cleanKey != null && McpKeys.isUsable(cleanKey)) { "กุญแจ API มีอักขระที่ใช้ไม่ได้" }
    val model = config.model.trim()
    require(model.isNotEmpty()) { "กรุณาระบุชื่อโมเดลให้ถูกต้อง" }

    val endpoint = "${cleanBase.trimEnd('/')}/chat/completions"
    val host = ExternalAiUrls.hostOf(endpoint)
    val payload = buildJsonObject {
      put("model", model)
      put("max_tokens", request.maxTokens)
      putJsonArray("messages") {
        request.system?.trim()?.takeIf { it.isNotEmpty() }?.let { sys ->
          addJsonObject {
            put("role", "system")
            put("content", sys)
          }
        }
        addJsonObject {
          put("role", "user")
          put("content", request.prompt)
        }
      }
    }.toString()
    val bytesOut = payload.encodeToByteArray().size.toLong()

    var bytesIn: Long? = null
    var result = FAILED
    return try {
      withTimeout(TIMEOUT_MS.toLong()) {
        val response = httpClient.post(endpoint) {
          bearerAuth(cleanKey)
          contentType(ContentType.Application.Json)
          setBody(payload)
        }
        val rawBody = response.bodyAsText()
        bytesIn = rawBody.encodeToByteArray().size.toLong()
        val statusCode = response.status.value
        if (statusCode in 300..399) {
          result = "$FAILED (เปลี่ยนเส้นทาง HTTP $statusCode)"
          throw SanitizedAiException("บริการเปลี่ยนเส้นทางไม่ได้รับอนุญาต (HTTP $statusCode)")
        }
        if (!response.status.isSuccess()) {
          result = "$FAILED (HTTP $statusCode)"
          throw SanitizedAiException("เรียกใช้ AI ภายนอกไม่สำเร็จ (HTTP $statusCode)")
        }
        val content = extractChoiceText(rawBody)
        if (content == null) {
          result = "$FAILED (รูปแบบคำตอบไม่ถูกต้อง)"
          throw SanitizedAiException("คำตอบจาก AI ภายนอกไม่ถูกต้อง")
        }
        result = OK
        ExternalAiResponseOutput(
          text = content.take(MAX_RESPONSE_CHARS),
          host = host,
          model = model,
          provenance = Provenance.EXTERNAL,
        )
      }
    } catch (e: TimeoutCancellationException) {
      result = "$FAILED (หมดเวลา)"
      throw IOException("เรียกใช้ AI ภายนอกหมดเวลา (เกิน 60 วินาที)")
    } catch (e: CancellationException) {
      result = "หยุดไว้"
      throw e
    } catch (e: SanitizedAiException) {
      throw IOException(e.message)
    } catch (e: Exception) {
      result = "$FAILED (${e.javaClass.simpleName})"
      throw IOException("เรียกใช้ AI ภายนอกไม่สำเร็จ (${e.javaClass.simpleName})")
    } finally {
      withContext(NonCancellable) {
        log(nowUtcMs, endpoint, bytesIn, bytesOut, result)
      }
    }
  }

  private fun extractChoiceText(rawBody: String): String? = runCatching {
    val root = Json.parseToJsonElement(rawBody).jsonObject
    val choices = root["choices"]?.jsonArray ?: return null
    val first = choices.firstOrNull()?.jsonObject ?: return null
    val message = first["message"]?.jsonObject ?: return null
    val content = (message["content"] as? JsonPrimitive)?.contentOrNull?.trim()
    content?.takeIf { it.isNotEmpty() }
  }.getOrNull()

  private suspend fun log(
    atMs: Long,
    url: String,
    bytesIn: Long?,
    bytesOut: Long?,
    result: String,
  ) {
    try {
      onConnection(ConnectionRecord.of(atMs, url, purpose, bytesIn, bytesOut, result))
    } catch (e: Exception) {
      Log.w(TAG, "connection log write failed: ${e.javaClass.simpleName}")
    }
  }

  private class SanitizedAiException(override val message: String) : IOException(message)

  companion object {
    private const val TAG = "HakuExtAi"
    private const val OK = "สำเร็จ"
    private const val FAILED = "ไม่สำเร็จ"
    const val TIMEOUT_MS = 60_000
    const val MAX_RESPONSE_CHARS = 8_000
  }
}
