package com.bbpillow.haku.surface.plan

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** One link between a device-calendar appointment key and a delegated invite task, with optional email. */
data class AppointmentInviteRecord(val eventKey: String, val taskId: String, val email: String? = null)

/** SQL lives in [AppointmentInviteStore]; [clear] is called by ForgetEverything. */
interface AppointmentInviteRepository {
  fun add(eventKey: String, taskId: String, email: String? = null)
  fun taskIdsFor(eventKey: String): List<String>
  fun emailFor(taskId: String): String?
  fun all(): List<AppointmentInviteRecord>
  fun clear()
}

/**
 * SQLite store linking device-calendar appointment event keys to delegated invite task IDs.
 * Table `appointment_invites`. Not thread-safe: callers serialize access on the DB dispatcher.
 * No logging.
 */
class AppointmentInviteStore(private val db: SQLiteConnection) : AppointmentInviteRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS appointment_invites(" +
        "event_key TEXT NOT NULL, " +
        "task_id TEXT NOT NULL, " +
        "email TEXT NULL, " +
        "PRIMARY KEY(event_key, task_id))",
    )
    migrateColumns()
  }

  private fun migrateColumns() {
    val existing = db.prepare("PRAGMA table_info(appointment_invites)").use { st ->
      buildSet {
        while (st.step()) add(st.getText(1))
      }
    }
    if ("email" !in existing) {
      db.execSQL("ALTER TABLE appointment_invites ADD COLUMN email TEXT NULL")
    }
  }

  override fun add(eventKey: String, taskId: String, email: String?) {
    val cleanEmail = email?.trim()?.takeIf { it.isNotEmpty() }
    db.prepare(
      "INSERT INTO appointment_invites(event_key, task_id, email) VALUES(?, ?, ?) " +
        "ON CONFLICT(event_key, task_id) DO UPDATE SET email = COALESCE(excluded.email, appointment_invites.email)",
    ).use { st ->
      st.bindText(1, eventKey)
      st.bindText(2, taskId)
      if (cleanEmail != null) st.bindText(3, cleanEmail) else st.bindNull(3)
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

  override fun emailFor(taskId: String): String? =
    db.prepare("SELECT email FROM appointment_invites WHERE task_id = ? AND email IS NOT NULL LIMIT 1").use { st ->
      st.bindText(1, taskId)
      if (st.step()) st.getText(0).takeIf { it.isNotBlank() } else null
    }

  override fun all(): List<AppointmentInviteRecord> =
    db.prepare("SELECT event_key, task_id, email FROM appointment_invites ORDER BY rowid ASC").use { st ->
      buildList {
        while (st.step()) {
          val email = if (st.isNull(2)) null else st.getText(2).takeIf { it.isNotBlank() }
          add(AppointmentInviteRecord(st.getText(0), st.getText(1), email))
        }
      }
    }

  override fun clear() {
    db.execSQL("DELETE FROM appointment_invites")
  }
}
