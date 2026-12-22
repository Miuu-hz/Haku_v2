package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.bbpillow.haku.page.editor.BlockOp
import com.bbpillow.haku.page.editor.PageEditorState
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun categoryPageAndBlockCrudRoundTrip() {
    val db = openDb()
    val store = PageStore(db)

    // PRAGMA secure_delete=ON
    val secureDelete = db.prepare("PRAGMA secure_delete").use { it.step(); it.getLong(0) }
    assertEquals(1L, secureDelete)

    val rootCat = CategoryRecord(
      id = "cat-work",
      parentId = null,
      name = "งาน",
      icon = "💼",
      sort = 1024.0,
      createdUtcMs = 1_000L,
    )
    val childCat = CategoryRecord(
      id = "cat-q4",
      parentId = "cat-work",
      name = "ไตรมาส 4",
      icon = null,
      sort = 2048.0,
      createdUtcMs = 1_100L,
    )
    store.putCategory(rootCat)
    store.putCategory(childCat)

    assertEquals(rootCat, store.category("cat-work"))
    assertEquals(listOf(rootCat, childCat), store.categories())
    assertEquals(listOf(rootCat), store.childCategories(null))
    assertEquals(listOf(childCat), store.childCategories("cat-work"))

    val page1 = PageRecord(
      id = "p1",
      kind = PageKind.NOTE,
      categoryId = "cat-q4",
      title = "แผนเปิดตัว",
      icon = "📝",
      tags = listOf("สำคัญ", "สินค้า"),
      dueUtcMs = 2_000_000L,
      aiExternal = true,
      taskId = null,
      day = null,
      createdUtcMs = 1_000L,
      updatedUtcMs = 5_000L,
      openedUtcMs = 9_000L,
    )
    val page2 = PageRecord(
      id = "p2",
      kind = PageKind.JOURNAL,
      categoryId = null,
      title = "วันนี้",
      day = "2026-12-01",
      createdUtcMs = 2_000L,
      updatedUtcMs = 6_000L,
      openedUtcMs = null,
    )
    val page3 = PageRecord(
      id = "p3",
      kind = PageKind.TASK,
      categoryId = "cat-work",
      title = "ติดตามใบเสนอราคา",
      taskId = "task-99",
      createdUtcMs = 3_000L,
      updatedUtcMs = 7_000L,
      openedUtcMs = 7_500L,
    )
    store.putPage(page1)
    store.putPage(page2)
    store.putPage(page3)

    assertEquals(page1, store.page("p1"))
    assertEquals(listOf(page3, page2, page1), store.pages(null))
    assertEquals(listOf(page1), store.pages("cat-q4"))
    assertEquals(listOf(page2), store.uncategorizedPages())
    // recent orders by max(opened, updated): p1 (9000), p3 (7500), p2 (6000)
    assertEquals(listOf(page1, page3), store.recent(2))

    val blocks = listOf(
      BlockRecord("b1", "p1", null, 1024.0, BlockType.H1, "หัวข้อ", updatedUtcMs = 1_000L),
      BlockRecord("b2", "p1", null, 2048.0, BlockType.TOGGLE, "รายละเอียด", props = """{"expanded":true}""", updatedUtcMs = 1_000L),
      BlockRecord("b3", "p1", "b2", 3072.0, BlockType.TODO, "ส่งไฟล์", checked = true, taskId = "t-1", updatedUtcMs = 1_000L),
    )
    store.putBlocks("p1", blocks.map { BlockWriteOp.Upsert(it) })
    assertEquals(blocks, store.blocks("p1"))

    // Delete category detaches child categories and pages without deleting pages
    store.deleteCategory("cat-q4")
    assertNull(store.category("cat-q4"))
    assertEquals(null, store.page("p1")?.categoryId)
    store.deleteCategory("cat-work")
    assertNull(store.page("p3")?.categoryId)
  }

  @Test fun deletingPageDeletesAllItsBlocksAndKeepsOtherPages() {
    val store = PageStore(openDb())
    store.putPage(PageRecord("p1", title = "One", createdUtcMs = 100L, updatedUtcMs = 100L))
    store.putPage(PageRecord("p2", title = "Two", createdUtcMs = 200L, updatedUtcMs = 200L))
    store.putBlocks(
      "p1",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "p1-1", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b2", "p1", sort = 2048.0, text = "p1-2", updatedUtcMs = 100L)),
      ),
    )
    store.putBlocks(
      "p2",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b3", "p2", sort = 1024.0, text = "p2-1", updatedUtcMs = 200L)),
      ),
    )

    store.deletePage("p1")

    assertNull(store.page("p1"))
    assertTrue(store.blocks("p1").isEmpty())
    assertNotNull(store.page("p2"))
    assertEquals(1, store.blocks("p2").size)
  }

  @Test fun migratesLegacyTablesWithMinimalColumnsAndReopensIdempotently() {
    val db = openDb()
    db.execSQL("CREATE TABLE categories(id TEXT PRIMARY KEY, name TEXT NOT NULL, sort REAL NOT NULL)")
    db.execSQL("CREATE TABLE pages(id TEXT PRIMARY KEY, kind TEXT NOT NULL, title TEXT NOT NULL DEFAULT '')")
    db.execSQL("CREATE TABLE blocks(id TEXT PRIMARY KEY, page_id TEXT NOT NULL, sort REAL NOT NULL, type TEXT NOT NULL)")

    db.execSQL("INSERT INTO categories(id, name, sort) VALUES('c-old', 'หมวดเก่า', 1024.0)")
    db.execSQL("INSERT INTO pages(id, kind, title) VALUES('p-old', 'NOTE', 'หน้าเก่า')")
    db.execSQL("INSERT INTO blocks(id, page_id, sort, type) VALUES('b-old', 'p-old', 1024.0, 'TEXT')")

    val store = PageStore(db)

    val cat = store.category("c-old")
    assertNotNull(cat)
    assertEquals(PageRules.DEFAULT_WORKSPACE_ID, cat.workspaceId)
    assertEquals("หมวดเก่า", cat.name)

    val page = store.page("p-old")
    assertNotNull(page)
    assertEquals(PageKind.NOTE, page.kind)
    assertEquals("หน้าเก่า", page.title)
    assertEquals(false, page.aiExternal)
    assertEquals(false, page.hideTitle)
    assertEquals(emptyList(), page.tags)

    val block = store.blocks("p-old").single()
    assertEquals("b-old", block.id)
    assertEquals("", block.text)
    assertEquals("{}", block.props)

    // Verify new columns round-trip after migration
    val updatedPage = page.copy(
      categoryId = "c-old",
      tags = listOf("แท็ก"),
      aiExternal = true,
      openedUtcMs = 999L,
      updatedUtcMs = 888L,
      hideTitle = true,
    )
    store.putPage(updatedPage)

    val reopened = PageStore(db)
    assertEquals(updatedPage, reopened.page("p-old"))
  }

  @Test fun sizeLimitsAndMismatchedPageIdRejectedAndRolledBack() {
    val store = PageStore(openDb())

    // Title limit: 120 accepted, 121 rejected
    val maxTitle = "ก".repeat(PageRules.MAX_TITLE_CHARS)
    store.putPage(PageRecord("p-max-title", title = maxTitle, createdUtcMs = 1L, updatedUtcMs = 1L))
    assertEquals(maxTitle, store.page("p-max-title")?.title)

    assertFailsWith<IllegalArgumentException> {
      store.putPage(
        PageRecord("p-bad-title", title = "ก".repeat(PageRules.MAX_TITLE_CHARS + 1), createdUtcMs = 1L, updatedUtcMs = 1L),
      )
    }
    assertNull(store.page("p-bad-title"))

    // Block text limit: 5,000 accepted, 5,001 rejected & whole batch rolled back
    val page = PageRecord("p1", title = "Blocks", createdUtcMs = 1L, updatedUtcMs = 1L)
    store.putPage(page)

    val okBlock = BlockRecord("b-ok", "p1", sort = 1024.0, text = "x".repeat(PageRules.MAX_BLOCK_TEXT_CHARS), updatedUtcMs = 1L)
    val badBlock = BlockRecord("b-bad", "p1", sort = 2048.0, text = "x".repeat(PageRules.MAX_BLOCK_TEXT_CHARS + 1), updatedUtcMs = 1L)
    assertFailsWith<IllegalArgumentException> {
      store.putBlocks("p1", listOf(BlockWriteOp.Upsert(okBlock), BlockWriteOp.Upsert(badBlock)))
    }
    assertTrue(store.blocks("p1").isEmpty())

    // Block count limit: 2,000 accepted, 2,001st rejected & rolled back
    val maxBlocks = List(PageRules.MAX_BLOCKS_PER_PAGE) { i ->
      BlockWriteOp.Upsert(
        BlockRecord("b-$i", "p1", sort = (i + 1) * FractionalIndex.STEP, text = "item $i", updatedUtcMs = 1L),
      )
    }
    store.putBlocks("p1", maxBlocks)
    assertEquals(PageRules.MAX_BLOCKS_PER_PAGE, store.blocks("p1").size)

    assertFailsWith<IllegalArgumentException> {
      store.putBlocks(
        "p1",
        listOf(BlockWriteOp.Upsert(BlockRecord("b-overflow", "p1", sort = 9_999_999.0, text = "overflow", updatedUtcMs = 2L))),
      )
    }
    assertEquals(PageRules.MAX_BLOCKS_PER_PAGE, store.blocks("p1").size)

    // Mismatched pageId rejected
    assertFailsWith<IllegalArgumentException> {
      store.putBlocks(
        "p1",
        listOf(BlockWriteOp.Upsert(BlockRecord("b-wrong", "other-page", sort = 1.0, text = "bad", updatedUtcMs = 2L))),
      )
    }
  }

  @Test fun clearEmptiesAllThreeTables() {
    val db = openDb()
    val store = PageStore(db)
    store.putCategory(CategoryRecord("c1", name = "Work", sort = 1024.0, createdUtcMs = 1L))
    store.putPage(PageRecord("p1", categoryId = "c1", title = "Note", createdUtcMs = 1L, updatedUtcMs = 1L))
    store.putBlocks("p1", listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p1", sort = 1024.0, text = "Hello", updatedUtcMs = 1L))))

    store.clear()

    assertTrue(store.categories().isEmpty())
    assertTrue(store.pages().isEmpty())
    assertTrue(store.blocks("p1").isEmpty())
    val blockCount = db.prepare("SELECT count(*) FROM blocks").use { it.step(); it.getLong(0) }
    assertEquals(0L, blockCount)
  }

  @Test fun editorOpsRoundTripThroughStoreUnchanged() {
    val db = openDb()
    val store = PageStore(db)
    val page = PageRecord("p-ed", title = "Editor Page", createdUtcMs = 100L, updatedUtcMs = 100L)
    store.putPage(page)

    val startBlock = BlockRecord("b1", "p-ed", sort = 1024.0, type = BlockType.TEXT, text = "สวัสดีครับ", updatedUtcMs = 100L)
    var state = PageEditorState(pageId = "p-ed", title = page.title, blocks = listOf(startBlock), focusedBlockId = "b1")
    store.putBlocks("p-ed", PageEditorState.diffBlocks(emptyList(), state.blocks))
    assertEquals(state.blocks, store.blocks("p-ed"))

    val ops = listOf(
      BlockOp.SetText("b1", "สวัสดีครับ😀โลก") to 200L,
      BlockOp.Split("b1", 10, "b2") to 300L,
      BlockOp.ChangeType("b1", BlockType.TOGGLE) to 400L,
      BlockOp.Indent("b2") to 500L,
      BlockOp.Split("b2", 2, "b3") to 600L,
      BlockOp.ChangeType("b3", BlockType.TODO) to 700L,
      BlockOp.ToggleChecked("b3") to 800L,
      BlockOp.Outdent("b3") to 900L,
      BlockOp.Move("b3", 0) to 1_000L,
    )

    for ((op, ts) in ops) {
      val prevBlocks = state.blocks
      state = state.apply(op, ts)
      val diff = PageEditorState.diffBlocks(prevBlocks, state.blocks)
      store.putBlocks("p-ed", diff)
      assertEquals(state.blocks, store.blocks("p-ed"))
    }

    // Undo and redo also round-trip through store
    val beforeUndo = state.blocks
    state = state.undo()
    store.putBlocks("p-ed", PageEditorState.diffBlocks(beforeUndo, state.blocks))
    assertEquals(state.blocks, store.blocks("p-ed"))

    val beforeRedo = state.blocks
    state = state.redo()
    store.putBlocks("p-ed", PageEditorState.diffBlocks(beforeRedo, state.blocks))
    assertEquals(state.blocks, store.blocks("p-ed"))

    // Reopen store on same DB and verify exact match
    val reopened = PageStore(db)
    assertEquals(state.blocks, reopened.blocks("p-ed"))
  }

  @Test fun oldDatabaseWithoutRevisionColumnOpensWithRevisionOne() {
    val db = openDb()
    db.execSQL("CREATE TABLE categories(id TEXT PRIMARY KEY, name TEXT NOT NULL, sort REAL NOT NULL)")
    db.execSQL("CREATE TABLE pages(id TEXT PRIMARY KEY, kind TEXT NOT NULL, title TEXT NOT NULL DEFAULT '')")
    db.execSQL("CREATE TABLE blocks(id TEXT PRIMARY KEY, page_id TEXT NOT NULL, sort REAL NOT NULL, type TEXT NOT NULL)")
    db.execSQL("INSERT INTO pages(id, kind, title) VALUES('p-legacy', 'NOTE', 'เก่า')")

    val store = PageStore(db)
    assertEquals(1L, store.revision("p-legacy"))
    assertNull(store.revision("missing"))
  }

  @Test fun putPagePutBlocksMarkOpenedAndCommitRevisionRules() {
    val store = PageStore(openDb())
    val p1 = PageRecord("p1", title = "เริ่มต้น", createdUtcMs = 100L, updatedUtcMs = 100L)
    store.putPage(p1)
    assertEquals(1L, store.revision("p1"))

    val b1 = BlockRecord("b1", "p1", sort = FractionalIndex.STEP, text = "หนึ่ง", updatedUtcMs = 100L)
    store.putBlocks("p1", emptyList())
    assertEquals(1L, store.revision("p1"))

    store.putBlocks("p1", listOf(BlockWriteOp.Upsert(b1)))
    assertEquals(2L, store.revision("p1"))

    // putPage on existing page bumps revision and keeps its blocks
    val p1Updated = p1.copy(title = "แก้หัวข้อ", updatedUtcMs = 200L)
    store.putPage(p1Updated)
    assertEquals(3L, store.revision("p1"))
    assertEquals(listOf(b1), store.blocks("p1"))
    assertEquals("แก้หัวข้อ", store.page("p1")?.title)

    // markOpened updates openedUtcMs without bumping revision
    store.markOpened("p1", 555L)
    assertEquals(3L, store.revision("p1"))
    assertEquals(555L, store.page("p1")?.openedUtcMs)

    // commit with matching revision writes both and bumps by exactly 1
    val b2 = BlockRecord("b2", "p1", sort = 2 * FractionalIndex.STEP, text = "สอง", updatedUtcMs = 300L)
    val p1Committed = p1Updated.copy(title = "บันทึกพร้อมบล็อก", updatedUtcMs = 300L, openedUtcMs = 555L)
    val nextRev = store.commit(
      expectedRevision = 3L,
      page = p1Committed,
      ops = listOf(BlockWriteOp.Upsert(b2)),
    )
    assertEquals(4L, nextRev)
    assertEquals(4L, store.revision("p1"))
    assertEquals(p1Committed, store.page("p1"))
    assertEquals(listOf(b1, b2), store.blocks("p1"))
  }

  @Test fun staleAndMissingCommitsReturnNullAndOverLimitCommitRollsBack() {
    val store = PageStore(openDb())
    val p1 = PageRecord("p1", title = "หน้า", createdUtcMs = 100L, updatedUtcMs = 100L)
    store.putPage(p1)
    val initialBlocks = List(PageRules.MAX_BLOCKS_PER_PAGE) { i ->
      BlockWriteOp.Upsert(
        BlockRecord("b-$i", "p1", sort = (i + 1) * FractionalIndex.STEP, text = "item $i", updatedUtcMs = 100L),
      )
    }
    store.putBlocks("p1", initialBlocks)
    assertEquals(2L, store.revision("p1"))

    // Missing page returns null
    assertNull(
      store.commit(
        expectedRevision = 1L,
        page = PageRecord("missing", title = "ไม่มี", createdUtcMs = 100L, updatedUtcMs = 100L),
        ops = emptyList(),
      ),
    )

    // Stale revision returns null and changes nothing
    val staleAttempt = store.commit(
      expectedRevision = 1L,
      page = p1.copy(title = "ทับไม่ได้", updatedUtcMs = 200L),
      ops = listOf(BlockWriteOp.Delete("b-0")),
    )
    assertNull(staleAttempt)
    assertEquals(2L, store.revision("p1"))
    assertEquals("หน้า", store.page("p1")?.title)
    assertEquals(PageRules.MAX_BLOCKS_PER_PAGE, store.blocks("p1").size)

    // Commit exceeding MAX_BLOCKS_PER_PAGE throws and rolls back page, blocks, and revision
    assertFailsWith<IllegalArgumentException> {
      store.commit(
        expectedRevision = 2L,
        page = p1.copy(title = "เกินขีดจำกัด", updatedUtcMs = 300L),
        ops = listOf(
          BlockWriteOp.Upsert(
            BlockRecord("b-over", "p1", sort = 9_999_999.0, text = "overflow", updatedUtcMs = 300L),
          ),
        ),
      )
    }
    assertEquals(2L, store.revision("p1"))
    assertEquals("หน้า", store.page("p1")?.title)
    assertEquals(PageRules.MAX_BLOCKS_PER_PAGE, store.blocks("p1").size)
  }
}

class DeletedPageRestoreTest {
  @Test fun deleteThenRestoreBringsPageAndBlocksBack() {
    val db = BundledSQLiteDriver().open(":memory:")
    try {
      val store = PageStore(db)
      store.putCategory(CategoryRecord(id = "c", name = "งาน", sort = 1.0, createdUtcMs = 1L))
      val page = PageRecord(id = "p", categoryId = "c", title = "หน้า", tags = listOf("a"), aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 2L)
      val block = BlockRecord(id = "b", pageId = "p", sort = 1.0, text = "เนื้อหา", updatedUtcMs = 2L)
      store.putPage(page)
      store.putBlocks("p", listOf(BlockWriteOp.Upsert(block)))

      val snapshot = DeletedPageSnapshot(store.page("p")!!, store.blocks("p"), deletedAtUtcMs = 0L)
      store.deletePage("p")
      assertNull(store.page("p"))
      assertTrue(store.blocks("p").isEmpty())

      DeletedPageHolder().restore(snapshot, store)
      assertEquals(page, store.page("p"))
      assertEquals(listOf(block), store.blocks("p"))
    } finally {
      db.close()
    }
  }

  @Test fun restoreDropsACategoryDeletedInTheMeantime() {
    val db = BundledSQLiteDriver().open(":memory:")
    try {
      val store = PageStore(db)
      val snapshot = DeletedPageSnapshot(
        PageRecord(id = "p", categoryId = "gone", createdUtcMs = 1L, updatedUtcMs = 1L),
        emptyList(),
        0L,
      )
      DeletedPageHolder().restore(snapshot, store)
      assertNull(store.page("p")!!.categoryId)
    } finally {
      db.close()
    }
  }
}
