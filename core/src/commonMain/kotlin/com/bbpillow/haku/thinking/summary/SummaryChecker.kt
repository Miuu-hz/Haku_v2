package com.bbpillow.haku.thinking.summary

import com.bbpillow.haku.capture.diary.EndingParticle

/** Pure output check (D14/D15, plan 03 section 6.3). Any reason means: do not show the model text. */
object SummaryChecker {
  const val MIN_CHARS = 30
  const val MAX_CHARS = 500
  private const val MIN_THAI_RATIO = 0.7

  private val time = Regex("""\d{1,2}[:.]\d{2}""")
  private val number = Regex("""\d+(?:,\d+)*(?:\.\d+)?%?""")
  private val validGrouping = Regex("""^\d{1,3}(?:,\d{3})+(?:\.\d+)?$""")
  private val latinWord = Regex("""[A-Za-z]+""")
  private val quoted = Regex("[“\"]([^”\"]+)[”\"]")
  private val hidden = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u200B-\\u200F\\u2028-\\u202E\\u2060\\uFEFF]")
  private val thaiNumberPhrase =
    Regex("(หนึ่ง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า|สิบ|ร้อย) ?(ชั่วโมง|นาที|โมง|ทุ่ม|กิโลเมตร|ครั้ง|แห่ง|คน)")
  private val allParticles = listOf("ครับ", "ค่ะ", "คะ")
  private val placeCues = listOf("ออกจาก", "ถึง", "ไปที่", "ไปยัง", "แวะที่", "เดินทางไป")
  // "ยัง": "เดินทางไปยัง…" — the ไปยัง cue right there checks the place itself
  private val cueContinuations = listOf("เวลา", "ช่วง", "ตอน", "จุดหมาย", "ที่หมาย", "แล้ว", "กัน", "ถึง", "ยัง")
  private val blanks = Regex("""\s+""")
  private val nthPlace = Regex(""" แห่งที่ \d+$""")
  private val placeNouns = listOf(
    "ร้านอาหาร", "ร้านกาแฟ", "คาเฟ่", "โรงพยาบาล", "ห้าง", "สนามบิน", "โรงเรียน", "มหาวิทยาลัย", "ตลาด", "โรงแรม",
    "สวนสาธารณะ", "ฟิตเนส", "โรงหนัง", "ธนาคาร", "ร้านสะดวกซื้อ", "สถานี", "วัด", "บริษัท", "ออฟฟิศ",
  )

  /** [minChars]/[maxChars]: evening summaries use the defaults; chat answers may be one short sentence. */
  fun check(
    input: SummaryCheckInput,
    minChars: Int = MIN_CHARS,
    maxChars: Int = MAX_CHARS,
    checkSpokenNumbers: Boolean = true,
  ): SummaryCheckOutput {
    val text = input.text.trim()
    val facts = input.factLines.joinToString("\n")
    val reasons = buildList {
      if (text.length < minChars) add("too-short")
      if (text.length > maxChars) add("too-long")
      if (hidden.containsMatchIn(text)) add("control-chars")
      if (thaiRatio(text) < MIN_THAI_RATIO) add("not-thai")
      addAll(invented(text, facts, checkSpokenNumbers))
      addAll(particle(text, facts, input.style.particle))
    }
    return SummaryCheckOutput(reasons.distinct())
  }

  private fun invented(text: String, facts: String, checkSpokenNumbers: Boolean): List<String> = buildList {
    val ft = arabic(facts)
    val t = arabic(text)
    val ftTimes = time.findAll(ft).filter { isClockTime(ft, it.range) }.toList()
    val knownTimes = ftTimes.map { hhmm(it.value) }.toSet()

    val ftColonRanges = ftTimes.filter { ':' in it.value }.map { it.range }
    val knownNumbers = buildSet {
      for (m in number.findAll(ft)) {
        if (ftColonRanges.any { m.range.first >= it.first && m.range.last <= it.last }) continue
        val norm = normalizeNumber(m.value)
        add(norm)
        if (norm.endsWith('%')) add(norm.dropLast(1))
      }
    }

    val tTimes = time.findAll(t).filter { isClockTime(t, it.range) }.toList()
    val knownTimeRanges = mutableListOf<IntRange>()
    var hasInventedTime = false
    for (m in tTimes) {
      val hhmmVal = hhmm(m.value)
      when {
        hhmmVal in knownTimes -> knownTimeRanges += m.range
        '.' in m.value && normalizeNumber(m.value) in knownNumbers -> Unit
        else -> hasInventedTime = true
      }
    }
    if (hasInventedTime) add("invented-time")

    val spokenNumber = checkSpokenNumbers && thaiNumberPhrase.findAll(text).any { it.value.replace(" ", "") !in facts.replace(" ", "") }
    val hasInventedNumber = number.findAll(t).any { m ->
      val isKnownTimeSpan = knownTimeRanges.any { m.range.first >= it.first && m.range.last <= it.last }
      !isKnownTimeSpan && normalizeNumber(m.value) !in knownNumbers
    }
    if (hasInventedNumber || spokenNumber) add("invented-number")

    val knownLatin = latinWord.findAll(facts).map { it.value.lowercase() }.toSet()
    if (latinWord.findAll(text).any { it.value.lowercase() !in knownLatin }) add("latin-word")
    if (quoted.findAll(text).any { it.groupValues[1] !in facts }) add("invented-quote")
    if (placeNouns.any { it in text && it !in facts } || cueNamesUnknownPlace(text, facts)) add("invented-place")
  }

  /**
   * After a place cue the text must continue with a place that appears in the facts (or a known non-place word).
   * Compared without spaces: the geocoder writes "ถนน ชื่อ" but Thai prose writes "ถนนชื่อ" (and the reverse).
   */
  private fun cueNamesUnknownPlace(text: String, facts: String): Boolean {
    val known = knownPlaces(facts).map { it.replace(blanks, "") }
    return placeCues.any { cue ->
      var from = text.indexOf(cue)
      var bad = false
      while (from >= 0 && !bad) {
        val rest = text.substring(from + cue.length).trimStart(' ', '“', '"').replace(blanks, "")
        bad = rest.isNotEmpty() && !rest.first().isDigit() && known.none { rest.startsWith(it) } && cueContinuations.none { rest.startsWith(it) }
        from = text.indexOf(cue, from + cue.length)
      }
      bad
    }
  }

  /** Place names as DiaryTemplates wrote them (after ออกจาก / ถึง, up to a duration or line end), plus quoted titles. */
  internal fun knownPlaces(facts: String): Set<String> = buildSet {
    Regex("(?:ออกจาก|ถึง)(.+?)(?: ใช้เวลา| อยู่|$)", RegexOption.MULTILINE).findAll(facts)
      .forEach { add(stripParticle(it.groupValues[1])) }
    toList().forEach { add(it.removePrefix("ที่")) } // "ไปที่ทำงาน" reads as cue ไปที่ + ทำงาน
    toList().forEach { add(it.replace(nthPlace, "")) } // "ถนน ก แห่งที่ 2" may be told as just "ถนนก"
    quoted.findAll(facts).forEach { add(it.groupValues[1]) }
  }.filter { it.isNotBlank() }.toSet()

  private fun particle(text: String, facts: String, want: EndingParticle): List<String> {
    val allowed = when (want) {
      EndingParticle.NONE -> emptySet()
      EndingParticle.KRAP -> setOf("ครับ")
      EndingParticle.KA -> setOf("ค่ะ", "คะ")
    }
    val stray = allParticles.any { it !in allowed && it in text && it !in facts }
    if (want == EndingParticle.NONE) return if (stray) listOf("unexpected-particle") else emptyList()
    val clean = text.trimEnd(' ', '.', '!', '\n', '…', '?', '？')
    val expected = want.formFor(text)
    return buildList {
      if (!clean.endsWith(expected)) add("missing-particle")
      if (stray) add("wrong-particle")
    }
  }

  private fun stripParticle(s: String) = allParticles.fold(s) { acc, p -> acc.removeSuffix(p) }.trim()

  internal fun hhmm(s: String): String {
    val (h, m) = s.split(':', '.')
    return "${h.toInt()}:$m"
  }

  private fun thaiRatio(text: String): Double {
    val letters = text.filter { it.isLetter() }
    if (letters.isEmpty()) return 0.0
    return letters.count { it in '฀'..'๿' }.toDouble() / letters.length
  }

  private fun isClockTime(s: String, range: IntRange): Boolean {
    val prev = s.getOrNull(range.first - 1)
    if (prev != null && (prev.isDigit() || prev == ',' || prev == '.')) return false
    val next = s.getOrNull(range.last + 1)
    if (next != null && (next.isDigit() || next == '%')) return false
    if (next == '.' && s.getOrNull(range.last + 2)?.isDigit() == true) return false
    val token = s.substring(range.first, range.last + 1)
    val sep = token.indexOfFirst { it == ':' || it == '.' }
    val h = token.substring(0, sep).toIntOrNull() ?: return false
    val m = token.substring(sep + 1).toIntOrNull() ?: return false
    return h in 0..23 && m in 0..59
  }

  private fun normalizeNumber(token: String): String {
    val hasPercent = token.endsWith('%')
    val rawBody = if (hasPercent) token.dropLast(1) else token
    val body = if (',' in rawBody && validGrouping.matches(rawBody)) rawBody.replace(",", "") else rawBody
    val dot = body.indexOf('.')
    val intPart = if (dot >= 0) body.substring(0, dot) else body
    val decPart = if (dot >= 0) body.substring(dot) else ""
    val cleanInt = intPart.trimStart('0').ifEmpty { "0" }
    return cleanInt + decPart + if (hasPercent) "%" else ""
  }

  internal fun arabic(s: String) = s.map { if (it in '๐'..'๙') '0' + (it - '๐') else it }.joinToString("")
}
