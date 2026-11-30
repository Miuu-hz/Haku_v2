package com.bbpillow.haku.surface.widget

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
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
    assertEquals(WidgetBackground.LIGHT, store().get(42).background)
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
