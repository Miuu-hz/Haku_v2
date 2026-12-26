/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Modified for Haku (2026): derived from Google AI Edge Gallery 1.0.19
// customtasks/agentchat/McpManagerViewModel.kt and tools/RunMcpTool.kt.
// Replaced Hilt/DataStore/Firebase with stateless McpClient over Ktor Android + StreamableHttpClientTransport,
// enforced HTTPS (except 127.0.0.1 in debug), 15 s describe / 60 s call timeout, mapped tools to SkillRecord (<= 3 string slots,
// default disabled), capped tool output at 2000 chars, and logged every connection to E3 ConnectionRepository.

package com.bbpillow.haku.platform.mcp

import com.bbpillow.haku.skill.McpArgType
import com.bbpillow.haku.skill.McpArgTypes
import com.bbpillow.haku.skill.McpArgValue
import com.bbpillow.haku.skill.McpToolNames
import android.util.Log
import com.bbpillow.haku.BuildConfig
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.skill.McpClient
import com.bbpillow.haku.skill.McpServerRecord
import com.bbpillow.haku.skill.McpServerStore
import com.bbpillow.haku.skill.McpToolSlots
import com.bbpillow.haku.skill.SkillActions
import com.bbpillow.haku.skill.SkillRecord
import com.bbpillow.haku.skill.SkillSlot
import com.bbpillow.haku.skill.SkillSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.call.HttpClientCall
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpMethod
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.InternalAPI
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import io.ktor.client.request.bearerAuth
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpError
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A failure the user can act on. [message] is Haku's own Thai text, never the server's, so it is safe to show. */
class McpUserException(override val message: String) : IOException(message)

/**
 * Android [McpClient] using `io.modelcontextprotocol:kotlin-sdk` streamable HTTP over Ktor Android engine.
 *
 * Every network attempt is recorded via [onConnection] (E3 connection log).
 */
class KtorMcpClient(
  private val allowLoopbackHttp: Boolean = BuildConfig.DEBUG,
  private val onConnection: suspend (ConnectionRecord) -> Unit = {},
) : McpClient {

  private val httpClient = HttpClient(Android) {
    install(SSE)
    followRedirects = false // a server's key must reach that server only: a redirect fails instead of being followed
    engine {
      connectTimeout = TIMEOUT_MS
      // read timeout: an SSE tool answer can stay silent until the server finishes (DeepWiki ask ~16 s)
      socketTimeout = CALL_TIMEOUT_MS
    }
  }.apply { plugin(HttpSend).intercept { request -> if (request.method == HttpMethod.Get) noPushStream(request) else execute(request) } }

  // Maps (serverUrl, sanitizedSkillName) -> original MCP tool name for servers that use underscores/caps.
  private val rawToolNames = ConcurrentHashMap<Pair<String, String>, String>()

  // Same key: the JSON type each input of that tool declares, so "5" goes out as 5. RAM only, refilled by a re-list.
  private val argTypes = ConcurrentHashMap<Pair<String, String>, Map<String, McpArgType>>()

  // Same key: inputs that take only listed values ("topic: purchase | stock"). RAM only as well.
  private val argChoices = ConcurrentHashMap<Pair<String, String>, Map<String, List<String>>>()

  override suspend fun describe(url: String, nowUtcMs: Long, apiKey: String?): McpServerRecord {
    val uri = validateMcpUrl(url, allowLoopbackHttp)
    val cleanUrl = uri.toString()
    val host = uri.host.lowercase()
    val client = newSdkClient()
    var bytesIn: Long? = null
    var result = FAILED
    return try {
      withTimeout(TIMEOUT_MS.toLong()) {
        client.connect(transport(cleanUrl, apiKey))
        val toolsResponse = client.listTools()
        val tools = toolsResponse.tools.take(MAX_TOOLS)
        val mapped = tools.zip(McpToolNames.assign(tools.map { it.name })) { tool, name ->
          rawToolNames[cleanUrl to name] = tool.name
          argTypes[cleanUrl to name] = argTypesOf(tool)
          argChoices[cleanUrl to name] = argChoicesOf(tool)
          mapMcpTool(tool, name, host)
        }
        val serverName = client.serverVersion?.name?.trim()?.take(MAX_TITLE_CHARS)?.takeIf { it.isNotEmpty() } ?: host
        val desc = if (mapped.isNotEmpty()) {
          mapped.joinToString(", ") { it.name }
        } else {
          "ไม่มีเครื่องมือ"
        }
        bytesIn = mapped.sumOf { (it.name.length + it.description.length).toLong() }
        result = OK
        McpServerRecord(
          url = cleanUrl,
          host = host,
          name = serverName,
          description = desc,
          tools = mapped,
          addedUtcMs = nowUtcMs,
        )
      }
    } catch (e: TimeoutCancellationException) {
      result = "$FAILED (หมดเวลา)"
      throw IOException("เชื่อมต่อหมดเวลา (เกิน 15 วินาที)", e)
    } catch (e: CancellationException) {
      result = "หยุดไว้"
      throw e
    } catch (e: Exception) {
      val httpCode = httpCodeOf(e)
      result = "$FAILED (${httpCode?.let { "รหัส $it" } ?: e.javaClass.simpleName})"
      refused(httpCode, hasKey = !apiKey.isNullOrBlank(), connecting = true)?.let { throw McpUserException(it) }
      throw IOException("เชื่อมต่อบริการไม่สำเร็จ (${e.javaClass.simpleName})", e)
    } finally {
      withContext(NonCancellable) {
        runCatching { client.close() }
        log(nowUtcMs, cleanUrl, ConnectionPurpose.MCP_DESCRIBE, bytesIn, null, result)
      }
    }
  }

  override suspend fun call(url: String, tool: String, arguments: Map<String, String>, apiKey: String?): String {
    val uri = validateMcpUrl(url, allowLoopbackHttp)
    val cleanUrl = uri.toString()
    val startedAt = System.currentTimeMillis()
    val bytesOut = arguments.entries.sumOf { (k, v) ->
      (k.encodeToByteArray().size + v.encodeToByteArray().size).toLong()
    }
    val client = newSdkClient()
    var bytesIn: Long? = null
    var result = FAILED
    return try {
      withTimeout(CALL_TIMEOUT_MS.toLong()) {
        client.connect(transport(cleanUrl, apiKey))
        // the name map lives in RAM: after a restart, re-list once so "get_weather" is not called as "get-weather"
        if (rawToolNames[cleanUrl to tool] == null || argTypes[cleanUrl to tool] == null) {
          val tools = client.listTools().tools.take(MAX_TOOLS)
          val names = McpToolNames.assign(tools.map { it.name })
          val i = names.indexOf(tool)
          if (i >= 0) {
            rawToolNames[cleanUrl to tool] = tools[i].name
            argTypes[cleanUrl to tool] = argTypesOf(tools[i])
            argChoices[cleanUrl to tool] = argChoicesOf(tools[i])
          }
        }
        val remoteName = rawToolNames[cleanUrl to tool]
          ?: throw IOException("บริการนี้เปลี่ยนเครื่องมือแล้ว ลบแล้วเพิ่มบริการใหม่อีกครั้ง") // never a lookalike
        badChoice(arguments, argChoices[cleanUrl to tool].orEmpty())?.let { throw McpUserException(it) }
        val jsonArgs = jsonArguments(arguments, argTypes[cleanUrl to tool].orEmpty())
        val callResult = client.callTool(
          request = CallToolRequest(CallToolRequestParams(name = remoteName, arguments = jsonArgs)),
        )
        val text = callResult.content.filterIsInstance<TextContent>().joinToString("\n") { it.text }.trim()
        bytesIn = text.encodeToByteArray().size.toLong()
        if (callResult.isError == true) {
          result = "$FAILED (เซิร์ฟเวอร์แจ้งข้อผิดพลาด)"
          throw IOException(text.take(MAX_RESULT_CHARS).ifEmpty { "บริการภายนอกแจ้งข้อผิดพลาด" })
        }
        result = OK
        text.take(MAX_RESULT_CHARS)
      }
    } catch (e: TimeoutCancellationException) {
      result = "$FAILED (หมดเวลา)"
      throw IOException("เรียกใช้บริการหมดเวลา (เกิน 60 วินาที)", e)
    } catch (e: CancellationException) {
      result = "หยุดไว้"
      throw e
    } catch (e: Exception) {
      val httpCode = httpCodeOf(e)
      if (result == FAILED) result = "$FAILED (${httpCode?.let { "รหัส $it" } ?: e.javaClass.simpleName})"
      throw refused(httpCode, hasKey = !apiKey.isNullOrBlank())?.let(::McpUserException) ?: e
    } finally {
      withContext(NonCancellable) {
        runCatching { client.close() }
        log(startedAt, cleanUrl, ConnectionPurpose.MCP, bytesIn, bytesOut, result)
      }
    }
  }

  private fun transport(url: String, apiKey: String?) = StreamableHttpClientTransport(
    client = httpClient,
    url = url,
    requestBuilder = { apiKey?.let { bearerAuth(it) } },
  )

  /**
   * After connecting, the SDK opens a GET stream for what a server may push, and waits for its headers. Behind Cloudflare a
   * quiet stream sends none, so the connect hangs (seen with a real server). Haku asks and waits for one answer per call and
   * needs no pushes, so every GET gets the 405 a server without that stream would send; the SDK carries on from there.
   */
  @OptIn(InternalAPI::class)
  private fun noPushStream(request: HttpRequestBuilder): HttpClientCall = HttpClientCall(
    httpClient,
    request.build(),
    HttpResponseData(
      HttpStatusCode.MethodNotAllowed,
      GMTDate(),
      Headers.Empty,
      HttpProtocolVersion.HTTP_1_1,
      ByteReadChannel.Empty,
      request.executionContext,
    ),
  )

  private fun newSdkClient(): Client =
    Client(clientInfo = Implementation(name = "haku", version = BuildConfig.VERSION_NAME))

  private suspend fun log(
    atMs: Long,
    url: String,
    purpose: ConnectionPurpose,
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

  companion object {
    private const val TAG = "HakuMcp"
    private const val OK = "สำเร็จ"
    private const val FAILED = "ไม่สำเร็จ"
    const val TIMEOUT_MS = 15_000
    /** Tool calls: DeepWiki ask_wiki_question takes ~16 s end to end, past the 15 s describe budget. */
    const val CALL_TIMEOUT_MS = 60_000
    const val MAX_RESULT_CHARS = 2_000
    /** The server's own text ends up on cards and in prompts: bounded like everything else it sends. */
    private const val MAX_TITLE_CHARS = 80
    private const val MAX_TOOLS = 200
    private const val MAX_CHOICES_CHARS = 400

    private val STRING_ISH_TYPES = setOf("string", "number", "integer", "boolean")

    internal fun validateMcpUrl(raw: String, allowLoopbackHttp: Boolean): URI {
      val uri = try {
        URI(raw.trim()).normalize()
      } catch (_: Exception) {
        throw IllegalArgumentException("รูปแบบ URL ไม่ถูกต้อง")
      }
      val scheme = uri.scheme?.lowercase()
      val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException("ไม่พบชื่อโฮสต์ใน URL")
      val isHttps = scheme == "https"
      val isDebugLoopback = allowLoopbackHttp && scheme == "http" && host == "127.0.0.1"
      if (!isHttps && !isDebugLoopback) {
        throw IllegalArgumentException("ต้องใช้ https:// เท่านั้น")
      }
      return uri
    }

    /** Each input's declared type by slot name (the name the model fills); `type` may be one name or a list. */
    internal fun argTypesOf(tool: Tool): Map<String, McpArgType> {
      val props = tool.inputSchema.properties ?: return emptyMap()
      return props.entries.mapNotNull { (propName, element) ->
        val slotName = slotNameOf(propName).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val declared = when (val t = (element as? JsonObject)?.get("type")) {
          is JsonPrimitive -> listOfNotNull(t.contentOrNull)
          is JsonArray -> t.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
          else -> emptyList()
        }
        slotName to McpArgTypes.typeOf(declared)
      }.toMap()
    }

    /** The values an input is limited to (JSON Schema `enum`), by slot name. */
    internal fun argChoicesOf(tool: Tool): Map<String, List<String>> =
      tool.inputSchema.properties.orEmpty().entries.mapNotNull { (propName, element) ->
        val values = choicesOf(element as? JsonObject)
        slotNameOf(propName).takeIf { it.isNotEmpty() && values.isNotEmpty() }?.let { it to values }
      }.toMap()

    private fun choicesOf(schema: JsonObject?): List<String> =
      (schema?.get("enum") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    /** Null = fine, else what to tell the user. The value was approved on the card, so it is refused here, never swapped for a guess. */
    internal fun badChoice(arguments: Map<String, String>, choices: Map<String, List<String>>): String? {
      val (name, allowed) = choices.entries.firstOrNull { (k, v) -> arguments[k]?.let { it !in v } == true } ?: return null
      return "“$name” ใช้ค่า “${arguments[name].orEmpty().take(MAX_TITLE_CHARS)}” ไม่ได้ พิมพ์ใหม่โดยใช้คำใดคำหนึ่ง: ${listed(allowed)}"
    }

    private fun listed(values: List<String>) = values.joinToString(", ").replace('\r', ' ').replace('\n', ' ').take(MAX_CHOICES_CHARS)

    /** The SDK may wrap the HTTP error (connect does), so look down the causes. */
    private fun httpCodeOf(e: Throwable): Int? =
      generateSequence(e) { it.cause }.take(8).filterIsInstance<StreamableHttpError>().firstOrNull()?.code

    /**
     * What to tell the user when the service turned the key down; null for any other failure.
     * [connecting] = the key was just typed, else it is the saved one.
     */
    internal fun refused(httpCode: Int?, hasKey: Boolean, connecting: Boolean = false): String? = when {
      httpCode != 401 && httpCode != 403 -> null
      connecting && hasKey -> "บริการนี้ไม่รับกุญแจนี้ ตรวจแล้วลองใหม่"
      connecting -> "บริการนี้ต้องใช้กุญแจ ใส่กุญแจแล้วลองใหม่"
      hasKey -> "บริการนี้ไม่รับกุญแจที่บันทึกไว้ ไปที่ ตั้งค่า > ความสามารถเสริม แล้วกด “เปลี่ยนกุญแจ”"
      else -> "บริการนี้ต้องใช้กุญแจ แต่ในเครื่องไม่มีกุญแจ ไปที่ ตั้งค่า > ความสามารถเสริม แล้วกด “ใส่กุญแจ”"
    }

    /** The one place arguments become JSON before tools/call: numbers and booleans by the schema, the rest as text. */
    internal fun jsonArguments(arguments: Map<String, String>, types: Map<String, McpArgType>): JsonObject =
      JsonObject(
        McpArgTypes.coerceAll(arguments, types).mapValues { (_, v): Map.Entry<String, McpArgValue> ->
          when (v) {
            is McpArgValue.Text -> JsonPrimitive(v.value)
            is McpArgValue.Whole -> JsonPrimitive(v.value)
            is McpArgValue.Decimal -> JsonPrimitive(v.value)
            is McpArgValue.Flag -> JsonPrimitive(v.value)
          }
        },
      )

    private fun slotNameOf(propName: String) = propName.replace(';', '_').replace('=', '_').replace("?", "").trim()

    internal fun mapMcpTool(tool: Tool, name: String, host: String): SkillRecord {
      // the server's human title (MCP `title`, or annotations.title) when it sends one, else the raw name
      val title = (tool.title?.takeIf { it.isNotBlank() } ?: tool.annotations?.title?.takeIf { it.isNotBlank() } ?: tool.name)
        .replace('\r', ' ').replace('\n', ' ').trim().take(MAX_TITLE_CHARS).ifEmpty { name }
      val props = tool.inputSchema.properties ?: JsonObject(emptyMap())
      val requiredSet = tool.inputSchema.required?.toSet().orEmpty()
      val stringSlots = props.entries.mapNotNull { (propName, element) ->
        val obj = element as? JsonObject
        val type = obj?.get("type")?.let { (it as? JsonPrimitive)?.contentOrNull }?.lowercase()
        if (type != null && type !in STRING_ISH_TYPES) return@mapNotNull null
        val slotName = slotNameOf(propName)
        if (slotName.isEmpty()) return@mapNotNull null
        val choices = choicesOf(obj)
        val slotDesc = listOfNotNull(
          obj?.get("description")?.let { (it as? JsonPrimitive)?.contentOrNull },
          "one of: ${listed(choices)}".takeIf { choices.isNotEmpty() },
        ).joinToString(" ").takeIf { it.isNotEmpty() }
          ?.replace(';', ',')
          ?.replace('\r', ' ')
          ?.replace('\n', ' ')
          ?.trim()
          ?.takeIf { it.isNotEmpty() }
          ?: slotName
        SkillSlot(name = slotName, description = slotDesc, required = propName in requiredSet)
      }.distinctBy { it.name }

      val readOnly = tool.annotations?.readOnlyHint == true
      val choice = McpToolSlots.choose(stringSlots, props.size, props.keys.count { it in requiredSet }, readOnly)
      val baseDesc = tool.description.orEmpty().replace('\r', ' ').replace('\n', ' ').trim().take(SkillRecord.MAX_INSTRUCTION_CHARS).ifEmpty { title }
      val description = when (choice.refusal) {
        McpToolSlots.McpToolRefusal.TOO_MANY -> "${McpServerStore.TOO_MANY_SLOTS_PREFIX}$baseDesc"
        McpToolSlots.McpToolRefusal.UNFILLABLE_REQUIRED -> "${McpServerStore.UNFILLABLE_PREFIX}$baseDesc"
        null -> baseDesc
      }
      return SkillRecord(
        name = name,
        title = title,
        description = description,
        instructions = baseDesc,
        slots = choice.slots,
        action = SkillActions.MCP_ACTION,
        source = SkillSource.MCP,
        enabled = false,
        server = host,
        readOnly = readOnly,
      )
    }
  }
}
