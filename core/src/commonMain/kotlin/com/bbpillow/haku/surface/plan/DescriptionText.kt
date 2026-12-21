package com.bbpillow.haku.surface.plan

private val HTML_HINT = Regex("""<\s*(html|body|div|p|br|span|font|a|table)\b""", RegexOption.IGNORE_CASE)
private val DROP_BLOCKS = Regex("""<\s*(head|style|script)\b[^>]*>.*?<\s*/\s*\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val LINE_BREAKS = Regex("""<\s*(br|/p|/div|/li|/tr|/h[1-6])\b[^>]*>""", RegexOption.IGNORE_CASE)
private val ANY_TAG = Regex("""<[^>]*>""")
private val NUMERIC_ENTITY = Regex("""&#(x?)([0-9a-fA-F]+);""")
private val NAMED_ENTITIES = mapOf("&nbsp;" to " ", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'", "&amp;" to "&")

/**
 * Calendar descriptions synced from Exchange/Outlook arrive as a whole HTML document.
 * Turns that into readable plain text; plain descriptions pass through unchanged.
 * Returns null when nothing readable is left (e.g. an empty Outlook body).
 */
fun plainDescription(raw: String?): String? {
  if (raw.isNullOrBlank()) return null
  if (!HTML_HINT.containsMatchIn(raw)) return raw.trim()
  // ponytail: regex HTML strip, enough for calendar bodies; use a real parser if rich formatting matters
  var text = DROP_BLOCKS.replace(raw, "")
  text = LINE_BREAKS.replace(text, "\n")
  text = ANY_TAG.replace(text, "")
  text = NUMERIC_ENTITY.replace(text) { m ->
    val code = m.groupValues[2].toIntOrNull(if (m.groupValues[1].isEmpty()) 10 else 16)
    if (code != null && code in 1..0x10FFFF) codePointToString(code) else m.value
  }
  for ((entity, value) in NAMED_ENTITIES) text = text.replace(entity, value, ignoreCase = true)
  val lines = text.lines().map { it.trim() }
  val kept = mutableListOf<String>()
  for (line in lines) if (line.isNotEmpty() || kept.lastOrNull()?.isNotEmpty() == true) kept.add(line)
  val compact = kept.joinToString("\n").trim()
  return compact.ifEmpty { null }
}

private fun codePointToString(code: Int): String =
  if (code < 0x10000) code.toChar().toString()
  else {
    val v = code - 0x10000
    charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
  }
