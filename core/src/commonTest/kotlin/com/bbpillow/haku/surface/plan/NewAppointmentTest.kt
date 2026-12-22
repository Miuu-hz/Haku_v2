package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.memory.MemoryFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewAppointmentTest {
  private val tz = 7 * 60 // UTC+7
  private val today = "2026-12-22"
  private val otherDay = "2026-12-23"

  @Test
  fun defaultDayUsesTodayWhenVisibleElseMonday() {
    val currentWeek = listOf("2026-12-21", "2026-12-22", "2026-12-23", "2026-12-24", "2026-12-25", "2026-12-26", "2026-12-27")
    val nextWeek = listOf("2026-12-28", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02", "2027-01-03")
    assertEquals(today, NewAppointment.defaultDay(currentWeek, today))
    assertEquals("2026-12-28", NewAppointment.defaultDay(nextWeek, today))
    assertEquals(today, NewAppointment.defaultDay(emptyList(), today))
  }

  @Test
  fun defaultTimesForTodayAndOtherDay() {
    val midHourUtc = requireNotNull(MemoryFormat.parseUtc("2026-12-22T03:25:00.000Z")) // 10:25 +07:00
    assertEquals(11 * 60 to 12 * 60, NewAppointment.defaultTimes(today, today, midHourUtc, tz))

    val exactHourUtc = requireNotNull(MemoryFormat.parseUtc("2026-12-22T03:00:00.000Z")) // 10:00 +07:00
    assertEquals(11 * 60 to 12 * 60, NewAppointment.defaultTimes(today, today, exactHourUtc, tz))

    val late22Utc = requireNotNull(MemoryFormat.parseUtc("2026-12-22T15:30:00.000Z")) // 22:30 +07:00
    assertEquals(23 * 60 to 24 * 60, NewAppointment.defaultTimes(today, today, late22Utc, tz))

    val past23Utc = requireNotNull(MemoryFormat.parseUtc("2026-12-22T16:15:00.000Z")) // 23:15 +07:00
    assertEquals(23 * 60 to 24 * 60, NewAppointment.defaultTimes(today, today, past23Utc, tz))
    val lateDraft = NewAppointment.defaultDraft(today, today, past23Utc, tz).copy(title = "ดึก")
    assertTrue(NewAppointment.canSave(lateDraft))

    assertEquals(9 * 60 to 10 * 60, NewAppointment.defaultTimes(otherDay, today, midHourUtc, tz))
  }

  @Test
  fun moveStartKeepsDurationAndClampsEndToMidnight() {
    val ninetyMin = NewAppointmentDraft(
      title = "ประชุม",
      day = today,
      startMinute = 9 * 60,
      endMinute = 10 * 60 + 30,
    )
    val moved = NewAppointment.moveStart(ninetyMin, 14 * 60)
    assertEquals(14 * 60, moved.startMinute)
    assertEquals(15 * 60 + 30, moved.endMinute)

    val nearMidnight = NewAppointment.moveStart(ninetyMin, 23 * 60)
    assertEquals(23 * 60, nearMidnight.startMinute)
    assertEquals(24 * 60, nearMidnight.endMinute)

    val invalidPrior = ninetyMin.copy(startMinute = 12 * 60, endMinute = 11 * 60)
    val recovered = NewAppointment.moveStart(invalidPrior, 13 * 60)
    assertEquals(13 * 60, recovered.startMinute)
    assertEquals(14 * 60, recovered.endMinute)
  }

  @Test
  fun canSaveValidatesTitleAndTimeRange() {
    val valid = NewAppointmentDraft(
      title = "หาหมอ",
      day = today,
      startMinute = 10 * 60,
      endMinute = 11 * 60,
    )
    assertTrue(NewAppointment.canSave(valid))
    assertFalse(NewAppointment.canSave(valid.copy(title = "")))
    assertFalse(NewAppointment.canSave(valid.copy(title = "   ")))
    assertFalse(NewAppointment.canSave(valid.copy(endMinute = 10 * 60)))
    assertFalse(NewAppointment.canSave(valid.copy(endMinute = 9 * 60)))
    assertTrue(NewAppointment.canSave(valid.copy(allDay = true, endMinute = 9 * 60)))
  }

  @Test
  fun toUtcRangeConvertsTimedAndAllDayWithPlusSevenOffset() {
    val timed = NewAppointmentDraft(
      title = "ประชุม",
      day = today,
      allDay = false,
      startMinute = 9 * 60,
      endMinute = 10 * 60,
    )
    val timedRange = assertNotNull(NewAppointment.toUtcRange(timed, tz))
    assertEquals(MemoryFormat.parseUtc("2026-12-22T02:00:00.000Z"), timedRange.startUtcMs)
    assertEquals(MemoryFormat.parseUtc("2026-12-22T03:00:00.000Z"), timedRange.endUtcMs)

    val midnightEnd = timed.copy(startMinute = 23 * 60, endMinute = 24 * 60)
    val midnightRange = assertNotNull(NewAppointment.toUtcRange(midnightEnd, tz))
    assertEquals(MemoryFormat.parseUtc("2026-12-22T16:00:00.000Z"), midnightRange.startUtcMs)
    assertEquals(MemoryFormat.parseUtc("2026-12-22T17:00:00.000Z"), midnightRange.endUtcMs)

    val allDay = timed.copy(allDay = true)
    val allDayRange = assertNotNull(NewAppointment.toUtcRange(allDay, tz))
    assertEquals(MemoryFormat.parseUtc("2026-12-21T17:00:00.000Z"), allDayRange.startUtcMs)
    assertEquals(MemoryFormat.parseUtc("2026-12-22T17:00:00.000Z"), allDayRange.endUtcMs)

    assertNull(NewAppointment.toUtcRange(timed.copy(endMinute = 9 * 60), tz))
  }

  @Test
  fun formatMinuteHandlesMidnight() {
    assertEquals("00:00", NewAppointment.formatMinute(0))
    assertEquals("09:00", NewAppointment.formatMinute(9 * 60))
    assertEquals("24:00", NewAppointment.formatMinute(24 * 60))
  }
}
