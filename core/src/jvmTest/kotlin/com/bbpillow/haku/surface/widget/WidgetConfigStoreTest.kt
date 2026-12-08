package com.bbpillow.haku.surface.widget

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class WidgetConfigStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun store() = WidgetConfigStore(BundledSQLiteDriver().open(":memory:").also(opened::add))

  @Test fun unknownWidgetGetsDefaults() {
    assertEquals(WidgetConfigRecord(widgetId = 42), store().get(42))
    assertEquals("URGENT,IMPORTANT", store().get(42).fields)
    assertEquals(60, store().get(42).opacityPct)
    assertEquals(WidgetBackground.SYSTEM, store().get(42).background)
  }

  @Test fun unknownBackgroundReadsAsSystem() {
    val db = BundledSQLiteDriver().open(":memory:").also(opened::add)
    val s = WidgetConfigStore(db)
    db.execSQL("INSERT INTO widget_configs(widget_id, background) VALUES(9, 'LEGACY')")
    assertEquals(WidgetBackground.SYSTEM, s.get(9).background)
  }

  @Test fun oldTableWithBackgroundCheckKeepsRowsAndAcceptsSystem() {
    val db = BundledSQLiteDriver().open(":memory:").also(opened::add)
    db.execSQL(
      "CREATE TABLE widget_configs(widget_id INTEGER PRIMARY KEY, fields TEXT NOT NULL DEFAULT 'URGENT,IMPORTANT', " +
        "background TEXT NOT NULL DEFAULT 'LIGHT' CHECK(background IN ('LIGHT','DARK','TRANSPARENT')), " +
        "opacity_pct INTEGER NOT NULL DEFAULT 60 CHECK(opacity_pct BETWEEN 0 AND 100), show_when_locked INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL("INSERT INTO widget_configs VALUES(5, 'WORK', 'DARK', 85, 1)")
    val s = WidgetConfigStore(db)
    assertEquals(WidgetConfigRecord(5, "WORK", WidgetBackground.DARK, 85, true), s.get(5))
    s.put(WidgetConfigRecord(6, background = WidgetBackground.SYSTEM))
    assertEquals(WidgetBackground.SYSTEM, s.get(6).background)
    assertEquals(WidgetBackground.SYSTEM, WidgetConfigStore(db).get(6).background) // reopening does not migrate again
  }

  @Test fun putThenGetRoundTrips() {
    val s = store()
    val saved = WidgetConfigRecord(7, fields = "URGENT,IMPORTANT,WORK,FAMILY", background = WidgetBackground.DARK, opacityPct = 85, showWhenLocked = true)
    s.put(saved)
    assertEquals(saved, s.get(7))
  }

  @Test fun putReplacesAndDeleteRestoresDefaults() {
    val s = store()
    s.put(WidgetConfigRecord(7, background = WidgetBackground.TRANSPARENT))
    s.put(WidgetConfigRecord(7, background = WidgetBackground.DARK))
    assertEquals(WidgetBackground.DARK, s.get(7).background)

    s.delete(7)
    assertEquals(WidgetConfigRecord(7), s.get(7))
  }

  @Test fun clearRestoresDefaultsForEveryWidget() {
    val s = store()
    s.put(WidgetConfigRecord(1, opacityPct = 10))
    s.put(WidgetConfigRecord(2, opacityPct = 20))
    s.clear()
    assertEquals(WidgetConfigRecord(1), s.get(1))
    assertEquals(WidgetConfigRecord(2), s.get(2))
  }

  @Test fun opacityOutsideZeroToHundredIsRejected() {
    assertFails { WidgetConfigRecord(1, opacityPct = 101) }
    assertFails { WidgetConfigRecord(1, opacityPct = -1) }
  }
}
