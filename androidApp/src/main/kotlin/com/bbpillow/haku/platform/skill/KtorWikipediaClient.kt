package com.bbpillow.haku.platform.skill

import android.util.Log
import com.bbpillow.haku.action.ExternalLookupOutput
import com.bbpillow.haku.action.WikipediaClient
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Official Wikipedia REST API `/api/rest_v1/page/summary/<encoded>` client over Ktor Android.
 * Enforces HTTPS, no redirect following, 15 s timeout, generic User-Agent (`HakuApp/0.1`),
 * logs every request via [onConnection], and tags all output [Provenance.EXTERNAL].
 */
class KtorWikipediaClient(
  private val onConnection: suspend (ConnectionRecord) -> Unit = {},
) : WikipediaClient {

  private val httpClient = HttpClient(Android) {
    followRedirects = false // only hit the approved wikipedia.org host directly
    engine {
      connectTimeout = TIMEOUT_MS
      socketTimeout = TIMEOUT_MS
    }
  }

  private val json = Json { ignoreUnknownKeys = true }

  override suspend fun summary(query: String, lang: String): ExternalLookupOutput? {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) return null
    val safeLang = lang.trim().lowercase().takeIf { LANG_RULE.matches(it) } ?: "th"

    val encodedTitle = URLEncoder.encode(cleanQuery.replace(' ', '_'), StandardCharsets.UTF_8.name())
      .replace("+", "%20")
    val url = "https://$safeLang.wikipedia.org/api/rest_v1/page/summary/$encodedTitle"
    val startedAt = System.currentTimeMillis()
    val bytesOut = cleanQuery.encodeToByteArray().size.toLong()
    var bytesIn: Long? = null
    var result = FAILED

    return try {
      withTimeout(TIMEOUT_MS.toLong()) {
        suspend fun fetch(from: String) = httpClient.get(from) {
          header(HttpHeaders.UserAgent, USER_AGENT)
          header(HttpHeaders.Accept, "application/json")
        }
        var response = fetch(url)
        // a redirected title ("กทม" → "กรุงเทพมหานคร"): one hop, only inside the host the card showed
        if (response.status.value in 300..399) {
          val next = runCatching { URI(url).resolve(response.headers[HttpHeaders.Location].orEmpty()) }.getOrNull()
          if (next != null && next.scheme == "https" && next.authority == URI(url).authority) response = fetch(next.toASCIIString())
        }
        val status = response.status
        if (status != HttpStatusCode.OK) {
          result = "$FAILED (HTTP ${status.value})"
          return@withTimeout null
        }
        val body = response.bodyAsText()
        bytesIn = body.encodeToByteArray().size.toLong()
        val parsed = parseSummary(body, cleanQuery, url)
        result = OK
        parsed
      }
    } catch (e: TimeoutCancellationException) {
      result = "$FAILED (หมดเวลา)"
      throw IOException("เชื่อมต่อ Wikipedia หมดเวลา (เกิน 15 วินาที)", e)
    } catch (e: CancellationException) {
      result = "หยุดไว้"
      throw e
    } catch (e: Exception) {
      if (result == FAILED) result = "$FAILED (${e.javaClass.simpleName})"
      throw IOException("เชื่อมต่อ Wikipedia ไม่สำเร็จ (${e.javaClass.simpleName})", e)
    } finally {
      withContext(NonCancellable) {
        log(startedAt, url, bytesIn, bytesOut, result)
      }
    }
  }

  private fun parseSummary(body: String, fallbackTitle: String, requestUrl: String): ExternalLookupOutput? {
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    val type = root["type"]?.jsonPrimitive?.contentOrNull
    if (type == "no-extract") return null

    val extract = root["extract"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val title = root["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackTitle
    val sourceUrl = root["content_urls"]
      ?.jsonObject?.get("desktop")
      ?.jsonObject?.get("page")
      ?.jsonPrimitive?.contentOrNull
      ?.takeIf { it.startsWith("https://") }
      ?: requestUrl

    val summary = if (type == "disambiguation") {
      "(หัวข้อนี้มีหลายความหมาย) ${extract.take(MAX_SUMMARY_CHARS)}"
    } else {
      extract.take(MAX_SUMMARY_CHARS)
    }

    return ExternalLookupOutput(
      title = title,
      summary = summary,
      sourceUrl = sourceUrl,
      provenance = Provenance.EXTERNAL,
    )
  }

  private suspend fun log(
    atMs: Long,
    url: String,
    bytesIn: Long?,
    bytesOut: Long?,
    result: String,
  ) {
    try {
      onConnection(ConnectionRecord.of(atMs, url, ConnectionPurpose.WIKIPEDIA, bytesIn, bytesOut, result))
    } catch (e: Exception) {
      Log.w(TAG, "connection log write failed: ${e.javaClass.simpleName}")
    }
  }

  companion object {
    private const val TAG = "HakuWiki"
    private const val OK = "สำเร็จ"
    private const val FAILED = "ไม่สำเร็จ"
    const val TIMEOUT_MS = 15_000
    const val USER_AGENT = "HakuApp/0.1"
    const val MAX_SUMMARY_CHARS = 1_500
    private val LANG_RULE = Regex("[a-z]{2,3}")
  }
}
