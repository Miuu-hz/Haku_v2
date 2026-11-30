package com.bbpillow.haku.surface.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeWidgetTest {
  private fun brief(
    period: BriefPeriod = BriefPeriod.MIDDAY,
    appointments: TodayAppointments? = null,
    stats: HomeStats? = null,
  ) = HomeBriefUiState(
    period, "สวัสดี", "บ่ายนี้มีอะไรบ้าง", "วันนี้จนถึงตอนนี้", "2026-10-29", "",
    storyLines = emptyList(), storyLineCount = 0, stats = stats, appointments = appointments,
  )

  private val two = TodayAppointments(
    listOf(AppointmentRow("ตรวจเลือด", "08:00", isPast = true, isNext = false), AppointmentRow("ประชุมทีม", "09:30", isPast = false, isNext = true)),
    moreCount = 1,
  )

  @Test
  fun lockedHidesContentUnlessShowWhenLocked() {
    val locked = HomeWidget.content(brief(appointments = two), lockEnabled = true, CaptureStatus.MOVING)
    assertEquals(HomeWidgetOutput("Haku", "ล็อกแอปอยู่ เนื้อหาซ่อนไว้", null), locked)
    val shown = HomeWidget.content(brief(appointments = two), lockEnabled = true, CaptureStatus.OFF, showWhenLocked = true)
    assertEquals("บ่ายนี้มี 3 นัด", shown.title)
  }

  @Test
  fun titleCountsAllAppointmentsAndFollowsThePartOfDay() {
    assertEquals("เช้านี้มี 3 นัด", HomeWidget.content(brief(appointments = two), false, CaptureStatus.OFF, hour = 8).title)
    assertEquals("เย็นนี้มี 3 นัด", HomeWidget.content(brief(appointments = two), false, CaptureStatus.OFF, hour = 18).title)
    assertEquals("วันนี้มี 3 นัด", HomeWidget.content(brief(appointments = two), false, CaptureStatus.OFF, hour = 23).title)
    assertEquals("วันนี้ยังไม่มีนัด", HomeWidget.content(brief(), false, CaptureStatus.OFF).title)
  }

  @Test
  fun bodyJoinsNextAppointmentAndYesterdaysPlacesOmittingMissingParts() {
    val morning = brief(BriefPeriod.MORNING, two, HomeStats(placeCount = 3))
    assertEquals("นัดถัดไป 09:30 ประชุมทีม · เมื่อวานออกนอกบ้าน 3 แห่ง", HomeWidget.content(morning, false, CaptureStatus.OFF, hour = 8).body)
    assertEquals("นัดถัดไป 09:30 ประชุมทีม", HomeWidget.content(brief(appointments = two, stats = HomeStats(3)), false, CaptureStatus.OFF).body)
    assertEquals("เมื่อวานออกนอกบ้าน 2 แห่ง", HomeWidget.content(brief(BriefPeriod.MORNING, null, HomeStats(2)), false, CaptureStatus.OFF, hour = 8).body)
    assertNull(HomeWidget.content(brief(), false, CaptureStatus.OFF).body)
  }

  @Test
  fun statusShowsOnlyWhileCapturing() {
    assertNull(HomeWidget.content(brief(), false, CaptureStatus.OFF).status)
    assertEquals("กำลังบันทึกการเดินทาง", HomeWidget.content(brief(), false, CaptureStatus.MOVING).status)
    assertEquals("กำลังบันทึกการเดินทาง", HomeWidget.content(brief(), false, CaptureStatus.STAYING).status)
  }

  @Test
  fun noBriefIsTheBareWidget() {
    assertEquals(HomeWidgetOutput("Haku", null, null), HomeWidget.content(null, false, CaptureStatus.OFF))
  }
}
