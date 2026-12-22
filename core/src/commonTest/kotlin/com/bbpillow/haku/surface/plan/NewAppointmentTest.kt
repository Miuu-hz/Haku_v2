package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewAppointmentTest {
  private val tz = 7 * 60 // UTC+7
  private val today = "2026-12-22"
  private val otherDay = "2026-12-23"

  @Test
  fun defaultDayUsesTodayWhenVisibleElseMonday() {
    val currentWeek = listOf("2026-12-21", "2026-12-22", "2026-12-23", "2026-12-24", "2026-12-25", "2026-12-26", "2026-12-27")
    val nextWeek = listOf("2026-12-28", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02", "2027-01-03")
    assertEquals(today, NewAppointment.defaultDay(currentWeek, today))
    assertEquals("2026-12-28", NewAppointment.defaultDay(nextWeek, today))
    assertEquals(today, NewAppointment.defaultDay(emptyList(), today))
  }

  @Test
  fun defaultTimesForTodayAndOtherDay() {
    val midHourUtc = requireNotNull(MemoryFormat.parseUtc("2026-12-22T03:25:00.000Z")) // 10:25 +07:00
    assertEquals(11 * 60 to 12 * 60, NewAppointment.defaultTimes(today, today, midHourUtc, tz))

    val exactHourUtc = requireNotNull(MemoryFormat.parseUtc("2026-12-22T03:00:00.000Z")) // 10:00 +07:00
    assertEquals(11 * 60 to 12 * 60, NewAppointment.defaultTimes(today, today, exactHourUtc, tz))

    val late22Utc = requireNotNull(MemoryFormat.parseUtc("2026-12-22T15:30:00.000Z")) // 22:30 +07:00
    assertEquals(23 * 60 to 24 * 60, NewAppointment.defaultTimes(today, today, late22Utc, tz))

    val past23Utc = requireNotNull(MemoryFormat.parseUtc("2026-12-22T16:15:00.000Z")) // 23:15 +07:00
    assertEquals(23 * 60 to 24 * 60, NewAppointment.defaultTimes(today, today, past23Utc, tz))
    val lateDraft = NewAppointment.defaultDraft(today, today, past23Utc, tz).copy(title = "ดึก")
    assertTrue(NewAppointment.canSave(lateDraft))

    assertEquals(9 * 60 to 10 * 60, NewAppointment.defaultTimes(otherDay, today, midHourUtc, tz))
  }

  @Test
  fun moveStartKeepsDurationAndClampsEndToMidnight() {
    val ninetyMin = NewAppointmentDraft(
      title = "ประชุม",
      day = today,
      startMinute = 9 * 60,
      endMinute = 10 * 60 + 30,
    )
    val moved = NewAppointment.moveStart(ninetyMin, 14 * 60)
    assertEquals(14 * 60, moved.startMinute)
    assertEquals(15 * 60 + 30, moved.endMinute)

    val nearMidnight = NewAppointment.moveStart(ninetyMin, 23 * 60)
    assertEquals(23 * 60, nearMidnight.startMinute)
    assertEquals(24 * 60, nearMidnight.endMinute)

    val invalidPrior = ninetyMin.copy(startMinute = 12 * 60, endMinute = 11 * 60)
    val recovered = NewAppointment.moveStart(invalidPrior, 13 * 60)
    assertEquals(13 * 60, recovered.startMinute)
    assertEquals(14 * 60, recovered.endMinute)
  }

  @Test
  fun canSaveValidatesTitleAndTimeRange() {
    val valid = NewAppointmentDraft(
      title = "หาหมอ",
      day = today,
      startMinute = 10 * 60,
      endMinute = 11 * 60,
    )
    assertTrue(NewAppointment.canSave(valid))
    assertFalse(NewAppointment.canSave(valid.copy(title = "")))
    assertFalse(NewAppointment.canSave(valid.copy(title = "   ")))
    assertFalse(NewAppointment.canSave(valid.copy(endMinute = 10 * 60)))
    assertFalse(NewAppointment.canSave(valid.copy(endMinute = 9 * 60)))
    assertTrue(NewAppointment.canSave(valid.copy(allDay = true, endMinute = 9 * 60)))
  }

  @Test
  fun toUtcRangeConvertsTimedAndAllDayWithPlusSevenOffset() {
    val timed = NewAppointmentDraft(
      title = "ประชุม",
      day = today,
      allDay = false,
      startMinute = 9 * 60,
      endMinute = 10 * 60,
    )
    val timedRange = assertNotNull(NewAppointment.toUtcRange(timed, tz))
    assertEquals(MemoryFormat.parseUtc("2026-12-22T02:00:00.000Z"), timedRange.startUtcMs)
    assertEquals(MemoryFormat.parseUtc("2026-12-22T03:00:00.000Z"), timedRange.endUtcMs)

    val midnightEnd = timed.copy(startMinute = 23 * 60, endMinute = 24 * 60)
    val midnightRange = assertNotNull(NewAppointment.toUtcRange(midnightEnd, tz))
    assertEquals(MemoryFormat.parseUtc("2026-12-22T16:00:00.000Z"), midnightRange.startUtcMs)
    assertEquals(MemoryFormat.parseUtc("2026-12-22T17:00:00.000Z"), midnightRange.endUtcMs)

    val allDay = timed.copy(allDay = true)
    val allDayRange = assertNotNull(NewAppointment.toUtcRange(allDay, tz))
    assertEquals(MemoryFormat.parseUtc("2026-12-21T17:00:00.000Z"), allDayRange.startUtcMs)
    assertEquals(MemoryFormat.parseUtc("2026-12-22T17:00:00.000Z"), allDayRange.endUtcMs)

    assertNull(NewAppointment.toUtcRange(timed.copy(endMinute = 9 * 60), tz))
  }

  @Test
  fun formatMinuteHandlesMidnight() {
    assertEquals("00:00", NewAppointment.formatMinute(0))
    assertEquals("09:00", NewAppointment.formatMinute(9 * 60))
    assertEquals("24:00", NewAppointment.formatMinute(24 * 60))
  }

  @Test
  fun rruleCoversEachRepeatWithAndWithoutUntilPlusSeven() {
    val base = NewAppointmentDraft(title = "ประชุม", day = today)
    assertNull(NewAppointment.rrule(base, tz))
    assertNull(NewAppointment.rrule(base.copy(repeat = AppointmentRepeat.NONE, repeatUntilDay = "2026-12-31"), tz))

    for (repeat in listOf(
      AppointmentRepeat.DAILY,
      AppointmentRepeat.WEEKLY,
      AppointmentRepeat.MONTHLY,
      AppointmentRepeat.YEARLY,
    )) {
      assertEquals("FREQ=${repeat.name}", NewAppointment.rrule(base.copy(repeat = repeat), tz))
      assertEquals(
        "FREQ=${repeat.name};UNTIL=20261231T165959Z",
        NewAppointment.rrule(base.copy(repeat = repeat, repeatUntilDay = "2026-12-31"), tz),
      )
    }

    assertEquals(
      "FREQ=WEEKLY;UNTIL=20261222T165959Z",
      NewAppointment.rrule(base.copy(repeat = AppointmentRepeat.WEEKLY, repeatUntilDay = today), tz),
    )
    assertNull(NewAppointment.rrule(base.copy(repeat = AppointmentRepeat.DAILY, repeatUntilDay = "bad-date"), tz))
  }

  @Test
  fun durationHelperHandlesAllDayAndTimed() {
    val start = requireNotNull(MemoryFormat.parseUtc("2026-12-22T02:00:00.000Z"))
    assertEquals("P1D", NewAppointment.duration(start, start + 86_400_000L, allDay = true))
    assertEquals("PT60M", NewAppointment.duration(start, start + 60 * 60_000L, allDay = false))
    assertEquals("PT90M", NewAppointment.duration(start, start + 90 * 60_000L, allDay = false))
    assertEquals("PT15M", NewAppointment.duration(start, start + 15 * 60_000L, allDay = false))
    assertEquals("PT1M", NewAppointment.duration(start, start, allDay = false))
  }

  @Test
  fun untilBeforeDayBlocksSaveOnlyWhenRepeating() {
    val base = NewAppointmentDraft(
      title = "ออกกำลัง",
      day = "2026-12-25",
      startMinute = 7 * 60,
      endMinute = 8 * 60,
    )
    assertTrue(NewAppointment.canSave(base.copy(repeat = AppointmentRepeat.NONE, repeatUntilDay = "2026-12-20")))
    assertFalse(NewAppointment.isUntilBeforeDay(base.copy(repeat = AppointmentRepeat.NONE, repeatUntilDay = "2026-12-20")))

    assertFalse(NewAppointment.canSave(base.copy(repeat = AppointmentRepeat.WEEKLY, repeatUntilDay = "2026-12-24")))
    assertTrue(NewAppointment.isUntilBeforeDay(base.copy(repeat = AppointmentRepeat.WEEKLY, repeatUntilDay = "2026-12-24")))

    assertTrue(NewAppointment.canSave(base.copy(repeat = AppointmentRepeat.WEEKLY, repeatUntilDay = "2026-12-25")))
    assertTrue(NewAppointment.canSave(base.copy(repeat = AppointmentRepeat.WEEKLY, repeatUntilDay = "2026-12-31")))
    assertTrue(NewAppointment.canSave(base.copy(repeat = AppointmentRepeat.WEEKLY, repeatUntilDay = null)))
    assertFalse(NewAppointment.canSave(base.copy(repeat = AppointmentRepeat.DAILY, repeatUntilDay = "invalid")))
  }

  @Test
  fun inviteTaskTitleFormatsTimedAllDayAndLocation() {
    val friday = "2026-12-25"
    val timed = NewAppointmentDraft(
      title = "ประชุมทีม",
      day = friday,
      allDay = false,
      startMinute = 14 * 60 + 30,
      endMinute = 15 * 60 + 30,
    )
    assertEquals("ไปนัด: ประชุมทีม · ศ 25 ธ.ค. 14:30", NewAppointment.inviteTaskTitle(timed))
    assertEquals(
      "ไปนัด: ประชุมทีม · ศ 25 ธ.ค. 14:30 · ห้อง 3A",
      NewAppointment.inviteTaskTitle(timed.copy(location = "  ห้อง 3A  ")),
    )

    val allDay = timed.copy(allDay = true)
    assertEquals("ไปนัด: ประชุมทีม · ศ 25 ธ.ค. ทั้งวัน", NewAppointment.inviteTaskTitle(allDay))
    assertEquals(
      "ไปนัด: ประชุมทีม · ศ 25 ธ.ค. ทั้งวัน · เขาใหญ่",
      NewAppointment.inviteTaskTitle(allDay.copy(location = "เขาใหญ่")),
    )
  }

  @Test
  fun addInviteeDeduplicatesNormalizedPhoneAndAllowsNullPhones() {
    var draft = NewAppointmentDraft(title = "กินข้าว", day = today)
    draft = NewAppointment.addInvitee(draft, "สมชาย", "081-234-5678")
    draft = NewAppointment.addInvitee(draft, "สมชาย ซ้ำ", "081 234 5678")
    assertEquals(1, draft.invitees.size)
    assertEquals("สมชาย", draft.invitees.first().name)

    draft = NewAppointment.addInvitee(draft, "สมหญิง", null)
    draft = NewAppointment.addInvitee(draft, "สมศักดิ์", null)
    assertEquals(3, draft.invitees.size)

    draft = NewAppointment.addInvitee(draft, "   ", "   ")
    assertEquals(3, draft.invitees.size)

    draft = NewAppointment.addInvitee(draft, "", "0890001111")
    assertEquals(4, draft.invitees.size)
    assertEquals("0890001111", draft.invitees.last().name)
  }

  @Test
  fun inviteStatusTextCoversUnsentWaitingAndReplyPreview() {
    val base = TaskRecord(
      id = "t1",
      title = "ไปนัด",
      dueUtcMs = null,
      important = false,
      createdUtcMs = 0L,
    )
    assertEquals("ยังไม่ส่ง", NewAppointment.inviteStatusText(base))
    assertEquals("ส่งทาง SMS แล้ว รอตอบ", NewAppointment.inviteStatusText(base.copy(sentUtcMs = 100L, sentChannel = "SMS", status = TaskStatus.WAITING_REPLY)))
    assertEquals("ส่งทาง SMS แล้ว รอตอบ", NewAppointment.inviteStatusText(base.copy(sentUtcMs = 100L, sentChannel = "RCS", status = TaskStatus.WAITING_REPLY)))
    assertEquals("ส่งทาง SMS แล้ว รอตอบ", NewAppointment.inviteStatusText(base.copy(sentUtcMs = 100L, sentChannel = "SMS/RCS", status = TaskStatus.WAITING_REPLY)))
    assertEquals("ส่งทาง LINE แล้ว รอตอบ", NewAppointment.inviteStatusText(base.copy(sentUtcMs = 100L, sentChannel = "LINE", status = TaskStatus.WAITING_REPLY)))
    assertEquals("ส่งทาง อีเมล แล้ว รอตอบ", NewAppointment.inviteStatusText(base.copy(sentUtcMs = 100L, sentChannel = "MAIL", status = TaskStatus.WAITING_REPLY)))
    assertEquals("ส่งแล้ว รอตอบ", NewAppointment.inviteStatusText(base.copy(sentUtcMs = 100L, sentChannel = null, status = TaskStatus.WAITING_REPLY)))
    assertEquals("ตอบแล้ว", NewAppointment.inviteStatusText(base.copy(sentUtcMs = 100L, status = TaskStatus.ACCEPTED)))

    val longReply = "ได้เลยครับ เดี๋ยวผมไปถึงก่อนเวลาสักสิบห้านาทีนะครับเจอกันที่หน้าห้อง"
    assertEquals(
      "ตอบแล้ว: ${longReply.take(40)}",
      NewAppointment.inviteStatusText(base.copy(sentUtcMs = 100L, status = TaskStatus.ACCEPTED, replyText = longReply)),
    )
  }

  @Test
  fun addInviteeDeduplicatesEmailCaseInsensitivelyAndFallsBackToEmailName() {
    var draft = NewAppointmentDraft(title = "ประชุม", day = today)
    draft = NewAppointment.addInvitee(draft, "สมชาย", phone = null, email = "  Alice@Example.com ")
    draft = NewAppointment.addInvitee(draft, "ซ้ำ", phone = null, email = "alice@example.com")
    assertEquals(1, draft.invitees.size)
    assertEquals("Alice@Example.com", draft.invitees.first().email)

    draft = NewAppointment.addInvitee(draft, "", phone = null, email = "bob@example.com")
    assertEquals(2, draft.invitees.size)
    assertEquals("bob@example.com", draft.invitees.last().name)
    assertEquals("bob@example.com", draft.invitees.last().email)

    draft = NewAppointment.addInvitee(draft, "  ", phone = "  ", email = "  ")
    assertEquals(2, draft.invitees.size)
  }
}
