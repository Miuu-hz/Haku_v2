package com.bbpillow.haku.thinking.prep

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** SQL lives in [SuggestionSnoozeStore]; [clear] is called by ForgetEverything. */
interface SuggestionSnoozeRepository {
  fun snooze(key: String, untilUtcMs: Long)
  fun activeKeys(nowUtcMs: Long): Set<String>
  fun clear()
}

/**
 * SQLite store for snoozed free-time suggestions. Table `suggestion_snoozes`.
 * Not thread-safe: callers serialize access on the DB dispatcher.
 * No logging.
 */
class SuggestionSnoozeStore(private val db: SQLiteConnection) : SuggestionSnoozeRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS suggestion_snoozes(" +
        "key TEXT PRIMARY KEY, " +
        "until_ms INTEGER NOT NULL)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_suggestion_snoozes_until_ms ON suggestion_snoozes(until_ms)")
  }

  override fun snooze(key: String, untilUtcMs: Long) {
    db.prepare("INSERT OR REPLACE INTO suggestion_snoozes(key, until_ms) VALUES(?, ?)").use { st ->
      st.bindText(1, key)
      st.bindLong(2, untilUtcMs)
      st.step()
    }
  }

  override fun activeKeys(nowUtcMs: Long): Set<String> =
    db.prepare("SELECT key FROM suggestion_snoozes WHERE until_ms > ?").use { st ->
      st.bindLong(1, nowUtcMs)
      buildSet { while (st.step()) add(st.getText(0)) }
    }

  override fun clear() {
    db.execSQL("DELETE FROM suggestion_snoozes")
  }

  companion object {
    const val SNOOZE_DAYS = 7L
    const val DEFAULT_SNOOZE_MS = SNOOZE_DAYS * 86_400_000L
    const val OFFER_DEDUPE_PREFIX = "suggestion:"
  }
}
