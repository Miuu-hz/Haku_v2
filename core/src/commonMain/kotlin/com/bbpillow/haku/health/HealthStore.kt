package com.bbpillow.haku.health

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/**
 * SQLite store for PDPA s.26 health consents (`health_consent`) and daily metrics (`health_daily`).
 * All types start OFF; revoking a type immediately NULLs its column and drops empty rows.
 * Not thread-safe: callers serialize access on the DB dispatcher. Holds sensitive data: zero logging.
 */
class HealthStore(private val db: SQLiteConnection) : HealthRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON")
    db.execSQL("CREATE TABLE IF NOT EXISTS health_consent(type TEXT PRIMARY KEY, granted INTEGER NOT NULL)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS health_daily(" +
        "day TEXT PRIMARY KEY, " +
        "sleep_minutes INTEGER, " +
        "steps INTEGER, " +
        "resting_hr_bpm REAL)",
    )
  }

  override fun consent(): Set<HealthDataType> = db.prepare("SELECT type FROM health_consent WHERE granted = 1").use { st ->
    buildSet {
      while (st.step()) {
        // Ignore types removed in later versions rather than crashing on read.
        HealthDataType.entries.firstOrNull { it.name == st.getText(0) }?.let(::add)
      }
    }
  }

  override fun setConsent(type: HealthDataType, granted: Boolean): Unit = inTransaction {
    if (granted) {
      exec("INSERT OR REPLACE INTO health_consent(type, granted) VALUES(?, 1)") { it.bindText(1, type.name) }
    } else {
      exec("DELETE FROM health_consent WHERE type = ?") { it.bindText(1, type.name) }
      val column = columnOf(type)
      db.execSQL("UPDATE health_daily SET $column = NULL")
      db.execSQL(
        "DELETE FROM health_daily WHERE sleep_minutes IS NULL AND steps IS NULL AND resting_hr_bpm IS NULL",
      )
    }
  }

  override fun upsert(record: DailyHealthRecord) {
    require(DAY_PATTERN.matches(record.day)) { "invalid day format: ${record.day}" }
    val active = consent()
    val sleep = record.sleepMinutes?.takeIf { HealthDataType.SLEEP in active }
    val steps = record.steps?.takeIf { HealthDataType.STEPS in active }
    val hr = record.restingHrBpm?.takeIf { HealthDataType.RESTING_HR in active }

    inTransaction {
      if (sleep == null && steps == null && hr == null) return@inTransaction
      // a missing value is "not read", never "erase": a failed read or an older sync must not wipe another type
      exec(
        "INSERT INTO health_daily(day, sleep_minutes, steps, resting_hr_bpm) VALUES(?, ?, ?, ?) ON CONFLICT(day) DO UPDATE SET " +
          "sleep_minutes = COALESCE(excluded.sleep_minutes, sleep_minutes), steps = COALESCE(excluded.steps, steps), " +
          "resting_hr_bpm = COALESCE(excluded.resting_hr_bpm, resting_hr_bpm)",
      ) { st ->
        st.bindText(1, record.day)
        if (sleep == null) st.bindNull(2) else st.bindLong(2, sleep.toLong())
        if (steps == null) st.bindNull(3) else st.bindLong(3, steps)
        if (hr == null) st.bindNull(4) else st.bindDouble(4, hr)
      }
    }
  }

  override fun range(fromDay: String, toDay: String): List<DailyHealthRecord> =
    db.prepare(
      "SELECT day, sleep_minutes, steps, resting_hr_bpm FROM health_daily " +
        "WHERE day >= ? AND day <= ? ORDER BY day ASC",
    ).use { st ->
      st.bindText(1, fromDay)
      st.bindText(2, toDay)
      buildList {
        while (st.step()) {
          add(
            DailyHealthRecord(
              day = st.getText(0),
              sleepMinutes = if (st.isNull(1)) null else st.getLong(1).toInt(),
              steps = if (st.isNull(2)) null else st.getLong(2),
              restingHrBpm = if (st.isNull(3)) null else st.getDouble(3),
            ),
          )
        }
      }
    }

  override fun prune(day: String) = exec("DELETE FROM health_daily WHERE day < ?") { it.bindText(1, day) }.let { }

  override fun clear() = inTransaction {
    db.execSQL("DELETE FROM health_daily")
    db.execSQL("DELETE FROM health_consent")
  }

  private fun columnOf(type: HealthDataType): String = when (type) {
    HealthDataType.SLEEP -> "sleep_minutes"
    HealthDataType.STEPS -> "steps"
    HealthDataType.RESTING_HR -> "resting_hr_bpm"
  }

  private fun exec(sql: String, bind: (SQLiteStatement) -> Unit) = db.prepare(sql).use {
    bind(it)
    it.step()
  }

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
    val DAY_PATTERN = Regex("""\d{4}-\d{2}-\d{2}""")
  }
}
