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
import com.bbpillow.haku.page.chunk.ChunkSearchInput
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalNoteAcceptorTest {
  private val rig = ExternalRig()

  @AfterTest fun close() = rig.close()

  private fun setupProject(access: ExternalAccess = ExternalAccess.READ_PROPOSE) {
    rig.store.putProject(
      ExternalProjectRecord("all", "ทั้งหมด", setOf(ExternalProjectRecord.ALL_UNLOCKED), access, 1L),
    )
    rig.store.putConnection(ExternalConnectionRecord("c1", "Claude", setOf("all"), 1L))
  }

  private fun acceptor(repo: ExternalMemoryRepository = rig.store): ExternalNoteAcceptor =
    ExternalNoteAcceptor(
      externalRepo = repo,
      pages = rig.pages,
      pageIndexer = rig.pageIndexer,
      clock = { rig.now },
    )

  @Test fun acceptTurnsMarkdownCheckboxesIntoTodoBlocks() {
    setupProject()
    val note = ExternalNoteRecord(
      id = "note-todo",
      connectionId = "c1",
      projectId = "all",
      text = "งานจากคอม\n- [ ] โทรหาร้านกาแฟ\n* [x] ส่งใบเสนอราคา\n- [X] นัดทีม\n- ไม่ใช่งาน",
      atEpochMs = 3_000L,
    )
    rig.store.addNote(note)
    val out = acceptor().accept(note.id) as ExternalProposalAcceptOutput.CreatedPage
    val blocks = rig.pages.blocks(out.pageId)
    assertEquals(listOf(BlockType.TEXT, BlockType.TODO, BlockType.TODO, BlockType.TODO, BlockType.TEXT), blocks.map { it.type })
    assertEquals(listOf("โทรหาร้านกาแฟ", "ส่งใบเสนอราคา", "นัดทีม"), blocks.subList(1, 4).map { it.text })
    assertEquals(listOf(false, true, true), blocks.subList(1, 4).map { it.checked })
    assertEquals("• ไม่ใช่งาน", blocks[4].text)
  }

  @Test fun acceptTargetedAppendsBlocksLeavesExistingUntouchedReindexesAndDeletesPendingRow() {
    setupProject()
    rig.pages.putCategory(CategoryRecord("cat-m", name = "ประชุม", sort = 1.0, createdUtcMs = 1_000L))
    val meeting = PageRecord(
      id = "m1",
      kind = PageKind.MEETING,
      categoryId = "cat-m",
      title = "ประชุมวางแผนกาแฟ",
      aiExternal = true,
      createdUtcMs = 1_000L,
      updatedUtcMs = 2_000L,
    )
    rig.pages.putPage(meeting)
    val existingB1 = BlockRecord("b-1", "m1", sort = 1024.0, type = BlockType.H2, text = "สรุปเดิม", updatedUtcMs = 2_000L)
    val existingB2 = BlockRecord("b-2", "m1", sort = 2048.0, type = BlockType.TEXT, text = "คั่วเมล็ดรอบแรก", updatedUtcMs = 2_000L)
    rig.pages.putBlocks("m1", listOf(BlockWriteOp.Upsert(existingB1), BlockWriteOp.Upsert(existingB2)))

    val note = ExternalNoteRecord(
      id = "note-1",
      connectionId = "c1",
      projectId = "all",
      text = "ภาพรวมการตัดสินใจเรื่องกาแฟ\n- สั่งเมล็ดคั่วกลาง 5 กก.\n* ส่งร้านสาขาหลัก",
      atEpochMs = 3_000L,
      targetPageId = "m1",
    )
    rig.store.addNote(note)
    rig.now = 5_000L

    val acc = acceptor()
    val pendingBefore = acc.listPending()
    assertEquals(1, pendingBefore.size)
    assertTrue(pendingBefore.single().targetAvailable)
    assertEquals("ประชุมวางแผนกาแฟ", pendingBefore.single().targetPageTitle)

    val rawOut = acc.accept("note-1")
    assertTrue(rawOut is ExternalProposalAcceptOutput.AppendedToPage)
    val out = rawOut as ExternalProposalAcceptOutput.AppendedToPage
    assertEquals("m1", out.pageId)
    assertEquals("ประชุมวางแผนกาแฟ", out.pageTitle)
    assertEquals(4, out.addedBlocks) // default H2 + 3 body lines

    val blocksAfter = rig.pages.blocks("m1")
    assertEquals(6, blocksAfter.size)
    assertEquals(existingB1, blocksAfter[0])
    assertEquals(existingB2, blocksAfter[1])
    assertEquals(BlockType.H2, blocksAfter[2].type)
    assertEquals(ExternalNoteAcceptor.DEFAULT_SECTION_HEADING, blocksAfter[2].text)
    assertEquals(BlockType.TEXT, blocksAfter[3].type)
    assertEquals("ภาพรวมการตัดสินใจเรื่องกาแฟ", blocksAfter[3].text)
    assertEquals("• สั่งเมล็ดคั่วกลาง 5 กก.", blocksAfter[4].text)
    assertEquals("• ส่งร้านสาขาหลัก", blocksAfter[5].text)
    for (i in 2 until blocksAfter.size) {
      assertNull(blocksAfter[i].parentId)
      assertTrue(blocksAfter[i].sort > blocksAfter[i - 1].sort, "sort keys must strictly increase")
    }
    assertEquals(5_000L, rig.pages.page("m1")!!.updatedUtcMs)
    assertNull(rig.store.note("note-1"))
    assertTrue(rig.store.notes().isEmpty())

    // Reindexed in FTS/chunks so the new content is searchable.
    val hits = rig.index.search(SearchQueryInput("คั่ว", limit = 10))
    assertTrue(hits.isNotEmpty())
    assertTrue(rig.chunks.searchFts(ChunkSearchInput("คั่ว", setOf("m1"), limit = 10)).isNotEmpty())

    // Double-tap on already accepted note returns NotFound without duplicating blocks.
    assertEquals(ExternalProposalAcceptOutput.NotFound, acc.accept("note-1"))
    assertEquals(6, rig.pages.blocks("m1").size)
  }

  @Test fun targetedSectionAlwaysStartsWithAiHeadingAndPreservesUserEditsOnCrashRetry() {
    setupProject()
    val meeting = PageRecord(
      id = "m-hd",
      kind = PageKind.MEETING,
      title = "ประชุมสินค้า",
      aiExternal = true,
      createdUtcMs = 1_000L,
      updatedUtcMs = 2_000L,
    )
    rig.pages.putPage(meeting)
    val orig = BlockRecord("orig-1", "m-hd", sort = 1024.0, text = "บันทึกเดิม", updatedUtcMs = 2_000L)
    rig.pages.putBlocks("m-hd", listOf(BlockWriteOp.Upsert(orig)))

    val note = ExternalNoteRecord(
      id = "note-crash",
      connectionId = "c1",
      projectId = "all",
      text = "# หัวข้อหลัก\n## มติที่ประชุม\n- อนุมัติงบกาแฟ",
      atEpochMs = 3_000L,
      targetPageId = "m-hd",
    )
    rig.store.addNote(note)
    rig.now = 4_000L

    // Simulate crash during deleteNote after blocks were committed.
    val flakyRepo = ThrowOnceDeleteNoteRepo(rig.store)
    val acc = acceptor(flakyRepo)
    var threw = false
    try {
      acc.accept("note-crash")
    } catch (_: IllegalStateException) {
      threw = true
    }
    assertTrue(threw, "simulated crash must throw on first deleteNote")
    assertNotNull(rig.store.note("note-crash"), "note must remain pending after crash")

    val afterCrash = rig.pages.blocks("m-hd")
    assertEquals(5, afterCrash.size) // orig + default H2 + # -> H2 + ## -> H2 + bullet
    assertEquals(BlockType.H2, afterCrash[1].type)
    assertEquals(ExternalNoteAcceptor.DEFAULT_SECTION_HEADING, afterCrash[1].text)
    assertEquals(BlockType.H2, afterCrash[2].type)
    assertEquals("หัวข้อหลัก", afterCrash[2].text)
    assertEquals(BlockType.H2, afterCrash[3].type)
    assertEquals("มติที่ประชุม", afterCrash[3].text)
    assertEquals("• อนุมัติงบกาแฟ", afterCrash[4].text)

    // User edits one of the appended blocks before retrying accept().
    val editedBlock = afterCrash[4].copy(text = "• อนุมัติงบกาแฟ 12,000 บาท (แก้แล้ว)", updatedUtcMs = 5_000L)
    rig.pages.putBlocks("m-hd", listOf(BlockWriteOp.Upsert(editedBlock)))

    rig.now = 6_000L
    val retryOut = acc.accept("note-crash")
    assertTrue(retryOut is ExternalProposalAcceptOutput.AppendedToPage)
    val afterRetry = rig.pages.blocks("m-hd")
    assertEquals(5, afterRetry.size, "retry must not duplicate blocks")
    assertEquals(afterCrash.map { it.id }, afterRetry.map { it.id })
    assertEquals("• อนุมัติงบกาแฟ 12,000 บาท (แก้แล้ว)", afterRetry[4].text, "user edit must not be overwritten")
    assertEquals(6_000L, rig.pages.page("m-hd")!!.updatedUtcMs)
    assertNull(rig.store.note("note-crash"))
    assertTrue(rig.index.search(SearchQueryInput("12,000", limit = 10)).isNotEmpty())
  }

  @Test fun standaloneCrashRetryReusesSinglePageAndPreservesUserEdits() {
    setupProject()
    val note = ExternalNoteRecord(
      id = "note-standalone-crash",
      connectionId = "c1",
      projectId = "all",
      text = "สรุปไอเดีย\n- ทดลองคั่วอ่อน",
      atEpochMs = 3_000L,
      targetPageId = null,
    )
    rig.store.addNote(note)
    rig.now = 4_000L

    val flakyRepo = ThrowOnceDeleteNoteRepo(rig.store)
    val acc = acceptor(flakyRepo)
    var threw = false
    try {
      acc.accept(note.id)
    } catch (_: IllegalStateException) {
      threw = true
    }
    assertTrue(threw)
    assertNotNull(rig.store.note(note.id))

    val expectedPageId = "ext-page-${note.id}"
    val createdAfterCrash = rig.pages.page(expectedPageId)!!
    val blocksAfterCrash = rig.pages.blocks(expectedPageId)
    assertEquals(2, blocksAfterCrash.size)

    // User edits the created page's title and a block before retrying.
    rig.pages.putPage(createdAfterCrash.copy(title = "ชื่อที่ผู้ใช้แก้เอง", updatedUtcMs = 5_000L))
    rig.pages.putBlocks(
      expectedPageId,
      listOf(BlockWriteOp.Upsert(blocksAfterCrash[1].copy(text = "• ทดลองคั่วอ่อน 500g (แก้แล้ว)", updatedUtcMs = 5_000L))),
    )

    // ... and deletes the other one: the retry must not bring it back.
    rig.pages.putBlocks(expectedPageId, listOf(BlockWriteOp.Delete(blocksAfterCrash[0].id)))

    rig.now = 6_000L
    val retryRaw = acc.accept(note.id)
    assertTrue(retryRaw is ExternalProposalAcceptOutput.CreatedPage)
    val retryOut = retryRaw as ExternalProposalAcceptOutput.CreatedPage
    assertEquals(expectedPageId, retryOut.pageId)
    assertEquals(1, rig.pages.pages(null).size, "retry must not create a second page")
    assertEquals("ชื่อที่ผู้ใช้แก้เอง", rig.pages.page(expectedPageId)!!.title)
    val blocksAfterRetry = rig.pages.blocks(expectedPageId)
    assertEquals(1, blocksAfterRetry.size, "retry must not duplicate or resurrect blocks")
    assertEquals("• ทดลองคั่วอ่อน 500g (แก้แล้ว)", blocksAfterRetry[0].text)
    assertNull(rig.store.note(note.id))
    assertTrue(rig.index.search(SearchQueryInput("500g", limit = 10)).isNotEmpty())
  }

  @Test fun standalonePartialCrashWritesMissingBlocksWhenPageExistsWithoutBlocks() {
    setupProject()
    val note = ExternalNoteRecord(
      id = "note-partial",
      connectionId = "c1",
      projectId = "all",
      text = "บรรทัดแรก\nบรรทัดสอง",
      atEpochMs = 3_000L,
      targetPageId = null,
    )
    rig.store.addNote(note)
    val expectedPageId = "ext-page-${note.id}"
    rig.pages.putPage(
      PageRecord(
        id = expectedPageId,
        kind = PageKind.NOTE,
        title = "บรรทัดแรก",
        aiExternal = false,
        createdUtcMs = 3_500L,
        updatedUtcMs = 3_500L,
      ),
    )

    rig.now = 4_000L
    val acc = acceptor()
    val rawOut = acc.accept(note.id)
    assertTrue(rawOut is ExternalProposalAcceptOutput.CreatedPage)
    assertEquals(expectedPageId, (rawOut as ExternalProposalAcceptOutput.CreatedPage).pageId)
    val blocks = rig.pages.blocks(expectedPageId)
    assertEquals(2, blocks.size)
    assertEquals("บรรทัดแรก", blocks[0].text)
    assertEquals("บรรทัดสอง", blocks[1].text)
    assertNull(rig.store.note(note.id))
  }

  @Test fun summaryTargetIsRefusedAtAcceptTimeToo() {
    setupProject()
    rig.pages.putPage(PageRecord("s1", PageKind.SUMMARY, "สรุปหมวด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 1L))
    rig.store.addNote(ExternalNoteRecord("note-s", "c1", "all", "ข้อความเสนอ", 3_000L, targetPageId = "s1"))
    assertEquals(ExternalProposalAcceptOutput.TargetUnavailable, acceptor().accept("note-s"))
    assertTrue(rig.pages.blocks("s1").isEmpty())
    assertNotNull(rig.store.note("note-s"))
  }

  @Test fun lockingTargetPageBetweenProposeAndAcceptReturnsTargetUnavailableFailClosed() {
    setupProject()
    val meeting = PageRecord(
      id = "m-lock",
      kind = PageKind.MEETING,
      title = "ประชุมสำคัญ",
      aiExternal = true,
      createdUtcMs = 1_000L,
      updatedUtcMs = 2_000L,
    )
    rig.pages.putPage(meeting)
    rig.pages.putBlocks("m-lock", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "m-lock", sort = 1024.0, text = "เดิม", updatedUtcMs = 2_000L))))
    rig.store.addNote(ExternalNoteRecord("note-lock", "c1", "all", "ข้อความเสนอ", 3_000L, targetPageId = "m-lock"))

    // Lock page after proposal was saved.
    rig.pages.putPage(meeting.copy(aiExternal = false, updatedUtcMs = 3_500L))
    rig.now = 4_000L

    val acc = acceptor()
    val view = acc.listPending().single()
    assertFalse(view.targetAvailable)

    assertEquals(ExternalProposalAcceptOutput.TargetUnavailable, acc.accept("note-lock"))
    assertEquals(1, rig.pages.blocks("m-lock").size)
    assertEquals(1, rig.pages.pages(null).size, "must never create a stray standalone page")
    assertNotNull(rig.store.note("note-lock"))
  }

  @Test fun deletingTargetPageBetweenProposeAndAcceptReturnsTargetUnavailableFailClosed() {
    setupProject()
    val meeting = PageRecord(
      id = "m-del",
      kind = PageKind.MEETING,
      title = "ประชุมชั่วคราว",
      aiExternal = true,
      createdUtcMs = 1_000L,
      updatedUtcMs = 2_000L,
    )
    rig.pages.putPage(meeting)
    rig.store.addNote(ExternalNoteRecord("note-del", "c1", "all", "ข้อความเสนอ", 3_000L, targetPageId = "m-del"))

    rig.pages.deletePage("m-del")
    rig.now = 4_000L

    val acc = acceptor()
    val view = acc.listPending().single()
    assertFalse(view.targetAvailable)
    assertNull(view.targetPageTitle)

    assertEquals(ExternalProposalAcceptOutput.TargetUnavailable, acc.accept("note-del"))
    assertTrue(rig.pages.pages(null).isEmpty(), "must not recreate deleted page or stray note")
    assertNotNull(rig.store.note("note-del"))
  }

  @Test fun acceptStandaloneCreatesLockedNotePageIndexesAndDeletesPendingRow() {
    setupProject()
    rig.store.addNote(
      ExternalNoteRecord(
        id = "note-free",
        connectionId = "c1",
        projectId = "all",
        text = "สรุปไอเดียร้านกาแฟ\n- เปิดสาขาใหม่\n- เมนูกาแฟเย็น",
        atEpochMs = 3_000L,
        targetPageId = null,
      ),
    )
    rig.now = 5_000L

    val acc = acceptor()
    val view = acc.listPending().single()
    assertTrue(view.targetAvailable)
    assertNull(view.targetPageTitle)

    val rawOut = acc.accept("note-free")
    assertTrue(rawOut is ExternalProposalAcceptOutput.CreatedPage)
    val out = rawOut as ExternalProposalAcceptOutput.CreatedPage
    assertEquals("ext-page-note-free", out.pageId)
    val created = rig.pages.page(out.pageId)!!
    assertEquals(PageKind.NOTE, created.kind)
    assertFalse(created.aiExternal, "new standalone pages must start locked (aiExternal=false)")
    assertEquals("สรุปไอเดียร้านกาแฟ", created.title)
    assertEquals(3, rig.pages.blocks(created.id).size)
    assertNull(rig.store.note("note-free"))
    assertTrue(rig.index.search(SearchQueryInput("กาแฟ", limit = 10)).isNotEmpty())
  }

  @Test fun rejectDeletesPendingRowWithoutTouchingAnyPage() {
    setupProject()
    val meeting = PageRecord(
      id = "m-rej",
      kind = PageKind.MEETING,
      title = "ประชุม",
      aiExternal = true,
      createdUtcMs = 1_000L,
      updatedUtcMs = 2_000L,
    )
    rig.pages.putPage(meeting)
    rig.pages.putBlocks("m-rej", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "m-rej", sort = 1024.0, text = "เดิม", updatedUtcMs = 2_000L))))
    rig.store.addNote(ExternalNoteRecord("note-rej", "c1", "all", "ข้อความไม่ต้องการ", 3_000L, targetPageId = "m-rej"))

    val acc = acceptor()
    assertTrue(acc.reject("note-rej"))
    assertFalse(acc.reject("note-rej"))
    assertNull(rig.store.note("note-rej"))
    assertEquals(1, rig.pages.blocks("m-rej").size)
    assertEquals(2_000L, rig.pages.page("m-rej")!!.updatedUtcMs)
  }

  @Test fun acceptReturnsPageFullWhenPageWouldExceedMaxBlocksWithoutModifyingBlocks() {
    setupProject()
    val meeting = PageRecord(
      id = "m-full",
      kind = PageKind.MEETING,
      title = "หน้าเต็ม",
      aiExternal = true,
      createdUtcMs = 1_000L,
      updatedUtcMs = 2_000L,
    )
    rig.pages.putPage(meeting)
    val sorts = FractionalIndex.rebalance(PageRules.MAX_BLOCKS_PER_PAGE)
    val fullBlocks = sorts.mapIndexed { i, s ->
      BlockWriteOp.Upsert(BlockRecord("bf-$i", "m-full", sort = s, text = "b$i", updatedUtcMs = 2_000L))
    }
    rig.pages.putBlocks("m-full", fullBlocks)
    rig.store.addNote(ExternalNoteRecord("note-full", "c1", "all", "ข้อความเพิ่มเติม", 3_000L, targetPageId = "m-full"))
    rig.now = 4_000L

    val acc = acceptor()
    assertEquals(ExternalProposalAcceptOutput.PageFull, acc.accept("note-full"))
    assertEquals(PageRules.MAX_BLOCKS_PER_PAGE, rig.pages.blocks("m-full").size)
    assertEquals(2_000L, rig.pages.page("m-full")!!.updatedUtcMs)
    assertNotNull(rig.store.note("note-full"))
  }

  private class ThrowOnceDeleteNoteRepo(
    private val delegate: ExternalMemoryRepository,
  ) : ExternalMemoryRepository by delegate {
    private var threwOnce = false

    override fun deleteNote(id: String) {
      if (!threwOnce) {
        threwOnce = true
        throw IllegalStateException("simulated crash before deleteNote")
      }
      delegate.deleteNote(id)
    }
  }
}
