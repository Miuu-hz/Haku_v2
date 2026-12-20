package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.AiChatClient
import com.bbpillow.haku.network.external.AiChatSetupStage
import com.bbpillow.haku.network.external.AiConnectCode
import com.bbpillow.haku.network.external.PcLinkConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Result of one of the three AI-chat ops. Never carries a code, id or label into a message. */
internal sealed interface SetupResult<out T> {
  data class Ok<T>(val value: T) : SetupResult<T>

  data class Err(val kind: Kind, val code: String? = null) : SetupResult<Nothing>

  enum class Kind { NOT_CONNECTED, UNPAIRED, OFFLINE, REJECTED, BAD_REPLY }
}

private val setupJson = Json { ignoreUnknownKeys = true }
private val CODE_REGEX = Regex("^[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}$")
private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
private val SERVER_ERROR_CODES = setOf("bad_request", "not_found", "too_many", "internal")
private const val MAX_REPLY_BYTES = 64 * 1024
private const val MAX_CLIENTS = 200
private const val MAX_REPLY_LABEL_CHARS = 120
private const val MIN_TTL_MS = 1_000L
private const val MAX_TTL_MS = 3_600_000L
internal const val SETUP_FAILED = "ขอรหัสเชื่อมต่อไม่สำเร็จ กรุณาลองใหม่"

internal fun setupRequest(op: String, vararg fields: Pair<String, String>): ByteArray =
  setupJson.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
      put("v", 1)
      put("op", op)
      for ((k, v) in fields) put(k, v)
    },
  ).toByteArray(Charsets.UTF_8)

private fun JsonObject.strictLong(key: String): Long? {
  val p = this[key] as? JsonPrimitive ?: return null
  if (p.isString || !Regex("^-?\\d{1,15}$").matches(p.content)) return null
  return p.content.toLongOrNull()
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Common reply frame: `{"v":1,"ok":true,...}` or `{"v":1,"ok":false,"error":{"code",...}}`. */
private fun parseFrame(res: PcLinkTaskRpcResult): SetupResult<JsonObject> {
  val body = when (res) {
    is PcLinkTaskRpcResult.Ok -> res.bodyUtf8
    PcLinkTaskRpcResult.NotConnected -> return SetupResult.Err(SetupResult.Kind.NOT_CONNECTED)
    PcLinkTaskRpcResult.Unpaired -> return SetupResult.Err(SetupResult.Kind.UNPAIRED)
    PcLinkTaskRpcResult.SessionExpired, PcLinkTaskRpcResult.PcOffline -> return SetupResult.Err(SetupResult.Kind.OFFLINE)
    is PcLinkTaskRpcResult.HttpError ->
      return SetupResult.Err(if (res.httpStatus >= 500) SetupResult.Kind.OFFLINE else SetupResult.Kind.BAD_REPLY)
    is PcLinkTaskRpcResult.BadReply -> return SetupResult.Err(SetupResult.Kind.BAD_REPLY)
  }
  val bad = SetupResult.Err(SetupResult.Kind.BAD_REPLY)
  if (body.size > MAX_REPLY_BYTES) return bad
  val obj = try {
    setupJson.parseToJsonElement(String(body, Charsets.UTF_8)) as? JsonObject
  } catch (_: Exception) {
    null
  } ?: return bad
  if (obj.strictLong("v") != 1L) return bad
  val ok = (obj["ok"] as? JsonPrimitive)?.takeIf { !it.isString }?.content
  return when (ok) {
    "true" -> SetupResult.Ok(obj)
    "false" -> {
      val code = (obj["error"] as? JsonObject)?.string("code")
      if (code in SERVER_ERROR_CODES) SetupResult.Err(SetupResult.Kind.REJECTED, code) else bad
    }
    else -> bad
  }
}

/** Strict parse of the `ai.connect_code` reply. [nowMs] starts the countdown: ttlMs from now, never the server clock. */
internal fun parseConnectCode(res: PcLinkTaskRpcResult, nowMs: Long): SetupResult<AiConnectCode> {
  val obj = when (val f = parseFrame(res)) {
    is SetupResult.Ok -> f.value
    is SetupResult.Err -> return f
  }
  val bad = SetupResult.Err(SetupResult.Kind.BAD_REPLY)
  val code = obj.string("code")?.takeIf { CODE_REGEX.matches(it) } ?: return bad
  if (obj.string("url") != PcLinkConstants.AI_CHAT_MCP_URL) return bad
  val ttl = obj.strictLong("ttlMs")?.takeIf { it in MIN_TTL_MS..MAX_TTL_MS } ?: return bad
  if (obj.strictLong("expiresAtMs") == null) return bad
  return SetupResult.Ok(AiConnectCode(code, PcLinkConstants.AI_CHAT_MCP_URL, nowMs + ttl))
}

internal fun parseClients(res: PcLinkTaskRpcResult): SetupResult<List<AiChatClient>> {
  val obj = when (val f = parseFrame(res)) {
    is SetupResult.Ok -> f.value
    is SetupResult.Err -> return f
  }
  val bad = SetupResult.Err(SetupResult.Kind.BAD_REPLY)
  val arr = obj["clients"] as? JsonArray ?: return bad
  if (arr.size > MAX_CLIENTS) return bad
  val list = arr.map { el ->
    val c = el as? JsonObject ?: return bad
    val id = c.string("id")?.takeIf { UUID_REGEX.matches(it) } ?: return bad
    val label = c.string("label")?.takeIf { it.length <= MAX_REPLY_LABEL_CHARS } ?: return bad
    val created = c.strictLong("createdMs")?.takeIf { it >= 0 } ?: return bad
    val last = when (c["lastUsedMs"]) {
      null, JsonNull -> null
      else -> c.strictLong("lastUsedMs")?.takeIf { it >= 0 } ?: return bad
    }
    AiChatClient(id.lowercase(), label, created, last)
  }
  if (list.map { it.id }.toSet().size != list.size) return bad
  return SetupResult.Ok(list)
}

internal fun parseRevoke(res: PcLinkTaskRpcResult): SetupResult<Unit> = when (val f = parseFrame(res)) {
  is SetupResult.Ok -> SetupResult.Ok(Unit)
  is SetupResult.Err -> f
}

/** Revokes that could not reach the server yet. Kept as a set of client ids; [save] must persist (survives a restart). */
internal class PendingRevokes(private val load: () -> Set<String>, private val save: (Set<String>) -> Unit) {
  @Synchronized fun all(): Set<String> = load()

  // load-then-save must not interleave: a revoke added while another is being removed would be lost
  @Synchronized fun add(id: String) = save(load() + id)

  @Synchronized fun remove(id: String) = save(load() - id)
}

/**
 * The three AI-chat ops of the gateway contract over the encrypted task channel ([send]), plus the sheet state
 * ([stage], memory only). The local revoke always comes first; this only tells the server.
 */
internal class AiChatSetup(
  private val send: suspend (ByteArray) -> PcLinkTaskRpcResult,
  private val pending: PendingRevokes,
  private val nowMs: () -> Long = System::currentTimeMillis,
  private val onError: (Exception) -> Unit = {},
) {
  private val _stage = MutableStateFlow<AiChatSetupStage>(AiChatSetupStage.Closed)
  val stage: StateFlow<AiChatSetupStage> = _stage
  private val stepLock = Any()
  private var step: Job? = null

  /**
   * Runs one step of the sheet; its result shows only if the sheet is still waiting for this very step. The job lives
   * here and not in the screen, so closing works after a rotation too and a late code never appears.
   */
  fun run(scope: CoroutineScope, block: suspend () -> AiChatSetupStage) {
    synchronized(stepLock) {
      step?.cancel()
      _stage.value = AiChatSetupStage.Working
      step = scope.launch {
        val next = try {
          block()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          onError(e)
          AiChatSetupStage.Failed(SETUP_FAILED)
        }
        val me = coroutineContext[Job]
        synchronized(stepLock) { if (step === me) _stage.value = next }
      }
    }
  }

  fun close() {
    synchronized(stepLock) {
      step?.cancel()
      step = null
      _stage.value = AiChatSetupStage.Closed
    }
  }

  /** A new chat used the code in [shown]; ignored when the sheet moved on. */
  fun joined(shown: AiChatSetupStage.Showing, label: String): Boolean =
    _stage.compareAndSet(shown, AiChatSetupStage.Joined(label))

  private val flushLock = Mutex()

  suspend fun connectCode(label: String): SetupResult<AiConnectCode> =
    parseConnectCode(send(setupRequest("ai.connect_code", "label" to label)), nowMs())

  suspend fun clients(): SetupResult<List<AiChatClient>> = parseClients(send(setupRequest("ai.clients")))

  /** Keeps the revoke until the server has it (or says it never knew the id), so a revoked chat never comes back. */
  suspend fun revoke(id: String) {
    if (!UUID_REGEX.matches(id)) return
    pending.add(id)
    flushPending()
  }

  suspend fun flushPending() = flushLock.withLock {
    for (id in pending.all()) {
      when (val r = parseRevoke(send(setupRequest("ai.revoke", "id" to id)))) {
        is SetupResult.Ok -> pending.remove(id)
        is SetupResult.Err -> when {
          r.kind == SetupResult.Kind.REJECTED && r.code == "not_found" -> pending.remove(id)
          r.kind == SetupResult.Kind.REJECTED || r.kind == SetupResult.Kind.BAD_REPLY -> Unit
          else -> return@withLock
        }
      }
    }
  }

  fun pendingIds(): Set<String> = pending.all()
}
