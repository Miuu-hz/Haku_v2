package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class EmptyTasks : TaskRepository {
  override fun all(): List<TaskRecord> = emptyList()
  override fun find(id: String): TaskRecord? = null
  override fun put(record: TaskRecord) = Unit
  override fun delete(id: String) = Unit
  override fun deleteDoneBefore(cutoffUtcMs: Long) = 0
  override fun clear() = Unit
}

private class StaticOffers(private val records: List<PendingOfferRecord> = emptyList()) : PendingOfferRepository {
  override fun active(nowUtcMs: Long): List<PendingOfferRecord> =
    records.filter { it.expiresUtcMs > nowUtcMs }.sortedBy { it.startUtcMs }
  override fun find(id: String): PendingOfferRecord? = records.firstOrNull { it.id == id }
  override fun put(record: PendingOfferRecord) = Unit
  override fun delete(id: String) = Unit
  override fun deleteExpired(nowUtcMs: Long) = 0
  override fun clear() = Unit
}

class CalendarEventDetailTest {
  private val tz = 420 // UTC+7
  private val wednesdayNoon = utc("2026-11-18T05:00:00.000Z")

  private fun utc(iso: String): Long = requireNotNull(MemoryFormat.parseUtc(iso))

  @Test fun findMeetingUrlSupportsAllAllowedHosts() {
    assertEquals(
      "https://meet.google.com/abc-defg-hij",
      findMeetingUrl("เข้าประชุมที่ https://meet.google.com/abc-defg-hij"),
    )
    assertEquals(
      "https://zoom.us/j/123456789",
      findMeetingUrl("Zoom: https://zoom.us/j/123456789"),
    )
    assertEquals(
      "https://us02web.zoom.us/j/987654321?pwd=abc",
      findMeetingUrl("Join https://us02web.zoom.us/j/987654321?pwd=abc"),
    )
    assertEquals(
      "https://teams.microsoft.com/l/meetup-join/19%3ameeting",
      findMeetingUrl("Link: https://teams.microsoft.com/l/meetup-join/19%3ameeting"),
    )
    assertEquals(
      "https://teams.live.com/meet/951234567",
      findMeetingUrl("Teams live https://teams.live.com/meet/951234567"),
    )
  }

  @Test fun findMeetingUrlStripsTrailingPunctuation() {
    assertEquals(
      "https://meet.google.com/abc-defg-hij",
      findMeetingUrl("(https://meet.google.com/abc-defg-hij)."),
    )
    assertEquals(
      "https://us02web.zoom.us/j/111222333",
      findMeetingUrl("<https://us02web.zoom.us/j/111222333>, next line"),
    )
    assertEquals(
      "https://teams.microsoft.com/l/meetup-join/xyz",
      findMeetingUrl("URL: https://teams.microsoft.com/l/meetup-join/xyz;"),
    )
  }

  @Test fun findMeetingUrlIgnoresHttpNonMatchingAndSpoofedHosts() {
    assertNull(findMeetingUrl("http://meet.google.com/abc-defg-hij"))
    assertNull(findMeetingUrl("http://us02web.zoom.us/j/123456"))
    assertNull(findMeetingUrl("https://example.com/meeting"))
    assertNull(findMeetingUrl("https://notzoom.us/j/123456"))
    assertNull(findMeetingUrl("https://meet.google.com@evil.com/phish"))
    assertNull(findMeetingUrl("https://evil.com/?next=https://meet.google.com/abc"))
    assertNull(findMeetingUrl(null, "", "ไม่มีลิงก์"))
  }

  @Test fun findMeetingUrlReturnsFirstValidMatchAcrossTexts() {
    assertEquals(
      "https://meet.google.com/second-link",
      findMeetingUrl(
        "ดูรายละเอียด https://example.com/doc",
        "ห้องประชุม https://meet.google.com/second-link",
        "สำรอง https://zoom.us/j/999",
      ),
    )
  }

  @Test fun durationTextFormatsThaiDurations() {
    val min = 60_000L
    assertEquals("", durationText(10 * min, 10 * min))
    assertEquals("", durationText(20 * min, 10 * min))
    assertEquals("", durationText(0L, 30_000L))
    assertEquals("30 นาที", durationText(0L, 30 * min))
    assertEquals("1 ชม.", durationText(0L, 60 * min))
    assertEquals("1 ชม. 30 นาที", durationText(0L, 90 * min))
    assertEquals("2 ชม.", durationText(0L, 120 * min))
  }

  @Test fun timeRangeTextFormatsTimedAllDayAndFallback() {
    val start = utc("2026-11-18T02:30:00.000Z") // 09:30 +07
    val end = utc("2026-11-18T04:00:00.000Z")   // 11:00 +07
    assertEquals("09:30\u201311:00 · 1 ชม. 30 นาที", timeRangeText(start, end, false, null, tz))
    assertEquals("09:30", timeRangeText(start, null, false, "09:30", tz))
    assertEquals("ทั้งวัน", timeRangeText(start, end, true, "09:30", tz))
    assertEquals("14:00", timeRangeText(null, null, false, "14:00", tz))
    assertEquals("ทั้งวัน", timeRangeText(null, null, false, null, tz))

    // negative timezone offset (UTC-5)
    assertEquals("21:30\u201323:00 · 1 ชม. 30 นาที", timeRangeText(start, end, false, null, -300))
  }

  @Test fun encodeUriQueryComponentEncodesSpacesAndThaiUtf8() {
    assertEquals("Room-1_A.2~b", encodeUriQueryComponent("Room-1_A.2~b"))
    assertEquals("Central%20World", encodeUriQueryComponent("Central World"))
    assertEquals("%E0%B8%81%E0%B8%A3%E0%B8%B8%E0%B8%87%E0%B9%80%E0%B8%97%E0%B8%9E", encodeUriQueryComponent("กรุงเทพ"))
  }

  @Test fun selfStatusThaiLabels() {
    assertEquals("ตอบรับแล้ว", SelfStatus.ACCEPTED.thaiLabel())
    assertEquals("ปฏิเสธ", SelfStatus.DECLINED.thaiLabel())
    assertEquals("อาจไป", SelfStatus.TENTATIVE.thaiLabel())
    assertEquals("ยังไม่ตอบ", SelfStatus.NO_REPLY.thaiLabel())
    assertNull(SelfStatus.NONE.thaiLabel())
  }

  @Test fun presenterPopulatesDetailFieldsForLiveStoredAndOffers() {
    val pastStart = utc("2026-11-17T02:00:00.000Z")
    val pastEnd = utc("2026-11-17T03:00:00.000Z")
    val todayStart = utc("2026-11-18T07:00:00.000Z")
    val todayEnd = utc("2026-11-18T08:30:00.000Z")
    val futureStart = utc("2026-11-19T02:30:00.000Z")
    val futureEnd = utc("2026-11-19T03:30:00.000Z")
    val allDayStart = utc("2026-11-20T00:00:00.000Z")
    val allDayEnd = utc("2026-11-21T00:00:00.000Z")
    val offerStart = utc("2026-11-21T03:00:00.000Z")
    val offerEnd = utc("2026-11-21T04:00:00.000Z")

    val presenter = PlanWeekPresenter(
      events = FakeEvents(
        listOf(
          CaptureEvent("past-1", pastStart, CaptureSource.CalendarEntry("นัดเมื่อวาน"), endUtcMs = pastEnd),
          CaptureEvent("today-1", todayStart, CaptureSource.CalendarEntry("ประชุมวันนี้")),
        ),
      ),
      tasks = EmptyTasks(),
      offers = StaticOffers(
        listOf(
          PendingOfferRecord(
            id = "o-1",
            dedupeKey = "o-1",
            title = "นัดกินข้าว",
            detail = "detail",
            startUtcMs = offerStart,
            endUtcMs = offerEnd,
            allDay = false,
            origin = ActionOrigin.CHAT_RULE,
            appName = "LINE",
            warning = null,
            createdUtcMs = 0L,
            expiresUtcMs = Long.MAX_VALUE,
          ),
        ),
      ),
      tzOffsetMinutes = tz,
      calendar = { from, to ->
        listOf(
          CalendarRowInput(10L, pastStart, pastEnd, "นัดเมื่อวาน", location = "ห้องเก่า"),
          CalendarRowInput(20L, todayStart, todayEnd, "ประชุมวันนี้", location = " ห้อง 3A "),
          CalendarRowInput(30L, futureStart, futureEnd, "พบลูกค้า", location = "สาทร"),
          CalendarRowInput(40L, allDayStart, allDayEnd, "สัมมนาทั้งวัน", allDay = true, location = "ศูนย์ประชุม"),
        ).filter { it.beginUtcMs < to && it.endUtcMs > from }
      },
    )

    val state = presenter.load(wednesdayNoon)
    assertEquals(tz, state.tzOffsetMinutes)

    val pastItem = state.days.single { it.day == "2026-11-17" }.items.single()
    assertEquals(10L, pastItem.eventId) // a past diary line still opens its device event
    assertEquals(pastStart, pastItem.beginUtcMs)
    assertEquals(pastEnd, pastItem.endUtcMs)
    assertEquals("ห้องเก่า", pastItem.location)
    assertFalse(pastItem.allDay)

    val todayItem = state.days.single { it.day == "2026-11-18" }.items.single()
    assertEquals("today-1", todayItem.id)
    assertEquals(20L, todayItem.eventId)
    assertEquals(todayStart, todayItem.beginUtcMs)
    assertEquals(todayEnd, todayItem.endUtcMs)
    assertEquals("ห้อง 3A", todayItem.location)
    assertFalse(todayItem.allDay)

    val futureItem = state.days.single { it.day == "2026-11-19" }.items.single()
    assertEquals(30L, futureItem.eventId)
    assertEquals(futureStart, futureItem.beginUtcMs)
    assertEquals(futureEnd, futureItem.endUtcMs)
    assertEquals("สาทร", futureItem.location)
    assertFalse(futureItem.allDay)

    val allDayItem = state.days.single { it.day == "2026-11-20" }.items.single()
    assertEquals(40L, allDayItem.eventId)
    assertEquals(allDayStart, allDayItem.beginUtcMs)
    assertEquals(allDayEnd, allDayItem.endUtcMs)
    assertEquals("ศูนย์ประชุม", allDayItem.location)
    assertTrue(allDayItem.allDay)

    val offerItem = state.days.single { it.day == "2026-11-21" }.items.single()
    assertEquals(offerStart, offerItem.beginUtcMs)
    assertEquals(offerEnd, offerItem.endUtcMs)
    assertFalse(offerItem.allDay)
  }
}
