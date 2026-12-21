package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.capture.CalendarRowInput as CaptureCalendarRowInput
import com.bbpillow.haku.memory.MemoryFormat

/** A free contiguous gap on a local calendar day (`yyyy-MM-dd`). */
data class FreeSlot(
  val day: String,
  val startMinute: Int,
  val endMinute: Int,
) {
  val minutes: Int
    get() = (endMinute - startMinute).coerceAtLeast(0)
}

/** Availability summary for a local calendar day (`yyyy-MM-dd`). */
data class FreeDay(
  val day: String,
  val hasAppointments: Boolean,
  val slots: List<FreeSlot>,
) {
  val isFreeDay: Boolean
    get() = !hasAppointments
}

/**
 * Pure Kotlin finder for free working-window slots on a given local day.
 * Clips UTC busy intervals to the target day, merges overlaps/adjacencies,
 * and returns every free gap at least [DEFAULT_MIN_GAP_MINUTES] long.
 */
object FreeSlotFinder {
  const val DEFAULT_WINDOW_START_MINUTE = 9 * 60
  const val DEFAULT_WINDOW_END_MINUTE = 18 * 60
  const val DEFAULT_MIN_GAP_MINUTES = 120
  const val NOW_ROUND_STEP_MINUTES = 15

  internal const val MIN_MS = 60_000L
  internal const val DAY_MS = 86_400_000L
  private const val DAY_MINUTES = 24 * 60

  fun find(
    day: String,
    busy: List<Pair<Long, Long>>,
    tzOffsetMinutes: Int,
    windowStartMinute: Int = DEFAULT_WINDOW_START_MINUTE,
    windowEndMinute: Int = DEFAULT_WINDOW_END_MINUTE,
    minGapMinutes: Int = DEFAULT_MIN_GAP_MINUTES,
    nowUtcMs: Long? = null,
  ): FreeDay {
    val dayStartUtcMs = dayStartUtc(day, tzOffsetMinutes)
    val dayEndUtcMs = dayStartUtcMs + DAY_MS
    val clipped = clipToDayMinutes(busy, dayStartUtcMs, dayEndUtcMs)
    val hasAppointments = clipped.isNotEmpty()
    val merged = mergeIntervals(clipped)
    val effectiveStart = effectiveWindowStart(
      windowStartMinute = windowStartMinute,
      dayStartUtcMs = dayStartUtcMs,
      dayEndUtcMs = dayEndUtcMs,
      nowUtcMs = nowUtcMs,
    )
    val clampedEnd = windowEndMinute.coerceIn(0, DAY_MINUTES)
    if (effectiveStart >= clampedEnd || minGapMinutes <= 0) {
      return FreeDay(day = day, hasAppointments = hasAppointments, slots = emptyList())
    }
    val slots = collectGaps(day, merged, effectiveStart, clampedEnd, minGapMinutes)
    return FreeDay(day = day, hasAppointments = hasAppointments, slots = slots)
  }

  /**
   * Builds busy UTC intervals from platform calendar rows and pending appointment offers.
   * Skips canceled, declined, and all-day calendar rows, and skips all-day offers.
   */
  fun busyFromCalendar(
    rows: List<CaptureCalendarRowInput>,
    offers: List<PendingOfferRecord> = emptyList(),
  ): List<Pair<Long, Long>> {
    val calendarBusy = rows
      .filter { !it.canceled && !it.declined && !it.allDay && it.endUtcMs > it.beginUtcMs }
      .map { it.beginUtcMs to it.endUtcMs }
    val offerBusy = offers
      .filter { !it.allDay && it.endUtcMs > it.startUtcMs }
      .map { it.startUtcMs to it.endUtcMs }
    return calendarBusy + offerBusy
  }

  private fun clipToDayMinutes(
    busy: List<Pair<Long, Long>>,
    dayStartUtcMs: Long,
    dayEndUtcMs: Long,
  ): List<Pair<Int, Int>> = busy.mapNotNull { (rawStart, rawEnd) ->
    if (rawEnd <= rawStart) return@mapNotNull null
    val s = maxOf(rawStart, dayStartUtcMs)
    val e = minOf(rawEnd, dayEndUtcMs)
    if (e <= s) return@mapNotNull null
    val startMin = ((s - dayStartUtcMs) / MIN_MS).toInt().coerceIn(0, DAY_MINUTES)
    val endMin = (((e - dayStartUtcMs) + MIN_MS - 1L) / MIN_MS).toInt().coerceIn(0, DAY_MINUTES)
    if (endMin > startMin) startMin to endMin else null
  }

  private fun mergeIntervals(intervals: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
    if (intervals.isEmpty()) return emptyList()
    val sorted = intervals.sortedWith(compareBy<Pair<Int, Int>>({ it.first }, { it.second }))
    val merged = mutableListOf<Pair<Int, Int>>()
    var (curStart, curEnd) = sorted.first()
    for (i in 1 until sorted.size) {
      val (nextStart, nextEnd) = sorted[i]
      if (nextStart <= curEnd) {
        curEnd = maxOf(curEnd, nextEnd)
      } else {
        merged += curStart to curEnd
        curStart = nextStart
        curEnd = nextEnd
      }
    }
    merged += curStart to curEnd
    return merged
  }

  private fun effectiveWindowStart(
    windowStartMinute: Int,
    dayStartUtcMs: Long,
    dayEndUtcMs: Long,
    nowUtcMs: Long?,
  ): Int {
    val clampedStart = windowStartMinute.coerceIn(0, DAY_MINUTES)
    if (nowUtcMs == null || nowUtcMs !in dayStartUtcMs until dayEndUtcMs) {
      return clampedStart
    }
    val stepMs = NOW_ROUND_STEP_MINUTES * MIN_MS
    val roundedNowMin = (((nowUtcMs - dayStartUtcMs) + stepMs - 1L) / stepMs * NOW_ROUND_STEP_MINUTES).toInt()
    return maxOf(clampedStart, roundedNowMin)
  }

  private fun collectGaps(
    day: String,
    merged: List<Pair<Int, Int>>,
    windowStart: Int,
    windowEnd: Int,
    minGapMinutes: Int,
  ): List<FreeSlot> {
    val slots = mutableListOf<FreeSlot>()
    var cursor = windowStart
    for ((busyStart, busyEnd) in merged) {
      if (busyEnd <= cursor) continue
      if (busyStart >= windowEnd) break
      if (busyStart - cursor >= minGapMinutes) {
        slots += FreeSlot(day = day, startMinute = cursor, endMinute = busyStart)
      }
      cursor = maxOf(cursor, busyEnd)
      if (cursor >= windowEnd) break
    }
    if (windowEnd - cursor >= minGapMinutes) {
      slots += FreeSlot(day = day, startMinute = cursor, endMinute = windowEnd)
    }
    return slots
  }

  internal fun dayStartUtc(day: String, tzOffsetMinutes: Int): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } - tzOffsetMinutes * MIN_MS

  internal fun parseEpochDay(day: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" }.floorDiv(DAY_MS)
}
