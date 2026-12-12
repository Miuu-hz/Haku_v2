package com.bbpillow.haku.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CategoryAnswerGuardTest {
  private fun ctx(text: String) = CategoryAskContext(
    scopeLabel = "ทดสอบ",
    pageCount = 1,
    sources = listOf(AskSource(1, "p-1", "เอกสาร", 1_000L)),
    text = text,
  )

  @Test fun exactAndValidCommaStrippedNumbersPass() {
    val c = ctx("[1] ราคา 1,000 บาท")

    val exact = CategoryAsk.guardAnswer("ราคา 1,000 บาท [1]", "ราคาเท่าไร", c)
    assertTrue(exact.ok)
    assertEquals(emptyList(), exact.flaggedReasons)
    assertEquals("ราคา 1,000 บาท [1]", exact.text)

    val stripped = CategoryAsk.guardAnswer("ราคา 1000 บาท [1]", "ราคาเท่าไร", c)
    assertTrue(stripped.ok)
    assertEquals("ราคา 1000 บาท [1]", stripped.text)
  }

  @Test fun garbledCommaAndDigitCountsAreFlaggedWithWarningPrepended() {
    val c = ctx("[1] ราคา 1,000 บาท")
    for (bad in listOf("ราคา 1,00 บาท [1]", "ราคา 100 บาท [1]", "ราคา 1,0000 บาท [1]")) {
      val out = CategoryAsk.guardAnswer(bad, "ราคาเท่าไร", c)
      assertFalse(out.ok, "expected failure for: $bad")
      assertTrue("invented-number" in out.flaggedReasons, "got ${out.flaggedReasons}")
      assertEquals("${CategoryAsk.NUMBER_WARNING}\n\n$bad", out.text)
    }
  }

  @Test fun percentagesAndDecimalsCatchGarbledValuesAndInventedPercent() {
    val pctCtx = ctx("[1] อัตราสำเร็จ 98.6%")
    assertTrue(CategoryAsk.guardAnswer("อัตราสำเร็จ 98.6% [1]", "อัตราเท่าไร", pctCtx).ok)
    assertTrue(CategoryAsk.guardAnswer("ร้อยละ 98.6 [1]", "อัตราเท่าไร", pctCtx).ok)

    for (garbled in listOf("98.06%", "9.86%", "6.98%", "98%")) {
      val out = CategoryAsk.guardAnswer("อัตราสำเร็จ $garbled [1]", "อัตราเท่าไร", pctCtx)
      assertFalse(out.ok, "expected failure for: $garbled")
      assertTrue("invented-number" in out.flaggedReasons, "got ${out.flaggedReasons} for $garbled")
      assertFalse("invented-time" in out.flaggedReasons, "unexpected invented-time for $garbled")
    }

    val tempCtx = ctx("[1] อุณหภูมิ 98.6 องศา")
    val inventedPct = CategoryAsk.guardAnswer("อุณหภูมิ 98.6% [1]", "อุณหภูมิเท่าไร", tempCtx)
    assertFalse(inventedPct.ok)
    assertTrue("invented-number" in inventedPct.flaggedReasons)
  }

  @Test fun thaiNumeralsPassWhenMatchingAndCatchGarbling() {
    val arabicCtx = ctx("[1] ราคา 1,000 บาท")
    assertTrue(CategoryAsk.guardAnswer("ราคา ๑,๐๐๐ บาท [1]", "ราคาเท่าไร", arabicCtx).ok)

    val thaiCtx = ctx("[1] ราคา ๑,๐๐๐ บาท")
    for (bad in listOf("ราคา ๑,๐๐ บาท [1]", "ราคา 1,00 บาท [1]")) {
      val out = CategoryAsk.guardAnswer(bad, "ราคาเท่าไร", thaiCtx)
      assertFalse(out.ok, "expected failure for: $bad")
      assertTrue("invented-number" in out.flaggedReasons)
    }
  }

  @Test fun inventedTimeIsFlagged() {
    val c = ctx("[1] เปิด 08:30")
    val out = CategoryAsk.guardAnswer("เปิด 09:30 [1]", "เปิดกี่โมง", c)
    assertFalse(out.ok)
    assertTrue("invented-time" in out.flaggedReasons)
    assertTrue(out.text.startsWith(CategoryAsk.NUMBER_WARNING))
  }

  @Test fun citationMarkersAndQuestionNumbersAreNotFlagged() {
    // Context intentionally omits [1]/[2] and 2026 to prove CITE stripping and question facts
    val c = CategoryAskContext(
      scopeLabel = "งาน",
      pageCount = 1,
      sources = listOf(AskSource(1, "p-1", "ยอดขาย", 1_000L), AskSource(2, "p-2", "สรุป", 1_000L)),
      text = "ยอดขาย 500 บาท",
    )
    val out = CategoryAsk.guardAnswer("ปี 2026 ยอดขาย 500 บาท [1][2]", "ยอดขายปี 2026 เท่าไร", c)
    assertTrue(out.ok, "unexpected reasons: ${out.flaggedReasons}")
  }

  @Test fun categoryProseWithEnglishLowThaiRatioParticlesQuotesAndPlacesDoesNotFalsePositive() {
    val c = ctx("[1] คู่มือ v2 ค่าบริการ 250 บาท เปิด 08:30")
    val answer = "API handbook.txt “v2” ค่าบริการ 250 บาท เวลา 08:30 ที่ร้านกาแฟใกล้โรงพยาบาลค่ะ ครับ"
    val out = CategoryAsk.guardAnswer(answer, "ค่าบริการเท่าไร", c)
    assertTrue(out.ok, "unexpected reasons: ${out.flaggedReasons}")
    assertEquals(answer, out.text)
  }

  @Test fun thaiSpokenQuantitiesAreNotFlaggedInCategoryAnswers() {
    val c = ctx("[1] เอกสาร\nจำนวนผู้เข้าร่วม 2")
    for (ans in listOf("มีสองคน [1]", "ทำสามครั้ง ห้าแห่ง [1]")) {
      val out = CategoryAsk.guardAnswer(ans, "มีกี่คน", c)
      assertTrue(out.ok, "unexpected reasons for '$ans': ${out.flaggedReasons}")
      assertEquals(emptyList(), out.flaggedReasons)
      assertEquals(ans, out.text)
    }
  }

  @Test fun chunkHeaderNumbersCannotWhitelistHallucinatedNumbers() {
    val c = ctx("[1] คู่มือ (ไฟล์ doc2.pdf · ช่วงที่ 3/40)\nราคา 500 บาท")

    for (hallucinated in listOf("ราคา 3 บาท [1]", "ราคา 40 บาท [1]", "ราคา 1 บาท [1]", "ไฟล์ doc2 ราคา 2 บาท [1]")) {
      val out = CategoryAsk.guardAnswer(hallucinated, "ราคาเท่าไร", c)
      assertFalse(out.ok, "expected failure for: $hallucinated")
      assertTrue("invented-number" in out.flaggedReasons, "got ${out.flaggedReasons} for $hallucinated")
    }

    val valid = CategoryAsk.guardAnswer("ราคา 500 บาท [1]", "ราคาเท่าไร", c)
    assertTrue(valid.ok, "unexpected reasons: ${valid.flaggedReasons}")
  }

  @Test fun markerOnlyAnswerReturnsFallbackTextWhilePreservingCitations() {
    val sources4 = (1..4).map { i -> AskSource(i, "p-$i", "เอกสาร $i", 1_000L + i) }
    val c = CategoryAskContext(
      scopeLabel = "ทดสอบ",
      pageCount = 4,
      sources = sources4,
      text = "[4] เนื้อหาสำคัญ 500 บาท",
    )

    val out4 = CategoryAsk.guardAnswer("[4]", "ถาม", c)
    assertFalse(out4.ok)
    assertEquals(listOf("marker-only"), out4.flaggedReasons)
    assertEquals(CategoryAsk.MARKER_ONLY_FALLBACK, out4.text)
    val cites4 = CategoryAsk.citations("[4]", c)
    assertEquals(listOf("p-4"), cites4.map { it.source.group })
    assertEquals(listOf("[4]"), cites4.map { it.label })

    val outMulti = CategoryAsk.guardAnswer(" [1] [2] ", "ถาม", c)
    assertEquals(listOf("marker-only"), outMulti.flaggedReasons)
    assertEquals(CategoryAsk.MARKER_ONLY_FALLBACK, outMulti.text)
  }
}
