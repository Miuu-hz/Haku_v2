package com.bbpillow.haku.surface.widget

import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskQuadrant
import kotlin.test.Test
import kotlin.test.assertEquals

class WidgetTextTest {
  private val tz = 420
  private fun at(iso: String) = requireNotNull(MemoryFormat.parseUtc(iso))

  @Test
  fun yearProgressCountsTodayAsPassed() {
    val p = WidgetText.yearProgress(at("2026-11-04T05:00:00.000Z"), tz) // day 308 of 365
    assertEquals(YearProgress(2026, 84, 57), p)
    assertEquals("ผ่านไปแล้ว 84% ของปี", p.passedText)
    assertEquals("เหลืออีก 57 วัน", p.leftText)
    assertEquals(YearProgress(2028, 100, 0), WidgetText.yearProgress(at("2028-12-31T05:00:00.000Z"), tz)) // leap year
    assertEquals(YearProgress(2026, 0, 364), WidgetText.yearProgress(at("2026-01-01T00:00:00.000Z"), tz))
  }

  @Test
  fun localMidnightBelongsToTheLocalDay() {
    // 2026-12-31 18:00Z is already 2027-01-01 01:00 in Bangkok
    assertEquals(2027, WidgetText.yearProgress(at("2026-12-31T18:00:00.000Z"), tz).year)
  }

  @Test
  fun monthGridStartsOnSundayWithBlanksAndFreeDays() {
    val now = at("2026-11-26T05:00:00.000Z") // Thu 26 Nov 2026; 1 Nov was a Sunday
    val grid = WidgetText.monthGrid(now, tz, setOf(WidgetText.epochDayOf(2026, 11, 27), WidgetText.epochDayOf(2026, 11, 3)))
    assertEquals("พฤศจิกายน", grid.monthName)
    assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), grid.weeks.first())
    assertEquals(listOf(29, 30, 0, 0, 0, 0, 0), grid.weeks.last())
    assertEquals(26, grid.todayDay)
    assertEquals(setOf(3, 27), grid.eventDays)
    assertEquals(4, grid.freeDays) // 26, 28, 29, 30
  }

  @Test
  fun weekCellsRunSundayToSaturdayAcrossAMonthEnd() {
    val cells = WidgetText.weekCells(at("2026-12-01T05:00:00.000Z"), tz) // Tuesday
    assertEquals(listOf(29, 30, 1, 2, 3, 4, 5), cells.map { it.day })
    assertEquals("อา", cells.first().weekday)
    assertEquals(listOf(false, false, true, false, false, false, false), cells.map { it.isToday })
  }

  @Test
  fun eventDaysUseLocalTimeForTimedAndUtcForAllDay() {
    val start = at("2026-11-04T17:00:00.000Z") // 5 Nov 00:00 Bangkok
    val day5 = WidgetText.epochDayOf(2026, 11, 5)
    assertEquals(day5..day5, WidgetText.daysOf(start, start + 3_600_000L, false, tz))
    val allDayStart = at("2026-11-05T00:00:00.000Z")
    assertEquals(day5..day5, WidgetText.daysOf(allDayStart, allDayStart + 86_400_000L, true, tz)) // end exclusive
    assertEquals(day5..(day5 + 1), WidgetText.daysOf(allDayStart, allDayStart + 2 * 86_400_000L, true, tz))
  }

  @Test
  fun nextAppointmentSkipsEndedOnesAndCountsTheRest() {
    val now = at("2026-11-04T02:00:00.000Z") // 09:00
    val slots = listOf(
      AppointmentSlot(at("2026-11-04T03:30:00.000Z"), at("2026-11-04T04:30:00.000Z"), "ประชุมทีม"),
      AppointmentSlot(at("2026-11-04T00:00:00.000Z"), at("2026-11-04T01:00:00.000Z"), "ตรวจเลือด"),
      AppointmentSlot(at("2026-11-04T09:00:00.000Z"), null, "โยคะ"),
    )
    assertEquals(NextAppointmentText("นัดถัดไป", "10:30 · ประชุมทีม", "อีก 1 นัดวันนี้"), WidgetText.nextAppointment(slots, now, tz))
    assertEquals(NextAppointmentText("นัดถัดไป", "16:00 · โยคะ", null), WidgetText.nextAppointment(slots, at("2026-11-04T05:00:00.000Z"), tz))
    assertEquals(NextAppointmentText("วันนี้ไม่มีนัดแล้ว", null, null), WidgetText.nextAppointment(slots, at("2026-11-04T12:00:00.000Z"), tz))
  }

  @Test
  fun taskChoiceReadsOneQuadrantElseAll() {
    assertEquals(TaskWidgetChoice.One(TaskQuadrant.IMPORTANT), WidgetText.taskChoice("IMPORTANT"))
    assertEquals(TaskWidgetChoice.All, WidgetText.taskChoice("ALL"))
    assertEquals(TaskWidgetChoice.All, WidgetText.taskChoice("URGENT,IMPORTANT"))
    assertEquals("สำคัญและเร่งด่วน 3", WidgetText.taskTitle(TaskQuadrant.IMPORTANT_URGENT, 3))
  }
}
