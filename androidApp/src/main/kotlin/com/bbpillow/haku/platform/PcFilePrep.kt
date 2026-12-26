package com.bbpillow.haku.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.PcFileKind
import com.bbpillow.haku.network.external.PcFilePayload
import com.bbpillow.haku.page.attachment.AttachmentTextExtractor
import com.bbpillow.haku.page.attachment.ExtractResult
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.cancellation.CancellationException
import okio.ByteString.Companion.toByteString

/** A picked file as it will travel. [note] says exactly what leaves the phone. */
class PcDraftFile(val name: String, val note: String, val payloads: List<PcFilePayload>)

sealed interface PcFilePrepResult {
  class Ready(val file: PcDraftFile) : PcFilePrepResult
  class Failed(val message: String) : PcFilePrepResult
}

/**
 * The original never leaves the phone: a document goes as its text (gzip), a picture shrunk and without EXIF, a scanned
 * PDF as pictures of its first pages. That is what Claude reads anyway, at a small part of the size. Blocking: use IO.
 */
class PcFilePrep(private val context: Context, private val extractor: AttachmentTextExtractor) {
  fun prepare(uri: Uri): PcFilePrepResult = try {
    val (picked, isImage, name) = AttachmentIntake.readForCategoryImport(context, uri)
    when (picked) {
      PickResult.TooLarge -> PcFilePrepResult.Failed("ไฟล์ใหญ่เกินไป (เกิน 20 MB)")
      PickResult.Unreadable -> PcFilePrepResult.Failed("อ่านไฟล์นี้ไม่ได้")
      is PickResult.Ok -> if (isImage) image(name, picked.file.bytes) else document(uri, name, picked.file)
    }
  } catch (_: SecurityException) {
    PcFilePrepResult.Failed("ไม่มีสิทธิ์อ่านไฟล์นี้ ลองเลือกใหม่")
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) { // a broken PDF throws IOException, IllegalStateException and others
    PcFilePrepResult.Failed("อ่านไฟล์นี้ไม่ได้")
  }

  private fun image(name: String, jpeg: ByteArray): PcFilePrepResult {
    val small = AttachmentIntake.stripToJpeg(jpeg, IMAGE_SIDE, IMAGE_QUALITY) ?: return PcFilePrepResult.Failed("อ่านรูปนี้ไม่ได้")
    return PcFilePrepResult.Ready(PcDraftFile(name, "รูปย่อ ${size(small.size)}", listOf(payload(name, PcFileKind.IMAGE, small, gzip = false))))
  }

  private fun document(uri: Uri, name: String, file: PickedFile): PcFilePrepResult =
    when (val got = extractor.extract(file.name, file.mime, file.bytes)) {
      is ExtractResult.Text -> {
        if (got.text.isBlank()) {
          PcFilePrepResult.Failed("ไฟล์นี้ไม่มีข้อความ")
        } else {
          val zipped = gzip(got.text.replace("\u0000", "").encodeToByteArray())
          val cut = if (got.truncated) " (เฉพาะส่วนต้น ไฟล์ยาวเกิน)" else ""
          val note = "ข้อความ ${"%,d".format(got.text.length)} ตัวอักษร$cut · ${size(zipped.size)}"
          PcFilePrepResult.Ready(PcDraftFile(name, note, listOf(payload(name, PcFileKind.TEXT, zipped, gzip = true))))
        }
      }
      is ExtractResult.Failed -> when (got.reason) {
        "no text layer" -> scan(uri, name)
        "encrypted" -> PcFilePrepResult.Failed("ไฟล์นี้มีรหัสผ่าน เปิดรหัสก่อนแล้วเลือกใหม่")
        else -> PcFilePrepResult.Failed("อ่านไฟล์นี้ไม่ได้")
      }
      ExtractResult.Unsupported -> PcFilePrepResult.Failed("ยังส่งไฟล์ชนิดนี้ไม่ได้ ส่งได้: PDF, Word, Excel, ข้อความ และรูป")
    }

  /** A PDF without a text layer: pictures of the first pages. */
  private fun scan(uri: Uri, name: String): PcFilePrepResult {
    val fd = context.contentResolver.openFileDescriptor(uri, "r") ?: return PcFilePrepResult.Failed("อ่านไฟล์นี้ไม่ได้")
    return fd.use {
      val pdf = try {
        PdfRenderer(it)
      } catch (_: IllegalArgumentException) { // the provider gave a pipe, not a file
        return PcFilePrepResult.Failed("ไฟล์นี้เป็นภาพสแกน ย้ายมาไว้ในเครื่องก่อนแล้วเลือกใหม่")
      }
      pdf.use { doc ->
        val pages = minOf(doc.pageCount, A2aTaskLimits.MAX_FILES)
        val payloads = (0 until pages).map { i -> payload("$name หน้า ${i + 1}", PcFileKind.IMAGE, renderPage(doc, i), gzip = false) }
        val cut = if (doc.pageCount > pages) " จาก ${doc.pageCount}" else ""
        // two identical (blank) pages are one file for the PC
        val unique = payloads.distinctBy { p -> p.fileId }
        PcFilePrepResult.Ready(PcDraftFile(name, "ภาพสแกน $pages หน้า$cut · ${size(unique.sumOf { p -> p.bytes.size })}", unique))
      }
    }
  }

  private fun renderPage(doc: PdfRenderer, index: Int): ByteArray = doc.openPage(index).use { page ->
    val k = IMAGE_SIDE.toFloat() / maxOf(page.width, page.height, 1)
    val bitmap = Bitmap.createBitmap((page.width * k).toInt().coerceAtLeast(1), (page.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    try {
      bitmap.eraseColor(Color.WHITE)
      page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
      ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, it) }.toByteArray()
    } finally {
      bitmap.recycle()
    }
  }

  private fun payload(name: String, kind: PcFileKind, bytes: ByteArray, gzip: Boolean) =
    PcFilePayload(bytes.toByteString().sha256().hex(), name.replace('|', ' ').trim().take(A2aTaskLimits.MAX_FILE_NAME_CHARS).ifBlank { "ไฟล์" }, kind, gzip, bytes)

  companion object {
    /** Claude shrinks anything longer than this itself, so more pixels only cost data and tokens. */
    const val IMAGE_SIDE = 1568
    const val IMAGE_QUALITY = 80

    fun gzip(raw: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(raw) } }.toByteArray()

    fun size(bytes: Int): String = if (bytes < 1024 * 1024) "${(bytes + 1023) / 1024} KB" else "%.1f MB".format(bytes / 1048576.0)
  }
}
