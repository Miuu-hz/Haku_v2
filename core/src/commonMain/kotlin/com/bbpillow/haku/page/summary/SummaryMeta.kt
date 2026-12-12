package com.bbpillow.haku.page.summary

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.attachment.attachmentMeta

/** Who wrote a summary's text. Only [E2B] exists today; the other two are the big AI (plan M3/M4). */
enum class SummaryWriter { E2B, EXTERNAL, DESKTOP }

/** [PENDING] = no text yet, waiting for a writer. [STALE] = a source changed since the text was written. */
enum class SummaryStatus { FRESH, STALE, PENDING }

/** A page a summary was written from, and that page's [PageFingerprint] at that time. */
data class SummarySource(val pageId: String, val fingerprint: String)

/**
 * Everything about a summary except its text, kept in the HAKU_SUMMARY block's `props`.
 * [scope] = the page id (page summary) or the category id (category summary). [generatedText] is what the writer
 * produced; a block whose text differs from it was edited by the user.
 */
data class SummaryMeta(
  val scope: String,
  val writer: SummaryWriter,
  val status: SummaryStatus,
  val generatedText: String,
  val sources: List<SummarySource>,
) {
  fun encode(): String = buildString {
    append("{\"scope\":").append(Json.str(scope))
    append(",\"writer\":").append(Json.str(writer.name))
    append(",\"status\":").append(Json.str(status.name))
    append(",\"generatedText\":").append(Json.str(generatedText))
    append(",\"sources\":").append(encodeSources(sources))
    append('}')
  }

  companion object {
    /** Null when [props] is not a summary's metadata (a hand-made HAKU_SUMMARY block, or unreadable). */
    fun decode(props: String): SummaryMeta? {
      val o = Json.parse(props) as? Map<*, *> ?: return null
      return SummaryMeta(
        scope = o["scope"] as? String ?: return null,
        writer = SummaryWriter.entries.firstOrNull { it.name == o["writer"] } ?: return null,
        status = SummaryStatus.entries.firstOrNull { it.name == o["status"] } ?: return null,
        generatedText = o["generatedText"] as? String ?: "",
        sources = decodeSources(o["sources"]),
      )
    }

    internal fun encodeSources(sources: List<SummarySource>): String =
      sources.joinToString(",", "[", "]") { "{\"pageId\":${Json.str(it.pageId)},\"fingerprint\":${Json.str(it.fingerprint)}}" }

    internal fun decodeSources(raw: Any?): List<SummarySource> =
      (raw as? List<*>).orEmpty().mapNotNull { e ->
        val m = e as? Map<*, *> ?: return@mapNotNull null
        SummarySource(m["pageId"] as? String ?: return@mapNotNull null, m["fingerprint"] as? String ?: return@mapNotNull null)
      }
  }
}

/** The draft a HAKU_PROPOSAL block carries when it proposes new text for the user-edited summary block [forBlockId]. */
data class SummaryDraftMeta(val forBlockId: String, val scope: String, val writer: SummaryWriter, val sources: List<SummarySource>) {
  fun encode(): String = "{\"kind\":\"summaryDraft\",\"for\":${Json.str(forBlockId)},\"scope\":${Json.str(scope)}," +
    "\"writer\":${Json.str(writer.name)},\"sources\":${SummaryMeta.encodeSources(sources)}}"

  companion object {
    fun decode(props: String): SummaryDraftMeta? {
      val o = Json.parse(props) as? Map<*, *> ?: return null
      if (o["kind"] != "summaryDraft") return null
      return SummaryDraftMeta(
        forBlockId = o["for"] as? String ?: return null,
        scope = o["scope"] as? String ?: return null,
        writer = SummaryWriter.entries.firstOrNull { it.name == o["writer"] } ?: return null,
        sources = SummaryMeta.decodeSources(o["sources"]),
      )
    }
  }
}

/** Stable content hash of a page, ignoring what Haku itself writes (summary and proposal blocks) and every timestamp. */
object PageFingerprint {
  fun of(page: PageRecord, blocks: List<BlockRecord>): String {
    var h = FNV_OFFSET
    fun mix(s: String) {
      for (c in s) { h = (h xor c.code.toLong()) * FNV_PRIME }
      h = (h xor SEP) * FNV_PRIME
    }
    mix(page.title)
    for (b in blocks) {
      if (b.type == BlockType.HAKU_SUMMARY || b.type == BlockType.HAKU_PROPOSAL) continue
      mix("${b.type.name}|${b.text}|${b.checked}|${b.attachmentMeta()?.attachmentId.orEmpty()}")
    }
    return h.toULong().toString(16)
  }

  private const val FNV_OFFSET = -3750763034362895579L // 0xcbf29ce484222325
  private const val FNV_PRIME = 1099511628211L
  private const val SEP = 0x1FL
}

/** Minimal JSON for summary props (core has no JSON library): objects, arrays, strings only. */
internal object Json {
  fun str(s: String): String = buildString {
    append('"')
    for (c in s) when {
      c == '"' -> append("\\\"")
      c == '\\' -> append("\\\\")
      c == '\n' -> append("\\n")
      c == '\r' -> append("\\r")
      c == '\t' -> append("\\t")
      c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
      else -> append(c)
    }
    append('"')
  }

  /** Map / List / String, or null for anything malformed or any other value type. */
  fun parse(text: String): Any? {
    val p = Parser(text)
    return runCatching { p.value().also { p.end() } }.getOrNull()
  }

  private class Parser(val s: String) {
    var i = 0
    fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
    fun end() { ws(); require(i == s.length) }
    fun value(): Any? {
      ws()
      return when (s[i]) {
        '{' -> obj()
        '[' -> arr()
        '"' -> string()
        else -> error("unsupported")
      }
    }
    fun obj(): Map<String, Any?> {
      val out = mutableMapOf<String, Any?>()
      i++; ws()
      if (s[i] == '}') { i++; return out }
      while (true) {
        ws(); val k = string(); ws(); require(s[i++] == ':')
        out[k] = value(); ws()
        val sep = s[i++]
        if (sep == '}') return out
        require(sep == ',')
      }
    }
    fun arr(): List<Any?> {
      val out = mutableListOf<Any?>()
      i++; ws()
      if (s[i] == ']') { i++; return out }
      while (true) {
        out += value(); ws()
        val sep = s[i++]
        if (sep == ']') return out
        require(sep == ',')
      }
    }
    fun string(): String {
      require(s[i++] == '"')
      val sb = StringBuilder()
      while (s[i] != '"') {
        val c = s[i++]
        if (c != '\\') { sb.append(c); continue }
        when (val e = s[i++]) {
          'n' -> sb.append('\n')
          'r' -> sb.append('\r')
          't' -> sb.append('\t')
          'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
          else -> sb.append(e)
        }
      }
      i++
      return sb.toString()
    }
  }
}
