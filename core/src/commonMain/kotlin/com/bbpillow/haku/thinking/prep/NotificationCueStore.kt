package com.bbpillow.haku.thinking.prep

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

data class NotificationCueRecord(
  val id: String,
  val packageName: String,
  val appName: String,
  val senderLabel: String,
  val actionSummary: String,
  val dueDay: String?,
  val capturedUtcMs: Long,
  val expiresUtcMs: Long,
)

/** SQL lives in [NotificationCueStore]; [clear] is called by ForgetEverything. */
interface NotificationCueRepository {
  fun put(record: NotificationCueRecord)
  fun find(id: String): NotificationCueRecord?
  fun recent(nowUtcMs: Long): List<NotificationCueRecord>
  fun deleteByIds(ids: List<String>)
  fun deleteByIdsInCurrentTx(ids: List<String>)
  fun purgeExpired(nowUtcMs: Long): Int
  fun clear()
}

/**
 * SQLite staging store (`notification_cues`) for notification work cues.
 * Keeps up to [MAX_KEPT] rows; surfaced cues are deleted atomically once saved into `chat_turn_refs`.
 * Not thread-safe: callers serialize DB access. No logging.
 */
class NotificationCueStore(private val db: SQLiteConnection) : NotificationCueRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS notification_cues(" +
        "id TEXT PRIMARY KEY, " +
        "package_name TEXT NOT NULL, " +
        "app_name TEXT NOT NULL, " +
        "sender_label TEXT NOT NULL, " +
        "action_summary TEXT NOT NULL, " +
        "due_day TEXT, " +
        "captured_ms INTEGER NOT NULL, " +
        "expires_ms INTEGER NOT NULL)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_notification_cues_expires ON notification_cues(expires_ms)")
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_notification_cues_captured ON notification_cues(captured_ms DESC)")
  }

  override fun put(record: NotificationCueRecord) = inTransaction {
    exec(
      "INSERT OR REPLACE INTO notification_cues(" +
        "id, package_name, app_name, sender_label, action_summary, due_day, captured_ms, expires_ms" +
        ") VALUES(?, ?, ?, ?, ?, ?, ?, ?)",
      listOf(
        record.id,
        record.packageName,
        record.appName,
        record.senderLabel,
        record.actionSummary,
        record.dueDay,
        record.capturedUtcMs,
        record.expiresUtcMs,
      ),
    )
    exec(
      "DELETE FROM notification_cues WHERE id NOT IN (" +
        "SELECT id FROM notification_cues ORDER BY captured_ms DESC, id DESC LIMIT ?)",
      listOf(MAX_KEPT),
    )
  }

  override fun find(id: String): NotificationCueRecord? =
    query(
      "SELECT id, package_name, app_name, sender_label, action_summary, due_day, captured_ms, expires_ms " +
        "FROM notification_cues WHERE id = ?",
      listOf(id),
      ::mapRow,
    ).firstOrNull()

  override fun recent(nowUtcMs: Long): List<NotificationCueRecord> =
    query(
      "SELECT id, package_name, app_name, sender_label, action_summary, due_day, captured_ms, expires_ms " +
        "FROM notification_cues WHERE expires_ms > ? ORDER BY captured_ms DESC, id DESC",
      listOf(nowUtcMs),
      ::mapRow,
    )

  override fun deleteByIds(ids: List<String>) {
    if (ids.isEmpty()) return
    inTransaction { deleteByIdsInCurrentTx(ids) }
  }

  override fun deleteByIdsInCurrentTx(ids: List<String>) {
    for (id in ids) {
      exec("DELETE FROM notification_cues WHERE id = ?", listOf(id))
    }
  }

  override fun purgeExpired(nowUtcMs: Long): Int = inTransaction {
    exec("DELETE FROM notification_cues WHERE expires_ms <= ?", listOf(nowUtcMs))
    changes().toInt()
  }

  override fun clear() = inTransaction {
    exec("DELETE FROM notification_cues", emptyList())
  }

  private fun mapRow(st: SQLiteStatement) = NotificationCueRecord(
    id = st.getText(0),
    packageName = st.getText(1),
    appName = st.getText(2),
    senderLabel = st.getText(3),
    actionSummary = st.getText(4),
    dueDay = if (st.isNull(5)) null else st.getText(5),
    capturedUtcMs = st.getLong(6),
    expiresUtcMs = st.getLong(7),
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
    const val MAX_KEPT = 50
  }
}
