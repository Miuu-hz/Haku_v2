package com.bbpillow.haku.surface.plan

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

enum class AppointmentImportance { URGENT, IMPORTANT, NORMAL }

/** SQL lives in [AppointmentImportanceStore]; [clear] is called by ForgetEverything. */
interface AppointmentImportanceRepository {
  fun set(eventKey: String, importance: AppointmentImportance)
  fun get(eventKey: String): AppointmentImportance?
  fun all(): Map<String, AppointmentImportance>
  fun clear()
}

/**
 * SQLite store for user-selected importance of device-calendar appointments.
 * Table `appointment_importance`. Setting [AppointmentImportance.NORMAL] deletes the row.
 * Not thread-safe: callers serialize access on the DB dispatcher.
 * No logging.
 */
class AppointmentImportanceStore(private val db: SQLiteConnection) : AppointmentImportanceRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS appointment_importance(" +
        "event_key TEXT PRIMARY KEY, " +
        "importance TEXT NOT NULL)",
    )
  }

  override fun set(eventKey: String, importance: AppointmentImportance) {
    if (importance == AppointmentImportance.NORMAL) {
      db.prepare("DELETE FROM appointment_importance WHERE event_key = ?").use { st ->
        st.bindText(1, eventKey)
        st.step()
      }
      return
    }
    db.prepare("INSERT OR REPLACE INTO appointment_importance(event_key, importance) VALUES(?, ?)").use { st ->
      st.bindText(1, eventKey)
      st.bindText(2, importance.name)
      st.step()
    }
  }

  override fun get(eventKey: String): AppointmentImportance? =
    db.prepare("SELECT importance FROM appointment_importance WHERE event_key = ?").use { st ->
      st.bindText(1, eventKey)
      if (!st.step()) return@use null
      val raw = st.getText(0)
      AppointmentImportance.entries.firstOrNull { it.name == raw }
    }

  override fun all(): Map<String, AppointmentImportance> =
    db.prepare("SELECT event_key, importance FROM appointment_importance").use { st ->
      buildMap {
        while (st.step()) {
          val key = st.getText(0)
          val raw = st.getText(1)
          val value = AppointmentImportance.entries.firstOrNull { it.name == raw }
          if (value != null && value != AppointmentImportance.NORMAL) {
            put(key, value)
          }
        }
      }
    }

  override fun clear() {
    db.execSQL("DELETE FROM appointment_importance")
  }
}
