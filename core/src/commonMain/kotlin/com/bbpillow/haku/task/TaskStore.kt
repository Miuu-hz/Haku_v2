package com.bbpillow.haku.task

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/**
 * SQLite store for tasks (`tasks`) and unmatched `#tag` proposals (`task_proposals`).
 * Not thread-safe: callers serialize access on the DB dispatcher.
 * Holds personal data: no logging.
 */
class TaskStore(private val db: SQLiteConnection) : TaskRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS tasks(" +
        "id TEXT PRIMARY KEY, " +
        "title TEXT NOT NULL, " +
        "due_ms INTEGER, " +
        "important INTEGER NOT NULL, " +
        "created_ms INTEGER NOT NULL, " +
        "done_ms INTEGER)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_created_ms ON tasks(created_ms)")
    migrateColumns()
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS task_proposals(" +
        "id TEXT PRIMARY KEY, " +
        "tag TEXT NOT NULL UNIQUE, " +
        "title TEXT NOT NULL, " +
        "sender TEXT NOT NULL, " +
        "app_name TEXT NOT NULL, " +
        "created_ms INTEGER NOT NULL)",
    )
  }

  private fun migrateColumns() {
    val existing = query("PRAGMA table_info(tasks)", emptyList()) { it.getText(1) }.toSet()
    fun addIfMissing(name: String, definition: String) {
      if (name !in existing) {
        db.execSQL("ALTER TABLE tasks ADD COLUMN $name $definition")
      }
    }
    addIfMissing("status", "TEXT NOT NULL DEFAULT 'NOT_STARTED'")
    addIfMissing("has_due_time", "INTEGER NOT NULL DEFAULT 0")
    addIfMissing("reminder_ms", "INTEGER")
    addIfMissing("assignee_name", "TEXT")
    addIfMissing("assignee_phone", "TEXT")
    addIfMissing("code", "TEXT")
    addIfMissing("sent_channel", "TEXT")
    addIfMissing("sent_app_pkg", "TEXT")
    addIfMissing("sent_ms", "INTEGER")
    addIfMissing("reply_text", "TEXT")
    addIfMissing("reply_ms", "INTEGER")
    addIfMissing("reply_app", "TEXT")
    addIfMissing("reminded_before_day", "TEXT")
    addIfMissing("reminded_due_day", "TEXT")
    addIfMissing("reminded_custom_ms", "INTEGER")
  }

  override fun all(): List<TaskRecord> =
    query("SELECT $TASK_COLUMNS FROM tasks ORDER BY created_ms, id", emptyList(), ::mapRow)

  override fun find(id: String): TaskRecord? =
    query("SELECT $TASK_COLUMNS FROM tasks WHERE id = ?", listOf(id), ::mapRow).firstOrNull()

  override fun put(record: TaskRecord) {
    val r = record.normalized()
    exec(
      "INSERT OR REPLACE INTO tasks($TASK_COLUMNS) " +
        "VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
      listOf(
        r.id,
        r.title,
        r.dueUtcMs,
        r.important,
        r.createdUtcMs,
        r.doneUtcMs,
        r.status.name,
        r.hasDueTime,
        r.reminderUtcMs,
        r.assigneeName,
        r.assigneePhone,
        r.code,
        r.sentChannel,
        r.sentAppPackage,
        r.sentUtcMs,
        r.replyText,
        r.replyUtcMs,
        r.replyApp,
        r.remindedBeforeDay,
        r.remindedDueDay,
        r.remindedCustomUtcMs,
      ),
    )
  }

  override fun delete(id: String) {
    exec("DELETE FROM tasks WHERE id = ?", listOf(id))
  }

  override fun deleteDoneBefore(cutoffUtcMs: Long): Int = inTransaction {
    exec("DELETE FROM tasks WHERE done_ms IS NOT NULL AND done_ms < ?", listOf(cutoffUtcMs))
    changes().toInt()
  }

  override fun proposals(): List<TaskProposalRecord> =
    query(
      "SELECT id, tag, title, sender, app_name, created_ms FROM task_proposals ORDER BY created_ms DESC, id DESC",
      emptyList(),
      ::mapProposalRow,
    )

  override fun findProposal(id: String): TaskProposalRecord? =
    query(
      "SELECT id, tag, title, sender, app_name, created_ms FROM task_proposals WHERE id = ?",
      listOf(id),
      ::mapProposalRow,
    ).firstOrNull()

  override fun putProposal(record: TaskProposalRecord) = inTransaction {
    val cleanTag = record.tag.trim().uppercase()
    exec(
      "INSERT OR REPLACE INTO task_proposals(id, tag, title, sender, app_name, created_ms) VALUES(?, ?, ?, ?, ?, ?)",
      listOf(record.id, cleanTag, record.title, record.sender, record.appName, record.createdUtcMs),
    )
    exec(
      "DELETE FROM task_proposals WHERE id NOT IN (" +
        "SELECT id FROM task_proposals ORDER BY created_ms DESC, id DESC LIMIT ?)",
      listOf(MAX_PROPOSALS),
    )
  }

  override fun deleteProposal(id: String) {
    exec("DELETE FROM task_proposals WHERE id = ?", listOf(id))
  }

  override fun acceptProposal(proposalId: String, task: TaskRecord) = inTransaction {
    put(task)
    deleteProposal(proposalId)
  }

  override fun clear() = inTransaction {
    exec("DELETE FROM tasks", emptyList())
    exec("DELETE FROM task_proposals", emptyList())
  }

  private fun mapRow(st: SQLiteStatement): TaskRecord {
    val doneUtcMs = if (st.isNull(5)) null else st.getLong(5)
    val rawStatus = if (st.isNull(6)) null else st.getText(6)
    val parsedStatus = TaskStatus.entries.firstOrNull { it.name == rawStatus } ?: TaskStatus.NOT_STARTED
    val status = when {
      doneUtcMs != null -> TaskStatus.DONE
      parsedStatus == TaskStatus.DONE -> TaskStatus.NOT_STARTED
      else -> parsedStatus
    }
    return TaskRecord(
      id = st.getText(0),
      title = st.getText(1),
      dueUtcMs = if (st.isNull(2)) null else st.getLong(2),
      important = st.getLong(3) != 0L,
      createdUtcMs = st.getLong(4),
      doneUtcMs = doneUtcMs,
      status = status,
      hasDueTime = !st.isNull(7) && st.getLong(7) != 0L,
      reminderUtcMs = if (st.isNull(8)) null else st.getLong(8),
      assigneeName = if (st.isNull(9)) null else st.getText(9),
      assigneePhone = if (st.isNull(10)) null else st.getText(10),
      code = if (st.isNull(11)) null else st.getText(11),
      sentChannel = if (st.isNull(12)) null else st.getText(12),
      sentAppPackage = if (st.isNull(13)) null else st.getText(13),
      sentUtcMs = if (st.isNull(14)) null else st.getLong(14),
      replyText = if (st.isNull(15)) null else st.getText(15),
      replyUtcMs = if (st.isNull(16)) null else st.getLong(16),
      replyApp = if (st.isNull(17)) null else st.getText(17),
      remindedBeforeDay = if (st.isNull(18)) null else st.getText(18),
      remindedDueDay = if (st.isNull(19)) null else st.getText(19),
      remindedCustomUtcMs = if (st.isNull(20)) null else st.getLong(20),
    )
  }

  private fun mapProposalRow(st: SQLiteStatement) = TaskProposalRecord(
    id = st.getText(0),
    tag = st.getText(1),
    title = st.getText(2),
    sender = st.getText(3),
    appName = st.getText(4),
    createdUtcMs = st.getLong(5),
  )

  private fun changes(): Long = db.prepare("SELECT changes()").use { it.step(); it.getLong(0) }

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
      is Boolean -> st.bindLong(i + 1, if (a) 1L else 0L)
      else -> st.bindText(i + 1, a.toString())
    }
  }

  companion object {
    const val MAX_PROPOSALS = 20

    private const val TASK_COLUMNS =
      "id, title, due_ms, important, created_ms, done_ms, " +
        "status, has_due_time, reminder_ms, assignee_name, assignee_phone, code, " +
        "sent_channel, sent_app_pkg, sent_ms, reply_text, reply_ms, reply_app, " +
        "reminded_before_day, reminded_due_day, reminded_custom_ms"
  }
}
