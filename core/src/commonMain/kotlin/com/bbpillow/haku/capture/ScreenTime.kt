package com.bbpillow.haku.capture

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/** Coarse app categories for opt-in screen time; per-app packages are never stored. */
enum class ScreenTimeCategory { SOCIAL, WORK, MEDIA, GAMES, NEWS, MAPS, OTHER }

/** Total foreground duration for one category on one local [day]. */
data class ScreenTimeTotalRecord(
  val day: String,
  val category: ScreenTimeCategory,
  val durationMs: Long,
)

/** Category-only screen time store (P2.5). */
interface ScreenTimeRepository {
  fun replaceDay(day: String, totals: List<ScreenTimeTotalRecord>)

  fun forDay(day: String): List<ScreenTimeTotalRecord>

  fun all(): List<ScreenTimeTotalRecord>

  fun clear()
}

/** SQLite store for daily screen-time category totals. Not thread-safe: callers serialize access. */
class ScreenTimeStore(private val db: SQLiteConnection) : ScreenTimeRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS screen_time(" +
        "day TEXT NOT NULL, category TEXT NOT NULL, duration_ms INTEGER NOT NULL, PRIMARY KEY(day, category))",
    )
  }

  override fun replaceDay(day: String, totals: List<ScreenTimeTotalRecord>) = inTransaction {
    run("DELETE FROM screen_time WHERE day = ?") { it.bindText(1, day) }
    totals
      .filter { it.durationMs > 0L }
      .groupBy { it.category }
      .forEach { (category, rows) ->
        run("INSERT INTO screen_time(day, category, duration_ms) VALUES(?, ?, ?)") {
          it.bindText(1, day)
          it.bindText(2, category.name)
          it.bindLong(3, rows.sumOf { r -> r.durationMs })
        }
      }
  }

  override fun forDay(day: String): List<ScreenTimeTotalRecord> =
    db.prepare("SELECT day, category, duration_ms FROM screen_time WHERE day = ? ORDER BY duration_ms DESC, category ASC").use { st ->
      st.bindText(1, day)
      buildList {
        while (st.step()) {
          val category = ScreenTimeCategory.entries.firstOrNull { it.name == st.getText(1) } ?: continue
          add(ScreenTimeTotalRecord(st.getText(0), category, st.getLong(2)))
        }
      }
    }

  override fun all(): List<ScreenTimeTotalRecord> =
    db.prepare("SELECT day, category, duration_ms FROM screen_time ORDER BY day ASC, duration_ms DESC, category ASC").use { st ->
      buildList {
        while (st.step()) {
          val category = ScreenTimeCategory.entries.firstOrNull { it.name == st.getText(1) } ?: continue
          add(ScreenTimeTotalRecord(st.getText(0), category, st.getLong(2)))
        }
      }
    }

  override fun clear() = inTransaction {
    db.execSQL("DELETE FROM screen_time")
  }

  private fun run(sql: String, bind: (SQLiteStatement) -> Unit) = db.prepare(sql).use { bind(it); it.step() }

  private fun <T> inTransaction(block: () -> T): T {
    db.execSQL("BEGIN")
    try {
      return block().also { db.execSQL("COMMIT") }
    } catch (e: Throwable) {
      db.execSQL("ROLLBACK")
      throw e
    }
  }
}
