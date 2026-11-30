package com.bbpillow.haku.surface.note

import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.capture.diary.FakePlaces
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.Provenance
import kotlin.test.Test
import kotlin.test.assertEquals
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class MemTasks(private val rows: List<TaskRecord>) : TaskRepository {
  override fun all() = rows
  override fun find(id: String) = rows.firstOrNull { it.id == id }
  override fun put(record: TaskRecord) = Unit
  override fun delete(id: String) = Unit
  override fun deleteDoneBefore(cutoffUtcMs: Long) = 0
  override fun clear() = Unit
}

class NotesPresenterTest {
  private val tz = 420 // UTC+7
  private var nextId = 0
  private val memory = MemoryStore(FakeFileSystem(), "/mem".toPath()) { "r${++nextId}" }
  private val diary = DiaryComposer(FakeEvents(emptyList()), FakePlaces(emptyList()), memory, FakeLedger())
  private val presenter = NotesPresenter(diary, tz)

  @Test fun loadsSevenRecentDaysNewestFirstWithLabelsAndEmptyDays() {
    val now = requireNotNull(MemoryFormat.parseUtc("2026-11-25T05:00:00.000Z")) // 12:00 +07:00
    val state = presenter.load(now)

    assertEquals(NotesPresenter.RECENT_DAYS, state.days.size)
    assertEquals(
      listOf("2026-11-25", "2026-11-24", "2026-11-23", "2026-11-22", "2026-11-21", "2026-11-20", "2026-11-19"),
      state.days.map { it.day },
    )
    assertEquals(
      listOf(
        "วันนี้ · 25 พ.ย.",
        "เมื่อวาน · 24 พ.ย.",
        "จ 23 พ.ย.",
        "อา 22 พ.ย.",
        "ส 21 พ.ย.",
        "ศ 20 พ.ย.",
        "พฤ 19 พ.ย.",
      ),
      state.days.map { it.dateLabel },
    )
    state.days.forEach {
      assertEquals(0, it.lineCount)
      assertNull(it.preview)
    }
  }

  @Test fun respectsTzPlus420MidnightBoundary() {
    val justBeforeMidnightLocal = requireNotNull(MemoryFormat.parseUtc("2026-11-24T16:59:59.000Z"))
    val atMidnightLocal = requireNotNull(MemoryFormat.parseUtc("2026-11-24T17:00:00.000Z"))
    val postMidnightRecordAt = requireNotNull(MemoryFormat.parseUtc("2026-11-24T18:00:00.000Z")) // 01:00 on Nov 25 local

    memory.appendDaily(DailyEventInput("01:00 นอนดึก", Provenance.USER_TYPED, postMidnightRecordAt))

    assertEquals("2026-11-24", presenter.load(justBeforeMidnightLocal).days.first().day)
    val midnightState = presenter.load(atMidnightLocal)
    assertEquals("2026-11-25", midnightState.days.first().day)
    assertEquals(1, midnightState.days[0].lineCount)
    assertEquals("01:00 นอนดึก", midnightState.days[0].preview)
    assertEquals(0, midnightState.days[1].lineCount)
  }

  @Test fun returnsLineCountAndEarliestRecordPreview() {
    val afternoon = requireNotNull(MemoryFormat.parseUtc("2026-11-25T06:00:00.000Z")) // 13:00 +07:00
    val morning = requireNotNull(MemoryFormat.parseUtc("2026-11-25T01:00:00.000Z")) // 08:00 +07:00
    memory.appendDaily(DailyEventInput("13:00 ประชุมบ่าย", Provenance.USER_TYPED, afternoon))
    memory.appendDaily(DailyEventInput("08:00 กินข้าวเช้า", Provenance.USER_TYPED, morning))

    val todayRow = presenter.load(afternoon).days.first()
    assertEquals(2, todayRow.lineCount)
    assertEquals("08:00 กินข้าวเช้า", todayRow.preview)
  }

  private fun utc(s: String) = requireNotNull(MemoryFormat.parseUtc(s))

  @Test fun countsOpenTasksAndImportantNotUrgentOnly() {
    val now = utc("2026-11-25T05:00:00.000Z")
    val far = now + 10 * 86_400_000L
    val tasks = MemTasks(
      listOf(
        TaskRecord("a", "สำคัญไม่ด่วน", far, important = true, createdUtcMs = 0),
        TaskRecord("b", "สำคัญไม่มีวัน", null, important = true, createdUtcMs = 0),
        TaskRecord("c", "ด่วนสำคัญ", now + 3_600_000L, important = true, createdUtcMs = 0),
        TaskRecord("d", "ปกติ", null, important = false, createdUtcMs = 0),
        TaskRecord("e", "เสร็จแล้ว", far, important = true, createdUtcMs = 0, doneUtcMs = now - 1),
      ),
    )
    val state = NotesPresenter(diary, tz, tasks).load(now)
    assertEquals(4, state.openTaskCount)
    assertEquals(2, state.importantNotUrgentCount)
  }

  @Test fun countsAppointmentsOfThisMondayToSundayWeek() {
    val now = utc("2026-11-25T05:00:00.000Z") // Wednesday 12:00 +07:00
    fun appt(id: String, at: String) = CaptureEvent(id, utc(at), CaptureSource.CalendarEntry(id))
    val events = FakeEvents(
      listOf(
        appt("sunBefore", "2026-11-22T13:00:00.000Z"), // Sun 22 20:00 local: last week
        appt("mon", "2026-11-23T03:00:00.000Z"),
        appt("wed", "2026-11-25T08:00:00.000Z"),
        appt("sun", "2026-11-29T13:00:00.000Z"), // Sun 29 20:00 local: still this week
        appt("monAfter", "2026-11-30T01:00:00.000Z"), // Mon 30 08:00 local: next week
      ),
    )
    assertEquals(3, NotesPresenter(diary, tz, events = events).load(now).weekAppointmentCount)
  }

  @Test fun todayLineCountIsTheRealDiaryLineCount() {
    val now = utc("2026-11-25T05:00:00.000Z")
    assertEquals(0, presenter.load(now).todayLineCount)
    memory.appendDaily(DailyEventInput("08:00 กินข้าวเช้า", Provenance.USER_TYPED, utc("2026-11-25T01:00:00.000Z")))
    memory.appendDaily(DailyEventInput("09:00 ประชุม", Provenance.USER_TYPED, utc("2026-11-25T02:00:00.000Z")))
    assertEquals(2, presenter.load(now).todayLineCount)
  }

  @Test fun searchFindsMatchingDiaryLinesAndNothingElse() {
    val now = utc("2026-11-25T05:00:00.000Z")
    memory.appendDaily(DailyEventInput("08:00 กินข้าวเช้า", Provenance.USER_TYPED, utc("2026-11-24T01:00:00.000Z")))
    memory.appendDaily(DailyEventInput("09:00 ประชุมทีม", Provenance.USER_TYPED, utc("2026-11-25T02:00:00.000Z")))
    val hits = presenter.search("ประชุม", now)
    assertEquals(listOf("2026-11-25"), hits.map { it.day })
    assertEquals("09:00 ประชุมทีม", hits.single().line)
    assertTrue(presenter.search("ไม่มีคำนี้", now).isEmpty())
    assertTrue(presenter.search("  ", now).isEmpty())
  }
}
