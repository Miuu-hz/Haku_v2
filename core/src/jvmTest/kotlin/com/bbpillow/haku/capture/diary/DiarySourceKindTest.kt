package com.bbpillow.haku.capture.diary

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DiarySourceKindTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun db() = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private fun sourceOf(db: SQLiteConnection, lineId: String): String =
    db.prepare("SELECT source_kind FROM diary_lines WHERE id = ?").use { st ->
      st.bindText(1, lineId)
      st.step()
      st.getText(0)
    }

  @Test fun defaultWriteIsUnknownAndKnownSourceIsKept() {
    val db = db()
    val s = DiaryLedgerStore(db)
    s.recordWritten("dl-1", "2026-12-01", "r1", "T")
    s.recordWritten("dl-2", "2026-12-01", "r2", "T", DiarySourceKind.CALENDAR)

    assertEquals("UNKNOWN", sourceOf(db, "dl-1"))
    assertEquals("CALENDAR", sourceOf(db, "dl-2"))
  }

  @Test fun oldTableGainsSourceKindAndKeepsRowsAsUnknown() {
    val db = db()
    db.prepare("CREATE TABLE diary_lines(id TEXT PRIMARY KEY, memory_day TEXT NOT NULL, record_id TEXT NOT NULL, deleted INTEGER NOT NULL, type_key TEXT NOT NULL DEFAULT '')")
      .use { it.step() }
    db.prepare("INSERT INTO diary_lines VALUES('old-1', '2026-11-02', 'r9', 0, 'DEPART')").use { it.step() }

    val s = DiaryLedgerStore(db)

    assertEquals("UNKNOWN", sourceOf(db, "old-1"))
    assertEquals(DiaryLedgerEntry("old-1", "2026-11-02", "r9", false), s.find("old-1"))
  }
}
