package com.bbpillow.haku.capture

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EventMarkStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun store() = EventMarkStore(BundledSQLiteDriver().open(":memory:").also(opened::add))

  @Test fun keyIsEventIdColonBeginMs() {
    val key = EventMarkKey.of("cal-7", 1_790_000_000_000L)
    assertEquals("cal-7:1790000000000", key)
    assertEquals(1_790_000_000_000L, EventMarkKey.beginUtcMsOf(key))
    assertEquals(null, EventMarkKey.beginUtcMsOf("cal-7"))
  }

  @Test fun markUnmarkAndIsDone() {
    val s = store()
    val key = EventMarkKey.of("cal-1", 1_000L)
    assertFalse(s.isDone(key))

    s.mark(key, nowUtcMs = 10L)
    assertTrue(s.isDone(key))

    s.unmark(key, nowUtcMs = 11L)
    assertFalse(s.isDone(key))
    assertEquals(listOf(EventMarkRecord(key, null)), s.marksBetween(0L, 2_000L), "an unticked mark is still listed, with no time")
  }

  @Test fun marksBetweenFiltersByBeginTime() {
    val s = store()
    s.mark(EventMarkKey.of("cal-1", 1_000L), 10L)
    s.mark(EventMarkKey.of("cal-2", 5_000L), 10L)
    s.mark(EventMarkKey.of("cal-3", 9_000L), 10L)

    val inRange = s.marksBetween(fromUtcMs = 0L, toUtcMs = 6_000L).map { it.eventKey }

    assertEquals(listOf("cal-1:1000", "cal-2:5000"), inRange)
  }

  @Test fun deleteOlderThanDropsOnlyStaleRows() {
    val s = store()
    val old = EventMarkKey.of("cal-old", 1_000L)
    val recent = EventMarkKey.of("cal-new", 1_000L)
    s.mark(old, nowUtcMs = 100L)
    s.mark(recent, nowUtcMs = 500L)

    assertEquals(1, s.deleteOlderThan(cutoffUtcMs = 300L))

    assertFalse(s.isDone(old))
    assertTrue(s.isDone(recent))
  }

  @Test fun clearRemovesAllMarks() {
    val s = store()
    s.mark(EventMarkKey.of("cal-1", 1_000L), 10L)
    s.clear()
    assertTrue(s.marksBetween(0L, Long.MAX_VALUE).isEmpty())
  }
}
