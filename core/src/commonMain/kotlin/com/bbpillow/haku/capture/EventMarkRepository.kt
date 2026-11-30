package com.bbpillow.haku.capture

/** One calendar activity the user ticked. [doneUtcMs] is null after the user unticks it. */
data class EventMarkRecord(val eventKey: String, val doneUtcMs: Long?)

/** The key of a calendar activity: calendar event id, a colon, then its begin time (the same event twice a day is two keys). */
object EventMarkKey {
  fun of(calendarEventId: String, beginUtcMs: Long): String = "$calendarEventId:$beginUtcMs"

  /** The begin time the key was made from, or null when the key has no time at the end. */
  fun beginUtcMsOf(eventKey: String): Long? = eventKey.substringAfterLast(':').toLongOrNull()
}

/**
 * The user's "done" ticks on calendar activities (the calendar itself has no done state). Only what the user ticked is
 * stored. Marks older than the retention window are removed by [deleteOlderThan].
 */
interface EventMarkRepository {
  fun mark(eventKey: String, nowUtcMs: Long)
  fun unmark(eventKey: String, nowUtcMs: Long)
  fun isDone(eventKey: String): Boolean

  /** Marks whose activity began in [fromUtcMs, toUtcMs), ticked or unticked. */
  fun marksBetween(fromUtcMs: Long, toUtcMs: Long): List<EventMarkRecord>

  /** Drops rows last changed before [cutoffUtcMs]. Returns how many were removed. */
  fun deleteOlderThan(cutoffUtcMs: Long): Int

  fun clear()
}
