package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.page.editor.BlockOp
import com.bbpillow.haku.page.editor.PageEditorState
import com.bbpillow.haku.task.TaskStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class HakuBlocksTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val tasks = TaskStore(db)
  private val pages = PageStore(db)
  private val tz = 7 * 60
  private val now = 1_790_121_600_000L
  private var ids = 0
  private val bridge = TaskPageBridge(tasks, pages, tz, { now }, { "id-${++ids}" })

  @AfterTest fun close() = db.close()

  private fun proposal(text: String): BlockRecord {
    val draft = assertNotNull(bridge.parseDraft(text))
    val plain = BlockRecord("b1", "p1", sort = 1024.0, text = text, updatedUtcMs = now)
    return HakuBlocks.proposalBlock(plain, draft, now)
  }

  @Test fun draftSurvivesPropsRoundTripWithQuotesAndNewlines() {
    val draft = ProposalDraft("โทร \"พี่เอ\" \\ ด่วน\nบรรทัดสอง", "น้องซี", 1_790_200_000_000L, true)
    assertEquals(draft, HakuBlocks.decodeDraft(HakuBlocks.encodeDraft(draft)))
    assertEquals(ProposalDraft("ซื้อของ", null, null, false), HakuBlocks.decodeDraft(HakuBlocks.encodeDraft(ProposalDraft("ซื้อของ", null, null, false))))
    assertNull(HakuBlocks.decodeDraft("{}"))
  }

  @Test fun acceptCreatesExactlyOneTaskEvenWhenTappedTwice() {
    val block = proposal("ส่งใบเสนอราคา @น้องซี พรุ่งนี้")
    assertEquals(BlockType.HAKU_PROPOSAL, block.type)
    val first = assertNotNull(bridge.acceptProposal(block))
    val second = assertNotNull(bridge.acceptProposal(block)) // stale block, as a double tap or re-entry sends it
    assertEquals(first.task.id, second.task.id)
    assertEquals(1, tasks.all().size)
    val task = tasks.all().single()
    assertEquals("น้องซี", task.assigneeName)
    assertNotNull(task.dueUtcMs)
    assertEquals(BlockType.TODO, first.block.type)
    assertEquals(task.id, first.block.taskId)
    assertEquals("{}", first.block.props)
    // the accepted block is a normal linked TODO: accepting it again still gives the same single task
    assertEquals(1, listOf(bridge.acceptProposal(first.block)).size)
    assertEquals(1, tasks.all().size)
  }

  @Test fun proposingAgainOnALinkedBlockMakesANewTaskNotTheOldOne() {
    val first = assertNotNull(bridge.acceptProposal(proposal("โทรหาร้าน @บี"))).block
    val again = HakuBlocks.proposalBlock(first.copy(text = "ส่งของ @ซี"), assertNotNull(bridge.parseDraft("ส่งของ @ซี")), now)
    assertNull(again.taskId) // the card must not show or reuse the old task
    val second = assertNotNull(bridge.acceptProposal(again))
    assertEquals("ส่งของ", second.task.title)
    assertEquals(2, tasks.all().size)
  }

  @Test fun rejectRemovesTheBlockAndCreatesNoTask() {
    val block = proposal("ปิดบัญชี")
    val state = PageEditorState(pageId = "p1", title = "t", blocks = listOf(block))
    val after = state.apply(BlockOp.Delete(block.id), now)
    assertTrue(after.blocks.none { it.id == block.id })
    assertEquals(0, tasks.all().size)
  }

  @Test fun askContextCarriesLinkedTaskFactsTheBlockDoesNotStore() {
    pages.putPage(PageRecord("p1", title = "งานร้าน", createdUtcMs = now, updatedUtcMs = now))
    val accepted = assertNotNull(bridge.acceptProposal(proposal("โทรหาผู้ค้า @บี พรุ่งนี้")))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(accepted.block)))
    bridge.setDone(accepted.task.id, true)
    val bare = assertNotNull(HakuBlocks.askContext(pages, "p1")).text
    assertTrue("@บี" !in bare) // the block keeps only taskId
    val text = assertNotNull(HakuBlocks.askContext(pages, "p1", tasks = tasks, tzOffsetMinutes = tz)).text
    assertTrue("- [x] โทรหาผู้ค้า" in text && "ผู้รับ: บี" in text && "สถานะ: เสร็จ" in text, text)
  }

  @Test fun askContextHasThePageTextAndIsCutToTheBudget() {
    pages.putPage(PageRecord("p1", title = "แผนร้าน", aiExternal = false, createdUtcMs = now, updatedUtcMs = now))
    val long = "สั่งของเข้าร้านสาขาใหม่ ".repeat(150)
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = long, updatedUtcMs = now))))
    val small = assertNotNull(HakuBlocks.askContext(pages, "p1", budgetTokens = 60))
    assertTrue("แผนร้าน" in small.text && "สั่งของเข้าร้าน" in small.text)
    assertTrue(TokenEstimator.estimate(small.text.removeSuffix("…")) <= 60)
    assertTrue(small.text.length < long.length)
    val full = assertNotNull(HakuBlocks.askContext(pages, "p1", budgetTokens = 100_000))
    assertTrue(full.text.contains(long.trim()))
    assertTrue("คำถาม: ทำอะไรต่อ" in HakuBlocks.askPrompt(small, "ทำอะไรต่อ"))
  }

  @Test fun lockedPageContextIsNeverOfferedToAnExternalProvider() {
    pages.putPage(PageRecord("locked", title = "ลับ", aiExternal = false, createdUtcMs = now, updatedUtcMs = now))
    pages.putBlocks("locked", listOf(BlockWriteOp.Upsert(BlockRecord("l1", "locked", sort = 1024.0, text = "เลขบัญชีส่วนตัว", updatedUtcMs = now))))
    pages.putPage(PageRecord("open", title = "เปิด", aiExternal = true, createdUtcMs = now, updatedUtcMs = now))
    pages.putBlocks("open", listOf(BlockWriteOp.Upsert(BlockRecord("o1", "open", sort = 1024.0, text = "สรุปทั่วไป", updatedUtcMs = now))))

    assertNull(HakuBlocks.askContext(pages, "locked", toExternal = true))
    assertTrue("เลขบัญชีส่วนตัว" in assertNotNull(HakuBlocks.askContext(pages, "locked")).text) // on-device is fine
    assertTrue("สรุปทั่วไป" in assertNotNull(HakuBlocks.askContext(pages, "open", toExternal = true)).text)
    assertNull(HakuBlocks.askContext(pages, "missing"))
  }

  @Test fun journalOpensOncePerDayAndNeverWritesTheDiary() {
    val fs = FakeFileSystem()
    val memory = MemoryStore(fs, "/mem".toPath())
    val a = HakuBlocks.openJournal(pages, "2026-12-05", now) { "j-${++ids}" }
    val again = HakuBlocks.openJournal(pages, "2026-12-05", now + 1_000L) { "j-${++ids}" }
    val other = HakuBlocks.openJournal(pages, "2026-12-06", now) { "j-${++ids}" }
    assertEquals(a.id, again.id)
    assertTrue(a.id != other.id)
    assertEquals(PageKind.JOURNAL, a.kind)
    assertEquals("2026-12-05", a.day)
    assertEquals(2, pages.pages().count { it.kind == PageKind.JOURNAL })
    assertTrue(memory.listDays().isEmpty())
    assertTrue(fs.listOrNull("/mem".toPath()).orEmpty().isEmpty())
  }
}
