package com.bbpillow.haku.thinking.appointment

import com.bbpillow.haku.memory.MemoryFormat

data class AppointmentDraft(val title: String, val startUtcMs: Long, val endUtcMs: Long, val allDay: Boolean = false)

object AppointmentParser {
  private const val HOUR_MS = 3_600_000L
  private const val DAY_MS = 86_400_000L
  /** A day-month date at most this many days behind today is a past reference ("ประชุมเมื่อ 30 พ.ย."), not next year's. */
  private const val RECENT_PAST_DAYS = 60

  private val CUES = listOf("มีนัด", "นัด", "ประชุม", "เจอ", "ไปหา", "คอล", "สัมภาษณ์", "ส่งแบบฟอร์ม", "สัมมนา", "อบรม") // no bare "งาน": "ทำงานทั้งวัน" is not an appointment
  private val PAST = listOf("เมื่อวาน", "เมื่อเช้า", "เมื่อกี้", "เมื่อคืน", "ที่แล้ว")
  private val QUESTIONS = listOf("ไหม", "มั้ย", "อะไร", "เมื่อไหร่", "เมื่อไร", "กี่โมง", "ที่ไหน", "บ้าง", "หรือเปล่า", "?")
  private val TIME_QUESTIONS = listOf("กี่โมง", "เมื่อไหร่", "เมื่อไร")

  private const val WEEKDAY_PAT = "พฤหัสบดี|พฤหัส|อาทิตย์|จันทร์|อังคาร|พุธ|ศุกร์|เสาร์"
  private const val DATE_PREFIX_PAT = """(?:(?:ใน)?วัน(?:$WEEKDAY_PAT)(?:\s*ที่)?|(?:$WEEKDAY_PAT)\s*ที่|ในวันที่|ในวัน|วันที่|วัน)"""

  private val DIGITAL_RANGE = Regex("""(?:(?:เวลา|ตอน|ช่วง)\s*)?(?<!\d)([01]?\d|2[0-3])[:.]([0-5]\d)(?:\s*น(?:\.|(?=\s|$)))?\s*(?:[-–—]|ถึง)\s*([01]?\d|2[0-3])[:.]([0-5]\d)(?:\s*น(?:\.|(?=\s|$)))?""")
  private val DIGITAL_SINGLE = Regex("""(?:(?:เวลา|ตอน|ช่วง)\s*)?(?<!\d)(?:([01]?\d|2[0-3])[:.]([0-5]\d)(?:\s*น(?:\.|(?=\s|$)))?|([01]?\d|2[0-3])\s*น\.)""")
  private val THAI_MONTH_DATE = Regex("""(?:$DATE_PREFIX_PAT\s*)?(?<!\d)(\d{1,2})(?:\s*(?:[-–—]|ถึง)\s*(\d{1,2}))?\s*(ม\.ค\.|ก\.พ\.|มี\.ค\.|เม\.ย\.|พ\.ค\.|มิ\.ย\.|ก\.ค\.|ส\.ค\.|ก\.ย\.|ต\.ค\.|พ\.ย\.|ธ\.ค\.|มกราคม|กุมภาพันธ์|มีนาคม|เมษายน|พฤษภาคม|มิถุนายน|กรกฎาคม|สิงหาคม|กันยายน|ตุลาคม|พฤศจิกายน|ธันวาคม)(?:\s*(?:(พ\.ศ\.|ค\.ศ\.)\s*)?(\d{4}|\d{2})(?!\d|[:.]\d|\s*(?:น\.|โมง|ทุ่ม|นาที)))?(?:\s*นี้)?""")
  private val SLASH_DATE = Regex("""(?:$DATE_PREFIX_PAT\s*)?(?<!\d)(\d{1,2})(?:\s*[-–—]\s*(\d{1,2}))?/(\d{1,2})(?:/(\d{4}))?""")

  private val THAI_NUMS = mapOf(
    "หนึ่ง" to 1, "นึง" to 1, "สอง" to 2, "สาม" to 3, "สี่" to 4, "ห้า" to 5,
    "หก" to 6, "เจ็ด" to 7, "แปด" to 8, "เก้า" to 9, "สิบ" to 10, "สิบเอ็ด" to 11, "สิบสอง" to 12,
  )

  private val WEEKDAYS = mapOf(
    "อาทิตย์" to 0, "จันทร์" to 1, "อังคาร" to 2, "พุธ" to 3,
    "พฤหัสบดี" to 4, "พฤหัส" to 4, "ศุกร์" to 5, "เสาร์" to 6,
  )

  private val MONTHS = mapOf(
    "มกราคม" to 1, "ม.ค." to 1, "กุมภาพันธ์" to 2, "ก.พ." to 2,
    "มีนาคม" to 3, "มี.ค." to 3, "เมษายน" to 4, "เม.ย." to 4,
    "พฤษภาคม" to 5, "พ.ค." to 5, "มิถุนายน" to 6, "มิ.ย." to 6,
    "กรกฎาคม" to 7, "ก.ค." to 7, "สิงหาคม" to 8, "ส.ค." to 8,
    "กันยายน" to 9, "ก.ย." to 9, "ตุลาคม" to 10, "ต.ค." to 10,
    "พฤศจิกายน" to 11, "พ.ย." to 11, "ธันวาคม" to 12, "ธ.ค." to 12,
  )

  private data class DateMatch(val startEpochDay: Long, val endEpochDay: Long, val range: IntRange?)
  private data class TimeMatch(
    val hour: Int,
    val minute: Int,
    val range: IntRange,
    val endHour: Int? = null,
    val endMinute: Int? = null,
  )

  fun parse(text: String, nowUtcMs: Long, tzOffsetMinutes: Int): AppointmentDraft? {
    val norm = thaiDigits(text)
    if (norm.trim().startsWith("ถ้า") || "ทุกครั้งที่" in norm || "ให้เตือน" in norm) return null
    if (TIME_QUESTIONS.any { it in norm }) return null
    if (CUES.none { it in norm }) return null

    val offsetMs = tzOffsetMinutes * 60_000L
    val nowLocalMs = nowUtcMs + offsetMs
    val nowLocalDay = nowLocalMs.floorDiv(DAY_MS)
    val todayWd = (nowLocalDay + 4).mod(7).toInt() // 0=Sun..6=Sat

    val iso = MemoryFormat.formatUtc(nowLocalMs)
    val curYear = iso.substring(0, 4).toInt()
    val curMonth = iso.substring(5, 7).toInt()
    val curDay = iso.substring(8, 10).toInt()
    val curHour = iso.substring(11, 13).toInt()
    val curMinute = iso.substring(14, 16).toInt()

    val timeHit = findTime(norm)
    val isTimeAhead = if (timeHit != null) (timeHit.hour * 60 + timeHit.minute) > (curHour * 60 + curMinute) else true
    val explicitDate = findExplicitDate(norm, curYear, curMonth, curDay, isTimeAhead)
    if (explicitDate == null) {
      if (QUESTIONS.any { it in norm }) return null
      if (PAST.any { it in norm }) return null // "เมื่อวานไปประชุมมา 10 โมง" is a diary line, not a plan
    }

    if (timeHit == null) {
      val allDayRange = Regex("""(?:ทั้งวัน|ตลอดวัน)""").find(norm)?.range
      val date = if (allDayRange != null) {
        (explicitDate ?: findDate(norm, nowLocalDay, todayWd, curYear, curMonth, curDay, isTimeAhead = true))
          .takeIf { it.range != null }
      } else {
        explicitDate ?: parseBareDayDate(norm, curYear, curMonth, curDay, isTimeAhead = true)
      } ?: return null
      if (date.endEpochDay < nowLocalDay) return null // a past date is a reference, not a plan
      val startUtcMs = date.startEpochDay * DAY_MS - offsetMs
      val endUtcMs = (date.endEpochDay + 1L) * DAY_MS - offsetMs
      val title = cleanTitle(text, allDayRange, date.range)
      return AppointmentDraft(title, startUtcMs, endUtcMs, allDay = true)
    }

    val date = explicitDate ?: findDate(norm, nowLocalDay, todayWd, curYear, curMonth, curDay, isTimeAhead)
    if (date.endEpochDay < nowLocalDay) return null // a past date is a reference, not a plan

    val startLocalMs = date.startEpochDay * DAY_MS + timeHit.hour * HOUR_MS + timeHit.minute * 60_000L
    val endLocalMs = if (timeHit.endHour != null && timeHit.endMinute != null) {
      date.endEpochDay * DAY_MS + timeHit.endHour * HOUR_MS + timeHit.endMinute * 60_000L
    } else {
      date.endEpochDay * DAY_MS + timeHit.hour * HOUR_MS + timeHit.minute * 60_000L + HOUR_MS // ponytail: brief specifies end = start + 1 hour
    }
    val startUtcMs = startLocalMs - offsetMs
    val endUtcMs = endLocalMs - offsetMs

    val title = cleanTitle(text, timeHit.range, date.range)
    return AppointmentDraft(title, startUtcMs, endUtcMs)
  }

  // ponytail: 1:1 char replacement keeps string length and indices identical to original text
  private fun thaiDigits(s: String): String =
    s.map { if (it in '๐'..'๙') '0' + (it - '๐') else it }.joinToString("")

  private fun parseMinute(raw: String?, min1: String?, min2: String?): Int {
    if (raw == "ครึ่ง") return 30
    val digits = min1?.takeIf { it.isNotEmpty() } ?: min2?.takeIf { it.isNotEmpty() }
    return digits?.toIntOrNull() ?: 0
  }

  private fun findTime(text: String): TimeMatch? =
    (parseNoon(text) ?: parseBai(text) ?: parseEvening(text) ?: parseThum(text) ?:
      parseDtee(text) ?: parseMong(text))?.let { (hm, r) -> TimeMatch(hm.first, hm.second, r) }
      ?: parseDigital(text)

  private fun parseNoon(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน|ช่วง)?\s*(เที่ยงคืน|เที่ยง(?:วัน)?)(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d|\s*/|\s*(?:[ก-ฮ]{1,2}\.|มกรา|กุมภา|มีนา|เมษา|พฤษภา|มิถุนา|กรกฎา|สิงหา|กันยา|ตุลา|พฤศจิกา|ธันวา))))?""").find(text) ?: return null
    val hour = if (m.groupValues[1] == "เที่ยงคืน") 0 else 12
    return (hour to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseBai(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน|ช่วง)?\s*บ่าย\s*(?:([1-4]|หนึ่ง|สอง|สาม|สี่)\s*)?(?:โมง)?(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d|\s*/|\s*(?:[ก-ฮ]{1,2}\.|มกรา|กุมภา|มีนา|เมษา|พฤษภา|มิถุนา|กรกฎา|สิงหา|กันยา|ตุลา|พฤศจิกา|ธันวา))))?""").find(text) ?: return null
    val numStr = m.groupValues[1].takeIf { it.isNotEmpty() }
    val hasMong = "โมง" in m.value
    val minStr = m.groupValues[2].takeIf { it.isNotEmpty() }
    if (numStr == null && !hasMong && minStr == null) return null
    val n = numStr?.let { THAI_NUMS[it] ?: it.toIntOrNull() } ?: 1
    return (12 + n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseEvening(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน|ช่วง)?\s*([3-6]|สาม|สี่|ห้า|หก)\s*โมงเย็น(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d|\s*/|\s*(?:[ก-ฮ]{1,2}\.|มกรา|กุมภา|มีนา|เมษา|พฤษภา|มิถุนา|กรกฎา|สิงหา|กันยา|ตุลา|พฤศจิกา|ธันวา))))?""").find(text) ?: return null
    val n = THAI_NUMS[m.groupValues[1]] ?: m.groupValues[1].toInt()
    return (12 + n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseThum(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน|ช่วง)?\s*([1-5]|หนึ่ง|นึง|สอง|สาม|สี่|ห้า)?\s*ทุ่ม(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d|\s*/|\s*(?:[ก-ฮ]{1,2}\.|มกรา|กุมภา|มีนา|เมษา|พฤษภา|มิถุนา|กรกฎา|สิงหา|กันยา|ตุลา|พฤศจิกา|ธันวา))))?""").find(text) ?: return null
    val n = m.groupValues[1].takeIf { it.isNotEmpty() }?.let { THAI_NUMS[it] ?: it.toIntOrNull() } ?: 1
    return (18 + n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseDtee(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน|ช่วง)?\s*ตี\s*([1-5]|หนึ่ง|สอง|สาม|สี่|ห้า)(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d|\s*/|\s*(?:[ก-ฮ]{1,2}\.|มกรา|กุมภา|มีนา|เมษา|พฤษภา|มิถุนา|กรกฎา|สิงหา|กันยา|ตุลา|พฤศจิกา|ธันวา))))?""").find(text) ?: return null
    val n = THAI_NUMS[m.groupValues[1]] ?: m.groupValues[1].toInt()
    return (n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseMong(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน|ช่วง)?\s*(\d{1,2}|สิบเอ็ด|สิบสอง|สิบ|เก้า|แปด|เจ็ด|หก)\s*โมง(?:\s*เช้า)?(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d|\s*/|\s*(?:[ก-ฮ]{1,2}\.|มกรา|กุมภา|มีนา|เมษา|พฤษภา|มิถุนา|กรกฎา|สิงหา|กันยา|ตุลา|พฤศจิกา|ธันวา))))?""").find(text) ?: return null
    val n = THAI_NUMS[m.groupValues[1]] ?: m.groupValues[1].toInt()
    if (n !in 6..12) return null
    return (n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseDigital(text: String): TimeMatch? {
    DIGITAL_RANGE.find(text)?.let { m ->
      val sh = m.groupValues[1].toInt()
      val sm = m.groupValues[2].toInt()
      val eh = m.groupValues[3].toInt()
      val em = m.groupValues[4].toInt()
      val endAfter = (eh * 60 + em) > (sh * 60 + sm)
      return TimeMatch(sh, sm, m.range, if (endAfter) eh else null, if (endAfter) em else null)
    }
    val m = DIGITAL_SINGLE.find(text) ?: return null
    val hour = (m.groupValues[1].takeIf { it.isNotEmpty() } ?: m.groupValues[3]).toInt()
    val minute = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0
    return TimeMatch(hour, minute, m.range)
  }

  private fun findExplicitDate(
    text: String, curYear: Int, curMonth: Int, curDay: Int, isTimeAhead: Boolean,
  ): DateMatch? =
    parseThaiMonthDate(text, curYear, curMonth, curDay, isTimeAhead)
      ?: parseSlashDate(text, curYear, curMonth, curDay, isTimeAhead)

  private fun findDate(
    text: String, nowLocalDay: Long, todayWd: Int, curYear: Int, curMonth: Int, curDay: Int, isTimeAhead: Boolean,
  ): DateMatch {
    findExplicitDate(text, curYear, curMonth, curDay, isTimeAhead)?.let { return it }
    parseRelativeDate(text, nowLocalDay)?.let { return DateMatch(it.first, it.first, it.second) }
    parseWeekdayDate(text, nowLocalDay, todayWd, isTimeAhead)?.let { return DateMatch(it.first, it.first, it.second) }
    parseBareDayDate(text, curYear, curMonth, curDay, isTimeAhead)?.let { return it }
    val targetDay = if (isTimeAhead) nowLocalDay else nowLocalDay + 1L
    return DateMatch(targetDay, targetDay, null)
  }

  private fun parseRelativeDate(text: String, nowLocalDay: Long): Pair<Long, IntRange>? {
    val m = Regex("""(?:ในวัน|ใน|วัน)?(มะรืนนี้|มะรืน|พรุ่งนี้|วันนี้)""").find(text) ?: return null
    val offset = when (m.groupValues[1]) {
      "มะรืนนี้", "มะรืน" -> 2L
      "พรุ่งนี้" -> 1L
      else -> 0L
    }
    return (nowLocalDay + offset) to m.range
  }

  private fun parseWeekdayDate(
    text: String, nowLocalDay: Long, todayWd: Int, isTimeAhead: Boolean,
  ): Pair<Long, IntRange>? {
    val m = Regex("""(?:ในวัน|ใน|วัน)?(พฤหัสบดี|พฤหัส|อาทิตย์|จันทร์|อังคาร|พุธ|ศุกร์|เสาร์)(นี้|หน้า)?""").find(text) ?: return null
    val targetWd = WEEKDAYS[m.groupValues[1]] ?: return null
    val isNextWeek = m.groupValues[2] == "หน้า"
    val diff = if (isNextWeek) {
      // "Xหน้า" = X in next calendar week, Mon–Sun (owner, 18 Dec 2026): said Fri → จันทร์หน้า is 3 days on, not 10.
      // Nobody says "Xหน้า" for tomorrow (Sun → จันทร์หน้า), so that one moves a week on.
      fun mondayIndex(wd: Int) = (wd + 6) % 7
      val d = (7 - mondayIndex(todayWd) + mondayIndex(targetWd)).toLong()
      if (d <= 1L) d + 7L else d
    } else if (targetWd == todayWd) {
      if (isTimeAhead) 0L else 7L
    } else {
      (targetWd - todayWd).mod(7).toLong()
    }
    return (nowLocalDay + diff) to m.range
  }

  private fun resolveTwoDigitYear(yy: Int, era: String, curYear: Int): Int? {
    val window = (curYear - 1)..(curYear + 2)
    val be = 2500 + yy - 543
    val ce = 2000 + yy
    return when (era) {
      "พ.ศ." -> be.takeIf { it in window }
      "ค.ศ." -> ce.takeIf { it in window }
      else -> be.takeIf { it in window } ?: ce.takeIf { it in window }
    }
  }

  private fun parseThaiMonthDate(
    text: String, curYear: Int, curMonth: Int, curDay: Int, isTimeAhead: Boolean,
  ): DateMatch? {
    val m = THAI_MONTH_DATE.find(text) ?: return null
    val d1 = m.groupValues[1].toInt()
    val d2 = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: d1
    if (d1 !in 1..31 || d2 !in d1..31) return null
    val mo = MONTHS[m.groupValues[3]] ?: return null
    val era = m.groupValues[4]
    val yrStr = m.groupValues[5]
    fun inferredYear(): Int {
      val passed = mo < curMonth || (mo == curMonth && (d1 < curDay || (d1 == curDay && !isTimeAhead)))
      return rollYear(passed, curYear, curMonth, curDay, mo, d1)
    }
    var range = m.range
    val yr = when (yrStr.length) {
      4 -> {
        val y = yrStr.toInt()
        if (y > 2400) y - 543 else y
      }
      2 -> {
        val resolved = resolveTwoDigitYear(yrStr.toInt(), era, curYear)
        if (resolved != null) {
          resolved
        } else {
          // ponytail: out-of-window 2-digit number is not a year; keep it in the title
          range = m.range.first..m.groups[3]!!.range.last
          inferredYear()
        }
      }
      else -> inferredYear()
    }
    return DateMatch(dateToEpochDay(yr, mo, d1), dateToEpochDay(yr, mo, d2), range)
  }

  private fun parseSlashDate(
    text: String, curYear: Int, curMonth: Int, curDay: Int, isTimeAhead: Boolean,
  ): DateMatch? {
    val m = SLASH_DATE.find(text) ?: return null
    val d1 = m.groupValues[1].toInt()
    val d2 = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: d1
    val mo = m.groupValues[3].toInt()
    if (mo !in 1..12 || d1 !in 1..31 || d2 !in d1..31) return null
    val yrStr = m.groupValues[4]
    val yr = if (yrStr.isNotEmpty()) {
      val y = yrStr.toInt()
      if (y > 2400) y - 543 else y
    } else {
      val passed = mo < curMonth || (mo == curMonth && (d1 < curDay || (d1 == curDay && !isTimeAhead)))
      rollYear(passed, curYear, curMonth, curDay, mo, d1)
    }
    return DateMatch(dateToEpochDay(yr, mo, d1), dateToEpochDay(yr, mo, d2), m.range)
  }

  private fun parseBareDayDate(
    text: String, curYear: Int, curMonth: Int, curDay: Int, isTimeAhead: Boolean,
  ): DateMatch? {
    val m = Regex("""(?:ในวันที่|วันที่)\s*(\d{1,2})(?:\s*(?:[-–—]|ถึง)\s*(\d{1,2}))?\b(?:\s*นี้)?""").find(text) ?: return null
    val d1 = m.groupValues[1].toInt()
    val d2 = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: d1
    if (d1 !in 1..31 || d2 !in d1..31) return null
    val passed = d1 < curDay || (d1 == curDay && !isTimeAhead)
    val (yr, mo) = if (passed) {
      if (curMonth == 12) (curYear + 1) to 1 else curYear to (curMonth + 1)
    } else {
      curYear to curMonth
    }
    return DateMatch(dateToEpochDay(yr, mo, d1), dateToEpochDay(yr, mo, d2), m.range)
  }

  private fun rollYear(passed: Boolean, curYear: Int, curMonth: Int, curDay: Int, mo: Int, d: Int): Int {
    if (!passed) return curYear
    val ago = dateToEpochDay(curYear, curMonth, curDay) - dateToEpochDay(curYear, mo, d)
    return if (ago <= RECENT_PAST_DAYS) curYear else curYear + 1
  }

  private fun dateToEpochDay(y: Int, m: Int, d: Int): Long {
    val iso = "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}T00:00:00.000Z"
    return MemoryFormat.parseUtc(iso)!!.floorDiv(DAY_MS)
  }

  private fun cleanTitle(text: String, timeRange: IntRange?, dateRange: IntRange?): String {
    val chars = text.toCharArray()
    if (timeRange != null) {
      for (i in timeRange) chars[i] = ' '
    }
    if (dateRange != null) {
      for (i in dateRange) chars[i] = ' '
    }
    var s = chars.concatToString()
    // ponytail: remove leading appointment cues, particles, punctuation; fallback to "นัด" if blank
    s = s.replaceFirst(Regex("""^\s*(?:มีนัด|นัด)\s*"""), "")
    s = s.replaceFirst(Regex("""^\s*(?:เดี๋ยว\s*(?:ต้อง|จะ)?|ต้อง|จะ)\s*(?:ไป|เข้า)?\s*"""), "") // "เดี๋ยวต้องเข้าประชุม" → "ประชุม"
    s = s.replace(Regex("""(?<=^|[\s,;!?])(?:ครับผม|นะครับ|นะคะ|ครับ|ค่ะ|คะ|นะ|จ้า|คับ)(?=[\s,;!?]|$)"""), " ")
    s = s.replace(Regex("""(?:ครับผม|นะครับ|นะคะ|ครับ|ค่ะ|คะ|นะ|จ้า|คับ)+$"""), "")
    s = s.replace(Regex("""[.,\-—–_!?:;\"'()\[\]{}]+"""), " ")
    s = s.replace(Regex("""\s+"""), " ").trim()
    s = s.replace(Regex("""\s+ขอบคุณ(?:มาก)?$"""), "")
    return if (s.isBlank()) "นัด" else s
  }
}
