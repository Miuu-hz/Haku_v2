package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.memory.MemoryFormat

enum class SelfStatus { ACCEPTED, DECLINED, TENTATIVE, NO_REPLY, NONE }

fun SelfStatus.thaiLabel(): String? = when (this) {
  SelfStatus.ACCEPTED -> "ตอบรับแล้ว"
  SelfStatus.DECLINED -> "ปฏิเสธ"
  SelfStatus.TENTATIVE -> "อาจไป"
  SelfStatus.NO_REPLY -> "ยังไม่ตอบ"
  SelfStatus.NONE -> null
}

data class CalendarEventDetail(
  val description: String? = null,
  val calendarName: String? = null,
  val accountName: String? = null,
  val organizer: String? = null,
  val attendeeCount: Int = 0,
  val selfStatus: SelfStatus = SelfStatus.NONE,
  val isRecurring: Boolean = false,
  val location: String? = null,
  val meetingUrl: String? = null,
)

private const val HTTPS_PREFIX = "https://"
private const val MIN_MS = 60_000L
private const val DAY_MS = 86_400_000L
private const val MAX_TIMED_RANGE_MS = 7L * DAY_MS
private const val ALL_DAY_TEXT = "ทั้งวัน"
private val HTTPS_URL_REGEX = Regex("""https://[^\s<>"'\[\]{}]+""", RegexOption.IGNORE_CASE)
private val TRAILING_PUNCTUATION = setOf(')', '.', ',', '>', ';', ':', '\'', '"', '!', '?')
private val HEX_DIGITS = "0123456789ABCDEF".toCharArray()

fun findMeetingUrl(vararg texts: String?): String? {
  for (text in texts) {
    if (text.isNullOrBlank()) continue
    for (match in HTTPS_URL_REGEX.findAll(text)) {
      val cleaned = match.value.trimEnd { it in TRAILING_PUNCTUATION }
      if (isAllowedMeetingUrl(cleaned)) return cleaned
    }
  }
  return null
}

private fun isAllowedMeetingUrl(url: String): Boolean {
  if (url.length <= HTTPS_PREFIX.length) return false
  val rest = url.substring(HTTPS_PREFIX.length)
  val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
  val authority = if (authorityEnd >= 0) rest.substring(0, authorityEnd) else rest
  if (authority.isEmpty() || '@' in authority) return false
  val host = authority.substringBefore(':').lowercase()
  return host == "meet.google.com" ||
    host == "zoom.us" ||
    (host.endsWith(".zoom.us") && host.length > ".zoom.us".length && !host.startsWith('.')) ||
    host == "teams.microsoft.com" ||
    host == "teams.live.com"
}

fun durationText(startUtcMs: Long, endUtcMs: Long): String {
  val diffMs = endUtcMs - startUtcMs
  if (diffMs <= 0L) return ""
  val totalMinutes = diffMs / MIN_MS
  if (totalMinutes <= 0L) return ""
  val hours = totalMinutes / 60L
  val minutes = totalMinutes % 60L
  return when {
    hours > 0L && minutes > 0L -> "$hours ชม. $minutes นาที"
    hours > 0L -> "$hours ชม."
    else -> "$minutes นาที"
  }
}

fun timeRangeText(
  beginUtcMs: Long?,
  endUtcMs: Long?,
  allDay: Boolean,
  fallbackTimeText: String?,
  tzOffsetMinutes: Int,
): String {
  if (allDay) return ALL_DAY_TEXT
  if (beginUtcMs != null) {
    val start = localHhMm(beginUtcMs, tzOffsetMinutes)
    if (endUtcMs != null && endUtcMs > beginUtcMs && endUtcMs - beginUtcMs <= MAX_TIMED_RANGE_MS) {
      val end = localHhMm(endUtcMs, tzOffsetMinutes)
      val dur = durationText(beginUtcMs, endUtcMs)
      return if (dur.isNotEmpty()) "$start\u2013$end · $dur" else "$start\u2013$end"
    }
    return start
  }
  return fallbackTimeText?.takeIf { it.isNotBlank() } ?: ALL_DAY_TEXT
}

fun timeRangeText(item: PlanCalendarItem, tzOffsetMinutes: Int): String = timeRangeText(
  beginUtcMs = item.beginUtcMs,
  endUtcMs = item.endUtcMs,
  allDay = item.allDay,
  fallbackTimeText = item.timeText,
  tzOffsetMinutes = tzOffsetMinutes,
)

private fun localHhMm(utcMs: Long, tzOffsetMinutes: Int): String =
  MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)

fun encodeUriQueryComponent(value: String): String {
  val bytes = value.encodeToByteArray()
  return buildString(bytes.size) {
    for (b in bytes) {
      val code = b.toInt() and 0xFF
      if (isUnreservedUriByte(code)) {
        append(code.toChar())
      } else {
        append('%')
        append(HEX_DIGITS[code ushr 4])
        append(HEX_DIGITS[code and 0x0F])
      }
    }
  }
}

private fun isUnreservedUriByte(code: Int): Boolean =
  code in 'A'.code..'Z'.code ||
    code in 'a'.code..'z'.code ||
    code in '0'.code..'9'.code ||
    code == '-'.code ||
    code == '_'.code ||
    code == '.'.code ||
    code == '~'.code
