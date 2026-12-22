package com.bbpillow.haku.surface.plan

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** SQL lives in [AppointmentInviteStore]; [clear] is called by ForgetEverything. */
interface AppointmentInviteRepository {
  fun add(eventKey: String, taskId: String)
  fun taskIdsFor(eventKey: String): List<String>
  fun clear()
}

/**
 * SQLite store linking device-calendar appointment event keys to delegated invite task IDs.
 * Table `appointment_invites`. Not thread-safe: callers serialize access on the DB dispatcher.
 * No logging.
 */
class AppointmentInviteStore(private val db: SQLiteConnection) : AppointmentInviteRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS appointment_invites(" +
        "event_key TEXT NOT NULL, " +
        "task_id TEXT NOT NULL, " +
        "PRIMARY KEY(event_key, task_id))",
    )
  }

  override fun add(eventKey: String, taskId: String) {
    db.prepare("INSERT OR IGNORE INTO appointment_invites(event_key, task_id) VALUES(?, ?)").use { st ->
      st.bindText(1, eventKey)
      st.bindText(2, taskId)
      st.step()
    }
  }

  override fun taskIdsFor(eventKey: String): List<String> =
    db.prepare("SELECT task_id FROM appointment_invites WHERE event_key = ? ORDER BY rowid ASC").use { st ->
      st.bindText(1, eventKey)
      buildList {
        while (st.step()) {
          add(st.getText(0))
        }
      }
    }

  override fun clear() {
    db.execSQL("DELETE FROM appointment_invites")
  }
}
