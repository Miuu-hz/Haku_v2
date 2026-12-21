package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TomorrowPrepFreeSuggestionsTest {
  private val tz = 420 // Asia/Bangkok UTC+7
  // Monday 2026-12-21 14:00 +07 -> tomorrow = Tuesday 2026-12-22
  private val now = bangkokUtc("2026-12-21", "14:00")

  private fun bangkokUtc(day: String, hhmm: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T$hhmm:00.000Z")) - tz * 60_000L

  private fun task(id: String, title: String, createdOffsetDays: Long = 5) = TaskRecord(
    id = id,
    title = title,
    dueUtcMs = null,
    important = false,
    createdUtcMs = now - createdOffsetDays * 86_400_000L,
  )

  @Test fun freeTomorrowWithOpenTaskProducesPrepMessageAlone() {
    val plan = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = now,
        tzOffsetMinutes = tz,
        tasks = listOf(task("t1", "อ่านสัญญาเช่า")),
      ),
    )

    assertFalse(plan.isEmpty)
    assertEquals(1, plan.freeSuggestions.size)

    val out = TomorrowPrepComposer.compose(plan, DiaryStyle(EndingParticle.KRAP))
    assertTrue("พรุ่งนี้ว่าง 09:00–18:00 · เสนอ อ่านสัญญาเช่า 09:00–10:00" in out.body)
    assertFalse(TomorrowPrepComposer.EMPTY_BODY_TEXT in out.body)
    assertFalse(TomorrowPrepComposer.TOMORROW_CLEAR_NOTE in out.body)
  }

  @Test fun freeSuggestionLinesAppendAtEndWhenOtherItemsExist() {
    val plan = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = now,
        tzOffsetMinutes = tz,
        calendar = listOf(
          CalendarRowInput("c1", "ประชุมทีม", bangkokUtc("2026-12-22", "10:00"), bangkokUtc("2026-12-22", "11:00")),
        ),
        tasks = listOf(task("t1", "อ่านสัญญาเช่า")),
      ),
    )

    val out = TomorrowPrepComposer.compose(plan, DiaryStyle(EndingParticle.KRAP))
    val schedIdx = out.body.indexOf("ตารางพรุ่งนี้:")
    val freeIdx = out.body.indexOf("ช่วงว่าง:")
    assertTrue(schedIdx >= 0 && freeIdx > schedIdx)
    assertTrue("พรุ่งนี้ว่าง 11:00–18:00 · เสนอ อ่านสัญญาเช่า 11:00–12:00" in out.body)
  }

  @Test fun absentWhenNoTasksAllSnoozedNoGapsOrUnreadableCalendar() {
    val noTasks = TomorrowPrepSelector.select(TomorrowPrepInput(nowUtcMs = now, tzOffsetMinutes = tz))
    assertTrue(noTasks.isEmpty)
    assertTrue(noTasks.freeSuggestions.isEmpty())

    val snoozed = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = now,
        tzOffsetMinutes = tz,
        tasks = listOf(task("t1", "อ่านสัญญาเช่า")),
        snoozedSuggestionKeys = setOf("task:t1"),
      ),
    )
    assertTrue(snoozed.isEmpty)
    assertTrue(snoozed.freeSuggestions.isEmpty())

    val unreadable = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = now,
        tzOffsetMinutes = tz,
        tasks = listOf(task("t1", "อ่านสัญญาเช่า")),
        calendarReadable = false,
      ),
    )
    assertTrue(unreadable.freeSuggestions.isEmpty())

    val bookedAllWeek = (1..8).map { offset ->
      val day = MemoryFormat.dayOf(requireNotNull(MemoryFormat.parseUtc("2026-12-21T00:00:00.000Z")) + offset * 86_400_000L)
      CalendarRowInput("full-$offset", "ประชุมทั้งวัน", bangkokUtc(day, "09:00"), bangkokUtc(day, "18:00"))
    }
    val noGaps = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = now,
        tzOffsetMinutes = tz,
        calendar = bookedAllWeek,
        tasks = listOf(task("t1", "อ่านสัญญาเช่า")),
      ),
    )
    assertTrue(noGaps.freeSuggestions.isEmpty())
  }

  @Test fun capsAtTwoLinesAndFallsBackToNextFreeDayWhenTomorrowBooked() {
    val plan = TomorrowPrepSelector.select(
      TomorrowPrepInput(
        nowUtcMs = now,
        tzOffsetMinutes = tz,
        calendar = listOf(
          CalendarRowInput("tmr-full", "ประชุมทั้งวัน", bangkokUtc("2026-12-22", "09:00"), bangkokUtc("2026-12-22", "18:00")),
        ),
        tasks = listOf(
          task("t1", "งาน 1", createdOffsetDays = 10),
          task("t2", "งาน 2", createdOffsetDays = 8),
          task("t3", "งาน 3", createdOffsetDays = 6),
        ),
      ),
    )

    assertEquals(2, plan.freeSuggestions.size)
    assertEquals(listOf("2026-12-23", "2026-12-23"), plan.freeSuggestions.map { it.day })
    val out = TomorrowPrepComposer.compose(plan, DiaryStyle(EndingParticle.KRAP))
    assertTrue("พ 23 ธ.ค. ว่าง 09:00–18:00 · เสนอ งาน 1 09:00–10:00" in out.body)
    assertTrue("พ 23 ธ.ค. ว่าง 09:00–18:00 · เสนอ งาน 2 10:00–11:00" in out.body)
    assertFalse("งาน 3" in out.body)
  }
}
