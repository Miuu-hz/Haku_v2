package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalToolOutput
import com.bbpillow.haku.network.external.PairingSecrets
import com.bbpillow.haku.network.external.PcLinkConstants
import com.bbpillow.haku.network.external.PcLinkCrypto
import com.bbpillow.haku.network.external.PcLinkEnvelope
import com.bbpillow.haku.network.external.PcLinkRecord
import com.bbpillow.haku.network.external.PcLinkReplayWindow
import com.bbpillow.haku.network.external.PcLinkSlot
import com.bbpillow.haku.network.external.SessionKeys
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

private const val TEST_RELAY = "http://127.0.0.1:8787"
private const val TEST_MAILBOX = "AAAAAAAAAAAAAAAAAAAAAA"
private const val TEST_MAILBOX_2 = "BBBBBBBBBBBBBBBBBBBBBB"
private const val TEST_CODE = "K7M9P4QX"
private const val NOW_MS = 1_797_120_000_000L
private val RELAY_MAILBOX_PREFIX = Regex("^/m/[A-Za-z0-9_-]{22}(?=/)")

/** Path of a relay URL with the `/m/<mailbox>` prefix removed (what the desktop sees and what is signed). */
private fun relayPath(url: String): String =
  url.substringAfter("://").substringAfter('/', "").let { "/$it" }.replace(RELAY_MAILBOX_PREFIX, "")

private fun testClient(transport: PcLinkHttpTransport, sleepOverride: ((Long) -> Unit)? = null) = PcLinkClient(
  transport = transport,
  clock = { NOW_MS },
  sleepOverride = sleepOverride,
  relayBaseUrl = TEST_RELAY,
  allowInsecureForTests = true,
)

class PcLinkClientTest {
  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun pairingHappyPathVerifiesSasAndServerMac() {
    val server = FakePcServerTransport()
    val client = PcLinkClient(transport = server, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)

    val pending = client.startPairing(
      pairingCode = "k7m9-p4qx",
      phoneId = "phone-test-01",
      phoneLabel = "Pixel Test",
    )
    assertEquals(server.pairId, pending.pairId)
    assertEquals(server.desktopId, pending.desktopId)
    assertEquals(server.desktopName, pending.desktopName)
    assertEquals(server.secrets!!.sas6, pending.sas6)

    val record = client.confirmPairing(pending)
    assertEquals(server.pairId, record.pairId)
    assertEquals(server.desktopId, record.desktopId)
    assertEquals(server.desktopName, record.desktopName)
    assertEquals(TEST_MAILBOX, record.mailbox)
    assertEquals(PcLinkCrypto.encodeBase64Url(server.secrets!!.rootKey), record.rootKeyBase64Url)
    assertEquals(1_797_120_000_000L, record.createdEpochMs)
  }

  private fun aiChatClient(server: FakePcServerTransport) =
    PcLinkClient(transport = server, clock = { NOW_MS }, relayBaseUrl = PcLinkSlot.AI_CHAT.baseUrl)

  @Test
  fun enrollPairsByItselfOnTheGatewayWithAGenericLabelAndNoCode() {
    val server = FakePcServerTransport()
    val record = aiChatClient(server).enroll("phone-test-01", "Android")
    assertEquals(TEST_MAILBOX, record.mailbox)
    assertEquals(server.pairId, record.pairId)
    assertEquals(PcLinkCrypto.encodeBase64Url(server.secrets!!.rootKey), record.rootKeyBase64Url)
    assertEquals("Android", server.lastPhoneLabel)
    assertTrue(server.codeLookups.isEmpty(), "no pairing code is looked up")
    assertTrue(server.requestedUrls.all { it.startsWith("https://hakurelay.phopy.net/") }, "AI chat talks to the gateway only")
    assertEquals("https://hakurelay.phopy.net/enroll", server.requestedUrls.first())
  }

  @Test
  fun eachSlotUsesItsOwnBaseUrl() {
    assertEquals("https://relay.phopy.net", PcLinkSlot.DESKTOP.baseUrl)
    assertEquals("https://hakurelay.phopy.net", PcLinkSlot.AI_CHAT.baseUrl)
    val server = FakePcServerTransport()
    PcLinkClient(transport = server, clock = { NOW_MS }, relayBaseUrl = PcLinkSlot.DESKTOP.baseUrl).startPairing(TEST_CODE, "phone-test-01", "Pixel")
    assertTrue(server.requestedUrls.first().startsWith("https://relay.phopy.net/code/"))
  }

  @Test
  fun enrollFailuresAreTyped() {
    val busy = FakePcServerTransport().apply {
      enrollStatus = 429
      enrollBody = """{"error":{"code":"busy","message":"x"}}""".toByteArray()
    }
    val e1 = assertFailsWith<PcLinkApiException> { aiChatClient(busy).enroll("phone-test-01", "Android") }
    assertEquals(429, e1.httpStatus)
    assertEquals("busy", e1.code)

    val full = FakePcServerTransport().apply {
      enrollStatus = 503
      enrollBody = """{"error":{"code":"full","message":"x"}}""".toByteArray()
    }
    assertEquals("full", assertFailsWith<PcLinkApiException> { aiChatClient(full).enroll("phone-test-01", "Android") }.code)

    for (body in listOf(
      """{"v":1,"mailbox":"short","expiresAtMs":1}""",
      """{"v":1,"mailbox":"$TEST_MAILBOX"}""",
      """{"v":2,"mailbox":"$TEST_MAILBOX","expiresAtMs":1}""",
      """{"v":1,"mailbox":5,"expiresAtMs":1}""",
      "not json",
    )) {
      val bad = FakePcServerTransport().apply { enrollBody = body.toByteArray() }
      assertFailsWith<PcLinkException>(body) { aiChatClient(bad).enroll("phone-test-01", "Android") }
    }

    val tampered = FakePcServerTransport(tamperServerMac = true)
    assertEquals("server_mac_mismatch", assertFailsWith<PcLinkException> { aiChatClient(tampered).enroll("phone-test-01", "Android") }.code)
    assertEquals(listOf(tampered.pairId), tampered.cancelledPairIds.toList(), "a failed enrollment closes its window")

    val down = object : PcLinkHttpTransport {
      override fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, connectTimeoutMs: Int, readTimeoutMs: Int): PcLinkHttpResponse =
        throw IOException("offline")
    }
    assertFailsWith<IOException> { PcLinkClient(transport = down, relayBaseUrl = PcLinkSlot.AI_CHAT.baseUrl).enroll("phone-test-01", "Android") }
  }

  @Test
  fun pairingRejectsTamperedServerMacAndBadPcPubAndInvalidCode() {
    val badMacServer = FakePcServerTransport(tamperServerMac = true)
    val client1 = PcLinkClient(transport = badMacServer, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)
    val pending = client1.startPairing(TEST_CODE, "phone-test-01", "Pixel")
    val macErr = assertFailsWith<PcLinkException> {
      client1.confirmPairing(pending)
    }
    assertEquals("server_mac_mismatch", macErr.code)

    val badPubServer = FakePcServerTransport(badPcPub = true)
    val client2 = PcLinkClient(transport = badPubServer, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)
    val pubErr = assertFailsWith<PcLinkException> {
      client2.startPairing(TEST_CODE, "phone-test-01", "Pixel")
    }
    assertEquals("invalid_pc_pub", pubErr.code)

    val codeErr = assertFailsWith<PcLinkException> {
      client1.startPairing("K7M9P4Q0", "phone-test-01", "Pixel")
    }
    assertEquals("invalid_code", codeErr.code)
  }

  @Test
  fun sessionPollEncryptedMcpDispatchAndReplyRoundTrip() {
    val server = FakePcServerTransport()
    val fixedNow = 1_797_120_000_000L
    val client = PcLinkClient(transport = server, clock = { fixedNow }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)
    val pending = client.startPairing(TEST_CODE, "phone-test-01", "Pixel")
    val link = client.confirmPairing(pending)

    val reqId = PcLinkCrypto.randomHex(16)
    val rpcRequest = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}"""
    server.enqueuePollAction { sessionId, keys ->
      val env = PcLinkCrypto.seal(
        key = keys.kP2m,
        pairId = link.pairId,
        sessionId = sessionId,
        dir = PcLinkConstants.DIR_P2M,
        seq = 1L,
        reqId = reqId,
        plaintextUtf8 = rpcRequest.toByteArray(Charsets.UTF_8),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    val statuses = CopyOnWriteArrayList<PcLinkConnStatus>()
    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { statuses.add(it) },
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
          newSessionId = { "fixed-session-id" },
        )
      },
    )

    assertTrue(server.replyLatch.await(5, TimeUnit.SECONDS), "expected encrypted reply")
    client.stop()

    assertTrue(PcLinkConnStatus.CONNECTED in statuses)
    val decrypted = server.decryptedReplies.single()
    assertEquals(reqId, decrypted.first)
    val replyJson = json.parseToJsonElement(decrypted.second).jsonObject
    assertEquals(200, replyJson["httpStatus"]!!.jsonPrimitive.int)
    assertEquals("fixed-session-id", replyJson["mcpSessionId"]!!.jsonPrimitive.content)
    val rpcBody = json.parseToJsonElement(replyJson["bodyText"]!!.jsonPrimitive.content).jsonObject
    assertEquals("2025-06-18", rpcBody["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)
  }

  @Test
  fun tamperedEnvelopeAndReplayedSeqAreDroppedWithoutDispatching() {
    val server = FakePcServerTransport()
    val client = PcLinkClient(transport = server, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    val req1 = PcLinkCrypto.randomHex(16)
    val req2 = PcLinkCrypto.randomHex(16)
    val req3 = PcLinkCrypto.randomHex(16)
    lateinit var savedSeq1Env: PcLinkEnvelope

    // 1) Valid seq=1
    server.enqueuePollAction { sid, keys ->
      savedSeq1Env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, req1,
        """{"jsonrpc":"2.0","id":1,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(savedSeq1Env))
    }
    // 2) Tampered seq=2 (corrupt last char of ct)
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 2L, req2,
        """{"jsonrpc":"2.0","id":2,"method":"ping"}""".toByteArray(),
      )
      val mid = env.ct.length / 2 // not the last char: it can hold only padding bits
      val flipped = if (env.ct[mid] == 'A') 'B' else 'A'
      val tampered = env.copy(ct = env.ct.substring(0, mid) + flipped + env.ct.substring(mid + 1))
      PcLinkHttpResponse(200, encodeEnvelope(tampered))
    }
    // 3) Replayed seq=1
    server.enqueuePollAction { _, _ ->
      PcLinkHttpResponse(200, encodeEnvelope(savedSeq1Env))
    }
    // 4) Valid seq=3 (proves tampered seq=2 did NOT advance window past 2 and loop stayed alive)
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 3L, req3,
        """{"jsonrpc":"2.0","id":3,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    val dispatchCount = AtomicInteger(0)
    val twoRepliesLatch = CountDownLatch(2)
    server.onReplyRecorded = { twoRepliesLatch.countDown() }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { body ->
        dispatchCount.incrementAndGet()
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(twoRepliesLatch.await(5, TimeUnit.SECONDS), "expected seq=1 and seq=3 replies")
    client.stop()

    assertEquals(2, dispatchCount.get())
    assertEquals(listOf(req1, req3), server.decryptedReplies.map { it.first })
  }

  @Test
  fun unpaired401TriggersOnUnpairedAndStopsLoopImmediately() {
    val server = FakePcServerTransport()
    val client = PcLinkClient(transport = server, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    server.enqueuePollAction { _, _ ->
      PcLinkHttpResponse(401, """{"error":{"code":"unpaired","message":"Phone was unpaired"}}""".toByteArray())
    }

    val unpairedLatch = CountDownLatch(1)
    val unpairedCalls = AtomicInteger(0)
    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = {
        unpairedCalls.incrementAndGet()
        unpairedLatch.countDown()
      },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )

    assertTrue(unpairedLatch.await(5, TimeUnit.SECONDS))
    Thread.sleep(60)
    assertFalse(client.running)
    assertEquals(1, unpairedCalls.get())
    assertEquals(1, server.pollRequests.get())
    assertEquals(1, server.sessionRequests.get())
  }

  @Test
  fun sessionExpired404TriggersFreshSessionAndResumesPolling() {
    val server = FakePcServerTransport()
    val client = PcLinkClient(transport = server, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    val reqId = PcLinkCrypto.randomHex(16)
    // First poll gets 404 session_expired
    server.enqueuePollAction { _, _ ->
      PcLinkHttpResponse(404, """{"error":{"code":"session_expired","message":"Unknown session"}}""".toByteArray())
    }
    // Second poll (after new POST /phone/session) gets valid p2m ping
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, reqId,
        """{"jsonrpc":"2.0","id":7,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(server.replyLatch.await(5, TimeUnit.SECONDS), "expected reply after session refresh")
    client.stop()

    assertTrue(server.sessionRequests.get() >= 2, "expected fresh POST /phone/session")
    assertEquals(reqId, server.decryptedReplies.single().first)
  }

  @Test
  fun backoffSequence1s2s5s15sOnIoErrorAndResetsAfterSuccess() {
    val server = FakePcServerTransport()
    val sleeps = CopyOnWriteArrayList<Long>()
    val sevenSleepsLatch = CountDownLatch(7)
    lateinit var client: PcLinkClient
    client = PcLinkClient(
      transport = server,
      clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true,
      sleepOverride = { ms ->
        sleeps.add(ms)
        sevenSleepsLatch.countDown()
        if (sleeps.size >= 7) {
          client.stop()
        }
      },
    )
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    // 5 consecutive IO errors -> 1000, 2000, 5000, 15000, 15000
    repeat(5) {
      server.enqueueSessionError(IOException("PC unreachable"))
    }
    // Then session succeeds + 1 poll returns 204 (resets backoff!)
    server.enqueuePollAction { _, _ -> PcLinkHttpResponse(204, ByteArray(0)) }
    // Then 2 IO errors on poll -> 1000, 2000 (then sleepOverride stops client)
    server.enqueuePollError(IOException("Wi-Fi blip"))
    server.enqueuePollError(IOException("Wi-Fi blip 2"))

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = {},
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )

    assertTrue(sevenSleepsLatch.await(5, TimeUnit.SECONDS), "expected 7 backoff sleeps")
    client.stop()

    assertEquals(listOf(1_000L, 2_000L, 5_000L, 15_000L, 15_000L, 1_000L, 2_000L), sleeps.toList())
  }

  @Test
  fun protocolTestVectorsMatchSharedCryptoSpec() {
    val phonePub = PcLinkCrypto.decodeBase64Url(
      "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEd67ALoYoQhiBb_2d7-eRzjtBQjMztvRKnJkSQs150mxcWwlcVaFWlMuHTvFAZCrjItF1LNUhu-uD6JzPhLqCdA",
    )
    val saltPhone = hexToBytes("2122232425262728292a2b2c2d2e2f30")
    assertEquals(
      "WVX_U64FknWDzVmktTC0FUIR2J3o3u2dE3eH6mHuPec",
      PcLinkCrypto.encodeBase64Url(PcLinkCrypto.computeCommit(phonePub, saltPhone)),
    )

    val authKey = hexToBytes("6ddf5e7e742ee281e6b887b307a1ce7305f8ac41e5c6b7b36bd7508a1d50f4e5")
    val sig = PcLinkCrypto.signHttpRequest(
      authKey = authKey,
      method = "POST",
      path = "/phone/session",
      pairId = "0102030405060708090a0b0c0d0e0f10",
      ts = "1797120000000",
      nonceHex = "5152535455565758595a5b5c5d5e5f60",
      body = """{"v":1,"phoneNonce":"MTIzNDU2Nzg5Ojs8PT4_QA"}""".toByteArray(Charsets.UTF_8),
    )
    assertEquals("f_29KJuklqIAxKubTrdgs_iqO0UMavBTl-DY0WvwXa8", sig)

    val kP2m = hexToBytes("9fe3c5e9442da6081fbec257cc25fedb2c1e40a2b9eea01145d1bfe54505a1b2")
    val env = PcLinkCrypto.seal(
      key = kP2m,
      pairId = "0102030405060708090a0b0c0d0e0f10",
      sessionId = "a0a1a2a3a4a5a6a7a8a9aaabacadaeaf",
      dir = PcLinkConstants.DIR_P2M,
      seq = 1L,
      reqId = "f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff",
      plaintextUtf8 = """{"jsonrpc":"2.0","id":1,"method":"ping"}""".toByteArray(Charsets.UTF_8),
    )
    assertEquals("07y7bxLBMSwlbbGSD4xrVLyQnSsQx_dUWH9TI4qGzn-k51QpRLzhru3RFcGhr6L9ySVcfHRBGcY", env.ct)
  }

  @Test
  fun defaultClientRejectsNonHttpsRelayAndAcceptsRelayPhopyNet() {
    val err = assertFailsWith<PcLinkException> { PcLinkClient(relayBaseUrl = "http://127.0.0.1:8787") }
    assertEquals("invalid_relay", err.code)
    assertFailsWith<PcLinkException> {
      PcLinkClient(relayBaseUrl = "http://relay.phopy.net", allowInsecureForTests = false)
    }
    assertFailsWith<PcLinkException> { PcLinkClient(relayBaseUrl = "ftp://relay.phopy.net") }
    assertFailsWith<PcLinkException> { PcLinkClient(relayBaseUrl = "https://") }
    PcLinkClient()
    PcLinkClient(relayBaseUrl = "https://relay.phopy.net")
    PcLinkClient(relayBaseUrl = "https://relay.phopy.net/")
    PcLinkClient(relayBaseUrl = "http://127.0.0.1:8787", allowInsecureForTests = true)
  }

  @Test
  fun startPairingNormalizesCodeLooksUpMailboxAndUsesMailboxUrls() {
    val server = FakePcServerTransport()
    // trailing slash on the relay base URL must be stripped
    val client = PcLinkClient(
      transport = server,
      clock = { NOW_MS },
      relayBaseUrl = "$TEST_RELAY/",
      allowInsecureForTests = true,
    )
    val pending = client.startPairing("k7m9-p4qx", "phone-test-01", "Pixel")
    assertEquals(listOf(TEST_CODE), server.codeLookups.toList())
    assertEquals(
      listOf(
        "$TEST_RELAY/code/$TEST_CODE",
        "$TEST_RELAY/m/$TEST_MAILBOX/phone/pair/hello",
        "$TEST_RELAY/m/$TEST_MAILBOX/phone/pair/reveal",
      ),
      server.requestedUrls.toList(),
    )
    assertEquals(TEST_MAILBOX, pending.mailbox)

    assertEquals(TEST_CODE, client.normalizePairingCode(" k7m9 - p4qx "))
    client.confirmPairing(pending)
    client.cancelPairing(pending)
    assertEquals("$TEST_RELAY/m/$TEST_MAILBOX/phone/pair/confirm", server.requestedUrls[3])
    assertEquals("$TEST_RELAY/m/$TEST_MAILBOX/phone/pair/cancel", server.requestedUrls[4])
  }

  @Test
  fun invalidPairingCodesFailLocallyWithoutNetworkCall() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val bad = listOf("K7M9P4Q0", "K7M9P4QO", "K7M9P4Q1", "K7M9P4QI", "K7M9P4QL", "k7m9p4ql", "K7M9P4Q", "K7M9P4QXX", "", "----")
    for (code in bad) {
      val err = assertFailsWith<PcLinkException> { client.startPairing(code, "phone-test-01", "Pixel") }
      assertEquals("invalid_code", err.code)
    }
    assertTrue(server.requestedUrls.isEmpty(), "invalid codes must never reach the network")
  }

  @Test
  fun codeLookupRelayErrorsSurfaceAsApiExceptionsAndBadMailboxIsRejected() {
    val server = FakePcServerTransport()
    val client = testClient(server)

    server.codeStatus = 404
    server.codeBody = """{"error":{"code":"invalid_code","message":"unknown"}}""".toByteArray()
    val e404 = assertFailsWith<PcLinkApiException> { client.startPairing(TEST_CODE, "phone-test-01", "Pixel") }
    assertEquals(404, e404.httpStatus)
    assertEquals("invalid_code", e404.code)

    server.codeBody = null // relay 404 without a JSON body is still an invalid code
    val e404b = assertFailsWith<PcLinkApiException> { client.startPairing(TEST_CODE, "phone-test-01", "Pixel") }
    assertEquals("invalid_code", e404b.code)

    server.codeStatus = 429
    server.codeBody = """{"error":{"code":"rate_limited","message":"slow down"}}""".toByteArray()
    val e429 = assertFailsWith<PcLinkApiException> { client.startPairing(TEST_CODE, "phone-test-01", "Pixel") }
    assertEquals(429, e429.httpStatus)

    server.codeStatus = 503
    server.codeBody = """{"error":{"code":"pc_offline","message":"offline"}}""".toByteArray()
    val e503 = assertFailsWith<PcLinkApiException> { client.startPairing(TEST_CODE, "phone-test-01", "Pixel") }
    assertEquals(503, e503.httpStatus)
    assertEquals("pc_offline", e503.code)

    server.codeStatus = 200
    server.codeMailbox = "too-short"
    val badMailbox = assertFailsWith<PcLinkException> { client.startPairing(TEST_CODE, "phone-test-01", "Pixel") }
    assertEquals("invalid_mailbox", badMailbox.code)

    assertTrue(server.requestedUrls.all { it.contains("/code/") }, "failed lookups must never start the handshake")
  }

  @Test
  fun startRejectsLinkWithInvalidMailbox() {
    val rootB64 = PcLinkCrypto.encodeBase64Url(PcLinkCrypto.randomBytes(32))
    val link = PcLinkRecord("0102030405060708090a0b0c0d0e0f10", "pc-1", "PC 1", "not-a-mailbox", rootB64, 1000L)
    val err = assertFailsWith<PcLinkException> {
      testClient(FakePcServerTransport()).start(
        link = link,
        isNetworkReady = { true },
        onStatus = {},
        onUnpaired = {},
        dispatchJsonRpc = { McpHttpResponse(200, "{}") },
      )
    }
    assertEquals("invalid_mailbox", err.code)
  }

  @Test
  fun signedRequestsSignPhonePathButTargetRelayMailboxUrl() {
    val rootKey = PcLinkCrypto.randomBytes(32)
    val pairId = "0102030405060708090a0b0c0d0e0f10"
    val link = PcLinkRecord(pairId, "pc-1", "PC 1", TEST_MAILBOX, PcLinkCrypto.encodeBase64Url(rootKey), 1000L)
    val authKey = PcLinkCrypto.deriveAuthKey(rootKey, pairId)
    val sid = "dddddddddddddddddddddddddddddddd"
    val pcNonceB64 = PcLinkCrypto.encodeBase64Url(ByteArray(16) { 0x55 })
    val captured = CopyOnWriteArrayList<Triple<String, String, Map<String, String>>>()
    val polled = CountDownLatch(1)

    val transport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        captured.add(Triple(method, url, headers))
        val path = relayPath(url)
        return when {
          method == "POST" && path == "/phone/session" -> {
            val resp = buildJsonObject {
              put("v", 1)
              put("sessionId", sid)
              put("pcNonce", pcNonceB64)
              put("pollHoldMs", 25_000)
            }
            PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
          }
          method == "GET" && path == "/phone/poll/$sid" -> {
            polled.countDown()
            Thread.sleep(20)
            PcLinkHttpResponse(204, ByteArray(0))
          }
          else -> PcLinkHttpResponse(404, ByteArray(0))
        }
      }
    }

    val client = testClient(transport)
    client.start(link, { true }, {}, {}, { McpHttpResponse(200, "{}") })
    assertTrue(polled.await(5, TimeUnit.SECONDS))
    client.stop()

    val (_, sessionUrl, _) = captured.first { it.second.endsWith("/phone/session") }
    assertEquals("$TEST_RELAY/m/$TEST_MAILBOX/phone/session", sessionUrl)

    val (_, pollUrl, pollHeaders) = captured.first { it.second.contains("/phone/poll/") }
    assertEquals("$TEST_RELAY/m/$TEST_MAILBOX/phone/poll/$sid", pollUrl)
    val ts = pollHeaders["X-Haku-Ts"]!!
    val nonce = pollHeaders["X-Haku-Nonce"]!!
    val signedPhonePath = PcLinkCrypto.signHttpRequest(authKey, "GET", "/phone/poll/$sid", pairId, ts, nonce, ByteArray(0))
    assertEquals(signedPhonePath, pollHeaders["X-Haku-Sig"], "X-Haku-Sig must sign /phone/poll/<sid>")
    val signedRelayPath = PcLinkCrypto.signHttpRequest(
      authKey, "GET", "/m/$TEST_MAILBOX/phone/poll/$sid", pairId, ts, nonce, ByteArray(0),
    )
    assertTrue(signedRelayPath != pollHeaders["X-Haku-Sig"], "X-Haku-Sig must NOT sign the relay mailbox path")
  }

  @Test
  fun relay503PcOfflineAnd504PcTimeoutRetryWithBackoffAndNeverUnpair() {
    val server = FakePcServerTransport()
    val sleeps = CopyOnWriteArrayList<Long>()
    val threeSleeps = CountDownLatch(3)
    val statuses = CopyOnWriteArrayList<PcLinkConnStatus>()
    val unpaired = AtomicBoolean(false)
    lateinit var client: PcLinkClient
    client = testClient(server) { ms ->
      sleeps.add(ms)
      threeSleeps.countDown()
      if (sleeps.size >= 3) client.stop()
    }
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    // session open: relay 503 pc_offline -> retry (1s)
    server.enqueueSessionResponse(
      PcLinkHttpResponse(503, """{"error":{"code":"pc_offline","message":"offline"}}""".toByteArray()),
    )
    // then session ok (backoff preserved); poll: 504 pc_timeout -> 2s, 503 pc_offline -> 5s
    server.enqueuePollAction { _, _ ->
      PcLinkHttpResponse(504, """{"error":{"code":"pc_timeout","message":"timeout"}}""".toByteArray())
    }
    server.enqueuePollAction { _, _ ->
      PcLinkHttpResponse(503, """{"error":{"code":"pc_offline","message":"offline"}}""".toByteArray())
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { statuses.add(it) },
      onUnpaired = { unpaired.set(true) },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    assertTrue(threeSleeps.await(5, TimeUnit.SECONDS), "expected 3 backoff sleeps")
    client.stop()

    assertEquals(listOf(1_000L, 2_000L, 5_000L), sleeps.toList())
    assertTrue(PcLinkConnStatus.PC_OFFLINE in statuses)
    assertFalse(unpaired.get(), "503/504 are retryable and must never unpair")
    assertEquals(2, server.sessionRequests.get())
  }

  @Test
  fun idempotentStartStaleRunIsolationAndStopAbortsActivePoll() {
    val rootKey = PcLinkCrypto.randomBytes(32)
    val rootB64 = PcLinkCrypto.encodeBase64Url(rootKey)
    val link1 = PcLinkRecord("0102030405060708090a0b0c0d0e0f10", "pc-1", "PC 1", TEST_MAILBOX, rootB64, 1000L)
    val link2 = PcLinkRecord("1112131415161718191a1b1c1d1e1f20", "pc-2", "PC 2", TEST_MAILBOX_2, rootB64, 2000L)

    val sessionCallsByPair = ConcurrentHashMap<String, AtomicInteger>()
    val abortCalls = AtomicInteger(0)
    val poll1Entered = CountDownLatch(1)
    val poll1Exited = CountDownLatch(1)
    val poll1Gate = CountDownLatch(1)
    val poll2Entered = CountDownLatch(1)
    val poll2Exited = CountDownLatch(1)
    val poll2Gate = CountDownLatch(1)
    val sid1 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    val sid2 = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    val pcNonceB64 = PcLinkCrypto.encodeBase64Url(ByteArray(16) { 0x33 })

    val transport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        val path = relayPath(url)
        return when {
          method == "POST" && path == "/phone/session" -> {
            val pid = headers["X-Haku-Pair-Id"]!!
            sessionCallsByPair.computeIfAbsent(pid) { AtomicInteger(0) }.incrementAndGet()
            val sid = if (pid == link1.pairId) sid1 else sid2
            val resp = buildJsonObject {
              put("v", 1)
              put("sessionId", sid)
              put("pcNonce", pcNonceB64)
              put("pollHoldMs", 25_000)
            }
            PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
          }
          method == "GET" && path == "/phone/poll/$sid1" -> {
            poll1Entered.countDown()
            try {
              poll1Gate.await(5, TimeUnit.SECONDS)
              // Return 409 so a buggy loop without per-run cancellation would retry /phone/session!
              PcLinkHttpResponse(409, """{"error":{"code":"session_replaced","message":"replaced"}}""".toByteArray())
            } finally {
              poll1Exited.countDown()
            }
          }
          method == "GET" && path == "/phone/poll/$sid2" -> {
            poll2Entered.countDown()
            try {
              poll2Gate.await(5, TimeUnit.SECONDS)
              throw IOException("aborted")
            } finally {
              poll2Exited.countDown()
            }
          }
          else -> PcLinkHttpResponse(404, ByteArray(0))
        }
      }

      override fun abortActive() {
        abortCalls.incrementAndGet()
        poll1Gate.countDown()
        if (poll2Entered.count == 0L) {
          poll2Gate.countDown()
        }
      }
    }

    val client = PcLinkClient(transport = transport, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)

    // Start run 1 and wait until blocked in poll
    client.start(link1, { true }, {}, {}, { McpHttpResponse(200, "{}") })
    assertTrue(poll1Entered.await(5, TimeUnit.SECONDS))

    // Idempotent second start with the same link1 must be a no-op
    client.start(link1, { true }, {}, {}, { McpHttpResponse(200, "{}") })
    assertEquals(1, sessionCallsByPair[link1.pairId]?.get())
    assertEquals(0, abortCalls.get())

    // Start run 2 with a different link while run 1 is blocked in poll
    client.start(link2, { true }, {}, {}, { McpHttpResponse(200, "{}") })
    assertTrue(poll1Exited.await(5, TimeUnit.SECONDS), "run 1 poll should wake via abortActive")
    assertTrue(poll2Entered.await(5, TimeUnit.SECONDS), "run 2 should enter poll")
    Thread.sleep(40)

    assertEquals(1, abortCalls.get())
    assertEquals(1, sessionCallsByPair[link1.pairId]?.get(), "stale run 1 must not reopen /phone/session")
    assertEquals(1, sessionCallsByPair[link2.pairId]?.get())

    // stop() while run 2 is blocked in poll must invoke abortActive() and wake it immediately
    client.stop()
    assertTrue(poll2Exited.await(5, TimeUnit.SECONDS), "stop() must abort active poll")
    assertTrue(abortCalls.get() >= 2)
    assertFalse(client.running)
  }

  @Test
  fun networkPauseResumeUsesWaitingNetworkAndAbortsBlockedPoll() {
    val rootB64 = PcLinkCrypto.encodeBase64Url(PcLinkCrypto.randomBytes(32))
    val link = PcLinkRecord("0102030405060708090a0b0c0d0e0f10", "pc-1", "PC 1", TEST_MAILBOX, rootB64, 1000L)
    val sid = "cccccccccccccccccccccccccccccccc"
    val pcNonceB64 = PcLinkCrypto.encodeBase64Url(ByteArray(16) { 0x44 })

    val networkCalls = AtomicInteger(0)
    val abortCalls = AtomicInteger(0)
    val pollEntered = CountDownLatch(1)
    val pollGate = CountDownLatch(1)

    val transport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        networkCalls.incrementAndGet()
        val path = relayPath(url)
        return when {
          method == "POST" && path == "/phone/session" -> {
            val resp = buildJsonObject {
              put("v", 1)
              put("sessionId", sid)
              put("pcNonce", pcNonceB64)
              put("pollHoldMs", 25_000)
            }
            PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
          }
          method == "GET" && path == "/phone/poll/$sid" -> {
            pollEntered.countDown()
            pollGate.await(5, TimeUnit.SECONDS)
            throw IOException("socket aborted on network loss")
          }
          else -> PcLinkHttpResponse(404, ByteArray(0))
        }
      }

      override fun abortActive() {
        abortCalls.incrementAndGet()
        pollGate.countDown()
      }
    }

    val networkReady = AtomicBoolean(false)
    val statuses = CopyOnWriteArrayList<PcLinkConnStatus>()
    val firstWaitingNetwork = CountDownLatch(1)
    val connectedLatch = CountDownLatch(1)
    val secondWaitingNetwork = CountDownLatch(1)

    val client = PcLinkClient(transport = transport, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)
    client.start(
      link = link,
      isNetworkReady = { networkReady.get() },
      onStatus = { st ->
        statuses.add(st)
        if (st == PcLinkConnStatus.WAITING_NETWORK) {
          if (connectedLatch.count > 0L) firstWaitingNetwork.countDown() else secondWaitingNetwork.countDown()
        }
        if (st == PcLinkConnStatus.CONNECTED) connectedLatch.countDown()
      },
      onUnpaired = {},
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )

    assertTrue(firstWaitingNetwork.await(5, TimeUnit.SECONDS))
    assertEquals(0, networkCalls.get(), "must not connect while network is down")

    networkReady.set(true)
    client.notifyNetworkChanged(available = true)
    assertTrue(connectedLatch.await(5, TimeUnit.SECONDS))
    assertTrue(pollEntered.await(5, TimeUnit.SECONDS))

    networkReady.set(false)
    client.notifyNetworkChanged(available = false)
    assertTrue(secondWaitingNetwork.await(5, TimeUnit.SECONDS))
    client.stop()

    assertTrue(abortCalls.get() >= 1)
    assertFalse(PcLinkConnStatus.PC_OFFLINE in statuses)
    assertEquals(PcLinkConnStatus.WAITING_NETWORK, statuses.last())
  }

  @Test
  fun sessionReplaced409And404BackoffAfterConsecutiveResets() {
    // Part A: 409 -> (0 sleep) -> 409 -> (1000ms sleep) -> 204 -> 409 -> (0 sleep) -> 200
    val serverA = FakePcServerTransport()
    val sleepsA = CopyOnWriteArrayList<Long>()
    val clientA = PcLinkClient(
      transport = serverA,
      clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true,
      sleepOverride = { ms -> sleepsA.add(ms) },
    )
    val linkA = clientA.confirmPairing(clientA.startPairing(TEST_CODE, "phone-test-01", "Pixel"))
    val reqIdA = PcLinkCrypto.randomHex(16)

    serverA.enqueuePollAction { _, _ -> PcLinkHttpResponse(409, """{"error":{"code":"session_replaced","message":"replaced"}}""".toByteArray()) }
    serverA.enqueuePollAction { _, _ -> PcLinkHttpResponse(409, """{"error":{"code":"session_replaced","message":"replaced"}}""".toByteArray()) }
    serverA.enqueuePollAction { _, _ -> PcLinkHttpResponse(204, ByteArray(0)) }
    serverA.enqueuePollAction { _, _ -> PcLinkHttpResponse(409, """{"error":{"code":"session_replaced","message":"replaced"}}""".toByteArray()) }
    serverA.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, linkA.pairId, sid, PcLinkConstants.DIR_P2M, 1L, reqIdA,
        """{"jsonrpc":"2.0","id":1,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    val statusesA = CopyOnWriteArrayList<PcLinkConnStatus>()
    clientA.start(
      link = linkA,
      isNetworkReady = { true },
      onStatus = { statusesA.add(it) },
      onUnpaired = {},
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(body, "0.0.5", { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") })
      },
    )
    assertTrue(serverA.replyLatch.await(5, TimeUnit.SECONDS))
    clientA.stop()

    assertEquals(listOf(1_000L), sleepsA.toList())
    assertTrue(PcLinkConnStatus.PC_OFFLINE in statusesA)
    assertEquals(4, serverA.sessionRequests.get())

    // Part B: 404 -> (0 sleep) -> 404 -> (1000ms sleep) -> 200
    val serverB = FakePcServerTransport()
    val sleepsB = CopyOnWriteArrayList<Long>()
    val clientB = PcLinkClient(
      transport = serverB,
      clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true,
      sleepOverride = { ms -> sleepsB.add(ms) },
    )
    val linkB = clientB.confirmPairing(clientB.startPairing(TEST_CODE, "phone-test-01", "Pixel"))
    val reqIdB = PcLinkCrypto.randomHex(16)

    serverB.enqueuePollAction { _, _ -> PcLinkHttpResponse(404, """{"error":{"code":"session_expired","message":"expired"}}""".toByteArray()) }
    serverB.enqueuePollAction { _, _ -> PcLinkHttpResponse(404, """{"error":{"code":"session_expired","message":"expired"}}""".toByteArray()) }
    serverB.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, linkB.pairId, sid, PcLinkConstants.DIR_P2M, 1L, reqIdB,
        """{"jsonrpc":"2.0","id":2,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    clientB.start(
      link = linkB,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = {},
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(body, "0.0.5", { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") })
      },
    )
    assertTrue(serverB.replyLatch.await(5, TimeUnit.SECONDS))
    clientB.stop()

    assertEquals(listOf(1_000L), sleepsB.toList())
    assertEquals(3, serverB.sessionRequests.get())
  }

  @Test
  fun cancelPairingSendsCancelPayloadAndSwallowsIoError() {
    val server = FakePcServerTransport()
    val client = PcLinkClient(transport = server, clock = { 1_797_120_000_000L }, relayBaseUrl = TEST_RELAY, allowInsecureForTests = true)
    val pending = client.startPairing(TEST_CODE, "phone-test-01", "Pixel")

    client.cancelPairing(pending)
    assertEquals(listOf(pending.pairId), server.cancelledPairIds.toList())

    val throwingTransport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        throw IOException("network unreachable")
      }
    }
    PcLinkClient(transport = throwingTransport).cancelPairing(pending)
  }

  @Test
  fun notifyUnpairedSendsSignedPostAndSwallowsErrors() {
    val rootKey = PcLinkCrypto.randomBytes(32)
    val pairId = "0102030405060708090a0b0c0d0e0f10"
    val link = PcLinkRecord(pairId, "pc-1", "PC 1", TEST_MAILBOX, PcLinkCrypto.encodeBase64Url(rootKey), 1000L)
    val authKey = PcLinkCrypto.deriveAuthKey(rootKey, pairId)

    var capturedMethod: String? = null
    var capturedUrl: String? = null
    var capturedHeaders: Map<String, String>? = null
    var capturedBody: ByteArray? = null
    var capturedConnectTimeout: Int? = null
    var capturedReadTimeout: Int? = null

    val okTransport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        capturedMethod = method
        capturedUrl = url
        capturedHeaders = headers
        capturedBody = body
        capturedConnectTimeout = connectTimeoutMs
        capturedReadTimeout = readTimeoutMs
        return PcLinkHttpResponse(200, """{"ok":true}""".toByteArray())
      }
    }

    testClient(okTransport).notifyUnpaired(link)

    assertEquals("POST", capturedMethod)
    assertEquals("$TEST_RELAY/m/$TEST_MAILBOX/phone/unpair", capturedUrl)
    assertEquals(5_000, capturedConnectTimeout)
    assertEquals(5_000, capturedReadTimeout)
    val bodyBytes = assertNotNull(capturedBody)
    assertEquals("""{"v":1}""", String(bodyBytes, Charsets.UTF_8))
    val headers = assertNotNull(capturedHeaders)
    assertEquals("application/json; charset=utf-8", headers["Content-Type"])
    assertEquals(pairId, headers["X-Haku-Pair-Id"])
    assertEquals(NOW_MS.toString(), headers["X-Haku-Ts"])
    val nonce = assertNotNull(headers["X-Haku-Nonce"])
    val expectedSig = PcLinkCrypto.signHttpRequest(authKey, "POST", "/phone/unpair", pairId, NOW_MS.toString(), nonce, bodyBytes)
    assertEquals(expectedSig, headers["X-Haku-Sig"])

    // Swallows HTTP non-200 responses
    val httpErrorTransport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse = PcLinkHttpResponse(500, """{"error":{"code":"internal","message":"fail"}}""".toByteArray())
    }
    testClient(httpErrorTransport).notifyUnpaired(link)

    // Swallows transport exceptions (IOException and RuntimeException)
    val ioThrowingTransport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse = throw IOException("network unreachable")
    }
    testClient(ioThrowingTransport).notifyUnpaired(link)

    val runtimeThrowingTransport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse = throw IllegalStateException("unexpected transport state")
    }
    testClient(runtimeThrowingTransport).notifyUnpaired(link)

    // Swallows invalid link fields cleanly without throwing
    val invalidLink = link.copy(mailbox = "bad")
    testClient(okTransport).notifyUnpaired(invalidLink)
  }

  @Test
  fun nonIoExceptionsOnSessionAndPollRetryWithBackoffAndRecover() {
    val server = FakePcServerTransport()
    val sleeps = CopyOnWriteArrayList<Long>()
    val statuses = CopyOnWriteArrayList<PcLinkConnStatus>()
    val client = PcLinkClient(
      transport = server,
      clock = { NOW_MS },
      sleepOverride = { ms -> sleeps.add(ms) },
      relayBaseUrl = TEST_RELAY,
      allowInsecureForTests = true,
    )
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    server.enqueueSessionError(IllegalStateException("tls state invalid"))
    server.enqueueSessionError(SecurityException("keystore unavailable"))
    server.enqueuePollError(IllegalStateException("socket state invalid"))
    server.enqueuePollError(SecurityException("crypto provider fault"))
    val reqId = PcLinkCrypto.randomHex(16)
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, reqId,
        """{"jsonrpc":"2.0","id":11,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { statuses.add(it) },
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(server.replyLatch.await(5, TimeUnit.SECONDS), "expected recovery and reply after non-IO faults")
    assertTrue(client.running, "poll loop must remain alive after non-IO exceptions")
    client.stop()

    assertEquals(listOf(1_000L, 2_000L, 5_000L, 15_000L), sleeps.toList())
    assertFalse(PcLinkConnStatus.OFF in statuses, "unexpected OFF status during retryable faults")
    assertEquals(reqId, server.decryptedReplies.single().first)
  }

  @Test
  fun fourConsecutive409SessionReplacedEscalateBackoffWithoutResettingOnSessionOpen() {
    val server = FakePcServerTransport()
    val sleeps = CopyOnWriteArrayList<Long>()
    val client = PcLinkClient(
      transport = server,
      clock = { NOW_MS },
      sleepOverride = { ms -> sleeps.add(ms) },
      relayBaseUrl = TEST_RELAY,
      allowInsecureForTests = true,
    )
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))
    val reqId = PcLinkCrypto.randomHex(16)

    repeat(4) {
      server.enqueuePollAction { _, _ ->
        PcLinkHttpResponse(409, """{"error":{"code":"session_replaced","message":"replaced"}}""".toByteArray())
      }
    }
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, reqId,
        """{"jsonrpc":"2.0","id":12,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(server.replyLatch.await(5, TimeUnit.SECONDS))
    client.stop()

    assertEquals(listOf(1_000L, 2_000L, 5_000L), sleeps.toList())
    assertEquals(5, server.sessionRequests.get())
  }

  @Test
  fun redundantNotifyNetworkChangedTrueDoesNotWakeSleepBackoffEarly() {
    val rootB64 = PcLinkCrypto.encodeBase64Url(PcLinkCrypto.randomBytes(32))
    val link = PcLinkRecord("0102030405060708090a0b0c0d0e0f10", "pc-1", "PC 1", TEST_MAILBOX, rootB64, 1000L)
    val sessionAttempts = AtomicInteger(0)
    val secondSessionLatch = CountDownLatch(1)
    val offlineLatch = CountDownLatch(1)
    val offlineAtNs = AtomicLong(0L)
    val secondSessionAtNs = AtomicLong(0L)
    lateinit var client: PcLinkClient

    val transport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        val attempt = sessionAttempts.incrementAndGet()
        if (attempt == 1) {
          // Prime lastNotifiedNetworkAvailable = true before entering sleepBackoff.
          client.notifyNetworkChanged(available = true)
          throw IOException("pc offline")
        }
        secondSessionAtNs.set(System.nanoTime())
        secondSessionLatch.countDown()
        return PcLinkHttpResponse(503, """{"error":{"code":"pc_offline","message":"offline"}}""".toByteArray())
      }
    }

    client = PcLinkClient(
      transport = transport,
      clock = { NOW_MS },
      sleepOverride = null,
      relayBaseUrl = TEST_RELAY,
      allowInsecureForTests = true,
    )
    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { st ->
        if (st == PcLinkConnStatus.PC_OFFLINE && offlineLatch.count > 0L) {
          offlineAtNs.set(System.nanoTime())
          offlineLatch.countDown()
        }
      },
      onUnpaired = {},
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )

    assertTrue(offlineLatch.await(5, TimeUnit.SECONDS))
    Thread.sleep(50)
    repeat(5) {
      client.notifyNetworkChanged(available = true)
    }

    assertTrue(secondSessionLatch.await(5, TimeUnit.SECONDS))
    client.stop()

    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(secondSessionAtNs.get() - offlineAtNs.get())
    assertTrue(elapsedMs >= 900L, "expected full ~1000ms backoff without early wakeup, got ${elapsedMs}ms")
  }

  @Test
  fun sleepBackoffResistsWakeSignalUntilFullDeadlineElapses() {
    val rootB64 = PcLinkCrypto.encodeBase64Url(PcLinkCrypto.randomBytes(32))
    val link = PcLinkRecord("0102030405060708090a0b0c0d0e0f10", "pc-1", "PC 1", TEST_MAILBOX, rootB64, 1000L)
    val sessionAttempts = AtomicInteger(0)
    val secondSessionLatch = CountDownLatch(1)
    val offlineLatch = CountDownLatch(1)
    val offlineAtNs = AtomicLong(0L)
    val secondSessionAtNs = AtomicLong(0L)
    lateinit var client: PcLinkClient

    val transport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        val attempt = sessionAttempts.incrementAndGet()
        if (attempt == 1) {
          // Force lastNotifiedNetworkAvailable = false so notifyNetworkChanged(true) invokes signalAll().
          client.notifyNetworkChanged(available = false)
          throw IOException("pc offline")
        }
        secondSessionAtNs.set(System.nanoTime())
        secondSessionLatch.countDown()
        return PcLinkHttpResponse(503, """{"error":{"code":"pc_offline","message":"offline"}}""".toByteArray())
      }
    }

    client = PcLinkClient(
      transport = transport,
      clock = { NOW_MS },
      sleepOverride = null,
      relayBaseUrl = TEST_RELAY,
      allowInsecureForTests = true,
    )
    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { st ->
        if (st == PcLinkConnStatus.PC_OFFLINE && offlineLatch.count > 0L) {
          offlineAtNs.set(System.nanoTime())
          offlineLatch.countDown()
        }
      },
      onUnpaired = {},
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )

    assertTrue(offlineLatch.await(5, TimeUnit.SECONDS))
    Thread.sleep(50)
    // This actually triggers wakeCondition.signalAll(); deadline loop must hold until ~1000ms elapses.
    client.notifyNetworkChanged(available = true)

    assertTrue(secondSessionLatch.await(5, TimeUnit.SECONDS))
    client.stop()

    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(secondSessionAtNs.get() - offlineAtNs.get())
    assertTrue(elapsedMs >= 900L, "expected deadline loop to hold full ~1000ms backoff after signalAll, got ${elapsedMs}ms")
  }

  @Test
  fun dispatchFloodDropsExcessCleanlyAndKeepsPollLoopAlive() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    val fourWorkersEntered = CountDownLatch(4)
    val workerGate = CountDownLatch(1)
    val acceptedCount = AtomicInteger(0)

    // 4 requests to saturate the 4 worker threads first
    for (seq in 1L..4L) {
      val reqId = PcLinkCrypto.randomHex(16)
      server.enqueuePollAction { sid, keys ->
        val env = PcLinkCrypto.seal(
          keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, seq, reqId,
          """{"jsonrpc":"2.0","id":$seq,"method":"ping"}""".toByteArray(),
        )
        PcLinkHttpResponse(200, encodeEnvelope(env))
      }
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { body ->
        val count = acceptedCount.incrementAndGet()
        if (count <= 4) {
          fourWorkersEntered.countDown()
          workerGate.await(5, TimeUnit.SECONDS)
        }
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(fourWorkersEntered.await(5, TimeUnit.SECONDS), "expected 4 dispatch workers to block")

    // Flood 22 more requests (> MAX_DISPATCH_QUEUE = 16) while all 4 workers are blocked
    for (seq in 5L..26L) {
      val reqId = PcLinkCrypto.randomHex(16)
      server.enqueuePollAction { sid, keys ->
        val env = PcLinkCrypto.seal(
          keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, seq, reqId,
          """{"jsonrpc":"2.0","id":$seq,"method":"ping"}""".toByteArray(),
        )
        PcLinkHttpResponse(200, encodeEnvelope(env))
      }
    }
    // Sentinel poll after seq=26 guarantees seq=26 has already been submitted/rejected by pool.execute
    val floodPolledLatch = CountDownLatch(1)
    server.enqueuePollAction { _, _ ->
      floodPolledLatch.countDown()
      PcLinkHttpResponse(204, ByteArray(0))
    }

    assertTrue(floodPolledLatch.await(5, TimeUnit.SECONDS), "poll loop must keep polling during dispatch flood")
    val twentyRepliesLatch = CountDownLatch(20)
    val postFloodReqId = PcLinkCrypto.randomHex(16)
    val postFloodReplyLatch = CountDownLatch(1)
    server.onReplyRecorded = {
      twentyRepliesLatch.countDown()
      if (server.decryptedReplies.any { it.first == postFloodReqId }) {
        postFloodReplyLatch.countDown()
      }
    }
    workerGate.countDown()

    assertTrue(twentyRepliesLatch.await(5, TimeUnit.SECONDS), "expected 20 accepted dispatches (4 active + 16 queued) to reply")
    assertTrue(client.running, "poll loop must remain alive after dropping excess dispatches")

    // Dispatch one more request after flood drains to prove recovery
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 27L, postFloodReqId,
        """{"jsonrpc":"2.0","id":27,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    assertTrue(postFloodReplyLatch.await(5, TimeUnit.SECONDS), "expected post-flood request to be dispatched and replied")
    client.stop()
    assertEquals(21, acceptedCount.get(), "expected 20 accepted during flood + 1 post-flood request")
  }

  @Test
  fun stopWhileWorkerInFlightDoesNotCorruptWorkerAuthKey() {
    val rootKey = PcLinkCrypto.randomBytes(32)
    val pairId = "0102030405060708090a0b0c0d0e0f10"
    val link = PcLinkRecord(pairId, "pc-1", "PC 1", TEST_MAILBOX, PcLinkCrypto.encodeBase64Url(rootKey), 1000L)
    val originalAuthKey = PcLinkCrypto.deriveAuthKey(rootKey, pairId)
    val sid = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
    val pcNonceB64 = PcLinkCrypto.encodeBase64Url(ByteArray(16) { 0x66 })
    val reqId = PcLinkCrypto.randomHex(16)

    val pollServed = AtomicBoolean(false)
    val pollThreadRef = AtomicReference<Thread?>(null)
    val pollAbortGate = CountDownLatch(1)
    val beforeSignEntered = CountDownLatch(1)
    val beforeSignGate = CountDownLatch(1)
    val replyCaptured = CountDownLatch(1)

    var capturedPath: String? = null
    var capturedHeaders: Map<String, String>? = null
    var capturedBody: ByteArray? = null
    lateinit var keys: SessionKeys

    val transport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        val path = relayPath(url)
        return when {
          method == "POST" && path == "/phone/session" -> {
            pollThreadRef.set(Thread.currentThread())
            val obj = json.parseToJsonElement(String(body!!, Charsets.UTF_8)).jsonObject
            val phoneNonce = PcLinkCrypto.decodeBase64Url(obj["phoneNonce"]!!.jsonPrimitive.content)
            val pcNonce = PcLinkCrypto.decodeBase64Url(pcNonceB64)
            keys = PcLinkCrypto.deriveSessionKeys(rootKey, sid, phoneNonce, pcNonce)
            val resp = buildJsonObject {
              put("v", 1)
              put("sessionId", sid)
              put("pcNonce", pcNonceB64)
            }
            PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
          }
          method == "GET" && path == "/phone/poll/$sid" -> {
            if (pollServed.compareAndSet(false, true)) {
              val env = PcLinkCrypto.seal(
                keys.kP2m, pairId, sid, PcLinkConstants.DIR_P2M, 1L, reqId,
                """{"jsonrpc":"2.0","id":1,"method":"ping"}""".toByteArray(),
              )
              PcLinkHttpResponse(200, encodeEnvelope(env))
            } else {
              pollAbortGate.await(5, TimeUnit.SECONDS)
              throw IOException("aborted")
            }
          }
          method == "POST" && path == "/phone/reply/$sid/$reqId" -> {
            capturedPath = path
            capturedHeaders = headers
            capturedBody = body
            replyCaptured.countDown()
            PcLinkHttpResponse(200, """{"ok":true}""".toByteArray())
          }
          else -> PcLinkHttpResponse(404, ByteArray(0))
        }
      }

      override fun abortActive() {
        pollAbortGate.countDown()
      }
    }

    val client = PcLinkClient(
      transport = transport,
      clock = {
        val pollThread = pollThreadRef.get()
        if (pollThread != null && Thread.currentThread() !== pollThread) {
          // Reached inside signedRequest() on the worker thread after `if (run.cancelled) return`
          // and directly before PcLinkCrypto.signHttpRequest(authKey, ...).
          beforeSignEntered.countDown()
          val deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
          while (beforeSignGate.count > 0L && System.nanoTime() < deadlineNs) {
            try {
              beforeSignGate.await(50, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
              // stop() calls dispatchPool.shutdownNow(); keep blocking until pollThread zeroes its authKey.
            }
          }
        }
        NOW_MS
      },
      relayBaseUrl = TEST_RELAY,
      allowInsecureForTests = true,
    )

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = {},
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    // 1. Block the worker inside signedRequest() before it computes X-Haku-Sig.
    assertTrue(beforeSignEntered.await(5, TimeUnit.SECONDS), "expected worker to reach pre-sign hook")

    // 2. Stop the client and wait until pollThread exits its finally block (zeroing runLoop's authKey).
    val pollThread = assertNotNull(pollThreadRef.get())
    client.stop()
    assertFalse(client.running)
    pollThread.join(5_000)
    assertFalse(pollThread.isAlive, "poll thread must exit and zero its authKey before releasing worker")

    // 3. Release the worker so it signs with its key copy and verify X-Haku-Sig against originalAuthKey.
    beforeSignGate.countDown()
    assertTrue(replyCaptured.await(5, TimeUnit.SECONDS), "expected reply after releasing worker")

    val headers = assertNotNull(capturedHeaders)
    val body = assertNotNull(capturedBody)
    val path = assertNotNull(capturedPath)
    val expectedSig = PcLinkCrypto.signHttpRequest(
      originalAuthKey,
      "POST",
      path,
      pairId,
      NOW_MS.toString(),
      assertNotNull(headers["X-Haku-Nonce"]),
      body,
    )
    assertEquals(expectedSig, headers["X-Haku-Sig"], "worker must sign with its own uncorrupted authKey copy")
  }

  @Test
  fun session401ClockSkewRetriesWithBackoffAndNeverUnpairs() {
    val server = FakePcServerTransport()
    val sleeps = CopyOnWriteArrayList<Long>()
    val statuses = CopyOnWriteArrayList<PcLinkConnStatus>()
    val unpairedCalls = AtomicInteger(0)
    val client = testClient(server) { ms -> sleeps.add(ms) }
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    repeat(2) {
      server.enqueueSessionResponse(
        PcLinkHttpResponse(401, """{"error":{"code":"clock_skew","message":"Clock skew"}}""".toByteArray()),
      )
    }
    val reqId = PcLinkCrypto.randomHex(16)
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, reqId,
        """{"jsonrpc":"2.0","id":21,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { statuses.add(it) },
      onUnpaired = { unpairedCalls.incrementAndGet() },
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(server.replyLatch.await(5, TimeUnit.SECONDS), "expected session to recover after 401 clock_skew")
    assertTrue(client.running)
    client.stop()

    assertEquals(listOf(1_000L, 2_000L), sleeps.toList())
    assertTrue(PcLinkConnStatus.PC_OFFLINE in statuses)
    assertEquals(0, unpairedCalls.get())
    assertEquals(3, server.sessionRequests.get())
    assertEquals(reqId, server.decryptedReplies.single().first)
  }

  @Test
  fun reply401ClockSkewNeverUnpairsAndAllowsBackoffRetryRecovery() {
    val server = FakePcServerTransport()
    val sleeps = CopyOnWriteArrayList<Long>()
    val unpairedCalls = AtomicInteger(0)
    val client = testClient(server) { ms -> sleeps.add(ms) }
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    val req1 = PcLinkCrypto.randomHex(16)
    val req2 = PcLinkCrypto.randomHex(16)
    val reply1Attempted = CountDownLatch(1)

    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, req1,
        """{"jsonrpc":"2.0","id":22,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }
    server.enqueueReplyOutcome {
      reply1Attempted.countDown()
      PcLinkHttpResponse(401, """{"error":{"code":"clock_skew","message":"Clock skew"}}""".toByteArray())
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { unpairedCalls.incrementAndGet() },
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(reply1Attempted.await(5, TimeUnit.SECONDS), "expected POST /phone/reply attempt")
    assertTrue(client.running, "401 clock_skew on reply must not stop client")
    assertEquals(0, unpairedCalls.get())

    // Subsequent poll 401 clock_skew retries with backoff without unpairing, then req2 succeeds.
    server.enqueuePollAction { _, _ ->
      PcLinkHttpResponse(401, """{"error":{"code":"clock_skew","message":"Clock skew"}}""".toByteArray())
    }
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 2L, req2,
        """{"jsonrpc":"2.0","id":23,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    assertTrue(server.replyLatch.await(5, TimeUnit.SECONDS), "expected recovery and reply for req2")
    client.stop()

    assertEquals(listOf(1_000L), sleeps.toList())
    assertEquals(0, unpairedCalls.get())
    assertEquals(2, server.replyRequests.get())
    assertEquals(req2, server.decryptedReplies.single().first)
  }

  @Test
  fun session401UnpairedCallsOnUnpairedOnceAndStops() {
    val server = FakePcServerTransport()
    val statuses = CopyOnWriteArrayList<PcLinkConnStatus>()
    val unpairedCalls = AtomicInteger(0)
    val unpairedLatch = CountDownLatch(1)
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    server.enqueueSessionResponse(
      PcLinkHttpResponse(401, """{"error":{"code":"unpaired","message":"Device is not paired"}}""".toByteArray()),
    )

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { statuses.add(it) },
      onUnpaired = {
        unpairedCalls.incrementAndGet()
        unpairedLatch.countDown()
      },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )

    assertTrue(unpairedLatch.await(5, TimeUnit.SECONDS))
    val pollThread = assertNotNull(server.pollThreadRef.get())
    pollThread.join(5_000)
    assertFalse(pollThread.isAlive)
    assertFalse(client.running)
    assertEquals(1, unpairedCalls.get())
    assertEquals(1, server.sessionRequests.get())
    assertEquals(0, server.pollRequests.get())
    assertEquals(PcLinkConnStatus.OFF, statuses.last())

    client.stop()
    assertEquals(1, unpairedCalls.get())
  }

  @Test
  fun reply401UnpairedCallsOnUnpairedOnceAndStops() {
    val server = FakePcServerTransport()
    val statuses = CopyOnWriteArrayList<PcLinkConnStatus>()
    val unpairedCalls = AtomicInteger(0)
    val unpairedLatch = CountDownLatch(1)
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    val reqId = PcLinkCrypto.randomHex(16)
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, reqId,
        """{"jsonrpc":"2.0","id":24,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }
    server.enqueueReplyOutcome {
      PcLinkHttpResponse(401, """{"error":{"code":"unpaired","message":"Device is not paired"}}""".toByteArray())
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { statuses.add(it) },
      onUnpaired = {
        unpairedCalls.incrementAndGet()
        unpairedLatch.countDown()
      },
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(unpairedLatch.await(5, TimeUnit.SECONDS))
    val pollThread = assertNotNull(server.pollThreadRef.get())
    pollThread.join(5_000)
    assertFalse(pollThread.isAlive)
    assertFalse(client.running)
    assertEquals(1, unpairedCalls.get())
    assertEquals(1, server.sessionRequests.get())
    assertEquals(1, server.replyRequests.get())
    assertTrue(PcLinkConnStatus.OFF in statuses)

    client.stop()
    assertEquals(1, unpairedCalls.get())
  }

  @Test
  fun reply404SessionExpiredResetsAndReopensSession() {
    val server = FakePcServerTransport()
    val sleeps = CopyOnWriteArrayList<Long>()
    val twoSessionsLatch = CountDownLatch(2)
    server.onSessionOpened = { twoSessionsLatch.countDown() }
    val client = testClient(server) { ms -> sleeps.add(ms) }
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    val req1 = PcLinkCrypto.randomHex(16)
    val req2 = PcLinkCrypto.randomHex(16)
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, req1,
        """{"jsonrpc":"2.0","id":25,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }
    server.enqueueReplyOutcome {
      PcLinkHttpResponse(404, """{"error":{"code":"session_expired","message":"Unknown session"}}""".toByteArray())
    }

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { body ->
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )

    assertTrue(twoSessionsLatch.await(5, TimeUnit.SECONDS), "expected 404 session_expired on reply to reopen session")
    server.enqueuePollAction { sid, keys ->
      val env = PcLinkCrypto.seal(
        keys.kP2m, link.pairId, sid, PcLinkConstants.DIR_P2M, 1L, req2,
        """{"jsonrpc":"2.0","id":26,"method":"ping"}""".toByteArray(),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    assertTrue(server.replyLatch.await(5, TimeUnit.SECONDS), "expected reply on reopened session")
    client.stop()

    assertEquals(2, server.sessionRequests.get())
    assertEquals(2, server.replyRequests.get())
    assertEquals(2, server.replySessionIds.size)
    assertTrue(server.replySessionIds[0] != server.replySessionIds[1], "reopened session must use a fresh sessionId")
    assertEquals(req2, server.decryptedReplies.single().first)
    assertTrue(sleeps.isEmpty(), "reopening after reply 404 session_expired should happen immediately without backoff")
  }

  @Test
  fun sendTaskRpcHappyPathSignsTaskEndpointSealsM2pAndOpensP2mReply() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))
    val connected = CountDownLatch(1)

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { if (it == PcLinkConnStatus.CONNECTED) connected.countDown() },
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    assertTrue(connected.await(5, TimeUnit.SECONDS), "expected CONNECTED")
    // Wait until runLoop publishes active session
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    val requestJson = """{"v":1,"op":"task.status"}"""
    val responseJson = """{"v":1,"ok":true,"tasks":[]}"""
    server.enqueueTaskOutcome { sid, reqId, _, keys ->
      val env = PcLinkCrypto.seal(
        key = keys.kP2m,
        pairId = link.pairId,
        sessionId = sid,
        dir = PcLinkConstants.DIR_P2M,
        seq = server.nextPcSeq(),
        reqId = reqId,
        plaintextUtf8 = responseJson.toByteArray(Charsets.UTF_8),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }

    val result = client.sendTaskRpc(requestJson.toByteArray(Charsets.UTF_8))
    client.stop()

    assertTrue(result is PcLinkTaskRpcResult.Ok)
    assertEquals(responseJson, String(result.bodyUtf8, Charsets.UTF_8))
    assertEquals(1, server.taskRequests.get())
    assertEquals(requestJson, server.decryptedTasks.single().second)
    val taskUrl = server.requestedUrls.first { it.contains("/phone/task/") }
    assertTrue(taskUrl.startsWith("$TEST_RELAY/m/$TEST_MAILBOX/phone/task/"))
  }

  @Test
  fun sendTaskRpcConcurrentWithPollGuardsReplayWindow() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))
    val connected = CountDownLatch(1)
    val pollDispatchCount = AtomicInteger(0)

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = { if (it == PcLinkConnStatus.CONNECTED) connected.countDown() },
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { body ->
        pollDispatchCount.incrementAndGet()
        ExternalMcpProtocol.handleJsonRpc(
          body = body,
          versionName = "0.0.5",
          callTool = { _, _ -> ExternalToolOutput(ExternalOutcome.OK, "ok") },
        )
      },
    )
    assertTrue(connected.await(5, TimeUnit.SECONDS))
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    // Interleave 20 p2m poll pings with 24 concurrent sendTaskRpc calls on 4 threads.
    repeat(20) { idx ->
      server.enqueuePollAction { sid, keys ->
        val reqId = PcLinkCrypto.randomHex(16)
        val env = PcLinkCrypto.seal(
          key = keys.kP2m,
          pairId = link.pairId,
          sessionId = sid,
          dir = PcLinkConstants.DIR_P2M,
          seq = server.nextPcSeq(),
          reqId = reqId,
          plaintextUtf8 = """{"jsonrpc":"2.0","id":$idx,"method":"ping"}""".toByteArray(Charsets.UTF_8),
        )
        PcLinkHttpResponse(200, encodeEnvelope(env))
      }
    }

    val pool = Executors.newFixedThreadPool(4)
    val totalRpc = 24
    val futures = (0 until totalRpc).map { i ->
      pool.submit<PcLinkTaskRpcResult> {
        client.sendTaskRpc("""{"v":1,"op":"task.status","i":$i}""".toByteArray(Charsets.UTF_8))
      }
    }
    val results = futures.map { it.get(5, TimeUnit.SECONDS) }
    pool.shutdown()

    val pollDeadline = System.currentTimeMillis() + 5_000L
    while (pollDispatchCount.get() < 20 && System.currentTimeMillis() < pollDeadline) {
      Thread.sleep(10)
    }
    client.stop()

    assertTrue(results.all { it is PcLinkTaskRpcResult.Ok }, "expected all concurrent RPCs to succeed, got $results")
    assertEquals(20, pollDispatchCount.get())
  }

  @Test
  fun sendTaskRpc401UnpairedTriggersOnUnpairedAndStopsClient() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))
    val connected = CountDownLatch(1)
    val unpairedLatch = CountDownLatch(1)
    val unpairedCalls = AtomicInteger(0)
    val statuses = CopyOnWriteArrayList<PcLinkConnStatus>()

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {
        statuses.add(it)
        if (it == PcLinkConnStatus.CONNECTED) connected.countDown()
      },
      onUnpaired = {
        unpairedCalls.incrementAndGet()
        unpairedLatch.countDown()
      },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    assertTrue(connected.await(5, TimeUnit.SECONDS))
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }

    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(401, """{"error":{"code":"unpaired","message":"Unpaired"}}""".toByteArray())
    }

    val result = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertEquals(PcLinkTaskRpcResult.Unpaired, result)
    assertTrue(unpairedLatch.await(5, TimeUnit.SECONDS))
    Thread.sleep(50)
    assertFalse(client.running)
    assertEquals(1, unpairedCalls.get())
    assertEquals(PcLinkConnStatus.OFF, statuses.last())
    assertEquals(PcLinkTaskRpcResult.NotConnected, client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8)))
  }

  @Test
  fun sendTaskRpc404SessionExpiredAnd409ClearSessionForReopen() {
    val server = FakePcServerTransport()
    val twoSessions = CountDownLatch(2)
    server.onSessionOpened = { twoSessions.countDown() }
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(404, """{"error":{"code":"session_expired","message":"Unknown session"}}""".toByteArray())
    }
    val res1 = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertEquals(PcLinkTaskRpcResult.SessionExpired, res1)

    assertTrue(twoSessions.await(5, TimeUnit.SECONDS), "expected session reopen after 404")
    val deadline2 = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline2) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    val res2 = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertTrue(res2 is PcLinkTaskRpcResult.Ok, "expected RPC on reopened session to succeed, got $res2")

    // Also verify 409 session_replaced behaves identically
    val threeSessions = CountDownLatch(1)
    server.onSessionOpened = { threeSessions.countDown() }
    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(409, """{"error":{"code":"session_replaced","message":"Replaced"}}""".toByteArray())
    }
    val res3 = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertEquals(PcLinkTaskRpcResult.SessionExpired, res3)
    assertTrue(threeSessions.await(5, TimeUnit.SECONDS), "expected session reopen after 409")

    client.stop()
  }

  @Test
  fun sendTaskRpc503PcOffline504AndIoErrorReturnPcOfflineWithoutUnpairing() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))
    val unpairedCalls = AtomicInteger(0)

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { unpairedCalls.incrementAndGet() },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(503, """{"error":{"code":"pc_offline","message":"offline"}}""".toByteArray())
    }
    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(504, """{"error":{"code":"pc_timeout","message":"timeout"}}""".toByteArray())
    }
    server.enqueueTaskOutcome { _, _, _, _ ->
      throw IOException("socket reset")
    }

    assertEquals(PcLinkTaskRpcResult.PcOffline, client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray()))
    assertEquals(PcLinkTaskRpcResult.PcOffline, client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray()))
    assertEquals(PcLinkTaskRpcResult.PcOffline, client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray()))
    assertTrue(client.running)
    assertEquals(0, unpairedCalls.get())

    // Subsequent normal RPC succeeds on the same session
    val ok = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray())
    assertTrue(ok is PcLinkTaskRpcResult.Ok)
    client.stop()
  }

  @Test
  fun sendTaskRpcRejectsTamperedReplyAndWrongReqId() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    assertEquals(PcLinkTaskRpcResult.NotConnected, client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray()))

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    // 1) Tampered ciphertext
    server.enqueueTaskOutcome { sid, reqId, _, keys ->
      val env = PcLinkCrypto.seal(
        key = keys.kP2m,
        pairId = link.pairId,
        sessionId = sid,
        dir = PcLinkConstants.DIR_P2M,
        seq = server.nextPcSeq(),
        reqId = reqId,
        plaintextUtf8 = """{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8),
      )
      // flip a middle char: the last base64 char can hold only padding bits, so changing it may not change the bytes
      val i = env.ct.length / 2
      val flipped = if (env.ct[i] == 'A') 'B' else 'A'
      PcLinkHttpResponse(200, encodeEnvelope(env.copy(ct = env.ct.substring(0, i) + flipped + env.ct.substring(i + 1))))
    }
    val tamperedRes = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray())
    assertTrue(tamperedRes is PcLinkTaskRpcResult.BadReply)

    // 2) Wrong reqId (even when validly encrypted for the session)
    server.enqueueTaskOutcome { sid, reqId, _, keys ->
      val wrongReqId = if (reqId.startsWith("0")) "1" + reqId.drop(1) else "0" + reqId.drop(1)
      val env = PcLinkCrypto.seal(
        key = keys.kP2m,
        pairId = link.pairId,
        sessionId = sid,
        dir = PcLinkConstants.DIR_P2M,
        seq = server.nextPcSeq(),
        reqId = wrongReqId,
        plaintextUtf8 = """{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }
    val wrongReqRes = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray())
    assertTrue(wrongReqRes is PcLinkTaskRpcResult.BadReply)

    // 3) Valid subsequent RPC succeeds (neither tampered nor wrong-reqId broke replay window)
    val okRes = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray())
    assertTrue(okRes is PcLinkTaskRpcResult.Ok)
    client.stop()
  }

  @Test
  fun sendTaskRpc401NonUnpaired404NotFoundAnd413ReturnHttpErrorAndKeepSession() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))
    val unpairedCalls = AtomicInteger(0)

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { unpairedCalls.incrementAndGet() },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    // 1) 401 with code != "unpaired" returns HttpError and does NOT unpair
    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(401, """{"error":{"code":"clock_skew","message":"Clock skew"}}""".toByteArray())
    }
    assertEquals(
      PcLinkTaskRpcResult.HttpError(401, "clock_skew"),
      client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray()),
    )
    assertTrue(client.running)
    assertTrue(client.hasActiveSession)
    assertEquals(0, unpairedCalls.get())

    // 2) 404 with code != "session_expired" returns HttpError and keeps the session
    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(404, """{"error":{"code":"not_found","message":"Missing"}}""".toByteArray())
    }
    assertEquals(
      PcLinkTaskRpcResult.HttpError(404, "not_found"),
      client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray()),
    )
    assertTrue(client.hasActiveSession)
    assertEquals(1, server.sessionRequests.get())

    // 3) 409 with code != "session_replaced" returns HttpError and keeps the session
    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(409, """{"error":{"code":"conflict","message":"Conflict"}}""".toByteArray())
    }
    assertEquals(
      PcLinkTaskRpcResult.HttpError(409, "conflict"),
      client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray()),
    )
    assertTrue(client.hasActiveSession)
    assertEquals(1, server.sessionRequests.get())

    // 4) 413 payload_too_large returns HttpError and keeps the session
    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(413, """{"error":{"code":"payload_too_large","message":"Too large"}}""".toByteArray())
    }
    assertEquals(
      PcLinkTaskRpcResult.HttpError(413, "payload_too_large"),
      client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray()),
    )
    assertTrue(client.hasActiveSession)
    assertEquals(1, server.sessionRequests.get())

    // Session is still alive for a subsequent valid RPC
    val ok = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray())
    assertTrue(ok is PcLinkTaskRpcResult.Ok)
    assertEquals(1, server.sessionRequests.get())
    client.stop()
  }

  @Test
  fun sendTaskRpcIoExceptionAfterSessionClearedReturnsSessionExpired() {
    val server = FakePcServerTransport()
    val twoSessions = CountDownLatch(2)
    server.onSessionOpened = { twoSessions.countDown() }
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    val firstEntered = CountDownLatch(1)
    val releaseFirst = CountDownLatch(1)
    // Call 1 blocks on /phone/task; Call 2 gets 404 session_expired and clears sessionRef;
    // Call 1 then fails with IOException and must report SessionExpired (not PcOffline).
    server.enqueueTaskOutcome { _, _, _, _ ->
      firstEntered.countDown()
      releaseFirst.await(5, TimeUnit.SECONDS)
      throw IOException("aborted by session reset")
    }
    server.enqueueTaskOutcome { _, _, _, _ ->
      PcLinkHttpResponse(404, """{"error":{"code":"session_expired","message":"Expired"}}""".toByteArray())
    }

    val pool = Executors.newFixedThreadPool(2)
    val firstFuture = pool.submit<PcLinkTaskRpcResult> {
      client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray())
    }
    assertTrue(firstEntered.await(5, TimeUnit.SECONDS))

    val secondFuture = pool.submit<PcLinkTaskRpcResult> {
      client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray())
    }
    assertEquals(PcLinkTaskRpcResult.SessionExpired, secondFuture.get(5, TimeUnit.SECONDS))
    releaseFirst.countDown()
    assertEquals(PcLinkTaskRpcResult.SessionExpired, firstFuture.get(5, TimeUnit.SECONDS))

    assertTrue(twoSessions.await(5, TimeUnit.SECONDS))
    pool.shutdown()
    client.stop()
  }

  @Test
  fun sendTaskRpcRejectsReplayedP2mSeqAndDirM2pReply() {
    val server = FakePcServerTransport()
    val client = testClient(server)
    val link = client.confirmPairing(client.startPairing(TEST_CODE, "phone-test-01", "Pixel"))

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    val deadline = System.currentTimeMillis() + 2_000L
    while (!client.hasActiveSession && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertTrue(client.hasActiveSession)

    // 1) Initial valid RPC records p2m seq=1 in the inbound replay window.
    var firstP2mSeq = 0L
    server.enqueueTaskOutcome { sid, reqId, _, keys ->
      firstP2mSeq = server.nextPcSeq()
      val env = PcLinkCrypto.seal(
        key = keys.kP2m,
        pairId = link.pairId,
        sessionId = sid,
        dir = PcLinkConstants.DIR_P2M,
        seq = firstP2mSeq,
        reqId = reqId,
        plaintextUtf8 = """{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8),
      )
      PcLinkHttpResponse(200, encodeEnvelope(env))
    }
    val firstRes = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertTrue(firstRes is PcLinkTaskRpcResult.Ok)
    assertEquals(1L, firstP2mSeq)

    // 2) Replayed p2m seq=1 (with fresh reqId) must be rejected by the replay window.
    server.enqueueTaskOutcome { sid, reqId, _, keys ->
      val replayedEnv = PcLinkCrypto.seal(
        key = keys.kP2m,
        pairId = link.pairId,
        sessionId = sid,
        dir = PcLinkConstants.DIR_P2M,
        seq = firstP2mSeq,
        reqId = reqId,
        plaintextUtf8 = """{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8),
      )
      PcLinkHttpResponse(200, encodeEnvelope(replayedEnv))
    }
    val replayedRes = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertEquals(PcLinkTaskRpcResult.BadReply("open_failed"), replayedRes)

    // 3) Reply with dir="m2p" (under kP2m or reflected under kM2p) must be rejected.
    server.enqueueTaskOutcome { sid, reqId, _, keys ->
      val wrongDirEnv = PcLinkCrypto.seal(
        key = keys.kP2m,
        pairId = link.pairId,
        sessionId = sid,
        dir = PcLinkConstants.DIR_M2P,
        seq = server.nextPcSeq(),
        reqId = reqId,
        plaintextUtf8 = """{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8),
      )
      PcLinkHttpResponse(200, encodeEnvelope(wrongDirEnv))
    }
    val wrongDirRes = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertEquals(PcLinkTaskRpcResult.BadReply("open_failed"), wrongDirRes)

    server.enqueueTaskOutcome { sid, reqId, _, keys ->
      val reflectedEnv = PcLinkCrypto.seal(
        key = keys.kM2p,
        pairId = link.pairId,
        sessionId = sid,
        dir = PcLinkConstants.DIR_M2P,
        seq = server.nextPcSeq(),
        reqId = reqId,
        plaintextUtf8 = """{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8),
      )
      PcLinkHttpResponse(200, encodeEnvelope(reflectedEnv))
    }
    val reflectedRes = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertEquals(PcLinkTaskRpcResult.BadReply("open_failed"), reflectedRes)

    // 4) Subsequent valid p2m reply still succeeds.
    val okRes = client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
    assertTrue(okRes is PcLinkTaskRpcResult.Ok)
    client.stop()
  }

  @Test
  fun stopWhileSendTaskRpcInFlightReturnsWithoutCrashingAndNeverUsesZeroedKey() {
    val rootKey = PcLinkCrypto.randomBytes(32)
    val pairId = "0102030405060708090a0b0c0d0e0f10"
    val link = PcLinkRecord(pairId, "pc-1", "PC 1", TEST_MAILBOX, PcLinkCrypto.encodeBase64Url(rootKey), 1000L)
    val originalAuthKey = PcLinkCrypto.deriveAuthKey(rootKey, pairId)
    val sid = "ffffffffffffffffffffffffffffffff"
    val pcNonceB64 = PcLinkCrypto.encodeBase64Url(ByteArray(16) { 0x77 })

    val pollThreadRef = AtomicReference<Thread?>(null)
    val rpcThreadRef = AtomicReference<Thread?>(null)
    val pollEntered = CountDownLatch(1)
    val pollAbortGate = CountDownLatch(1)
    val beforeSignEntered = CountDownLatch(1)
    val beforeSignGate = CountDownLatch(1)
    val taskPosted = CountDownLatch(1)

    var capturedPath: String? = null
    var capturedHeaders: Map<String, String>? = null
    var capturedBody: ByteArray? = null
    lateinit var keys: SessionKeys

    val transport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        val path = relayPath(url)
        return when {
          method == "POST" && path == "/phone/session" -> {
            pollThreadRef.set(Thread.currentThread())
            val obj = json.parseToJsonElement(String(body!!, Charsets.UTF_8)).jsonObject
            val phoneNonce = PcLinkCrypto.decodeBase64Url(obj["phoneNonce"]!!.jsonPrimitive.content)
            val pcNonce = PcLinkCrypto.decodeBase64Url(pcNonceB64)
            keys = PcLinkCrypto.deriveSessionKeys(rootKey, sid, phoneNonce, pcNonce)
            val resp = buildJsonObject {
              put("v", 1)
              put("sessionId", sid)
              put("pcNonce", pcNonceB64)
            }
            PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
          }
          method == "GET" && path == "/phone/poll/$sid" -> {
            pollEntered.countDown()
            pollAbortGate.await(5, TimeUnit.SECONDS)
            throw IOException("aborted")
          }
          method == "POST" && path == "/phone/task/$sid" -> {
            capturedPath = path
            capturedHeaders = headers
            capturedBody = body
            val reqObj = json.parseToJsonElement(String(body!!, Charsets.UTF_8)).jsonObject
            val reqId = reqObj["reqId"]!!.jsonPrimitive.content
            val respEnv = PcLinkCrypto.seal(
              key = keys.kP2m,
              pairId = pairId,
              sessionId = sid,
              dir = PcLinkConstants.DIR_P2M,
              seq = 1L,
              reqId = reqId,
              plaintextUtf8 = """{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8),
            )
            taskPosted.countDown()
            PcLinkHttpResponse(200, encodeEnvelope(respEnv))
          }
          else -> PcLinkHttpResponse(404, ByteArray(0))
        }
      }

      override fun abortActive() {
        pollAbortGate.countDown()
      }
    }

    val client = PcLinkClient(
      transport = transport,
      clock = {
        val rpcThread = rpcThreadRef.get()
        if (rpcThread != null && Thread.currentThread() === rpcThread) {
          beforeSignEntered.countDown()
          beforeSignGate.await(5, TimeUnit.SECONDS)
        }
        NOW_MS
      },
      relayBaseUrl = TEST_RELAY,
      allowInsecureForTests = true,
    )

    client.start(
      link = link,
      isNetworkReady = { true },
      onStatus = {},
      onUnpaired = { error("unexpected unpair") },
      dispatchJsonRpc = { McpHttpResponse(200, "{}") },
    )
    assertTrue(pollEntered.await(5, TimeUnit.SECONDS))
    assertTrue(client.hasActiveSession)

    val pool = Executors.newSingleThreadExecutor()
    try {
      val rpcFuture = pool.submit<PcLinkTaskRpcResult> {
        rpcThreadRef.set(Thread.currentThread())
        client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
      }

      assertTrue(beforeSignEntered.await(5, TimeUnit.SECONDS), "expected sendTaskRpc to reach pre-sign hook")

      val pollThread = assertNotNull(pollThreadRef.get())
      client.stop()
      assertFalse(client.running)
      pollThread.join(5_000)
      assertFalse(pollThread.isAlive, "poll thread must exit and zero run authKey before releasing RPC")

      beforeSignGate.countDown()
      val result = rpcFuture.get(5, TimeUnit.SECONDS)
      assertTrue(taskPosted.await(5, TimeUnit.SECONDS))

      assertFalse(result is PcLinkTaskRpcResult.Ok, "stopped sendTaskRpc must not return Ok")
      assertTrue(
        result is PcLinkTaskRpcResult.NotConnected || result is PcLinkTaskRpcResult.PcOffline,
        "expected NotConnected or PcOffline, got $result",
      )

      val headers = assertNotNull(capturedHeaders)
      val body = assertNotNull(capturedBody)
      val path = assertNotNull(capturedPath)
      val nonce = assertNotNull(headers["X-Haku-Nonce"])
      val expectedSig = PcLinkCrypto.signHttpRequest(originalAuthKey, "POST", path, pairId, NOW_MS.toString(), nonce, body)
      val zeroedSig = PcLinkCrypto.signHttpRequest(ByteArray(32), "POST", path, pairId, NOW_MS.toString(), nonce, body)
      assertEquals(expectedSig, headers["X-Haku-Sig"], "in-flight sendTaskRpc must sign with uncorrupted authKey copy")
      assertTrue(zeroedSig != headers["X-Haku-Sig"], "in-flight sendTaskRpc must never sign with a zeroed key")
    } finally {
      pool.shutdownNow()
    }
  }

  @Test
  fun stopWhileSendTaskRpcBlockedInTransportAbortsWithoutOk() {
    val rootKey = PcLinkCrypto.randomBytes(32)
    val pairId = "0102030405060708090a0b0c0d0e0f10"
    val link = PcLinkRecord(pairId, "pc-1", "PC 1", TEST_MAILBOX, PcLinkCrypto.encodeBase64Url(rootKey), 1000L)
    val sid = "11111111111111111111111111111111"
    val pcNonceB64 = PcLinkCrypto.encodeBase64Url(ByteArray(16) { 0x88.toByte() })

    val pollEntered = CountDownLatch(1)
    val pollAbortGate = CountDownLatch(1)
    val taskEntered = CountDownLatch(1)
    val taskAbortGate = CountDownLatch(1)

    val transport = object : PcLinkHttpTransport {
      override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
      ): PcLinkHttpResponse {
        val path = relayPath(url)
        return when {
          method == "POST" && path == "/phone/session" -> {
            val resp = buildJsonObject {
              put("v", 1)
              put("sessionId", sid)
              put("pcNonce", pcNonceB64)
            }
            PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
          }
          method == "GET" && path == "/phone/poll/$sid" -> {
            pollEntered.countDown()
            pollAbortGate.await(5, TimeUnit.SECONDS)
            throw IOException("poll aborted")
          }
          method == "POST" && path == "/phone/task/$sid" -> {
            taskEntered.countDown()
            taskAbortGate.await(5, TimeUnit.SECONDS)
            throw IOException("task aborted on stop")
          }
          else -> PcLinkHttpResponse(404, ByteArray(0))
        }
      }

      override fun abortActive() {
        pollAbortGate.countDown()
        taskAbortGate.countDown()
      }
    }

    val client = testClient(transport)
    client.start(link, { true }, {}, {}, { McpHttpResponse(200, "{}") })
    assertTrue(pollEntered.await(5, TimeUnit.SECONDS))
    assertTrue(client.hasActiveSession)

    val pool = Executors.newSingleThreadExecutor()
    try {
      val rpcFuture = pool.submit<PcLinkTaskRpcResult> {
        client.sendTaskRpc("""{"v":1,"op":"task.status"}""".toByteArray(Charsets.UTF_8))
      }
      assertTrue(taskEntered.await(5, TimeUnit.SECONDS))

      client.stop()
      val result = rpcFuture.get(5, TimeUnit.SECONDS)
      assertFalse(result is PcLinkTaskRpcResult.Ok)
      assertTrue(
        result is PcLinkTaskRpcResult.NotConnected || result is PcLinkTaskRpcResult.PcOffline,
        "expected NotConnected or PcOffline, got $result",
      )
    } finally {
      pool.shutdownNow()
    }
  }

  private fun encodeEnvelope(env: PcLinkEnvelope): ByteArray = json.encodeToString(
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
  ).toByteArray(Charsets.UTF_8)

  private fun hexToBytes(hex: String): ByteArray =
    ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

  private inner class FakePcServerTransport(
    private val tamperServerMac: Boolean = false,
    private val badPcPub: Boolean = false,
  ) : PcLinkHttpTransport {
    private val json = Json { ignoreUnknownKeys = true }
    private val pcKp = PcLinkCrypto.generateP256KeyPair()
    private val saltPc = PcLinkCrypto.randomBytes(16)
    val pairId = PcLinkCrypto.randomHex(16)
    val desktopId = "desktop-test-01"
    val desktopName = "My Test PC"

    private var phoneId: String? = null
    private var commitBytes: ByteArray? = null
    var secrets: PairingSecrets? = null
    private var activeSessionId: String? = null
    private var activeKeys: SessionKeys? = null
    private var pcRecvWindow = PcLinkReplayWindow(64)
    private var pcSendSeq = 0L

    private val sessionErrors = ArrayDeque<Exception>()
    private val pollOutcomes = ArrayDeque<() -> PcLinkHttpResponse>()
    private val replyOutcomes = ArrayDeque<() -> PcLinkHttpResponse>()
    private val taskOutcomes = ArrayDeque<(String, String, ByteArray, SessionKeys) -> PcLinkHttpResponse>()
    val sessionRequests = AtomicInteger(0)
    val pollRequests = AtomicInteger(0)
    val replyRequests = AtomicInteger(0)
    val taskRequests = AtomicInteger(0)
    val pollThreadRef = AtomicReference<Thread?>(null)
    val replySessionIds = CopyOnWriteArrayList<String>()
    val cancelledPairIds = CopyOnWriteArrayList<String>()
    val decryptedReplies = CopyOnWriteArrayList<Pair<String, String>>()
    val decryptedTasks = CopyOnWriteArrayList<Pair<String, String>>()
    val replyLatch = CountDownLatch(1)
    var onReplyRecorded: (() -> Unit)? = null
    var onSessionOpened: ((String) -> Unit)? = null
    val requestedUrls = CopyOnWriteArrayList<String>()
    val codeLookups = CopyOnWriteArrayList<String>()
    var enrollStatus: Int = 200
    var enrollBody: ByteArray? = null
    var lastPhoneLabel: String? = null
    var codeStatus: Int = 200
    var codeBody: ByteArray? = null
    var codeMailbox: String = TEST_MAILBOX
    private val sessionResponses = ArrayDeque<PcLinkHttpResponse>()
    private val lock = Any()
    private val stopBlocking = AtomicBoolean(false)

    fun enqueueSessionError(e: Exception) = synchronized(lock) { sessionErrors.addLast(e) }

    fun enqueueSessionResponse(r: PcLinkHttpResponse) = synchronized(lock) { sessionResponses.addLast(r) }

    fun enqueuePollError(e: Exception) = synchronized(lock) {
      pollOutcomes.addLast { throw e }
    }

    fun enqueueReplyOutcome(block: () -> PcLinkHttpResponse) = synchronized(lock) {
      replyOutcomes.addLast(block)
    }

    fun enqueueTaskOutcome(block: (sid: String, reqId: String, plain: ByteArray, keys: SessionKeys) -> PcLinkHttpResponse) =
      synchronized(lock) {
        taskOutcomes.addLast(block)
      }

    fun nextPcSeq(): Long = synchronized(lock) {
      pcSendSeq += 1L
      pcSendSeq
    }

    fun enqueuePollAction(block: (sessionId: String, keys: SessionKeys) -> PcLinkHttpResponse) = synchronized(lock) {
      pollOutcomes.addLast {
        val sid = activeSessionId!!
        val keys = activeKeys!!
        block(sid, keys)
      }
    }

    override fun request(
      method: String,
      url: String,
      headers: Map<String, String>,
      body: ByteArray?,
      connectTimeoutMs: Int,
      readTimeoutMs: Int,
    ): PcLinkHttpResponse {
      requestedUrls.add(url)
      val rawPath = url.substringAfter("://").substringAfter('/', "").let { "/$it" }
      if (method == "GET" && rawPath.startsWith("/code/")) return handleCodeLookup(rawPath.removePrefix("/code/"))
      if (method == "POST" && rawPath == "/enroll") {
        assertEquals("""{"v":1}""", String(body!!, Charsets.UTF_8))
        if (enrollStatus != 200) return PcLinkHttpResponse(enrollStatus, enrollBody ?: ByteArray(0))
        return PcLinkHttpResponse(
          200,
          enrollBody ?: """{"v":1,"mailbox":"$TEST_MAILBOX","expiresAtMs":${NOW_MS + 300_000}}""".toByteArray(),
        )
      }
      assertTrue(rawPath.startsWith("/m/$TEST_MAILBOX/"), "phone endpoints must be addressed through the relay mailbox")
      val path = rawPath.removePrefix("/m/$TEST_MAILBOX")
      return when {
        method == "POST" && path == "/phone/pair/hello" -> handleHello(body!!)
        method == "POST" && path == "/phone/pair/reveal" -> handleReveal(body!!)
        method == "POST" && path == "/phone/pair/confirm" -> handleConfirm(body!!)
        method == "POST" && path == "/phone/pair/cancel" -> {
          val obj = json.parseToJsonElement(String(body!!, Charsets.UTF_8)).jsonObject
          assertEquals(1, obj["v"]!!.jsonPrimitive.int)
          cancelledPairIds.add(obj["pairId"]!!.jsonPrimitive.content)
          PcLinkHttpResponse(200, """{"ok":true}""".toByteArray())
        }
        method == "POST" && path == "/phone/session" -> handleSession(method, path, headers, body ?: ByteArray(0))
        method == "GET" && path.startsWith("/phone/poll/") -> handlePoll(method, path, headers)
        method == "POST" && path.startsWith("/phone/reply/") -> handleReply(method, path, headers, body ?: ByteArray(0))
        method == "POST" && path.startsWith("/phone/task/") -> handleTask(method, path, headers, body ?: ByteArray(0))
        else -> PcLinkHttpResponse(404, """{"error":{"code":"not_found","message":"Not found"}}""".toByteArray())
      }
    }

    private fun handleCodeLookup(code: String): PcLinkHttpResponse {
      codeLookups.add(code)
      if (codeStatus != 200) return PcLinkHttpResponse(codeStatus, codeBody ?: ByteArray(0))
      val resp = buildJsonObject { put("mailbox", codeMailbox) }
      return PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
    }

    private fun handleHello(body: ByteArray): PcLinkHttpResponse {
      val obj = json.parseToJsonElement(String(body, Charsets.UTF_8)).jsonObject
      phoneId = obj["phoneId"]!!.jsonPrimitive.content
      lastPhoneLabel = obj["phoneLabel"]!!.jsonPrimitive.content
      commitBytes = PcLinkCrypto.decodeBase64Url(obj["commit"]!!.jsonPrimitive.content)
      val pcPubOut = if (badPcPub) PcLinkCrypto.encodeBase64Url(ByteArray(91)) else pcKp.publicSpkiB64Url
      val resp = buildJsonObject {
        put("v", 1)
        put("pairId", pairId)
        put("desktopId", desktopId)
        put("desktopName", desktopName)
        put("pcPub", pcPubOut)
        put("saltPc", PcLinkCrypto.encodeBase64Url(saltPc))
      }
      return PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
    }

    private fun handleReveal(body: ByteArray): PcLinkHttpResponse {
      val obj = json.parseToJsonElement(String(body, Charsets.UTF_8)).jsonObject
      assertEquals(pairId, obj["pairId"]!!.jsonPrimitive.content)
      val phonePubBytes = PcLinkCrypto.decodeBase64Url(obj["phonePub"]!!.jsonPrimitive.content)
      val saltPhone = PcLinkCrypto.decodeBase64Url(obj["saltPhone"]!!.jsonPrimitive.content)
      assertTrue(PcLinkCrypto.verifyCommit(commitBytes!!, phonePubBytes, saltPhone))

      val ecdhSecret = PcLinkCrypto.ecdh(pcKp.privateKey, phonePubBytes)
      secrets = PcLinkCrypto.derivePairingSecrets(
        ecdhSecret = ecdhSecret,
        pairId = pairId,
        desktopId = desktopId,
        phoneId = phoneId!!,
        pcPubDer = pcKp.publicSpkiDer,
        phonePubDer = phonePubBytes,
        saltPc = saltPc,
        saltPhone = saltPhone,
      )
      val resp = buildJsonObject {
        put("v", 1)
        put("pairId", pairId)
        put("status", "waiting_confirm")
      }
      return PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
    }

    private fun handleConfirm(body: ByteArray): PcLinkHttpResponse {
      val obj = json.parseToJsonElement(String(body, Charsets.UTF_8)).jsonObject
      assertEquals(pairId, obj["pairId"]!!.jsonPrimitive.content)
      val confirmMac = PcLinkCrypto.decodeBase64Url(obj["confirmMac"]!!.jsonPrimitive.content)
      val expected = PcLinkCrypto.decodeBase64Url(secrets!!.confirmMacB64Url)
      assertTrue(PcLinkCrypto.constantTimeEquals(confirmMac, expected))

      val outMac = if (tamperServerMac) {
        PcLinkCrypto.encodeBase64Url(ByteArray(32) { 0x42 })
      } else {
        secrets!!.serverMacB64Url
      }
      val resp = buildJsonObject {
        put("v", 1)
        put("pairId", pairId)
        put("serverMac", outMac)
      }
      return PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
    }

    private fun verifyAuth(method: String, path: String, headers: Map<String, String>, body: ByteArray) {
      val hPairId = headers["X-Haku-Pair-Id"]!!
      val hTs = headers["X-Haku-Ts"]!!
      val hNonce = headers["X-Haku-Nonce"]!!
      val hSig = headers["X-Haku-Sig"]!!
      assertEquals(pairId, hPairId)
      val expectedSig = PcLinkCrypto.signHttpRequest(secrets!!.authKey, method, path, hPairId, hTs, hNonce, body)
      assertTrue(
        PcLinkCrypto.constantTimeEquals(
          PcLinkCrypto.decodeBase64Url(hSig),
          PcLinkCrypto.decodeBase64Url(expectedSig),
        ),
        "Invalid X-Haku-Sig for $method $path",
      )
    }

    private fun handleSession(
      method: String,
      path: String,
      headers: Map<String, String>,
      body: ByteArray,
    ): PcLinkHttpResponse {
      pollThreadRef.set(Thread.currentThread())
      sessionRequests.incrementAndGet()
      synchronized(lock) {
        if (sessionErrors.isNotEmpty()) throw sessionErrors.removeFirst()
        if (sessionResponses.isNotEmpty()) return sessionResponses.removeFirst()
      }
      verifyAuth(method, path, headers, body)
      val obj = json.parseToJsonElement(String(body, Charsets.UTF_8)).jsonObject
      val phoneNonce = PcLinkCrypto.decodeBase64Url(obj["phoneNonce"]!!.jsonPrimitive.content)
      val sessionId = PcLinkCrypto.randomHex(16)
      val pcNonce = PcLinkCrypto.randomBytes(16)
      activeSessionId = sessionId
      activeKeys = PcLinkCrypto.deriveSessionKeys(secrets!!.rootKey, sessionId, phoneNonce, pcNonce)
      pcRecvWindow = PcLinkReplayWindow(64)
      synchronized(lock) { pcSendSeq = 0L }
      onSessionOpened?.invoke(sessionId)
      val resp = buildJsonObject {
        put("v", 1)
        put("sessionId", sessionId)
        put("pcNonce", PcLinkCrypto.encodeBase64Url(pcNonce))
        put("pollHoldMs", 25_000)
      }
      return PcLinkHttpResponse(200, json.encodeToString(JsonObject.serializer(), resp).toByteArray())
    }

    private fun handlePoll(method: String, path: String, headers: Map<String, String>): PcLinkHttpResponse {
      pollRequests.incrementAndGet()
      verifyAuth(method, path, headers, ByteArray(0))
      val sid = path.removePrefix("/phone/poll/")
      val action = synchronized(lock) {
        if (pollOutcomes.isNotEmpty()) pollOutcomes.removeFirst() else null
      }
      if (action != null) {
        return action()
      }
      if (sid != activeSessionId) {
        return PcLinkHttpResponse(404, """{"error":{"code":"session_expired","message":"expired"}}""".toByteArray())
      }
      if (!stopBlocking.get()) {
        Thread.sleep(15)
      }
      return PcLinkHttpResponse(204, ByteArray(0))
    }

    private fun handleReply(
      method: String,
      path: String,
      headers: Map<String, String>,
      body: ByteArray,
    ): PcLinkHttpResponse {
      replyRequests.incrementAndGet()
      verifyAuth(method, path, headers, body)
      val parts = path.removePrefix("/phone/reply/").split('/')
      val sid = parts[0]
      val reqId = parts[1]
      replySessionIds.add(sid)
      assertEquals(activeSessionId, sid)
      val outcome = synchronized(lock) {
        if (replyOutcomes.isNotEmpty()) replyOutcomes.removeFirst() else null
      }
      if (outcome != null) {
        return outcome()
      }
      val obj = json.parseToJsonElement(String(body, Charsets.UTF_8)).jsonObject
      val env = PcLinkEnvelope(
        v = obj["v"]!!.jsonPrimitive.int,
        pairId = obj["pairId"]!!.jsonPrimitive.content,
        sessionId = obj["sessionId"]!!.jsonPrimitive.content,
        dir = obj["dir"]!!.jsonPrimitive.content,
        seq = obj["seq"]!!.jsonPrimitive.long,
        reqId = obj["reqId"]!!.jsonPrimitive.content,
        ct = obj["ct"]!!.jsonPrimitive.content,
      )
      // four dispatch workers answer at once and the window is not thread-safe (the real PC is single-threaded)
      val plain = synchronized(lock) {
        PcLinkCrypto.open(
          key = activeKeys!!.kM2p,
          envelope = env,
          expectedPairId = pairId,
          expectedSessionId = sid,
          expectedDir = PcLinkConstants.DIR_M2P,
          expectedReqId = reqId,
          replayWindow = pcRecvWindow,
        )
      }
      decryptedReplies.add(reqId to String(plain, Charsets.UTF_8))
      replyLatch.countDown()
      onReplyRecorded?.invoke()
      return PcLinkHttpResponse(200, """{"ok":true}""".toByteArray())
    }

    private fun handleTask(
      method: String,
      path: String,
      headers: Map<String, String>,
      body: ByteArray,
    ): PcLinkHttpResponse {
      taskRequests.incrementAndGet()
      verifyAuth(method, path, headers, body)
      val sid = path.removePrefix("/phone/task/")
      if (sid != activeSessionId) {
        return PcLinkHttpResponse(404, """{"error":{"code":"session_expired","message":"expired"}}""".toByteArray())
      }
      val obj = json.parseToJsonElement(String(body, Charsets.UTF_8)).jsonObject
      val env = PcLinkEnvelope(
        v = obj["v"]!!.jsonPrimitive.int,
        pairId = obj["pairId"]!!.jsonPrimitive.content,
        sessionId = obj["sessionId"]!!.jsonPrimitive.content,
        dir = obj["dir"]!!.jsonPrimitive.content,
        seq = obj["seq"]!!.jsonPrimitive.long,
        reqId = obj["reqId"]!!.jsonPrimitive.content,
        ct = obj["ct"]!!.jsonPrimitive.content,
      )
      val keys = activeKeys!!
      val plain = synchronized(lock) {
        PcLinkCrypto.open(
          key = keys.kM2p,
          envelope = env,
          expectedPairId = pairId,
          expectedSessionId = sid,
          expectedDir = PcLinkConstants.DIR_M2P,
          expectedReqId = env.reqId,
          replayWindow = pcRecvWindow,
        )
      }
      decryptedTasks.add(env.reqId to String(plain, Charsets.UTF_8))
      val outcome = synchronized(lock) {
        if (taskOutcomes.isNotEmpty()) taskOutcomes.removeFirst() else null
      }
      if (outcome != null) {
        return outcome(sid, env.reqId, plain, keys)
      }
      val respEnv = PcLinkCrypto.seal(
        key = keys.kP2m,
        pairId = pairId,
        sessionId = sid,
        dir = PcLinkConstants.DIR_P2M,
        seq = nextPcSeq(),
        reqId = env.reqId,
        plaintextUtf8 = """{"v":1,"ok":true,"tasks":[]}""".toByteArray(Charsets.UTF_8),
      )
      return PcLinkHttpResponse(200, encodeEnvelope(respEnv))
    }
  }
}
