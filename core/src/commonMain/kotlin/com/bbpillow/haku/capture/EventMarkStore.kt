package com.bbpillow.haku.capture

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/** SQLite store for the "done" ticks on calendar activities. Table `event_marks`. Not thread-safe; no logging. */
class EventMarkStore(private val db: SQLiteConnection) : EventMarkRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON")
    db.execSQL("CREATE TABLE IF NOT EXISTS event_marks(event_key TEXT PRIMARY KEY, done_ms INTEGER NULL, updated_ms INTEGER NOT NULL)")
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_event_marks_updated ON event_marks(updated_ms)")
  }

  override fun mark(eventKey: String, nowUtcMs: Long) = put(eventKey, nowUtcMs, nowUtcMs)

  override fun unmark(eventKey: String, nowUtcMs: Long) = put(eventKey, null, nowUtcMs)

  override fun isDone(eventKey: String): Boolean =
    query("SELECT 1 FROM event_marks WHERE event_key = ? AND done_ms IS NOT NULL", listOf(eventKey)) { true }.isNotEmpty()

  // Scans the whole table: rows are kept 30 days, so the table stays small.
  override fun marksBetween(fromUtcMs: Long, toUtcMs: Long): List<EventMarkRecord> =
    query("SELECT event_key, done_ms FROM event_marks ORDER BY event_key", emptyList()) {
      EventMarkRecord(it.getText(0), if (it.isNull(1)) null else it.getLong(1))
    }.filter { r -> EventMarkKey.beginUtcMsOf(r.eventKey)?.let { it in fromUtcMs until toUtcMs } == true }

  override fun deleteOlderThan(cutoffUtcMs: Long): Int = inTransaction {
    exec("DELETE FROM event_marks WHERE updated_ms < ?", listOf(cutoffUtcMs))
    changes().toInt()
  }

  override fun clear() = inTransaction {
    exec("DELETE FROM event_marks", emptyList())
  }

  private fun put(eventKey: String, doneUtcMs: Long?, nowUtcMs: Long) {
    exec(
      "INSERT OR REPLACE INTO event_marks(event_key, done_ms, updated_ms) VALUES(?, ?, ?)",
      listOf(eventKey, doneUtcMs, nowUtcMs),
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
      else -> st.bindText(i + 1, a.toString())
    }
  }
}
