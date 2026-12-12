package com.bbpillow.haku.platform

import android.content.Context
import com.bbpillow.haku.page.attachment.AttachmentLimits
import com.bbpillow.haku.page.attachment.AttachmentTextExtractor
import com.bbpillow.haku.page.attachment.ExtractResult
import com.bbpillow.haku.page.attachment.capText
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper

/**
 * Text layer of a PDF with PdfBox-Android (Apache-2.0), in memory only (no temp file: it would hold the text unsealed).
 * Never throws: encrypted or damaged files give [ExtractResult.Failed]; a scan without a text layer gives
 * [ExtractResult.Failed] too, reason "no text layer" (OCR is left to Desktop, plan section 12).
 * [context] is only used for PdfBox's one-time resource init.
 */
class PdfTextExtractor(context: Context) : AttachmentTextExtractor {
  private val appContext = context.applicationContext

  override fun extract(name: String, mime: String, bytes: ByteArray): ExtractResult {
    if (mime != PDF_MIME && !name.endsWith(".pdf", ignoreCase = true)) return ExtractResult.Unsupported
    return try {
      init()
      PDDocument.load(bytes.inputStream()).use { doc ->
        // Owner-password-only PDFs (e.g. bank statements) open with the empty password; strip restrictions before extracting.
        if (doc.isEncrypted) doc.setAllSecurityToBeRemoved(true)
        val text = readPages(doc)
        if (text.isBlank()) ExtractResult.Failed("no text layer") else capText(text.toString())
      }
    } catch (_: InvalidPasswordException) {
      ExtractResult.Failed("encrypted")
    } catch (t: Throwable) {
      // PdfBox throws IOException for damage, but also RuntimeException/OOM-like errors on hostile files
      if (t is kotlin.coroutines.cancellation.CancellationException) throw t
      ExtractResult.Failed("unreadable: ${t::class.simpleName}")
    }
  }

  /** Page by page so a 2000-page PDF stops once the cap is reached instead of building all of it. */
  private fun readPages(doc: PDDocument): StringBuilder {
    val out = StringBuilder()
    val stripper = PDFTextStripper()
    for (page in 1..doc.numberOfPages) {
      stripper.startPage = page
      stripper.endPage = page
      out.append(stripper.getText(doc)).append('\n')
      if (out.length > AttachmentLimits.MAX_EXTRACTED_CHARS) break
    }
    return out
  }

  private fun init() {
    if (!ready) synchronized(PdfTextExtractor) {
      if (!ready) {
        PDFBoxResourceLoader.init(appContext)
        ready = true
      }
    }
  }

  private companion object {
    const val PDF_MIME = "application/pdf"
    @Volatile var ready = false
  }
}
