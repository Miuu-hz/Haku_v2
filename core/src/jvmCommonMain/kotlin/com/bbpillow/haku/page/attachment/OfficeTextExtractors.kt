package com.bbpillow.haku.page.attachment

import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/** HTML, PlainText, DOCX, XLSX, and DOC extractors. Untrusted XML input: DOCTYPE banned (XXE), zip entries size-capped (zip bombs). */
object OfficeTextExtractors {
  private const val MAX_ENTRY_BYTES = 30 * 1024 * 1024
  private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
  private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

  private fun cleanMime(mime: String): String = mime.substringBefore(';').trim().lowercase()

  /** HTML (before PlainText) + PlainText + DOCX + XLSX + DOC, then [extra] (e.g. the Android PDF extractor). */
  fun defaults(extra: List<AttachmentTextExtractor> = emptyList()): AttachmentTextExtractor =
    CompositeTextExtractor(listOf(HtmlTextExtractor, PlainTextExtractor, docx, xlsx, DocTextExtractor) + extra)

  val docx = AttachmentTextExtractor { name, mime, bytes ->
    if (cleanMime(mime) != DOCX_MIME && !name.endsWith(".docx", true)) return@AttachmentTextExtractor ExtractResult.Unsupported
    guarded { capText(parse(readEntries(bytes) { it == "word/document.xml" }["word/document.xml"] ?: error("no document.xml"), DocxHandler())) }
  }

  val xlsx = AttachmentTextExtractor { name, mime, bytes ->
    if (cleanMime(mime) != XLSX_MIME && !name.endsWith(".xlsx", true)) return@AttachmentTextExtractor ExtractResult.Unsupported
    guarded {
      val entries = readEntries(bytes) { it == "xl/sharedStrings.xml" || (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml")) }
      val shared = entries["xl/sharedStrings.xml"]?.let { parse(it, SharedStringsHandler()) } ?: emptyList()
      val sheets = entries.keys.filter { it != "xl/sharedStrings.xml" }.sortedWith(compareBy({ it.length }, { it }))
      require(sheets.isNotEmpty()) { "no sheets" }
      capText(sheets.joinToString("\n") { parse(entries.getValue(it), SheetHandler(shared)) })
    }
  }

  private fun guarded(block: () -> ExtractResult): ExtractResult = try {
    block()
  } catch (e: CapReached) {
    capText(e.text, AttachmentLimits.MAX_EXTRACTED_CHARS).copy(truncated = true)
  } catch (e: Exception) {
    ExtractResult.Failed("unreadable: ${e::class.simpleName}")
  }

  /** Reads the wanted entries fully; throws when one inflates past [MAX_ENTRY_BYTES]. */
  private fun readEntries(bytes: ByteArray, wanted: (String) -> Boolean): Map<String, ByteArray> {
    val out = linkedMapOf<String, ByteArray>()
    var total = 0L
    ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
      while (true) {
        val e = zin.nextEntry ?: break
        if (e.isDirectory || !wanted(e.name)) continue
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
          val n = zin.read(chunk)
          if (n < 0) break
          total += n
          if (total > MAX_ENTRY_BYTES) error("zip too large")
          buf.write(chunk, 0, n)
        }
        out[e.name] = buf.toByteArray()
      }
    }
    require(out.isNotEmpty()) { "no entries" }
    return out
  }

  private fun <H, R> parse(xml: ByteArray, handler: H): R where H : DefaultHandler, H : Output<R> {
    rejectDoctype(xml)
    val f = SAXParserFactory.newInstance().apply {
      isNamespaceAware = true
      trySetFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
      trySetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
      trySetFeature("http://xml.org/sax/features/external-general-entities", false)
      trySetFeature("http://xml.org/sax/features/external-parameter-entities", false)
    }
    f.newSAXParser().parse(InputSource(ByteArrayInputStream(xml)), handler)
    return handler.result()
  }

  private fun detectXmlPrologCharset(xml: ByteArray): Pair<Charset, Int> {
    val n = xml.size
    fun b(i: Int): Int = xml[i].toInt() and 0xFF
    if (n >= 4) {
      val b0 = b(0)
      val b1 = b(1)
      val b2 = b(2)
      val b3 = b(3)
      if ((b0 == 0x00 && b1 == 0x00 && b2 == 0xFE && b3 == 0xFF) ||
        (b0 == 0x00 && b1 == 0x00 && b2 == 0x00 && b3 == 0x3C)
      ) {
        return Charset.forName("UTF-32BE") to 0
      }
      if ((b0 == 0xFF && b1 == 0xFE && b2 == 0x00 && b3 == 0x00) ||
        (b0 == 0x3C && b1 == 0x00 && b2 == 0x00 && b3 == 0x00)
      ) {
        return Charset.forName("UTF-32LE") to 0
      }
    }
    if (n >= 2) {
      val b0 = b(0)
      val b1 = b(1)
      if ((b0 == 0xFE && b1 == 0xFF) || (b0 == 0x00 && b1 == 0x3C)) {
        return Charsets.UTF_16BE to 0
      }
      if ((b0 == 0xFF && b1 == 0xFE) || (b0 == 0x3C && b1 == 0x00)) {
        return Charsets.UTF_16LE to 0
      }
    }
    if (n >= 3 && b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) {
      return Charsets.ISO_8859_1 to 3
    }
    return Charsets.ISO_8859_1 to 0
  }

  private fun rejectDoctype(xml: ByteArray) {
    val (charset, offset) = detectXmlPrologCharset(xml)
    BufferedReader(InputStreamReader(ByteArrayInputStream(xml, offset, xml.size - offset), charset)).use { reader ->
      while (true) {
        var ch = reader.read()
        while (ch >= 0 && (ch == 0xFEFF || ch == ' '.code || ch == '\t'.code || ch == '\n'.code || ch == '\r'.code)) {
          ch = reader.read()
        }
        if (ch < 0 || ch != '<'.code) return

        val c1 = reader.read()
        when (c1) {
          -1 -> return
          '?'.code -> {
            var prev = -1
            while (true) {
              val c = reader.read()
              if (c < 0) return
              if (prev == '?'.code && c == '>'.code) break
              prev = c
            }
          }
          '!'.code -> {
            val c2 = reader.read()
            if (c2 == '-'.code && reader.read() == '-'.code) {
              var p2 = -1
              var p1 = -1
              while (true) {
                val c = reader.read()
                if (c < 0) return
                if (p2 == '-'.code && p1 == '-'.code && c == '>'.code) break
                p2 = p1
                p1 = c
              }
            } else {
              throw IllegalArgumentException("DOCTYPE disallowed")
            }
          }
          else -> return
        }
      }
    }
  }

  private fun SAXParserFactory.trySetFeature(name: String, value: Boolean) {
    try {
      setFeature(name, value)
    } catch (_: Exception) {
      // Android's XML parser may not recognize Xerces-specific features; rejectDoctype guards XXE independently.
    }
  }

  private interface Output<R> { fun result(): R }

  /** Thrown by a handler once it holds more than the cap, to stop reading a huge document early. */
  private class CapReached(val text: String) : RuntimeException(null, null, false, false)

  private abstract class CappedHandler : DefaultHandler() {
    protected val sb = StringBuilder()
    protected fun checkCap() {
      if (sb.length > AttachmentLimits.MAX_EXTRACTED_CHARS) throw CapReached(sb.toString())
    }
  }

  /** `w:t` text, newline after each `w:p`, tab for `w:tab`, newline for `w:br`. */
  private class DocxHandler : CappedHandler(), Output<String> {
    private var inT = false
    override fun startElement(uri: String?, local: String, q: String?, a: Attributes?) {
      when (local) {
        "t" -> inT = true
        "tab" -> sb.append('\t')
        "br" -> sb.append('\n')
      }
    }
    override fun endElement(uri: String?, local: String, q: String?) {
      when (local) {
        "t" -> inT = false
        "p" -> sb.append('\n')
      }
      checkCap()
    }
    override fun characters(ch: CharArray, start: Int, length: Int) {
      if (inT) sb.append(ch, start, length)
    }
    override fun result() = sb.toString()
  }

  /** One string per `<si>`; rich-text runs are concatenated. */
  private class SharedStringsHandler : DefaultHandler(), Output<List<String>> {
    private val items = mutableListOf<String>()
    private val cur = StringBuilder()
    private var inT = false
    override fun startElement(uri: String?, local: String, q: String?, a: Attributes?) {
      if (local == "si") cur.clear() else if (local == "t") inT = true
    }
    override fun endElement(uri: String?, local: String, q: String?) {
      if (local == "t") inT = false else if (local == "si") items += cur.toString()
    }
    override fun characters(ch: CharArray, start: Int, length: Int) {
      if (inT) cur.append(ch, start, length)
    }
    override fun result() = items
  }

  /**
   * One line per `<row>`, non-empty cells joined by tabs.
   * ponytail: empty cells are skipped, not padded (column position is lost); parse `r="B2"` refs if that matters.
   */
  private class SheetHandler(private val shared: List<String>) : CappedHandler(), Output<String> {
    private val row = mutableListOf<String>()
    private var type: String? = null
    private val cell = StringBuilder()
    private var inV = false
    private var inT = false
    override fun startElement(uri: String?, local: String, q: String?, a: Attributes?) {
      when (local) {
        "row" -> row.clear()
        "c" -> { type = a?.getValue("t"); cell.clear() }
        "v" -> inV = true
        "t" -> inT = true
      }
    }
    override fun endElement(uri: String?, local: String, q: String?) {
      when (local) {
        "v" -> inV = false
        "t" -> inT = false
        "c" -> {
          val v = if (type == "s") cell.toString().trim().toIntOrNull()?.let(shared::getOrNull).orEmpty() else cell.toString()
          if (v.isNotEmpty()) row += v
        }
        "row" -> { sb.append(row.joinToString("\t")).append('\n'); checkCap() }
      }
    }
    override fun characters(ch: CharArray, start: Int, length: Int) {
      if (inV || inT) cell.append(ch, start, length)
    }
    override fun result() = sb.toString()
  }
}
