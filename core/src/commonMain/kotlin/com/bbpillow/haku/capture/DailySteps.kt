package com.bbpillow.haku.capture

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/** One local day (`yyyy-MM-dd`) of recorded step count. */
data class DailyStepRecord(val day: String, val steps: Long)

/** Daily step totals derived from one-shot hardware step-counter snapshots. */
interface DailyStepRepository {
  /**
   * Records a cumulative sensor reading taken at [atUtcMs] on [day] (which began at [dayStartUtcMs]); returns the day total.
   * [bootCount]: the counter starts again from zero at each boot.
   */
  fun recordReading(day: String, dayStartUtcMs: Long, atUtcMs: Long, cumulativeSensorSteps: Long, bootCount: Long): Long

  fun forDay(day: String): Long

  fun all(): List<DailyStepRecord>

  /** Retention: drops every day before [day]. */
  fun prune(day: String)

  fun clear()
}

/**
 * SQLite store for daily step totals and the last sensor anchor. Not thread-safe: callers serialize access.
 * Anchoring on the first reading avoids crediting pre-install steps since boot to the first day.
 */
class DailyStepStore(private val db: SQLiteConnection) : DailyStepRepository {
  init {
    db.execSQL("CREATE TABLE IF NOT EXISTS daily_steps(day TEXT PRIMARY KEY, steps INTEGER NOT NULL)")
    db.execSQL("DROP TABLE IF EXISTS step_counter_state") // never released
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS step_counter_anchor(" +
        "id INTEGER PRIMARY KEY, last_day TEXT NOT NULL, last_at INTEGER NOT NULL, last_raw INTEGER NOT NULL, last_boot INTEGER NOT NULL)",
    )
  }

  private class Anchor(val day: String, val atUtcMs: Long, val raw: Long, val boot: Long)

  override fun recordReading(day: String, dayStartUtcMs: Long, atUtcMs: Long, cumulativeSensorSteps: Long, bootCount: Long): Long = inTransaction {
    val raw = cumulativeSensorSteps.coerceAtLeast(0L)
    val last = db.prepare("SELECT last_day, last_at, last_raw, last_boot FROM step_counter_anchor WHERE id = 1").use { st ->
      if (st.step()) Anchor(st.getText(0), st.getLong(1), st.getLong(2), st.getLong(3)) else null
    }
    if (last != null) {
      val delta = if (raw < last.raw || bootCount != last.boot) raw else raw - last.raw
      if (last.day == day || last.atUtcMs >= dayStartUtcMs || atUtcMs <= last.atUtcMs) {
        credit(day, delta)
      } else {
        // ponytail: steps across midnight are shared by clock time, an estimate; hourly readings if it must be exact.
        val today = delta * (atUtcMs - dayStartUtcMs).coerceAtLeast(0L) / (atUtcMs - last.atUtcMs)
        credit(day, today)
        // a longer gap says nothing about which day the rest belongs to, so it is left out
        if (last.atUtcMs >= dayStartUtcMs - DAY_MS) credit(last.day, delta - today)
      }
    }
    run("INSERT OR REPLACE INTO step_counter_anchor(id, last_day, last_at, last_raw, last_boot) VALUES(1, ?, ?, ?, ?)") {
      it.bindText(1, day)
      it.bindLong(2, atUtcMs)
      it.bindLong(3, raw)
      it.bindLong(4, bootCount)
    }
    forDay(day)
  }

  private fun credit(day: String, steps: Long) {
    run("INSERT OR IGNORE INTO daily_steps(day, steps) VALUES(?, 0)") { it.bindText(1, day) }
    run("UPDATE daily_steps SET steps = steps + ? WHERE day = ?") {
      it.bindLong(1, steps)
      it.bindText(2, day)
    }
  }

  override fun forDay(day: String): Long =
    db.prepare("SELECT steps FROM daily_steps WHERE day = ?").use { st ->
      st.bindText(1, day)
      if (st.step()) st.getLong(0) else 0L
    }

  override fun all(): List<DailyStepRecord> =
    db.prepare("SELECT day, steps FROM daily_steps ORDER BY day ASC").use { st ->
      buildList {
        while (st.step()) {
          add(DailyStepRecord(st.getText(0), st.getLong(1)))
        }
      }
    }

  override fun prune(day: String) = run("DELETE FROM daily_steps WHERE day < ?") { it.bindText(1, day) }.let { }

  override fun clear() = inTransaction {
    db.execSQL("DELETE FROM daily_steps")
    db.execSQL("DELETE FROM step_counter_anchor")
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

  private companion object {
    const val DAY_MS = 86_400_000L
  }
}
