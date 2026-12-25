package com.bbpillow.haku.surface.plan

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** One link between a device-calendar appointment key and its MEETING note page. */
data class AppointmentNoteRecord(val eventKey: String, val pageId: String)

/** SQL lives in [AppointmentNoteStore]; [clear] is called by ForgetEverything. */
interface AppointmentNoteRepository {
  fun pageIdFor(eventKey: String): String?
  fun all(): List<AppointmentNoteRecord>
  fun link(eventKey: String, pageId: String)
  fun unlink(eventKey: String)
  fun clear()
}

/**
 * SQLite store linking device-calendar appointment event keys to Haku note page IDs (`PageKind.MEETING`).
 * Table `appointment_notes`. Not thread-safe: callers serialize access on the DB dispatcher.
 * No logging.
 */
class AppointmentNoteStore(private val db: SQLiteConnection) : AppointmentNoteRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS appointment_notes(" +
        "event_key TEXT PRIMARY KEY, " +
        "page_id TEXT NOT NULL)",
    )
  }

  override fun pageIdFor(eventKey: String): String? =
    db.prepare("SELECT page_id FROM appointment_notes WHERE event_key = ? LIMIT 1").use { st ->
      st.bindText(1, eventKey)
      if (st.step()) st.getText(0).takeIf { it.isNotBlank() } else null
    }

  override fun all(): List<AppointmentNoteRecord> =
    db.prepare("SELECT event_key, page_id FROM appointment_notes ORDER BY rowid ASC").use { st ->
      buildList {
        while (st.step()) {
          add(AppointmentNoteRecord(st.getText(0), st.getText(1)))
        }
      }
    }

  override fun link(eventKey: String, pageId: String) {
    db.prepare("INSERT OR REPLACE INTO appointment_notes(event_key, page_id) VALUES(?, ?)").use { st ->
      st.bindText(1, eventKey)
      st.bindText(2, pageId)
      st.step()
    }
  }

  override fun unlink(eventKey: String) {
    db.prepare("DELETE FROM appointment_notes WHERE event_key = ?").use { st ->
      st.bindText(1, eventKey)
      st.step()
    }
  }

  override fun clear() {
    db.execSQL("DELETE FROM appointment_notes")
  }
}
