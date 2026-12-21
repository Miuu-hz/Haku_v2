package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.goal.StreakUnit
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TomorrowPrepComposerTest {
  private val tz = 7 * 60
  private fun utc(iso: String) = requireNotNull(MemoryFormat.parseUtc(iso))
  private fun bangkokUtc(day: String, hhmm: String) =
    requireNotNull(MemoryFormat.parseUtc("${day}T$hhmm:00.000Z")) - tz * 60_000L

  private val now = utc("2026-10-29T07:00:00.000Z") // Thu 29 Oct 2026 -> tomorrow Fri 30 Oct 2026 (2569 BE)

  private fun samplePlan(): TomorrowPrepPlan = TomorrowPrepSelector.select(
    TomorrowPrepInput(
      nowUtcMs = now,
      tzOffsetMinutes = tz,
      calendar = listOf(
        CalendarRowInput("cal1", "ประชุมทีม", utc("2026-10-30T02:00:00.000Z"), utc("2026-10-30T03:00:00.000Z")),
        CalendarRowInput("calUp", "ทบทวนงาน", bangkokUtc("2026-10-31", "10:00"), bangkokUtc("2026-10-31", "11:00")),
      ),
      tasks = listOf(
        TaskRecord("t1", "ส่งใบเสนอราคา", TaskRules.dueOfDay("2026-10-30", tz), important = true, createdUtcMs = now),
      ),
      cues = listOf(
        NotificationCueRecord(
          id = "cue1",
          packageName = "jp.naver.line.android",
          appName = "LINE",
          senderLabel = "คุณนก",
          actionSummary = "ช่วยอนุมัติเอกสาร",
          dueDay = "2026-10-30",
          capturedUtcMs = now - 60_000L,
          expiresUtcMs = now + 86_400_000L,
        ),
      ),
    ),
  )

  @Test fun composeUsesThaiBeHeaderCitationsAndUpcomingSection() {
    val out = TomorrowPrepComposer.compose(samplePlan(), DiaryStyle(EndingParticle.KRAP))
    assertTrue("พ.ศ. 2569" in out.body)
    assertTrue("ตารางพรุ่งนี้:" in out.body)
    assertTrue("เรื่องสำคัญที่ต้องดู:" in out.body)
    assertTrue("กำลังมา:" in out.body)
    assertTrue("ส 31 ต.ค. · 10:00–11:00 ทบทวนงาน [ปฏิทิน]" in out.body)
    assertTrue("[ปฏิทิน]" in out.body)
    assertTrue("[งาน]" in out.body)
    assertTrue("[LINE]" in out.body)
    assertEquals(listOf("cue1"), out.surfacedCueIds)
  }

  @Test fun emptyReadablePlanIsConcise() {
    val emptyPlan = TomorrowPrepSelector.select(TomorrowPrepInput(nowUtcMs = now, tzOffsetMinutes = tz))
    val out = TomorrowPrepComposer.compose(emptyPlan, DiaryStyle(EndingParticle.KA))
    assertTrue("พ.ศ. 2569" in out.body)
    assertTrue(TomorrowPrepComposer.EMPTY_BODY_TEXT in out.body)
    assertTrue(out.body.endsWith("ค่ะ"))
    assertTrue(out.refs.isEmpty())
  }

  @Test fun clearTomorrowWithUpcomingOrNextWeekShowsTomorrowClearNote() {
    val plan = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = bangkokUtc("2026-12-19", "14:00"),
        tzOffsetMinutes = tz,
        calendar = listOf(
          CalendarRowInput("mon1", "ประชุมทีม", bangkokUtc("2026-12-21", "09:30"), bangkokUtc("2026-12-21", "10:30")),
        ),
      ),
    )
    val out = TomorrowPrepComposer.compose(plan, DiaryStyle(EndingParticle.KRAP))
    assertTrue(TomorrowPrepComposer.TOMORROW_CLEAR_NOTE in out.body)
    assertTrue("กำลังมา:" in out.body)
    assertTrue("จ 21 ธ.ค. · 09:30–10:30 ประชุมทีม [ปฏิทิน]" in out.body)
  }

  @Test fun unreadableCalendarShowsNoteAndNeverClaimsNoAppointments() {
    val emptyUnreadable = TomorrowPrepSelector.select(
      TomorrowPrepInput(nowUtcMs = now, tzOffsetMinutes = tz, calendarReadable = false),
    )
    val outEmpty = TomorrowPrepComposer.compose(emptyUnreadable, DiaryStyle(EndingParticle.KA))
    assertTrue(TomorrowPrepComposer.UNREADABLE_CALENDAR_NOTE in outEmpty.body)
    assertFalse("ไม่มีนัด" in outEmpty.body)

    val taskOnlyUnreadable = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = now,
        tzOffsetMinutes = tz,
        tasks = listOf(TaskRecord("t1", "ส่งใบเสนอราคา", TaskRules.dueOfDay("2026-10-30", tz), important = true, createdUtcMs = now)),
        calendarReadable = false,
      ),
    )
    val outTask = TomorrowPrepComposer.compose(taskOnlyUnreadable)
    assertTrue(TomorrowPrepComposer.UNREADABLE_CALENDAR_NOTE in outTask.body)
    assertTrue("ส่งใบเสนอราคา" in outTask.body)
    assertFalse("ไม่มีนัด" in outTask.body)
  }

  @Test fun habitOnlyMessageAndFridayWeeklyLinesComposeWithoutEmptyOrClearNote() {
    val friNow = bangkokUtc("2026-10-30", "14:00")
    val habits = listOf(
      HabitOfDay("h1", "สุขภาพ", "ยืดไหล่ 2 นาที", "ยืดเส้น", "ตื่นนอน", HabitCue.TIME, "07:05", 7 * 60 + 5, false, 4, 7, 4, StreakUnit.DAYS, 0),
      HabitOfDay("h2", "สุขภาพ", "เดินเล่น", "เดิน 15 นาที", null, HabitCue.PLACE, "สวน", null, false, 2, 3, 1, StreakUnit.WEEKS, 0),
    )

    val tomorrowOnlyPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(nowUtcMs = now, tzOffsetMinutes = tz, tomorrowHabits = habits),
    )
    val tomorrowOnlyOut = TomorrowPrepComposer.compose(tomorrowOnlyPlan)
    assertTrue("นิสัยพรุ่งนี้: ยืดไหล่ 2 นาที · 07:05" in tomorrowOnlyOut.body)
    assertFalse(TomorrowPrepComposer.EMPTY_BODY_TEXT in tomorrowOnlyOut.body)
    assertFalse(TomorrowPrepComposer.TOMORROW_CLEAR_NOTE in tomorrowOnlyOut.body)
    assertFalse("สัปดาห์นี้ 4 จาก 7" in tomorrowOnlyOut.body)

    val friPlan = TomorrowPrepSelector.select(
      TomorrowPrepInput(nowUtcMs = friNow, tzOffsetMinutes = tz, todayHabits = habits, tomorrowHabits = habits),
    )
    val friOut = TomorrowPrepComposer.compose(friPlan)
    assertTrue("นิสัยพรุ่งนี้: ยืดไหล่ 2 นาที · 07:05" in friOut.body)
    assertTrue("ยืดไหล่ 2 นาที สัปดาห์นี้ 4 จาก 7" in friOut.body)
    assertTrue("เดินเล่น สัปดาห์นี้ 2 จาก 3" in friOut.body)
    assertFalse(TomorrowPrepComposer.EMPTY_BODY_TEXT in friOut.body)
    assertFalse(TomorrowPrepComposer.TOMORROW_CLEAR_NOTE in friOut.body)
  }
}
