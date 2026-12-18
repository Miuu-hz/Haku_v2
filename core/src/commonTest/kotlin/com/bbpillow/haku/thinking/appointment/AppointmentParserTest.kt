package com.bbpillow.haku.thinking.appointment

import com.bbpillow.haku.memory.MemoryFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppointmentParserTest {
  // 2026-10-30 08:00 Asia/Bangkok (UTC+7 / 420 minutes) = 2026-10-30 01:00 UTC
  private val now = MemoryFormat.parseUtc("2026-10-30T01:00:00.000Z")!!
  private val TZ = 420

  private fun iso(ms: Long): String = MemoryFormat.formatUtc(ms)

  // --- Time Formats ---

  @Test fun `parse 10_00น with date`() {
    val draft = AppointmentParser.parse("มีนัดขูดหินปูน 10.00น. พรุ่งนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("ขูดหินปูน", draft.title)
    assertEquals("2026-10-31T03:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-10-31T04:00:00.000Z", iso(draft.endUtcMs))
    assertFalse(draft.allDay)
  }

  @Test fun `parse 10_00 colon format`() {
    val draft = AppointmentParser.parse("นัดคุยงาน 10:00 วันนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("คุยงาน", draft.title)
    assertEquals("2026-10-30T03:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-10-30T04:00:00.000Z", iso(draft.endUtcMs))
  }

  @Test fun `parse 10_30 dot format with mareun-nee`() {
    val draft = AppointmentParser.parse("มีนัดพบแพทย์ 10.30 มะรืนนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("พบแพทย์", draft.title)
    assertEquals("2026-11-01T03:30:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-11-01T04:30:00.000Z", iso(draft.endUtcMs))
  }

  @Test fun `parse bare mareun without nee`() {
    val draft = AppointmentParser.parse("มีนัดพบแพทย์ 10.30 มะรืน", now, TZ)
    assertNotNull(draft)
    assertEquals("พบแพทย์", draft.title)
    assertEquals("2026-11-01T03:30:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse 10 mong`() {
    val draft = AppointmentParser.parse("มีนัด 10 โมง", now, TZ)
    assertNotNull(draft)
    assertEquals("นัด", draft.title)
    assertEquals("2026-10-30T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse sib mong word number`() {
    val draft = AppointmentParser.parse("นัดกินกาแฟสิบโมง", now, TZ)
    assertNotNull(draft)
    assertEquals("กินกาแฟ", draft.title)
    assertEquals("2026-10-30T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse 9 mong chao`() {
    val draft = AppointmentParser.parse("ไปหาหมอ 9 โมงเช้า", now, TZ)
    assertNotNull(draft)
    assertEquals("ไปหาหมอ", draft.title)
    assertEquals("2026-10-30T02:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse thiang noon`() {
    val draft = AppointmentParser.parse("นัดกินข้าวเที่ยงวันนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("กินข้าว", draft.title)
    assertEquals("2026-10-30T05:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse thiang krueng 12_30 with particle`() {
    val draft = AppointmentParser.parse("นัดทานข้าวเที่ยงครึ่งพรุ่งนี้ครับ", now, TZ)
    assertNotNull(draft)
    assertEquals("ทานข้าว", draft.title)
    assertEquals("2026-10-31T05:30:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse bai 2 afternoon 14_00`() {
    val draft = AppointmentParser.parse("มีนัดประชุมบ่าย 2 พรุ่งนี้ค่ะ", now, TZ)
    assertNotNull(draft)
    assertEquals("ประชุม", draft.title)
    assertEquals("2026-10-31T07:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse bai song word`() {
    val draft = AppointmentParser.parse("ประชุมทีมขายบ่ายสองวันศุกร์", now, TZ)
    assertNotNull(draft)
    assertEquals("ประชุมทีมขาย", draft.title)
    assertEquals("2026-10-30T07:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse bai song mong`() {
    val draft = AppointmentParser.parse("นัดคุยงานบ่ายสองโมง", now, TZ)
    assertNotNull(draft)
    assertEquals("คุยงาน", draft.title)
    assertEquals("2026-10-30T07:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse bai song krueng 14_30`() {
    val draft = AppointmentParser.parse("มีนัดสัมภาษณ์งานบ่ายสองครึ่งพรุ่งนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("สัมภาษณ์งาน", draft.title)
    assertEquals("2026-10-31T07:30:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse 4 mong yen 16_00`() {
    val draft = AppointmentParser.parse("คอลกับลูกค้า 4 โมงเย็นวันนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("คอลกับลูกค้า", draft.title)
    assertEquals("2026-10-30T09:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse 6 mong yen 18_00`() {
    val draft = AppointmentParser.parse("เจอกันกินเลี้ยง 6 โมงเย็นพรุ่งนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("เจอกันกินเลี้ยง", draft.title)
    assertEquals("2026-10-31T11:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse 1 thum 19_00`() {
    val draft = AppointmentParser.parse("มีนัดกินข้าว 1 ทุ่มวันนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("กินข้าว", draft.title)
    assertEquals("2026-10-30T12:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse 2 thum krueng 20_30`() {
    val draft = AppointmentParser.parse("นัดดูหนัง 2 ทุ่มครึ่งพรุ่งนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("ดูหนัง", draft.title)
    assertEquals("2026-10-31T13:30:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse 5 thum 23_00`() {
    val draft = AppointmentParser.parse("คอลคุยกับทีม 5 ทุ่มวันนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("คอลคุยกับทีม", draft.title)
    assertEquals("2026-10-30T16:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse dtee 2 early morning 02_00`() {
    val draft = AppointmentParser.parse("มีนัดดูบอลตี 2 พรุ่งนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("ดูบอล", draft.title)
    assertEquals("2026-10-30T19:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse dtee 5 krueng 05_30`() {
    val draft = AppointmentParser.parse("นัดวิ่งตี 5 ครึ่งพรุ่งนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("วิ่ง", draft.title)
    assertEquals("2026-10-30T22:30:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse thai digits in time and date`() {
    val draft = AppointmentParser.parse("มีนัดตรวจสุขภาพ ๑๐.๐๐น. พรุ่งนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("ตรวจสุขภาพ", draft.title)
    assertEquals("2026-10-31T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `parse thai digits in bai and date`() {
    val draft = AppointmentParser.parse("นัดพบแพทย์บ่าย ๒ วันที่ ๕", now, TZ)
    assertNotNull(draft)
    assertEquals("พบแพทย์", draft.title)
    assertEquals("2026-11-05T07:00:00.000Z", iso(draft.startUtcMs))
  }

  // --- Date Formats ---

  @Test fun `weekday wan-suk ahead matches today`() {
    val draft = AppointmentParser.parse("นัดประชุมวันศุกร์ 10:00", now, TZ)
    assertNotNull(draft)
    assertEquals("ประชุม", draft.title)
    assertEquals("2026-10-30T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `weekday wan-suk passed matches next week`() {
    val draft = AppointmentParser.parse("นัดประชุมวันศุกร์ 07:00", now, TZ)
    assertNotNull(draft)
    assertEquals("ประชุม", draft.title)
    assertEquals("2026-11-06T00:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `weekday suk-nee matches today when ahead`() {
    val draft = AppointmentParser.parse("มีนัดศุกร์นี้ 10:00", now, TZ)
    assertNotNull(draft)
    assertEquals("2026-10-30T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `weekday suk-na matches the week after`() {
    val draft = AppointmentParser.parse("มีนัดศุกร์หน้า 10:00", now, TZ)
    assertNotNull(draft)
    assertEquals("2026-11-06T03:00:00.000Z", iso(draft.startUtcMs))
  }

  // owner, 18 Dec 2026: "จันทร์หน้า" said on a Friday is the coming Monday (next calendar week), not ten days on
  @Test fun `weekday wan-chan-na said on friday is the coming monday`() {
    val draft = AppointmentParser.parse("นัดสัมภาษณ์งานวันจันทร์หน้า 10:00", now, TZ)
    assertNotNull(draft)
    assertEquals("สัมภาษณ์งาน", draft.title)
    assertEquals("2026-11-02T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `weekday sao-nee matches tomorrow`() {
    val draft = AppointmentParser.parse("มีนัดเสาร์นี้ 10:00", now, TZ)
    assertNotNull(draft)
    assertEquals("2026-10-31T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `weekday athit-nee matches sunday`() {
    val draft = AppointmentParser.parse("มีนัดอาทิตย์นี้ 10:00", now, TZ)
    assertNotNull(draft)
    assertEquals("2026-11-01T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `date wan-thi 5 rolls to next month because Oct 5 has passed`() {
    val draft = AppointmentParser.parse("มีนัดฉีดวัคซีน 10:00 วันที่ 5", now, TZ)
    assertNotNull(draft)
    assertEquals("ฉีดวัคซีน", draft.title)
    assertEquals("2026-11-05T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `date wan-thi 31 stays this month because Oct 31 has not passed`() {
    val draft = AppointmentParser.parse("มีนัดตรวจตา 10:00 วันที่ 31", now, TZ)
    assertNotNull(draft)
    assertEquals("ตรวจตา", draft.title)
    assertEquals("2026-10-31T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `date thai month abbreviated 5 phor-yor`() {
    val draft = AppointmentParser.parse("มีนัดขูดหินปูน 10:00 วันที่ 5 พ.ย.", now, TZ)
    assertNotNull(draft)
    assertEquals("ขูดหินปูน", draft.title)
    assertEquals("2026-11-05T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `date thai month full phrutsachikayon`() {
    val draft = AppointmentParser.parse("มีนัดพบหมอ 10:00 5 พฤศจิกายน", now, TZ)
    assertNotNull(draft)
    assertEquals("พบหมอ", draft.title)
    assertEquals("2026-11-05T03:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `date slash format 5_11`() {
    val draft = AppointmentParser.parse("นัดกินข้าว 12:00 5/11", now, TZ)
    assertNotNull(draft)
    assertEquals("กินข้าว", draft.title)
    assertEquals("2026-11-05T05:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `date slash with BE year 2569`() {
    val draft = AppointmentParser.parse("ประชุม 14:00 5/11/2569", now, TZ)
    assertNotNull(draft)
    assertEquals("ประชุม", draft.title)
    assertEquals("2026-11-05T07:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `date slash with CE year 2026`() {
    val draft = AppointmentParser.parse("ประชุม 14:00 5/11/2026", now, TZ)
    assertNotNull(draft)
    assertEquals("ประชุม", draft.title)
    assertEquals("2026-11-05T07:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `no date uses today when time is ahead`() {
    val draft = AppointmentParser.parse("มีนัดคุยงาน 15:00", now, TZ)
    assertNotNull(draft)
    assertEquals("คุยงาน", draft.title)
    assertEquals("2026-10-30T08:00:00.000Z", iso(draft.startUtcMs))
  }

  @Test fun `no date rolls to tomorrow when time has passed`() {
    val draft = AppointmentParser.parse("มีนัดคุยงาน 07:00", now, TZ)
    assertNotNull(draft)
    assertEquals("คุยงาน", draft.title)
    assertEquals("2026-10-31T00:00:00.000Z", iso(draft.startUtcMs))
  }

  // --- All-Day and Date Ranges ---

  @Test fun `all-day single thai month date`() {
    val draft = AppointmentParser.parse("มีนัดตรวจสุขภาพ วันที่ 5 พฤศจิกายน", now, TZ)
    assertNotNull(draft)
    assertTrue(draft.allDay)
    assertEquals("ตรวจสุขภาพ", draft.title)
    assertEquals("2026-11-04T17:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-11-05T17:00:00.000Z", iso(draft.endUtcMs))
  }

  @Test fun `all-day date range with full month and hyphen`() {
    val draft = AppointmentParser.parse("ขออนุญาตส่งแบบฟอร์ม... วันที่ 5-6 พฤศจิกายน", now, TZ)
    assertNotNull(draft)
    assertTrue(draft.allDay)
    assertEquals("ขออนุญาตส่งแบบฟอร์ม", draft.title)
    assertEquals("2026-11-04T17:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-11-06T17:00:00.000Z", iso(draft.endUtcMs))
  }

  @Test fun `all-day date range with spaces around hyphen and abbreviated month`() {
    val draft = AppointmentParser.parse("มีนัดอบรม 5 - 6 พ.ย.", now, TZ)
    assertNotNull(draft)
    assertTrue(draft.allDay)
    assertEquals("อบรม", draft.title)
    assertEquals("2026-11-04T17:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-11-06T17:00:00.000Z", iso(draft.endUtcMs))
  }

  @Test fun `all-day date range with en dash and abbreviated month`() {
    val draft = AppointmentParser.parse("งานสัมมนา 12–14 ธ.ค.", now, TZ)
    assertNotNull(draft)
    assertTrue(draft.allDay)
    assertEquals("งานสัมมนา", draft.title)
    assertEquals("2026-12-11T17:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-12-14T17:00:00.000Z", iso(draft.endUtcMs))
  }

  @Test fun `all-day date range with thai numerals and BE year`() {
    val draft = AppointmentParser.parse("ประชุมวิชาการ ๕-๖ พ.ย. ๒๕๖๙", now, TZ)
    assertNotNull(draft)
    assertTrue(draft.allDay)
    assertEquals("ประชุมวิชาการ", draft.title)
    assertEquals("2026-11-04T17:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-11-06T17:00:00.000Z", iso(draft.endUtcMs))
  }

  @Test fun `all-day relative date with thang-wan`() {
    val draft = AppointmentParser.parse("พรุ่งนี้มีประชุมทั้งวัน", now, TZ)
    assertNotNull(draft)
    assertTrue(draft.allDay)
    assertEquals("มีประชุม", draft.title)
    assertEquals("2026-10-30T17:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-10-31T17:00:00.000Z", iso(draft.endUtcMs))
  }

  @Test fun `date range with clock time keeps time on first day and ends on last day plus 1 hour`() {
    val draft = AppointmentParser.parse("ประชุม 5-6 พ.ย. 9 โมง", now, TZ)
    assertNotNull(draft)
    assertFalse(draft.allDay)
    assertEquals("ประชุม", draft.title)
    assertEquals("2026-11-05T02:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-11-06T03:00:00.000Z", iso(draft.endUtcMs))
  }

  // --- Title and Particles ---

  @Test fun `empty title defaults to nat`() {
    val draft = AppointmentParser.parse("มีนัด 10:00 พรุ่งนี้", now, TZ)
    assertNotNull(draft)
    assertEquals("นัด", draft.title)
  }

  @Test fun `particles khrap kha ka na ja are stripped`() {
    assertEquals("ตรวจสุขภาพ", AppointmentParser.parse("มีนัดตรวจสุขภาพ 10:00 พรุ่งนี้ครับ", now, TZ)?.title)
    assertEquals("คุยงาน", AppointmentParser.parse("นัดคุยงาน 14:00 วันนี้ค่ะ", now, TZ)?.title)
    assertEquals("ไปหาหมอ", AppointmentParser.parse("ไปหาหมอ 11:00 พรุ่งนี้นะ", now, TZ)?.title)
    assertEquals("เจอกัน", AppointmentParser.parse("เจอกัน 18:00 วันนี้จ้า", now, TZ)?.title)
    assertEquals("ทานข้าว", AppointmentParser.parse("นัดทานข้าว 12:00 วันนี้ นะคะ", now, TZ)?.title)
  }

  // --- Negatives: Questions ---

  @Test fun `questions return null`() {
    assertNull(AppointmentParser.parse("พรุ่งนี้มีนัดขูดหินปูนกี่โมง", now, TZ))
    assertNull(AppointmentParser.parse("วันศุกร์มีประชุมไหม", now, TZ))
    assertNull(AppointmentParser.parse("มีนัดหมอ 10 โมงมั้ย", now, TZ))
    assertNull(AppointmentParser.parse("มีนัดอะไร 10 โมง", now, TZ))
    assertNull(AppointmentParser.parse("มีนัด 10:00 เมื่อไหร่", now, TZ))
    assertNull(AppointmentParser.parse("มีนัด 10:00 เมื่อไร", now, TZ))
    assertNull(AppointmentParser.parse("เจอกัน 10:00 ที่ไหน", now, TZ))
    assertNull(AppointmentParser.parse("มีนัด 10:00 บ้าง", now, TZ))
    assertNull(AppointmentParser.parse("มีนัด 10:00 หรือเปล่า", now, TZ))
    assertNull(AppointmentParser.parse("มีนัด 10:00?", now, TZ))
  }

  // --- Negatives: Intention Commands ---

  @Test fun `intention commands return null`() {
    assertNull(AppointmentParser.parse("ถ้ามีนัด 10:00 ให้บันทึก", now, TZ))
    assertNull(AppointmentParser.parse("ทุกครั้งที่มีนัด 10:00 ช่วยบอก", now, TZ))
    assertNull(AppointmentParser.parse("มีนัด 10:00 ให้เตือนด้วย", now, TZ))
  }

  // --- Negatives: No Cue, No Time, Plain Notes ---

  @Test fun `missing cue returns null`() {
    assertNull(AppointmentParser.parse("พรุ่งนี้ 10:00 ไปซื้อของ", now, TZ))
    assertNull(AppointmentParser.parse("ฝนตก 14:00 วันนี้", now, TZ))
  }

  @Test fun `missing clock time returns null`() {
    assertNull(AppointmentParser.parse("พรุ่งนี้มีนัดขูดหินปูน", now, TZ))
    assertNull(AppointmentParser.parse("ประชุมทีมขายวันศุกร์", now, TZ))
    assertNull(AppointmentParser.parse("ไปหาหมอพรุ่งนี้", now, TZ))
    assertNull(AppointmentParser.parse("เจอกันพรุ่งนี้นะ", now, TZ))
  }

  @Test fun `plain notes and numeric ranges return null`() {
    assertNull(AppointmentParser.parse("ซื้อไข่ไก่ นม ขนมปัง", now, TZ))
    assertNull(AppointmentParser.parse("สวัสดีครับ วันนี้อากาศดี", now, TZ))
    assertNull(AppointmentParser.parse("5-6 คนพอไหม", now, TZ))
    assertNull(AppointmentParser.parse("ราคา 5-6 พัน", now, TZ))
    assertNull(AppointmentParser.parse("ฮ่าๆ 555", now, TZ))
  }

  // device test 2026-11-03: LINE/Messenger messages; "นี้" after the date and "เดี๋ยวต้องเข้า" leaked into the title
  @Test fun `nee after a day-of-month is part of the date`() {
    val draft = AppointmentParser.parse("วันที่ 31 นี้ เจอกันใหม่นะ", now, TZ)
    assertNotNull(draft)
    assertEquals("เจอกันใหม่", draft.title)
    assertTrue(draft.allDay)
    assertEquals("ตรวจตา", AppointmentParser.parse("นัดตรวจตา 5 พ.ย. นี้ 10:00", now, TZ)!!.title)
  }

  @Test fun `leading filler before the activity is dropped`() {
    assertEquals("ประชุม ที่ศาลากลาง", AppointmentParser.parse("เดี๋ยวต้องเข้าประชุมพรุ่งนี้ที่ศาลากลาง ตอน 9 โมง", now, TZ)!!.title)
    assertEquals("หาหมอ", AppointmentParser.parse("ต้องไปหาหมอ 10:00 พรุ่งนี้", now, TZ)!!.title)
    assertEquals("ไปหาหมอ", AppointmentParser.parse("ไปหาหมอ 10:00 พรุ่งนี้", now, TZ)!!.title)
  }

  // --- Bug fixes & regressions (anchored 2026-12-01 10:00 Bangkok = Tuesday) ---

  private val decNow = MemoryFormat.parseUtc("2026-12-01T03:00:00.000Z")!!

  @Test fun `explicit date beats weekday even when weekday disagrees`() {
    val draft = AppointmentParser.parse(
      "เรียนเชิญคณะกรรมการทุกท่านเข้าร่วมประชุม วันอังคารที่ 2 ธันวาคม 2569 เวลา 13.30 น. ขอบคุณค่ะ",
      decNow,
      TZ,
    )
    assertNotNull(draft)
    assertFalse(draft.allDay)
    assertEquals("2026-12-02T06:30:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-12-02T07:30:00.000Z", iso(draft.endUtcMs))
    assertEquals("เรียนเชิญคณะกรรมการทุกท่านเข้าร่วมประชุม", draft.title)
    assertFalse("ที่ 2" in draft.title)
    assertFalse("ธันวาคม" in draft.title)
  }

  @Test fun `slash date beats weekday word`() {
    val draft = AppointmentParser.parse(
      "ประชุมคณะกรรมการ วันอังคารที่ 2/12/2569 เวลา 13.30 น.",
      decNow,
      TZ,
    )
    assertNotNull(draft)
    assertEquals("2026-12-02T06:30:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-12-02T07:30:00.000Z", iso(draft.endUtcMs))
    assertEquals("ประชุมคณะกรรมการ", draft.title)
  }

  @Test fun `two-digit BE year and dot time range`() {
    val draft = AppointmentParser.parse(
      "เรียนเชิญ คณะกรรมการเข้าร่วมประชุมในวันที่ 2 ธ.ค. 69 เวลา 09.00-12.00 น.",
      decNow,
      TZ,
    )
    assertNotNull(draft)
    assertFalse(draft.allDay)
    assertEquals("2026-12-02T02:00:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-12-02T05:00:00.000Z", iso(draft.endUtcMs))
    assertEquals("เรียนเชิญ คณะกรรมการเข้าร่วมประชุม", draft.title)
  }

  @Test fun `time range before explicit date`() {
    val draft = AppointmentParser.parse(
      "ประชุม 13.30-15.00 น. วันที่ 5 ธันวาคม 2569",
      decNow,
      TZ,
    )
    assertNotNull(draft)
    assertFalse(draft.allDay)
    assertEquals("2026-12-05T06:30:00.000Z", iso(draft.startUtcMs))
    assertEquals("2026-12-05T08:00:00.000Z", iso(draft.endUtcMs))
    assertEquals("ประชุม", draft.title)
  }

  @Test fun `time range colon en-dash thueng and invalid end fallback`() {
    val colon = AppointmentParser.parse("ประชุม 09:00–12:00 วันที่ 2 ธ.ค. 69", decNow, TZ)
    assertNotNull(colon)
    assertEquals("2026-12-02T02:00:00.000Z", iso(colon.startUtcMs))
    assertEquals("2026-12-02T05:00:00.000Z", iso(colon.endUtcMs))
    assertEquals("ประชุม", colon.title)

    val thueng = AppointmentParser.parse("ประชุม 09.00 ถึง 12.00 น. วันที่ 2 ธ.ค. 69", decNow, TZ)
    assertNotNull(thueng)
    assertEquals("2026-12-02T02:00:00.000Z", iso(thueng.startUtcMs))
    assertEquals("2026-12-02T05:00:00.000Z", iso(thueng.endUtcMs))
    assertEquals("ประชุม", thueng.title)

    val invalidEnd = AppointmentParser.parse("ประชุม 14.00-12.00 น. วันที่ 2 ธ.ค. 69", decNow, TZ)
    assertNotNull(invalidEnd)
    assertEquals("2026-12-02T07:00:00.000Z", iso(invalidEnd.startUtcMs))
    assertEquals("2026-12-02T08:00:00.000Z", iso(invalidEnd.endUtcMs))
    assertEquals("ประชุม", invalidEnd.title)
  }

  @Test fun `two-digit year CE fallback era prefix and out-of-range ignored`() {
    val ce = AppointmentParser.parse("ประชุมวันที่ 2 ธ.ค. 26 เวลา 10:00", decNow, TZ)
    assertNotNull(ce)
    assertEquals("2026-12-02T03:00:00.000Z", iso(ce.startUtcMs))
    assertEquals("ประชุม", ce.title)

    val beEra = AppointmentParser.parse("ประชุมวันที่ 2 ธ.ค. พ.ศ. 70 เวลา 10:00", decNow, TZ)
    assertNotNull(beEra)
    assertEquals("2027-12-02T03:00:00.000Z", iso(beEra.startUtcMs))
    assertEquals("ประชุม", beEra.title)

    val ceEra = AppointmentParser.parse("ประชุมวันที่ 2 ธ.ค. ค.ศ. 27 เวลา 10:00", decNow, TZ)
    assertNotNull(ceEra)
    assertEquals("2027-12-02T03:00:00.000Z", iso(ceEra.startUtcMs))
    assertEquals("ประชุม", ceEra.title)

    val outOfRange = AppointmentParser.parse("ประชุมวันที่ 2 ธ.ค. 40 คน เวลา 10:00", decNow, TZ)
    assertNotNull(outOfRange)
    assertEquals("2026-12-02T03:00:00.000Z", iso(outOfRange.startUtcMs))
    assertEquals("ประชุม 40 คน", outOfRange.title)
  }

  @Test fun `explicit date allows question and past words except time questions`() {
    val q = AppointmentParser.parse(
      "เรียนเชิญ คณะกรรมการเข้าร่วมประชุมในวันที่ 2 ธันวาคม 2569 สะดวกไหมคะ",
      decNow,
      TZ,
    )
    assertNotNull(q)
    assertTrue(q.allDay)
    assertEquals("2026-12-01T17:00:00.000Z", iso(q.startUtcMs))
    assertEquals("2026-12-02T17:00:00.000Z", iso(q.endUtcMs))
    assertTrue(q.title.startsWith("เรียนเชิญ คณะกรรมการเข้าร่วมประชุม"), q.title)

    val past = AppointmentParser.parse(
      "เรียนเชิญ คณะกรรมการเข้าร่วมประชุมในวันที่ 2 ธันวาคม 2569 แจ้งผลการประชุมครั้งที่แล้ว",
      decNow,
      TZ,
    )
    assertNotNull(past)
    assertTrue(past.allDay)
    assertEquals("2026-12-01T17:00:00.000Z", iso(past.startUtcMs))
    assertEquals("2026-12-02T17:00:00.000Z", iso(past.endUtcMs))
    assertTrue(past.title.startsWith("เรียนเชิญ คณะกรรมการเข้าร่วมประชุม"), past.title)
  }

  @Test fun `time questions and non-explicit-date questions or past words still return null`() {
    assertNull(AppointmentParser.parse("พรุ่งนี้ประชุมกี่โมง", decNow, TZ))
    assertNull(AppointmentParser.parse("ประชุมวันที่ 2 ธันวาคม กี่โมง", decNow, TZ))
    assertNull(AppointmentParser.parse("ประชุมวันที่ 2 ธันวาคม เมื่อไหร่", decNow, TZ))
    assertNull(AppointmentParser.parse("ประชุมวันที่ 2 ธันวาคม เมื่อไร", decNow, TZ))
    assertNull(AppointmentParser.parse("เมื่อวานไปประชุมมา 10 โมง", decNow, TZ))
    assertNull(AppointmentParser.parse("พรุ่งนี้ว่างไหม ประชุม 10 โมง", decNow, TZ))
  }

  @Test fun `regression committee invitations all-day and timed with venue`() {
    val allDay = AppointmentParser.parse(
      "เรียนเชิญ คณะกรรมการเข้าร่วมประชุมในวันที่ 2 ธันวาคม 2569",
      decNow,
      TZ,
    )
    assertNotNull(allDay)
    assertTrue(allDay.allDay)
    assertEquals("2026-12-01T17:00:00.000Z", iso(allDay.startUtcMs))
    assertEquals("2026-12-02T17:00:00.000Z", iso(allDay.endUtcMs))
    assertEquals("เรียนเชิญ คณะกรรมการเข้าร่วมประชุม", allDay.title)

    val timed = AppointmentParser.parse(
      "เรียนเชิญ คณะกรรมการเข้าร่วมประชุมในวันที่ 2 ธันวาคม 2569 เวลา 13.30 น. ณ ห้องประชุม 1",
      decNow,
      TZ,
    )
    assertNotNull(timed)
    assertFalse(timed.allDay)
    assertEquals("2026-12-02T06:30:00.000Z", iso(timed.startUtcMs))
    assertEquals("2026-12-02T07:30:00.000Z", iso(timed.endUtcMs))
    assertEquals("เรียนเชิญ คณะกรรมการเข้าร่วมประชุม ณ ห้องประชุม 1", timed.title)
  }

  // seen on the Fold5 2026-12-04: a LINE message about the 30 Nov meeting was offered as Tue 30 Nov 2027
  @Test fun `recent past day-month date is a reference not next year`() {
    val dec4 = MemoryFormat.parseUtc("2026-12-04T02:00:00.000Z")!!
    assertNull(AppointmentParser.parse("ตอบแบบตอบรับประชุมเมื่อ 30 พ.ย. ให้หน่อย", dec4, TZ))
    assertNull(AppointmentParser.parse("ประชุม 30/11 10:00", dec4, TZ))
    val jan = AppointmentParser.parse("ประชุม 5 ม.ค. 10:00", dec4, TZ)
    assertNotNull(jan)
    assertEquals("2027-01-05T03:00:00.000Z", iso(jan.startUtcMs))
    val dec2 = AppointmentParser.parse("ประชุม 2 ธ.ค. 10:00", MemoryFormat.parseUtc("2026-03-01T02:00:00.000Z")!!, TZ)
    assertNotNull(dec2)
    assertEquals("2026-12-02T03:00:00.000Z", iso(dec2.startUtcMs))
  }
}
