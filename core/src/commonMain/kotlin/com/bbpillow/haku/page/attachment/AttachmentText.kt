package com.bbpillow.haku.page.attachment

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType

/** Result of pulling text out of an attachment. Extractors never throw: failures come back as [Failed]. */
sealed interface ExtractResult {
  /** [text] is already cut to [AttachmentLimits.MAX_EXTRACTED_CHARS]; [truncated] says whether it was cut. */
  data class Text(val text: String, val truncated: Boolean = false) : ExtractResult
  /** This extractor does not handle the file type (the composite tries the next one). */
  data object Unsupported : ExtractResult
  /** The type matched but the file could not be read (malformed zip, bomb, ...). */
  data class Failed(val reason: String) : ExtractResult
}

/** mime/extension -> text. PDF is a plug-in slot: the Android side adds a PdfBox extractor to the list. */
fun interface AttachmentTextExtractor {
  fun extract(name: String, mime: String, bytes: ByteArray): ExtractResult
}

object AttachmentLimits {
  /** Upper bound for one attachment (stored bytes). */
  const val MAX_BYTES = 20 * 1024 * 1024
  /** Extracted text per attachment is cut here (about 200 pages of plain text). */
  const val MAX_EXTRACTED_CHARS = 200_000
  /** Per attachment, how much text the search index takes (~100 records of 600 chars). ponytail: words past it are not searchable. */
  const val MAX_INDEXED_CHARS = 60_000
  /** Per attachment, how much text goes into an AI prompt; the caller's token budget cuts further. */
  const val MAX_PROMPT_CHARS = 20_000
}

/** Tries [extractors] in order; the first one that does not answer [ExtractResult.Unsupported] wins. */
class CompositeTextExtractor(private val extractors: List<AttachmentTextExtractor>) : AttachmentTextExtractor {
  override fun extract(name: String, mime: String, bytes: ByteArray): ExtractResult {
    for (e in extractors) {
      val r = try {
        e.extract(name, mime, bytes)
      } catch (t: Throwable) {
        if (t is kotlin.coroutines.cancellation.CancellationException) throw t
        ExtractResult.Failed("extractor error: ${t::class.simpleName}")
      }
      if (r !is ExtractResult.Unsupported) return r
    }
    return ExtractResult.Unsupported
  }
}

/** TXT / MD / CSV as UTF-8. */
object PlainTextExtractor : AttachmentTextExtractor {
  private val EXT = setOf("txt", "md", "markdown", "csv")

  override fun extract(name: String, mime: String, bytes: ByteArray): ExtractResult {
    if (!(mime.startsWith("text/") || name.substringAfterLast('.', "").lowercase() in EXT)) return ExtractResult.Unsupported
    val text = bytes.decodeToString().removePrefix("\uFEFF")
    return capText(text)
  }
}

fun capText(text: String, max: Int = AttachmentLimits.MAX_EXTRACTED_CHARS): ExtractResult.Text {
  if (text.length <= max) return ExtractResult.Text(text.trim())
  val cut = if (text[max - 1].isHighSurrogate()) max - 1 else max
  return ExtractResult.Text(text.substring(0, cut).trim(), truncated = true)
}

/** Attachment metadata kept in [BlockRecord.props] of an IMAGE or FILE block. */
private val MARKDOWN_MIMES = setOf("text/markdown", "text/x-markdown")

/** Haku opens Markdown itself; every other file type is handed to another app. */
val AttachmentMeta.isMarkdown: Boolean
  get() = name.endsWith(".md", ignoreCase = true) ||
    name.endsWith(".markdown", ignoreCase = true) ||
    mime.substringBefore(';').trim().lowercase() in MARKDOWN_MIMES

data class AttachmentMeta(
  val attachmentId: String,
  val name: String,
  val mime: String,
  val sizeBytes: Long,
  val caption: String? = null,
) {
  fun encode(): String = buildString {
    append("{\"attachmentId\":\"").append(esc(attachmentId)).append("\",\"name\":\"").append(esc(name))
    append("\",\"mime\":\"").append(esc(mime)).append("\",\"sizeBytes\":").append(sizeBytes)
    caption?.let { append(",\"caption\":\"").append(esc(it)).append('"') }
    append('}')
  }

  companion object {
    private fun str(key: String) = Regex(""""$key":"((?:[^"\\]|\\.)*)"""")
    private val ID = str("attachmentId")
    private val NAME = str("name")
    private val MIME = str("mime")
    private val CAPTION = str("caption")
    private val SIZE = Regex(""""sizeBytes":(\d+)""")

    /** Null when [props] has no attachmentId (not an attachment block). */
    fun decode(props: String): AttachmentMeta? {
      val id = ID.find(props)?.groupValues?.get(1)?.let(::unesc)?.takeIf { it.isNotBlank() } ?: return null
      return AttachmentMeta(
        attachmentId = id,
        name = NAME.find(props)?.groupValues?.get(1)?.let(::unesc).orEmpty(),
        mime = MIME.find(props)?.groupValues?.get(1)?.let(::unesc).orEmpty(),
        sizeBytes = SIZE.find(props)?.groupValues?.get(1)?.toLongOrNull() ?: 0L,
        caption = CAPTION.find(props)?.groupValues?.get(1)?.let(::unesc),
      )
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    private fun unesc(s: String): String = buildString {
      var i = 0
      while (i < s.length) {
        val c = s[i]
        if (c == '\\' && i + 1 < s.length) {
          append(
            when (val n = s[i + 1]) {
              'n' -> '\n'
              'r' -> '\r'
              't' -> '\t'
              else -> n
            },
          )
          i += 2
        } else {
          append(c)
          i++
        }
      }
    }
  }
}

val BlockRecord.isAttachment: Boolean get() = type == BlockType.IMAGE || type == BlockType.FILE

/** The metadata of an IMAGE/FILE block, or null for other blocks and broken props. */
fun BlockRecord.attachmentMeta(): AttachmentMeta? = if (isAttachment) AttachmentMeta.decode(props) else null

/** One attachment, ready for export or a prompt. [text] is null when none could be extracted. */
data class PageAttachmentText(val meta: AttachmentMeta, val text: String?)

/** The attachment blocks of [blocks] with their extracted text from [store] (cut to [maxChars] each). */
fun attachmentTexts(blocks: List<BlockRecord>, store: AttachmentStore?, maxChars: Int): List<PageAttachmentText> =
  blocks.mapNotNull { b ->
    val meta = b.attachmentMeta() ?: return@mapNotNull null
    val text = store?.text(b.pageId, meta.attachmentId)?.let { if (it.length > maxChars) it.take(if (it[maxChars - 1].isHighSurrogate()) maxChars - 1 else maxChars) else it }
    PageAttachmentText(meta, text)
  }

/** Markdown appendix for prompts: `--- ไฟล์แนบ: name ---` + text for every attachment that has text. Empty when none. */
fun attachmentPromptAppendix(blocks: List<BlockRecord>, store: AttachmentStore?): String =
  attachmentTexts(blocks, store, AttachmentLimits.MAX_PROMPT_CHARS)
    .filter { !it.text.isNullOrBlank() }
    .joinToString("") { "\n\n--- ไฟล์แนบ: ${it.meta.name} ---\n${it.text}" }
