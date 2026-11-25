package com.bbpillow.haku.capture

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/** Daily step totals derived from one-shot hardware step-counter snapshots. */
interface DailyStepRepository {
  /** Records a cumulative sensor reading for [day], handling reboots and midnight rollovers, and returns the day total. */
  fun recordReading(day: String, cumulativeSensorSteps: Long, bootCountOrUptimeMs: Long): Long

  fun forDay(day: String): Long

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
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS step_counter_state(" +
        "id INTEGER PRIMARY KEY, last_day TEXT NOT NULL, last_raw INTEGER NOT NULL, last_boot INTEGER NOT NULL)",
    )
  }

  override fun recordReading(day: String, cumulativeSensorSteps: Long, bootCountOrUptimeMs: Long): Long = inTransaction {
    val raw = cumulativeSensorSteps.coerceAtLeast(0L)
    val state = db.prepare("SELECT last_raw, last_boot FROM step_counter_state WHERE id = 1").use { st ->
      if (st.step()) st.getLong(0) to st.getLong(1) else null
    }
    val delta = if (state == null) {
      0L
    } else {
      val (lastRaw, lastBoot) = state
      // A smaller raw count or smaller uptime means the device rebooted since the previous reading.
      if (raw < lastRaw || bootCountOrUptimeMs < lastBoot) raw else raw - lastRaw
    }
    run("INSERT OR REPLACE INTO step_counter_state(id, last_day, last_raw, last_boot) VALUES(1, ?, ?, ?)") {
      it.bindText(1, day)
      it.bindLong(2, raw)
      it.bindLong(3, bootCountOrUptimeMs)
    }
    val updated = forDay(day) + delta
    run("INSERT OR REPLACE INTO daily_steps(day, steps) VALUES(?, ?)") {
      it.bindText(1, day)
      it.bindLong(2, updated)
    }
    updated
  }

  override fun forDay(day: String): Long =
    db.prepare("SELECT steps FROM daily_steps WHERE day = ?").use { st ->
      st.bindText(1, day)
      if (st.step()) st.getLong(0) else 0L
    }

  override fun prune(day: String) = run("DELETE FROM daily_steps WHERE day < ?") { it.bindText(1, day) }.let { }

  override fun clear() = inTransaction {
    db.execSQL("DELETE FROM daily_steps")
    db.execSQL("DELETE FROM step_counter_state")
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
