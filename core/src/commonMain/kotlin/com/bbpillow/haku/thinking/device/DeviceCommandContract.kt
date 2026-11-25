package com.bbpillow.haku.thinking.device

/**
 * P4.4 stable action ids for rule-based device commands.
 * Shared between [DeviceCommandParser], [com.bbpillow.haku.surface.chat.DeviceCommandHandler], and platform handlers.
 */
object DeviceActionIds {
  const val TORCH = "device.torch"
  const val ALARM = "device.alarm"
  const val TIMER = "device.timer"
  const val VOLUME = "device.volume"
  const val SILENT = "device.silent"
  const val OPEN_APP = "device.open_app"
  const val DIAL = "device.dial"
  const val SMS = "device.sms"
  const val OPEN_LINK = "device.open_link"
  const val OPEN_SETTINGS = "device.open_settings"
  const val CHECK_IN = "device.check_in"
}

/** Parsed rule-based device command (no LLM). */
sealed interface DeviceCommand {
  data class Torch(val on: Boolean) : DeviceCommand
  data class Alarm(val hour: Int, val minute: Int, val label: String? = null) : DeviceCommand
  data class Timer(val seconds: Int, val label: String? = null) : DeviceCommand
  data class Volume(val directionOrPercent: String) : DeviceCommand
  data class Silent(val enabled: Boolean) : DeviceCommand
  data class OpenApp(val appQuery: String) : DeviceCommand
  data class Dial(val number: String) : DeviceCommand
  data class Sms(val number: String, val body: String) : DeviceCommand
  data class OpenLink(val url: String) : DeviceCommand
  data class OpenSettings(val page: String) : DeviceCommand
  data class CheckIn(val placeName: String? = null) : DeviceCommand
}

/**
 * P4.4 strict Thai rule-based parser for 11 device commands.
 * Requires an imperative verb/cue at the start and rejects past, narrative, or question sentences
 * so ordinary Thai chat never triggers device actions.
 */
object DeviceCommandParser {
  private val POLITE_PREFIX = Regex("""^(?:(?:ฮาคุ|haku)\s+)?(?:ช่วย|กรุณา|รบกวน)\s*""", RegexOption.IGNORE_CASE)
  private val POLITE_SUFFIX = Regex("""(?:\s*(?:แล้วกัน|ให้หน่อย|ให้ที|หน่อย|ด้วย|(?<!นา)ที|นะ|ครับ|ค่ะ|ค่า))+\s*$""") // Thai has no spaces; "นาที" keeps its ที

  private val QUESTION_END = Regex("""(?:\?|？|ไหม|มั้ย|หรือเปล่า|หรือยัง|รึยัง|รึเปล่า|กี่โมง|เมื่อไร|เมื่อไหร่|ทำไม|ยังไง|อย่างไร|ตรงไหน|ที่ไหน|อันไหน|อะไร|เท่าไหร่|เท่าไร|ได้ไหม|ได้มั้ย|เป็นไง|หรือไง)\s*$""")
  private val QUESTION_ANYWHERE = Regex("""(?:ไหม|มั้ย|กี่โมง|เมื่อไหร่|เมื่อไร|หรือยัง|รึยัง|หรือเปล่า|รึเปล่า|\?|？)""")
  private val PAST_OR_NARRATIVE = Regex("""(?:เมื่อวาน|เมื่อเช้า|เมื่อกี้|เมื่อคืน|ที่แล้ว|ที่ผ่านมา|ไปแล้ว|มาแล้ว|ไว้แล้ว|อยู่แล้ว|เรียบร้อยแล้ว|ลืมเปิด|ลืมปิด|ลืมตั้ง|ลืมส่ง|ลืมโทร|ไม่ได้เปิด|ไม่ได้ปิด|ไม่ได้ตั้ง|ไม่ได้โทร|ไม่ได้ส่ง|เคยเปิด|เคยปิด|เคยโทร|เคยตั้ง|เคยส่ง|ชอบเปิด|ถ้า|หาก|ตอนที่)""")
  private val NARRATIVE_SUBJECT_PREFIX = Regex("""^(?:ฉัน|ผม|หนู|เรา|เขา|เค้า|เธอ|คุณ|แม่|พ่อ|พี่|น้อง|เพื่อน|แฟน|หมอ|ครู|คนอื่น)\s*""")

  private val THAI_NUMS = mapOf(
    "หนึ่ง" to 1, "นึง" to 1, "สอง" to 2, "สาม" to 3, "สี่" to 4, "ห้า" to 5,
    "หก" to 6, "เจ็ด" to 7, "แปด" to 8, "เก้า" to 9, "สิบ" to 10,
    "สิบเอ็ด" to 11, "สิบสอง" to 12, "สิบห้า" to 15, "ยี่สิบ" to 20, "สามสิบ" to 30,
  )

  private val TORCH_REGEX = Regex("""^(เปิด|ปิด)\s*(?:ไฟฉาย|แฟลช|torch|flashlight)\s*$""", RegexOption.IGNORE_CASE)
  private val SILENT_ENABLE_REGEX = Regex("""^(?:(?:เปิด|เข้า|ตั้ง)\s*(?:โหมด)?\s*(?:เงียบ|ปิดเสียง|สั่น|ห้ามรบกวน|silent|vibrate)|ปิดเสียง|เปิดสั่น)\s*$""", RegexOption.IGNORE_CASE)
  private val SILENT_DISABLE_REGEX = Regex("""^(?:(?:ปิด)\s*(?:โหมด)?\s*(?:เงียบ|สั่น|ห้ามรบกวน|silent|vibrate)|เปิดเสียง)\s*$""", RegexOption.IGNORE_CASE)

  private val VOLUME_UP_REGEX = Regex("""^(?:(?:เพิ่ม|เร่ง|ขึ้น)\s*(?:เสียง|ระดับเสียง|volume)(?:\s*(?:ขึ้น|อีก))?|(?:เสียงดังขึ้น|เปิดเสียงดังขึ้น))\s*$""", RegexOption.IGNORE_CASE)
  private val VOLUME_DOWN_REGEX = Regex("""^(?:(?:ลด|เบา|หรี่)\s*(?:เสียง|ระดับเสียง|volume)(?:\s*(?:ลง|อีก))?)\s*$""", RegexOption.IGNORE_CASE)
  private val VOLUME_MAX_REGEX = Regex("""^(?:เปิด|ปรับ|ตั้ง)\s*(?:เสียง|ระดับเสียง|volume)\s*(?:สุด|เต็ม|สูงสุด)\s*$""", RegexOption.IGNORE_CASE)
  private val VOLUME_MUTE_REGEX = Regex("""^(?:ปิดเสียง|mute)\s*(?:สื่อ|มีเดีย|volume)?\s*$""", RegexOption.IGNORE_CASE)
  private val VOLUME_PCT_REGEX = Regex("""^(?:ปรับ|ตั้ง|เปลี่ยน|เปิด)?\s*(?:เสียง|ระดับเสียง|volume)\s*(?:เป็น|ที่|ไว้ที่)?\s*(\d{1,3})\s*%?\s*$""", RegexOption.IGNORE_CASE)

  private val ALARM_PREFIX = Regex("""^(?:ตั้งปลุก|ปลุก|ตั้งนาฬิกาปลุก)\s*(.+)$""")
  private val TIMER_PREFIX = Regex("""^(?:จับเวลา|ตั้งเวลา|นับถอยหลัง)\s*(.+)$""")
  private val SETTINGS_PREFIX = Regex("""^(?:เปิด|เข้า|ไปที่)\s*(?:หน้า)?\s*(?:การตั้งค่า|ตั้งค่า|settings?)(?:\s+(.+))?$""", RegexOption.IGNORE_CASE)
  private val LINK_PREFIX = Regex("""^(?:เปิดลิงก์|เปิดลิ้งค์|เปิดลิ้ง|เปิดเว็บ|เปิดเว็บไซต์|เข้าเว็บ|เข้าลิงก์|เปิด\s*url|เปิด)\s+((?:https?|javascript|file|content|intent|data|tel|smsto):\S+)$""", RegexOption.IGNORE_CASE)
  private val DIAL_PREFIX = Regex("""^(?:โทรหา|โทรไปที่|โทรไปหา|โทรออก|โทร|ต่อสาย|กดโทร)\s*(.+)$""")
  private val SMS_PREFIX = Regex("""^(?:ส่งข้อความหา|ส่งข้อความไปที่|ส่งข้อความถึง|ส่งข้อความ|ส่ง\s*sms\s*(?:หา|ไปที่|ถึง)?|ส่งเอสเอ็มเอส(?:หา|ไปที่|ถึง)?)\s*(.+)$""", RegexOption.IGNORE_CASE)
  private val CHECK_IN_PREFIX = Regex("""^(?:เช็คอิน|เช็กอิน|check\s*in)(?:\s*(?:ที่|ณ)?\s*(.+))?$""", RegexOption.IGNORE_CASE)
  private val OPEN_APP_EXPLICIT = Regex("""^(?:เปิดแอป|เปิดแอพ|เข้าแอป|เข้าแอพ|เปิดโปรแกรม)\s*(.+)$""")
  private val OPEN_APP_BARE = Regex("""^เปิด\s+(.+)$""")

  private val NON_APP_OBJECTS = setOf(
    "ประตู", "หน้าต่าง", "แอร์", "พัดลม", "ทีวี", "ไฟ", "น้ำ", "ตู้", "ตู้เย็น",
    "กระเป๋า", "กล่อง", "หนังสือ", "สมุด", "ร้าน", "บริษัท", "บัญชี", "เผย", "ตัว", "ใจ",
    "เพลง", "คลิป", "หนัง", "ข่าว", "ห้อง", "บ้าน", "รถ", "ม่าน", "เครื่อง",
  )

  fun parse(text: String): DeviceCommand? {
    val rawTrimmed = text.trim().replace(Regex("""\s+"""), " ")
    if (rawTrimmed.isEmpty()) return null

    val norm = thaiDigits(rawTrimmed)
    if (NARRATIVE_SUBJECT_PREFIX.containsMatchIn(norm)) return null

    // SMS body after "ว่า" may contain natural phrasing; check prefix before "ว่า" for SMS first.
    parseSms(rawTrimmed, norm)?.let { return it }

    if (QUESTION_END.containsMatchIn(norm) || QUESTION_ANYWHERE.containsMatchIn(norm)) return null
    if (PAST_OR_NARRATIVE.containsMatchIn(norm)) return null

    val body = stripPolite(norm)
    if (body.isEmpty()) return null

    // Reject if someone tried to open a disallowed URI scheme like javascript: or file:
    LINK_PREFIX.matchEntire(body)?.let { m ->
      return parseLink(m.groupValues[1])
    }

    TORCH_REGEX.matchEntire(body)?.let { m ->
      return DeviceCommand.Torch(on = m.groupValues[1] == "เปิด")
    }

    if (SILENT_ENABLE_REGEX.matches(body)) return DeviceCommand.Silent(enabled = true)
    if (SILENT_DISABLE_REGEX.matches(body)) return DeviceCommand.Silent(enabled = false)

    parseVolume(body)?.let { return it }
    parseSettings(body)?.let { return it }
    parseAlarm(body)?.let { return it }
    parseTimer(body)?.let { return it }
    parseDial(body)?.let { return it }
    parseCheckIn(body)?.let { return it }
    parseOpenApp(body)?.let { return it }

    return null
  }

  private fun stripPolite(s: String): String {
    val noPrefix = s.replace(POLITE_PREFIX, "").trim()
    return noPrefix.replace(POLITE_SUFFIX, "").trim()
  }

  private fun thaiDigits(s: String): String =
    s.map { if (it in '๐'..'๙') '0' + (it - '๐') else it }.joinToString("")

  private fun parseSms(raw: String, norm: String): DeviceCommand.Sms? {
    val cleanNorm = stripPolite(norm)
    val cleanRaw = stripPolite(raw)
    val mNorm = SMS_PREFIX.matchEntire(cleanNorm) ?: return null
    val mRaw = SMS_PREFIX.matchEntire(cleanRaw) ?: return null
    val restNorm = mNorm.groupValues[1].trim()
    val restRaw = mRaw.groupValues[1].trim()

    val splitMatch = Regex("""^([+\d][\d\s\-()]{1,24}\d|\d{3,})\s*(?:ว่า|:|-|,)?\s+(.+)$""").matchEntire(restNorm)
      ?: return null
    val prefixPart = splitMatch.groupValues[1]
    if (QUESTION_ANYWHERE.containsMatchIn(prefixPart) || PAST_OR_NARRATIVE.containsMatchIn(prefixPart)) return null

    val sanitized = sanitizePhone(prefixPart) ?: return null
    // Extract body from raw text at the same boundary when possible to preserve original Thai digits/casing
    val rawBodyMatch = Regex("""^[^\s]+\s*(?:ว่า|:|-|,)?\s+(.+)$""").find(restRaw)
    val body = (splitMatch.groupValues[2].ifBlank { rawBodyMatch?.groupValues?.getOrNull(1).orEmpty() })
      .trim()
      .removeSurrounding("\"")
      .removeSurrounding("“", "”")
      .trim()
    if (body.isEmpty()) return null
    return DeviceCommand.Sms(number = sanitized, body = body)
  }

  private fun parseLink(urlRaw: String): DeviceCommand.OpenLink? {
    val url = urlRaw.trim()
    val scheme = url.substringBefore(":", "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    val afterScheme = url.substringAfter("://", "")
    val host = afterScheme.substringBefore("/").substringBefore("?").substringBefore("#").trim()
    if (host.isEmpty() || !host.contains('.')) return null
    return DeviceCommand.OpenLink(url)
  }

  private fun parseVolume(body: String): DeviceCommand.Volume? {
    if (VOLUME_UP_REGEX.matches(body)) return DeviceCommand.Volume("up")
    if (VOLUME_DOWN_REGEX.matches(body)) return DeviceCommand.Volume("down")
    if (VOLUME_MAX_REGEX.matches(body)) return DeviceCommand.Volume("max")
    if (VOLUME_MUTE_REGEX.matches(body)) return DeviceCommand.Volume("mute")
    VOLUME_PCT_REGEX.matchEntire(body)?.let { m ->
      val pct = m.groupValues[1].toIntOrNull() ?: return null
      if (pct !in 0..100) return null
      return DeviceCommand.Volume(pct.toString())
    }
    return null
  }

  private fun parseSettings(body: String): DeviceCommand.OpenSettings? {
    val m = SETTINGS_PREFIX.matchEntire(body) ?: return null
    val rawPage = m.groupValues[1].trim().lowercase()
    val page = when {
      rawPage.isEmpty() || rawPage in setOf("ทั่วไป", "หลัก", "ระบบ", "เครื่อง", "โทรศัพท์") -> "general"
      "wifi" in rawPage || "wi-fi" in rawPage || "ไวไฟ" in rawPage -> "wifi"
      "bluetooth" in rawPage || "บลูทูธ" in rawPage -> "bluetooth"
      "เสียง" in rawPage || "sound" in rawPage || "volume" in rawPage -> "sound"
      "จอ" in rawPage || "แสง" in rawPage || "display" in rawPage || "brightness" in rawPage -> "display"
      "แบต" in rawPage || "battery" in rawPage -> "battery"
      "ตำแหน่ง" in rawPage || "gps" in rawPage || "location" in rawPage -> "location"
      "แจ้งเตือน" in rawPage || "notification" in rawPage -> "notifications"
      else -> rawPage
    }
    return DeviceCommand.OpenSettings(page)
  }

  private fun parseAlarm(body: String): DeviceCommand.Alarm? {
    val m = ALARM_PREFIX.matchEntire(body) ?: return null
    val rest = m.groupValues[1].trim()
    val timeHit = findTime(rest) ?: return null
    val (hour, minute) = timeHit.first
    if (hour !in 0..23 || minute !in 0..59) return null
    val label = rest.removeRange(timeHit.second)
      .replace(Regex("""\b(?:ตอน|เวลา|เรื่อง|ว่า|ชื่อ|ด้วย|หน่อย|ที)\b"""), " ")
      .replace(Regex("""^(?:เรื่อง|ว่า|ชื่อ|ตอน|เวลา)\s*"""), "")
      .replace(Regex("""\s+"""), " ")
      .trim()
      .takeIf { it.isNotEmpty() }
    return DeviceCommand.Alarm(hour = hour, minute = minute, label = label)
  }

  private fun parseTimer(body: String): DeviceCommand.Timer? {
    val m = TIMER_PREFIX.matchEntire(body) ?: return null
    val rest = m.groupValues[1].trim()
    var totalSeconds = 0
    val matchedRanges = mutableListOf<IntRange>()

    fun collect(regex: Regex, multiplier: Int) {
      for (hit in regex.findAll(rest)) {
        val rawNum = hit.groupValues[1]
        val n = THAI_NUMS[rawNum] ?: rawNum.toIntOrNull() ?: continue
        totalSeconds += n * multiplier
        if (hit.groupValues.size > 2 && hit.groupValues[2] == "ครึ่ง") {
          totalSeconds += multiplier / 2
        }
        matchedRanges += hit.range
      }
    }

    collect(Regex("""(\d+|หนึ่ง|นึง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า|สิบ|สิบห้า|ยี่สิบ|สามสิบ)\s*(?:ชั่วโมง|ชม\.?)(?:\s*(ครึ่ง))?"""), 3600)
    collect(Regex("""(\d+|หนึ่ง|นึง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า|สิบ|สิบห้า|ยี่สิบ|สามสิบ)\s*(?:นาที)(?:\s*(ครึ่ง))?"""), 60)
    collect(Regex("""(\d+|หนึ่ง|นึง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า|สิบ|สิบห้า|ยี่สิบ|สามสิบ)\s*(?:วินาที|วิ)"""), 1)

    if (totalSeconds <= 0 || matchedRanges.isEmpty()) return null
    var cleaned = rest
    matchedRanges.sortedByDescending { it.first }.forEach { r ->
      if (r.first >= 0 && r.last < cleaned.length) {
        cleaned = cleaned.removeRange(r)
      }
    }
    val label = cleaned
      .replace(Regex("""^(?:สำหรับ|เรื่อง|เพื่อ|ไว้)\s*"""), "")
      .replace(Regex("""\s+"""), " ")
      .trim()
      .takeIf { it.isNotEmpty() }
    return DeviceCommand.Timer(seconds = totalSeconds, label = label)
  }

  private fun parseDial(body: String): DeviceCommand.Dial? {
    val m = DIAL_PREFIX.matchEntire(body) ?: return null
    val target = m.groupValues[1].trim()
    if (!Regex("""^[+\d\s\-()]+$""").matches(target)) return null
    val sanitized = sanitizePhone(target) ?: return null
    return DeviceCommand.Dial(sanitized)
  }

  private fun parseCheckIn(body: String): DeviceCommand.CheckIn? {
    val m = CHECK_IN_PREFIX.matchEntire(body) ?: return null
    val place = m.groupValues[1].trim().takeIf { it.isNotEmpty() }
    return DeviceCommand.CheckIn(placeName = place)
  }

  private fun parseOpenApp(body: String): DeviceCommand.OpenApp? {
    OPEN_APP_EXPLICIT.matchEntire(body)?.let { m ->
      val query = m.groupValues[1].trim()
      if (query.isNotEmpty() && query.length <= 40) return DeviceCommand.OpenApp(query)
      return null
    }
    OPEN_APP_BARE.matchEntire(body)?.let { m ->
      val query = m.groupValues[1].trim()
      if (query.isEmpty() || query.length > 30) return null
      if (query.split(" ").size > 3) return null
      if (NON_APP_OBJECTS.any { query == it || query.startsWith(it) }) return null
      return DeviceCommand.OpenApp(query)
    }
    return null
  }

  private fun sanitizePhone(raw: String): String? {
    val trimmed = raw.trim()
    val hasPlus = trimmed.startsWith("+")
    val digits = trimmed.filter { it in '0'..'9' }
    if (digits.length < 3) return null
    return if (hasPlus) "+$digits" else digits
  }

  private fun parseMinute(raw: String?, min1: String?, min2: String?): Int {
    if (raw == "ครึ่ง") return 30
    val digits = min1?.takeIf { it.isNotEmpty() } ?: min2?.takeIf { it.isNotEmpty() }
    return digits?.toIntOrNull()?.coerceIn(0, 59) ?: 0
  }

  private fun findTime(text: String): Pair<Pair<Int, Int>, IntRange>? =
    parseNoon(text) ?: parseBai(text) ?: parseEvening(text) ?: parseThum(text) ?:
    parseDtee(text) ?: parseMong(text) ?: parseDigital(text)

  private fun parseNoon(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน)?\s*(เที่ยงคืน|เที่ยง(?:วัน)?)(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d)))?""").find(text) ?: return null
    val hour = if (m.groupValues[1] == "เที่ยงคืน") 0 else 12
    return (hour to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseBai(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน)?\s*บ่าย\s*(?:([1-4]|หนึ่ง|สอง|สาม|สี่)\s*)?(?:โมง)?(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d)))?""").find(text) ?: return null
    val numStr = m.groupValues[1].takeIf { it.isNotEmpty() }
    val hasMong = "โมง" in m.value
    val minStr = m.groupValues[2].takeIf { it.isNotEmpty() }
    if (numStr == null && !hasMong && minStr == null) return null
    val n = numStr?.let { THAI_NUMS[it] ?: it.toIntOrNull() } ?: 1
    return (12 + n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseEvening(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน)?\s*([3-6]|สาม|สี่|ห้า|หก)\s*โมงเย็น(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d)))?""").find(text) ?: return null
    val n = THAI_NUMS[m.groupValues[1]] ?: m.groupValues[1].toInt()
    return (12 + n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseThum(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน)?\s*([1-5]|หนึ่ง|นึง|สอง|สาม|สี่|ห้า)?\s*ทุ่ม(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d)))?""").find(text) ?: return null
    val n = m.groupValues[1].takeIf { it.isNotEmpty() }?.let { THAI_NUMS[it] ?: it.toIntOrNull() } ?: 1
    return (18 + n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseDtee(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน)?\s*ตี\s*([1-5]|หนึ่ง|สอง|สาม|สี่|ห้า)(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d)))?""").find(text) ?: return null
    val n = THAI_NUMS[m.groupValues[1]] ?: m.groupValues[1].toInt()
    return (n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseMong(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน)?\s*(\d{1,2}|สิบเอ็ด|สิบสอง|สิบ|เก้า|แปด|เจ็ด|หก)\s*โมง(?:\s*เช้า)?(?:\s*(ครึ่ง|ตรง|(\d{1,2})\s*นาที|(\d{1,2})(?!\d)))?""").find(text) ?: return null
    val n = THAI_NUMS[m.groupValues[1]] ?: m.groupValues[1].toInt()
    if (n !in 6..12) return null
    return (n to parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4])) to m.range
  }

  private fun parseDigital(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = Regex("""(?:เวลา|ตอน)?\s*(?:([01]?\d|2[0-3])[:.]([0-5]\d)(?:\s*น\.?)?|([01]?\d|2[0-3])\s*น\.)""").find(text) ?: return null
    val hour = (m.groupValues[1].takeIf { it.isNotEmpty() } ?: m.groupValues[3]).toInt()
    val minute = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0
    return (hour to minute) to m.range
  }
}
