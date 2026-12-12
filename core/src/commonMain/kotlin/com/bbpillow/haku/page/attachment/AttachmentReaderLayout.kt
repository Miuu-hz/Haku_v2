package com.bbpillow.haku.page.attachment

data class ReaderParagraph(
  val index: Int,
  val text: String,
  val charStart: Int,
  val charEnd: Int,
  val highlightStart: Int? = null,
  val highlightEnd: Int? = null,
) {
  val isHighlighted: Boolean get() = highlightStart != null && highlightEnd != null && highlightEnd > highlightStart
}

data class ReaderDocumentOutput(
  val paragraphs: List<ReaderParagraph>,
  val firstHighlightedIndex: Int?,
)

object AttachmentReaderLayout {
  const val DEFAULT_MAX_PARAGRAPH_CHARS = 2_000

  /** Resolves highlight UTF-16 range in [fullText]; handles section-relative .md offsets via [chunkText]. */
  fun resolveRange(fullText: String, charStart: Int, charEnd: Int, chunkText: String? = null): IntRange? {
    if (fullText.isEmpty()) return null
    val targetStart = charStart.coerceIn(0, fullText.length)
    val needle = chunkText?.takeIf { it.isNotEmpty() }
    if (needle != null) {
      if (charStart in 0..fullText.length && charEnd in charStart..fullText.length) {
        val slice = fullText.substring(charStart, charEnd)
        if (slice == needle || normalizeNewlines(slice) == normalizeNewlines(needle)) {
          return if (charEnd > charStart) charStart until charEnd else null
        }
      }
      val exactIdx = findNearestIndex(fullText, needle, targetStart)
      if (exactIdx >= 0) {
        return exactIdx until (exactIdx + needle.length)
      }
      findNormalizedRange(fullText, needle, targetStart)?.let { return it }
    }
    val clampedEnd = charEnd.coerceIn(targetStart, fullText.length)
    return if (clampedEnd > targetStart) targetStart until clampedEnd else null
  }

  /** Splits [fullText] into LazyColumn-safe paragraphs (<= [maxParagraphChars] each) with relative highlight spans. */
  fun splitParagraphs(
    fullText: String,
    highlightRange: IntRange? = null,
    maxParagraphChars: Int = DEFAULT_MAX_PARAGRAPH_CHARS,
  ): ReaderDocumentOutput {
    if (fullText.isEmpty()) return ReaderDocumentOutput(emptyList(), null)
    val limit = maxParagraphChars.coerceAtLeast(1)
    val validHighlight = highlightRange?.takeIf { !it.isEmpty() && it.last >= 0 && it.first < fullText.length }
    val hlStart = validHighlight?.first?.coerceAtLeast(0)
    val hlEnd = validHighlight?.let { (it.last + 1).coerceAtMost(fullText.length) }

    val paragraphs = mutableListOf<ReaderParagraph>()
    var pos = 0
    var index = 0
    while (pos < fullText.length) {
      val end = nextBreak(fullText, pos, limit)
      var pHlStart: Int? = null
      var pHlEnd: Int? = null
      if (hlStart != null && hlEnd != null) {
        val oStart = maxOf(pos, hlStart)
        val oEnd = minOf(end, hlEnd)
        if (oEnd > oStart) {
          pHlStart = oStart - pos
          pHlEnd = oEnd - pos
        }
      }
      paragraphs += ReaderParagraph(
        index = index++,
        text = fullText.substring(pos, end),
        charStart = pos,
        charEnd = end,
        highlightStart = pHlStart,
        highlightEnd = pHlEnd,
      )
      pos = end
    }
    val firstHighlighted = paragraphs.indexOfFirst { it.isHighlighted }.takeIf { it >= 0 }
    return ReaderDocumentOutput(paragraphs, firstHighlighted)
  }

  private fun nextBreak(text: String, start: Int, limit: Int): Int {
    val maxEnd = (start + limit).coerceAtMost(text.length)
    var i = start
    while (i < maxEnd) {
      if (text[i] == '\n') {
        var end = i + 1
        while (end < maxEnd && (text[end] == '\n' || (text[end] == '\r' && end + 1 < maxEnd && text[end + 1] == '\n'))) {
          end += if (text[end] == '\r') 2 else 1
        }
        return end
      }
      i++
    }
    if (maxEnd == text.length) return maxEnd
    val half = start + limit / 2
    for (j in maxEnd - 1 downTo half) {
      if (text[j] == ' ' || text[j] == '\t') {
        return j + 1
      }
    }
    var end = maxEnd
    if (end > start + 1 && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) {
      end--
    } else if (end > start + 1 && text[end - 1] == '\r' && text[end] == '\n') {
      end--
    }
    return end
  }

  private fun findNearestIndex(haystack: String, needle: String, target: Int): Int {
    var idx = haystack.indexOf(needle)
    if (idx < 0) return -1
    var best = idx
    var bestDist = kotlin.math.abs(idx - target)
    while (true) {
      idx = haystack.indexOf(needle, idx + 1)
      if (idx < 0) break
      val dist = kotlin.math.abs(idx - target)
      if (dist < bestDist) {
        best = idx
        bestDist = dist
      }
    }
    return best
  }

  private fun normalizeNewlines(s: String): String =
    if ('\r' in s) s.replace("\r\n", "\n") else s

  private fun findNormalizedRange(fullText: String, needle: String, targetStart: Int): IntRange? {
    val normNeedle = normalizeNewlines(needle)
    if (normNeedle.isEmpty()) return null
    val normFull = StringBuilder(fullText.length)
    val mapToOrig = IntArray(fullText.length + 1)
    var i = 0
    while (i < fullText.length) {
      if (fullText[i] == '\r' && i + 1 < fullText.length && fullText[i + 1] == '\n') {
        mapToOrig[normFull.length] = i
        normFull.append('\n')
        i += 2
      } else {
        mapToOrig[normFull.length] = i
        normFull.append(fullText[i])
        i += 1
      }
    }
    mapToOrig[normFull.length] = fullText.length
    val normStr = normFull.toString()
    var matchStart = normStr.indexOf(normNeedle)
    if (matchStart < 0) return null
    var bestStart = matchStart
    var bestDist = kotlin.math.abs(mapToOrig[matchStart] - targetStart)
    while (true) {
      matchStart = normStr.indexOf(normNeedle, matchStart + 1)
      if (matchStart < 0) break
      val dist = kotlin.math.abs(mapToOrig[matchStart] - targetStart)
      if (dist < bestDist) {
        bestStart = matchStart
        bestDist = dist
      }
    }
    val origStart = mapToOrig[bestStart]
    val origEnd = mapToOrig[bestStart + normNeedle.length]
    return if (origEnd > origStart) origStart until origEnd else null
  }
}
