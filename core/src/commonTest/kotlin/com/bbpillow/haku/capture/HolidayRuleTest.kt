package com.bbpillow.haku.capture

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HolidayRuleTest {
  private fun row(title: String, holidayCalendar: Boolean = false) =
    CalendarRowInput(eventId = 1, beginUtcMs = 0, endUtcMs = 172_800_000, title = title, allDay = true, holidayCalendar = holidayCalendar)

  @Test fun anOrdinaryEventWithAnOddIdIsNotAHoliday() {
    assertFalse(row("สัมมนาประจำปี").isHoliday)
  }

  @Test fun theCalendarOrTheTitleMakesAHoliday() {
    assertTrue(row("สงกรานต์", holidayCalendar = true).isHoliday)
    assertTrue(row("หยุดปีใหม่").isHoliday)
  }

  @Test fun holidayCalendarsAreKnownByOwnerOrName() {
    assertTrue(isHolidayCalendar("th.th#holiday@group.v.calendar.google.com", "ไทย"))
    assertTrue(isHolidayCalendar(null, "Holidays in Thailand"))
    assertTrue(isHolidayCalendar(null, "วันหยุดในประเทศไทย"))
    assertFalse(isHolidayCalendar("me@example.com", "งาน"))
    assertFalse(isHolidayCalendar(null, null))
  }
}
