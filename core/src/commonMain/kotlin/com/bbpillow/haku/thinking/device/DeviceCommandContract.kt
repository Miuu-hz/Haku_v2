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
  const val ADD_CONTACT = "device.add_contact"
  const val COMPOSE_EMAIL = "device.compose_email"
  const val SHOW_MAP = "device.show_map"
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
  data class AddContact(val name: String, val phone: String? = null, val email: String? = null) : DeviceCommand
  data class ComposeEmail(val to: String, val subject: String? = null, val body: String? = null) : DeviceCommand
  data class ShowMap(val query: String) : DeviceCommand
}

/**
 * P4.4 strict Thai rule-based parser for 14 device commands (Wi-Fi settings reuses [DeviceCommand.OpenSettings]).
 * Requires an imperative verb/cue at the start and rejects past, narrative, or question sentences
 * so ordinary Thai chat never triggers device actions.
 */
object DeviceCommandParser {
  private val WHITESPACE_REGEX = Regex("""\s+""")
  private val POLITE_PREFIX = Regex(
    """^(?:(?:ฮาคุ|haku)[,\s]+(?:(?:ช่วย|กรุณา|รบกวน)\s*)?|(?:ฮาคุ|haku)\s*(?:ช่วย|กรุณา|รบกวน)\s*|(?:ช่วย|กรุณา|รบกวน)\s*)""",
    RegexOption.IGNORE_CASE,
  )
  private val POLITE_SUFFIX = Regex(
    """(?:\s*(?:แล้วกัน|ให้หน่อย|ให้ที|หน่อย|ด้วย|นะครับ|นะคะ|นะค่ะ|นะค่า|ครับ|ค่ะ|คะ)|\s+(?:ที|นะ|ค่า))+\s*$""",
  )

  private val QUESTION_END = Regex(
    """(?:\?|？|ไหม|มั้ย|หรือเปล่า|หรือยัง|รึยัง|รึเปล่า|กี่โมง|เมื่อไร|เมื่อไหร่|ทำไม|ยังไง|อย่างไร|ตรงไหน|ที่ไหน|อันไหน|อะไร|เท่าไหร่|เท่าไร|ได้ไหม|ได้มั้ย|เป็นไง|หรือไง)\s*$""",
  )
  private val QUESTION_ANYWHERE = Regex(
    """(?:ไหม|มั้ย|กี่โมง|เมื่อไหร่|เมื่อไร|หรือยัง|รึยัง|หรือเปล่า|รึเปล่า|ทำไม|ยังไง|อย่างไร|ตรงไหน|ที่ไหน|อันไหน|อะไร|เท่าไหร่|เท่าไร|\?|？)""",
  )
  private val PAST_OR_NARRATIVE = Regex(
    """(?:เมื่อวาน|เมื่อเช้า|เมื่อกี้|เมื่อคืน|ที่แล้ว|ที่ผ่านมา|ไปแล้ว|มาแล้ว|ไว้แล้ว|อยู่แล้ว|เรียบร้อยแล้ว|เสร็จแล้ว|ลืมเปิด|ลืมปิด|ลืมตั้ง|ลืมส่ง|ลืมโทร|ไม่ได้|เคยเปิด|เคยปิด|เคยโทร|เคยตั้ง|เคยส่ง|ชอบเปิด|ถ้า|หาก|ตอนที่)""",
  )
  private val NARRATIVE_SUBJECT_PREFIX = Regex(
    """^(?:ฉัน|ผม|หนู|เรา|เขา|เค้า|เธอ|คุณ|แม่|พ่อ|พี่|น้อง|เพื่อน|แฟน|หมอ|ครู|คนอื่น)\s*""",
  )

  private val THAI_ONES = mapOf(
    "หนึ่ง" to 1, "นึง" to 1, "เอ็ด" to 1, "สอง" to 2, "สาม" to 3, "สี่" to 4,
    "ห้า" to 5, "หก" to 6, "เจ็ด" to 7, "แปด" to 8, "เก้า" to 9,
  )

  private const val THAI_NUM_PATTERN =
    """(?:ยี่|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า)?สิบ(?:เอ็ด|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า)?|หนึ่ง|นึง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า"""

  private const val MINUTE_SUFFIX =
    """(?:\s*(ครึ่ง|ตรง|(\d{1,2}|$THAI_NUM_PATTERN)\s*นาที|(\d{1,2}|$THAI_NUM_PATTERN)(?![0-9ก-๎])))?"""

  private val TORCH_REGEX = Regex("""^(เปิด|ปิด)\s*(?:ไฟฉาย|ไฟแฟลช|แฟลช|torch|flashlight)\s*$""", RegexOption.IGNORE_CASE)
  private val SILENT_ENABLE_REGEX = Regex(
    """^(?:(?:เปิด|เข้า|ตั้ง)\s*(?:โหมด)?\s*(?:เงียบ|ปิดเสียง|สั่น|ห้ามรบกวน|silent|vibrate)|ปิดเสียง|เปิดสั่น)\s*$""",
    RegexOption.IGNORE_CASE,
  )
  private val SILENT_DISABLE_REGEX = Regex(
    """^(?:(?:ปิด)\s*(?:โหมด)?\s*(?:เงียบ|สั่น|ห้ามรบกวน|silent|vibrate)|เปิดเสียง)\s*$""",
    RegexOption.IGNORE_CASE,
  )

  private val VOLUME_UP_REGEX = Regex(
    """^(?:(?:เพิ่ม|เร่ง)\s*(?:เสียง|ระดับเสียง|volume)(?:\s*(?:ขึ้น|อีก))?|(?:ปรับ|ตั้ง)\s*(?:เสียง|ระดับเสียง|volume)\s*(?:ให้)?(?:ดัง)?ขึ้น(?:\s*อีก)?)\s*$""",
    RegexOption.IGNORE_CASE,
  )
  private val VOLUME_DOWN_REGEX = Regex(
    """^(?:(?:ลด|เบา|หรี่)\s*(?:เสียง|ระดับเสียง|volume)(?:\s*(?:ลง|อีก))?|(?:ปรับ|ตั้ง)\s*(?:เสียง|ระดับเสียง|volume)\s*(?:ให้)?(?:เบา)?ลง(?:\s*อีก)?)\s*$""",
    RegexOption.IGNORE_CASE,
  )
  private val VOLUME_MAX_REGEX = Regex(
    """^(?:เปิด|ปรับ|ตั้ง)\s*(?:เสียง|ระดับเสียง|volume)\s*(?:สุด|เต็ม|สูงสุด)\s*$""",
    RegexOption.IGNORE_CASE,
  )
  private val VOLUME_MUTE_REGEX = Regex(
    """^(?:ปิดเสียง|mute)\s*(?:สื่อ|มีเดีย|volume)?\s*$""",
    RegexOption.IGNORE_CASE,
  )
  private val VOLUME_PCT_REGEX = Regex(
    """^(?:เพิ่ม|ลด|ปรับ|ตั้ง|เร่ง|หรี่|เปลี่ยน)\s*(?:เสียง|ระดับเสียง|volume)\s*(?:เป็น|ที่|ไว้ที่)?\s*(\d{1,3})\s*%?\s*$""",
    RegexOption.IGNORE_CASE,
  )

  private val ALARM_PREFIX = Regex("""^(?:ตั้งเวลาปลุก|ตั้งนาฬิกาปลุก|ตั้งปลุก\s*|ปลุก\s+)(.+)$""")
  private val ALARM_FILLER = Regex("""\b(?:ตอน|เวลา|เรื่อง|ว่า|ชื่อ|ด้วย|หน่อย|ที)\b""")
  private val ALARM_PREFIX_FILLER = Regex("""^(?:เรื่อง|ว่า|ชื่อ|ตอน|เวลา)\s*""")
  private val ALARM_PERSON_BEFORE_TIME = Regex("""(?:ลูก|แฟน|เพื่อน|แม่|พ่อ|พี่|น้อง|สามี|ภรรยา|เมีย|ผัว|หลาน)""")
  private val ALARM_REJECT_LEFTOVER = Regex(
    """(?:แล้ว|ทุกเช้า|ทุกวัน|ทุกคืน|ทุกเย็น|ทุกอาทิตย์|ทุกเดือน|ประจำ|ไม่ได้|ไม่ดัง|ตื่นสาย|ไม่ตื่น|แต่|เคย|ชอบ|ลืมปลุก)""",
  )
  /** Right after the time: more of a time this parser did not understand, so the hour alone would be wrong. */
  private val ALARM_UNREAD_TIME = Regex("""^(?:\d|(?:$THAI_NUM_PATTERN)(?:\s|$|นาที)|โมง|ทุ่ม|นาที|ครึ่ง|กว่า)""")

  private val TIMER_PREFIX = Regex("""^(?:จับเวลา|ตั้งเวลา|นับถอยหลัง)\s*(.+)$""")
  private val TIMER_HOURS_NUM = Regex("""(\d+|$THAI_NUM_PATTERN)\s*(?:ชั่วโมง|ชม\.?)(?:\s*(ครึ่ง))?""")
  private val TIMER_HOURS_HALF = Regex("""ครึ่ง\s*(?:ชั่วโมง|ชม\.?)""")
  private val TIMER_HOURS_ONE = Regex("""(?:ชั่วโมง|ชม\.?)\s*(?:นึง|หนึ่ง)""")
  private val TIMER_HOURS_ONE_HALF = Regex("""(?:ชั่วโมง|ชม\.?)\s*ครึ่ง""")
  private val TIMER_MINS_NUM = Regex("""(\d+|$THAI_NUM_PATTERN)\s*นาที(?:\s*(ครึ่ง))?""")
  private val TIMER_MINS_HALF = Regex("""ครึ่ง\s*นาที""")
  private val TIMER_MINS_ONE = Regex("""นาที\s*(?:นึง|หนึ่ง)""")
  private val TIMER_MINS_ONE_HALF = Regex("""นาที\s*ครึ่ง""")
  private val TIMER_SECS_NUM = Regex("""(\d+|$THAI_NUM_PATTERN)\s*(?:วินาที|วิ)(?![0-9ก-๎])""")
  private val TIMER_LABEL_PREFIX = Regex("""^(?:สำหรับ|เรื่อง|เพื่อ|ไว้)\s*""")
  private val TIMER_PREFIX_RESULT = Regex("""(?:ได้|แล้ว|เสร็จ|เกิน)$""")
  private val TIMER_REJECT_LEFTOVER = Regex(
    """(?:\d|ต่อรอบ|ปิด|เปิด|ได้|แล้ว|แล้วยัง|เสร็จ|เกิน|เลย|ทุก|เคย|แต่|ยัง|จน|กว่า|ประมาณ|เกือบ|สิบ|ยี่|ร้อย|ครึ่ง|ชั่วโมง|ชม\.|นาที|วินาที)""",
  )

  private val SETTINGS_PREFIX = Regex(
    """^(?:เปิด|เข้า|ไปที่)\s*(?:หน้า)?\s*(?:การตั้งค่า|ตั้งค่า|settings?)(?:\s*(.+))?$""",
    RegexOption.IGNORE_CASE,
  )
  private val SETTINGS_PAGES = mapOf(
    "ทั่วไป" to "general", "หลัก" to "general", "ระบบ" to "general", "เครื่อง" to "general",
    "โทรศัพท์" to "general", "general" to "general",
    "wifi" to "wifi", "wi-fi" to "wifi", "ไวไฟ" to "wifi",
    "bluetooth" to "bluetooth", "บลูทูธ" to "bluetooth",
    "เสียง" to "sound", "sound" to "sound", "volume" to "sound",
    "จอ" to "display", "หน้าจอ" to "display", "แสง" to "display", "ความสว่าง" to "display",
    "display" to "display", "brightness" to "display",
    "แบต" to "battery", "แบตเตอรี่" to "battery", "battery" to "battery",
    "ตำแหน่ง" to "location", "gps" to "location", "location" to "location",
    "แจ้งเตือน" to "notifications", "การแจ้งเตือน" to "notifications",
    "notification" to "notifications", "notifications" to "notifications",
  )

  /** "เปิดไวไฟ", "ตั้งค่า wifi": needs a verb or a settings word so a bare "wifi" in chat never fires. */
  private val WIFI_REGEX = Regex(
    """^(?:(?:เปิด|เข้า|ไปที่)\s*(?:(?:หน้า)?(?:การตั้งค่า|ตั้งค่า)\s*)?|(?:หน้า)?(?:การตั้งค่า|ตั้งค่า)\s*)(?:ไวไฟ|ไวฟาย|wi-?fi)$""",
    RegexOption.IGNORE_CASE,
  )

  private val LINK_PREFIX = Regex(
    """^(?:เปิดลิงก์|เปิดลิ้งค์|เปิดลิ้ง|เปิดเว็บ|เปิดเว็บไซต์|เข้าเว็บ|เข้าลิงก์|เปิด\s*url|เปิด)\s+((?:https?|javascript|file|content|intent|data|tel|smsto):\S+)$""",
    RegexOption.IGNORE_CASE,
  )
  private val DIAL_PREFIX = Regex("""^(?:โทรหา|โทรไปที่|โทรไปหา|โทรออก|โทรไปเบอร์|โทรเบอร์|โทร|ต่อสาย|กดโทร)\s*(.+)$""")
  private val DIAL_ALLOWED_CHARS = Regex("""^[+\d\s\-()]+$""")

  private val SMS_WAA_FULL = Regex(
    """^((?:(?:ฮาคุ|haku)[,\s]+(?:(?:ช่วย|กรุณา|รบกวน)\s*)?|(?:ฮาคุ|haku)\s*(?:ช่วย|กรุณา|รบกวน)\s*|(?:ช่วย|กรุณา|รบกวน)\s*)?(?:ส่งข้อความหา|ส่งข้อความไปที่|ส่งข้อความถึง|ส่งข้อความ|ส่ง\s*sms\s*(?:หา|ไปที่|ถึง)?|ส่งเอสเอ็มเอส(?:หา|ไปที่|ถึง)?)\s+([+\d][\d\s\-()]{1,24}\d|\d{3,})(?:\s+(?:หน่อย|ด้วย|ที|ให้หน่อย|ให้ที))?\s*)ว่า\s*(.+)$""",
    RegexOption.IGNORE_CASE,
  )
  private val SMS_PREFIX = Regex(
    """^(?:ส่งข้อความหา|ส่งข้อความไปที่|ส่งข้อความถึง|ส่งข้อความ|ส่ง\s*sms\s*(?:หา|ไปที่|ถึง)?|ส่งเอสเอ็มเอส(?:หา|ไปที่|ถึง)?)\s+(.+)$""",
    RegexOption.IGNORE_CASE,
  )
  private val SMS_SPLIT_NO_WAA = Regex("""^([+\d][\d\s\-()]{1,24}\d|\d{3,})\s*(?::|-|,)?\s+(.+)$""")
  private val SMS_REMARK = Regex("""^(?:ไม่|ผิด|แล้ว|ยัง|ไป|มา(?:แล้ว)?$|เสร็จ)""")
  private const val MIN_PHONE_DIGITS = 9

  private const val EMAIL_PATTERN = """[\w.+-]+@[\w-]+(?:\.[\w-]+)+"""
  private val EMAIL_COMPOSE = Regex(
    """^(?:เขียน|ร่าง|ส่ง)\s*(?:อีเมล์|อีเมล|เมล|e-?mail|mail)\s*(?:ถึง|หา|ไปที่|ไปหา|to)?\s*($EMAIL_PATTERN)(?:\s+(?:เรื่อง|subject)\s*(.+?))?(?:\s+(?:ว่า|เนื้อหา|body)\s*(.+))?$""",
    RegexOption.IGNORE_CASE,
  )

  private val CONTACT_PREFIX = Regex(
    """^(?:เพิ่มเบอร์|เพิ่มรายชื่อ|เพิ่มผู้ติดต่อ|เพิ่มคอนแทค|บันทึกเบอร์|เซฟเบอร์|add\s+contact)\s+(.+)$""",
    RegexOption.IGNORE_CASE,
  )
  private val CONTACT_EMAIL = Regex("""(?:(?:อีเมล์|อีเมล|email)\s*)?($EMAIL_PATTERN)""", RegexOption.IGNORE_CASE)
  private val CONTACT_PHONE = Regex("""(?:(?:เบอร์โทร|เบอร์|โทร)\s*)?(\+?\d[\d\-() ]{7,}\d)""")
  private val CONTACT_NAME_LABEL = Regex("""^ชื่อ\s*""")
  private const val MAX_CONTACT_NAME = 40

  private val MAP_PREFIX = Regex("""^(?:เปิดแผนที่|ดูแผนที่|แสดงแผนที่|หาในแผนที่|นำทางไป(?:ที่)?)\s*(?:ที่\s+)?(.+)$""")
  // "เปิดแผนที่กูเกิล" names the app, not a place: it falls through to the open-app alias
  private val MAP_REMARK = Regex("""ไม่|ไหน|เด้ง|ค้าง|พัง|หาย|โหลด|ช้า|เสีย|ผิด|กูเกิ้?ล|google|maps?$|แมพ""", RegexOption.IGNORE_CASE)
  private const val MAX_MAP_QUERY = 60

  private val CHECK_IN_PREFIX = Regex("""^(?:เช็คอิน|เช็กอิน|check\s*in)(?:\s*(.*))?$""", RegexOption.IGNORE_CASE)

  private val CHECK_IN_REMARK = Regex("""^(?:พัก|ทำงาน)|แล้ว|ไม่|โมง|ทุ่ม|บ่าย|เช้า|เที่ยง|พรุ่งนี้|มะรืน""")

  private val OPEN_APP_EXPLICIT = Regex("""^(?:เปิดแอป|เปิดแอพ|เข้าแอป|เข้าแอพ|เปิดโปรแกรม)\s+(.+)$""")
  private val OPEN_APP_BARE = Regex("""^เปิด\s+(.+)$""")
  private val OPEN_APP_NO_SPACE = Regex("""^(?:เปิด|เข้า)(?:แอป|แอพ)(\S+)$|^เปิด(\S+)$""")
  private val OPEN_APP_REMARK = Regex("""ไม่|เด้ง|แล้ว|ค้าง|พัง|จอดำ|หาย""")
  private val LATIN_APP = Regex("""[A-Za-z][A-Za-z0-9+&-]{1,29}(?: [A-Za-z0-9+&-]{1,20}){0,2}""")

  private val THAI_APP_ALIASES = setOf(
    "ไลน์", "ยูทูบ", "กล้อง", "กล้องถ่ายรูป", "แผนที่", "กูเกิลแมพ", "กูเกิลแมพส์", "แมพ",
    "เฟซบุ๊ก", "เฟสบุ๊ค", "เฟซ", "เฟส", "ไอจี", "อินสตาแกรม", "ติ๊กต็อก", "ติกตอก",
    "ทวิตเตอร์", "เอ็กซ์", "เมสเซนเจอร์", "วอทส์แอป", "เทเลแกรม", "ดิสคอร์ด",
    "กูเกิล", "โครม", "จีเมล", "อีเมล", "แกลเลอรี", "อัลบั้ม",
    "ปฏิทิน", "โน้ต", "สมุดโน้ต", "เครื่องคิดเลข", "นาฬิกา", "นาฬิกาปลุก", "พยากรณ์อากาศ",
    "สปอติฟาย", "เน็ตฟลิกซ์", "ช้อปปี้", "ลาซาด้า", "แกร็บ", "ไลน์แมน", "เป๋าตัง", "ทรูมันนี่",
    "เพลย์สโตร์", "เบราว์เซอร์",
  )

  private val TIME_NOON_REGEX = Regex("""(?:เวลา|ตอน)?\s*(เที่ยงคืน|เที่ยง(?:วัน)?)$MINUTE_SUFFIX""")
  private val TIME_BAI_REGEX = Regex("""(?:เวลา|ตอน)?\s*บ่าย\s*(?:([1-4]|หนึ่ง|นึง|สอง|สาม|สี่)\s*)?(?:โมง)?$MINUTE_SUFFIX""")
  private val TIME_EVENING_REGEX = Regex("""(?:เวลา|ตอน)?\s*([3-6]|สาม|สี่|ห้า|หก)\s*โมงเย็น$MINUTE_SUFFIX""")
  private val TIME_THUM_REGEX = Regex("""(?:เวลา|ตอน)?\s*(?:(?<!สิบ)(?<![0-9])([1-6]|หนึ่ง|นึง|สอง|สาม|สี่|ห้า|หก))?\s*ทุ่ม(?:\s*(?:นึง|หนึ่ง))?$MINUTE_SUFFIX""")
  private val TIME_DTEE_REGEX = Regex("""(?:เวลา|ตอน)?\s*ตี\s*([1-5]|หนึ่ง|นึง|สอง|สาม|สี่|ห้า)$MINUTE_SUFFIX""")
  private val TIME_MONG_REGEX = Regex("""(?:เวลา|ตอน)?\s*(\d{1,2}|สิบเอ็ด|สิบสอง|สิบ|เก้า|แปด|เจ็ด|หก|ห้า)\s*โมง(?:\s*เช้า)?$MINUTE_SUFFIX""")
  private val TIME_DIGITAL_REGEX = Regex("""(?:เวลา|ตอน)?\s*(?:([01]?\d|2[0-3])[:.]([0-5]\d)(?:\s*น\.?)?|([01]?\d|2[0-3])\s*น\.)""")

  fun parse(text: String): DeviceCommand? {
    val rawTrimmed = text.trim().replace(WHITESPACE_REGEX, " ")
    if (rawTrimmed.isEmpty()) return null

    val norm = thaiDigits(rawTrimmed)
    if (NARRATIVE_SUBJECT_PREFIX.containsMatchIn(norm)) return null

    // SMS body after "ว่า" is kept verbatim; question/past checks apply only to the part before "ว่า".
    SMS_WAA_FULL.matchEntire(norm)?.let { m ->
      if (hasQuestionOrPast(m.groupValues[1])) return null
      val sanitized = sanitizePhone(m.groupValues[2]) ?: return null
      val bodyRange = m.groups[3]?.range ?: return null
      val body = rawTrimmed.substring(bodyRange.first, bodyRange.last + 1)
        .trim()
        .removeSurrounding("\"")
        .removeSurrounding("“", "”")
        .trim()
      if (body.isEmpty()) return null
      return DeviceCommand.Sms(number = sanitized, body = body)
    }

    // Email subject/body are free text like the SMS body: only the head (verb + address) is checked.
    parseEmail(rawTrimmed.replace(POLITE_PREFIX, "").trim())?.let { return it }

    if (hasQuestionOrPast(norm)) return null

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
    parseSmsNoWaa(stripPolite(rawTrimmed), body)?.let { return it }
    parseCheckIn(body)?.let { return it }
    parseAddContact(body)?.let { return it }
    parseMap(body)?.let { return it }
    parseOpenApp(body)?.let { return it }

    return null
  }

  private fun hasQuestionOrPast(s: String): Boolean =
    QUESTION_END.containsMatchIn(s) || QUESTION_ANYWHERE.containsMatchIn(s) || PAST_OR_NARRATIVE.containsMatchIn(s)

  private fun stripPolite(s: String): String {
    val noPrefix = s.replace(POLITE_PREFIX, "").trim()
    return noPrefix.replace(POLITE_SUFFIX, "").trim()
  }

  private fun thaiDigits(s: String): String =
    s.map { if (it in '๐'..'๙') '0' + (it - '๐') else it }.joinToString("")

  private fun parseThaiNumber(raw: String): Int? {
    raw.toIntOrNull()?.let { return it }
    THAI_ONES[raw]?.let { return it }
    val idx = raw.indexOf("สิบ")
    if (idx < 0) return null
    val tensPart = raw.substring(0, idx)
    val onesPart = raw.substring(idx + "สิบ".length)
    val tens = when (tensPart) {
      "" -> 1
      "ยี่" -> 2
      else -> THAI_ONES[tensPart] ?: return null
    }
    val ones = if (onesPart.isEmpty()) 0 else (THAI_ONES[onesPart] ?: return null)
    return tens * 10 + ones
  }

  private fun parseSmsNoWaa(cleanRaw: String, cleanNorm: String): DeviceCommand.Sms? {
    val mNorm = SMS_PREFIX.matchEntire(cleanNorm) ?: return null
    val mRaw = SMS_PREFIX.matchEntire(cleanRaw) ?: return null
    val restNorm = mNorm.groupValues[1].trim()
    val restRaw = mRaw.groupValues[1].trim()

    val splitMatch = SMS_SPLIT_NO_WAA.matchEntire(restNorm) ?: return null
    val sanitized = sanitizePhone(splitMatch.groupValues[1]) ?: return null
    // without "ว่า" a short number is a count and a status is a remark: "ส่งข้อความ 500 ตัวอักษร", "… ไม่ตอบ"
    if (sanitized.count { it.isDigit() } < MIN_PHONE_DIGITS) return null
    val range = requireNotNull(splitMatch.groups[2]).range
    val body = (if (restRaw.length == restNorm.length) restRaw.substring(range) else splitMatch.groupValues[2])
      .trim()
      .removeSurrounding("\"")
      .removeSurrounding("“", "”")
      .trim()
    if (body.isEmpty() || body == "ว่า" || SMS_REMARK.containsMatchIn(body)) return null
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
    if (WIFI_REGEX.matches(body)) return DeviceCommand.OpenSettings("wifi")
    val m = SETTINGS_PREFIX.matchEntire(body) ?: return null
    val rawPage = m.groupValues[1].trim().lowercase()
    val page = if (rawPage.isEmpty()) "general" else (SETTINGS_PAGES[rawPage] ?: return null)
    return DeviceCommand.OpenSettings(page)
  }

  private fun parseAlarm(body: String): DeviceCommand.Alarm? {
    val m = ALARM_PREFIX.matchEntire(body) ?: return null
    val rest = m.groupValues[1].trim()
    val timeHit = findTime(rest) ?: return null
    val (hour, minute) = timeHit.first
    if (hour !in 0..23 || minute !in 0..59) return null
    val beforeTime = rest.substring(0, timeHit.second.first).trim()
    if (beforeTime.isNotEmpty() && ALARM_PERSON_BEFORE_TIME.containsMatchIn(beforeTime)) return null
    if (ALARM_UNREAD_TIME.containsMatchIn(rest.substring(timeHit.second.last + 1).trim())) return null
    val leftover = rest.removeRange(timeHit.second)
      .replace(ALARM_FILLER, " ")
      .replace(ALARM_PREFIX_FILLER, "")
      .replace(WHITESPACE_REGEX, " ")
      .trim()
    if (leftover.isNotEmpty() && ALARM_REJECT_LEFTOVER.containsMatchIn(leftover)) return null
    val label = leftover.takeIf { it.isNotEmpty() }
    return DeviceCommand.Alarm(hour = hour, minute = minute, label = label)
  }

  private fun parseTimer(body: String): DeviceCommand.Timer? {
    val m = TIMER_PREFIX.matchEntire(body) ?: return null
    val rest = m.groupValues[1].trim()
    var remaining = rest
    var totalSeconds = 0
    var matchedCount = 0
    var earliestStart = Int.MAX_VALUE

    fun consume(regex: Regex, toSeconds: (MatchResult) -> Int?) {
      val hits = regex.findAll(remaining).toList()
      if (hits.isEmpty()) return
      val sb = StringBuilder(remaining)
      for (hit in hits.asReversed()) {
        val sec = toSeconds(hit) ?: continue
        if (sec <= 0) continue
        totalSeconds += sec
        matchedCount++
        if (hit.range.first < earliestStart) earliestStart = hit.range.first
        sb.deleteRange(hit.range.first, hit.range.last + 1)
      }
      remaining = sb.toString()
    }

    consume(TIMER_HOURS_NUM) { hit ->
      val n = parseThaiNumber(hit.groupValues[1]) ?: return@consume null
      n * 3600 + if (hit.groupValues[2] == "ครึ่ง") 1800 else 0
    }
    consume(TIMER_HOURS_HALF) { 1800 }
    consume(TIMER_HOURS_ONE_HALF) { 5400 }
    consume(TIMER_HOURS_ONE) { 3600 }

    consume(TIMER_MINS_NUM) { hit ->
      val n = parseThaiNumber(hit.groupValues[1]) ?: return@consume null
      n * 60 + if (hit.groupValues[2] == "ครึ่ง") 30 else 0
    }
    consume(TIMER_MINS_HALF) { 30 }
    consume(TIMER_MINS_ONE_HALF) { 90 }
    consume(TIMER_MINS_ONE) { 60 }

    consume(TIMER_SECS_NUM) { hit -> parseThaiNumber(hit.groupValues[1]) }

    if (totalSeconds <= 0 || matchedCount == 0) return null
    if (earliestStart > 0 && TIMER_PREFIX_RESULT.containsMatchIn(rest.substring(0, earliestStart).trim())) {
      return null
    }

    val cleaned = remaining
      .replace(TIMER_LABEL_PREFIX, "")
      .replace(WHITESPACE_REGEX, " ")
      .trim()
    if (cleaned.isNotEmpty() && TIMER_REJECT_LEFTOVER.containsMatchIn(cleaned)) return null
    return DeviceCommand.Timer(seconds = totalSeconds, label = cleaned.takeIf { it.isNotEmpty() })
  }

  private fun parseDial(body: String): DeviceCommand.Dial? {
    val m = DIAL_PREFIX.matchEntire(body) ?: return null
    val target = m.groupValues[1].trim()
    if (!DIAL_ALLOWED_CHARS.matches(target)) return null
    val sanitized = sanitizePhone(target) ?: return null
    return DeviceCommand.Dial(sanitized)
  }

  private fun parseEmail(text: String): DeviceCommand.ComposeEmail? {
    val m = EMAIL_COMPOSE.matchEntire(text) ?: return null
    val subject = m.groupValues[2].trim().takeIf { it.isNotEmpty() }
    val body = m.groupValues[3].trim().takeIf { it.isNotEmpty() }
    // ponytail: no check on the head beyond the strict verb match; a head like "ส่งอีเมลถึง" + address has no room for narrative
    return DeviceCommand.ComposeEmail(to = m.groupValues[1], subject = subject, body = body)
  }

  private fun parseAddContact(body: String): DeviceCommand.AddContact? {
    var rest = CONTACT_PREFIX.matchEntire(body)?.groupValues?.get(1) ?: return null
    val email = CONTACT_EMAIL.find(rest)?.also { rest = rest.removeRange(it.range) }?.groupValues?.get(1)
    val phoneHit = CONTACT_PHONE.find(rest)?.also { rest = rest.removeRange(it.range) }
    val phone = phoneHit?.let { sanitizePhone(it.groupValues[1]) }
    if (phone != null && phone.count { c -> c.isDigit() } < MIN_PHONE_DIGITS) return null
    // a contact with neither number nor address is just a sentence ("เพิ่มรายชื่อเพื่อนใหม่")
    if (phone == null && email == null) return null
    val name = rest.replace(WHITESPACE_REGEX, " ").trim().replace(CONTACT_NAME_LABEL, "").trim()
    if (name.isEmpty() || name.length > MAX_CONTACT_NAME || name.any { it.isDigit() || it == '@' }) return null
    return DeviceCommand.AddContact(name = name, phone = phone, email = email)
  }

  private fun parseMap(body: String): DeviceCommand.ShowMap? {
    val query = MAP_PREFIX.matchEntire(body)?.groupValues?.get(1)?.trim() ?: return null
    if (query.isEmpty() || query.length > MAX_MAP_QUERY || MAP_REMARK.containsMatchIn(query)) return null
    return DeviceCommand.ShowMap(query)
  }

  private fun parseCheckIn(body: String): DeviceCommand.CheckIn? {
    val m = CHECK_IN_PREFIX.matchEntire(body) ?: return null
    val rest = m.groupValues[1].trim()
    if (rest.isEmpty() || rest == "ตรงนี้" || rest == "ที่นี่") return DeviceCommand.CheckIn(placeName = null)
    if (!rest.startsWith("ที่")) return null
    val place = rest.removePrefix("ที่").trim()
    if (place.isEmpty() || place == "นี่") {
      return if (place == "นี่") DeviceCommand.CheckIn(placeName = null) else null
    }
    if (place.length > 30 || place.split(" ").size > 3) return null
    if (CHECK_IN_REMARK.containsMatchIn(place)) return null
    return DeviceCommand.CheckIn(placeName = place)
  }

  private fun parseOpenApp(body: String): DeviceCommand.OpenApp? {
    OPEN_APP_EXPLICIT.matchEntire(body)?.let { m ->
      val query = m.groupValues[1].trim()
      if (query.isEmpty() || query.length > 40) return null
      if (OPEN_APP_REMARK.containsMatchIn(query)) return null
      return DeviceCommand.OpenApp(query)
    }
    OPEN_APP_BARE.matchEntire(body)?.let { m ->
      val query = m.groupValues[1].trim()
      if (query in THAI_APP_ALIASES) return DeviceCommand.OpenApp(query)
      // a Thai word after "เปิด" is usually not an app (เทอม, ขวด, บริการ): it needs "แอป" in front, a Latin name does not
      return DeviceCommand.OpenApp(query).takeIf { LATIN_APP.matches(query) }
    }
    OPEN_APP_NO_SPACE.matchEntire(body)?.let { m ->
      val query = m.groupValues[1].ifEmpty { m.groupValues[2] }
      if (query in THAI_APP_ALIASES) return DeviceCommand.OpenApp(query)
      return null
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

  private fun parseMinute(raw: String?, min1: String?, min2: String?): Int? {
    if (raw.isNullOrEmpty() || raw == "ตรง") return 0
    if (raw == "ครึ่ง") return 30
    val token = min1?.takeIf { it.isNotEmpty() } ?: min2?.takeIf { it.isNotEmpty() } ?: return 0
    if (min1.isNullOrEmpty() && (token == "หนึ่ง" || token == "นึง")) return null
    val parsed = parseThaiNumber(token) ?: return null
    return parsed.takeIf { it in 0..59 }
  }

  private fun findTime(text: String): Pair<Pair<Int, Int>, IntRange>? =
    parseNoon(text) ?: parseBai(text) ?: parseEvening(text) ?: parseThum(text) ?:
    parseDtee(text) ?: parseMong(text) ?: parseDigital(text)

  private fun parseNoon(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = TIME_NOON_REGEX.find(text) ?: return null
    val hour = if (m.groupValues[1] == "เที่ยงคืน") 0 else 12
    val minute = parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4]) ?: return null
    return (hour to minute) to m.range
  }

  private fun parseBai(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = TIME_BAI_REGEX.find(text) ?: return null
    val numStr = m.groupValues[1].takeIf { it.isNotEmpty() }
    val hasMong = "โมง" in m.value
    val minStr = m.groupValues[2].takeIf { it.isNotEmpty() }
    if (numStr == null && !hasMong && minStr == null) return null
    val n = numStr?.let { parseThaiNumber(it) } ?: 1
    val minute = parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4]) ?: return null
    return (12 + n to minute) to m.range
  }

  private fun parseEvening(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = TIME_EVENING_REGEX.find(text) ?: return null
    val n = parseThaiNumber(m.groupValues[1]) ?: return null
    val minute = parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4]) ?: return null
    return (12 + n to minute) to m.range
  }

  private fun parseThum(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = TIME_THUM_REGEX.find(text) ?: return null
    val n = m.groupValues[1].takeIf { it.isNotEmpty() }?.let { parseThaiNumber(it) } ?: 1
    val minute = parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4]) ?: return null
    return ((18 + n) % 24 to minute) to m.range
  }

  private fun parseDtee(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = TIME_DTEE_REGEX.find(text) ?: return null
    val n = parseThaiNumber(m.groupValues[1]) ?: return null
    val minute = parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4]) ?: return null
    return (n to minute) to m.range
  }

  private fun parseMong(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = TIME_MONG_REGEX.find(text) ?: return null
    val n = parseThaiNumber(m.groupValues[1]) ?: return null
    if (n !in 5..12) return null
    val minute = parseMinute(m.groupValues[2], m.groupValues[3], m.groupValues[4]) ?: return null
    return (n to minute) to m.range
  }

  private fun parseDigital(text: String): Pair<Pair<Int, Int>, IntRange>? {
    val m = TIME_DIGITAL_REGEX.find(text) ?: return null
    val hour = (m.groupValues[1].takeIf { it.isNotEmpty() } ?: m.groupValues[3]).toInt()
    val minute = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0
    return (hour to minute) to m.range
  }
}
