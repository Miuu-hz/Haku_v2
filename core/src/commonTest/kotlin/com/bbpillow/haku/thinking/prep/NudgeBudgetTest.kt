package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.settings.BriefKind
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NudgeBudgetTest {
  private val tz = 7 * 60
  private fun bangkokUtc(day: String, hhmm: String) =
    requireNotNull(MemoryFormat.parseUtc("${day}T$hhmm:00.000Z")) - tz * 60_000L

  @Test fun enforcesMutedKindsDailyMaxAndQuietHoursIncludingOvernight() {
    val base = ProfileRecord(
      briefMaxPerDay = 2,
      quietFromMinute = 22 * 60,
      quietToMinute = 7 * 60,
      mutedKinds = listOf("evening"),
    )
    val afternoon = bangkokUtc("2026-10-28", "14:00")

    // Allowed when unmuted, under cap, and outside quiet hours
    assertTrue(NudgeBudget.canPost(base, BriefKind.AFTERNOON, afternoon, tz, postedTodayCount = 0))
    assertTrue(NudgeBudget.canPost(base, BriefKind.AFTERNOON, afternoon, tz, postedTodayCount = 1))

    // Blocked when daily max reached
    assertFalse(NudgeBudget.canPost(base, BriefKind.AFTERNOON, afternoon, tz, postedTodayCount = 2))

    // Blocked when kind is muted (case-insensitive)
    assertFalse(NudgeBudget.canPost(base, BriefKind.EVENING, afternoon, tz, postedTodayCount = 0))

    // Overnight quiet hours 22:00..07:00
    assertFalse(NudgeBudget.canPost(base, BriefKind.AFTERNOON, bangkokUtc("2026-10-28", "22:00"), tz, 0))
    assertFalse(NudgeBudget.canPost(base, BriefKind.AFTERNOON, bangkokUtc("2026-10-28", "23:45"), tz, 0))
    assertFalse(NudgeBudget.canPost(base, BriefKind.AFTERNOON, bangkokUtc("2026-10-29", "02:30"), tz, 0))
    assertFalse(NudgeBudget.canPost(base, BriefKind.AFTERNOON, bangkokUtc("2026-10-29", "06:59"), tz, 0))
    assertTrue(NudgeBudget.canPost(base, BriefKind.AFTERNOON, bangkokUtc("2026-10-29", "07:00"), tz, 0))
    assertTrue(NudgeBudget.canPost(base, BriefKind.AFTERNOON, bangkokUtc("2026-10-28", "21:59"), tz, 0))

    // Daytime quiet hours 13:00..15:00
    val daytimeQuiet = base.copy(quietFromMinute = 13 * 60, quietToMinute = 15 * 60)
    assertFalse(NudgeBudget.canPost(daytimeQuiet, BriefKind.AFTERNOON, afternoon, tz, 0))
    assertTrue(NudgeBudget.canPost(daytimeQuiet, BriefKind.AFTERNOON, bangkokUtc("2026-10-28", "15:00"), tz, 0))
  }

  @Test fun enforcesStringKindForHabits() {
    val base = ProfileRecord(
      briefMaxPerDay = 2,
      quietFromMinute = 22 * 60,
      quietToMinute = 7 * 60,
      mutedKinds = emptyList(),
    )
    val afternoon = bangkokUtc("2026-10-28", "14:00")

    assertTrue(NudgeBudget.canPost(base, "HABIT", afternoon, tz, postedTodayCount = 0))
    assertTrue(NudgeBudget.canPost(base, "HABIT", afternoon, tz, postedTodayCount = 1))
    assertFalse(NudgeBudget.canPost(base, "HABIT", afternoon, tz, postedTodayCount = 2))
    assertFalse(NudgeBudget.canPost(base.copy(mutedKinds = listOf("habit")), "HABIT", afternoon, tz, postedTodayCount = 0))
    assertFalse(NudgeBudget.canPost(base, "HABIT", bangkokUtc("2026-10-28", "23:00"), tz, postedTodayCount = 0))
  }
}
