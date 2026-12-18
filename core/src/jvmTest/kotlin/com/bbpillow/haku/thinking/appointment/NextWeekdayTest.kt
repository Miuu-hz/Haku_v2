package com.bbpillow.haku.thinking.appointment

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/** "วันXหน้า" = X in next calendar week (Mon–Sun), owner decision 18 Dec 2026: said Fri 18 → จันทร์หน้า = Mon 21. */
class NextWeekdayTest {
  private val zone = ZoneOffset.ofHours(7)

  private fun day(text: String, now: LocalDateTime): LocalDate {
    val draft = AppointmentParser.parse(text, now.toInstant(zone).toEpochMilli(), 420)!!
    return java.time.Instant.ofEpochMilli(draft.startUtcMs).atOffset(zone).toLocalDate()
  }

  @Test fun nextWeekMeansTheComingCalendarWeek() {
    val fri = LocalDateTime.of(2026, 12, 18, 8, 0)
    assertEquals(LocalDate.of(2026, 12, 21), day("ประชุมทีมวันจันทร์หน้า 10 โมง", fri))
    assertEquals(LocalDate.of(2026, 12, 25), day("ประชุมทีมวันศุกร์หน้า 10 โมง", fri))
    assertEquals(LocalDate.of(2026, 12, 23), day("ประชุมทีมวันพุธหน้า 10 โมง", fri))
    val mon = LocalDateTime.of(2026, 12, 21, 8, 0)
    assertEquals(LocalDate.of(2026, 12, 28), day("ประชุมทีมวันจันทร์หน้า 10 โมง", mon))
    assertEquals(LocalDate.of(2026, 12, 30), day("ประชุมทีมวันพุธหน้า 10 โมง", mon))
  }
}
