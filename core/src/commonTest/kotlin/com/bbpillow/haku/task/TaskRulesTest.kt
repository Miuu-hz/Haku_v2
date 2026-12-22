package com.bbpillow.haku.task

import com.bbpillow.haku.memory.MemoryFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TaskRulesTest {
  @Test fun urgencyExactAt48HoursJustOverPastAndNoDue() {
    val now = 1700000000000L
    val base = TaskRecord(id = "1", title = "Task", dueUtcMs = null, important = false, createdUtcMs = now)

    // Urgency exactly at 48 hours is urgent
    val exact48h = base.copy(dueUtcMs = now + TaskRules.URGENT_WINDOW_MS)
    assertTrue(TaskRules.isUrgent(exact48h, now))

    // Just over is not urgent
    val justOver48h = base.copy(dueUtcMs = now + TaskRules.URGENT_WINDOW_MS + 1L)
    assertFalse(TaskRules.isUrgent(justOver48h, now))

    // Past is urgent
    val past = base.copy(dueUtcMs = now - 1L)
    assertTrue(TaskRules.isUrgent(past, now))

    // No due is not urgent
    val noDue = base.copy(dueUtcMs = null)
    assertFalse(TaskRules.isUrgent(noDue, now))
  }

  @Test fun allFourQuadrants() {
    val now = 1700000000000L
    val urgentDue = now + 3600_000L
    val notUrgentDue = now + TaskRules.URGENT_WINDOW_MS + 3600_000L

    val importantUrgent = TaskRecord("1", "A", urgentDue, important = true, createdUtcMs = now)
    val important = TaskRecord("2", "B", notUrgentDue, important = true, createdUtcMs = now)
    val urgent = TaskRecord("3", "C", urgentDue, important = false, createdUtcMs = now)
    val someday = TaskRecord("4", "D", notUrgentDue, important = false, createdUtcMs = now)
    val somedayNoDue = TaskRecord("5", "E", null, important = false, createdUtcMs = now)

    assertEquals(TaskQuadrant.IMPORTANT_URGENT, TaskRules.quadrantOf(importantUrgent, now))
    assertEquals(TaskQuadrant.IMPORTANT, TaskRules.quadrantOf(important, now))
    assertEquals(TaskQuadrant.URGENT, TaskRules.quadrantOf(urgent, now))
    assertEquals(TaskQuadrant.SOMEDAY, TaskRules.quadrantOf(someday, now))
    assertEquals(TaskQuadrant.SOMEDAY, TaskRules.quadrantOf(somedayNoDue, now))
  }

  @Test fun countsIgnoreDoneTasks() {
    val now = 1700000000000L
    val urgentDue = now + 3600_000L
    val notUrgentDue = now + TaskRules.URGENT_WINDOW_MS + 3600_000L

    val tasks = listOf(
      TaskRecord("1", "Open IU", urgentDue, important = true, createdUtcMs = now, doneUtcMs = null),
      TaskRecord("2", "Done IU", urgentDue, important = true, createdUtcMs = now, doneUtcMs = now),
      TaskRecord("3", "Open Imp", notUrgentDue, important = true, createdUtcMs = now, doneUtcMs = null),
      TaskRecord("4", "Done Imp", notUrgentDue, important = true, createdUtcMs = now, doneUtcMs = now),
      TaskRecord("5", "Open Urg", urgentDue, important = false, createdUtcMs = now, doneUtcMs = null),
      TaskRecord("6", "Done Urg", urgentDue, important = false, createdUtcMs = now, doneUtcMs = now),
      TaskRecord("7", "Open Someday", notUrgentDue, important = false, createdUtcMs = now, doneUtcMs = null),
      TaskRecord("8", "Done Someday", notUrgentDue, important = false, createdUtcMs = now, doneUtcMs = now),
    )

    val counts = TaskRules.counts(tasks, now)
    assertEquals(1, counts.importantUrgent)
    assertEquals(1, counts.important)
    assertEquals(1, counts.urgent)
    assertEquals(1, counts.someday)
    assertEquals(4, counts.total)
  }

  @Test fun cleanTitleBlankNewlinesAndLengthCap() {
    assertNull(TaskRules.cleanTitle(""))
    assertNull(TaskRules.cleanTitle("   "))
    assertNull(TaskRules.cleanTitle(" \n \r\n \t "))

    assertEquals("Line one Line two Line three", TaskRules.cleanTitle("Line one\nLine two\r\nLine three"))

    val longTitle = "a".repeat(250)
    val cleaned = TaskRules.cleanTitle(longTitle)
    assertNotNull(cleaned)
    assertEquals(TaskRules.MAX_TITLE_CHARS, cleaned.length)
    assertEquals("a".repeat(TaskRules.MAX_TITLE_CHARS), cleaned)
  }

  @Test fun dueOfDayAtUtcPlus7For20261105EqualsLastMillisecondOfLocalDay() {
    val tz = 420
    val due = TaskRules.dueOfDay("2026-11-05", tz)
    val expectedUtcMs = requireNotNull(MemoryFormat.parseUtc("2026-11-05T16:59:59.999Z"))
    assertEquals(expectedUtcMs, due)
  }

  @Test fun dayOfRoundTripsWithDueOfDay() {
    val tz = 420
    val days = listOf("2026-01-01", "2026-11-05", "2026-12-31", "2028-02-29")
    for (day in days) {
      val dueMs = TaskRules.dueOfDay(day, tz)
      val roundTrip = TaskRules.dayOf(dueMs, tz)
      assertEquals(day, roundTrip)
    }
  }

  @Test fun normalizedEnforcesDoneConsistencyBothWays() {
    val openWithDoneStatus = TaskRecord(
      id = "t1",
      title = "Task",
      dueUtcMs = null,
      important = false,
      createdUtcMs = 1000L,
      doneUtcMs = null,
      status = TaskStatus.DONE,
    ).normalized()
    assertEquals(TaskStatus.NOT_STARTED, openWithDoneStatus.status)
    assertNull(openWithDoneStatus.doneUtcMs)

    val doneWithWaitingStatus = TaskRecord(
      id = "t2",
      title = "Task",
      dueUtcMs = null,
      important = false,
      createdUtcMs = 1000L,
      doneUtcMs = 1500L,
      status = TaskStatus.WAITING_REPLY,
    ).normalized()
    assertEquals(TaskStatus.DONE, doneWithWaitingStatus.status)
    assertEquals(1500L, doneWithWaitingStatus.doneUtcMs)
  }

  @Test fun generateCodeAlphabetLengthAndCollisionAvoidance() {
    val forbidden = setOf('0', 'O', '1', 'I')
    val first = TaskRules.generateCode(emptySet(), seed = 1700000000000L)
    assertEquals(TaskRules.CODE_LENGTH, first.length)
    assertTrue(first.all { it in TaskRules.CODE_ALPHABET && it !in forbidden })

    val second = TaskRules.generateCode(setOf(first.lowercase()), seed = 1700000000000L)
    assertEquals(TaskRules.CODE_LENGTH, second.length)
    assertTrue(second != first)
    assertTrue(second.all { it in TaskRules.CODE_ALPHABET && it !in forbidden })

    val seen = mutableSetOf<String>()
    for (i in 1L..200L) {
      val code = TaskRules.generateCode(seen, seed = i)
      assertEquals(TaskRules.CODE_LENGTH, code.length)
      assertTrue(code.all { it in TaskRules.CODE_ALPHABET && it !in forbidden })
      assertTrue(seen.add(code))
    }
  }

  @Test fun cleanReplyCollapsesWhitespaceAndCapsAt200WithoutLoneHighSurrogate() {
    assertNull(TaskRules.cleanReply(" \n\t "))
    assertEquals("รับทราบครับ เดี๋ยวส่งให้", TaskRules.cleanReply("รับทราบครับ\n\n  เดี๋ยวส่งให้  "))

    val long500 = "ก".repeat(250) + "\n" + "ข".repeat(250)
    val cleaned = TaskRules.cleanReply(long500)
    assertNotNull(cleaned)
    assertEquals(TaskRules.MAX_REPLY_CHARS, cleaned.length)

    // 199 BMP chars + 1 surrogate pair (emoji 😀 = \uD83D\uDE00) -> high surrogate at 199 must be dropped
    val boundary = "a".repeat(199) + "\uD83D\uDE00"
    val safe = TaskRules.cleanReply(boundary)
    assertNotNull(safe)
    assertEquals(199, safe.length)
    assertFalse(safe.last().isHighSurrogate())
  }

  @Test fun cleanAssigneeAndPhoneValidation() {
    assertNull(TaskRules.cleanAssignee(null))
    assertNull(TaskRules.cleanAssignee("  "))
    assertNull(TaskRules.cleanAssignee("ฉัน"))
    assertNull(TaskRules.cleanAssignee(" ฉัน\n"))
    assertEquals("คุณบี ฝ่ายขาย", TaskRules.cleanAssignee("  คุณบี\nฝ่ายขาย "))
    assertEquals(TaskRules.MAX_ASSIGNEE_CHARS, TaskRules.cleanAssignee("ก".repeat(100))?.length)

    assertNull(TaskRules.cleanPhone(null))
    assertNull(TaskRules.cleanPhone("abc"))
    assertNull(TaskRules.cleanPhone("12"))
    assertEquals("+66812345678", TaskRules.cleanPhone(" +66 81-234-5678 "))
    assertEquals("0812345678", TaskRules.cleanPhone("081-234-5678"))
    assertEquals(TaskRules.MAX_PHONE_CHARS, TaskRules.cleanPhone("+" + "9".repeat(50))?.length)
  }

  @Test fun dueOfDayAndMinuteAndComposeSendBody() {
    val tz = 420
    val dueNoTime = TaskRules.dueOfDayAndMinute("2026-11-06", null, tz)
    assertEquals(TaskRules.dueOfDay("2026-11-06", tz), dueNoTime)

    val dueAt1430 = TaskRules.dueOfDayAndMinute("2026-11-06", 14 * 60 + 30, tz)
    assertEquals("2026-11-06", TaskRules.dayOf(dueAt1430, tz))
    assertEquals(14 * 60 + 30, TaskRules.minuteOfDay(dueAt1430, tz))

    assertEquals(
      "#H7K2 ส่งใบเสนอราคา · ภายใน ศ 6 พ.ย. 14:30 — Haku",
      TaskRules.composeSendBody("H7K2", "ส่งใบเสนอราคา", dueAt1430, hasDueTime = true, tzOffsetMinutes = tz),
    )
    assertEquals(
      "#H7K2 ตามงาน: ส่งใบเสนอราคา · ภายใน ศ 6 พ.ย. — Haku",
      TaskRules.composeSendBody("H7K2", "ส่งใบเสนอราคา", dueNoTime, hasDueTime = false, tzOffsetMinutes = tz, followUp = true),
    )
    assertEquals(
      "#H7K2 ส่งใบเสนอราคา — Haku",
      TaskRules.composeSendBody("H7K2", "ส่งใบเสนอราคา", dueUtcMs = null, hasDueTime = false, tzOffsetMinutes = tz),
    )
  }

  @Test fun waitingAndCustomRemindersFireOnceAndStopWhenAcceptedOrDone() {
    val tz = 420
    val dueUtc = TaskRules.dueOfDay("2026-11-20", tz)
    val customUtc = TaskRules.dueOfDayAndMinute("2026-11-18", 15 * 60, tz)
    val waitingTask = TaskRecord(
      id = "w1",
      title = "ส่งใบเสนอราคา",
      dueUtcMs = dueUtc,
      important = true,
      createdUtcMs = customUtc - 3_600_000L,
      status = TaskStatus.WAITING_REPLY,
      assigneeName = "น้องซี",
      reminderUtcMs = customUtc,
    )

    // Before custom reminder -> next wake is customUtc
    assertEquals(customUtc, TaskRules.nextReminderWakeUtcMs(listOf(waitingTask), customUtc - 60_000L, tz))
    assertTrue(TaskRules.dueReminders(listOf(waitingTask), customUtc - 1L, tz).isEmpty())

    // At custom reminder -> fires once with markCustomUtcMs
    val customFired = TaskRules.dueReminders(listOf(waitingTask), customUtc, tz)
    assertEquals(1, customFired.size)
    assertEquals("เตือนงาน: ส่งใบเสนอราคา", customFired.single().title)
    assertEquals(customUtc, customFired.single().markCustomUtcMs)

    val afterCustom = waitingTask.copy(remindedCustomUtcMs = customFired.single().markCustomUtcMs)
    assertTrue(TaskRules.dueReminders(listOf(afterCustom), customUtc + 60_000L, tz).isEmpty())

    val nov19_0859 = TaskRules.dueOfDayAndMinute("2026-11-19", 8 * 60 + 59, tz)
    val nov19_0900 = TaskRules.dueOfDayAndMinute("2026-11-19", 9 * 60, tz)
    val nov20_0900 = TaskRules.dueOfDayAndMinute("2026-11-20", 9 * 60, tz)

    // Before 09:00 on day before due -> does not fire; next wake is nov19_0900
    assertTrue(TaskRules.dueReminders(listOf(afterCustom), nov19_0859, tz).isEmpty())
    assertEquals(nov19_0900, TaskRules.nextReminderWakeUtcMs(listOf(afterCustom), nov19_0859, tz))

    // At 2026-11-19 09:00 -> fires day-before reminder
    val beforeFired = TaskRules.dueReminders(listOf(afterCustom), nov19_0900, tz)
    assertEquals(1, beforeFired.size)
    assertEquals("พรุ่งนี้ครบกำหนดงานที่รอตอบ", beforeFired.single().title)
    assertEquals("2026-11-19", beforeFired.single().markBeforeDay)

    val afterBefore = afterCustom.copy(remindedBeforeDay = "2026-11-19")
    assertTrue(TaskRules.dueReminders(listOf(afterBefore), nov19_0900 + 60_000L, tz).isEmpty())
    assertEquals(nov20_0900, TaskRules.nextReminderWakeUtcMs(listOf(afterBefore), nov19_0900, tz))

    // At 2026-11-20 09:00 -> fires due-day reminder
    val dueFired = TaskRules.dueReminders(listOf(afterBefore), nov20_0900, tz)
    assertEquals(1, dueFired.size)
    assertEquals("วันนี้ครบกำหนดงานที่รอตอบ", dueFired.single().title)
    assertEquals("2026-11-20", dueFired.single().markDueDay)

    val afterDue = afterBefore.copy(remindedDueDay = "2026-11-20")
    assertTrue(TaskRules.dueReminders(listOf(afterDue), nov20_0900 + 60_000L, tz).isEmpty())
    assertNull(TaskRules.nextReminderWakeUtcMs(listOf(afterDue), nov20_0900, tz))

    // Stops firing once ACCEPTED or DONE
    assertTrue(TaskRules.dueReminders(listOf(afterCustom.copy(status = TaskStatus.ACCEPTED)), nov20_0900, tz).isEmpty())
    assertTrue(TaskRules.dueReminders(listOf(afterCustom.copy(status = TaskStatus.DONE, doneUtcMs = nov19_0859)), nov20_0900, tz).isEmpty())
  }

  @Test fun dueRemindersDropsPastTwoHourLateCutoffAndNextWakePicksEarliestAcrossTasks() {
    val tz = 420
    val customAt = TaskRules.dueOfDayAndMinute("2026-11-18", 10 * 60, tz)
    val customTask = TaskRecord(
      id = "c1",
      title = "โทรหาลูกค้า",
      dueUtcMs = null,
      important = false,
      createdUtcMs = customAt - 3_600_000L,
      reminderUtcMs = customAt,
    )
    // At exact 2-hour cutoff -> fires
    assertEquals(1, TaskRules.dueReminders(listOf(customTask), customAt + TaskRules.REMINDER_LATE_LIMIT_MS, tz).size)
    // 1 ms past 2-hour cutoff -> dropped
    assertTrue(TaskRules.dueReminders(listOf(customTask), customAt + TaskRules.REMINDER_LATE_LIMIT_MS + 1L, tz).isEmpty())

    val dueNov20 = TaskRules.dueOfDay("2026-11-20", tz)
    val waitingTask = TaskRecord(
      id = "w1",
      title = "ตามงาน",
      dueUtcMs = dueNov20,
      important = false,
      createdUtcMs = customAt - 3_600_000L,
      status = TaskStatus.WAITING_REPLY,
      assigneeName = "น้องซี",
    )
    val nov19_0900 = TaskRules.dueOfDayAndMinute("2026-11-19", 9 * 60, tz)
    assertTrue(TaskRules.dueReminders(listOf(waitingTask), nov19_0900 + TaskRules.REMINDER_LATE_LIMIT_MS + 1L, tz).isEmpty())

    val customLater = customTask.copy(id = "c2", reminderUtcMs = TaskRules.dueOfDayAndMinute("2026-11-19", 14 * 60, tz))
    val now = TaskRules.dueOfDayAndMinute("2026-11-18", 8 * 60, tz)
    // Earliest across customAt (Nov 18 10:00), waitingTask (Nov 19 09:00), and customLater (Nov 19 14:00)
    assertEquals(customAt, TaskRules.nextReminderWakeUtcMs(listOf(waitingTask, customLater, customTask), now, tz))
    // Once customAt is older than the late limit, waitingTask's Nov 19 09:00 beats customLater's Nov 19 14:00
    val staleNow = customAt + TaskRules.REMINDER_LATE_LIMIT_MS + 1L
    assertEquals(nov19_0900, TaskRules.nextReminderWakeUtcMs(listOf(waitingTask, customLater, customTask), staleNow, tz))
  }

  @Test fun composeNaturalDraftAndEnsureCodeInMessage() {
    val tz = 420
    val dueAt1700 = TaskRules.dueOfDayAndMinute("2026-11-20", 17 * 60, tz)

    assertEquals(
      "คุณบีครับ รบกวนทำสื่อโปรโมตสินค้าใหม่ ส่งภายใน ศ 20 พ.ย. 17:00 นะครับ ถ้าติดอะไรบอกได้เลย #H7K2",
      TaskRules.composeNaturalDraft("บี", "ทำสื่อโปรโมตสินค้าใหม่", dueAt1700, hasDueTime = true, tzOffsetMinutes = tz, code = "H7K2"),
    )
    assertEquals(
      "น้องซีครับ ขออนุญาตตามงานส่งใบเสนอราคา ส่งภายใน ศ 20 พ.ย. นะครับ ถ้าติดอะไรบอกได้เลย #H7K2",
      TaskRules.composeNaturalDraft("น้องซี", "ส่งใบเสนอราคา", dueAt1700, hasDueTime = false, tzOffsetMinutes = tz, code = "H7K2", followUp = true),
    )
    assertEquals(
      "รบกวนตรวจเอกสาร นะครับ ถ้าติดอะไรบอกได้เลย #M9P4",
      TaskRules.composeNaturalDraft(null, "ตรวจเอกสาร", dueUtcMs = null, hasDueTime = false, tzOffsetMinutes = tz, code = "M9P4"),
    )

    assertEquals(
      "คุณBeeครับ ขอชวนมาร่วม ประชุม · อ 22 ธ.ค. 12:00 · ห้อง 2 สะดวกไหมครับ ตอบกลับได้เลย #6PN2",
      TaskRules.composeNaturalDraft("Bee", "ไปนัด: ประชุม · อ 22 ธ.ค. 12:00 · ห้อง 2", dueAt1700, hasDueTime = true, tzOffsetMinutes = tz, code = "6PN2"),
    )
    assertEquals(
      "คุณBeeครับ ขอตามเรื่องนัด ประชุม · อ 22 ธ.ค. 12:00 ว่าสะดวกมาไหมครับ ตอบกลับได้เลย #6PN2",
      TaskRules.composeNaturalDraft("Bee", "ไปนัด: ประชุม · อ 22 ธ.ค. 12:00", dueAt1700, hasDueTime = true, tzOffsetMinutes = tz, code = "6PN2", followUp = true),
    )

    // ensureCodeInMessage re-appends #CODE if removed and avoids duplicating when present
    assertEquals("ข้อความแก้ไข #H7K2", TaskRules.ensureCodeInMessage("ข้อความแก้ไข", "h7k2"))
    assertEquals("ข้อความมี #h7k2 อยู่แล้ว", TaskRules.ensureCodeInMessage("ข้อความมี #h7k2 อยู่แล้ว", "H7K2"))
    assertEquals("#H7K2", TaskRules.ensureCodeInMessage("   ", "H7K2"))
  }

  @Test fun parseProposedDueDayDetectsRescheduleCuesAndIgnoresPlainReplies() {
    val tz = 420
    val anchor = TaskRules.dueOfDayAndMinute("2026-11-19", 10 * 60, tz) // Thu 2026-11-19

    assertEquals(
      "2026-11-23",
      TaskRules.parseProposedDueDay("ได้ครับ แต่ขอเป็นจันทร์ 23 ได้ไหมครับ งานเดิมเต็มถึงพุธ", anchor, tz),
    )
    assertEquals("2026-11-23", TaskRules.parseProposedDueDay("ขอเลื่อนเป็น 23 พ.ย.", anchor, tz))
    assertEquals("2026-11-20", TaskRules.parseProposedDueDay("ขอเป็นพรุ่งนี้", anchor, tz))
    assertEquals("2026-11-21", TaskRules.parseProposedDueDay("เปลี่ยนเป็นมะรืนครับ", anchor, tz))
    assertEquals("2026-11-20", TaskRules.parseProposedDueDay("เลื่อนเป็นวันศุกร์ได้ไหม", anchor, tz))

    assertNull(TaskRules.parseProposedDueDay("รับทราบครับ", anchor, tz))
    assertNull(TaskRules.parseProposedDueDay("ได้เลย เดี๋ยวส่งให้วันศุกร์", anchor, tz))
    assertNull(TaskRules.parseProposedDueDay(null, anchor, tz))
  }

  @Test fun pastCustomReminderWithinLateLimitWakesNowButOlderOrFiredDoesNot() {
    val tz = 420
    val customAt = TaskRules.dueOfDayAndMinute("2026-11-18", 15 * 60, tz)
    val task = TaskRecord(id = "p1", title = "งาน", dueUtcMs = null, important = false, createdUtcMs = customAt - 1_000L, reminderUtcMs = customAt)
    val now = customAt + 30 * 60_000L
    assertEquals(now + 1L, TaskRules.nextReminderWakeUtcMs(listOf(task), now, tz))
    assertEquals(1, TaskRules.dueReminders(listOf(task), now, tz).size)
    assertNull(TaskRules.nextReminderWakeUtcMs(listOf(task), customAt + TaskRules.REMINDER_LATE_LIMIT_MS + 1L, tz))
    assertNull(TaskRules.nextReminderWakeUtcMs(listOf(task.copy(remindedCustomUtcMs = customAt)), now, tz))
  }

  @Test fun pastNineAmReminderOnDueDayWakesNowWhileStillInWindow() {
    val tz = 420
    val dueUtc = TaskRules.dueOfDay("2026-11-20", tz)
    val task = TaskRecord(
      id = "p2", title = "งาน", dueUtcMs = dueUtc, important = false, createdUtcMs = 0L,
      status = TaskStatus.WAITING_REPLY, assigneeName = "บี", remindedBeforeDay = "2026-11-19",
    )
    val now = TaskRules.dueOfDayAndMinute("2026-11-20", 9 * 60 + 20, tz)
    assertEquals(now + 1L, TaskRules.nextReminderWakeUtcMs(listOf(task), now, tz))
  }

  @Test fun replyAckEndsWithCodeAndWithStoredCodeSwapsCollidingDraftCode() {
    assertEquals("คุณบีครับ ได้ครับ ขอบคุณครับ #H7K2", TaskRules.composeReplyAck("บี", "h7k2"))
    assertEquals("ทำให้หน่อย #ZZZ9", TaskRules.withStoredCode("ทำให้หน่อย #AAAA", "AAAA", "ZZZ9"))
    assertEquals("ทำให้หน่อย #AAAA", TaskRules.withStoredCode("ทำให้หน่อย", "AAAA", "AAAA"))
  }
}
