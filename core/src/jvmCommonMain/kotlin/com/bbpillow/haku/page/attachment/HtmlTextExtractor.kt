package com.bbpillow.haku.page.attachment

import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import kotlin.coroutines.cancellation.CancellationException

/**
 * Extracts readable text from HTML/XHTML attachments.
 * Strips comments, head/script/style/noscript subtrees, converts block tags to newlines
 * and table cells to tabs, decodes HTML entities, and respects declared charsets.
 */
object HtmlTextExtractor : AttachmentTextExtractor {
  private const val CHARSET_SNIFF_BYTES = 2048
  private const val MAX_DECODED_CHARS = 2_000_000
  private const val OUTPUT_STOP_CHARS = AttachmentLimits.MAX_EXTRACTED_CHARS + 1
  private val HTML_MIMES = setOf("text/html", "application/xhtml+xml")
  private val IGNORED_SUBTREE_TAGS = setOf("head", "script", "style", "noscript")
  private val BLOCK_TAGS = setOf(
    "p", "div", "br", "li", "tr",
    "h1", "h2", "h3", "h4", "h5", "h6",
    "blockquote", "section", "article", "header", "footer", "hr",
  )

  private val META_TAG_REGEX = Regex("""<meta\b([^>]*)>""", RegexOption.IGNORE_CASE)
  private val META_CHARSET_REGEX = Regex(
    """(?:^|\s)charset\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>/]+))""",
    RegexOption.IGNORE_CASE,
  )
  private val META_HTTP_EQUIV_CT_REGEX = Regex(
    """(?:^|\s)http-equiv\s*=\s*(?:"content-type"|'content-type'|content-type)(?:\s|/|$)""",
    RegexOption.IGNORE_CASE,
  )
  private val META_CONTENT_CHARSET_REGEX = Regex(
    """(?:^|\s)content\s*=\s*(?:"[^"]*?\bcharset\s*=\s*([^\s;"']+)|'[^']*?\bcharset\s*=\s*([^\s;"']+))""",
    RegexOption.IGNORE_CASE,
  )

  private val NAMED_ENTITIES = mapOf(
    "amp" to "&",
    "lt" to "<",
    "gt" to ">",
    "quot" to "\"",
    "apos" to "'",
    "nbsp" to " ",
    "ndash" to "\u2013",
    "mdash" to "\u2014",
    "hellip" to "\u2026",
  )

  override fun extract(name: String, mime: String, bytes: ByteArray): ExtractResult {
    val cleanMime = mime.substringBefore(';').trim().lowercase()
    val isHtmlExt = name.endsWith(".html", ignoreCase = true) || name.endsWith(".htm", ignoreCase = true)
    if (cleanMime !in HTML_MIMES && !isHtmlExt) return ExtractResult.Unsupported
    if (bytes.size > AttachmentLimits.MAX_BYTES) return ExtractResult.Failed("file too large")

    return try {
      val charset = detectCharset(bytes)
      val (decoded, inputTruncated) = decodeBounded(bytes, charset)
      val cleaned = extractSinglePass(decoded)
      val capped = capText(cleaned)
      if (inputTruncated && !capped.truncated) capped.copy(truncated = true) else capped
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      ExtractResult.Failed("html unreadable: ${e::class.simpleName}")
    }
  }

  private fun decodeBounded(bytes: ByteArray, charset: Charset): Pair<String, Boolean> {
    val sb = StringBuilder(minOf(bytes.size, MAX_DECODED_CHARS))
    val buf = CharArray(8192)
    var inputTruncated = false
    InputStreamReader(ByteArrayInputStream(bytes), charset).use { reader ->
      var firstChunk = true
      while (sb.length < MAX_DECODED_CHARS) {
        val toRead = minOf(buf.size, MAX_DECODED_CHARS - sb.length)
        val n = reader.read(buf, 0, toRead)
        if (n < 0) break
        var start = 0
        if (firstChunk && n > 0 && buf[0] == '\uFEFF') {
          start = 1
        }
        firstChunk = false
        sb.append(buf, start, n - start)
      }
      if (sb.length >= MAX_DECODED_CHARS && reader.read() >= 0) {
        inputTruncated = true
      }
    }
    return sb.toString() to inputTruncated
  }

  private fun detectCharset(bytes: ByteArray): Charset {
    val head = String(bytes, 0, minOf(bytes.size, CHARSET_SNIFF_BYTES), Charsets.ISO_8859_1)
    for (meta in META_TAG_REGEX.findAll(head)) {
      val attrs = meta.groupValues[1]
      val direct = META_CHARSET_REGEX.find(attrs)
      val candidate = when {
        direct != null -> direct.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.trim()
        META_HTTP_EQUIV_CT_REGEX.containsMatchIn(attrs) -> {
          META_CONTENT_CHARSET_REGEX.find(attrs)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.trim()
        }
        else -> null
      }
      if (!candidate.isNullOrEmpty()) {
        val supported = try {
          Charset.isSupported(candidate)
        } catch (_: Exception) {
          false
        }
        if (supported) return Charset.forName(candidate)
      }
    }
    return Charsets.UTF_8
  }

  private fun extractSinglePass(html: String): String {
    val sink = HtmlOutputSink(OUTPUT_STOP_CHARS)
    val unclosedTags = HashSet<String>()
    var noMoreGt = false
    var i = 0
    val n = html.length

    while (i < n && !sink.isFull) {
      val ch = html[i]
      if (isSourceWhitespace(ch)) {
        while (i < n && isSourceWhitespace(html[i])) i++
        sink.onSpace()
        continue
      }
      if (ch == '<') {
        if (html.startsWith("<!--", i)) {
          val end = html.indexOf("-->", i + 4)
          if (end < 0) break
          i = end + 3
          continue
        }
        val ignoredTag = readIgnoredTagName(html, i + 1)
        if (ignoredTag != null) {
          if (noMoreGt) break
          val openEnd = html.indexOf('>', i + 1 + ignoredTag.length)
          if (openEnd < 0) {
            noMoreGt = true
            break
          }
          if (html[openEnd - 1] == '/') {
            i = openEnd + 1
            continue
          }
          if (ignoredTag in unclosedTags) {
            if (ignoredTag == "head") {
              i = openEnd + 1
              continue
            }
            break
          }
          val closeEnd = findClosingTagEnd(html, ignoredTag, openEnd + 1)
          if (closeEnd >= 0) {
            i = closeEnd
            continue
          }
          unclosedTags.add(ignoredTag)
          if (ignoredTag == "head") {
            i = openEnd + 1
            continue
          }
          break
        }
        if (!noMoreGt && i + 1 < n && isTagStartChar(html[i + 1])) {
          val gt = html.indexOf('>', i + 1)
          if (gt < 0) {
            noMoreGt = true
          } else {
            val isClosing = html[i + 1] == '/'
            val nameStart = if (isClosing) i + 2 else i + 1
            var nameEnd = nameStart
            while (nameEnd < gt && html[nameEnd].isLetterOrDigit()) nameEnd++
            when {
              isBlockTag(html, nameStart, nameEnd) -> sink.onNewline()
              !isClosing && isCellTag(html, nameStart, nameEnd) -> sink.onTab()
            }
            i = gt + 1
            continue
          }
        }
        sink.onChar('<')
        i++
        continue
      }
      if (ch == '&') {
        val next = tryDecodeEntity(html, i, sink)
        if (next >= 0) {
          i = next
          continue
        }
      }
      sink.emitChar(ch)
      i++
    }
    return sink.result()
  }

  private fun isSourceWhitespace(ch: Char): Boolean =
    ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r'

  private fun readIgnoredTagName(html: String, start: Int): String? {
    for (tag in IGNORED_SUBTREE_TAGS) {
      val end = start + tag.length
      if (end <= html.length && html.regionMatches(start, tag, 0, tag.length, ignoreCase = true)) {
        if (end == html.length || html[end].isWhitespace() || html[end] == '>' || html[end] == '/') {
          return tag
        }
      }
    }
    return null
  }

  private fun findClosingTagEnd(html: String, tagName: String, fromIndex: Int): Int {
    var search = fromIndex
    val n = html.length
    while (search < n) {
      val idx = html.indexOf("</", search)
      if (idx < 0) return -1
      val nameStart = idx + 2
      val nameEnd = nameStart + tagName.length
      if (nameEnd <= n && html.regionMatches(nameStart, tagName, 0, tagName.length, ignoreCase = true)) {
        if (nameEnd < n && (html[nameEnd] == '>' || html[nameEnd].isWhitespace())) {
          val gt = html.indexOf('>', nameEnd)
          if (gt >= 0) return gt + 1
          return -1
        }
      }
      search = idx + 2
    }
    return -1
  }

  private fun isTagStartChar(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c == '/' || c == '!'

  private fun isBlockTag(html: String, start: Int, end: Int): Boolean {
    val len = end - start
    for (tag in BLOCK_TAGS) {
      if (tag.length == len && html.regionMatches(start, tag, 0, len, ignoreCase = true)) return true
    }
    return false
  }

  private fun isCellTag(html: String, start: Int, end: Int): Boolean =
    end - start == 2 && (html.regionMatches(start, "td", 0, 2, ignoreCase = true) ||
      html.regionMatches(start, "th", 0, 2, ignoreCase = true))

  private fun tryDecodeEntity(html: String, ampIndex: Int, sink: HtmlOutputSink): Int {
    val limit = minOf(html.length, ampIndex + 24)
    var semi = -1
    for (j in ampIndex + 1 until limit) {
      val c = html[j]
      if (c == ';') {
        semi = j
        break
      }
      if (!(c == '#' || c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z')) return -1
    }
    if (semi <= ampIndex + 1) return -1

    if (html[ampIndex + 1] == '#') {
      if (semi == ampIndex + 2) return -1
      val isHex = html[ampIndex + 2] == 'x' || html[ampIndex + 2] == 'X'
      val digitStart = if (isHex) ampIndex + 3 else ampIndex + 2
      if (digitStart >= semi) return -1
      val cp = parseCodePoint(html, digitStart, semi, isHex) ?: return -1
      if (cp <= 0 || !Character.isValidCodePoint(cp) || cp in 0xD800..0xDFFF) return -1
      sink.emitCodePoint(cp)
      return semi + 1
    }

    val len = semi - (ampIndex + 1)
    val replacement = matchNamedEntity(html, ampIndex + 1, len) ?: return -1
    for (ch in replacement) sink.emitChar(ch)
    return semi + 1
  }

  private fun parseCodePoint(html: String, start: Int, end: Int, isHex: Boolean): Int? {
    val radix = if (isHex) 16 else 10
    var acc = 0L
    for (i in start until end) {
      val d = Character.digit(html[i], radix)
      if (d < 0) return null
      acc = acc * radix + d
      if (acc > Character.MAX_CODE_POINT) return null
    }
    return acc.toInt()
  }

  private fun matchNamedEntity(html: String, start: Int, len: Int): String? {
    for ((name, value) in NAMED_ENTITIES) {
      if (name.length == len && html.regionMatches(start, name, 0, len, ignoreCase = true)) {
        return value
      }
    }
    return null
  }

  private class HtmlOutputSink(private val stopChars: Int) {
    private val sb = StringBuilder()
    private var pendingNewlines = 0
    private var pendingTabs = 0
    private var pendingSpace = false
    private var hasContentOnLine = false

    val isFull: Boolean get() = sb.length > stopChars

    fun onSpace() {
      if (hasContentOnLine && pendingTabs == 0) {
        pendingSpace = true
      }
    }

    fun onTab() {
      if (hasContentOnLine) {
        pendingSpace = false
        pendingTabs++
      }
    }

    fun onNewline() {
      pendingSpace = false
      pendingTabs = 0
      if (sb.isNotEmpty()) {
        if (hasContentOnLine) {
          pendingNewlines = 1
        } else if (pendingNewlines < 2) {
          pendingNewlines++
        }
      }
      hasContentOnLine = false
    }

    fun emitChar(ch: Char) {
      when (ch) {
        ' ', '\u00A0' -> onSpace()
        '\t' -> onTab()
        '\n', '\r' -> onNewline()
        else -> onChar(ch)
      }
    }

    fun emitCodePoint(cp: Int) {
      if (cp <= 0xFFFF) {
        emitChar(cp.toChar())
      } else {
        val chars = Character.toChars(cp)
        onChar(chars[0])
        if (!isFull) onChar(chars[1])
      }
    }

    fun onChar(ch: Char) {
      if (sb.isNotEmpty() && pendingNewlines > 0) {
        repeat(pendingNewlines) { sb.append('\n') }
        pendingNewlines = 0
      } else if (pendingTabs > 0) {
        repeat(pendingTabs) { sb.append('\t') }
        pendingTabs = 0
        pendingSpace = false
      } else if (pendingSpace) {
        sb.append(' ')
        pendingSpace = false
      }
      sb.append(ch)
      hasContentOnLine = true
    }

    fun result(): String = sb.toString()
  }
}
