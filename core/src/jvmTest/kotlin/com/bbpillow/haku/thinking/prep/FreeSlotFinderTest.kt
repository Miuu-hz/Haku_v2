package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.capture.CalendarRowInput as CaptureCalendarRowInput
import com.bbpillow.haku.memory.MemoryFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FreeSlotFinderTest {
  private val tz = 420 // Asia/Bangkok UTC+7
  private val day = "2026-12-21"

  private fun utc(iso: String): Long = requireNotNull(MemoryFormat.parseUtc(iso))
  private fun bangkokUtc(targetDay: String, hhmm: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${targetDay}T$hhmm:00.000Z")) - tz * 60_000L

  private fun offer(
    id: String,
    startUtcMs: Long,
    endUtcMs: Long,
    allDay: Boolean = false,
  ) = PendingOfferRecord(
    id = id,
    dedupeKey = "dedupe-$id",
    title = "นัด $id",
    detail = "รายละเอียด $id",
    startUtcMs = startUtcMs,
    endUtcMs = endUtcMs,
    allDay = allDay,
    origin = ActionOrigin.NOTIFICATION_RULE,
    appName = "LINE",
    warning = null,
    createdUtcMs = startUtcMs - 3_600_000L,
    expiresUtcMs = endUtcMs,
  )

  @Test fun noEventsProducesFullWorkingWindowAndFreeDay() {
    // Arrange
    val busy = emptyList<Pair<Long, Long>>()

    // Act
    val result = FreeSlotFinder.find(day = day, busy = busy, tzOffsetMinutes = tz)

    // Assert
    assertTrue(result.isFreeDay)
    assertFalse(result.hasAppointments)
    assertEquals(listOf(FreeSlot(day, 9 * 60, 18 * 60)), result.slots)
    assertEquals(9 * 60, result.slots.single().minutes)
  }

  @Test fun eventsAt10To11And13To17LeaveOnly11To13Slot() {
    // Arrange
    val busy = listOf(
      bangkokUtc(day, "10:00") to bangkokUtc(day, "11:00"),
      bangkokUtc(day, "13:00") to bangkokUtc(day, "17:00"),
    )

    // Act
    val result = FreeSlotFinder.find(day = day, busy = busy, tzOffsetMinutes = tz)

    // Assert
    assertTrue(result.hasAppointments)
    assertFalse(result.isFreeDay)
    assertEquals(listOf(FreeSlot(day, 11 * 60, 13 * 60)), result.slots)
    assertEquals(120, result.slots.single().minutes)
  }

  @Test fun gapOf1Hour59MinutesIsIgnored() {
    // Arrange: 11:00 to 12:59 is 119 minutes (< 120 default minGapMinutes)
    val busy = listOf(
      bangkokUtc(day, "09:00") to bangkokUtc(day, "11:00"),
      bangkokUtc(day, "12:59") to bangkokUtc(day, "18:00"),
    )

    // Act
    val result = FreeSlotFinder.find(day = day, busy = busy, tzOffsetMinutes = tz)

    // Assert
    assertTrue(result.hasAppointments)
    assertTrue(result.slots.isEmpty())
  }

  @Test fun overlappingAndAdjacentEventsMergeIntoSingleBusyBlock() {
    // Arrange: 09:00-10:30 overlaps 10:00-11:30, adjacent to 11:30-12:00 -> merged 09:00-12:00
    val busy = listOf(
      bangkokUtc(day, "11:30") to bangkokUtc(day, "12:00"),
      bangkokUtc(day, "09:00") to bangkokUtc(day, "10:30"),
      bangkokUtc(day, "10:00") to bangkokUtc(day, "11:30"),
      bangkokUtc(day, "14:00") to bangkokUtc(day, "15:00"),
    )

    // Act
    val result = FreeSlotFinder.find(day = day, busy = busy, tzOffsetMinutes = tz)

    // Assert
    assertEquals(
      listOf(
        FreeSlot(day, 12 * 60, 14 * 60),
        FreeSlot(day, 15 * 60, 18 * 60),
      ),
      result.slots,
    )
  }

  @Test fun eventsCrossingMidnightAreClippedToTargetDay() {
    // Arrange:
    // - 2026-12-20 22:00 -> 2026-12-21 10:00 clips to 00:00..10:00
    // - 2026-12-21 16:00 -> 2026-12-22 02:00 clips to 16:00..24:00
    // - 2026-12-20 08:00 -> 2026-12-20 12:00 does not touch target day
    val busy = listOf(
      bangkokUtc("2026-12-20", "22:00") to bangkokUtc(day, "10:00"),
      bangkokUtc(day, "16:00") to bangkokUtc("2026-12-22", "02:00"),
    )
    val unrelatedBusy = listOf(
      bangkokUtc("2026-12-20", "08:00") to bangkokUtc("2026-12-20", "12:00"),
    )

    // Act
    val clippedDay = FreeSlotFinder.find(day = day, busy = busy, tzOffsetMinutes = tz)
    val untouchedDay = FreeSlotFinder.find(day = day, busy = unrelatedBusy, tzOffsetMinutes = tz)

    // Assert
    assertTrue(clippedDay.hasAppointments)
    assertEquals(listOf(FreeSlot(day, 10 * 60, 16 * 60)), clippedDay.slots)
    assertTrue(untouchedDay.isFreeDay)
    assertEquals(listOf(FreeSlot(day, 9 * 60, 18 * 60)), untouchedDay.slots)
  }

  @Test fun nowOnSameDayMovesWindowStartRoundedUpToNext15Minutes() {
    // Arrange
    val busy = emptyList<Pair<Long, Long>>()

    // Act
    val roundedUp = FreeSlotFinder.find(day, busy, tz, nowUtcMs = bangkokUtc(day, "10:07"))
    val exactStep = FreeSlotFinder.find(day, busy, tz, nowUtcMs = bangkokUtc(day, "10:00"))
    val beforeWindow = FreeSlotFinder.find(day, busy, tz, nowUtcMs = bangkokUtc(day, "08:10"))
    val tooLate = FreeSlotFinder.find(day, busy, tz, nowUtcMs = bangkokUtc(day, "16:30"))
    val previousDay = FreeSlotFinder.find(day, busy, tz, nowUtcMs = bangkokUtc("2026-12-20", "15:00"))

    // Assert
    assertEquals(listOf(FreeSlot(day, 10 * 60 + 15, 18 * 60)), roundedUp.slots)
    assertEquals(listOf(FreeSlot(day, 10 * 60, 18 * 60)), exactStep.slots)
    assertEquals(listOf(FreeSlot(day, 9 * 60, 18 * 60)), beforeWindow.slots)
    assertTrue(tooLate.slots.isEmpty())
    assertEquals(listOf(FreeSlot(day, 9 * 60, 18 * 60)), previousDay.slots)
  }

  @Test fun busyFromCalendarSkipsCanceledDeclinedAllDayAndIncludesNonAllDayOffers() {
    // Arrange
    val rows = listOf(
      CaptureCalendarRowInput(1L, bangkokUtc(day, "10:00"), bangkokUtc(day, "11:00"), "ประชุม"),
      CaptureCalendarRowInput(2L, bangkokUtc(day, "11:00"), bangkokUtc(day, "12:00"), "ยกเลิก", canceled = true),
      CaptureCalendarRowInput(3L, bangkokUtc(day, "12:00"), bangkokUtc(day, "13:00"), "ปฏิเสธ", declined = true),
      CaptureCalendarRowInput(4L, utc("2026-12-21T00:00:00.000Z"), utc("2026-12-22T00:00:00.000Z"), "วันหยุด", allDay = true),
      CaptureCalendarRowInput(5L, bangkokUtc(day, "14:00"), bangkokUtc(day, "15:00"), null),
    )
    val offers = listOf(
      offer("timed-offer", bangkokUtc(day, "15:00"), bangkokUtc(day, "16:00"), allDay = false),
      offer("all-day-offer", utc("2026-12-21T00:00:00.000Z"), utc("2026-12-22T00:00:00.000Z"), allDay = true),
    )

    // Act
    val busy = FreeSlotFinder.busyFromCalendar(rows, offers)
    val allDayOnlyBusy = FreeSlotFinder.busyFromCalendar(
      rows = listOf(rows[3]),
      offers = listOf(offers[1]),
    )
    val allDayOnlyFreeDay = FreeSlotFinder.find(day = day, busy = allDayOnlyBusy, tzOffsetMinutes = tz)

    // Assert
    assertEquals(
      listOf(
        bangkokUtc(day, "10:00") to bangkokUtc(day, "11:00"),
        bangkokUtc(day, "14:00") to bangkokUtc(day, "15:00"),
        bangkokUtc(day, "15:00") to bangkokUtc(day, "16:00"),
      ),
      busy,
    )
    assertTrue(allDayOnlyFreeDay.isFreeDay)
    assertEquals(listOf(FreeSlot(day, 9 * 60, 18 * 60)), allDayOnlyFreeDay.slots)
  }

  @Test fun bangkokTimezoneOffset420MapsUtcIntervalsToLocalWorkingWindow() {
    // Arrange: 02:00-04:00 UTC is 09:00-11:00 Bangkok (UTC+7); 06:00-11:00 UTC is 13:00-18:00 Bangkok
    val busy = listOf(
      utc("2026-12-21T02:00:00.000Z") to utc("2026-12-21T04:00:00.000Z"),
      utc("2026-12-21T06:00:00.000Z") to utc("2026-12-21T11:00:00.000Z"),
    )

    // Act
    val result = FreeSlotFinder.find(day = day, busy = busy, tzOffsetMinutes = tz)

    // Assert
    assertTrue(result.hasAppointments)
    assertEquals(listOf(FreeSlot(day, 11 * 60, 13 * 60)), result.slots)
  }
}
