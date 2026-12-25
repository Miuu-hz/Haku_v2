package com.bbpillow.haku.network.external

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.summary.LayeredSummaries
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummarySource
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for `list_locked_titles`, `request_unlock`, `PageRecord.hideTitle`, and 30-minute per-chat
 * per-page temporary unlocks across gateway, memory source, RAG (chunked & unchunked), and acceptor.
 */
class ExternalLockedTitleUnlockTest {
  private val rig = ExternalRig()
  private val store = rig.store
  private val chatId = PcLinkSlot.AI_CHAT.connectionId
  private val desktopId = PcLinkSlot.DESKTOP.connectionId
  private val uuidA = "11111111-1111-4111-8111-111111111111"
  private val uuidB = "22222222-2222-4222-8222-222222222222"
  private val chatConnA = PcLinkSlot.clientConnectionId(uuidA)
  private val chatConnB = PcLinkSlot.clientConnectionId(uuidB)
  private val hour = 3_600_000L
  private val thirtyMin = ExternalMemoryGateway.UNLOCK_DURATION_MS

  @AfterTest fun close() = rig.close()

  private fun setupWorkspace(onConsent: (ExternalConsentPromptOutput) -> Unit = {}): ExternalMemoryGateway {
    store.putProject(
      ExternalProjectRecord("all", "ทั้งหมด", setOf(ExternalProjectRecord.ALL_UNLOCKED), ExternalAccess.READ_PROPOSE, 1L),
    )
    store.putConnection(ExternalConnectionRecord(chatId, "แชท AI", setOf("all"), 1L))
    store.putConnection(ExternalConnectionRecord(desktopId, "Haku Desktop", setOf("all"), 1L))
    rig.pages.putCategory(CategoryRecord("cat-1", name = "งาน", sort = 1.0, createdUtcMs = 1L))
    return ExternalMemoryGateway(
      repo = store,
      source = rig.source,
      clock = { rig.now },
      onConsentRequested = onConsent,
      rag = rig.rag,
      pageEditor = rig.pageEditor,
    )
  }

  private fun addPageWithBodyAndAttachment(
    id: String,
    title: String,
    body: String,
    aiExternal: Boolean = false,
    hideTitle: Boolean = false,
    kind: PageKind = PageKind.NOTE,
    attachmentText: String? = null,
    reindex: Boolean = true,
  ): String? {
    rig.pages.putPage(
      PageRecord(
        id = id,
        kind = kind,
        categoryId = "cat-1",
        title = title,
        aiExternal = aiExternal,
        createdUtcMs = 1L,
        updatedUtcMs = 100L,
        hideTitle = hideTitle,
      ),
    )
    val ops = mutableListOf<BlockWriteOp>(
      BlockWriteOp.Upsert(BlockRecord("b-$id", id, sort = 1024.0, type = BlockType.TEXT, text = body, updatedUtcMs = 100L)),
    )
    var attId: String? = null
    if (attachmentText != null) {
      val saved = rig.attachments.save(id, "doc-$id.txt", "text/plain", attachmentText.encodeToByteArray()) as SaveResult.Saved
      attId = saved.attachmentId
      ops += BlockWriteOp.Upsert(
        BlockRecord(
          id = "att-$id",
          pageId = id,
          sort = 2048.0,
          type = BlockType.FILE,
          text = "doc-$id.txt",
          props = AttachmentMeta(attId, "doc-$id.txt", "text/plain", attachmentText.length.toLong()).encode(),
          updatedUtcMs = 100L,
        ),
      )
    }
    rig.pages.putBlocks(id, ops)
    if (reindex) rig.pageIndexer.reindex(id)
    return attId
  }

  private fun callChat(
    g: ExternalMemoryGateway,
    tool: String,
    args: ExternalToolArgs,
    uuid: String = uuidA,
    label: String = "Claude",
  ): ExternalToolOutput =
    g.call(chatId, tool, args.copy(project = args.project ?: "all", client = ExternalClientIdentity(uuid, label)))

  private fun grantReadForChat(uuid: String = uuidA) {
    store.putGrant(
      ExternalGrantRecord(
        connectionId = PcLinkSlot.clientConnectionId(uuid),
        projectId = "all",
        untilEpochMs = rig.now + 24 * hour,
        once = false,
        scope = ExternalGrantRecord.SCOPE_READ,
      ),
    )
  }

  @Test fun hideTitlePageIsAbsentFromListingsAndReturnsSameNotFoundAsMissing() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupWorkspace { prompts += it }
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    grantReadForChat(uuidA)

    addPageWithBodyAndAttachment("p-visible", "แผนลับทั่วไป", "เนื้อหาทั่วไป")
    addPageWithBodyAndAttachment("p-hidden", "แผนซ่อนชื่อ", "เนื้อหาซ่อนชื่อ", aiExternal = false, hideTitle = true)

    val listAll = callChat(g, "list_locked_titles", ExternalToolArgs())
    assertEquals(ExternalOutcome.OK, listAll.outcome)
    assertTrue("p-visible" in listAll.text && "แผนลับทั่วไป" in listAll.text)
    assertFalse("p-hidden" in listAll.text || "แผนซ่อนชื่อ" in listAll.text)

    val listFiltered = callChat(g, "list_locked_titles", ExternalToolArgs(query = "ซ่อน"))
    assertEquals(ExternalOutcome.OK, listFiltered.outcome)
    assertFalse("p-hidden" in listFiltered.text || "แผนซ่อนชื่อ" in listFiltered.text)

    val hiddenUnlock = callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-hidden|page", reason = "ขออ่าน"))
    val missingUnlock = callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|missing|page", reason = "ขออ่าน"))
    assertEquals(ExternalOutcome.NOT_FOUND, hiddenUnlock.outcome)
    assertEquals(missingUnlock.outcome, hiddenUnlock.outcome)
    assertEquals(missingUnlock.text, hiddenUnlock.text)
    assertTrue(prompts.isEmpty())
    assertTrue(store.consentRequests().isEmpty())
  }

  @Test fun switchOffHidesLockedTitlesWithExplanationAndRefusesUnlockWithoutProbing() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupWorkspace { prompts += it }
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = false))
    grantReadForChat(uuidA)

    addPageWithBodyAndAttachment("p-locked", "หัวข้อลับ", "เนื้อหาลับ")
    addPageWithBodyAndAttachment("p-hidden", "หัวข้อซ่อน", "เนื้อหาซ่อน", hideTitle = true)

    val listOut = callChat(g, "list_locked_titles", ExternalToolArgs())
    assertEquals(ExternalOutcome.OK, listOut.outcome)
    assertTrue("\"enabled\":false" in listOut.text)
    assertTrue("\"explanation\":" in listOut.text)
    assertTrue("\"items\":[]" in listOut.text)
    assertFalse("หัวข้อลับ" in listOut.text || "p-locked" in listOut.text)

    val rLocked = callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-locked|page", reason = "ขออ่าน"))
    val rHidden = callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-hidden|page", reason = "ขออ่าน"))
    val rMissing = callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|missing|page", reason = "ขออ่าน"))
    assertEquals(ExternalOutcome.DENIED, rLocked.outcome)
    assertEquals(rLocked, rHidden)
    assertEquals(rLocked, rMissing)
    assertTrue(prompts.isEmpty())
    assertTrue(store.consentRequests().isEmpty())
  }

  @Test fun titleOnlySearchNeverLeaksBodyWordsAndExcludesSummaryPages() {
    val g = setupWorkspace()
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    grantReadForChat(uuidA)

    addPageWithBodyAndAttachment("p-1", "บันทึกโปรเจกต์อัลฟ่า", "คำลับเฉพาะในเนื้อหาเท่านั้น")
    addPageWithBodyAndAttachment("p-2", "บันทึกรายจ่าย", "อีกเรื่องหนึ่ง")
    addPageWithBodyAndAttachment("p-hide", "โปรเจกต์ซ่อนชื่อ", "คำลับเฉพาะในเนื้อหาเท่านั้น", hideTitle = true)
    rig.pages.putPage(PageRecord("p-sum", PageKind.SUMMARY, "cat-1", "สรุปโปรเจกต์", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks(
      "p-sum",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            "b-sum", "p-sum", sort = 1024.0, type = BlockType.HAKU_SUMMARY, text = "สรุปเนื้อหา",
            props = SummaryMeta("cat-1", SummaryWriter.EXTERNAL, SummaryStatus.FRESH, "สรุปเนื้อหา", listOf(SummarySource("p-1", "fp"))).encode(),
            updatedUtcMs = 100L,
          ),
        ),
      ),
    )

    val byBody = callChat(g, "list_locked_titles", ExternalToolArgs(query = "คำลับเฉพาะในเนื้อหา"))
    assertEquals(ExternalOutcome.OK, byBody.outcome)
    assertTrue("\"items\":[]" in byBody.text)

    val searchByBody = callChat(g, "search", ExternalToolArgs(query = "คำลับเฉพาะในเนื้อหา"))
    assertEquals(ExternalOutcome.OK, searchByBody.outcome)
    assertFalse("p-1" in searchByBody.text || "คำลับเฉพาะในเนื้อหา" in searchByBody.text)

    val ragByBody = callChat(g, "retrieve_context", ExternalToolArgs(question = "คำลับเฉพาะในเนื้อหา", mode = "specific"))
    assertEquals(ExternalOutcome.OK, ragByBody.outcome)
    assertFalse("คำลับเฉพาะในเนื้อหา" in ragByBody.text)

    val byTitle = callChat(g, "list_locked_titles", ExternalToolArgs(query = "โปรเจกต์"))
    assertEquals(ExternalOutcome.OK, byTitle.outcome)
    assertTrue("p-1" in byTitle.text && "บันทึกโปรเจกต์อัลฟ่า" in byTitle.text)
    assertFalse("p-2" in byTitle.text || "p-hide" in byTitle.text || "p-sum" in byTitle.text)

    // Summary pages cannot be unlocked either
    assertEquals(
      ExternalOutcome.NOT_FOUND,
      callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-sum|page", reason = "ขออ่าน")).outcome,
    )
  }

  @Test fun thirtyMinuteUnlockAllowsAllReadToolsAndUnchunkedFallbackUntilExactExpiry() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupWorkspace { prompts += it }
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    grantReadForChat(uuidA)

    val attId = addPageWithBodyAndAttachment(
      id = "p-chunked",
      title = "สัญญาลับ",
      body = "เนื้อหาสัญญาลับเฉพาะกาแฟ",
      attachmentText = "รายละเอียดแนบในสัญญา",
      reindex = true,
    )!!
    // Unchunked page: blocks saved without running pageIndexer/chunks so retrieve_context uses packUnchunkedFallback
    rig.pages.putPage(PageRecord("p-unchunked", PageKind.NOTE, "cat-1", "โน้ตไม่แบ่งชิ้น", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putBlocks(
      "p-unchunked",
      listOf(BlockWriteOp.Upsert(BlockRecord("b-u", "p-unchunked", sort = 1024.0, text = "ข้อมูลดิบไม่แบ่งชิ้น", updatedUtcMs = 200L))),
    )

    // Before unlock: all 4 read paths refuse locked page
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-chunked|page")).outcome)
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "list_attachments", ExternalToolArgs(itemId = "PAGE|p-chunked|page")).outcome)
    assertEquals(
      ExternalOutcome.NOT_FOUND,
      callChat(g, "read_attachment_text", ExternalToolArgs(itemId = "PAGE|p-chunked|page", attachmentId = attId)).outcome,
    )
    assertFalse("เนื้อหาสัญญาลับ" in callChat(g, "retrieve_context", ExternalToolArgs(question = "สัญญา", mode = "specific")).text)
    assertFalse("ข้อมูลดิบไม่แบ่งชิ้น" in callChat(g, "retrieve_context", ExternalToolArgs(question = "ข้อมูลดิบ", mode = "specific")).text)

    // Request and allow 30-min unlock for p-chunked and p-unchunked
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-chunked|page", reason = "ตรวจสัญญา")).outcome)
    assertTrue(g.allowUnlock(prompts.last().requestId))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-unchunked|page", reason = "ตรวจโน้ต")).outcome)
    assertTrue(g.allowUnlock(prompts.last().requestId))

    // Also verify ExternalNoteAcceptor sees and accepts a proposal targeting the temporarily unlocked page
    store.putGrant(ExternalGrantRecord(chatConnA, "all", rig.now + hour, once = false, scope = ExternalGrantRecord.SCOPE_PROPOSE))
    assertEquals(ExternalOutcome.OK, callChat(g, "propose_note", ExternalToolArgs(text = "สรุปสัญญา", targetPageId = "PAGE|p-chunked|page")).outcome)
    val acceptor = ExternalNoteAcceptor(store, rig.pages, rig.pageIndexer) { rig.now }
    assertTrue(acceptor.listPending().single().targetAvailable)

    // Still allowed at now + 30 min - 1 ms
    rig.now += thirtyMin - 1L
    val readOk = callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-chunked|page"))
    assertEquals(ExternalOutcome.OK, readOk.outcome)
    assertTrue("เนื้อหาสัญญาลับเฉพาะกาแฟ" in readOk.text)
    val attListOk = callChat(g, "list_attachments", ExternalToolArgs(itemId = "PAGE|p-chunked|page"))
    assertEquals(ExternalOutcome.OK, attListOk.outcome)
    assertTrue(attId in attListOk.text)
    val attTextOk = callChat(g, "read_attachment_text", ExternalToolArgs(itemId = "PAGE|p-chunked|page", attachmentId = attId))
    assertEquals(ExternalOutcome.OK, attTextOk.outcome)
    assertTrue("รายละเอียดแนบในสัญญา" in attTextOk.text)
    val searchOk = callChat(g, "search", ExternalToolArgs(query = "กาแฟ"))
    assertTrue("เนื้อหาสัญญาลับเฉพาะกาแฟ" in searchOk.text)
    val ragChunkedOk = callChat(g, "retrieve_context", ExternalToolArgs(question = "กาแฟ", mode = "specific"))
    assertTrue("เนื้อหาสัญญาลับเฉพาะกาแฟ" in ragChunkedOk.text)
    val ragUnchunkedOk = callChat(g, "retrieve_context", ExternalToolArgs(question = "ข้อมูลดิบ", mode = "specific"))
    assertTrue("ข้อมูลดิบไม่แบ่งชิ้น" in ragUnchunkedOk.text)
    // Accept proposal while still unlocked
    assertTrue(acceptor.accept(store.notes().single().id) is ExternalProposalAcceptOutput.AppendedToPage)

    // At exactly now + 30 min: refused again
    rig.now += 1L
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-chunked|page")).outcome)
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "list_attachments", ExternalToolArgs(itemId = "PAGE|p-chunked|page")).outcome)
    assertEquals(
      ExternalOutcome.NOT_FOUND,
      callChat(g, "read_attachment_text", ExternalToolArgs(itemId = "PAGE|p-chunked|page", attachmentId = attId)).outcome,
    )
    assertFalse("เนื้อหาสัญญาลับเฉพาะกาแฟ" in callChat(g, "retrieve_context", ExternalToolArgs(question = "กาแฟ", mode = "specific")).text)
    assertFalse("ข้อมูลดิบไม่แบ่งชิ้น" in callChat(g, "retrieve_context", ExternalToolArgs(question = "ข้อมูลดิบ", mode = "specific")).text)
  }

  @Test fun unlockIsPerChatAndPerPage() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupWorkspace { prompts += it }
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    grantReadForChat(uuidA)
    grantReadForChat(uuidB)

    addPageWithBodyAndAttachment("p-1", "หน้าหนึ่ง", "ลับหนึ่ง")
    addPageWithBodyAndAttachment("p-2", "หน้าสอง", "ลับสอง")

    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = "ดูหน้า 1"), uuidA, "Claude").outcome)
    assertTrue(g.allowUnlock(prompts.single().requestId))

    // Chat A can read p-1, NOT p-2
    assertEquals(ExternalOutcome.OK, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-1|page"), uuidA, "Claude").outcome)
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-2|page"), uuidA, "Claude").outcome)

    // Chat B cannot read p-1 or p-2
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-1|page"), uuidB, "ChatGPT").outcome)
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-2|page"), uuidB, "ChatGPT").outcome)
  }

  @Test fun liveHideTitleAndLiveSwitchOffImmediatelyRevokeActiveUnlock() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupWorkspace { prompts += it }
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    grantReadForChat(uuidA)

    addPageWithBodyAndAttachment("p-1", "หน้าหนึ่ง", "เนื้อหาหนึ่งกาแฟ")
    callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = "ดูหน้า 1"))
    assertTrue(g.allowUnlock(prompts.single().requestId))
    assertEquals(ExternalOutcome.OK, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-1|page")).outcome)

    // 1. Live hideTitle = true immediately revokes read_item, search, retrieve_context, and list_locked_titles
    rig.pages.putPage(rig.pages.page("p-1")!!.copy(hideTitle = true, updatedUtcMs = 200L))
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-1|page")).outcome)
    assertFalse("เนื้อหาหนึ่งกาแฟ" in callChat(g, "search", ExternalToolArgs(query = "กาแฟ")).text)
    assertFalse("เนื้อหาหนึ่งกาแฟ" in callChat(g, "retrieve_context", ExternalToolArgs(question = "กาแฟ", mode = "specific")).text)
    assertFalse("p-1" in callChat(g, "list_locked_titles", ExternalToolArgs()).text)

    // Restore hideTitle = false while 30-min grant is still active, then test live switch-off revocation
    rig.pages.putPage(rig.pages.page("p-1")!!.copy(hideTitle = false, updatedUtcMs = 300L))
    assertEquals(ExternalOutcome.OK, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-1|page")).outcome)

    // 2. Live switch off immediately revokes read_item, search, retrieve_context, and list_locked_titles
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = false))
    assertEquals(ExternalOutcome.NOT_FOUND, callChat(g, "read_item", ExternalToolArgs(itemId = "PAGE|p-1|page")).outcome)
    assertFalse("เนื้อหาหนึ่งกาแฟ" in callChat(g, "search", ExternalToolArgs(query = "กาแฟ")).text)
    assertFalse("เนื้อหาหนึ่งกาแฟ" in callChat(g, "retrieve_context", ExternalToolArgs(question = "กาแฟ", mode = "specific")).text)
    val listOff = callChat(g, "list_locked_titles", ExternalToolArgs())
    assertTrue("\"enabled\":false" in listOff.text)
    assertFalse("p-1" in listOff.text)
  }

  @Test fun denyCooldownWaitingAndConsentTextSanitization() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupWorkspace { prompts += it }
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))

    addPageWithBodyAndAttachment("p-1", "สัญญา\u202Eลับ\nปีนี้", "เนื้อหา")
    addPageWithBodyAndAttachment("p-2", "หน้าสอง", "เนื้อหาสอง")

    // Reject reason > 140 chars before creating any request
    val tooLong = callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = "ก".repeat(141)))
    assertEquals(ExternalOutcome.BAD_REQUEST, tooLong.outcome)
    assertTrue(prompts.isEmpty())

    // Exact 140-char reason with bidi/control chars is sanitized
    val dirtyReason = "ขอตรวจ\u202Eสัญญา\nเพื่อสรุป"
    val ask1 = callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = dirtyReason))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, ask1.outcome)
    assertEquals(1, prompts.size)
    val prompt = prompts.single()
    val req = store.consentRequests().single()
    assertEquals("p-1", req.pageId)
    assertEquals("p-1", prompt.pageId)
    assertFalse(prompt.chatRead)
    assertEquals(ExternalConsentText.PUBLIC_BODY, prompt.publicBody)
    assertFalse("\u202E" in prompt.body || "\u202E" in req.summary)
    assertTrue("แชท AI · Claude ขอเปิด 'สัญญาลับ ปีนี้'" in prompt.body)
    assertTrue("แชท AI · Claude ขอเปิด 'สัญญาลับ ปีนี้'" in req.summary)
    assertTrue("เหตุผลจาก AI: ขอตรวจสัญญา เพื่อสรุป" in prompt.body)
    assertTrue("เหตุผลจาก AI: ขอตรวจสัญญา เพื่อสรุป" in req.summary)

    // Waiting poll while pending returns NEEDS_CONSENT without re-prompting
    assertEquals(
      ExternalOutcome.NEEDS_CONSENT,
      callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = dirtyReason, waiting = true)).outcome,
    )
    assertEquals(1, prompts.size)

    // Deny -> waiting=true returns DENIED, and repeat request within 1h returns DENIED with NO new request or callback
    assertTrue(g.deny(req.id))
    assertTrue(store.consentRequests().isEmpty())
    assertEquals(
      ExternalOutcome.DENIED,
      callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = "ขออีกครั้ง", waiting = true)).outcome,
    )
    rig.now += hour - 1L
    assertEquals(
      ExternalOutcome.DENIED,
      callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = "ขออีกครั้ง")).outcome,
    )
    assertTrue(store.consentRequests().isEmpty())
    assertEquals(1, prompts.size)

    // Another page on same chat and same page on another chat are unaffected by the cooldown
    assertEquals(
      ExternalOutcome.NEEDS_CONSENT,
      callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-2|page", reason = "หน้าอื่น"), uuidA, "Claude").outcome,
    )
    assertEquals(
      ExternalOutcome.NEEDS_CONSENT,
      callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = "แชทอื่น"), uuidB, "ChatGPT").outcome,
    )
    assertEquals(3, prompts.size)

    // After 1 hour passes for chat A on p-1, it prompts again
    rig.now += 1L
    assertEquals(
      ExternalOutcome.NEEDS_CONSENT,
      callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = "หลัง 1 ชม."), uuidA, "Claude").outcome,
    )
    assertEquals(4, prompts.size)
  }

  @Test fun genericAllowMethodsRejectUnlockRequestsWithoutCreatingWideGrants() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupWorkspace { prompts += it }
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    addPageWithBodyAndAttachment("p-1", "หน้าลับ", "เนื้อหาลับ")

    assertEquals(ExternalOutcome.NEEDS_CONSENT, callChat(g, "request_unlock", ExternalToolArgs(itemId = "PAGE|p-1|page", reason = "ขออ่าน")).outcome)
    val reqId = prompts.single().requestId

    assertFalse(g.allow(reqId, once = false, durationMs = hour))
    assertFalse(g.allowOnce(reqId))
    assertFalse(g.allowFor(reqId, hour))
    assertFalse(g.allowToday(reqId))

    // Pending request untouched and no SCOPE_READ / SCOPE_PROPOSE grant created
    assertEquals(reqId, store.consentRequests().single().id)
    assertNull(store.activeGrant(chatConnA, "all", rig.now, ExternalGrantRecord.SCOPE_READ))
    assertNull(store.activeGrant(chatConnA, "all", rig.now, ExternalGrantRecord.SCOPE_PROPOSE))

    // Real allowUnlock succeeds
    assertTrue(g.allowUnlock(reqId))
    assertTrue(store.consentRequests().isEmpty())
    assertNull(store.activeGrant(chatConnA, "all", rig.now, ExternalGrantRecord.SCOPE_READ))
  }

  @Test fun desktopLinkFollowsTheLockedTitlesSwitch() {
    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = setupWorkspace { prompts += it }
    addPageWithBodyAndAttachment("p-locked", "หัวข้อลับ", "เนื้อหาลับ")
    store.putGrant(ExternalGrantRecord(desktopId, "all", rig.now + hour, once = false, scope = ExternalGrantRecord.SCOPE_READ))
    val item = "PAGE|p-locked|page"
    fun desk(tool: String, args: ExternalToolArgs = ExternalToolArgs()) = g.call(desktopId, tool, args.copy(project = "all"))

    // switch off: no title, no way to ask
    assertFalse("หัวข้อลับ" in desk("list_locked_titles").text)
    assertEquals(ExternalOutcome.DENIED, desk("request_unlock", ExternalToolArgs(itemId = item, reason = "ขออ่าน")).outcome)
    assertTrue(prompts.isEmpty())

    // switch on: title only, then ask, then 30 minutes of reading
    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    val listed = desk("list_locked_titles").text
    assertTrue("หัวข้อลับ" in listed)
    assertFalse("เนื้อหาลับ" in listed)
    assertEquals(ExternalOutcome.NOT_FOUND, desk("read_item", ExternalToolArgs(itemId = item)).outcome)
    assertEquals(ExternalOutcome.NEEDS_CONSENT, desk("request_unlock", ExternalToolArgs(itemId = item, reason = "ขออ่าน")).outcome)
    assertFalse(prompts.single().cloud)
    assertTrue(g.allowUnlock(prompts.single().requestId))
    assertTrue("เนื้อหาลับ" in desk("read_item", ExternalToolArgs(itemId = item)).text)
    assertTrue(item in desk("check_items", ExternalToolArgs(itemIds = listOf(item))).text)
    // the desktop's unlock is not the chat's
    assertFalse("เนื้อหาลับ" in callChat(g, "read_item", ExternalToolArgs(itemId = item)).text)
    rig.now += thirtyMin
    assertEquals(ExternalOutcome.NOT_FOUND, desk("read_item", ExternalToolArgs(itemId = item)).outcome)
    assertFalse(item in desk("check_items", ExternalToolArgs(itemIds = listOf(item))).text)

    // core memory stays visible to the desktop with the chat's switch off
    rig.memory.writeCoreFact(com.bbpillow.haku.memory.CoreFactInput("you", "ข้อเท็จจริงแกน", com.bbpillow.haku.memory.Provenance.USER_TYPED, 100L))
    assertTrue("ข้อเท็จจริงแกน" in desk("search", ExternalToolArgs(query = "ข้อเท็จจริงแกน")).text)
  }

  @Test fun lockedSummaryIsSentOnlyWhenAllowedCurrentAndMuchShorterThanThePage() {
    val g = setupWorkspace()
    val layered = LayeredSummaries(rig.pages)
    val summary = "แผนงบโฆษณาไตรมาสแรก 45,000 บาท"
    fun add(id: String, body: String, hideTitle: Boolean = false) {
      addPageWithBodyAndAttachment(id, "หน้า $id", body, hideTitle = hideTitle)
      layered.writePageSummary(id, layered.fingerprintOf(id)!!, summary, 100L) { "sum-$id" }
    }
    add("p-long", "รายละเอียดลับ ".repeat(40))
    add("p-short", "งบ 45000")
    add("p-hidden", "รายละเอียดลับ ".repeat(40), hideTitle = true)
    store.putGrant(ExternalGrantRecord(chatConnA, "all", rig.now + hour, once = false, scope = ExternalGrantRecord.SCOPE_READ))
    fun list() = callChat(g, "list_locked_titles", ExternalToolArgs()).text

    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
    assertFalse("summary" in list())
    store.putCloudMemory(CloudMemoryOptions(lockedSummaries = true))
    assertFalse("งบโฆษณา" in list())

    store.putCloudMemory(CloudMemoryOptions(lockedTitles = true, lockedSummaries = true))
    assertEquals(CloudMemoryOptions(lockedTitles = true, lockedSummaries = true), store.cloudMemory())
    val text = list()
    assertEquals(1, Regex("\"summary\"").findAll(text).count())
    assertTrue("แผนงบโฆษณาไตรมาสแรก •,• บาท" in text)
    assertTrue("หน้า p-short" in text)
    assertFalse("p-hidden" in text)
    assertFalse("รายละเอียดลับ" in text)
    // titles are searched, summaries are not
    assertFalse("p-long" in callChat(g, "list_locked_titles", ExternalToolArgs(query = "งบโฆษณา")).text)

    // edited after it was summarised: the old summary no longer leaves
    addPageWithBodyAndAttachment("p-long", "หน้า p-long", "ข้อความใหม่ ".repeat(40))
    assertFalse("summary" in list())
  }
}
