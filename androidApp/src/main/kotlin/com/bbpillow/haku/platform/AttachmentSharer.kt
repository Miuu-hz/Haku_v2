package com.bbpillow.haku.platform

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.bbpillow.haku.page.attachment.AttachmentFileName
import java.io.File
import java.util.UUID

/** Shares or opens decrypted original attachment bytes via [FileProvider] under `cacheDir/shared_attachments/`. */
object AttachmentSharer {
  const val SUBDIR = "shared_attachments"
  private const val TAG = "HakuShare"

  /** Deletes any previously staged decrypted share copies from `cacheDir/shared_attachments/`. */
  fun cleanupStale(context: Context) {
    try {
      val root = File(context.cacheDir, SUBDIR)
      if (root.exists()) root.deleteRecursively()
    } catch (e: Exception) {
      Log.e(TAG, "share cache cleanup failed: ${e::class.simpleName}")
    }
  }

  /** Blocking disk step: cleans stale copies, writes [bytes], and returns the FileProvider URI + sanitized name. */
  internal fun prepareShare(context: Context, bytes: ByteArray, fileName: String): Pair<Uri, String>? = try {
    cleanupStale(context)
    val safeName = AttachmentFileName.sanitize(fileName)
    val dir = File(File(context.cacheDir, SUBDIR), UUID.randomUUID().toString())
    if (!dir.exists() && !dir.mkdirs()) return null
    val outFile = File(dir, safeName)
    if (outFile.parentFile?.canonicalFile != dir.canonicalFile) return null
    outFile.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    uri to safeName
  } catch (e: Exception) {
    Log.e(TAG, "share file write failed: ${e::class.simpleName}")
    null
  }

  /** Main-thread UI step: opens the prepared [uri] read-only in the phone's app for that type; false = no app can. */
  internal fun launchViewer(context: Context, uri: Uri, safeName: String, mime: String): Boolean = try {
    val byName = MimeTypeMap.getSingleton().getMimeTypeFromExtension(safeName.substringAfterLast('.', "").lowercase())
    val view = Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, byName ?: mime.ifBlank { "*/*" })
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(view)
    true
  } catch (e: Exception) {
    Log.e(TAG, "open in another app failed: ${e::class.simpleName}")
    false
  }

  /** Main-thread UI step: launches the Android share chooser for a prepared FileProvider [uri]. */
  internal fun launchChooser(context: Context, uri: Uri, safeName: String, mime: String): Boolean = try {
    val send = Intent(Intent.ACTION_SEND).apply {
      type = mime.ifBlank { "*/*" }
      putExtra(Intent.EXTRA_STREAM, uri)
      putExtra(Intent.EXTRA_TITLE, safeName)
      clipData = ClipData.newRawUri(safeName, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, "แชร์ไฟล์ต้นฉบับ").apply {
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
    true
  } catch (e: Exception) {
    Log.e(TAG, "share chooser failed: ${e::class.simpleName}")
    false
  }
}
