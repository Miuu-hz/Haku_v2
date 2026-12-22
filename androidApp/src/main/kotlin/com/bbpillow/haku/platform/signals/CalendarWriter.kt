package com.bbpillow.haku.platform.signals

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.util.Log
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.notification.NotificationAppointmentRule
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.plan.NewAppointment
import java.time.ZoneId
import java.util.TimeZone

/**
 * Android adapter for calendar writes and conflict checks.
 * One-tap writes from chat appointment cards go through here.
 */
object CalendarWriter {
  private const val TAG = "CalendarWriter"
  private const val DAY_MS = 86_400_000L
  private const val DEFAULT_REMINDER_MINUTES = 15

  private val CALENDAR_PROJECTION = arrayOf(
    CalendarContract.Calendars._ID,
    CalendarContract.Calendars.IS_PRIMARY,
    CalendarContract.Calendars.ACCOUNT_TYPE,
  )

  private val INSTANCES_PROJECTION = arrayOf(
    CalendarContract.Instances.EVENT_ID,
    CalendarContract.Instances.BEGIN,
    CalendarContract.Instances.END,
    CalendarContract.Instances.TITLE,
    CalendarContract.Instances.ALL_DAY,
    CalendarContract.Instances.STATUS,
    CalendarContract.Instances.SELF_ATTENDEE_STATUS,
  )

  fun canWrite(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

  /** Blocking; call on IO. Event id, or null when no writable calendar / denied / failed. */
  fun insert(
    context: Context,
    title: String,
    startUtcMs: Long,
    endUtcMs: Long,
    allDay: Boolean = false,
    location: String? = null,
    rrule: String? = null,
    reminderMinutes: Int? = if (allDay) null else DEFAULT_REMINDER_MINUTES,
  ): Long? {
    if (!canWrite(context)) return null
    return try {
      val selection = "${CalendarContract.Calendars.VISIBLE} = 1 AND " +
        "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}"
      val cursor = context.contentResolver.query(
        CalendarContract.Calendars.CONTENT_URI,
        CALENDAR_PROJECTION,
        selection,
        null,
        null,
      ) ?: return null

      // ponytail: collect candidates, pick first primary, then google account, else the first writable
      val candidates = cursor.use { c ->
        buildList {
          while (c.moveToNext()) {
            val id = c.getLong(0)
            val isPrimary = !c.isNull(1) && c.getInt(1) == 1
            val isGoogle = c.getString(2) == "com.google"
            add(CalendarCandidate(id, isPrimary, isGoogle))
          }
        }
      }

      val calendarId = candidates.firstOrNull { it.isPrimary }?.id
        ?: candidates.firstOrNull { it.isGoogle }?.id
        ?: candidates.firstOrNull()?.id
        ?: return null

      val cleanRrule = rrule?.trim()?.takeIf { it.isNotEmpty() }
      val effectiveReminder = reminderMinutes?.takeIf { it >= 0 }

      val eventValues = ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID, calendarId)
        put(CalendarContract.Events.TITLE, title)
        val cleanLocation = location?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanLocation != null) {
          put(CalendarContract.Events.EVENT_LOCATION, cleanLocation)
        }
        if (allDay) {
          val tz = TimeZone.getDefault()
          val startOffset = tz.getOffset(startUtcMs)
          val endOffset = tz.getOffset(endUtcMs)
          val dtStart = (startUtcMs + startOffset).floorDiv(DAY_MS) * DAY_MS
          val dtEnd = (endUtcMs + endOffset).floorDiv(DAY_MS) * DAY_MS
          put(CalendarContract.Events.ALL_DAY, 1)
          put(CalendarContract.Events.DTSTART, dtStart)
          if (cleanRrule != null) {
            put(CalendarContract.Events.RRULE, cleanRrule)
            put(CalendarContract.Events.DURATION, NewAppointment.duration(startUtcMs, endUtcMs, allDay = true))
          } else {
            put(CalendarContract.Events.DTEND, dtEnd)
          }
          put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
        } else {
          put(CalendarContract.Events.DTSTART, startUtcMs)
          if (cleanRrule != null) {
            put(CalendarContract.Events.RRULE, cleanRrule)
            put(CalendarContract.Events.DURATION, NewAppointment.duration(startUtcMs, endUtcMs, allDay = false))
          } else {
            put(CalendarContract.Events.DTEND, endUtcMs)
          }
          put(CalendarContract.Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
        }
        if (effectiveReminder != null) {
          put(CalendarContract.Events.HAS_ALARM, 1)
        }
      }

      val eventUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, eventValues)
      val eventId = eventUri?.lastPathSegment?.toLongOrNull() ?: return null

      if (effectiveReminder != null) {
        // Don't fail event creation if reminder insert fails
        val reminderValues = ContentValues().apply {
          put(CalendarContract.Reminders.EVENT_ID, eventId)
          put(CalendarContract.Reminders.MINUTES, effectiveReminder)
          put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }
        try {
          context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)
        } catch (e: Exception) {
          Log.e(TAG, "Failed to insert reminder: ${e::class.simpleName}")
        }
      }

      eventId
    } catch (e: SecurityException) {
      Log.e(TAG, "Missing calendar permission to insert event", e)
      null
    } catch (e: Exception) {
      Log.e(TAG, "Failed to insert calendar event", e)
      null
    }
  }

  /** Blocking; call on IO. Overlapping events (not all-day, not cancelled, not declined); empty without READ_CALENDAR. */
  fun conflicts(
    context: Context,
    startUtcMs: Long,
    endUtcMs: Long,
    allDay: Boolean = false,
  ): List<CalendarRowInput> {
    if (allDay) return emptyList()
    if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
      return emptyList()
    }
    if (startUtcMs > endUtcMs) return emptyList()
    return try {
      val cursor = CalendarContract.Instances.query(
        context.contentResolver,
        INSTANCES_PROJECTION,
        startUtcMs,
        endUtcMs,
      ) ?: return emptyList()

      cursor.use { c ->
        buildList {
          while (c.moveToNext()) {
            val isRowAllDay = c.getInt(4) != 0
            val canceled = c.getInt(5) == CalendarContract.Events.STATUS_CANCELED
            val declined = c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
            val begin = c.getLong(1)
            val end = c.getLong(2)
            if (!isRowAllDay && !canceled && !declined && begin < endUtcMs && end > startUtcMs) {
              add(
                CalendarRowInput(
                  eventId = c.getLong(0),
                  beginUtcMs = begin,
                  endUtcMs = end,
                  title = c.getString(3),
                  allDay = isRowAllDay,
                  canceled = canceled,
                  declined = declined,
                ),
              )
            }
          }
        }
      }
    } catch (e: SecurityException) {
      Log.e(TAG, "Missing calendar permission to query conflicts", e)
      emptyList()
    } catch (e: Exception) {
      Log.e(TAG, "Failed to query calendar conflicts", e)
      emptyList()
    }
  }

  /** Blocking; call on IO. The card / heads-up line for the first overlap, e.g. ชนกับ “ประชุม” 10:00–11:00; null = free. */
  fun conflictLine(
    context: Context,
    startUtcMs: Long,
    endUtcMs: Long,
    tzOffsetMinutes: Int,
    allDay: Boolean = false,
  ): String? {
    if (allDay) return null
    val first = conflicts(context, startUtcMs, endUtcMs, allDay).firstOrNull() ?: return null
    fun hhmm(utcMs: Long) = MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * 60_000L).substring(11, 16)
    return "ชนกับ “${NotificationAppointmentRule.shortTitle(first.title.orEmpty())}” ${hhmm(first.beginUtcMs)}–${hhmm(first.endUtcMs)}"
  }

  private data class CalendarCandidate(
    val id: Long,
    val isPrimary: Boolean,
    val isGoogle: Boolean,
  )
}
