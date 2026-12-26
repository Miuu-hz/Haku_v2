package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.PairingSecrets
import com.bbpillow.haku.network.external.PcLinkConstants
import com.bbpillow.haku.network.external.PcLinkCrypto
import com.bbpillow.haku.network.external.PcLinkEnvelope
import com.bbpillow.haku.network.external.PcLinkRecord
import com.bbpillow.haku.network.external.PcLinkReplayWindow
import com.bbpillow.haku.network.external.SessionKeys
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class PcLinkHttpResponse(
  val status: Int,
  val body: ByteArray,
)

internal interface PcLinkHttpTransport {
  fun request(
    method: String,
    url: String,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray? = null,
    connectTimeoutMs: Int,
    readTimeoutMs: Int,
  ): PcLinkHttpResponse

  fun abortActive() {}
}

internal class HttpUrlConnectionTransport : PcLinkHttpTransport {
  private val activeConnections = Collections.newSetFromMap(ConcurrentHashMap<HttpURLConnection, Boolean>())

  override fun request(
    method: String,
    url: String,
    headers: Map<String, String>,
    body: ByteArray?,
    connectTimeoutMs: Int,
    readTimeoutMs: Int,
  ): PcLinkHttpResponse {
    val conn = (URL(url).openConnection() as HttpURLConnection)
    activeConnections.add(conn)
    try {
      conn.requestMethod = method
      conn.connectTimeout = connectTimeoutMs
      conn.readTimeout = readTimeoutMs
      conn.useCaches = false
      conn.instanceFollowRedirects = false
      for ((k, v) in headers) {
        conn.setRequestProperty(k, v)
      }
      if (method == "POST") {
        val payload = body ?: ByteArray(0)
        if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
          conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(payload.size)
        conn.outputStream.use { it.write(payload) }
      }
      val status = conn.responseCode
      val stream = if (status in 200..399) conn.inputStream else conn.errorStream
      val respBytes = if (stream != null) {
        stream.use { input ->
          val out = ByteArrayOutputStream()
          val buf = ByteArray(8 * 1024)
          var total = 0
          while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_RESPONSE_BYTES) {
              throw IOException("Response exceeds max size")
            }
            out.write(buf, 0, n)
          }
          out.toByteArray()
        }
      } else {
        ByteArray(0)
      }
      return PcLinkHttpResponse(status = status, body = respBytes)
    } finally {
      activeConnections.remove(conn)
      runCatching { conn.disconnect() }
    }
  }

  override fun abortActive() {
    for (conn in activeConnections.toList()) {
      runCatching { conn.disconnect() }
    }
  }

  private companion object {
    const val MAX_RESPONSE_BYTES = 512 * 1024
  }
}

internal class PcLinkException(
  val code: String,
  override val message: String,
) : Exception(message)

internal class PcLinkApiException(
  val httpStatus: Int,
  val code: String?,
  override val message: String,
) : Exception(message)

data class PendingPairing(
  val mailbox: String,
  val pairId: String,
  val desktopId: String,
  val desktopName: String,
  val sas6: String,
  val secrets: PairingSecrets,
)

sealed interface PcLinkTaskRpcResult {
  class Ok(val bodyUtf8: ByteArray) : PcLinkTaskRpcResult {
    override fun equals(other: Any?): Boolean =
      this === other || (other is Ok && bodyUtf8.contentEquals(other.bodyUtf8))

    override fun hashCode(): Int = bodyUtf8.contentHashCode()
  }

  data object NotConnected : PcLinkTaskRpcResult
  data object SessionExpired : PcLinkTaskRpcResult
  data object Unpaired : PcLinkTaskRpcResult
  data object PcOffline : PcLinkTaskRpcResult
  data class HttpError(val httpStatus: Int, val code: String?) : PcLinkTaskRpcResult
  data class BadReply(val reason: String) : PcLinkTaskRpcResult
}

/**
 * Outbound Haku Phone Link v1 client:
 * - Commit / Reveal / Confirm ECDH P-256 pairing with 6-digit SAS
 * - Signed session handshake (`POST /phone/session`)
 * - Signed long-poll (`GET /phone/poll/<sessionId>`) + 4-worker E2E-encrypted MCP dispatch (`POST /phone/reply/<sessionId>/<reqId>`)
 *
 * Pure JVM/JDK implementation (no Android framework stubs) so unit tests run directly on the JVM.
 */
internal class PcLinkClient(
  private val transport: PcLinkHttpTransport = HttpUrlConnectionTransport(),
  private val clock: () -> Long = System::currentTimeMillis,
  private val sleepOverride: ((Long) -> Unit)? = null,
  relayBaseUrl: String = PcLinkConstants.DEFAULT_RELAY_BASE_URL,
  allowInsecureForTests: Boolean = false,
  private val log: (String) -> Unit = {},
) {
  private class RunHandle(
    val link: PcLinkRecord,
    private val authKey: ByteArray,
    val onStatus: (PcLinkConnStatus) -> Unit,
    val onUnpaired: () -> Unit,
  ) {
    @Volatile var cancelled: Boolean = false
    val sessionRef = AtomicReference<ActiveSession?>(null)
    val unpairedFired = AtomicBoolean(false)
    private val keyLock = Any()
    private var keyZeroed = false

    fun copyAuthKeyOrNull(): ByteArray? = synchronized(keyLock) {
      if (cancelled || keyZeroed) null else authKey.copyOf()
    }

    fun zeroAuthKey() {
      synchronized(keyLock) {
        if (!keyZeroed) {
          keyZeroed = true
          authKey.fill(0)
        }
      }
    }
  }

  private val relayBase: String = normalizeRelayBaseUrl(relayBaseUrl, allowInsecureForTests)
  private val json = Json { ignoreUnknownKeys = true }
  private val lifecycleLock = Any()
  private val wakeLock = ReentrantLock()
  private val wakeCondition = wakeLock.newCondition()

  @Volatile private var activeRun: RunHandle? = null
  private var lastNotifiedNetworkAvailable: Boolean? = null
  private var pollThread: Thread? = null
  private var dispatchPool: ExecutorService? = null

  val running: Boolean get() = activeRun?.let { !it.cancelled } == true
  val hasActiveSession: Boolean
    get() = activeRun?.let { !it.cancelled && it.sessionRef.get() != null } == true

  fun startPairing(
    pairingCode: String,
    phoneId: String,
    phoneLabel: String,
  ): PendingPairing {
    val code = normalizePairingCode(pairingCode)
    val cleanPhoneId = phoneId.trim()
    require(ID_REGEX.matches(cleanPhoneId)) { "Invalid phoneId" }
    return pairOnMailbox(lookupMailbox(code), cleanPhoneId, phoneLabel)
  }

  /**
   * AI-chat slot: opens a pairing window on the gateway and pairs on it, no code and no digits. The phone and the
   * server share one HTTPS origin, so TLS to that one host is the trust anchor and the phone confirms by itself.
   * Never log the returned record: it holds the mailbox and the root key.
   */
  fun enroll(phoneId: String, phoneLabel: String): PcLinkRecord {
    val cleanPhoneId = phoneId.trim()
    require(ID_REGEX.matches(cleanPhoneId)) { "Invalid phoneId" }
    val resp = transport.request(
      method = "POST",
      url = "$relayBase/enroll",
      headers = mapOf("Content-Type" to "application/json; charset=utf-8"),
      body = ENROLL_BODY_BYTES,
      connectTimeoutMs = CONNECT_TIMEOUT_MS,
      readTimeoutMs = DEFAULT_READ_TIMEOUT_MS,
    )
    if (resp.status != 200) throw apiException(resp, "Enroll failed")
    val obj = parseJsonObject(resp.body) ?: throw PcLinkException("invalid_response", "Invalid enroll response")
    if (obj.optStrictInt("v") != 1 || obj.optStrictLong("expiresAtMs") == null) {
      throw PcLinkException("invalid_response", "Invalid enroll response")
    }
    val mailbox = validateMailbox(obj.optNonEmptyString("mailbox") ?: throw PcLinkException("invalid_mailbox", "Invalid mailbox"))
    val pending = pairOnMailbox(mailbox, cleanPhoneId, phoneLabel)
    try {
      return confirmPairing(pending)
    } catch (e: Exception) {
      cancelPairing(pending)
      throw e
    } finally {
      pending.secrets.rootKey.fill(0)
      pending.secrets.authKey.fill(0)
    }
  }

  /** Hello + reveal on [mailbox]; shared by the desktop code flow and [enroll]. */
  private fun pairOnMailbox(mailbox: String, cleanPhoneId: String, phoneLabel: String): PendingPairing {
    val cleanPhoneLabel = phoneLabel.trim().take(64).ifEmpty { "Android" }
    val kp = PcLinkCrypto.generateP256KeyPair()
    val saltPhone = PcLinkCrypto.randomBytes(16)
    val saltPhoneB64 = PcLinkCrypto.encodeBase64Url(saltPhone)
    val commitB64 = PcLinkCrypto.encodeBase64Url(PcLinkCrypto.computeCommit(kp.publicSpkiDer, saltPhone))

    val helloReq = buildJsonObject {
      put("v", 1)
      put("phoneId", cleanPhoneId)
      put("phoneLabel", cleanPhoneLabel)
      put("commit", commitB64)
    }
    val helloResp = postJson(mailbox, "/phone/pair/hello", helloReq)
    if (helloResp.status != 200) {
      throw apiException(helloResp, "Pairing hello failed")
    }
    val helloObj = parseJsonObject(helloResp.body) ?: throw PcLinkException("invalid_response", "Invalid hello response")
    if (helloObj.optStrictInt("v") != 1) throw PcLinkException("invalid_version", "Unsupported protocol version")
    val pairId = helloObj.optNonEmptyString("pairId")?.takeIf { HEX32_REGEX.matches(it) }
      ?: throw PcLinkException("invalid_response", "Invalid pairId")
    val desktopId = helloObj.optNonEmptyString("desktopId")?.takeIf { ID_REGEX.matches(it) }
      ?: throw PcLinkException("invalid_response", "Invalid desktopId")
    val desktopName = helloObj.optNonEmptyString("desktopName")?.take(64)
      ?: throw PcLinkException("invalid_response", "Invalid desktopName")
    val pcPubB64 = helloObj.optNonEmptyString("pcPub")
      ?: throw PcLinkException("invalid_response", "Missing pcPub")
    val saltPcB64 = helloObj.optNonEmptyString("saltPc")
      ?: throw PcLinkException("invalid_response", "Missing saltPc")

    val pcPubBytes = try {
      PcLinkCrypto.decodeBase64Url(pcPubB64).also { PcLinkCrypto.validateP256SpkiDer(it) }
    } catch (e: Exception) {
      throw PcLinkException("invalid_pc_pub", "Invalid PC public key")
    }
    val saltPcBytes = try {
      PcLinkCrypto.decodeBase64Url(saltPcB64).also { require(it.size == 16) }
    } catch (e: Exception) {
      throw PcLinkException("invalid_salt", "Invalid PC salt")
    }

    val revealReq = buildJsonObject {
      put("v", 1)
      put("pairId", pairId)
      put("phonePub", kp.publicSpkiB64Url)
      put("saltPhone", saltPhoneB64)
    }
    val revealResp = postJson(mailbox, "/phone/pair/reveal", revealReq)
    if (revealResp.status != 200) {
      throw apiException(revealResp, "Pairing reveal failed")
    }
    val revealObj = parseJsonObject(revealResp.body) ?: throw PcLinkException("invalid_response", "Invalid reveal response")
    if (revealObj.optStrictInt("v") != 1 ||
      revealObj.optNonEmptyString("pairId") != pairId ||
      revealObj.optNonEmptyString("status") != "waiting_confirm"
    ) {
      throw PcLinkException("invalid_response", "Unexpected reveal state")
    }

    val ecdhSecret = PcLinkCrypto.ecdh(kp.privateKey, pcPubBytes)
    val secrets = try {
      PcLinkCrypto.derivePairingSecrets(
        ecdhSecret = ecdhSecret,
        pairId = pairId,
        desktopId = desktopId,
        phoneId = cleanPhoneId,
        pcPubDer = pcPubBytes,
        phonePubDer = kp.publicSpkiDer,
        saltPc = saltPcBytes,
        saltPhone = saltPhone,
      )
    } finally {
      ecdhSecret.fill(0)
    }

    return PendingPairing(
      mailbox = mailbox,
      pairId = pairId,
      desktopId = desktopId,
      desktopName = desktopName,
      sas6 = secrets.sas6,
      secrets = secrets,
    )
  }

  fun confirmPairing(pending: PendingPairing): PcLinkRecord {
    val req = buildJsonObject {
      put("v", 1)
      put("pairId", pending.pairId)
      put("confirmMac", pending.secrets.confirmMacB64Url)
    }
    val resp = postJson(pending.mailbox, "/phone/pair/confirm", req)
    if (resp.status != 200) {
      throw apiException(resp, "Pairing confirm failed")
    }
    val obj = parseJsonObject(resp.body) ?: throw PcLinkException("invalid_response", "Invalid confirm response")
    if (obj.optStrictInt("v") != 1 || obj.optNonEmptyString("pairId") != pending.pairId) {
      throw PcLinkException("invalid_response", "Invalid confirm response")
    }
    val serverMacB64 = obj.optNonEmptyString("serverMac")
      ?: throw PcLinkException("invalid_response", "Missing serverMac")
    val serverMacBytes = try {
      PcLinkCrypto.decodeBase64Url(serverMacB64)
    } catch (_: Exception) {
      throw PcLinkException("server_mac_mismatch", "Invalid serverMac encoding")
    }
    val expectedServerMac = PcLinkCrypto.decodeBase64Url(pending.secrets.serverMacB64Url)
    if (serverMacBytes.size != 32 || !PcLinkCrypto.constantTimeEquals(serverMacBytes, expectedServerMac)) {
      throw PcLinkException("server_mac_mismatch", "Server confirmation MAC mismatch")
    }
    return PcLinkRecord(
      pairId = pending.pairId,
      desktopId = pending.desktopId,
      desktopName = pending.desktopName,
      mailbox = pending.mailbox,
      rootKeyBase64Url = PcLinkCrypto.encodeBase64Url(pending.secrets.rootKey),
      createdEpochMs = clock(),
    )
  }

  fun cancelPairing(pending: PendingPairing) {
    runCatching {
      val req = buildJsonObject {
        put("v", 1)
        put("pairId", pending.pairId)
      }
      postJson(pending.mailbox, "/phone/pair/cancel", req)
    }
  }

  /** False = the PC was not told (offline, refused), so it still keeps what it has. */
  fun notifyUnpaired(link: PcLinkRecord): Boolean {
    var rootKey: ByteArray? = null
    var authKey: ByteArray? = null
    try {
      validateMailbox(link.mailbox)
      require(HEX32_REGEX.matches(link.pairId)) { "Invalid pairId" }
      val decoded = PcLinkCrypto.decodeBase64Url(link.rootKeyBase64Url)
      rootKey = decoded
      require(decoded.size == 32) { "Invalid rootKey length" }
      val derived = PcLinkCrypto.deriveAuthKey(decoded, link.pairId)
      authKey = derived
      val resp = signedRequest(
        mailbox = link.mailbox,
        method = "POST",
        path = "/phone/unpair",
        pairId = link.pairId,
        authKey = derived,
        body = UNPAIR_BODY_BYTES,
        readTimeoutMs = UNPAIR_READ_TIMEOUT_MS,
      )
      if (resp.status != 200) {
        log("unpair_notify_http status=${resp.status} code=${parseErrorCode(resp.body) ?: "unknown"}")
      }
      return resp.status == 200 || (resp.status == 401 && parseErrorCode(resp.body) == "unpaired")
    } catch (e: Exception) {
      log("unpair_notify_error type=${e::class.simpleName}")
      return false
    } finally {
      rootKey?.fill(0)
      authKey?.fill(0)
    }
  }

  fun start(
    link: PcLinkRecord,
    isNetworkReady: () -> Boolean,
    onStatus: (PcLinkConnStatus) -> Unit,
    onUnpaired: () -> Unit,
    dispatchJsonRpc: (ByteArray) -> McpHttpResponse,
  ) {
    validateMailbox(link.mailbox)
    require(HEX32_REGEX.matches(link.pairId)) { "Invalid pairId" }
    val rootKey = PcLinkCrypto.decodeBase64Url(link.rootKeyBase64Url)
    require(rootKey.size == 32) { "Invalid rootKey length" }
    val authKey = PcLinkCrypto.deriveAuthKey(rootKey, link.pairId)
    val cleanLink = link

    synchronized(lifecycleLock) {
      val cur = activeRun
      if (cur != null && !cur.cancelled && cur.link == cleanLink && pollThread?.isAlive == true) {
        rootKey.fill(0)
        authKey.fill(0)
        return
      }
      stopLocked()
      wakeLock.withLock { lastNotifiedNetworkAvailable = null }
      val run = RunHandle(cleanLink, authKey, onStatus, onUnpaired)
      activeRun = run
      val workerCounter = AtomicInteger(1)
      val threadFactory = ThreadFactory { r ->
        Thread(r, "HakuPcLinkWork-${workerCounter.getAndIncrement()}").apply { isDaemon = true }
      }
      val pool = ThreadPoolExecutor(
        DISPATCH_THREADS,
        DISPATCH_THREADS,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(MAX_DISPATCH_QUEUE),
        threadFactory,
        ThreadPoolExecutor.AbortPolicy(),
      )
      dispatchPool = pool
      val thread = Thread(
        {
          runLoop(
            run = run,
            link = cleanLink,
            rootKey = rootKey,
            pool = pool,
            isNetworkReady = isNetworkReady,
            dispatchJsonRpc = dispatchJsonRpc,
          )
        },
        "HakuPcLinkPoll",
      ).apply { isDaemon = true }
      pollThread = thread
      thread.start()
    }
  }

  fun sendTaskRpc(payloadUtf8: ByteArray): PcLinkTaskRpcResult {
    val run = activeRun ?: return PcLinkTaskRpcResult.NotConnected
    if (run.cancelled) return PcLinkTaskRpcResult.NotConnected
    val active = run.sessionRef.get() ?: return PcLinkTaskRpcResult.NotConnected
    val link = run.link
    val reqId = PcLinkCrypto.randomHex(16)
    val sealed = active.sealOutbound(link.pairId, reqId, payloadUtf8)
    if (sealed == null) {
      log("task_rpc_seq_rollover")
      if (!run.cancelled && run.sessionRef.compareAndSet(active, null)) {
        runCatching { transport.abortActive() }
      }
      return PcLinkTaskRpcResult.SessionExpired
    }
    val sealedJson = encodeEnvelope(sealed).toByteArray(Charsets.UTF_8)
    val taskPath = "/phone/task/${active.sessionId}"
    val authKeyCopy = run.copyAuthKeyOrNull() ?: return PcLinkTaskRpcResult.NotConnected
    val resp = try {
      if (run.cancelled) return PcLinkTaskRpcResult.NotConnected
      signedRequest(
        mailbox = link.mailbox,
        method = "POST",
        path = taskPath,
        pairId = link.pairId,
        authKey = authKeyCopy,
        body = sealedJson,
        readTimeoutMs = DEFAULT_READ_TIMEOUT_MS,
      )
    } catch (e: IOException) {
      log("task_rpc_io_error type=${e::class.simpleName}")
      return when {
        run.cancelled -> PcLinkTaskRpcResult.NotConnected
        run.sessionRef.get() !== active -> PcLinkTaskRpcResult.SessionExpired
        else -> PcLinkTaskRpcResult.PcOffline
      }
    } catch (e: Exception) {
      log("task_rpc_error type=${e::class.simpleName}")
      return when {
        run.cancelled -> PcLinkTaskRpcResult.NotConnected
        run.sessionRef.get() !== active -> PcLinkTaskRpcResult.SessionExpired
        else -> PcLinkTaskRpcResult.PcOffline
      }
    } finally {
      authKeyCopy.fill(0)
    }

    if (run.cancelled) return PcLinkTaskRpcResult.NotConnected

    return when (resp.status) {
      200 -> {
        val envelope = parseEnvelope(resp.body)
        if (envelope == null || !HEX32_REGEX.matches(envelope.reqId)) {
          log("task_rpc_bad_reply invalid_envelope")
          return PcLinkTaskRpcResult.BadReply("invalid_envelope")
        }
        if (envelope.reqId != reqId) {
          log("task_rpc_bad_reply req_id_mismatch")
          return PcLinkTaskRpcResult.BadReply("req_id_mismatch")
        }
        val plaintext = try {
          active.openInbound(
            envelope = envelope,
            expectedPairId = link.pairId,
            expectedReqId = reqId,
          )
        } catch (e: Exception) {
          log("task_rpc_bad_reply open_failed type=${e::class.simpleName}")
          return PcLinkTaskRpcResult.BadReply("open_failed")
        }
        PcLinkTaskRpcResult.Ok(plaintext)
      }
      401 -> {
        val code = parseErrorCode(resp.body)
        log("task_rpc_http status=401 code=${code ?: "unknown"}")
        if (code == "unpaired") {
          triggerUnpaired(run)
          PcLinkTaskRpcResult.Unpaired
        } else {
          PcLinkTaskRpcResult.HttpError(401, code)
        }
      }
      404 -> {
        val code = parseErrorCode(resp.body)
        log("task_rpc_http status=404 code=${code ?: "unknown"}")
        if (code == "session_expired") {
          if (!run.cancelled && run.sessionRef.compareAndSet(active, null)) {
            runCatching { transport.abortActive() }
          }
          PcLinkTaskRpcResult.SessionExpired
        } else {
          PcLinkTaskRpcResult.HttpError(404, code)
        }
      }
      409 -> {
        val code = parseErrorCode(resp.body)
        log("task_rpc_http status=409 code=${code ?: "unknown"}")
        if (code == "session_replaced") {
          if (!run.cancelled && run.sessionRef.compareAndSet(active, null)) {
            runCatching { transport.abortActive() }
          }
          PcLinkTaskRpcResult.SessionExpired
        } else {
          PcLinkTaskRpcResult.HttpError(409, code)
        }
      }
      503, 504 -> {
        log("task_rpc_http status=${resp.status} code=${parseErrorCode(resp.body) ?: "unknown"}")
        PcLinkTaskRpcResult.PcOffline
      }
      else -> {
        val code = parseErrorCode(resp.body)
        log("task_rpc_http status=${resp.status} code=${code ?: "unknown"}")
        PcLinkTaskRpcResult.HttpError(resp.status, code)
      }
    }
  }

  fun stop() {
    synchronized(lifecycleLock) {
      stopLocked()
    }
  }

  fun notifyNetworkChanged(available: Boolean = true) {
    if (!available) {
      wakeLock.withLock {
        lastNotifiedNetworkAvailable = false
      }
      runCatching { transport.abortActive() }
      wakeLock.withLock {
        wakeCondition.signalAll()
      }
      return
    }
    wakeLock.withLock {
      if (lastNotifiedNetworkAvailable != true) {
        wakeCondition.signalAll()
      }
      lastNotifiedNetworkAvailable = true
    }
  }

  private fun stopLocked() {
    // Nothing running: don't abort connections that belong to pairing calls.
    if (activeRun == null && pollThread == null && dispatchPool == null) return
    activeRun?.let {
      it.cancelled = true
      it.sessionRef.set(null)
    }
    activeRun = null
    runCatching { transport.abortActive() }
    wakeLock.withLock {
      lastNotifiedNetworkAvailable = null
      wakeCondition.signalAll()
    }
    pollThread?.interrupt()
    pollThread = null
    dispatchPool?.shutdownNow()
    dispatchPool = null
  }

  private fun triggerUnpaired(run: RunHandle) {
    val shouldNotify = synchronized(lifecycleLock) {
      if (run.cancelled) return
      run.cancelled = true
      run.sessionRef.set(null)
      if (activeRun === run) {
        activeRun = null
        runCatching { transport.abortActive() }
        pollThread?.interrupt()
        pollThread = null
        dispatchPool?.shutdownNow()
        dispatchPool = null
      }
      run.unpairedFired.compareAndSet(false, true)
    }
    wakeLock.withLock { wakeCondition.signalAll() }
    if (shouldNotify) {
      run.onStatus(PcLinkConnStatus.OFF)
      run.onUnpaired()
    }
  }

  private fun runLoop(
    run: RunHandle,
    link: PcLinkRecord,
    rootKey: ByteArray,
    pool: ExecutorService,
    isNetworkReady: () -> Boolean,
    dispatchJsonRpc: (ByteArray) -> McpHttpResponse,
  ) {
    fun emitStatus(status: PcLinkConnStatus) {
      if (!run.cancelled) run.onStatus(status)
    }

    val sessionRef = run.sessionRef
    var backoffIdx = 0
    var consecutiveSessionResets = 0

    try {
      while (!run.cancelled) {
        if (!isNetworkReady()) {
          sessionRef.set(null)
          backoffIdx = 0
          consecutiveSessionResets = 0
          emitStatus(PcLinkConnStatus.WAITING_NETWORK)
          waitForNetworkOrStop(run, isNetworkReady)
          continue
        }

        val active = sessionRef.get() ?: run {
          emitStatus(PcLinkConnStatus.CONNECTING)
          val authKeyCopy = run.copyAuthKeyOrNull() ?: return
          val res = try {
            openSession(link, rootKey, authKeyCopy)
          } finally {
            authKeyCopy.fill(0)
          }
          if (run.cancelled) return
          when (res) {
            is SessionOpenResult.Ok -> {
              sessionRef.set(res.session)
              emitStatus(PcLinkConnStatus.CONNECTED)
              res.session
            }
            is SessionOpenResult.Unpaired -> {
              log("session_unpaired")
              triggerUnpaired(run)
              return
            }
            is SessionOpenResult.RetryableFailure -> {
              if (!run.cancelled && isNetworkReady()) {
                emitStatus(PcLinkConnStatus.PC_OFFLINE)
                sleepBackoff(run, BACKOFF_MS[backoffIdx], isNetworkReady)
                backoffIdx = minOf(backoffIdx + 1, BACKOFF_MS.lastIndex)
              }
              null
            }
          }
        } ?: continue

        if (active.currentSendSeq() >= PcLinkConstants.MAX_SEQ) {
          log("session_seq_rollover")
          sessionRef.set(null)
          continue
        }

        val pollPath = "/phone/poll/${active.sessionId}"
        val pollAuthKey = run.copyAuthKeyOrNull() ?: return
        val pollResp = try {
          signedRequest(
            mailbox = link.mailbox,
            method = "GET",
            path = pollPath,
            pairId = link.pairId,
            authKey = pollAuthKey,
            body = null,
            readTimeoutMs = POLL_READ_TIMEOUT_MS,
          )
        } catch (e: Exception) {
          if (run.cancelled) return
          if (sessionRef.get() == null) {
            consecutiveSessionResets++
            if (consecutiveSessionResets == 1) {
              backoffIdx = 0
              continue
            }
          }
          log("poll_error type=${e::class.simpleName}")
          if (!run.cancelled && isNetworkReady()) {
            emitStatus(PcLinkConnStatus.PC_OFFLINE)
            sleepBackoff(run, BACKOFF_MS[backoffIdx], isNetworkReady)
            backoffIdx = minOf(backoffIdx + 1, BACKOFF_MS.lastIndex)
          }
          continue
        } finally {
          pollAuthKey.fill(0)
        }

        if (run.cancelled) return

        when (pollResp.status) {
          204 -> {
            backoffIdx = 0
            consecutiveSessionResets = 0
            emitStatus(PcLinkConnStatus.CONNECTED)
          }
          200 -> {
            backoffIdx = 0
            consecutiveSessionResets = 0
            emitStatus(PcLinkConnStatus.CONNECTED)
            val envelope = parseEnvelope(pollResp.body)
            if (envelope == null || !HEX32_REGEX.matches(envelope.reqId)) {
              log("poll_drop invalid_envelope")
              continue
            }
            val plaintext = try {
              active.openInbound(
                envelope = envelope,
                expectedPairId = link.pairId,
                expectedReqId = null,
              )
            } catch (e: Exception) {
              log("poll_drop open_failed type=${e::class.simpleName}")
              continue
            }
            if (run.cancelled) return
            val reqId = envelope.reqId
            val workerAuthKey = run.copyAuthKeyOrNull() ?: return
            try {
              pool.execute {
                try {
                  if (run.cancelled) return@execute
                  handleDispatchedRequest(
                    run = run,
                    link = link,
                    authKey = workerAuthKey,
                    active = active,
                    reqId = reqId,
                    plaintext = plaintext,
                    dispatchJsonRpc = dispatchJsonRpc,
                    onSessionInvalid = {
                      if (!run.cancelled) sessionRef.compareAndSet(active, null)
                    },
                    onUnpaired = { triggerUnpaired(run) },
                  )
                } finally {
                  workerAuthKey.fill(0)
                }
              }
            } catch (e: RejectedExecutionException) {
              workerAuthKey.fill(0)
              log("dispatch_queue_full type=${e::class.simpleName}")
            } catch (e: Exception) {
              workerAuthKey.fill(0)
              log("dispatch_submit_failed type=${e::class.simpleName}")
            }
          }
          401 -> {
            val code = parseErrorCode(pollResp.body)
            log("poll_http status=401 code=${code ?: "unknown"}")
            if (code == "unpaired") {
              triggerUnpaired(run)
              return
            }
            if (!run.cancelled && isNetworkReady()) {
              emitStatus(PcLinkConnStatus.PC_OFFLINE)
              sleepBackoff(run, BACKOFF_MS[backoffIdx], isNetworkReady)
              backoffIdx = minOf(backoffIdx + 1, BACKOFF_MS.lastIndex)
            }
          }
          503, 504 -> {
            // Relay: pc_offline / pc_timeout. Retryable with normal backoff, never unpaired.
            log("poll_http status=${pollResp.status} code=${parseErrorCode(pollResp.body) ?: "unknown"}")
            if (!run.cancelled && isNetworkReady()) {
              emitStatus(PcLinkConnStatus.PC_OFFLINE)
              sleepBackoff(run, BACKOFF_MS[backoffIdx], isNetworkReady)
              backoffIdx = minOf(backoffIdx + 1, BACKOFF_MS.lastIndex)
            }
          }
          404, 409 -> {
            val code = parseErrorCode(pollResp.body)
            log("poll_http status=${pollResp.status} code=${code ?: "unknown"}")
            sessionRef.set(null)
            consecutiveSessionResets++
            if (consecutiveSessionResets == 1) {
              backoffIdx = 0
              continue
            }
            if (!run.cancelled && isNetworkReady()) {
              emitStatus(PcLinkConnStatus.PC_OFFLINE)
              sleepBackoff(run, BACKOFF_MS[backoffIdx], isNetworkReady)
              backoffIdx = minOf(backoffIdx + 1, BACKOFF_MS.lastIndex)
            }
          }
          else -> {
            val code = parseErrorCode(pollResp.body)
            log("poll_http status=${pollResp.status} code=${code ?: "unknown"}")
            if (!run.cancelled && isNetworkReady()) {
              emitStatus(PcLinkConnStatus.PC_OFFLINE)
              sleepBackoff(run, BACKOFF_MS[backoffIdx], isNetworkReady)
              backoffIdx = minOf(backoffIdx + 1, BACKOFF_MS.lastIndex)
            }
          }
        }
      }
    } finally {
      val unexpectedExit = synchronized(lifecycleLock) {
        if (activeRun === run) {
          activeRun = null
          pollThread = null
          dispatchPool = null
        }
        if (!run.cancelled) {
          run.cancelled = true
          true
        } else {
          false
        }
      }
      run.sessionRef.set(null)
      pool.shutdownNow()
      wakeLock.withLock { wakeCondition.signalAll() }
      if (unexpectedExit) {
        runCatching { run.onStatus(PcLinkConnStatus.OFF) }
      }
      rootKey.fill(0)
      run.zeroAuthKey()
    }
  }

  private fun handleDispatchedRequest(
    run: RunHandle,
    link: PcLinkRecord,
    authKey: ByteArray,
    active: ActiveSession,
    reqId: String,
    plaintext: ByteArray,
    dispatchJsonRpc: (ByteArray) -> McpHttpResponse,
    onSessionInvalid: () -> Unit,
    onUnpaired: () -> Unit,
  ) {
    try {
      val mcpResp = try {
        dispatchJsonRpc(plaintext)
      } catch (e: Exception) {
        log("dispatch_error type=${e::class.simpleName}")
        return
      }
      if (run.cancelled) return

      val mcpSessionId = mcpResp.headers.entries
        .firstOrNull { it.key.equals("Mcp-Session-Id", ignoreCase = true) }
        ?.value
      val replyObj = buildJsonObject {
        put("httpStatus", mcpResp.status)
        if (mcpSessionId != null) put("mcpSessionId", mcpSessionId) else put("mcpSessionId", JsonNull)
        put("bodyText", mcpResp.body)
      }
      val replyPlainBytes = json.encodeToString(JsonObject.serializer(), replyObj).toByteArray(Charsets.UTF_8)
      val sealed = active.sealOutbound(link.pairId, reqId, replyPlainBytes)
      if (sealed == null) {
        log("reply_seq_rollover")
        onSessionInvalid()
        return
      }
      val sealedJson = encodeEnvelope(sealed).toByteArray(Charsets.UTF_8)
      val replyPath = "/phone/reply/${active.sessionId}/$reqId"
      try {
        if (run.cancelled) return
        val resp = signedRequest(
          mailbox = link.mailbox,
          method = "POST",
          path = replyPath,
          pairId = link.pairId,
          authKey = authKey,
          body = sealedJson,
          readTimeoutMs = DEFAULT_READ_TIMEOUT_MS,
        )
        if (run.cancelled) return
        if (resp.status == 401 && parseErrorCode(resp.body) == "unpaired") {
          log("reply_unpaired")
          onUnpaired()
        } else if (resp.status == 404 && parseErrorCode(resp.body) == "session_expired") {
          log("reply_session_expired")
          onSessionInvalid()
        } else if (resp.status != 200) {
          log("reply_http status=${resp.status} code=${parseErrorCode(resp.body) ?: "unknown"}")
        }
      } catch (e: Exception) {
        log("reply_error type=${e::class.simpleName}")
      }
    } finally {
      authKey.fill(0)
    }
  }

  private sealed interface SessionOpenResult {
    data class Ok(val session: ActiveSession) : SessionOpenResult
    data object Unpaired : SessionOpenResult
    data object RetryableFailure : SessionOpenResult
  }

  private fun openSession(
    link: PcLinkRecord,
    rootKey: ByteArray,
    authKey: ByteArray,
  ): SessionOpenResult {
    val phoneNonce = PcLinkCrypto.randomBytes(16)
    val reqObj = buildJsonObject {
      put("v", 1)
      put("phoneNonce", PcLinkCrypto.encodeBase64Url(phoneNonce))
    }
    val reqBytes = json.encodeToString(JsonObject.serializer(), reqObj).toByteArray(Charsets.UTF_8)
    val resp = try {
      signedRequest(
        mailbox = link.mailbox,
        method = "POST",
        path = "/phone/session",
        pairId = link.pairId,
        authKey = authKey,
        body = reqBytes,
        readTimeoutMs = DEFAULT_READ_TIMEOUT_MS,
      )
    } catch (e: Exception) {
      log("session_error type=${e::class.simpleName}")
      return SessionOpenResult.RetryableFailure
    }

    if (resp.status == 503 || resp.status == 504) {
      // Relay: pc_offline / pc_timeout. Retryable, never unpaired.
      log("session_http status=${resp.status} code=${parseErrorCode(resp.body) ?: "unknown"}")
      return SessionOpenResult.RetryableFailure
    }
    if (resp.status == 401) {
      val code = parseErrorCode(resp.body)
      log("session_http status=401 code=${code ?: "unknown"}")
      return if (code == "unpaired") SessionOpenResult.Unpaired else SessionOpenResult.RetryableFailure
    }
    if (resp.status != 200) {
      log("session_http status=${resp.status} code=${parseErrorCode(resp.body) ?: "unknown"}")
      return SessionOpenResult.RetryableFailure
    }

    val obj = parseJsonObject(resp.body) ?: return SessionOpenResult.RetryableFailure
    if (obj.optStrictInt("v") != 1) return SessionOpenResult.RetryableFailure
    val sessionId = obj.optNonEmptyString("sessionId")?.takeIf { HEX32_REGEX.matches(it) }
      ?: return SessionOpenResult.RetryableFailure
    val pcNonceB64 = obj.optNonEmptyString("pcNonce") ?: return SessionOpenResult.RetryableFailure
    val pcNonce = try {
      PcLinkCrypto.decodeBase64Url(pcNonceB64).also { require(it.size == 16) }
    } catch (_: Exception) {
      return SessionOpenResult.RetryableFailure
    }
    val keys = PcLinkCrypto.deriveSessionKeys(rootKey, sessionId, phoneNonce, pcNonce)
    log("session_established")
    return SessionOpenResult.Ok(ActiveSession(sessionId, keys))
  }

  private fun postJson(
    mailbox: String,
    path: String,
    payload: JsonObject,
  ): PcLinkHttpResponse {
    val body = json.encodeToString(JsonObject.serializer(), payload).toByteArray(Charsets.UTF_8)
    return transport.request(
      method = "POST",
      url = "$relayBase/m/$mailbox$path",
      headers = mapOf("Content-Type" to "application/json; charset=utf-8"),
      body = body,
      connectTimeoutMs = CONNECT_TIMEOUT_MS,
      readTimeoutMs = DEFAULT_READ_TIMEOUT_MS,
    )
  }

  private fun signedRequest(
    mailbox: String,
    method: String,
    path: String,
    pairId: String,
    authKey: ByteArray,
    body: ByteArray?,
    readTimeoutMs: Int,
  ): PcLinkHttpResponse {
    val ts = clock().toString()
    val nonce = PcLinkCrypto.randomHex(16)
    val bodyBytes = body ?: ByteArray(0)
    val sig = PcLinkCrypto.signHttpRequest(authKey, method, path, pairId, ts, nonce, bodyBytes)
    val headers = buildMap {
      put("X-Haku-Pair-Id", pairId)
      put("X-Haku-Ts", ts)
      put("X-Haku-Nonce", nonce)
      put("X-Haku-Sig", sig)
      if (method == "POST") put("Content-Type", "application/json; charset=utf-8")
    }
    return transport.request(
      method = method,
      url = "$relayBase/m/$mailbox$path",
      headers = headers,
      body = body,
      connectTimeoutMs = CONNECT_TIMEOUT_MS,
      readTimeoutMs = readTimeoutMs,
    )
  }

  fun normalizePairingCode(raw: String): String {
    val code = raw.uppercase().filterNot { it.isWhitespace() || it == '-' }
    if (!CODE_REGEX.matches(code)) throw PcLinkException("invalid_code", "Invalid pairing code")
    return code
  }

  private fun validateMailbox(raw: String): String {
    if (!MAILBOX_REGEX.matches(raw)) throw PcLinkException("invalid_mailbox", "Invalid mailbox")
    return raw
  }

  private fun normalizeRelayBaseUrl(raw: String, allowInsecure: Boolean): String {
    val clean = raw.trim().trimEnd('/')
    val secure = clean.startsWith("https://")
    if (!secure && !(allowInsecure && clean.startsWith("http://")) || clean.substringAfter("://").isEmpty()) {
      throw PcLinkException("invalid_relay", "Relay URL must use https")
    }
    return clean
  }

  /** Resolves a pairing code to its mailbox. Never log [code] or the returned mailbox. */
  private fun lookupMailbox(code: String): String {
    val resp = transport.request(
      method = "GET",
      url = "$relayBase/code/$code",
      headers = emptyMap(),
      body = null,
      connectTimeoutMs = CONNECT_TIMEOUT_MS,
      readTimeoutMs = CODE_LOOKUP_TIMEOUT_MS,
    )
    if (resp.status != 200) {
      val ex = apiException(resp, "Code lookup failed")
      throw if (ex.httpStatus == 404 && ex.code == null) PcLinkApiException(404, "invalid_code", ex.message) else ex
    }
    val mailbox = parseJsonObject(resp.body)?.optNonEmptyString("mailbox")
      ?: throw PcLinkException("invalid_mailbox", "Invalid mailbox")
    return validateMailbox(mailbox)
  }

  private fun waitForNetworkOrStop(run: RunHandle, isNetworkReady: () -> Boolean) {
    val override = sleepOverride
    if (override != null) {
      if (!run.cancelled && !isNetworkReady()) override(NETWORK_WAIT_SLICE_MS)
      return
    }
    wakeLock.withLock {
      while (!run.cancelled && !isNetworkReady()) {
        try {
          wakeCondition.await(NETWORK_WAIT_SLICE_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
          return
        }
      }
    }
  }

  private fun sleepBackoff(run: RunHandle, ms: Long, isNetworkReady: () -> Boolean) {
    val override = sleepOverride
    if (override != null) {
      if (!run.cancelled && isNetworkReady()) override(ms)
      return
    }
    val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
    wakeLock.withLock {
      while (!run.cancelled && isNetworkReady()) {
        val remainingNs = deadlineNs - System.nanoTime()
        if (remainingNs <= 0L) break
        try {
          wakeCondition.awaitNanos(remainingNs)
        } catch (_: InterruptedException) {
          return
        }
      }
    }
  }

  private fun apiException(resp: PcLinkHttpResponse, fallback: String): PcLinkApiException {
    val (code, msg) = parseError(resp.body)
    return PcLinkApiException(resp.status, code, msg ?: fallback)
  }

  private fun parseErrorCode(body: ByteArray): String? = parseError(body).first

  private fun parseError(body: ByteArray): Pair<String?, String?> {
    val obj = parseJsonObject(body) ?: return null to null
    val err = obj["error"] as? JsonObject ?: return null to null
    return err.optNonEmptyString("code") to err.optNonEmptyString("message")
  }

  private fun parseEnvelope(body: ByteArray): PcLinkEnvelope? {
    val obj = parseJsonObject(body) ?: return null
    val v = obj.optStrictInt("v") ?: return null
    val pairId = obj.optNonEmptyString("pairId") ?: return null
    val sessionId = obj.optNonEmptyString("sessionId") ?: return null
    val dir = obj.optNonEmptyString("dir") ?: return null
    val seq = obj.optStrictLong("seq") ?: return null
    val reqId = obj.optNonEmptyString("reqId") ?: return null
    val ct = obj.optNonEmptyString("ct") ?: return null
    return PcLinkEnvelope(v = v, pairId = pairId, sessionId = sessionId, dir = dir, seq = seq, reqId = reqId, ct = ct)
  }

  private fun encodeEnvelope(env: PcLinkEnvelope): String = json.encodeToString(
    JsonObject.serializer(),
    buildJsonObject {
      put("v", env.v)
      put("pairId", env.pairId)
      put("sessionId", env.sessionId)
      put("dir", env.dir)
      put("seq", env.seq)
      put("reqId", env.reqId)
      put("ct", env.ct)
    },
  )

  private fun parseJsonObject(body: ByteArray): JsonObject? {
    if (body.isEmpty()) return null
    return try {
      json.parseToJsonElement(String(body, Charsets.UTF_8)) as? JsonObject
    } catch (_: SerializationException) {
      null
    } catch (_: IllegalArgumentException) {
      null
    }
  }

  private fun JsonObject.optNonEmptyString(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }

  private fun JsonObject.optStrictInt(key: String): Int? =
    optStrictLong(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

  private fun JsonObject.optStrictLong(key: String): Long? {
    val p = (this[key] as? JsonPrimitive)?.takeIf { !it.isString } ?: return null
    val raw = p.content
    if (!STRICT_INT_REGEX.matches(raw)) return null
    return raw.toLongOrNull()
  }

  private class ActiveSession(
    val sessionId: String,
    val keys: SessionKeys,
  ) {
    private val recvLock = Any()
    private val recvWindow = PcLinkReplayWindow(64)
    private val seqLock = Any()
    private var sendSeq: Long = 0L

    fun currentSendSeq(): Long = synchronized(seqLock) { sendSeq }

    fun openInbound(
      envelope: PcLinkEnvelope,
      expectedPairId: String,
      expectedReqId: String?,
    ): ByteArray = synchronized(recvLock) {
      PcLinkCrypto.open(
        key = keys.kP2m,
        envelope = envelope,
        expectedPairId = expectedPairId,
        expectedSessionId = sessionId,
        expectedDir = PcLinkConstants.DIR_P2M,
        expectedReqId = expectedReqId,
        replayWindow = recvWindow,
      )
    }

    fun sealOutbound(pairId: String, reqId: String, plaintextUtf8: ByteArray): PcLinkEnvelope? {
      val seq = synchronized(seqLock) {
        val next = sendSeq + 1L
        if (next >= PcLinkConstants.MAX_SEQ) return null
        sendSeq = next
        next
      }
      return PcLinkCrypto.seal(
        key = keys.kM2p,
        pairId = pairId,
        sessionId = sessionId,
        dir = PcLinkConstants.DIR_M2P,
        seq = seq,
        reqId = reqId,
        plaintextUtf8 = plaintextUtf8,
      )
    }
  }

  companion object {
    const val CONNECT_TIMEOUT_MS = 5_000
    const val DEFAULT_READ_TIMEOUT_MS = 15_000
    const val UNPAIR_READ_TIMEOUT_MS = 5_000
    const val POLL_READ_TIMEOUT_MS = 40_000 // relay holds a poll for 35 s before 504
    const val CODE_LOOKUP_TIMEOUT_MS = 15_000

    private const val DISPATCH_THREADS = 4
    private const val MAX_DISPATCH_QUEUE = 16
    private const val NETWORK_WAIT_SLICE_MS = 5_000L
    private val UNPAIR_BODY_BYTES = """{"v":1}""".toByteArray(Charsets.UTF_8)
    private val ENROLL_BODY_BYTES = UNPAIR_BODY_BYTES
    private val BACKOFF_MS = longArrayOf(1_000L, 2_000L, 5_000L, 15_000L)
    private val HEX32_REGEX = Regex("^[0-9a-f]{32}$")
    private val ID_REGEX = Regex("^[a-zA-Z0-9._-]{1,64}$")
    private val STRICT_INT_REGEX = Regex("^-?\\d+$")
    private val CODE_REGEX = Regex("^[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{8}$")
    private val MAILBOX_REGEX = Regex("^[A-Za-z0-9_-]{22}$")
  }
}
