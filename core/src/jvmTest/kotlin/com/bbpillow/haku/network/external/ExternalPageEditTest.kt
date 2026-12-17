package com.bbpillow.haku.network.external

import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.chunk.ChunkSearchInput
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummarySource
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalPageEditTest {
  private val rig = ExternalRig()
  private val hour = 3_600_000L

  @AfterTest fun close() = rig.close()

  private fun setupProject(access: ExternalAccess = ExternalAccess.READ_PROPOSE) {
    rig.store.putProject(
      ExternalProjectRecord("all", "ทั้งหมด", setOf(ExternalProjectRecord.ALL_UNLOCKED), access, 1L),
    )
    rig.store.putConnection(ExternalConnectionRecord("c1", "Haku Desktop", setOf("all"), 1L))
  }

  private fun gatewayWithGrants(
    maxCharsPerResult: Int = 6_000,
    onPrompt: (ExternalConsentPromptOutput) -> Unit = {},
    onPageEdited: (String) -> Unit = {},
  ): ExternalMemoryGateway {
    val g = ExternalMemoryGateway(
      repo = rig.store,
      source = rig.source,
      clock = { rig.now },
      maxCharsPerResult = maxCharsPerResult,
      onConsentRequested = onPrompt,
      rag = rig.rag,
      pageEditor = rig.pageEditor,
      onPageEdited = onPageEdited,
    )
    rig.store.putGrant(ExternalGrantRecord("c1", "all", rig.now + hour, once = false, ExternalGrantRecord.SCOPE_READ))
    rig.store.putGrant(ExternalGrantRecord("c1", "all", rig.now + hour, once = false, ExternalGrantRecord.SCOPE_EDIT))
    return g
  }

  @Test fun noteAndMeetingEditSucceedsPreservesMetadataBumpsRevisionAndReindexesThaiText() {
    setupProject()
    rig.pages.putCategory(CategoryRecord("cat-work", name = "งาน", sort = 1.0, createdUtcMs = 1L))
    rig.pages.putPage(
      PageRecord(
        id = "n1",
        kind = PageKind.NOTE,
        categoryId = "cat-work",
        title = "โน้ตเดิม",
        tags = listOf("กาแฟ", "สำคัญ"),
        aiExternal = true,
        createdUtcMs = 100L,
        updatedUtcMs = 200L,
      ),
    )
    rig.pages.putBlocks(
      "n1",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "n1", sort = 1024.0, type = BlockType.TEXT, text = "บรรทัดแรก", updatedUtcMs = 200L)),
        BlockWriteOp.Upsert(BlockRecord("b2", "n1", sort = 2048.0, type = BlockType.TODO, text = "งานเดิม", checked = false, updatedUtcMs = 200L)),
      ),
    )
    rig.pages.putPage(
      PageRecord(
        id = "m1",
        kind = PageKind.MEETING,
        categoryId = "cat-work",
        title = "ประชุมเดิม",
        aiExternal = true,
        createdUtcMs = 100L,
        updatedUtcMs = 200L,
      ),
    )
    rig.pages.putBlocks(
      "m1",
      listOf(BlockWriteOp.Upsert(BlockRecord("mb1", "m1", sort = 1024.0, type = BlockType.H1, text = "วาระ", updatedUtcMs = 200L))),
    )

    val revN1 = rig.pages.revision("n1")!!
    val revM1 = rig.pages.revision("m1")!!
    val edited = mutableListOf<String>()
    val g = gatewayWithGrants(onPageEdited = { edited += it })
    rig.now = 5_000L

    // Edit NOTE: update b1, change b2 to checked TODO, insert at head and chained after_id, delete nothing
    val noteEdit = g.call(
      "c1",
      "edit_page",
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = revN1,
        title = "โน้ตใหม่คั่วกาแฟ",
        editOps = listOf(
          ExternalBlockEditOp.Insert(id = "tmp_head", afterId = null, type = "H1", text = "หัวข้อบนสุด"),
          ExternalBlockEditOp.Update(id = "b1", text = "คั่วเมล็ดอาราบิก้า", type = "H2"),
          ExternalBlockEditOp.Update(id = "b2", text = "งานเดิม", checked = true),
          ExternalBlockEditOp.Insert(id = "tmp_mid", afterId = "b1", type = "TODO", text = "ชิมกาแฟดริป", checked = false),
          ExternalBlockEditOp.Insert(id = "tmp_chain", afterId = "tmp_mid", type = "TEXT", text = "บันทึกเพิ่มเติม"),
        ),
      ),
    )
    assertEquals(ExternalOutcome.OK, noteEdit.outcome)
    val parsedNoteOk = parseJsonObject(noteEdit.text)
    assertEquals("PAGE|n1|page", parsedNoteOk["itemId"])
    assertEquals(revN1 + 1, parsedNoteOk["revision"])
    assertEquals(5_000L, parsedNoteOk["updatedMs"])
    @Suppress("UNCHECKED_CAST")
    val idsMap = parsedNoteOk["ids"] as Map<String, Any?>
    assertEquals(setOf("tmp_head", "tmp_mid", "tmp_chain"), idsMap.keys)
    val realHead = idsMap["tmp_head"] as String
    val realMid = idsMap["tmp_mid"] as String
    val realChain = idsMap["tmp_chain"] as String
    assertTrue(realHead != "tmp_head" && realMid != "tmp_mid" && realChain != "tmp_chain")

    val updatedNote = rig.pages.page("n1")!!
    assertEquals("โน้ตใหม่คั่วกาแฟ", updatedNote.title)
    assertEquals("cat-work", updatedNote.categoryId)
    assertEquals(listOf("กาแฟ", "สำคัญ"), updatedNote.tags)
    assertTrue(updatedNote.aiExternal)
    assertEquals(5_000L, updatedNote.updatedUtcMs)
    assertEquals(revN1 + 1, rig.pages.revision("n1"))

    val blocksAfter = rig.pages.blocks("n1")
    assertEquals(listOf(realHead, "b1", realMid, realChain, "b2"), blocksAfter.map { it.id })
    assertEquals(BlockType.H1, blocksAfter[0].type)
    assertEquals(BlockType.H2, blocksAfter[1].type)
    assertEquals("คั่วเมล็ดอาราบิก้า", blocksAfter[1].text)
    assertEquals(BlockType.TODO, blocksAfter[2].type)
    assertEquals("ชิมกาแฟดริป", blocksAfter[2].text)
    assertFalse(blocksAfter[2].checked)
    assertEquals(BlockType.TEXT, blocksAfter[3].type)
    assertTrue(blocksAfter[4].checked)

    // Immediately searchable via PageIndexer
    assertTrue(rig.index.search(SearchQueryInput("อาราบิก้า", limit = 10)).isNotEmpty())
    assertTrue(rig.chunks.searchFts(ChunkSearchInput("อาราบิก้า", setOf("n1"), limit = 10)).isNotEmpty())
    assertTrue(rig.index.search(SearchQueryInput("โน้ตใหม่คั่วกาแฟ", limit = 10)).isNotEmpty())

    // Edit MEETING with delete & no inserts -> ids is {}
    rig.now = 6_000L
    val meetEdit = g.call(
      "c1",
      "edit_page",
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|m1|page",
        expectedRevision = revM1,
        title = "ประชุมคั่วกาแฟรอบสอง",
        editOps = listOf(ExternalBlockEditOp.Delete("mb1")),
      ),
    )
    assertEquals(ExternalOutcome.OK, meetEdit.outcome)
    val parsedMeetOk = parseJsonObject(meetEdit.text)
    assertEquals(revM1 + 1, parsedMeetOk["revision"])
    assertEquals(emptyMap<String, Any?>(), parsedMeetOk["ids"])
    assertTrue(rig.pages.blocks("m1").isEmpty())
    assertEquals(listOf("n1", "m1"), edited)
  }

  @Test fun noOpEditReturnsOkWithCurrentRevisionAndWritesNothing() {
    setupProject()
    rig.pages.putPage(PageRecord("n1", PageKind.NOTE, null, "หัวข้อคงเดิม", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putBlocks("n1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "n1", sort = 1024.0, text = "เหมือนเดิม", updatedUtcMs = 200L))))
    val revBefore = rig.pages.revision("n1")!!

    val g = gatewayWithGrants()
    rig.now = 9_999L
    val noOp = g.call(
      "c1",
      "edit_page",
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = revBefore,
        title = "หัวข้อคงเดิม",
        editOps = listOf(ExternalBlockEditOp.Update("b1", "เหมือนเดิม", type = "TEXT", checked = false)),
      ),
    )
    assertEquals(ExternalOutcome.OK, noOp.outcome)
    val parsed = parseJsonObject(noOp.text)
    assertEquals(revBefore, parsed["revision"])
    assertEquals(200L, parsed["updatedMs"])
    assertEquals(emptyMap<String, Any?>(), parsed["ids"])
    assertEquals(revBefore, rig.pages.revision("n1"))
    assertEquals(200L, rig.pages.page("n1")!!.updatedUtcMs)
    assertEquals(200L, rig.pages.blocks("n1").single().updatedUtcMs)
  }

  @Test fun staleExpectedRevisionReturnsConflictWithoutTouchingDbOrConsumingAllowOnce() {
    setupProject()
    rig.pages.putPage(PageRecord("n1", PageKind.NOTE, null, "ต้นฉบับ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 300L))
    rig.pages.putBlocks("n1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "n1", sort = 1024.0, text = "เดิม", updatedUtcMs = 300L))))
    val currentRev = rig.pages.revision("n1")!!
    assertTrue(currentRev >= 2L)

    val g = ExternalMemoryGateway(rig.store, rig.source, { rig.now }, pageEditor = rig.pageEditor)
    assertEquals(
      ExternalOutcome.NEEDS_CONSENT,
      g.call("c1", "edit_page", ExternalToolArgs(project = "all", itemId = "PAGE|n1|page", expectedRevision = 1L, title = "ชน")).outcome,
    )
    assertTrue(g.allowOnce("c1:all:edit_page"))

    val conflict = g.call(
      "c1",
      "edit_page",
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = currentRev - 1L,
        title = "แก้ทับไม่ได้",
        editOps = listOf(ExternalBlockEditOp.Update("b1", "ทับไม่ได้")),
      ),
    )
    assertEquals(ExternalOutcome.CONFLICT, conflict.outcome)
    val parsed = parseJsonObject(conflict.text)
    assertEquals(currentRev, parsed["currentRevision"])
    assertEquals(300L, parsed["updatedMs"])
    assertEquals("ต้นฉบับ", rig.pages.page("n1")!!.title)
    assertEquals("เดิม", rig.pages.blocks("n1").single().text)
    assertEquals(currentRev, rig.pages.revision("n1"))

    // allowOnce was NOT consumed by CONFLICT, so valid revision now succeeds
    val ok = g.call(
      "c1",
      "edit_page",
      ExternalToolArgs(project = "all", itemId = "PAGE|n1|page", expectedRevision = currentRev, title = "ผ่านแล้ว"),
    )
    assertEquals(ExternalOutcome.OK, ok.outcome)
  }

  @Test fun lockedNoteLockedTaskAndMissingPageReturnIdenticalNotFoundWithoutOracleLeak() {
    setupProject()
    rig.pages.putPage(PageRecord("n-lock", PageKind.NOTE, null, "โน้ตลับ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putPage(PageRecord("t-lock", PageKind.TASK, null, "งานลับ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putPage(PageRecord("s-lock-src", PageKind.SUMMARY, null, "สรุปลับ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks(
      "s-lock-src",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs1",
            pageId = "s-lock-src",
            sort = 1024.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุป",
            props = SummaryMeta("cat", SummaryWriter.EXTERNAL, SummaryStatus.FRESH, "สรุป", listOf(SummarySource("n-lock", "fp"))).encode(),
            updatedUtcMs = 100L,
          ),
        ),
      ),
    )

    val g = gatewayWithGrants()
    val targets = listOf("PAGE|n-lock|page", "PAGE|t-lock|page", "PAGE|s-lock-src|page", "PAGE|does-not-exist|page")
    val readOutcomes = targets.map { g.call("c1", "read_page_blocks", ExternalToolArgs(project = "all", itemId = it)) }
    val editOutcomes = targets.map {
      g.call("c1", "edit_page", ExternalToolArgs(project = "all", itemId = it, expectedRevision = 1L, title = "ห้ามแก้"))
    }

    for (out in readOutcomes + editOutcomes) {
      assertEquals(ExternalOutcome.NOT_FOUND, out.outcome)
      assertEquals("No such page in this project.", out.text)
    }
    assertEquals("โน้ตลับ", rig.pages.page("n-lock")!!.title)
    assertEquals("งานลับ", rig.pages.page("t-lock")!!.title)
  }

  @Test fun unlockedNonNoteMeetingKindsAndCoreDailyReturnBadRequest() {
    setupProject()
    rig.pages.putPage(PageRecord("n-open", PageKind.NOTE, null, "เปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putPage(PageRecord("t-open", PageKind.TASK, null, "งานเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putPage(PageRecord("j-open", PageKind.JOURNAL, null, "ไดอารี", aiExternal = true, day = "2026-09-23", createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putPage(PageRecord("s-open", PageKind.SUMMARY, null, "สรุปเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks(
      "s-open",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs2",
            pageId = "s-open",
            sort = 1024.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุป",
            props = SummaryMeta("cat", SummaryWriter.EXTERNAL, SummaryStatus.FRESH, "สรุป", listOf(SummarySource("n-open", "fp"))).encode(),
            updatedUtcMs = 100L,
          ),
        ),
      ),
    )

    val g = gatewayWithGrants()
    for (id in listOf("PAGE|t-open|page", "PAGE|j-open|page", "PAGE|s-open|page", "CORE|you|1", "DAILY|2026-09-23|1")) {
      assertEquals(ExternalOutcome.BAD_REQUEST, g.call("c1", "read_page_blocks", ExternalToolArgs(project = "all", itemId = id)).outcome, "read $id")
      assertEquals(
        ExternalOutcome.BAD_REQUEST,
        g.call("c1", "edit_page", ExternalToolArgs(project = "all", itemId = id, expectedRevision = 1L, title = "แก้")).outcome,
        "edit $id",
      )
    }
  }

  @Test fun protectedBlocksAreReadOnlyPreservedAndAllowAfterIdInsertBelowThem() {
    setupProject()
    rig.pages.putPage(PageRecord("p-prot", PageKind.NOTE, null, "หน้ามีบล็อกป้องกัน", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    val attProps = AttachmentMeta("att1", "doc.pdf", "application/pdf", 123L).encode()
    rig.pages.putBlocks(
      "p-prot",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b-text", "p-prot", sort = 1024.0, type = BlockType.TEXT, text = "แก้ได้", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b-img", "p-prot", sort = 2048.0, type = BlockType.IMAGE, text = "รูป", props = attProps, updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b-file", "p-prot", sort = 3072.0, type = BlockType.FILE, text = "ไฟล์", props = attProps, updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b-sum", "p-prot", sort = 4096.0, type = BlockType.HAKU_SUMMARY, text = "สรุป", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b-prop", "p-prot", sort = 5120.0, type = BlockType.HAKU_PROPOSAL, text = "เสนอ", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b-tog", "p-prot", sort = 6144.0, type = BlockType.TOGGLE, text = "พับเก็บ", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b-child", "p-prot", parentId = "b-tog", sort = 6656.0, type = BlockType.TEXT, text = "ลูกในพับ", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b-link", "p-prot", sort = 7168.0, type = BlockType.TODO, text = "งานผูก", taskId = "task-1", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b-todo", "p-prot", sort = 8192.0, type = BlockType.TODO, text = "งานอิสระ", taskId = null, updatedUtcMs = 100L)),
      ),
    )

    val g = gatewayWithGrants()
    val readOut = g.call("c1", "read_page_blocks", ExternalToolArgs(project = "all", itemId = "PAGE|p-prot|page"))
    assertEquals(ExternalOutcome.OK, readOut.outcome)
    val parsedRead = parseJsonObject(readOut.text)
    @Suppress("UNCHECKED_CAST")
    val blocks = (parsedRead["blocks"] as List<Map<String, Any?>>).associateBy { it["id"] as String }

    assertEquals(true, blocks["b-text"]!!["editable"])
    assertNull(blocks["b-text"]!!["readOnlyReason"])
    assertEquals(true, blocks["b-todo"]!!["editable"])
    assertNull(blocks["b-todo"]!!["readOnlyReason"])

    val expectedProtected = mapOf(
      "b-img" to "attachment",
      "b-file" to "attachment",
      "b-sum" to "haku_block",
      "b-prop" to "haku_block",
      "b-tog" to "toggle",
      "b-child" to "toggle",
      "b-link" to "linked_task",
    )
    for ((id, reason) in expectedProtected) {
      assertEquals(false, blocks[id]!!["editable"], "expected $id read-only")
      assertEquals(reason, blocks[id]!!["readOnlyReason"], "expected $id reason=$reason")
    }

    val rev = rig.pages.revision("p-prot")!!
    // Update/delete on any protected block -> BAD_REQUEST without mutating DB
    for (protId in expectedProtected.keys) {
      assertEquals(
        ExternalOutcome.BAD_REQUEST,
        g.call(
          "c1",
          "edit_page",
          ExternalToolArgs(project = "all", itemId = "PAGE|p-prot|page", expectedRevision = rev, editOps = listOf(ExternalBlockEditOp.Update(protId, "hack"))),
        ).outcome,
      )
      assertEquals(
        ExternalOutcome.BAD_REQUEST,
        g.call(
          "c1",
          "edit_page",
          ExternalToolArgs(project = "all", itemId = "PAGE|p-prot|page", expectedRevision = rev, editOps = listOf(ExternalBlockEditOp.Delete(protId))),
        ).outcome,
      )
    }
    // after_id targeting toggle child -> BAD_REQUEST
    assertEquals(
      ExternalOutcome.BAD_REQUEST,
      g.call(
        "c1",
        "edit_page",
        ExternalToolArgs(project = "all", itemId = "PAGE|p-prot|page", expectedRevision = rev, editOps = listOf(ExternalBlockEditOp.Insert("c1", afterId = "b-child", type = "TEXT", text = "bad"))),
      ).outcome,
    )
    assertEquals(rev, rig.pages.revision("p-prot"))

    // after_id targeting protected top-level blocks (including TOGGLE) inserts below them cleanly
    val ok = g.call(
      "c1",
      "edit_page",
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|p-prot|page",
        expectedRevision = rev,
        editOps = listOf(
          ExternalBlockEditOp.Update("b-text", "แก้แล้ว"),
          ExternalBlockEditOp.Insert("below_tog", afterId = "b-tog", type = "TEXT", text = "ใต้พับเก็บ"),
        ),
      ),
    )
    assertEquals(ExternalOutcome.OK, ok.outcome)
    val afterBlocks = rig.pages.blocks("p-prot")
    assertEquals(10, afterBlocks.size)
    // b-tog must still be followed immediately by b-child, and the new block appears right after b-child!
    val togIdx = afterBlocks.indexOfFirst { it.id == "b-tog" }
    assertEquals("b-child", afterBlocks[togIdx + 1].id)
    assertEquals("ใต้พับเก็บ", afterBlocks[togIdx + 2].text)
    assertEquals("รูป", afterBlocks.first { it.id == "b-img" }.text)
    assertEquals("งานผูก", afterBlocks.first { it.id == "b-link" }.text)
  }

  @Test fun limitsAndClientIdRulesAreEnforcedBeforeConsentWithoutCreatingConsentRequests() {
    setupProject()
    rig.pages.putPage(PageRecord("n1", PageKind.NOTE, null, "ทดสอบ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks("n1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "n1", sort = 1024.0, text = "เดิม", updatedUtcMs = 100L))))
    val rev = rig.pages.revision("n1")!!

    val g = ExternalMemoryGateway(rig.store, rig.source, { rig.now }, pageEditor = rig.pageEditor)

    val invalidPayloads = listOf(
      // Invalid item_id / expected_revision / empty edit
      ExternalToolArgs(project = "all", itemId = "n1", expectedRevision = rev, title = "x"),
      ExternalToolArgs(project = "all", itemId = "PAGE|n1|page", expectedRevision = 0L, title = "x"),
      ExternalToolArgs(project = "all", itemId = "PAGE|n1|page", expectedRevision = rev, title = null, editOps = emptyList()),
      // Title > 120 chars
      ExternalToolArgs(project = "all", itemId = "PAGE|n1|page", expectedRevision = rev, title = "ก".repeat(PageRules.MAX_TITLE_CHARS + 1)),
      // Block text > 5000 chars
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = rev,
        editOps = listOf(ExternalBlockEditOp.Update("b1", "ก".repeat(PageRules.MAX_BLOCK_TEXT_CHARS + 1))),
      ),
      // > 200 ops
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = rev,
        editOps = (1..201).map { ExternalBlockEditOp.Insert("tmp_$it", null, "TEXT", "x") },
      ),
      // > 40,000 total chars (9 inserts x 4500 = 40,500)
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = rev,
        editOps = (1..9).map { ExternalBlockEditOp.Insert("big_$it", null, "TEXT", "ก".repeat(4_500)) },
      ),
      // Invalid client id & duplicate client id & invalid type
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = rev,
        editOps = listOf(ExternalBlockEditOp.Insert("bad id!", null, "TEXT", "x")),
      ),
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = rev,
        editOps = listOf(
          ExternalBlockEditOp.Insert("dup", null, "TEXT", "x"),
          ExternalBlockEditOp.Insert("dup", null, "TEXT", "y"),
        ),
      ),
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = rev,
        editOps = listOf(ExternalBlockEditOp.Insert("t1", null, "TOGGLE", "x")),
      ),
    )

    for (args in invalidPayloads) {
      assertEquals(ExternalOutcome.BAD_REQUEST, g.call("c1", "edit_page", args).outcome, "expected BAD_REQUEST for $args")
    }
    assertTrue(rig.store.consentRequests().isEmpty(), "invalid args must create zero consent requests")

    // With grant: client id colliding with existing block id and page full (> 2000 blocks) fail BAD_REQUEST
    rig.store.putGrant(ExternalGrantRecord("c1", "all", rig.now + hour, once = false, ExternalGrantRecord.SCOPE_EDIT))
    assertEquals(
      ExternalOutcome.BAD_REQUEST,
      g.call(
        "c1",
        "edit_page",
        ExternalToolArgs(
          project = "all",
          itemId = "PAGE|n1|page",
          expectedRevision = rev,
          editOps = listOf(ExternalBlockEditOp.Insert("b1", null, "TEXT", "ชน id เดิม")),
        ),
      ).outcome,
    )

    // 40,000 total chars (8 x 4,990 + title 80 = 40,000) succeeds
    val exact40k = g.call(
      "c1",
      "edit_page",
      ExternalToolArgs(
        project = "all",
        itemId = "PAGE|n1|page",
        expectedRevision = rev,
        title = "ก".repeat(80),
        editOps = (1..8).map { ExternalBlockEditOp.Insert("ok_$it", null, "TEXT", "ข".repeat(4_990)) },
      ),
    )
    assertEquals(ExternalOutcome.OK, exact40k.outcome)
  }

  @Test fun readPageBlocksPaginatesWithBCursorWithoutTruncatingJsonAndRebalancesOnTightSortGap() {
    setupProject()
    rig.pages.putPage(PageRecord("p-big", PageKind.NOTE, null, "หน้าใหญ่", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks(
      "p-big",
      (1..12).map { i ->
        BlockWriteOp.Upsert(
          BlockRecord("b-$i", "p-big", sort = i * FractionalIndex.STEP, text = "เนื้อหาบล็อกที่ $i รายละเอียดทดสอบแบ่งหน้า", updatedUtcMs = 100L),
        )
      },
    )

    val g = gatewayWithGrants(maxCharsPerResult = 480)
    val seenIds = mutableListOf<String>()
    var cursor: String? = null
    var pagesRead = 0
    while (pagesRead++ < 20) {
      val out = g.call(
        "c1",
        "read_page_blocks",
        ExternalToolArgs(project = "all", itemId = "PAGE|p-big|page", cursor = cursor, limit = 50),
      )
      assertEquals(ExternalOutcome.OK, out.outcome)
      assertTrue(out.text.length <= 480, "exceeded budget: ${out.text.length}")
      assertFalse(out.text.contains("…(truncated)"))
      val parsed = parseJsonObject(out.text)
      @Suppress("UNCHECKED_CAST")
      val blocks = parsed["blocks"] as List<Map<String, Any?>>
      blocks.forEach { seenIds += it["id"] as String }
      val next = parsed["nextCursor"] as String?
      assertEquals(next != null, parsed["hasMore"])
      if (next == null) break
      assertTrue(next.startsWith("b:"))
      cursor = next
    }
    assertTrue(pagesRead >= 3)
    assertEquals((1..12).map { "b-$it" }, seenIds)

    // Rebalance test when IEEE-754 midpoint collapses between two existing blocks
    rig.pages.putPage(PageRecord("p-gap", PageKind.NOTE, null, "ช่องว่างแคบ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks(
      "p-gap",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("g1", "p-gap", sort = 1.0, text = "หนึ่ง", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("g2", "p-gap", sort = 1.0 + 1e-15, text = "สอง", updatedUtcMs = 100L)),
      ),
    )
    // Repeated inserts between g1 and g2 exhaust midpoint precision and trigger rebalance
    var rev = rig.pages.revision("p-gap")!!
    repeat(6) { idx ->
      val res = g.call(
        "c1",
        "edit_page",
        ExternalToolArgs(
          project = "all",
          itemId = "PAGE|p-gap|page",
          expectedRevision = rev,
          editOps = listOf(ExternalBlockEditOp.Insert("ins_$idx", afterId = "g1", type = "TEXT", text = "แทรก $idx")),
        ),
      )
      assertEquals(ExternalOutcome.OK, res.outcome)
      rev = parseJsonObject(res.text)["revision"] as Long
    }
    val finalBlocks = rig.pages.blocks("p-gap")
    assertEquals(8, finalBlocks.size)
    for (i in 1 until finalBlocks.size) {
      assertTrue(finalBlocks[i].sort > finalBlocks[i - 1].sort, "sorts must stay strictly increasing")
    }
  }

  private fun parseJsonObject(raw: String): Map<String, Any?> {
    var i = 0
    fun ws() { while (i < raw.length && raw[i].isWhitespace()) i++ }
    lateinit var parseValue: () -> Any?
    fun parseString(): String {
      assertEquals('"', raw[i++])
      val sb = StringBuilder()
      while (raw[i] != '"') {
        val c = raw[i++]
        if (c != '\\') {
          sb.append(c)
        } else {
          when (val e = raw[i++]) {
            '"', '\\', '/' -> sb.append(e)
            'b' -> sb.append('\b')
            'f' -> sb.append('\u000C')
            'n' -> sb.append('\n')
            'r' -> sb.append('\r')
            't' -> sb.append('\t')
            'u' -> {
              sb.append(raw.substring(i, i + 4).toInt(16).toChar())
              i += 4
            }
            else -> error("bad escape $e")
          }
        }
      }
      i++
      return sb.toString()
    }
    fun parseObject(): Map<String, Any?> {
      val map = linkedMapOf<String, Any?>()
      i++
      ws()
      if (raw[i] == '}') { i++; return map }
      while (true) {
        ws()
        val k = parseString()
        ws()
        assertEquals(':', raw[i++])
        map[k] = parseValue()
        ws()
        val sep = raw[i++]
        if (sep == '}') return map
        assertEquals(',', sep)
      }
    }
    fun parseArray(): List<Any?> {
      val list = mutableListOf<Any?>()
      i++
      ws()
      if (raw[i] == ']') { i++; return list }
      while (true) {
        list += parseValue()
        ws()
        val sep = raw[i++]
        if (sep == ']') return list
        assertEquals(',', sep)
      }
    }
    parseValue = {
      ws()
      when {
        raw[i] == '{' -> parseObject()
        raw[i] == '[' -> parseArray()
        raw[i] == '"' -> parseString()
        raw.startsWith("true", i) -> { i += 4; true }
        raw.startsWith("false", i) -> { i += 5; false }
        raw.startsWith("null", i) -> { i += 4; null }
        else -> {
          val start = i
          if (raw[i] == '-') i++
          while (i < raw.length && (raw[i] in '0'..'9' || raw[i] == '.' || raw[i] == 'e' || raw[i] == 'E' || raw[i] == '+' || (raw[i] == '-' && i > start && (raw[i - 1] == 'e' || raw[i - 1] == 'E')))) {
            i++
          }
          val token = raw.substring(start, i)
          if ('.' in token || 'e' in token || 'E' in token) token.toDouble() else token.toLong()
        }
      }
    }
    val root = parseValue()
    ws()
    assertEquals(raw.length, i, "trailing content in JSON")
    @Suppress("UNCHECKED_CAST")
    return root as Map<String, Any?>
  }
}
