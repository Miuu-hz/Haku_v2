package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.settings.BriefKind

/**
 * Enforces daily nudge budget, quiet hours, and per-kind muting before posting a proactive brief.
 */
object NudgeBudget {
  private const val MIN_MS = 60_000L
  private const val DAY_MS = 86_400_000L
  private const val DAY_MINUTES = 24 * 60

  fun canPost(
    profile: ProfileRecord,
    kind: BriefKind,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
    postedTodayCount: Int,
  ): Boolean = canPost(profile, kind.name, nowUtcMs, tzOffsetMinutes, postedTodayCount)

  fun canPost(
    profile: ProfileRecord,
    kindName: String,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
    postedTodayCount: Int,
  ): Boolean {
    if (profile.mutedKinds.any { it.equals(kindName, ignoreCase = true) }) return false
    if (postedTodayCount >= profile.briefMaxPerDay) return false
    val from = profile.quietFromMinute
    val to = profile.quietToMinute
    if (from != null && to != null) {
      val localMs = nowUtcMs + tzOffsetMinutes * MIN_MS
      val minute = (localMs.mod(DAY_MS) / MIN_MS).toInt()
      if (inQuietRange(minute, from.coerceIn(0, DAY_MINUTES - 1), to.coerceIn(0, DAY_MINUTES - 1))) {
        return false
      }
    }
    return true
  }

  private fun inQuietRange(minute: Int, from: Int, to: Int): Boolean = when {
    from == to -> false
    from < to -> minute in from until to
    else -> minute >= from || minute < to
  }
}
