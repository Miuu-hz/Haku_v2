package com.bbpillow.haku.language

import kotlin.test.Test
import kotlin.test.assertEquals

class ThaiDateFormatTest {
  @Test fun weekdayShortDateFormatsThaiWeekdayAndShortMonth() {
    assertEquals("พุธ 25 พ.ย.", ThaiDateFormat.weekdayShortDate("2026-11-25"))
    assertEquals("จันทร์ 7 ก.ย.", ThaiDateFormat.weekdayShortDate("2026-09-07"))
    assertEquals("อาทิตย์ 29 พ.ย.", ThaiDateFormat.weekdayShortDate("2026-11-29"))
  }

  @Test fun existingFormatsStayConsistent() {
    assertEquals("วันจันทร์ที่ 7 กันยายน พ.ศ. 2569", ThaiDateFormat.dayHeader("2026-09-07"))
    assertEquals("พฤ", ThaiDateFormat.shortWeekday("2026-09-24"))
    assertEquals("23 ก.ย.", ThaiDateFormat.shortDate("2026-09-23"))
  }
}
