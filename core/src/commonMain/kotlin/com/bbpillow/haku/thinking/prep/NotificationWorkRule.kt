package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.memory.MemoryFormat

/**
 * RAM-only notification work cue before persistence. Never carries raw notification body.
 */
data class NotificationCueDraft(
  val packageName: String,
  val appName: String,
  val senderLabel: String,
  val actionSummary: String,
  val dueDay: String?,
  val capturedUtcMs: Long,
  val expiresUtcMs: Long,
)

/**
 * Pure RAM-only extractor turning a chat or mail notification into a concise work cue.
 * Drops chit-chat, OTPs, bank alerts, promos/newsletters, and live-stream alerts.
 * No logging; raw notification text never leaves this call.
 */
object NotificationWorkRule {
  const val OWN_PACKAGE = "com.bbpillow.haku"
  const val MAX_SENDER_CHARS = 40
  const val MAX_ACTION_CHARS = 80
  const val DEFAULT_TTL_MS = 3L * 86_400_000L
  const val MAX_TTL_MS = 7L * 86_400_000L
  private const val MIN_TTL_MS = 6L * 3_600_000L
  private const val MIN_MS = 60_000L
  private const val DAY_MS = 86_400_000L

  private val CONTROL_CHARS = Regex("[\\u0000-\\u001F\\u007F\\u200B-\\u200F\\u2028-\\u202E\\u2060\\uFEFF]")
  private val WHITESPACE = Regex("\\s+")

  private val BANK_PACKAGE_PREFIXES = listOf(
    "com.kbank", "com.scb", "ktbcs", "com.bbl", "com.kasikorn", "com.ttb", "com.krungsri",
  )

  private val OTP_PATTERN = Regex(
    """\bOTP\b|รหัสผ่านชั่วคราว|รหัสยืนยัน|รหัส\s*\d\s*หลัก|verification\s+code|one[- ]time\s+password|2fa\s+code|security\s+code""",
    RegexOption.IGNORE_CASE,
  )
  /** A year (2026, 2569) is not a code: "ยืนยันนัด 15/12/2569" is work, not an OTP. */
  private val OTP_CODE_WITH_DIGITS = Regex(
    """(?:รหัส|code|pin|verify|ยืนยัน).{0,24}\b(?!(?:20|25)\d{2}\b)\d{4,8}\b|\b(?!(?:20|25)\d{2}\b)\d{4,8}\b.{0,24}(?:รหัส|code|otp|verify|ยืนยัน)""",
    RegexOption.IGNORE_CASE,
  )
  private val BANK_ALERT_PATTERN = Regex(
    """เงินเข้าบัญชี|เงินออกจากบัญชี|ยอดคงเหลือ|ตัดบัญชี|หักบัญชี|ตัดบัตร|พร้อมเพย์|promptpay|ชำระบิลสำเร็จ|โอนเงินสำเร็จ|รับโอนเงิน|รายการใช้จ่ายบัตร|รหัสอ้างอิง|account\s+ending|debited\s+from|credited\s+to|available\s+balance|k\s*plus""",
    RegexOption.IGNORE_CASE,
  )
  private val PROMO_NEWSLETTER_PATTERN = Regex(
    """unsubscribe|ยกเลิกการรับข่าวสาร|ยกเลิกรับข้อความ|โปรโมชั[น่]|ส่วนลด|ลดราคา|คูปอง|แฟลชเซล|flash\s*sale|special\s*offer|promo\s*code|discount|ช้อปเลย|สั่งเลย|รับสิทธิ์|ส่งฟรี|ฟรีค่าส่ง|newsletter|view\s+in\s+browser|opt\s*out""",
    RegexOption.IGNORE_CASE,
  )
  private val LIVE_STREAM_PATTERN = Regex(
    """ไลฟ์|ถ่ายทอดสด|สตรีม|\blive\s*(?:now|stream|video)?\b|started\s+a\s+live""",
    RegexOption.IGNORE_CASE,
  )

  private val STRONG_THAI_WORK_CUES = listOf(
    "ใบเสนอราคา", "กำหนดส่ง", "เดดไลน์", "ใบแจ้งหนี้", "วางบิล", "สัญญา", "อนุมัติ", "เร่งด่วน",
  )
  private val BROAD_WORK_VERBS = listOf(
    "ส่ง", "ตรวจ", "สรุป", "ยืนยัน", "ประชุม", "เอกสาร", "รายงาน", "แก้ไข",
    "อัปเดต", "ติดตาม", "นำเสนอ", "พรีเซนต์", "เซ็น",
  )
  private val DIRECT_REQUEST_CUES = listOf(
    "รบกวน", "ขอให้", "กรุณา", "ทำให้หน่อย", "ดูให้หน่อย",
    "เช็กให้หน่อย", "เช็คให้หน่อย", "ทำให้ที", "ตอบกลับด้วย", "ขอภายใน",
  )
  private val DEADLINE_SIGNAL_WORDS = listOf("ด่วน", "ภายใน", "ก่อน")
  private val CLOCK_TIME_PATTERN = Regex("""(?<!\d)(?:[01]?\d|2[0-3])[:.][0-5]\d(?!\d)""")
  private val ENGLISH_WORK_PATTERN = Regex(
    """\b(?:review|approve|approval|deadline|urgent|asap|submit|quotation|invoice|proposal|contract|meeting|follow[- ]?up|action\s+required|due|deliverable|feedback|sign[- ]?off|please\s+(?:send|check|confirm|review|approve)|can\s+you|could\s+you)\b""",
    RegexOption.IGNORE_CASE,
  )
  private val GREETING_ONLY = Regex("""^(?:สวัสดี(?:ครับ|ค่ะ|จ้า)?|hi|hello|dear\s+\S+|เรียน\s+\S+)[,!.\s]*$""", RegexOption.IGNORE_CASE)

  private val THAI_MONTHS = mapOf(
    "ม.ค." to 1, "มกราคม" to 1, "ก.พ." to 2, "กุมภาพันธ์" to 2,
    "มี.ค." to 3, "มีนาคม" to 3, "เม.ย." to 4, "เมษายน" to 4,
    "พ.ค." to 5, "พฤษภาคม" to 5, "มิ.ย." to 6, "มิถุนายน" to 6,
    "ก.ค." to 7, "กรกฎาคม" to 7, "ส.ค." to 8, "สิงหาคม" to 8,
    "ก.ย." to 9, "กันยายน" to 9, "ต.ค." to 10, "ตุลาคม" to 10,
    "พ.ย." to 11, "พฤศจิกายน" to 11, "ธ.ค." to 12, "ธันวาคม" to 12,
  )
  private val THAI_MONTH_DATE = Regex(
    """(\d{1,2})\s*(ม\.ค\.|ก\.พ\.|มี\.ค\.|เม\.ย\.|พ\.ค\.|มิ\.ย\.|ก\.ค\.|ส\.ค\.|ก\.ย\.|ต\.ค\.|พ\.ย\.|ธ\.ค\.|มกราคม|กุมภาพันธ์|มีนาคม|เมษายน|พฤษภาคม|มิถุนายน|กรกฎาคม|สิงหาคม|กันยายน|ตุลาคม|พฤศจิกายน|ธันวาคม)""",
  )
  private val SLASH_DATE = Regex(
    """(?i)(?:(วันที่|ภายใน|ก่อน|ถึง|ส่ง|\bdue\b|\bby\b|\bon\b)\s*)?(?<!\d|/)(\d{1,2})/(\d{1,2})(?:/(\d{4}|\d{2}))?(?!\d|/|%)""",
  )
  private val TRAILING_FRACTION = Regex(
    """^\s*(?:%|/|ส่วน|ของ|เท่า|ถ้วย|ช้อน|แก้ว|กก\.?|กิโล|ลิตร|นิ้ว|inch\b|of\b|cup\b|tbsp\b|tsp\b)""",
    RegexOption.IGNORE_CASE,
  )
  private val WEEKDAYS = listOf(
    "อาทิตย์" to 0, "จันทร์" to 1, "อังคาร" to 2, "พุธ" to 3,
    "พฤหัสบดี" to 4, "พฤหัส" to 4, "ศุกร์" to 5, "เสาร์" to 6,
  )

  fun extract(
    packageName: String,
    appName: String,
    sender: String,
    body: String,
    postedUtcMs: Long,
    tzOffsetMinutes: Int,
  ): NotificationCueDraft? {
    if (packageName.isBlank() || packageName == OWN_PACKAGE) return null
    if (BANK_PACKAGE_PREFIXES.any { packageName.startsWith(it, ignoreCase = true) }) return null
    if (body.isBlank()) return null

    val cleanedFull = cleanText(body)
    if (cleanedFull.isBlank() || isNoise(cleanedFull)) return null

    val dueDay = extractDueDay(cleanedFull, postedUtcMs, tzOffsetMinutes)
    val lines = body.lineSequence().map(::cleanText).filter { it.isNotBlank() }.toList()
    val cueLine = lines.firstOrNull { line ->
      !GREETING_ONLY.matches(line) &&
        hasWorkCue(line, hasDueDay = extractDueDay(line, postedUtcMs, tzOffsetMinutes) != null)
    } ?: lines.firstOrNull { line ->
      !GREETING_ONLY.matches(line) && hasWorkCue(line, hasDueDay = dueDay != null)
    }
    if (cueLine == null && !hasWorkCue(cleanedFull, hasDueDay = dueDay != null)) return null

    val summarySource = cueLine ?: cleanedFull
    val senderLabel = cleanText(sender).ifBlank { cleanText(appName) }.ifBlank { "ไม่ระบุผู้ส่ง" }.truncateSafe(MAX_SENDER_CHARS)
    val actionSummary = summarySource.truncateSafe(MAX_ACTION_CHARS)
    val rawExpires = dueDay?.let {
      endOfDayUtc(it, tzOffsetMinutes).coerceAtLeast(postedUtcMs + MIN_TTL_MS)
    } ?: (postedUtcMs + DEFAULT_TTL_MS)
    val expiresUtcMs = rawExpires.coerceAtMost(postedUtcMs + MAX_TTL_MS)

    return NotificationCueDraft(
      packageName = packageName,
      appName = cleanText(appName).ifBlank { packageName },
      senderLabel = senderLabel,
      actionSummary = actionSummary,
      dueDay = dueDay,
      capturedUtcMs = postedUtcMs,
      expiresUtcMs = expiresUtcMs,
    )
  }

  fun isOtpOrBankAlert(text: String): Boolean =
    OTP_PATTERN.containsMatchIn(text) ||
      OTP_CODE_WITH_DIGITS.containsMatchIn(text) ||
      BANK_ALERT_PATTERN.containsMatchIn(text)

  fun isPromoOrNewsletter(text: String): Boolean =
    PROMO_NEWSLETTER_PATTERN.containsMatchIn(text)

  private fun isNoise(text: String): Boolean =
    isOtpOrBankAlert(text) ||
      isPromoOrNewsletter(text) ||
      LIVE_STREAM_PATTERN.containsMatchIn(text)

  private fun hasWorkCue(text: String, hasDueDay: Boolean): Boolean {
    val hasStrong = STRONG_THAI_WORK_CUES.any { it in text }
    if (hasStrong || ENGLISH_WORK_PATTERN.containsMatchIn(text)) return true

    val hasBroadVerb = BROAD_WORK_VERBS.any { it in text }
    if (!hasBroadVerb) return false

    val hasDeadlineSignal = hasDueDay ||
      DEADLINE_SIGNAL_WORDS.any { it in text } ||
      CLOCK_TIME_PATTERN.containsMatchIn(text)
    val hasDirectRequest = DIRECT_REQUEST_CUES.any { it in text }
    return hasDeadlineSignal || hasDirectRequest
  }

  fun extractDueDay(text: String, postedUtcMs: Long, tzOffsetMinutes: Int): String? {
    val norm = text.map { if (it in '๐'..'๙') '0' + (it - '๐') else it }.joinToString("")
    val postedDay = MemoryFormat.dayOf(postedUtcMs + tzOffsetMinutes * MIN_MS)

    if ("มะรืน" in norm) return plusDays(postedDay, 2)
    if ("พรุ่งนี้" in norm || Regex("""\btomorrow\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm)) {
      return plusDays(postedDay, 1)
    }
    if ("วันนี้" in norm || Regex("""\btoday\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm)) {
      return postedDay
    }

    val (curY, curM, curD) = postedDay.split('-').map { it.toInt() }
    THAI_MONTH_DATE.find(norm)?.let { m ->
      val d = m.groupValues[1].toIntOrNull() ?: return@let
      val mo = THAI_MONTHS[m.groupValues[2]] ?: return@let
      val y = if (mo < curM || (mo == curM && d < curD)) curY + 1 else curY
      validDayOrNull(y, mo, d)?.let { return it }
    }
    for (m in SLASH_DATE.findAll(norm)) {
      val keyword = m.groupValues[1]
      val d = m.groupValues[2].toIntOrNull() ?: continue
      val mo = m.groupValues[3].toIntOrNull() ?: continue
      val yrStr = m.groupValues[4]
      if (d !in 1..31 || mo !in 1..12) continue
      if (yrStr.isEmpty() && d == 24 && mo == 7 && m.groupValues[3].length == 1) continue
      if (TRAILING_FRACTION.containsMatchIn(norm.substring(m.range.last + 1))) continue

      val year = when (yrStr.length) {
        4 -> {
          val y = yrStr.toInt()
          if (y > 2400) y - 543 else y
        }
        2 -> {
          val yy = yrStr.toInt()
          if (yy < 24) continue
          val be = 2500 + yy - 543
          val ce = 2000 + yy
          when {
            be in (curY - 1)..(curY + 5) -> be
            ce in (curY - 1)..(curY + 5) -> ce
            yy >= 50 -> be
            else -> ce
          }
        }
        else -> {
          if (keyword.isEmpty()) continue
          if (mo < curM || (mo == curM && d < curD)) curY + 1 else curY
        }
      }
      validDayOrNull(year, mo, d)?.let { return it }
    }

    val targetWd = WEEKDAYS.firstOrNull { (name, _) -> "วัน$name" in norm || name in norm }?.second
    if (targetWd != null) {
      val postedMs = requireNotNull(MemoryFormat.parseUtc("${postedDay}T00:00:00.000Z"))
      val curWd = (postedMs.floorDiv(DAY_MS) + 4).mod(7L).toInt()
      val delta = (targetWd - curWd).mod(7)
      return plusDays(postedDay, delta)
    }
    return null
  }

  private fun validDayOrNull(y: Int, m: Int, d: Int): String? {
    if (m !in 1..12 || d !in 1..31) return null
    val iso = "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
    val ms = MemoryFormat.parseUtc("${iso}T00:00:00.000Z") ?: return null
    return iso.takeIf { MemoryFormat.dayOf(ms) == iso }
  }

  private fun endOfDayUtc(day: String, tzOffsetMinutes: Int): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) + DAY_MS - tzOffsetMinutes * MIN_MS

  private fun plusDays(day: String, days: Int): String =
    MemoryFormat.dayOf(requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) + days * DAY_MS)

  private fun cleanText(raw: String): String =
    raw.replace(CONTROL_CHARS, " ").replace(WHITESPACE, " ").trim()

  private fun String.truncateSafe(maxChars: Int): String {
    if (length <= maxChars) return this
    val cut = take(maxChars - 1).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }.trimEnd()
    return "$cut…"
  }
}
