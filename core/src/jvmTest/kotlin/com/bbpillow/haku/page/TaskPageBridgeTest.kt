package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.action.NotesSearchActionHandler
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.memory.index.VectorStore
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.task.TaskStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class TaskPageBridgeTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val tasks = TaskStore(db)
  private val pages = PageStore(db)
  private val tz = 7 * 60
  private val now = 1_790_121_600_000L // fixed clock
  private var ids = 0
  private val bridge = TaskPageBridge(tasks, pages, tz, { now }, { "id-${++ids}" })

  @AfterTest fun close() = db.close()

  private fun todoPage(text: String, checked: Boolean = false): BlockRecord {
    pages.putPage(PageRecord("p1", title = "งาน", createdUtcMs = now, updatedUtcMs = now))
    val block = BlockRecord("b1", "p1", sort = 1024.0, type = BlockType.TODO, text = text, checked = checked, updatedUtcMs = now)
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(block)))
    return block
  }

  @Test fun linkTodoParsesAssigneeAndDueAndStoresTaskIdOnly() {
    val linked = assertNotNull(bridge.linkTodo(todoPage("ส่งใบเสนอราคา @น้องซี พรุ่งนี้")))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(linked.block)))

    val task = assertNotNull(tasks.find(linked.task.id))
    assertEquals("น้องซี", task.assigneeName)
    assertEquals("ส่งใบเสนอราคา", task.title)
    assertTrue(TaskRules.dayOf(task.dueUtcMs!!, tz) > TaskRules.dayOf(now, tz)) // a later day
    val stored = pages.blocks("p1").single()
    assertEquals(task.id, stored.taskId)
    assertFalse(stored.checked)
    assertEquals("ส่งใบเสนอราคา", stored.text)
    assertEquals("{}", stored.props)
  }

  @Test fun typingANameAndDateIntoALinkedTodoSetsThemOnTheTask() {
    val task = assertNotNull(bridge.linkTodo(todoPage("ส่งใบเสนอราคา"))).task
    assertNull(task.assigneeName)
    val edited = assertNotNull(bridge.applyText(task.id, "ส่งใบเสนอราคา @บี พรุ่งนี้"))
    assertEquals("ส่งใบเสนอราคา", edited.title)
    assertEquals("บี", edited.assigneeName)
    assertNotNull(edited.dueUtcMs)
    assertNull(bridge.applyText(task.id, "ส่งใบเสนอราคา @บี พรุ่งนี้")) // nothing new: no write
    val renamed = assertNotNull(bridge.applyText(task.id, "ส่งใบเสนอราคาใหม่"))
    assertEquals("บี", renamed.assigneeName) // dropping the name from the text keeps it on the task
    assertEquals(edited.dueUtcMs, renamed.dueUtcMs)
  }

  @Test fun linkTodoIsIdempotent() {
    val first = assertNotNull(bridge.linkTodo(todoPage("โทรหาลูกค้า")))
    val again = assertNotNull(bridge.linkTodo(first.block))
    assertEquals(first.task.id, again.task.id)
    assertEquals(1, tasks.all().size)
    assertNull(first.task.dueUtcMs)
  }

  @Test fun tickingSetsAndClearsDoneUtcMs() {
    val task = assertNotNull(bridge.linkTodo(todoPage("ซื้อของ"))).task
    val done = assertNotNull(bridge.setDone(task.id, true))
    assertEquals(now, done.doneUtcMs)
    assertEquals(TaskStatus.DONE, tasks.find(task.id)!!.status)
    val undone = assertNotNull(bridge.setDone(task.id, false))
    assertNull(undone.doneUtcMs)
    assertEquals(TaskStatus.NOT_STARTED, tasks.find(task.id)!!.status)
  }

  @Test fun deletingBlockOrPageKeepsTheTask() {
    val linked = assertNotNull(bridge.linkTodo(todoPage("เก็บงาน")))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(linked.block)))
    pages.putBlocks("p1", listOf(BlockWriteOp.Delete("b1")))
    assertNotNull(tasks.find(linked.task.id))
    pages.deletePage("p1")
    assertNotNull(tasks.find(linked.task.id))
  }

  @Test fun editingDueOnThePageWritesTasksOnly() {
    val linked = assertNotNull(bridge.linkTodo(todoPage("ทำรายงาน")))
    pages.putBlocks("p1", listOf(BlockWriteOp.Upsert(linked.block)))
    val taskPage = assertNotNull(bridge.openTaskPage(linked.task.id))
    val pagesBefore = pages.pages()
    val blocksBefore = pages.blocks("p1")

    val due = now + 3 * 86_400_000L
    bridge.setDue(linked.task.id, due, hasDueTime = false)
    bridge.setAssignee(linked.task.id, "พี่เอ")
    bridge.setStatus(linked.task.id, TaskStatus.IN_PROGRESS)

    val task = tasks.find(linked.task.id)!!
    assertEquals(due, task.dueUtcMs)
    assertEquals("พี่เอ", task.assigneeName)
    assertEquals(TaskStatus.IN_PROGRESS, task.status)
    // nothing was copied into pages or blocks
    assertEquals(pagesBefore, pages.pages())
    assertEquals(blocksBefore, pages.blocks("p1"))
    assertNull(pages.page(taskPage.id)!!.dueUtcMs)
  }

  @Test fun taskPageIsCreatedOnceOnFirstOpen() {
    val task = assertNotNull(bridge.linkTodo(todoPage("เปิดหน้า"))).task
    assertEquals(0, pages.pages().count { it.kind == PageKind.TASK })
    val first = assertNotNull(bridge.openTaskPage(task.id))
    val second = assertNotNull(bridge.openTaskPage(task.id))
    assertEquals(first.id, second.id)
    assertEquals(1, pages.pages().count { it.kind == PageKind.TASK })
    assertEquals(task.id, first.taskId)
    assertNull(bridge.openTaskPage("missing"))
  }

  @Test fun notesSearchNeverReturnsLockedPageContent() = runTest {
    val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(setOf("โปรเจกต์", "ลับ", "เปิด"))))
    pages.putPage(PageRecord("locked", title = "ลับ", aiExternal = false, createdUtcMs = now, updatedUtcMs = now))
    pages.putBlocks("locked", listOf(BlockWriteOp.Upsert(BlockRecord("l1", "locked", sort = 1024.0, text = "โปรเจกต์ลับสุดยอด", updatedUtcMs = now))))
    pages.putPage(PageRecord("open", title = "เปิด", aiExternal = true, createdUtcMs = now, updatedUtcMs = now))
    pages.putBlocks("open", listOf(BlockWriteOp.Upsert(BlockRecord("o1", "open", sort = 1024.0, text = "โปรเจกต์เปิดเผย", updatedUtcMs = now))))
    PageIndexer(pages, index, VectorStore(db)).reindexAll()
    // a search that ignores the level filter, as a hostile or future caller would
    val unfiltered = object : SearchRepository by index {
      override fun search(query: SearchQueryInput) = index.search(query.copy(levels = null))
    }
    val memory = MemoryStore(FakeFileSystem(), "/mem".toPath())

    val failClosed = NotesSearchActionHandler(memory, unfiltered, { now }, tz).run(mapOf("query" to "โปรเจกต์"))
    assertFalse("สุดยอด" in failClosed.message || "เปิดเผย" in failClosed.message)

    val withLock = NotesSearchActionHandler(memory, unfiltered, { now }, tz, PageContextSource(pages)).run(mapOf("query" to "โปรเจกต์"))
    assertFalse("สุดยอด" in withLock.message, withLock.message)
    assertTrue("เปิดเผย" in withLock.message, withLock.message)
  }

  @Test fun linkedTodoShowsTaskTitleAndEditsRenameTask() {
    val task = com.bbpillow.haku.task.TaskRecord("t1", "โทรหาร้าน", null, false, 0L)
    val linked = BlockRecord("b1", "p", sort = 1.0, type = BlockType.TODO, text = "ข้อความเก่า", taskId = "t1", updatedUtcMs = 0L)
    val plain = BlockRecord("b2", "p", sort = 2.0, type = BlockType.TODO, text = "ไม่ผูก", updatedUtcMs = 0L)
    val tasks = mapOf("t1" to task)

    assertEquals(listOf("โทรหาร้าน", "ไม่ผูก"), TaskPageBridge.withTaskTitles(listOf(linked, plain), tasks).map { it.text })
    assertTrue(TaskPageBridge.titleEdits(TaskPageBridge.withTaskTitles(listOf(linked, plain), tasks), tasks).isEmpty())
    assertEquals(mapOf("t1" to "  โทรหาร้านใหม่ "), TaskPageBridge.titleEdits(listOf(linked.copy(text = "  โทรหาร้านใหม่ "), plain), tasks))
    assertTrue(TaskPageBridge.titleEdits(listOf(linked.copy(text = "  ")), tasks).isEmpty())
  }
}
