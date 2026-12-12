package com.bbpillow.haku.page.attachment

object AttachmentFileName {
  const val FALLBACK_NAME = "attachment.bin"
  const val MAX_LENGTH = 100

  /**
   * Strips path separators, ISO control chars, Unicode Cf format chars (incl. U+202E bidi overrides),
   * and `..` traversal sequences; caps length to [maxLength] while preserving the file extension.
   */
  fun sanitize(raw: String, maxLength: Int = MAX_LENGTH): String {
    val sep = raw.lastIndexOfAny(charArrayOf('/', '\\'))
    val leaf = if (sep >= 0) raw.substring(sep + 1) else raw
    val filtered = buildString(leaf.length) {
      for (c in leaf) {
        if (c != '/' && c != '\\' && !c.isISOControl() && c.category != CharCategory.FORMAT) {
          append(c)
        }
      }
    }
    var cleaned = filtered
    while (".." in cleaned) {
      cleaned = cleaned.replace("..", "")
    }
    cleaned = cleaned.trim('.', ' ')
    if (cleaned.isEmpty()) return FALLBACK_NAME

    val cap = maxLength.coerceAtLeast(1)
    if (cleaned.length <= cap) return cleaned

    val dot = cleaned.lastIndexOf('.')
    if (dot > 0 && dot < cleaned.lastIndex) {
      val ext = cleaned.substring(dot)
      if (ext.length <= 16 && ext.length < cap) {
        val stemLimit = cap - ext.length
        val stem = truncateSurrogateSafe(cleaned.substring(0, dot), stemLimit).trimEnd('.', ' ')
        if (stem.isNotEmpty()) {
          return stem + ext
        }
      }
    }
    return truncateSurrogateSafe(cleaned, cap).trimEnd('.', ' ').ifEmpty { FALLBACK_NAME }
  }

  private fun truncateSurrogateSafe(s: String, maxLen: Int): String {
    if (s.length <= maxLen) return s
    var cut = maxLen
    if (cut > 0 && s[cut - 1].isHighSurrogate()) {
      cut--
    }
    return s.substring(0, cut)
  }
}
