package com.bbpillow.haku.network.external

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The second Phone Link (cloud AI chat): store slots, gateway allowlist and consent text. */
class ExternalAiChatSlotTest {
  private val rig = ExternalRig()
  private val store = rig.store
  private val chat = PcLinkSlot.AI_CHAT.connectionId
  private val desktop = PcLinkSlot.DESKTOP.connectionId

  @AfterTest fun close() = rig.close()

  private fun link(name: String, mailbox: String) = PcLinkRecord(
    pairId = "0102030405060708090a0b0c0d0e0f10",
    desktopId = "id-$name",
    desktopName = name,
    mailbox = mailbox,
    rootKeyBase64Url = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
    createdEpochMs = 1_000L,
  )

  private val hour = 3_600_000L
  private val uuidA = "11111111-1111-4111-8111-111111111111"
  private val uuidB = "22222222-2222-4222-8222-222222222222"
  private val chatA = PcLinkSlot.clientConnectionId(uuidA)
  private val chatB = PcLinkSlot.clientConnectionId(uuidB)

  private fun callChat(
    g: ExternalMemoryGateway,
    tool: String,
    args: ExternalToolArgs,
    client: ExternalClientIdentity? = ExternalClientIdentity(uuidA, "Claude"),
  ) = g.call(chat, tool, args.copy(client = client))

  private fun setupBoth(onConsent: (ExternalConsentPromptOutput) -> Unit = {}): ExternalMemoryGateway {
    store.putProject(ExternalProjectRecord("all", "ความจำทั้งหมด", setOf(ExternalProjectRecord.ALL_UNLOCKED), ExternalAccess.READ_PROPOSE, 1L))
    store.putConnection(ExternalConnectionRecord(desktop, "Haku Desktop", setOf("all"), 1L))
    store.putConnection(ExternalConnectionRecord(chat, "แชท AI", setOf("all"), 1L))
    return ExternalMemoryGateway(store, rig.source, { rig.now }, rag = rig.rag, pageEditor = rig.pageEditor, onConsentRequested = onConsent)
  }

  // --- store ---

  @Test fun slotsAreStoredIndependentlyAndClearWipesBoth() {
    val d = link("Desk", "AAAAAAAAAAAAAAAAAAAAAA")
    val c = link("Cloud", "BBBBBBBBBBBBBBBBBBBBBB")
    store.putPcLink(d)
    assertNull(store.pcLink(PcLinkSlot.AI_CHAT))
    store.putPcLink(c, PcLinkSlot.AI_CHAT)
    assertEquals(d, store.pcLink())
    assertEquals(c, store.pcLink(PcLinkSlot.AI_CHAT))
    store.deletePcLink(PcLinkSlot.AI_CHAT)
    assertNull(store.pcLink(PcLinkSlot.AI_CHAT))
    assertEquals(d, store.pcLink())
    store.putPcLink(c, PcLinkSlot.AI_CHAT)
    store.deletePcLink()
    assertNull(store.pcLink())
    assertEquals(c, store.pcLink(PcLinkSlot.AI_CHAT))
    store.putPcLink(d)
    store.clear()
    assertNull(store.pcLink())
    assertNull(store.pcLink(PcLinkSlot.AI_CHAT))
  }

  @Test fun oldDatabaseWithoutChatTableKeepsItsDesktopLinkOnOpen() {
    val old = BundledSQLiteDriver().open(":memory:")
    try {
      old.execSQL(
        "CREATE TABLE ext_pc_link(id INTEGER PRIMARY KEY CHECK(id = 1), pair_id TEXT NOT NULL, desktop_id TEXT NOT NULL, " +
          "desktop_name TEXT NOT NULL, mailbox TEXT NOT NULL, root_key_b64 TEXT NOT NULL, created_ms INTEGER NOT NULL)",
      )
      old.execSQL("INSERT INTO ext_pc_link VALUES(1, 'p', 'd', 'Old Desktop', 'M', 'K', 5)")
      val upgraded = ExternalMemoryStore(old)
      assertEquals("Old Desktop", upgraded.pcLink()!!.desktopName)
      assertNull(upgraded.pcLink(PcLinkSlot.AI_CHAT))
      upgraded.putPcLink(link("Cloud", "CCCCCCCCCCCCCCCCCCCCCC"), PcLinkSlot.AI_CHAT)
      assertEquals("Old Desktop", upgraded.pcLink()!!.desktopName)
    } finally {
      old.close()
    }
  }

  // --- gateway allowlist ---

  @Test fun cloudConnectionIsDeniedPageToolsWithoutAnyConsentRequestAndItIsLogged() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    val blocks = callChat(g, "read_page_blocks", ExternalToolArgs(project = "all", itemId = "PAGE|n1|page"))
    val edit = callChat(g, "edit_page", ExternalToolArgs(project = "all", itemId = "PAGE|n1|page", expectedRevision = 1L, title = "x"))
    assertEquals(ExternalOutcome.DENIED, blocks.outcome)
    assertEquals(ExternalOutcome.DENIED, edit.outcome)
    assertTrue(prompts.isEmpty(), "no notification for a denied tool")
    assertTrue(store.consentRequests().isEmpty())
    val log = store.log(10)
    assertEquals(listOf("edit_page", "read_page_blocks"), log.map { it.tool })
    assertTrue(log.all { it.outcome == ExternalOutcome.DENIED && it.connectionId == chatA })
  }

  @Test fun everyToolOutsideTheCloudAllowlistIsDeniedAndTheAllowedOnesStillAsk() {
    val g = setupBoth()
    assertEquals(
      setOf(ExternalTool.READ_PAGE_BLOCKS, ExternalTool.EDIT_PAGE, ExternalTool.CHECK_ITEMS),
      ExternalTool.entries.toSet() - ExternalTool.CLOUD_ALLOWED,
    )
    val args = ExternalToolArgs(project = "all", query = "กาแฟ", itemId = "PAGE|n1|page", attachmentId = "a1", question = "q", text = "บันทึก")
    for (tool in ExternalTool.CLOUD_ALLOWED - ExternalTool.LIST_PROJECTS - ExternalTool.REQUEST_UNLOCK - ExternalTool.JOB_TOOLS) {
      val out = callChat(g, tool.toolName, args)
      assertEquals(ExternalOutcome.NEEDS_CONSENT, out.outcome, tool.toolName)
    }
    assertEquals(
      ExternalOutcome.DENIED,
      callChat(g, ExternalTool.REQUEST_UNLOCK.toolName, args.copy(reason = "ต้องการอ่าน")).outcome,
    )
    rig.pages.putPage(com.bbpillow.haku.page.PageRecord("n1", title = "หน้าล็อก", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 1L))
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    assertEquals(
      ExternalOutcome.NEEDS_CONSENT,
      callChat(g, ExternalTool.REQUEST_UNLOCK.toolName, args.copy(reason = "ต้องการอ่าน")).outcome,
    )
    assertEquals(ExternalOutcome.OK, callChat(g, "list_projects", ExternalToolArgs()).outcome)
  }

  @Test fun desktopMayStillEditPagesAndAsksForConsent() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    val out = g.call(desktop, "edit_page", ExternalToolArgs(project = "all", itemId = "PAGE|n1|page", expectedRevision = 1L, title = "x"))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, out.outcome)
    assertFalse(prompts.single().cloud)
  }

  @Test fun grantsOfOneConnectionDoNotServeTheOther() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    val args = ExternalToolArgs(project = "all")
    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call(desktop, "list_items", args).outcome)
    assertTrue(g.allowFor("$desktop:all:list_items", 3_600_000L))
    assertEquals(ExternalOutcome.OK, g.call(desktop, "list_items", args).outcome)
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", args).outcome)
    assertTrue(prompts.last().cloud)
    assertEquals("แชท AI · Claude", prompts.last().connectionLabel)
    g.clearGrantsAndContinuations(chat)
    assertEquals(ExternalOutcome.OK, g.call(desktop, "list_items", args).outcome, "clearing one connection leaves the other")
  }

  // --- consent text ---

  @Test fun cloudConsentBodyNamesTheInternetAndTheOneMinuteRetry() {
    val p = ExternalConsentText.prompt("r", "แชท AI", "ความจำทั้งหมด", ExternalTool.SEARCH, "กาแฟ", cloud = true)
    assertTrue(p.cloud)
    assertTrue(p.body.contains("ข้อมูลที่อนุญาตจะถูกส่งให้ AI บนอินเทอร์เน็ต"))
    assertTrue(p.body.contains("1 นาที"))
    assertEquals(ExternalConsentText.PUBLIC_BODY, p.publicBody)
    assertFalse(p.publicBody.contains("กาแฟ"), "lock-screen text has no content")
  }

  @Test fun desktopConsentTextIsUnchanged() {
    val p = ExternalConsentText.prompt("r", "Haku Desktop", "ความจำทั้งหมด", ExternalTool.LIST_ITEMS, "")
    assertFalse(p.cloud)
    assertEquals("ขอดูรายการบันทึกในโปรเจกต์ \"ความจำทั้งหมด\"\nอนุญาตแล้วให้ถามใหม่อีกครั้งใน Haku Desktop", p.body)
    assertNotNull(PcLinkSlot.byConnectionId("pc-wifi"))
    assertNull(PcLinkSlot.byConnectionId("claude"))
  }

  // --- per-client identity ---

  @Test fun grantsOfClientANeverServeClientBAndLabelsAreSeparate() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    val args = ExternalToolArgs(project = "all")
    val a = ExternalClientIdentity(uuidA, "Claude")
    val b = ExternalClientIdentity(uuidB, "ChatGPT")
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", args, a).outcome)
    assertTrue(g.allowFor("$chatA:all:read", hour))
    assertEquals(ExternalOutcome.OK, callChat(g, "list_items", args, a).outcome)
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", args, b).outcome)
    assertEquals("แชท AI · Claude", store.connection(chatA)!!.label)
    assertEquals("แชท AI · ChatGPT", store.connection(chatB)!!.label)
    assertEquals("แชท AI · ChatGPT", prompts.last().connectionLabel)
    assertTrue(prompts.last().cloud)
    // the first label is kept
    callChat(g, "list_items", args, ExternalClientIdentity(uuidA, "Other"))
    assertEquals("แชท AI · Claude", store.connection(chatA)!!.label)
    // the desktop grant is not touched by any of this
    assertNull(store.activeGrant(desktop, "all", rig.now))
  }

  @Test fun missingOrMalformedIdentityIsBadRequestAndCreatesNothing() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    val args = ExternalToolArgs(project = "all")
    for (bad in listOf(null, ExternalClientIdentity("", "x"), ExternalClientIdentity("ABCDEF01-1111-4111-8111-111111111111", "x"), ExternalClientIdentity("not-a-uuid", "x"))) {
      assertEquals(ExternalOutcome.BAD_REQUEST, callChat(g, "list_items", args, bad).outcome)
    }
    assertTrue(prompts.isEmpty())
    assertTrue(store.consentRequests().isEmpty())
    assertEquals(setOf(desktop, chat), store.connections().map { it.id }.toSet())
  }

  @Test fun desktopIgnoresClientIdentityAndKeepsItsOwnConnection() {
    val g = setupBoth()
    val out = g.call(desktop, "list_items", ExternalToolArgs(project = "all", client = ExternalClientIdentity(uuidA, "Claude")))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, out.outcome)
    assertEquals("$desktop:all:list_items", store.consentRequests().single().id)
    assertEquals(2, store.connections().size)
  }

  @Test fun revokedClientStaysRevokedAfterNewCallsAndLosesGrantsAndRequests() {
    val g = setupBoth()
    val args = ExternalToolArgs(project = "all")
    callChat(g, "list_items", args)
    g.allowFor("$chatA:all:read", hour)
    callChat(g, "propose_note", ExternalToolArgs(project = "all", text = "ก"))
    assertEquals(1, store.consentRequests().size)
    store.revokeConnection(chatA)
    assertTrue(store.consentRequests().isEmpty())
    assertNull(store.activeGrant(chatA, "all", rig.now))
    repeat(2) { assertEquals(ExternalOutcome.REVOKED, callChat(g, "list_items", args).outcome) }
    assertTrue(store.connection(chatA)!!.revoked, "a new call must not un-revoke")
  }

  @Test fun the21stClientIsDeniedEvenAfterRevokingOneButKnownOnesStillWork() {
    val g = setupBoth()
    val args = ExternalToolArgs(project = "all")
    fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    for (n in 1..20) assertEquals(ExternalOutcome.OK, callChat(g, "list_projects", ExternalToolArgs(), ExternalClientIdentity(id(n), "c$n")).outcome)
    assertEquals(ExternalOutcome.DENIED, callChat(g, "list_items", args, ExternalClientIdentity(id(21), "c21")).outcome)
    assertNull(store.connection(PcLinkSlot.clientConnectionId(id(21))))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", args, ExternalClientIdentity(id(1), "c1")).outcome)
    // revoking does not free a place, or a hostile server could keep inventing clients
    store.revokeConnection(PcLinkSlot.clientConnectionId(id(2)))
    assertEquals(ExternalOutcome.DENIED, callChat(g, "list_items", args, ExternalClientIdentity(id(21), "c21")).outcome)
  }

  @Test fun pendingCloudRequestsAreCappedAcrossClientsAndDoNotBlockTheDesktop() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    val args = ExternalToolArgs(project = "all")
    fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    for (n in 1..8) assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", args, ExternalClientIdentity(id(n), "c$n")).outcome)
    val ninth = callChat(g, "list_items", args, ExternalClientIdentity(id(9), "c9"))
    assertEquals(ExternalOutcome.DENIED, ninth.outcome)
    assertEquals(8, prompts.size)
    // one already waiting keeps its answer, and the desktop link is not affected
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", args, ExternalClientIdentity(id(1), "c1")).outcome)
    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call(desktop, "list_items", args).outcome)
    // answering one makes room
    assertTrue(g.deny(prompts.first().requestId))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", args, ExternalClientIdentity(id(9), "c9")).outcome)
  }

  @Test fun queryInThePromptCannotReorderOrBreakTheText() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    callChat(g, "search", ExternalToolArgs(project = "all", query = "ก\u202Eข\u0007\nค"))
    assertTrue("\"กข ค\"" in prompts.single().body, prompts.single().body)
  }

  @Test fun editPageIsDeniedForPerClientCloudConnections() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    store.putConnection(ExternalConnectionRecord(chatB, "แชท AI · x", setOf("all"), 1L))
    val out = g.call(chatB, "edit_page", ExternalToolArgs(project = "all", itemId = "PAGE|n1|page", expectedRevision = 1L, title = "x"))
    assertEquals(ExternalOutcome.DENIED, out.outcome)
    assertTrue(prompts.isEmpty())
  }

  @Test fun slotLookupIsFailClosedForAnythingStartingWithAiChat() {
    assertEquals(PcLinkSlot.DESKTOP, PcLinkSlot.byConnectionId("pc-wifi"))
    assertEquals(PcLinkSlot.AI_CHAT, PcLinkSlot.byConnectionId("ai-chat"))
    assertEquals(PcLinkSlot.AI_CHAT, PcLinkSlot.byConnectionId(chatA))
    assertEquals(PcLinkSlot.AI_CHAT, PcLinkSlot.byConnectionId("ai-chat-evil"))
    assertNull(PcLinkSlot.byConnectionId("claude"))
  }

  @Test fun stopClearsEveryClientButNotDesktopAndUnpairRevokesAllClients() {
    val g = setupBoth()
    val args = ExternalToolArgs(project = "all")
    callChat(g, "list_items", args, ExternalClientIdentity(uuidA, "A"))
    callChat(g, "list_items", args, ExternalClientIdentity(uuidB, "B"))
    g.call(desktop, "list_items", args)
    g.allowFor("$chatA:all:read", hour)
    g.allowFor("$desktop:all:list_items", hour)
    g.clearSlotGrants(PcLinkSlot.AI_CHAT)
    assertTrue(store.consentRequests().none { PcLinkSlot.byConnectionId(it.connectionId) == PcLinkSlot.AI_CHAT })
    assertNull(store.activeGrant(chatA, "all", rig.now))
    assertNotNull(store.activeGrant(desktop, "all", rig.now))
    g.revokeSlot(PcLinkSlot.AI_CHAT)
    assertTrue(store.connection(chatA)!!.revoked && store.connection(chatB)!!.revoked && store.connection(chat)!!.revoked)
    assertFalse(store.connection(desktop)!!.revoked)
    assertEquals(ExternalOutcome.REVOKED, callChat(g, "list_items", args).outcome)
    store.deleteRevokedConnections(PcLinkSlot.AI_CHAT_CLIENT_PREFIX)
    assertNull(store.connection(chatA))
    assertNotNull(store.connection(chat), "only per-client records are deleted")
  }

  // --- label sanitising and uuid formatter ---

  @Test fun labelsAreSanitisedAsOutsideText() {
    val s = ExternalClientIdentity::sanitizeLabel
    assertEquals("Claude", s("Clau\nde\r\t\u0000 "))
    assertEquals("Claude", s("\u202EClaude\u200F\u2066"))
    assertEquals(40, s("x".repeat(100)).length)
    assertEquals(ExternalClientIdentity.FALLBACK_LABEL, s("   \n\u202E "))
    assertEquals(ExternalClientIdentity.FALLBACK_LABEL, s(null))
    val cut = s("x".repeat(39) + "😀tail")
    assertEquals("x".repeat(39), cut, "never splits an emoji at the cut")
    assertEquals("แชท AI · Haku Desktop", ExternalClientIdentity.connectionLabel("Haku Desktop"))
  }

  @Test fun hex32ShowsAsUuid() {
    assertEquals("01234567-89ab-cdef-0123-456789abcdef", hex32AsUuid("0123456789abcdef0123456789abcdef"))
    assertEquals("01234567-89ab-cdef-0123-456789abcdef", hex32AsUuid("0123456789ABCDEF0123456789ABCDEF"))
    assertNull(hex32AsUuid("0123"))
    assertNull(hex32AsUuid("g123456789abcdef0123456789abcdef"))
  }

  @Test fun unknownSourceIsNeverShownAsDesktop() {
    val labels = mapOf(chatA to "แชท AI · Claude")
    assertEquals("Haku Desktop", externalSourceLabel("pc-wifi", labels))
    assertEquals("แชท AI · Claude", externalSourceLabel(chatA, labels))
    assertEquals("ไม่ทราบที่มา", externalSourceLabel(chatB, labels))
    assertEquals("ไม่ทราบที่มา", externalSourceLabel("whatever", emptyMap()))
  }

  // --- one read consent per chat ---

  @Test fun chatReadToolsShareOneRequestAndOneGrant() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupBoth { prompts += it }
    val all = ExternalToolArgs(project = "all")
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", all).outcome)
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "search", all.copy(query = "ก")).outcome)
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "retrieve_context", all.copy(question = "ก")).outcome)
    assertEquals(1, prompts.size, "one question asks once")
    assertTrue(prompts.single().chatRead)
    assertEquals("$chatA:all:read", store.consentRequests().single().id)
    assertTrue(store.consentRequests().single().summary.contains(ExternalConsentText.CHAT_READ_PHRASE))
    assertTrue(g.allowFor("$chatA:all:read", hour))
    assertEquals(ExternalOutcome.OK, callChat(g, "list_items", all).outcome)
    assertEquals(ExternalOutcome.OK, callChat(g, "list_items", all).outcome)
    assertEquals(ExternalOutcome.OK, callChat(g, "search", all.copy(query = "ก")).outcome)
    // proposing is still its own question
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "propose_note", all.copy(text = "ก")).outcome)
    assertFalse(prompts.last().chatRead)
  }

  @Test fun allowOnceOnAChatReadDoesNotStopAfterOneCall() {
    val g = setupBoth()
    val all = ExternalToolArgs(project = "all")
    callChat(g, "list_items", all)
    assertTrue(g.allowOnce("$chatA:all:read"))
    repeat(3) { assertEquals(ExternalOutcome.OK, callChat(g, "list_items", all).outcome) }
    rig.now += ExternalMemoryGateway.ONCE_WINDOW_MS
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "list_items", all).outcome)
  }

  @Test fun desktopStillAsksPerTool() {
    val g = setupBoth()
    val all = ExternalToolArgs(project = "all")
    g.call(desktop, "list_items", all)
    g.call(desktop, "search", all.copy(query = "ก"))
    assertEquals(setOf("$desktop:all:list_items", "$desktop:all:search"), store.consentRequests().map { it.id }.toSet())
  }

  @Test fun allowTodayLastsUntilLocalMidnight() {
    val day = 86_400_000L
    assertEquals(day, ExternalMemoryGateway.msUntilLocalDayEnd(0L, 0))
    assertEquals(day - 1, ExternalMemoryGateway.msUntilLocalDayEnd(1L, 0))
    // 17:00 UTC is 00:00 in UTC+7
    assertEquals(day, ExternalMemoryGateway.msUntilLocalDayEnd(17 * 3_600_000L, 7 * 60))
    assertEquals(3_600_000L, ExternalMemoryGateway.msUntilLocalDayEnd(16 * 3_600_000L, 7 * 60))
  }
}
