package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.AiChatClient
import com.bbpillow.haku.network.external.AiChatService
import com.bbpillow.haku.network.external.AiChatSetupStage
import com.bbpillow.haku.network.external.AiConnectCode
import com.bbpillow.haku.network.external.ConnectCodeView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class AiChatSetupRpcTest {
  private val now = 1_000_000L
  private val uuid = "11111111-1111-4111-8111-111111111111"
  private val uuid2 = "22222222-2222-4222-8222-222222222222"
  private val url = "https://hakurelay.phopy.net/mcp"

  private fun ok(json: String) = PcLinkTaskRpcResult.Ok(json.toByteArray())
  private fun code(code: String = "ABCD-EFGH-JK23", url: String = this.url, ttl: String = "600000", extra: String = "") =
    ok("""{"v":1,"ok":true,"code":"$code","expiresAtMs":123,"ttlMs":$ttl,"url":"$url"$extra}""")

  @Test
  fun connectCodeCountsDownFromNowByTtlNotByTheServerClock() {
    val r = parseConnectCode(code(), now)
    val c = assertIs<SetupResult.Ok<*>>(r).value as com.bbpillow.haku.network.external.AiConnectCode
    assertEquals("ABCD-EFGH-JK23", c.code)
    assertEquals(url, c.url)
    assertEquals(now + 600_000L, c.expiresAtMs)
  }

  @Test
  fun connectCodeRejectsBadUrlCodeTtlAndTypes() {
    val bad = listOf(
      code(url = "https://hakurelay.phopy.net/mcp/"),
      code(url = "http://hakurelay.phopy.net/mcp"),
      code(url = "https://evil.example/mcp"),
      code(code = "ABCD-EFGH-JK2"),
      code(code = "abcd-efgh-jk23"),
      code(code = "ABCD-EFGH-JK20"), // 0 and 1 are not in the alphabet
      code(code = "ABCDEFGHJK23"),
      code(ttl = "0"),
      code(ttl = "99999999999"),
      code(ttl = "\"600000\""),
      code(ttl = "1.5"),
      ok("""{"v":1,"ok":true,"code":5,"expiresAtMs":1,"ttlMs":1000,"url":"$url"}"""),
      ok("""{"v":1,"ok":true,"code":"ABCD-EFGH-JK23","ttlMs":1000,"url":"$url"}"""),
      ok("""{"v":2,"ok":true,"code":"ABCD-EFGH-JK23","expiresAtMs":1,"ttlMs":1000,"url":"$url"}"""),
      ok("""{"v":1,"ok":"true","code":"ABCD-EFGH-JK23","expiresAtMs":1,"ttlMs":1000,"url":"$url"}"""),
      ok("[]"),
      ok("nope"),
      PcLinkTaskRpcResult.Ok(ByteArray(70 * 1024) { ' '.code.toByte() }),
      PcLinkTaskRpcResult.BadReply("x"),
    )
    for (r in bad) assertEquals(SetupResult.Kind.BAD_REPLY, assertIs<SetupResult.Err>(parseConnectCode(r, now)).kind)
  }

  @Test
  fun transportResultsMapToTypedErrors() {
    fun kind(r: PcLinkTaskRpcResult) = assertIs<SetupResult.Err>(parseClients(r)).kind
    assertEquals(SetupResult.Kind.NOT_CONNECTED, kind(PcLinkTaskRpcResult.NotConnected))
    assertEquals(SetupResult.Kind.UNPAIRED, kind(PcLinkTaskRpcResult.Unpaired))
    assertEquals(SetupResult.Kind.OFFLINE, kind(PcLinkTaskRpcResult.PcOffline))
    assertEquals(SetupResult.Kind.OFFLINE, kind(PcLinkTaskRpcResult.SessionExpired))
    assertEquals(SetupResult.Kind.OFFLINE, kind(PcLinkTaskRpcResult.HttpError(502, null)))
    assertEquals(SetupResult.Kind.BAD_REPLY, kind(PcLinkTaskRpcResult.HttpError(400, null)))
    val rejected = assertIs<SetupResult.Err>(parseRevoke(ok("""{"v":1,"ok":false,"error":{"code":"not_found","message":"x"}}""")))
    assertEquals(SetupResult.Kind.REJECTED, rejected.kind)
    assertEquals("not_found", rejected.code)
    val unknownCode = assertIs<SetupResult.Err>(parseRevoke(ok("""{"v":1,"ok":false,"error":{"code":"weird","message":"x"}}""")))
    assertEquals(SetupResult.Kind.BAD_REPLY, unknownCode.kind)
  }

  @Test
  fun clientsListParsesStrictly() {
    val good = ok("""{"v":1,"ok":true,"clients":[{"id":"$uuid","label":"Claude","createdMs":5,"lastUsedMs":null},{"id":"$uuid2","label":"G","createdMs":6,"lastUsedMs":9}]}""")
    val list = assertIs<SetupResult.Ok<List<AiChatClient>>>(parseClients(good)).value
    assertEquals(listOf(uuid, uuid2), list.map { it.id })
    assertEquals(9L, list[1].lastUsedMs)
    val bad = listOf(
      """{"v":1,"ok":true}""",
      """{"v":1,"ok":true,"clients":{}}""",
      """{"v":1,"ok":true,"clients":[{"id":"nope","label":"A","createdMs":1}]}""",
      """{"v":1,"ok":true,"clients":[{"id":"$uuid","label":5,"createdMs":1}]}""",
      """{"v":1,"ok":true,"clients":[{"id":"$uuid","label":"${"x".repeat(500)}","createdMs":1}]}""",
      """{"v":1,"ok":true,"clients":[{"id":"$uuid","label":"A","createdMs":"1"}]}""",
      """{"v":1,"ok":true,"clients":[{"id":"$uuid","label":"A","createdMs":-1}]}""",
      """{"v":1,"ok":true,"clients":[{"id":"$uuid","label":"A","createdMs":1,"lastUsedMs":"x"}]}""",
      """{"v":1,"ok":true,"clients":[{"id":"$uuid","label":"A","createdMs":1},{"id":"$uuid","label":"B","createdMs":1}]}""",
      """{"v":1,"ok":true,"clients":[${(1..201).joinToString(",") { """{"id":"00000000-0000-4000-8000-${it.toString().padStart(12, '0')}","label":"A","createdMs":1}""" }}]}""",
    )
    for (b in bad) assertEquals(SetupResult.Kind.BAD_REPLY, assertIs<SetupResult.Err>(parseClients(ok(b))).kind, b.take(80))
  }

  // --- pending revokes ---

  private class Backing {
    var saved: Set<String> = emptySet()
    fun store() = PendingRevokes({ saved }, { saved = it })
  }

  private class Server(var reachable: Boolean = true, var knows: Boolean = true) {
    val revoked = mutableListOf<String>()
    suspend fun send(body: ByteArray): PcLinkTaskRpcResult {
      if (!reachable) return PcLinkTaskRpcResult.PcOffline
      val text = String(body)
      val id = Regex("\"id\":\"([^\"]+)\"").find(text)!!.groupValues[1]
      if (!knows) return PcLinkTaskRpcResult.Ok("""{"v":1,"ok":false,"error":{"code":"not_found","message":"x"}}""".toByteArray())
      revoked += id
      return PcLinkTaskRpcResult.Ok("""{"v":1,"ok":true}""".toByteArray())
    }
  }

  @Test
  fun aRevokeThatCannotReachTheServerIsKeptAcrossARestartAndSentLater() = runBlocking {
    val backing = Backing()
    val server = Server(reachable = false)
    AiChatSetup(server::send, backing.store()).revoke(uuid)
    assertEquals(setOf(uuid), backing.saved)
    assertTrue(server.revoked.isEmpty())

    // app restart: a new object over the same storage; the link comes back
    server.reachable = true
    val restarted = AiChatSetup(server::send, backing.store())
    assertEquals(setOf(uuid), restarted.pendingIds())
    restarted.flushPending()
    assertEquals(listOf(uuid), server.revoked)
    assertTrue(backing.saved.isEmpty())
  }

  @Test
  fun aRevokeTheServerNeverKnewIsDroppedAndAnOnlineRevokeIsSentAtOnce() = runBlocking {
    val backing = Backing()
    val server = Server(knows = false)
    AiChatSetup(server::send, backing.store()).revoke(uuid)
    assertTrue(backing.saved.isEmpty(), "not_found means there is nothing left to revoke")
    val online = Server()
    AiChatSetup(online::send, backing.store()).revoke(uuid2)
    assertEquals(listOf(uuid2), online.revoked)
    assertTrue(backing.saved.isEmpty())
  }

  @Test
  fun aMalformedIdIsNeverStoredOrSent() = runBlocking {
    val backing = Backing()
    val server = Server()
    AiChatSetup(server::send, backing.store()).revoke("x\",\"op\":\"ai.connect_code")
    assertTrue(backing.saved.isEmpty())
    assertTrue(server.revoked.isEmpty())
  }

  @Test
  fun aRevokeAddedWhileAnotherIsBeingRemovedIsNotLost() = runBlocking {
    val backing = Backing()
    val store = PendingRevokes({ backing.saved.also { Thread.sleep(1) } }, { backing.saved = it })
    val ids = List(40) { "id-$it" }
    ids.take(20).forEach(store::add)
    (ids.take(20).map { id -> launch(Dispatchers.IO) { store.remove(id) } } + ids.drop(20).map { id -> launch(Dispatchers.IO) { store.add(id) } }).joinAll()
    assertEquals(ids.drop(20).toSet(), backing.saved)
  }

  // --- the sheet ---

  private fun setup() = AiChatSetup({ PcLinkTaskRpcResult.PcOffline }, Backing().store())
  private val showing = AiChatSetupStage.Showing(ConnectCodeView(AiConnectCode("ABCD-EFGH-JK23", url, 1L), emptySet()), AiChatService.CLAUDE, "Claude")

  @Test
  fun aCodeThatArrivesAfterTheSheetClosedIsNeverShown() = runBlocking {
    val s = setup()
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    s.run(this) {
      entered.complete(Unit)
      withContext(NonCancellable) { release.await() } // a reply already on its way
      showing
    }
    entered.await()
    s.close()
    release.complete(Unit)
    coroutineContext.job.children.toList().joinAll()
    assertEquals(AiChatSetupStage.Closed, s.stage.value)
    assertFalse(s.joined(showing, "Claude"), "a closed sheet does not reopen as joined")
    assertEquals(AiChatSetupStage.Closed, s.stage.value)
  }

  @Test
  fun anUnexpectedErrorEndsInAMessageAndNotInEndlessWaiting() = runBlocking {
    val s = setup()
    s.run(this) { error("boom") }
    assertEquals(AiChatSetupStage.Working, s.stage.value)
    coroutineContext.job.children.toList().joinAll()
    assertEquals(AiChatSetupStage.Failed(SETUP_FAILED), s.stage.value)
    s.run(this) { showing }
    coroutineContext.job.children.toList().joinAll()
    assertEquals(showing, s.stage.value)
  }
}
