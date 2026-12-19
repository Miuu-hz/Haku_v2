package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.memory.MemoryFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationWorkRuleTest {
  private val tz = 7 * 60
  private val posted = requireNotNull(MemoryFormat.parseUtc("2026-10-28T03:00:00.000Z")) // Wed 28 Oct 2026 10:00 Bangkok

  @Test fun capturesStrongThaiEnglishAndQualifiedBroadWorkCues() {
    val thaiBodies = listOf(
      "ช่วยส่งใบเสนอราคาให้ลูกค้าภายในพรุ่งนี้ด้วยนะ",
      "รบกวนตรวจสัญญาโครงการใหม่ก่อนกำหนดส่งวันศุกร์",
      "ขออนุมัติงบจัดซื้อด่วนครับ",
      "ประชุมทีมออกแบบพรุ่งนี้",
      "รบกวนตรวจรายงานหน่อยค่ะ",
      "ส่งเอกสารก่อน 15:00 นะ",
      "ส่งงานด่วนครับ",
    )
    thaiBodies.forEach { body ->
      val cue = assertNotNull(
        NotificationWorkRule.extract("jp.naver.line.android", "LINE", "พี่เอ", body, posted, tz),
        body,
      )
      assertTrue(cue.actionSummary.isNotBlank())
    }

    val englishBodies = listOf(
      "Please review the Q4 proposal before Friday deadline",
      "Need your approval on the vendor invoice",
      "Could you send the updated deck today?",
    )
    englishBodies.forEach { body ->
      val cue = assertNotNull(
        NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Alice", body, posted, tz),
        body,
      )
      assertEquals("Gmail", cue.appName)
    }
  }

  @Test fun dropsBroadVerbsAndRequestsWithoutWorkContext() {
    val casual = listOf(
      "ฝากซื้อข้าวหน่อย",
      "ช่วยหน่อยนะ",
      "ส่งแล้วนะ",
      "ช่วยดูให้หน่อย",
      "ฝากดูสไลด์ให้หน่อยค่ะ",
      "ตรวจดูแล้วเรียบร้อย",
      "รบกวนดูให้หน่อย",
    )
    casual.forEach { body ->
      assertNull(
        NotificationWorkRule.extract("jp.naver.line.android", "LINE", "พี่เอ", body, posted, tz),
        "Should have dropped broad/casual text: $body",
      )
    }
  }

  @Test fun dropsChitChatOtpsBankAlertsPromosNewslettersAndLiveStreams() {
    val noise = listOf(
      "สวัสดีครับ กินข้าวหรือยัง",
      "5555 โอเคเลย ฝันดีนะ",
      "รหัส OTP ของคุณคือ 482910 ใช้ภายใน 5 นาที",
      "Your verification code is 991204",
      "เงินเข้าบัญชี xxx-x-12345 จำนวน 5,000.00 บาท ยอดคงเหลือ 12,000.00 บาท",
      "รายการใช้จ่ายบัตรเครดิต K PLUS จำนวน 350.00 บาท",
      "Flash sale! ส่วนลด 50% ส่งฟรีวันนี้เท่านั้น คลิก unsubscribe เพื่อยกเลิกการรับข่าวสาร",
      "โปรโมชั่นพิเศษประจำเดือน กดรับสิทธิ์เลย",
      "กำลังถ่ายทอดสดตอนนี้ เจอกันในไลฟ์ 2 ทุ่ม",
      "Brand X is live now! Watch the stream",
    )
    noise.forEach { body ->
      assertNull(
        NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Sender", body, posted, tz),
        "Should have dropped: $body",
      )
    }
    assertNull(NotificationWorkRule.extract(NotificationWorkRule.OWN_PACKAGE, "Haku", "Haku", "ส่งงานด่วน", posted, tz))
    assertNull(NotificationWorkRule.extract("com.kbank.kplus", "K PLUS", "KBank", "กรุณาส่งเอกสาร", posted, tz))
  }

  @Test fun slashDateRejectsFractionsAnd247WhileAcceptingValidDates() {
    // Rejected slash patterns -> dueDay = null
    listOf(
      "ขออนุมัติบริการ 24/7 ด่วน",
      "ขออนุมัติลด 1/2 ราคา",
      "ขออนุมัติงบ 3/4 ของทั้งหมด",
      "ขออนุมัติ 3/4% ของยอด",
      "ขออนุมัติวันที่ 32/13",
      "ขออนุมัติ 15/01/20",
    ).forEach { body ->
      val cue = assertNotNull(NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Alice", body, posted, tz), body)
      assertNull(cue.dueDay, "Expected null dueDay for: $body")
    }

    // Accepted slash dates
    assertEquals("2027-01-15", assertNotNull(NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Alice", "ขออนุมัติวันที่ 15/01", posted, tz)).dueDay)
    assertEquals("2026-11-15", assertNotNull(NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Alice", "ขออนุมัติ 15/11/2026", posted, tz)).dueDay)
    assertEquals("2026-11-15", assertNotNull(NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Alice", "ขออนุมัติ 15/11/2569", posted, tz)).dueDay)
    assertEquals("2026-11-15", assertNotNull(NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Alice", "ขออนุมัติ 15/11/69", posted, tz)).dueDay)
    assertEquals("2026-11-15", assertNotNull(NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Alice", "Please review due 15/11", posted, tz)).dueDay)
  }

  @Test fun truncatesSenderAndSummaryAndClampsExpiryToSevenDays() {
    val longSender = "ผู้จัดการฝ่ายขายอาวุโสประจำภาคกลางและตะวันออกทั้งหมด"
    val longBody = "สวัสดีครับ\nรบกวนช่วยตรวจใบเสนอราคาและเอกสารประกอบการประชุมโครงการพัฒนาแพลตฟอร์มใหม่ทั้งหมดส่งพรุ่งนี้ด้วยนะครับ ขอบคุณครับ"
    val cue = assertNotNull(
      NotificationWorkRule.extract("com.google.android.gm", "Gmail", longSender, longBody, posted, tz),
    )
    assertTrue(cue.senderLabel.length <= NotificationWorkRule.MAX_SENDER_CHARS)
    assertTrue(cue.actionSummary.length <= NotificationWorkRule.MAX_ACTION_CHARS)
    assertEquals("2026-10-29", cue.dueDay)
    assertTrue(!cue.actionSummary.contains("สวัสดีครับ"))

    val farFutureCue = assertNotNull(
      NotificationWorkRule.extract("com.google.android.gm", "Gmail", "Alice", "ขออนุมัติวันที่ 25/12/2026", posted, tz),
    )
    assertEquals("2026-12-25", farFutureCue.dueDay)
    assertEquals(posted + NotificationWorkRule.MAX_TTL_MS, farFutureCue.expiresUtcMs)
  }
}
