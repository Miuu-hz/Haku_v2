package com.bbpillow.haku.mail

import com.bbpillow.haku.memory.MemoryFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImportantMailRuleTest {
  private val tz = 7 * 60
  private val posted = requireNotNull(MemoryFormat.parseUtc("2026-10-28T03:00:00.000Z")) // Wed 28 Oct 2026 10:00 Bangkok

  @Test fun capturesThaiRequestWithDeadline() {
    val draft = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = "com.google.android.gm",
          appName = "Gmail",
          sender = "พี่เอ",
          subject = "รบกวนตรวจใบเสนอราคาโครงการใหม่",
          preview = "รบกวนตรวจใบเสนอราคาโครงการใหม่\nขอภายในพรุ่งนี้ก่อนเที่ยงนะครับ",
          postedUtcMs = posted,
          tzOffsetMinutes = tz,
        ),
      ),
    )
    assertEquals("com.google.android.gm", draft.packageName)
    assertEquals("Gmail", draft.appName)
    assertEquals("พี่เอ", draft.sender)
    assertEquals("รบกวนตรวจใบเสนอราคาโครงการใหม่", draft.subject)
    assertEquals("ขอภายในพรุ่งนี้ก่อนเที่ยงนะครับ", draft.preview)
    assertEquals("2026-10-29", draft.dueDay)
    assertTrue(draft.urgent)
    assertEquals(posted, draft.capturedUtcMs)
    assertEquals(posted + 7L * 86_400_000L, draft.expiresUtcMs)
  }

  @Test fun yearInAConfirmationRequestIsNotAnOtp() {
    fun mail(subject: String) = ImportantMailRule.extract(
      ImportantMailInput("com.google.android.gm", "Gmail", "พี่เอ", subject, null, posted, tz),
    )
    assertEquals(MailCategory.REPLY, assertNotNull(mail("กรุณายืนยันนัดวันที่ 15/12/2569")).category)
    assertNull(mail("ยืนยันอีเมลของคุณ 482913"))
    assertNull(mail("รหัสของคุณคือ 4821"))
  }

  @Test fun capturesEnglishInvoice() {
    val draft = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = "com.microsoft.office.outlook",
          appName = "Outlook",
          sender = "Billing Team",
          subject = "Invoice #INV-2026-108 for October",
          preview = "Please review and approve by 15/11/2026.",
          postedUtcMs = posted,
          tzOffsetMinutes = tz,
        ),
      ),
    )
    assertEquals("Outlook", draft.appName)
    assertEquals("Billing Team", draft.sender)
    assertEquals("Invoice #INV-2026-108 for October", draft.subject)
    assertEquals("Please review and approve by 15/11/2026.", draft.preview)
    assertEquals("2026-11-15", draft.dueDay)
    assertFalse(draft.urgent)
  }

  @Test fun keepsNewsletterAndPromoAsNewsWithoutPreview() {
    val cases = listOf(
      "Weekly Tech Newsletter" to "Top stories this week. Click unsubscribe to stop receiving emails.",
      "Flash sale 50% off today!" to "โปรโมชั่นพิเศษประจำเดือน กดรับสิทธิ์เลย",
      "Invoice summary" to "View in browser or click unsubscribe to opt out of this newsletter",
    )
    cases.forEach { (subject, preview) ->
      val draft = assertNotNull(
        ImportantMailRule.extract(
          ImportantMailInput("com.google.android.gm", "Gmail", "News", subject, preview, posted, tz),
        ),
        "Should keep promo/newsletter as NEWS: $subject",
      )
      assertEquals(MailCategory.NEWS, draft.category)
      assertEquals("", draft.preview)
      assertNull(draft.dueDay)
      assertFalse(draft.urgent)
      assertEquals(posted + 86_400_000L, draft.expiresUtcMs)
    }
  }

  @Test fun dropsOtp() {
    val cases = listOf(
      "Your verification code" to "Use OTP 482910 to sign in within 5 minutes",
      "Login alert" to "รหัส OTP ของคุณคือ 991204",
      "Security code" to "Your one-time password is 123456",
    )
    cases.forEach { (subject, preview) ->
      assertNull(
        ImportantMailRule.extract(
          ImportantMailInput("com.google.android.gm", "Gmail", "Service", subject, preview, posted, tz),
        ),
        "Should drop OTP: $subject",
      )
    }
  }

  @Test fun dropsBankAlert() {
    val cases = listOf(
      "แจ้งเตือนรายการเงินเข้าบัญชี" to "ยอดคงเหลือ 25,000.00 บาท",
      "Transaction alert" to "รายการใช้จ่ายบัตรเครดิต K PLUS จำนวน 350.00 บาท",
      "Payment confirmation" to "โอนเงินสำเร็จ พร้อมเพย์ รหัสอ้างอิง 123456",
    )
    cases.forEach { (subject, preview) ->
      assertNull(
        ImportantMailRule.extract(
          ImportantMailInput("com.google.android.gm", "Gmail", "KBank", subject, preview, posted, tz),
        ),
        "Should drop bank alert: $subject",
      )
    }
  }

  @Test fun stripsDuplicateSubjectFromPreviewAndPreservesNonPrefix() {
    val exactRepeat = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = "com.google.android.gm",
          appName = "Gmail",
          sender = "Alice",
          subject = "Q4 Contract Approval",
          preview = "Q4 Contract Approval",
          postedUtcMs = posted,
          tzOffsetMinutes = tz,
        ),
      ),
    )
    assertEquals("", exactRepeat.preview)

    val withBody = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = "com.google.android.gm",
          appName = "Gmail",
          sender = "Alice",
          subject = "Q4 Contract Approval",
          preview = "Q4 Contract Approval\nPlease sign before Friday.",
          postedUtcMs = posted,
          tzOffsetMinutes = tz,
        ),
      ),
    )
    assertEquals("Please sign before Friday.", withBody.preview)

    val partialWordNotStripped = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = "com.samsung.android.email.provider",
          appName = "Samsung Email",
          sender = "Bob",
          subject = "Invoice",
          preview = "Invoices attached for approval.",
          postedUtcMs = posted,
          tzOffsetMinutes = tz,
        ),
      ),
    )
    assertEquals("Invoices attached for approval.", partialWordNotStripped.preview)
  }

  @Test fun truncatesOverLongSenderSubjectAndPreview() {
    val longSender = "ผู้จัดการฝ่ายขายอาวุโสประจำภาคกลางและตะวันออกทั้งหมดในองค์กร"
    val longSubject = "รบกวนอนุมัติใบเสนอราคาโครงการพัฒนาระบบบันทึกข้อมูลภายในองค์กรประจำไตรมาสที่สี่ปีนี้ทั้งหมดด้วยครับ"
    val longPreview = "$longSubject\n" + "รายละเอียดเอกสารประกอบการพิจารณาอนุมัติงบประมาณจัดซื้ออุปกรณ์สำนักงานประจำปี ".repeat(6)
    val draft = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = "com.google.android.gm",
          appName = "Gmail",
          sender = longSender,
          subject = longSubject,
          preview = longPreview,
          postedUtcMs = posted,
          tzOffsetMinutes = tz,
        ),
      ),
    )
    assertTrue(draft.sender.length <= ImportantMailRule.MAX_SENDER_CHARS)
    assertTrue(draft.subject.length <= ImportantMailRule.MAX_SUBJECT_CHARS)
    assertTrue(draft.preview.length <= ImportantMailRule.MAX_PREVIEW_CHARS)
    assertTrue(draft.sender.endsWith("…"))
    assertTrue(draft.subject.endsWith("…"))
    assertTrue(draft.preview.endsWith("…"))
    assertFalse(draft.preview.startsWith("รบกวนอนุมัติใบเสนอราคา"))
  }

  @Test fun urgentFlagAndNonMailFilter() {
    val urgentByWord = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput("com.google.android.gm", "Gmail", "Boss", "ขออนุมัติงบด่วน", null, posted, tz),
      ),
    )
    assertTrue(urgentByWord.urgent)

    val notExpressway = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput("com.google.android.gm", "Gmail", "Admin", "ใบแจ้งหนี้ค่าทางด่วนประจำเดือน", "กรุณาตรวจสอบยอดภายใน 15/11/2026", posted, tz),
      ),
    )
    assertFalse(notExpressway.urgent)

    assertNull(
      ImportantMailRule.extract(
        ImportantMailInput("jp.naver.line.android", "LINE", "Boss", "ขออนุมัติงบด่วน", null, posted, tz),
      ),
    )
  }

  @Test fun deterministicIdMatchesAcrossRepost() {
    val first = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput("com.google.android.gm", "Gmail", "Alice", "Please review invoice", "Please review invoice", posted, tz),
      ),
    )
    val repost = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput("com.google.android.gm", "Gmail", "Alice", "Please review invoice", "Please review invoice\nUpdated snippet", posted, tz),
      ),
    )
    assertEquals(first.id, repost.id)
  }

  @Test fun capturesGeneralMailWithoutWorkCueForSevenDays() {
    val draft = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = "com.google.android.gm",
          appName = "Gmail",
          sender = "เพื่อน",
          subject = "รูปทริปเชียงใหม่",
          preview = "ส่งรูปมาให้ดูนะ",
          postedUtcMs = posted,
          tzOffsetMinutes = tz,
        ),
      ),
    )
    assertEquals(MailCategory.GENERAL, draft.category)
    assertEquals("ส่งรูปมาให้ดูนะ", draft.preview)
    assertEquals(posted + 7L * 86_400_000L, draft.expiresUtcMs)
  }

  @Test fun dropsSummaryNotificationsAndBlankSubject() {
    val summaries = listOf(
      "3 new messages",
      "1 new message",
      "99+ new messages",
      "ข้อความใหม่ 3 รายการ",
      "   ",
      "",
    )
    summaries.forEach { subject ->
      assertNull(
        ImportantMailRule.extract(
          ImportantMailInput("com.google.android.gm", "Gmail", "Gmail", subject, "Alice: Hi", posted, tz),
        ),
        "Should drop summary: '$subject'",
      )
    }
  }

  @Test fun expiryIsNeverEarlierThanTwentyFourHoursAfterPosting() {
    val lateEvening = requireNotNull(MemoryFormat.parseUtc("2026-10-28T15:00:00.000Z")) // 22:00 Bangkok
    val draft = assertNotNull(
      ImportantMailRule.extract(
        ImportantMailInput(
          packageName = "com.google.android.gm",
          appName = "Gmail",
          sender = "Boss",
          subject = "ขออนุมัติงบวันนี้",
          preview = "ช่วยอนุมัติวันนี้ด้วยครับ",
          postedUtcMs = lateEvening,
          tzOffsetMinutes = tz,
        ),
      ),
    )
    assertEquals("2026-10-28", draft.dueDay)
    assertTrue(draft.expiresUtcMs >= lateEvening + 86_400_000L)
  }
}
