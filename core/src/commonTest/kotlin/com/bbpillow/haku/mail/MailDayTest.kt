package com.bbpillow.haku.mail

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MailDayTest {
  private fun mail(
    id: String,
    category: MailCategory,
    capturedUtcMs: Long = 1_700_000_000_000L,
    urgent: Boolean = false,
  ) = ImportantMailRecord(
    id = id,
    packageName = "com.google.android.gm",
    appName = "Gmail",
    sender = "Sender",
    subject = "Subject $id",
    preview = "",
    dueDay = null,
    urgent = urgent,
    capturedUtcMs = capturedUtcMs,
    expiresUtcMs = capturedUtcMs + 86_400_000L,
    category = category,
  )

  @Test fun groupsOrderByEnumWithNewsLastAndUrgentThenNewestInside() {
    val mails = listOf(
      mail("news-1", MailCategory.NEWS, capturedUtcMs = 500, urgent = true),
      mail("doc-old", MailCategory.DOCUMENT, capturedUtcMs = 100),
      mail("reply-old", MailCategory.REPLY, capturedUtcMs = 100),
      mail("reply-new", MailCategory.REPLY, capturedUtcMs = 300),
      mail("reply-urgent", MailCategory.REPLY, capturedUtcMs = 50, urgent = true),
    )

    val groups = MailDay.groups(mails)
    assertEquals(
      listOf(MailCategory.REPLY, MailCategory.DOCUMENT, MailCategory.NEWS),
      groups.map { it.category },
    )
    assertEquals(listOf("reply-urgent", "reply-new", "reply-old"), groups[0].mails.map { it.id })
    assertEquals(emptyList(), MailDay.groups(emptyList()))
  }

  @Test fun briefLineFormatsCountsExcludesNewsAndReturnsNullWhenEmptyOrNewsOnly() {
    assertNull(MailDay.briefLine(emptyList()))
    assertNull(MailDay.briefLine(listOf(mail("n1", MailCategory.NEWS), mail("n2", MailCategory.NEWS))))

    val day = listOf(
      mail("r1", MailCategory.REPLY),
      mail("r2", MailCategory.REPLY),
      mail("w1", MailCategory.WORK),
      mail("d1", MailCategory.DOCUMENT),
      mail("m1", MailCategory.MEETING),
      mail("g1", MailCategory.GENERAL),
      mail("n1", MailCategory.NEWS),
      mail("n2", MailCategory.NEWS),
    )
    assertEquals("เมลวันนี้ 6 ฉบับ · ต้องตอบ 2 · ต้องทำ 1", MailDay.briefLine(day))
    assertEquals("เมลวันนี้ 2 ฉบับ", MailDay.briefLine(listOf(mail("d1", MailCategory.DOCUMENT), mail("g1", MailCategory.GENERAL))))
  }
}
