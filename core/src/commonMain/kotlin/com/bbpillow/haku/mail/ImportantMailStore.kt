package com.bbpillow.haku.mail

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

data class ImportantMailRecord(
  val id: String,
  val packageName: String,
  val appName: String,
  val sender: String,
  val subject: String,
  val preview: String,
  val dueDay: String?,
  val urgent: Boolean,
  val capturedUtcMs: Long,
  val expiresUtcMs: Long,
  val category: MailCategory = MailCategory.GENERAL,
  val classifiedByModel: Boolean = false,
)

/** SQL lives in [ImportantMailStore]; [clear] is called by ForgetEverything. */
interface ImportantMailRepository {
  fun put(record: ImportantMailRecord): Boolean
  fun find(id: String): ImportantMailRecord?
  fun active(nowUtcMs: Long): List<ImportantMailRecord>
  fun ofDay(startUtcMs: Long, endUtcMs: Long): List<ImportantMailRecord>
  fun unclassified(limit: Int): List<ImportantMailRecord>
  /** Every non-dismissed row still stored (including expired ones), oldest first: for the user's own export. */
  fun all(): List<ImportantMailRecord>
  fun setCategories(byId: Map<String, MailCategory>)
  fun dismiss(id: String)
  fun purgeExpired(nowUtcMs: Long): Int
  fun clear()
}

/**
 * SQLite store (`important_mails`) for mails caught from mail notifications.
 * Keeps up to [MAX_KEPT] rows (deleting NEWS first) and [MAX_AGE_MS] (7 days).
 * Dismissals and model-assigned categories survive re-posted notifications.
 * Not thread-safe: callers serialize DB access. No logging.
 */
class ImportantMailStore(private val db: SQLiteConnection) : ImportantMailRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS important_mails(" +
        "id TEXT PRIMARY KEY, " +
        "package_name TEXT NOT NULL, " +
        "app_name TEXT NOT NULL, " +
        "sender TEXT NOT NULL, " +
        "subject TEXT NOT NULL, " +
        "preview TEXT NOT NULL, " +
        "due_day TEXT, " +
        "urgent INTEGER NOT NULL, " +
        "captured_ms INTEGER NOT NULL, " +
        "expires_ms INTEGER NOT NULL, " +
        "dismissed INTEGER NOT NULL DEFAULT 0, " +
        "category TEXT NOT NULL DEFAULT 'GENERAL', " +
        "by_model INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_important_mails_expires ON important_mails(expires_ms)")
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_important_mails_captured ON important_mails(captured_ms DESC)")
    db.execSQL(
      "UPDATE important_mails SET sender = '', subject = '', preview = '', due_day = NULL " +
        "WHERE dismissed != 0 AND (sender != '' OR subject != '' OR preview != '' OR due_day IS NOT NULL)",
    )
  }

  override fun put(record: ImportantMailRecord): Boolean = inTransaction {
    var existingCategory: String? = null
    var existingByModel = false
    val alreadyDismissed = db.prepare(
      "SELECT dismissed, category, by_model FROM important_mails WHERE id = ?",
    ).use { st ->
      st.bindText(1, record.id)
      if (!st.step()) {
        false
      } else {
        existingCategory = st.getText(1)
        existingByModel = st.getLong(2) != 0L
        st.getLong(0) != 0L
      }
    }
    if (alreadyDismissed) return@inTransaction false

    val categoryToStore = if (existingByModel) existingCategory!! else record.category.name
    val byModelToStore = existingByModel || record.classifiedByModel
    val cappedExpires = minOf(record.expiresUtcMs, record.capturedUtcMs + MAX_AGE_MS)
    exec(
      "INSERT OR REPLACE INTO important_mails(" +
        "id, package_name, app_name, sender, subject, preview, due_day, urgent, captured_ms, expires_ms, dismissed, category, by_model" +
        ") VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)",
      listOf(
        record.id,
        record.packageName,
        record.appName,
        record.sender,
        record.subject,
        record.preview,
        record.dueDay,
        record.urgent,
        record.capturedUtcMs,
        cappedExpires,
        categoryToStore,
        byModelToStore,
      ),
    )
    exec(
      "DELETE FROM important_mails WHERE id NOT IN (" +
        "SELECT id FROM important_mails " +
        "ORDER BY CASE WHEN category = 'NEWS' THEN 1 ELSE 0 END ASC, captured_ms DESC, id DESC LIMIT ?)",
      listOf(MAX_KEPT),
    )
    true
  }

  override fun find(id: String): ImportantMailRecord? =
    query(
      "SELECT $COLUMNS FROM important_mails WHERE id = ? AND dismissed = 0",
      listOf(id),
      ::mapRow,
    ).firstOrNull()

  override fun active(nowUtcMs: Long): List<ImportantMailRecord> =
    query(
      "SELECT $COLUMNS FROM important_mails WHERE dismissed = 0 AND expires_ms > ? " +
        "ORDER BY urgent DESC, captured_ms DESC, id DESC",
      listOf(nowUtcMs),
      ::mapRow,
    )

  override fun ofDay(startUtcMs: Long, endUtcMs: Long): List<ImportantMailRecord> =
    query(
      "SELECT $COLUMNS FROM important_mails " +
        "WHERE dismissed = 0 AND captured_ms >= ? AND captured_ms < ? " +
        "ORDER BY urgent DESC, captured_ms DESC, id DESC",
      listOf(startUtcMs, endUtcMs),
      ::mapRow,
    )

  override fun unclassified(limit: Int): List<ImportantMailRecord> {
    if (limit <= 0) return emptyList()
    return query(
      "SELECT $COLUMNS FROM important_mails " +
        "WHERE dismissed = 0 AND by_model = 0 AND category != 'NEWS' " +
        "ORDER BY captured_ms DESC, id DESC LIMIT ?",
      listOf(limit),
      ::mapRow,
    )
  }

  override fun all(): List<ImportantMailRecord> =
    query("SELECT $COLUMNS FROM important_mails WHERE dismissed = 0 ORDER BY captured_ms, id", emptyList(), ::mapRow)

  override fun setCategories(byId: Map<String, MailCategory>) {
    if (byId.isEmpty()) return
    inTransaction {
      for ((id, category) in byId) {
        exec(
          "UPDATE important_mails SET category = ?, by_model = 1 WHERE id = ?",
          listOf(category.name, id),
        )
      }
    }
  }

  override fun dismiss(id: String) = inTransaction {
    exec(
      "UPDATE important_mails SET dismissed = 1, sender = '', subject = '', preview = '', due_day = NULL WHERE id = ?",
      listOf(id),
    )
  }

  override fun purgeExpired(nowUtcMs: Long): Int = inTransaction {
    exec(
      "DELETE FROM important_mails WHERE expires_ms <= ? OR captured_ms <= ?",
      listOf(nowUtcMs, nowUtcMs - MAX_AGE_MS),
    )
    changes().toInt()
  }

  override fun clear() = inTransaction {
    exec("DELETE FROM important_mails", emptyList())
  }

  private fun mapRow(st: SQLiteStatement): ImportantMailRecord {
    val rawCategory = st.getText(10)
    val category = MailCategory.entries.firstOrNull { it.name == rawCategory } ?: MailCategory.GENERAL
    return ImportantMailRecord(
      id = st.getText(0),
      packageName = st.getText(1),
      appName = st.getText(2),
      sender = st.getText(3),
      subject = st.getText(4),
      preview = st.getText(5),
      dueDay = if (st.isNull(6)) null else st.getText(6),
      urgent = st.getLong(7) != 0L,
      capturedUtcMs = st.getLong(8),
      expiresUtcMs = st.getLong(9),
      category = category,
      classifiedByModel = st.getLong(11) != 0L,
    )
  }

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
    const val MAX_KEPT = 200
    const val MAX_AGE_MS = 7L * 86_400_000L
    private const val COLUMNS =
      "id, package_name, app_name, sender, subject, preview, due_day, urgent, captured_ms, expires_ms, category, by_model"
  }
}
