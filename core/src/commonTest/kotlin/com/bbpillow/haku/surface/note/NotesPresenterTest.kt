package com.bbpillow.haku.surface.note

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
import kotlin.test.assertNull
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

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
}
