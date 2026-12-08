package com.bbpillow.haku.surface.widget

import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskQuadrant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetTextFormatTest {
  private val tz = 420
  private fun at(iso: String) = requireNotNull(MemoryFormat.parseUtc(iso))

  @Test
  fun yearProgressDetailFormatsTenthsQuarterAndWeek() {
    // 2026-12-02: day 336 of 365 -> 336000 / 365 = 920.5 -> 921 -> 92.1%; Q4, week 48
    val d = WidgetText.yearProgressDetail(at("2026-12-02T03:00:00.000Z"), tz)
    assertEquals(2026, d.year)
    assertEquals(336, d.passedDays)
    assertEquals(29, d.daysLeft)
    assertEquals(4, d.quarter)
    assertEquals(48, d.weekOfYear)
    assertEquals("92.1%", d.pctText)
    assertEquals("ผ่านมา 336 วัน", d.compactPassedText)
    assertEquals("ผ่านไปแล้ว 336 วัน · ไตรมาส 4 · สัปดาห์ที่ 48", d.wideMetaText)
    assertEquals("เหลืออีก 29 วัน", d.leftText)

    val leapEnd = WidgetText.yearProgressDetail(at("2028-12-31T05:00:00.000Z"), tz)
    assertEquals("100.0%", leapEnd.pctText)
    assertEquals(0, leapEnd.daysLeft)
  }

  @Test
  fun nextAppointmentCardFormatsCountdownSpanLocationAndRemaining() {
    val now = at("2026-12-02T02:20:00.000Z") // 09:20 local
    val slots = listOf(
      AppointmentSlot(at("2026-12-02T03:00:00.000Z"), at("2026-12-02T04:00:00.000Z"), "ประชุมลูกค้า", "สยามสแควร์"),
      AppointmentSlot(at("2026-12-02T07:00:00.000Z"), null, "คุยผู้ส่งนม", null),
      AppointmentSlot(at("2026-12-02T01:00:00.000Z"), at("2026-12-02T02:00:00.000Z"), "ตรวจเลือด", "โรงพยาบาล"),
    )
    val card = WidgetText.nextAppointmentCard(slots, now, tz)
    assertTrue(card.hasAppointment)
    assertEquals("อีก 40 นาที", card.countdownText)
    assertEquals("ประชุมลูกค้า", card.title)
    assertEquals("10:00–11:00 · สยามสแควร์", card.timePlaceText)
    assertEquals("เหลืออีก 1 นัดวันนี้", card.remainingText)

    val ongoing = WidgetText.nextAppointmentCard(slots, at("2026-12-02T03:15:00.000Z"), tz)
    assertEquals("กำลังเกิดขึ้น", ongoing.countdownText)

    val hoursAndMins = WidgetText.nextAppointmentCard(slots, at("2026-12-02T04:30:00.000Z"), tz)
    assertEquals("อีก 2 ชม. 30 นาที", hoursAndMins.countdownText)
    assertEquals("14:00", hoursAndMins.timePlaceText)
    assertNull(hoursAndMins.remainingText)

    val none = WidgetText.nextAppointmentCard(slots, at("2026-12-02T10:00:00.000Z"), tz)
    assertFalse(none.hasAppointment)
    assertEquals("วันนี้ไม่มีนัดแล้ว", none.title)
    assertNull(none.countdownText)
  }

  @Test
  fun summaryHeaderAndHeadlineFormatParts() {
    // 2026-12-02 is Wednesday (พ)
    assertEquals("เช้า · พ 2 ธ.ค.", WidgetText.summaryHeader(at("2026-12-02T02:00:00.000Z"), tz))
    assertEquals("บ่าย · พ 2 ธ.ค.", WidgetText.summaryHeader(at("2026-12-02T07:00:00.000Z"), tz))
    assertEquals("เย็น · พ 2 ธ.ค.", WidgetText.summaryHeader(at("2026-12-02T12:00:00.000Z"), tz))
    assertEquals("วันนี้ · พ 2 ธ.ค.", WidgetText.summaryHeader(at("2026-12-02T16:00:00.000Z"), tz))

    assertEquals("4 นัด · รอตอบ 2 คน", WidgetText.summaryHeadline(4, 2))
    assertEquals("3 นัดวันนี้", WidgetText.summaryHeadline(3, 0))
    assertEquals("รอตอบ 2 คน", WidgetText.summaryHeadline(0, 2))
    assertEquals("วันนี้ยังไม่มีนัด", WidgetText.summaryHeadline(0, 0))
  }

  @Test
  fun stripTimePrefixAndQuadrantLabels() {
    assertEquals("โทรหาร้านแก้วก่อนศุกร์", WidgetText.stripTimePrefix("09:15 โทรหาร้านแก้วก่อนศุกร์"))
    assertEquals("ข้อความปกติ", WidgetText.stripTimePrefix("  ข้อความปกติ "))
    assertEquals("ทำก่อน", WidgetText.quadrantDesignLabel(TaskQuadrant.IMPORTANT_URGENT))
    assertEquals("วางเวลาให้", WidgetText.quadrantDesignLabel(TaskQuadrant.IMPORTANT))
    assertEquals("มอบแล้ว รอตอบ", WidgetText.quadrantDesignLabel(TaskQuadrant.URGENT))
    assertEquals("สักวันหนึ่ง", WidgetText.quadrantDesignLabel(TaskQuadrant.SOMEDAY))
  }

  @Test
  fun thaiInitialSkipsHonorificsAndFrontVowels() {
    assertEquals("บ", WidgetText.thaiInitial("คุณบี"))
    assertEquals("อ", WidgetText.thaiInitial("พี่เอ"))
    assertEquals("ฟ", WidgetText.thaiInitial("น้องฟ้า"))
    assertEquals("ก", WidgetText.thaiInitial("เก่ง"))
    assertEquals("A", WidgetText.thaiInitial("alex"))
    assertEquals("?", WidgetText.thaiInitial("   "))
  }

  @Test
  fun waitingTimeTextFormatsMinutesHoursDays() {
    val now = at("2026-12-02T10:00:00.000Z")
    assertEquals("25 นาที", WidgetText.waitingTimeText(now - 25 * 60_000L, now))
    assertEquals("5 ชม.", WidgetText.waitingTimeText(now - 5 * 3_600_000L, now))
    assertEquals("2 วัน", WidgetText.waitingTimeText(now - 2 * 86_400_000L, now))
  }

  @Test
  fun taskDueDisplayFormatsOverdueTodayAndFuture() {
    val now = at("2026-12-02T02:00:00.000Z") // 09:00 local Dec 2
    val lateDay = WidgetText.taskDueDisplay(at("2026-12-01T02:00:00.000Z"), true, now, tz)
    assertEquals(TaskDueDisplay("เลย 1 วัน", true), lateDay)

    val lateToday = WidgetText.taskDueDisplay(at("2026-12-02T01:00:00.000Z"), true, now, tz)
    assertEquals(TaskDueDisplay("เลยเวลา", true), lateToday)

    val todayTimed = WidgetText.taskDueDisplay(at("2026-12-02T03:00:00.000Z"), true, now, tz)
    assertEquals(TaskDueDisplay("10:00", false), todayTimed)

    val todayUntimed = WidgetText.taskDueDisplay(at("2026-12-02T16:59:59.000Z"), false, now, tz)
    assertEquals(TaskDueDisplay("วันนี้", false), todayUntimed)

    val future = WidgetText.taskDueDisplay(at("2026-12-11T16:59:59.000Z"), false, now, tz)
    assertEquals(TaskDueDisplay("11 ธ.ค.", false), future)

    assertEquals(TaskDueDisplay(null, false), WidgetText.taskDueDisplay(null, false, now, tz))
  }

  @Test
  fun fiveWeekGridStartsOnSundayAndSpans35Days() {
    val grid = WidgetText.fiveWeekGrid(at("2026-12-02T05:00:00.000Z"), tz) // Wed Dec 2, 2026
    assertEquals("29 พ.ย. – 2 ม.ค.", grid.rangeLabel)
    assertEquals(5, grid.weeks.size)
    assertEquals(listOf(29, 30, 1, 2, 3, 4, 5), grid.weeks.first().map { it.day })
    assertEquals(listOf(27, 28, 29, 30, 31, 1, 2), grid.weeks.last().map { it.day })
    assertEquals(listOf(true, true, true, false, false, false, false), grid.weeks.first().map { it.isPast })
    assertEquals(listOf(false, false, false, true, false, false, false), grid.weeks.first().map { it.isToday })
  }
}
