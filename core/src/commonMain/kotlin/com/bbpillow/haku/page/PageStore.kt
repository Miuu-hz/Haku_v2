package com.bbpillow.haku.page

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.bbpillow.haku.page.attachment.AttachmentStore
import com.bbpillow.haku.page.attachment.attachmentMeta

/**
 * SQLite store for block pages (`categories`, `pages`, `blocks`).
 * Not thread-safe: callers serialize access on the DB dispatcher.
 * Holds personal data: no logging.
 */
class PageStore(
  private val db: SQLiteConnection,
  /** Sealed attachment files; [clear] removes them all, [purgeOrphanAttachments] removes unreferenced ones ([deletePage] keeps them for undo). */
  override val attachments: AttachmentStore? = null,
) : PageRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS categories(" +
        "id TEXT PRIMARY KEY, " +
        "workspace_id TEXT NOT NULL DEFAULT 'me', " +
        "parent_id TEXT, " +
        "name TEXT NOT NULL, " +
        "icon TEXT, " +
        "sort REAL NOT NULL, " +
        "created_ms INTEGER NOT NULL)",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS pages(" +
        "id TEXT PRIMARY KEY, " +
        "kind TEXT NOT NULL, " +
        "category_id TEXT, " +
        "title TEXT NOT NULL DEFAULT '', " +
        "icon TEXT, " +
        "tags TEXT NOT NULL DEFAULT '', " +
        "due_ms INTEGER, " +
        "ai_external INTEGER NOT NULL DEFAULT 0, " +
        "task_id TEXT, " +
        "day TEXT, " +
        "created_ms INTEGER NOT NULL, " +
        "updated_ms INTEGER NOT NULL, " +
        "opened_ms INTEGER, " +
        "revision INTEGER NOT NULL DEFAULT 1, " +
        "hide_title INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS blocks(" +
        "id TEXT PRIMARY KEY, " +
        "page_id TEXT NOT NULL, " +
        "parent_id TEXT, " +
        "sort REAL NOT NULL, " +
        "type TEXT NOT NULL, " +
        "text TEXT NOT NULL DEFAULT '', " +
        "checked INTEGER NOT NULL DEFAULT 0, " +
        "task_id TEXT, " +
        "props TEXT NOT NULL DEFAULT '{}', " +
        "updated_ms INTEGER NOT NULL)",
    )
    migrateColumns()
    db.execSQL("CREATE INDEX IF NOT EXISTS blocks_page ON blocks(page_id, sort)")
    db.execSQL("CREATE INDEX IF NOT EXISTS pages_cat ON pages(category_id, updated_ms DESC)")
  }

  private fun migrateColumns() {
    val categoryCols = tableColumns("categories")
    addIfMissing("categories", categoryCols, "workspace_id", "TEXT NOT NULL DEFAULT 'me'")
    addIfMissing("categories", categoryCols, "parent_id", "TEXT")
    addIfMissing("categories", categoryCols, "name", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("categories", categoryCols, "icon", "TEXT")
    addIfMissing("categories", categoryCols, "sort", "REAL NOT NULL DEFAULT 0.0")
    addIfMissing("categories", categoryCols, "created_ms", "INTEGER NOT NULL DEFAULT 0")

    val pageCols = tableColumns("pages")
    addIfMissing("pages", pageCols, "kind", "TEXT NOT NULL DEFAULT 'NOTE'")
    addIfMissing("pages", pageCols, "category_id", "TEXT")
    addIfMissing("pages", pageCols, "title", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("pages", pageCols, "icon", "TEXT")
    addIfMissing("pages", pageCols, "tags", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("pages", pageCols, "due_ms", "INTEGER")
    addIfMissing("pages", pageCols, "ai_external", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("pages", pageCols, "task_id", "TEXT")
    addIfMissing("pages", pageCols, "day", "TEXT")
    addIfMissing("pages", pageCols, "created_ms", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("pages", pageCols, "updated_ms", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("pages", pageCols, "opened_ms", "INTEGER")
    addIfMissing("pages", pageCols, "revision", "INTEGER NOT NULL DEFAULT 1")
    addIfMissing("pages", pageCols, "hide_title", "INTEGER NOT NULL DEFAULT 0")

    val blockCols = tableColumns("blocks")
    addIfMissing("blocks", blockCols, "page_id", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("blocks", blockCols, "parent_id", "TEXT")
    addIfMissing("blocks", blockCols, "sort", "REAL NOT NULL DEFAULT 0.0")
    addIfMissing("blocks", blockCols, "type", "TEXT NOT NULL DEFAULT 'TEXT'")
    addIfMissing("blocks", blockCols, "text", "TEXT NOT NULL DEFAULT ''")
    addIfMissing("blocks", blockCols, "checked", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("blocks", blockCols, "task_id", "TEXT")
    addIfMissing("blocks", blockCols, "props", "TEXT NOT NULL DEFAULT '{}'")
    addIfMissing("blocks", blockCols, "updated_ms", "INTEGER NOT NULL DEFAULT 0")
  }

  private fun tableColumns(table: String): Set<String> =
    query("PRAGMA table_info($table)", emptyList()) { it.getText(1) }.toSet()

  private fun addIfMissing(table: String, existing: Set<String>, name: String, definition: String) {
    if (name !in existing) {
      db.execSQL("ALTER TABLE $table ADD COLUMN $name $definition")
    }
  }

  override fun page(id: String): PageRecord? =
    query("SELECT $PAGE_COLUMNS FROM pages WHERE id = ?", listOf(id), ::mapPageRow).firstOrNull()

  override fun pages(categoryId: String?): List<PageRecord> =
    if (categoryId == null) {
      query("SELECT $PAGE_COLUMNS FROM pages ORDER BY updated_ms DESC, id ASC", emptyList(), ::mapPageRow)
    } else {
      query(
        "SELECT $PAGE_COLUMNS FROM pages WHERE category_id = ? ORDER BY updated_ms DESC, id ASC",
        listOf(categoryId),
        ::mapPageRow,
      )
    }

  override fun uncategorizedPages(): List<PageRecord> =
    query(
      "SELECT $PAGE_COLUMNS FROM pages WHERE category_id IS NULL ORDER BY updated_ms DESC, id ASC",
      emptyList(),
      ::mapPageRow,
    )

  override fun recent(limit: Int): List<PageRecord> {
    if (limit <= 0) return emptyList()
    return query(
      "SELECT $PAGE_COLUMNS FROM pages " +
        "ORDER BY MAX(COALESCE(opened_ms, updated_ms), updated_ms) DESC, updated_ms DESC, id ASC LIMIT ?",
      listOf(limit),
      ::mapPageRow,
    )
  }

  override fun blocks(pageId: String): List<BlockRecord> =
    query(
      "SELECT $BLOCK_COLUMNS FROM blocks WHERE page_id = ? ORDER BY sort ASC, id ASC",
      listOf(pageId),
      ::mapBlockRow,
    )

  override fun putPage(page: PageRecord) = writePageRow(page)

  override fun putBlocks(pageId: String, ops: List<BlockWriteOp>) {
    require(pageId.isNotBlank()) { "pageId must not be blank" }
    if (ops.isEmpty()) return
    inTransaction {
      applyBlockOps(pageId, ops)
      exec("UPDATE pages SET revision = revision + 1 WHERE id = ?", listOf(pageId))
    }
  }

  override fun revision(pageId: String): Long? =
    query("SELECT revision FROM pages WHERE id = ?", listOf(pageId)) { it.getLong(0) }.firstOrNull()

  override fun markOpened(pageId: String, ms: Long) {
    exec("UPDATE pages SET opened_ms = ? WHERE id = ?", listOf(ms, pageId))
  }

  override fun commit(expectedRevision: Long, page: PageRecord, ops: List<BlockWriteOp>): Long? = inTransaction {
    val current = revision(page.id) ?: return@inTransaction null
    if (current != expectedRevision) return@inTransaction null
    writePageRow(page)
    if (ops.isNotEmpty()) {
      applyBlockOps(page.id, ops)
    }
    current + 1L
  }

  private fun writePageRow(page: PageRecord) {
    PageRules.validatePage(page)
    exec(
      "INSERT INTO pages($PAGE_COLUMNS) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
        "ON CONFLICT(id) DO UPDATE SET " +
        "kind = excluded.kind, " +
        "category_id = excluded.category_id, " +
        "title = excluded.title, " +
        "icon = excluded.icon, " +
        "tags = excluded.tags, " +
        "due_ms = excluded.due_ms, " +
        "ai_external = excluded.ai_external, " +
        "task_id = excluded.task_id, " +
        "day = excluded.day, " +
        "created_ms = excluded.created_ms, " +
        "updated_ms = excluded.updated_ms, " +
        "opened_ms = excluded.opened_ms, " +
        "hide_title = excluded.hide_title, " +
        "revision = revision + 1",
      listOf(
        page.id,
        page.kind.name,
        page.categoryId,
        page.title,
        page.icon,
        PageRules.encodeTags(page.tags),
        page.dueUtcMs,
        page.aiExternal,
        page.taskId,
        page.day,
        page.createdUtcMs,
        page.updatedUtcMs,
        page.openedUtcMs,
        page.hideTitle,
      ),
    )
  }

  private fun applyBlockOps(pageId: String, ops: List<BlockWriteOp>) {
    for (op in ops) {
      when (op) {
        is BlockWriteOp.Upsert -> {
          require(op.block.pageId == pageId) {
            "block ${op.block.id} belongs to ${op.block.pageId}, expected $pageId"
          }
          PageRules.validateBlock(op.block)
          val b = op.block
          exec(
            "INSERT OR REPLACE INTO blocks($BLOCK_COLUMNS) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            listOf(
              b.id,
              b.pageId,
              b.parentId,
              b.sort,
              b.type.name,
              b.text,
              b.checked,
              b.taskId,
              b.props,
              b.updatedUtcMs,
            ),
          )
        }
        is BlockWriteOp.Delete -> {
          exec("DELETE FROM blocks WHERE id = ? AND page_id = ?", listOf(op.blockId, pageId))
        }
      }
    }
    val total = scalar("SELECT count(*) FROM blocks WHERE page_id = ?", listOf(pageId)).toInt()
    PageRules.validateBlockCount(total)
  }

  override fun deletePage(id: String) {
    inTransaction {
      exec("DELETE FROM blocks WHERE page_id = ?", listOf(id))
      exec("DELETE FROM pages WHERE id = ?", listOf(id))
    }
    // attachment files stay: the delete has an undo window (DeletedPageHolder); purgeOrphanAttachments() removes them later
  }

  /**
   * Deletes attachment files no live page block references: folders of pages that no longer exist, and files
   * of live pages that no block points at. Returns how many files were removed.
   * The app must call this at start, after the undo window of a page delete has passed, and in the nightly job.
   * Never call it inside the undo window.
   */
  fun purgeOrphanAttachments(): Int {
    val store = attachments ?: return 0
    val live = pages(null).associate { page ->
      page.id to blocks(page.id).mapNotNull { it.attachmentMeta()?.attachmentId }.toSet()
    }
    return store.purgeOrphans(live)
  }

  override fun category(id: String): CategoryRecord? =
    query("SELECT $CATEGORY_COLUMNS FROM categories WHERE id = ?", listOf(id), ::mapCategoryRow).firstOrNull()

  override fun categories(): List<CategoryRecord> =
    query("SELECT $CATEGORY_COLUMNS FROM categories ORDER BY sort ASC, id ASC", emptyList(), ::mapCategoryRow)

  override fun childCategories(parentId: String?): List<CategoryRecord> =
    if (parentId == null) {
      query(
        "SELECT $CATEGORY_COLUMNS FROM categories WHERE parent_id IS NULL ORDER BY sort ASC, id ASC",
        emptyList(),
        ::mapCategoryRow,
      )
    } else {
      query(
        "SELECT $CATEGORY_COLUMNS FROM categories WHERE parent_id = ? ORDER BY sort ASC, id ASC",
        listOf(parentId),
        ::mapCategoryRow,
      )
    }

  override fun putCategory(category: CategoryRecord) {
    PageRules.validateCategory(category)
    exec(
      "INSERT OR REPLACE INTO categories($CATEGORY_COLUMNS) VALUES(?, ?, ?, ?, ?, ?, ?)",
      listOf(
        category.id,
        category.workspaceId,
        category.parentId,
        category.name,
        category.icon,
        category.sort,
        category.createdUtcMs,
      ),
    )
  }

  override fun deleteCategory(id: String) = inTransaction {
    exec("UPDATE categories SET parent_id = NULL WHERE parent_id = ?", listOf(id))
    exec("UPDATE pages SET category_id = NULL WHERE category_id = ?", listOf(id))
    exec("DELETE FROM categories WHERE id = ?", listOf(id))
  }

  override fun clear() {
    inTransaction {
      exec("DELETE FROM blocks", emptyList())
      exec("DELETE FROM pages", emptyList())
      exec("DELETE FROM categories", emptyList())
    }
    attachments?.deleteAll()
  }

  private fun mapCategoryRow(st: SQLiteStatement) = CategoryRecord(
    id = st.getText(0),
    workspaceId = st.getText(1),
    parentId = if (st.isNull(2)) null else st.getText(2),
    name = st.getText(3),
    icon = if (st.isNull(4)) null else st.getText(4),
    sort = st.getDouble(5),
    createdUtcMs = st.getLong(6),
  )

  private fun mapPageRow(st: SQLiteStatement): PageRecord {
    val rawKind = st.getText(1)
    val kind = PageKind.entries.firstOrNull { it.name == rawKind } ?: PageKind.NOTE
    return PageRecord(
      id = st.getText(0),
      kind = kind,
      categoryId = if (st.isNull(2)) null else st.getText(2),
      title = st.getText(3),
      icon = if (st.isNull(4)) null else st.getText(4),
      tags = PageRules.decodeTags(st.getText(5)),
      dueUtcMs = if (st.isNull(6)) null else st.getLong(6),
      aiExternal = st.getLong(7) != 0L,
      taskId = if (st.isNull(8)) null else st.getText(8),
      day = if (st.isNull(9)) null else st.getText(9),
      createdUtcMs = st.getLong(10),
      updatedUtcMs = st.getLong(11),
      openedUtcMs = if (st.isNull(12)) null else st.getLong(12),
      hideTitle = st.getLong(13) != 0L,
    )
  }

  private fun mapBlockRow(st: SQLiteStatement): BlockRecord {
    val rawType = st.getText(4)
    val type = BlockType.entries.firstOrNull { it.name == rawType } ?: BlockType.TEXT
    return BlockRecord(
      id = st.getText(0),
      pageId = st.getText(1),
      parentId = if (st.isNull(2)) null else st.getText(2),
      sort = st.getDouble(3),
      type = type,
      text = st.getText(5),
      checked = st.getLong(6) != 0L,
      taskId = if (st.isNull(7)) null else st.getText(7),
      props = st.getText(8),
      updatedUtcMs = st.getLong(9),
    )
  }

  private fun scalar(sql: String, args: List<Any?>): Long =
    db.prepare(sql).use { bind(it, args); it.step(); it.getLong(0) }

  private fun <T> inTransaction(block: () -> T): T {
    db.execSQL("BEGIN")
    try {
      return block().also { db.execSQL("COMMIT") }
    } catch (e: Throwable) {
      db.execSQL("ROLLBACK")
      throw e
    }
  }

  private fun exec(sql: String, args: List<Any?>) {
    db.prepare(sql).use { bind(it, args); it.step() }
  }

  private fun <T> query(sql: String, args: List<Any?>, row: (SQLiteStatement) -> T): List<T> =
    db.prepare(sql).use { st ->
      bind(st, args)
      buildList { while (st.step()) add(row(st)) }
    }

  private fun bind(st: SQLiteStatement, args: List<Any?>) = args.forEachIndexed { i, a ->
    when (a) {
      null -> st.bindNull(i + 1)
      is Long -> st.bindLong(i + 1, a)
      is Int -> st.bindLong(i + 1, a.toLong())
      is Double -> st.bindDouble(i + 1, a)
      is Boolean -> st.bindLong(i + 1, if (a) 1L else 0L)
      else -> st.bindText(i + 1, a.toString())
    }
  }

  companion object {
    private const val CATEGORY_COLUMNS =
      "id, workspace_id, parent_id, name, icon, sort, created_ms"

    private const val PAGE_COLUMNS =
      "id, kind, category_id, title, icon, tags, due_ms, ai_external, task_id, day, " +
        "created_ms, updated_ms, opened_ms, hide_title"

    private const val BLOCK_COLUMNS =
      "id, page_id, parent_id, sort, type, text, checked, task_id, props, updated_ms"
  }
}
