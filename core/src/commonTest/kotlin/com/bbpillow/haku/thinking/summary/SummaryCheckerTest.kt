package com.bbpillow.haku.thinking.summary

import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.EndingParticle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SummaryCheckerTest {
  private val facts = listOf(
    "08:30 ออกจากบ้านครับ",
    "09:10 ถึงที่ทำงาน ใช้เวลาเดินทางราว 40 นาที อยู่ราว 2 ชั่วโมงครึ่งครับ",
    "12:00 ถึงร้านข้าวลุงสม อยู่ราว 45 นาทีครับ",
    "18:00 มีนัด “ประชุม Sprint”ครับ",
  )
  private val krap = DiaryStyle(EndingParticle.KRAP)
  private fun check(text: String, style: DiaryStyle = krap) = SummaryChecker.check(SummaryCheckInput(text, facts, style)).reasons

  private val ok = "เช้านี้ออกจากบ้านตอน 08:30 แล้วถึงที่ทำงานตอน 09:10 ตอนเที่ยงไปถึงร้านข้าวลุงสมครับ"

  @Test fun `faithful text passes`() = assertEquals(emptyList(), check(ok))

  @Test fun `thai digits and dotted times of a known time pass`() =
    assertEquals(emptyList(), check("เช้านี้ออกจากบ้านตอน ๐๘.๓๐ แล้วถึงที่ทำงานตอน 09:10 ตอนเที่ยงไปถึงร้านข้าวลุงสมครับ"))

  @Test fun `time not in facts is rejected even when its digits appear elsewhere`() =
    assertTrue("invented-time" in check(ok.replace("09:10", "09:30")))

  @Test fun `unknown number and spoken number are rejected`() {
    assertTrue("invented-number" in check(ok.replace("แล้วถึง", "ใช้เวลา 15 นาที แล้วถึง")))
    assertTrue("invented-number" in check(ok.replace("แล้วถึง", "ใช้เวลาสามชั่วโมง แล้วถึง")))
  }

  @Test fun `unknown place after a cue and invented place noun are rejected`() {
    assertTrue("invented-place" in check(ok.replace("ถึงที่ทำงาน", "ถึงโรงพยาบาล")))
    assertTrue("invented-place" in check(ok.replace("ร้านข้าวลุงสม", "สวนลุมพินี")))
  }

  @Test fun `place noun is fine when the facts have it`() =
    assertEquals(emptyList(), check("เช้านี้ออกจากบ้านตอน 08:30 แล้วไปที่ทำงาน ตอนเที่ยงถึงร้านข้าวลุงสมครับ"))

  @Test fun `quoted title must come from facts and latin only from facts`() {
    assertEquals(emptyList(), check(ok.replace("ครับ", " แล้วเย็นมีนัด “ประชุม Sprint” ครับ")))
    assertTrue("invented-quote" in check(ok.replace("ครับ", " เย็นมี “งานเลี้ยง” ครับ")))
    assertTrue("latin-word" in check(ok.replace("ตอนเที่ยง", "ตอน lunch")))
  }

  @Test fun `particle rules for each style`() {
    assertTrue("missing-particle" in check(ok.removeSuffix("ครับ") + "แล้ว"))
    assertTrue("wrong-particle" in check(ok + "ขอบคุณค่ะครับ"))
    val plain = facts.map { it.removeSuffix("ครับ") }
    fun plainCheck(t: String) = SummaryChecker.check(SummaryCheckInput(t, plain, DiaryStyle())).reasons
    assertTrue("unexpected-particle" in plainCheck(ok))
    assertEquals(emptyList(), plainCheck(ok.removeSuffix("ครับ") + "แล้ว"))
    assertEquals(emptyList(), check(ok.removeSuffix("ครับ") + "ค่ะ", DiaryStyle(EndingParticle.KA)))
  }

  @Test fun `ka particle accepts both kha and ka in appropriate contexts`() {
    val kaStyle = DiaryStyle(EndingParticle.KA)
    // statement with ค่ะ passes
    assertEquals(emptyList(), check(ok.removeSuffix("ครับ") + "ค่ะ", kaStyle))
    // softener with นะคะ passes
    assertEquals(emptyList(), check(ok.removeSuffix("ครับ") + "นะคะ", kaStyle))
    // question with คะ passes
    val qPass = "เมื่อวานนี้ ออกจากบ้านตอน 08:30 แล้วถึงที่ทำงานตอน 09:10 ใช่ไหมคะ"
    assertEquals(emptyList(), SummaryChecker.check(SummaryCheckInput(qPass, facts, kaStyle), minChars = 1).reasons)
    // softener with นะค่ะ is rejected (wrong grammar)
    assertTrue("missing-particle" in check(ok.removeSuffix("ครับ") + "นะค่ะ", kaStyle))
    // statement ending with คะ alone is rejected (statement requires ค่ะ)
    assertTrue("missing-particle" in check(ok.removeSuffix("ครับ") + "คะ", kaStyle))
    // ending in ครับ under KA is not the user's particle (the facts carry ครับ, so it is not "stray")
    assertTrue("missing-particle" in check(ok.removeSuffix("ครับ") + "ค่ะครับ", kaStyle))
    // คะ is not stray for KA
    assertFalse("wrong-particle" in check(ok.removeSuffix("ครับ") + "นะคะ", kaStyle))
  }

  @Test fun `length, script and hidden characters`() {
    assertTrue("too-short" in check("สั้นมากครับ"))
    assertTrue("too-long" in check(ok + "ก".repeat(SummaryChecker.MAX_CHARS)))
    assertTrue("not-thai" in check("Left home at the usual time and reached the office on schedule, then had lunch ครับ"))
    assertTrue("control-chars" in check(ok.replace("เช้านี้", "เช้า​นี้")))
  }

  // Made-up road names as the Thai geocoder writes them ("ถนน ชื่อ", with a space), in chat's fact-line shape.
  private val roads = listOf(
    "- [2026-11-02 08:00] 08:00 ออกจากถนน สายลมเย็นค่ะ",
    "- [2026-11-02 08:46] 08:46 ถึงถนน ทุ่งดาวเรือง ใช้เวลาเดินทางราว 45 นาที อยู่ราว 50 นาทีค่ะ",
    "- [2026-11-02 09:40] 09:40 ถึงถนน ดอกแก้วงาม อยู่ราว 2 ชั่วโมง 25 นาทีค่ะ",
    "- [2026-11-02 12:08] 12:08 ถึงถนน ริมคลองใส แห่งที่ 2 อยู่ราว 1 ชั่วโมงค่ะ",
  )
  private fun roadCheck(text: String) =
    SummaryChecker.check(SummaryCheckInput(text, roads, DiaryStyle(EndingParticle.KA)), minChars = 1).reasons

  @Test fun `road names written without the geocoder's space pass`() {
    val reply = "เมื่อวานนี้ มีการเดินทางจากถนนสายลมเย็น ไปยังถนนทุ่งดาวเรือง และต่อมาถึงถนนดอกแก้วงาม อยู่ราว 2 ชั่วโมง 25 นาทีค่ะ"
    assertEquals(emptyList(), roadCheck(reply))
    assertEquals(emptyList(), roadCheck("ออกจากถนน สายลมเย็น แล้วเดินทางไปยังถนน ทุ่งดาวเรืองค่ะ"))
  }

  @Test fun `a numbered road may be told with or without its number`() {
    assertEquals(emptyList(), roadCheck("ตอนเที่ยงไปถึงถนนริมคลองใส แห่งที่ 2 อยู่ราว 1 ชั่วโมงค่ะ"))
    assertEquals(emptyList(), roadCheck("ตอนเที่ยงไปถึงถนนริมคลองใส อยู่ราว 1 ชั่วโมงค่ะ"))
  }

  @Test fun `a road not in the facts is still caught`() {
    assertTrue("invented-place" in roadCheck("เมื่อวานนี้ เดินทางจากถนนสายลมเย็น ไปยังถนนบึงน้ำใสค่ะ"))
    assertTrue("invented-place" in roadCheck("เมื่อวานนี้ ถึงถนน ดาวเหนือ อยู่ราว 50 นาทีค่ะ"))
    assertTrue("invented-place" in roadCheck("เมื่อวานนี้ ถึงถนนดอกแก้วงาม แล้วแวะที่ตลาดค่ะ"))
  }

  private fun numberCheck(text: String, factLine: String): List<String> =
    SummaryChecker.check(
      SummaryCheckInput(text, listOf(factLine), DiaryStyle(EndingParticle.NONE)),
      minChars = 1,
      maxChars = Int.MAX_VALUE,
    ).reasons

  @Test fun `comma grouped numbers pass exact or stripped and reject garbled commas`() {
    assertEquals(emptyList(), numberCheck("ราคา 1,000 บาท", "ราคา 1,000 บาท"))
    assertEquals(emptyList(), numberCheck("ราคา 1000 บาท", "ราคา 1,000 บาท"))
    assertTrue("invented-number" in numberCheck("ราคา 1,00 บาท", "ราคา 1,000 บาท"))
    assertTrue("invented-number" in numberCheck("ราคา 1,0000 บาท", "ราคา 1,000 บาท"))
    assertTrue("invented-number" in numberCheck("ราคา 100 บาท", "ราคา 1,000 บาท"))
  }

  @Test fun `decimals and percentages preserve precision and percent sign rules`() {
    assertEquals(emptyList(), numberCheck("อัตราสำเร็จ 98.6%", "อัตราสำเร็จ 98.6%"))
    assertEquals(emptyList(), numberCheck("ร้อยละ 98.6", "อัตราสำเร็จ 98.6%"))

    for (garbled in listOf("98.06%", "9.86%", "6.98%", "98%")) {
      val reasons = numberCheck("อัตราสำเร็จ $garbled", "อัตราสำเร็จ 98.6%")
      assertTrue("invented-number" in reasons, "expected invented-number for $garbled, got $reasons")
      assertFalse("invented-time" in reasons, "unexpected invented-time for $garbled: $reasons")
    }

    assertTrue("invented-number" in numberCheck("อุณหภูมิ 98.6%", "อุณหภูมิ 98.6 องศา"))
  }

  @Test fun `thai digits match and catch garbled comma grouping`() {
    assertEquals(emptyList(), numberCheck("ราคา ๑,๐๐๐ บาท", "ราคา 1,000 บาท"))
    assertTrue("invented-number" in numberCheck("ราคา ๑,๐๐ บาท", "ราคา ๑,๐๐๐ บาท"))
    assertTrue("invented-number" in numberCheck("ราคา 1,00 บาท", "ราคา ๑,๐๐๐ บาท"))
  }

  @Test fun `spoken numbers check can be disabled without weakening digit checks`() {
    val spokenPass = SummaryChecker.check(
      SummaryCheckInput("มีสองคน", listOf("จำนวนผู้เข้าร่วม"), DiaryStyle(EndingParticle.NONE)),
      minChars = 1,
      maxChars = Int.MAX_VALUE,
      checkSpokenNumbers = false,
    ).reasons
    assertEquals(emptyList(), spokenPass)

    val digitFail = SummaryChecker.check(
      SummaryCheckInput("มี 2 คน", listOf("จำนวนผู้เข้าร่วม"), DiaryStyle(EndingParticle.NONE)),
      minChars = 1,
      maxChars = Int.MAX_VALUE,
      checkSpokenNumbers = false,
    ).reasons
    assertTrue("invented-number" in digitFail)
  }

  @Test fun `rounding, stray percent, decimal comma grouping, 24h boundary and clock vs decimal strictness`() {
    assertTrue("invented-number" in numberCheck("ประมาณ 12 ชิ้น", "ประมาณ 12.4 ชิ้น"))
    assertTrue("invented-number" in numberCheck("ลด 50%", "ลด 50 บาท"))
    assertEquals(emptyList(), numberCheck("ราคา 1,000.50 บาท", "ราคา 1,000.50 บาท"))

    assertEquals(emptyList(), numberCheck("ยอด 24.00 บาท", "ยอด 24.00 บาท"))
    val outOfClock = numberCheck("เวลา 24.00", "เวลา 00:00")
    assertTrue("invented-number" in outOfClock)
    assertFalse("invented-time" in outOfClock)

    assertEquals(emptyList(), numberCheck("ค่า 12.50", "ค่า 12.50"))
    assertEquals(emptyList(), numberCheck("เวลา 12.50", "เวลา 12:50"))
    assertTrue("invented-time" in numberCheck("เวลา 12.50", "เวลา 12.05"))
  }
}
