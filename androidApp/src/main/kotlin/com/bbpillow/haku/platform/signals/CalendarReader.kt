package com.bbpillow.haku.platform.signals

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.CalendarContract
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.isHolidayCalendar
import com.bbpillow.haku.surface.plan.CalendarEventDetail
import com.bbpillow.haku.surface.plan.SelfStatus
import com.bbpillow.haku.surface.plan.findMeetingUrl
import com.bbpillow.haku.surface.plan.plainDescription
import java.time.Instant
import java.time.ZoneId

/** Read-only view of the device calendar, local yesterday..tomorrow. Filtering (all-day, cancelled...) is core's job. */
object CalendarReader {
  private val PROJECTION = arrayOf(
    CalendarContract.Instances.EVENT_ID,
    CalendarContract.Instances.BEGIN,
    CalendarContract.Instances.END,
    CalendarContract.Instances.TITLE,
    CalendarContract.Instances.ALL_DAY,
    CalendarContract.Instances.STATUS,
    CalendarContract.Instances.SELF_ATTENDEE_STATUS,
    CalendarContract.Instances.EVENT_LOCATION,
    CalendarContract.Instances.DISPLAY_COLOR,
    CalendarContract.Instances.OWNER_ACCOUNT,
    CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
  )

  private val DETAIL_PROJECTION = arrayOf(
    CalendarContract.Events.DESCRIPTION,
    CalendarContract.Events.CALENDAR_DISPLAY_NAME,
    CalendarContract.Events.ACCOUNT_NAME,
    CalendarContract.Events.ORGANIZER,
    CalendarContract.Events.RRULE,
    CalendarContract.Events.RDATE,
    CalendarContract.Events.EVENT_LOCATION,
    CalendarContract.Events.SELF_ATTENDEE_STATUS,
  )

  private val ATTENDEE_PROJECTION = arrayOf(
    CalendarContract.Attendees.ATTENDEE_EMAIL,
    CalendarContract.Attendees.ATTENDEE_STATUS,
  )

  /** Yesterday through tomorrow in local time; also the replace window for rescheduled/cancelled events. */
  fun window(nowUtcMs: Long): Pair<Long, Long> {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(nowUtcMs).atZone(zone).toLocalDate()
    return today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() to
      today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
  }

  fun read(context: Context, fromUtcMs: Long, toUtcMs: Long): List<CalendarRowInput> {
    if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
    val cursor = CalendarContract.Instances.query(context.contentResolver, PROJECTION, fromUtcMs, toUtcMs) ?: return emptyList()
    return mapCursor(cursor)
  }

  /** Returns null when READ_CALENDAR is missing or the provider returned a null cursor so callers can distinguish unreadable from empty. */
  fun readChecked(context: Context, fromUtcMs: Long, toUtcMs: Long): List<CalendarRowInput>? {
    if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
    val cursor = CalendarContract.Instances.query(context.contentResolver, PROJECTION, fromUtcMs, toUtcMs) ?: return null
    return mapCursor(cursor)
  }

  fun readDetail(context: Context, eventId: Long): CalendarEventDetail? {
    if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
    return runCatching {
      val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
      val row = context.contentResolver.query(uri, DETAIL_PROJECTION, null, null, null)?.use { c ->
        if (!c.moveToFirst()) return@use null
        EventRow(
          description = c.cleanString(0),
          calendarName = c.cleanString(1),
          accountName = c.cleanString(2),
          organizer = c.cleanString(3),
          isRecurring = !c.getString(4).isNullOrBlank() || !c.getString(5).isNullOrBlank(),
          location = c.cleanString(6),
          eventSelfStatus = if (c.isNull(7)) CalendarContract.Attendees.ATTENDEE_STATUS_NONE else c.getInt(7),
        )
      } ?: return@runCatching null

      val (attendeeCount, attendeeSelfStatus) = readAttendees(context, eventId, row.accountName)
      val selfStatus = attendeeSelfStatus?.takeIf { it != SelfStatus.NONE } ?: mapSelfStatus(row.eventSelfStatus)
      CalendarEventDetail(
        description = plainDescription(row.description),
        calendarName = row.calendarName,
        accountName = row.accountName,
        organizer = row.organizer,
        attendeeCount = attendeeCount,
        selfStatus = selfStatus,
        isRecurring = row.isRecurring,
        location = row.location,
        meetingUrl = findMeetingUrl(row.location, row.description),
      )
    }.getOrNull()
  }

  private fun readAttendees(context: Context, eventId: Long, accountName: String?): Pair<Int, SelfStatus?> =
    runCatching {
      CalendarContract.Attendees.query(context.contentResolver, eventId, ATTENDEE_PROJECTION)?.use { c ->
        var count = 0
        var selfStatus: SelfStatus? = null
        while (c.moveToNext()) {
          count++
          val email = c.cleanString(0)
          if (selfStatus == null && accountName != null && email != null && email.equals(accountName, ignoreCase = true)) {
            selfStatus = mapSelfStatus(if (c.isNull(1)) CalendarContract.Attendees.ATTENDEE_STATUS_NONE else c.getInt(1))
          }
        }
        count to selfStatus
      } ?: (0 to null)
    }.getOrDefault(0 to null)

  private fun mapSelfStatus(status: Int): SelfStatus = when (status) {
    CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED -> SelfStatus.ACCEPTED
    CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED -> SelfStatus.DECLINED
    CalendarContract.Attendees.ATTENDEE_STATUS_TENTATIVE -> SelfStatus.TENTATIVE
    CalendarContract.Attendees.ATTENDEE_STATUS_INVITED -> SelfStatus.NO_REPLY
    else -> SelfStatus.NONE
  }

  private fun Cursor.cleanString(index: Int): String? =
    if (isNull(index)) null else getString(index)?.trim()?.takeIf { it.isNotEmpty() }

  private data class EventRow(
    val description: String?,
    val calendarName: String?,
    val accountName: String?,
    val organizer: String?,
    val isRecurring: Boolean,
    val location: String?,
    val eventSelfStatus: Int,
  )

  private fun mapCursor(cursor: Cursor): List<CalendarRowInput> = cursor.use { c ->
    buildList {
      while (c.moveToNext()) {
        add(
          CalendarRowInput(
            eventId = c.getLong(0),
            beginUtcMs = c.getLong(1),
            endUtcMs = c.getLong(2),
            title = c.getString(3),
            allDay = c.getInt(4) != 0,
            canceled = c.getInt(5) == CalendarContract.Events.STATUS_CANCELED,
            declined = c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
            location = c.getString(7),
            colorArgb = if (c.isNull(8)) null else c.getInt(8),
            holidayCalendar = isHolidayCalendar(c.getString(9), c.getString(10)),
          ),
        )
      }
    }
  }
}
