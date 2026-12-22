package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.thinking.intent.IntentScope
import com.bbpillow.haku.thinking.intent.Intention
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FreeTimeSuggesterTest {
  private val tz = 420 // Asia/Bangkok UTC+7
  private val day = "2026-12-21" // Monday
  private val now = bangkokUtc(day, "08:00")
  private val dayMs = 86_400_000L

  private fun bangkokUtc(targetDay: String, hhmm: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${targetDay}T$hhmm:00.000Z")) - tz * 60_000L

  private fun task(
    id: String,
    title: String,
    dueDay: String? = null,
    important: Boolean = false,
    createdUtcMs: Long = now - 5L * dayMs,
    doneUtcMs: Long? = null,
    status: TaskStatus = if (doneUtcMs != null) TaskStatus.DONE else TaskStatus.NOT_STARTED,
    assigneeName: String? = null,
    sentUtcMs: Long? = null,
    replyUtcMs: Long? = null,
  ) = TaskRecord(
    id = id,
    title = title,
    dueUtcMs = dueDay?.let { TaskRules.dueOfDay(it, tz) },
    important = important,
    createdUtcMs = createdUtcMs,
    doneUtcMs = doneUtcMs,
    status = status,
    assigneeName = assigneeName,
    sentUtcMs = sentUtcMs,
    replyUtcMs = replyUtcMs,
  )

  private fun cue(
    id: String,
    summary: String,
    dueDay: String? = null,
    capturedUtcMs: Long = now - 3_600_000L,
    expiresUtcMs: Long = now + dayMs,
  ) = NotificationCueRecord(
    id = id,
    packageName = "jp.naver.line.android",
    appName = "LINE",
    senderLabel = "พี่เอ",
    actionSummary = summary,
    dueDay = dueDay,
    capturedUtcMs = capturedUtcMs,
    expiresUtcMs = expiresUtcMs,
  )

  private fun intention(
    id: String,
    trigger: String,
    reminder: String,
    expiresAtMs: Long = now + 7L * dayMs,
  ) = Intention(
    id = id,
    trigger = trigger,
    reminder = reminder,
    scope = IntentScope.APPOINTMENT,
    maxFires = 1,
    cooldownMs = Intention.DEFAULT_COOLDOWN_MS,
    expiresAtMs = expiresAtMs,
    createdAtMs = now - dayMs,
  )

  @Test fun ranksFourTaskGroupsInStrictPriorityOrder() {
    // Arrange
    val freeDay = FreeDay(day, hasAppointments = false, slots = listOf(FreeSlot(day, 9 * 60, 18 * 60)))
    val tasks = listOf(
      task("old", "จัดไฟล์เก่า", createdUtcMs = now - 12L * dayMs),
      task("wait", "ส่งใบเสนอราคา", status = TaskStatus.WAITING_REPLY, assigneeName = "คุณบี", sentUtcMs = now - 2L * dayMs),
      task("imp", "วางแผนไตรมาสหน้า", important = true),
      task("due", "สรุปยอดขาย", dueDay = "2026-12-23"), // Wednesday
    )

    // Act
    val result = FreeTimeSuggester.suggest(freeDay, tasks, now, tz, max = 4)

    // Assert
    assertEquals(
      listOf(
        SuggestionSource.TASK_DUE_SOON,
        SuggestionSource.TASK_IMPORTANT,
        SuggestionSource.WAITING_REPLY,
        SuggestionSource.TASK_OLD,
      ),
      result.map { it.source },
    )
    assertEquals(listOf("task:due", "task:imp", "task:wait", "task:old"), result.map { it.key })
    assertEquals("ครบกำหนด พ 23 ธ.ค.", result[0].reason)
    assertEquals("สำคัญ ยังไม่มีกำหนด", result[1].reason)
    assertEquals("ตามงาน ส่งใบเสนอราคา", result[2].title)
    assertEquals("ส่งให้ คุณบี แล้วยังไม่ตอบ", result[2].reason)
    assertEquals("ค้างมา 12 วัน", result[3].reason)
  }

  @Test fun dueSoonTasksRankSoonestFirstAndExcludeDueBeyondSevenDays() {
    // Arrange
    val freeDay = FreeDay(day, hasAppointments = false, slots = listOf(FreeSlot(day, 9 * 60, 18 * 60)))
    val tasks = listOf(
      task("later", "เกินเจ็ดวัน", dueDay = "2026-12-29", important = true), // +8d -> TASK_IMPORTANT
      task("day7", "วันที่เจ็ด", dueDay = "2026-12-28"), // +7d -> TASK_DUE_SOON
      task("day1", "พรุ่งนี้", dueDay = "2026-12-22"), // +1d -> TASK_DUE_SOON
      task("overdue", "เลยกำหนดแล้ว", dueDay = "2026-12-20"), // -1d -> TASK_DUE_SOON
    )

    // Act
    val result = FreeTimeSuggester.suggest(freeDay, tasks, now, tz, max = 4)

    // Assert
    assertEquals(listOf("task:overdue", "task:day1", "task:day7", "task:later"), result.map { it.key })
    assertEquals(
      listOf(
        SuggestionSource.TASK_DUE_SOON,
        SuggestionSource.TASK_DUE_SOON,
        SuggestionSource.TASK_DUE_SOON,
        SuggestionSource.TASK_IMPORTANT,
      ),
      result.map { it.source },
    )
    assertTrue(result[0].reason.startsWith("เลยกำหนด"))
    assertEquals("สำคัญ · กำหนด อ 29 ธ.ค.", result[3].reason)
  }

  @Test fun unsentDelegatedTasksAreSkippedButWaitingOnesStay() {
    val freeDay = FreeDay(day, hasAppointments = false, slots = listOf(FreeSlot(day, 9 * 60, 18 * 60)))
    val tasks = listOf(
      task("invite", "ไปนัด: ประชุม", dueDay = "2026-12-22", assigneeName = "คุณบี"),
      task("wait", "ส่งใบเสนอราคา", status = TaskStatus.WAITING_REPLY, assigneeName = "คุณบี", sentUtcMs = now - 2L * dayMs),
    )

    val result = FreeTimeSuggester.suggest(freeDay, tasks, now, tz, max = 4)

    assertEquals(listOf("task:wait"), result.map { it.key })
  }

  @Test fun snoozedKeysAndDoneTasksAreSkipped() {
    // Arrange
    val freeDay = FreeDay(day, hasAppointments = false, slots = listOf(FreeSlot(day, 9 * 60, 18 * 60)))
    val tasks = listOf(
      task("done", "ทำเสร็จแล้ว", dueDay = "2026-12-21", doneUtcMs = now - 1_000L),
      task("snoozed", "เลื่อนไปก่อน", dueDay = "2026-12-22"),
      task("active", "งานที่เหลือ", important = true),
    )

    // Act
    val result = FreeTimeSuggester.suggest(freeDay, tasks, now, tz, snoozedKeys = setOf("task:snoozed"))

    // Assert
    assertEquals(listOf("task:active"), result.map { it.key })
  }

  @Test fun capsSuggestionsAtDefaultMaxThree() {
    // Arrange
    val freeDay = FreeDay(day, hasAppointments = false, slots = listOf(FreeSlot(day, 9 * 60, 18 * 60)))
    val tasks = (1..5).map { task("t$it", "งาน $it", createdUtcMs = now - (10L - it) * dayMs) }

    // Act
    val result = FreeTimeSuggester.suggest(freeDay, tasks, now, tz)

    // Assert
    assertEquals(3, result.size)
    assertEquals(listOf("task:t1", "task:t2", "task:t3"), result.map { it.key })
  }

  @Test fun twoHourSlotHoldsAtMostTwoSixtyMinuteBlocks() {
    // Arrange
    val freeDay = FreeDay(day, hasAppointments = true, slots = listOf(FreeSlot(day, 11 * 60, 13 * 60)))
    val tasks = (1..4).map { task("t$it", "งาน $it", dueDay = "2026-12-2${it}") }

    // Act
    val result = FreeTimeSuggester.suggest(freeDay, tasks, now, tz)

    // Assert
    assertEquals(2, result.size)
    assertEquals(FreeSlot(day, 11 * 60, 12 * 60), result[0].slot)
    assertEquals(bangkokUtc(day, "11:00"), result[0].startUtcMs)
    assertEquals(bangkokUtc(day, "12:00"), result[0].endUtcMs)
    assertEquals(FreeSlot(day, 12 * 60, 13 * 60), result[1].slot)
    assertEquals(bangkokUtc(day, "12:00"), result[1].startUtcMs)
    assertEquals(bangkokUtc(day, "13:00"), result[1].endUtcMs)
  }

  @Test fun fillsMultipleSlotsInChronologicalOrderWithBangkokOffset420() {
    // Arrange
    val freeDay = FreeDay(
      day = day,
      hasAppointments = true,
      slots = listOf(
        FreeSlot(day, 15 * 60, 17 * 60),
        FreeSlot(day, 11 * 60, 13 * 60),
      ),
    )
    val tasks = (1..4).map { task("t$it", "งาน $it", createdUtcMs = now - (10L - it) * dayMs) }

    // Act
    val result = FreeTimeSuggester.suggest(freeDay, tasks, now, tz)

    // Assert
    assertEquals(listOf("task:t1", "task:t2", "task:t3"), result.map { it.key })
    assertEquals(bangkokUtc(day, "11:00"), result[0].startUtcMs)
    assertEquals(bangkokUtc(day, "12:00"), result[0].endUtcMs)
    assertEquals(bangkokUtc(day, "12:00"), result[1].startUtcMs)
    assertEquals(bangkokUtc(day, "13:00"), result[1].endUtcMs)
    assertEquals(bangkokUtc(day, "15:00"), result[2].startUtcMs)
    assertEquals(bangkokUtc(day, "16:00"), result[2].endUtcMs)
  }

  @Test fun emptySlotsReturnsEmptyList() {
    // Arrange
    val freeDay = FreeDay(day, hasAppointments = true, slots = emptyList())
    val tasks = listOf(task("t1", "งานด่วน", dueDay = day, important = true))

    // Act
    val result = FreeTimeSuggester.suggest(freeDay, tasks, now, tz)

    // Assert
    assertTrue(result.isEmpty())
  }

  @Test fun optionalCuesAndIntentionsFillRemainingSlotsAfterTasks() {
    // Arrange
    val freeDay = FreeDay(day, hasAppointments = false, slots = listOf(FreeSlot(day, 9 * 60, 18 * 60)))
    val tasks = listOf(task("t1", "งานหลัก", important = true))
    val cues = listOf(
      cue("c1", "ส่งสไลด์ให้ทีม", dueDay = "2026-12-22"),
      cue("c-expired", "หมดอายุแล้ว", expiresUtcMs = now - 1_000L),
      cue("c-snoozed", "เลื่อนไปก่อน"),
    )
    val intentions = listOf(
      intention("i1", "ประชุมลูกค้า", "เตรียมตัวอย่างงาน"),
      intention("i-expired", "เก่า", "ไม่ควรขึ้น", expiresAtMs = now - 1_000L),
      intention("i-snoozed", "เลื่อน", "ไม่ควรขึ้น"),
    )

    // Act
    val result = FreeTimeSuggester.suggest(
      freeDay = freeDay,
      tasks = tasks,
      nowUtcMs = now,
      tzOffsetMinutes = tz,
      snoozedKeys = setOf("cue:c-snoozed", "intention:i-snoozed"),
      intentions = intentions,
      cues = cues,
    )

    // Assert
    assertEquals(listOf("task:t1", "cue:c1", "intention:i1"), result.map { it.key })
    assertEquals(
      listOf(SuggestionSource.TASK_IMPORTANT, SuggestionSource.CUE, SuggestionSource.INTENTION),
      result.map { it.source },
    )
  }
}
