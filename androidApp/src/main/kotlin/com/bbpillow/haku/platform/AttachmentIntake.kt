package com.bbpillow.haku.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import com.bbpillow.haku.page.attachment.AttachmentLimits
import java.io.ByteArrayOutputStream

/** A file the user picked, read into RAM (at most [AttachmentIntake.MAX_READ_BYTES]). */
class PickedFile(val name: String, val mime: String, val bytes: ByteArray)

/** What reading a picked uri gave: bytes, a size over the limit, or nothing readable. */
sealed interface PickResult {
  class Ok(val file: PickedFile) : PickResult
  data object TooLarge : PickResult
  data object Unreadable : PickResult
}

/**
 * Turns a uri from a system picker or a share into attachment bytes. Blocking: call on Dispatchers.IO.
 * Pictures are decoded and re-encoded as JPEG (long side <= [MAX_IMAGE_SIDE]) which drops every EXIF/XMP tag
 * (GPS, device model); ImageDecoder applies the EXIF rotation first so the picture stays upright.
 */
object AttachmentIntake {
  /** Pictures may be bigger than the stored limit because they shrink on re-encode. */
  const val MAX_READ_BYTES = 64 * 1024 * 1024
  const val MAX_IMAGE_SIDE = 2048
  private const val JPEG_QUALITY = 85
  private const val IMAGE_NAME = "รูป.jpg"

  fun readFile(context: Context, uri: Uri): PickResult {
    val resolver = context.contentResolver
    val (name, size) = nameAndSize(context, uri)
    val mime = resolveMime(resolver.getType(uri), name)
    if (size != null && size > AttachmentLimits.MAX_BYTES) return PickResult.TooLarge
    val bytes = readCapped(context, uri, AttachmentLimits.MAX_BYTES) ?: return PickResult.TooLarge
    if (bytes.isEmpty()) return PickResult.Unreadable
    return PickResult.Ok(PickedFile(name ?: "ไฟล์", mime, bytes))
  }

  /**
   * Reads one picked uri for category import, routing images through [readImage] (EXIF-stripped JPEG)
   * while returning the original display name so the new page title keeps the user's filename stem.
   */
  fun readForCategoryImport(context: Context, uri: Uri): Triple<PickResult, Boolean, String> {
    val resolver = context.contentResolver
    val (name, _) = nameAndSize(context, uri)
    val mime = resolveMime(resolver.getType(uri), name)
    val isImage = mime.startsWith("image/", ignoreCase = true)
    val displayName = name?.takeIf { it.isNotBlank() } ?: if (isImage) IMAGE_NAME else "ไฟล์"
    val result = if (isImage) readImage(context, uri) else readFile(context, uri)
    return Triple(result, isImage, displayName)
  }

  fun readImage(context: Context, uri: Uri): PickResult {
    val raw = readCapped(context, uri, MAX_READ_BYTES) ?: return PickResult.TooLarge
    val jpeg = stripToJpeg(raw) ?: return PickResult.Unreadable
    return PickResult.Ok(PickedFile(IMAGE_NAME, "image/jpeg", jpeg))
  }

  /** Decodes [raw] (any format ImageDecoder knows), shrinks it, flattens transparency on white, writes a fresh JPEG; null if not a picture. */
  fun stripToJpeg(raw: ByteArray, maxSide: Int = MAX_IMAGE_SIDE, quality: Int = JPEG_QUALITY): ByteArray? = runCatching {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(raw))) { decoder, info, _ ->
      decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
      val longest = maxOf(info.size.width, info.size.height)
      if (longest > maxSide) {
        val k = maxSide.toFloat() / longest
        decoder.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
      }
    }
    val flat = if (bitmap.hasAlpha()) {
      Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
      }
    } else {
      bitmap
    }
    ByteArrayOutputStream().also { flat.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
  }.getOrNull()

  /** Null when the stream is longer than [max]. */
  private fun readCapped(context: Context, uri: Uri, max: Int): ByteArray? {
    val input = context.contentResolver.openInputStream(uri) ?: return ByteArray(0)
    return input.use { s ->
      val out = ByteArrayOutputStream()
      val buf = ByteArray(64 * 1024)
      while (true) {
        val n = s.read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
        if (out.size() > max) return null
      }
      out.toByteArray()
    }
  }

  private fun nameAndSize(context: Context, uri: Uri): Pair<String?, Long?> =
    runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (!c.moveToFirst()) return@use null
        val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) }
        val s = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }
        n to s
      }
    }.getOrNull() ?: ((if (uri.scheme == "file") uri.lastPathSegment else null) to null) // file:// has no provider to query

  private fun resolveMime(rawMime: String?, name: String?): String {
    val clean = rawMime.orEmpty()
    return if (clean.isEmpty() || clean.equals("application/octet-stream", ignoreCase = true)) guessMime(name) else clean
  }

  private fun guessMime(name: String?): String = when (name?.substringAfterLast('.', "")?.lowercase()) {
    "pdf" -> "application/pdf"
    "doc" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "html", "htm" -> "text/html"
    "txt" -> "text/plain"
    "md", "markdown" -> "text/markdown"
    "csv" -> "text/csv"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "heic", "heif" -> "image/heic"
    else -> "application/octet-stream"
  }
}
