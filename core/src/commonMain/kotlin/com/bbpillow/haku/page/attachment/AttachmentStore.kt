package com.bbpillow.haku.page.attachment

import okio.FileSystem
import okio.Path

/** Outcome of [AttachmentStore.save]: typed so the UI never sees an exception for a too-big or unwritable file. */
sealed interface SaveResult {
  /** [textStatus] is the extraction outcome (Text, Unsupported or Failed); the file is stored either way. */
  data class Saved(val attachmentId: String, val textStatus: ExtractResult) : SaveResult
  data class TooLarge(val sizeBytes: Long, val maxBytes: Int = AttachmentLimits.MAX_BYTES) : SaveResult
  data class Failed(val reason: String) : SaveResult
}

/**
 * Attachment bytes and their extracted text, one sealed file each:
 * `<root>/<pageId>/<attachmentId>.bin` and `<attachmentId>.txt`.
 * [fs] must be the SealedFileSystem (D11) so both land on disk encrypted; nothing here does crypto itself.
 * Not thread-safe, same as the other stores: callers serialize on the DB/IO dispatcher.
 */
class AttachmentStore(
  private val fs: FileSystem,
  private val root: Path,
  private val newId: () -> String,
  private val extractor: AttachmentTextExtractor = AttachmentTextExtractor { _, _, _ -> ExtractResult.Unsupported },
) {
  fun save(pageId: String, name: String, mime: String, bytes: ByteArray): SaveResult {
    if (bytes.size > AttachmentLimits.MAX_BYTES) return SaveResult.TooLarge(bytes.size.toLong())
    if (!safe(pageId)) return SaveResult.Failed("bad page id")
    val id = newId()
    if (!safe(id)) return SaveResult.Failed("bad attachment id")
    val status = try {
      extractor.extract(name, mime, bytes)
    } catch (t: Throwable) {
      if (t is kotlin.coroutines.cancellation.CancellationException) throw t
      ExtractResult.Failed("extractor error: ${t::class.simpleName}")
    }
    return try {
      fs.createDirectories(dir(pageId))
      fs.write(bin(pageId, id)) { write(bytes) }
      if (status is ExtractResult.Text && status.text.isNotEmpty()) {
        fs.write(txt(pageId, id)) { write(status.text.encodeToByteArray()) }
      }
      SaveResult.Saved(id, status)
    } catch (e: okio.IOException) {
      delete(pageId, id)
      SaveResult.Failed("write failed")
    }
  }

  /** Original bytes, or null when missing or unreadable (tampered/other key). */
  fun read(pageId: String, attachmentId: String): ByteArray? = readFile(pageId, attachmentId, ::bin)

  /** Extracted text, or null when none was extracted. */
  fun text(pageId: String, attachmentId: String): String? = readFile(pageId, attachmentId, ::txt)?.decodeToString()

  fun delete(pageId: String, attachmentId: String) {
    if (!safe(pageId) || !safe(attachmentId)) return
    fs.delete(bin(pageId, attachmentId))
    fs.delete(txt(pageId, attachmentId))
  }

  fun deleteForPage(pageId: String) {
    if (safe(pageId)) fs.deleteRecursively(dir(pageId))
  }

  fun deleteAll() = fs.deleteRecursively(root)

  /** Drops files of [pageId] whose attachment id is not in [keep] (blocks removed from the page, undo window over). */
  fun retainOnly(pageId: String, keep: Set<String>) {
    if (!safe(pageId) || !fs.exists(dir(pageId))) return
    for (f in fs.list(dir(pageId))) if (f.name.substringBeforeLast('.') !in keep) fs.delete(f)
  }

  /**
   * [live] maps every existing page id to the attachment ids its blocks reference. Removes folders of other pages
   * and unreferenced files inside live ones. Returns the number of files removed.
   */
  fun purgeOrphans(live: Map<String, Set<String>>): Int {
    if (!fs.exists(root)) return 0
    var removed = 0
    for (d in fs.list(root)) {
      val keep = live[d.name]
      for (f in fs.listRecursively(d).toList()) {
        if (keep == null || f.name.substringBeforeLast('.') !in keep) {
          if (fs.metadata(f).isRegularFile) removed++
        }
      }
      if (keep == null) fs.deleteRecursively(d) else retainOnly(d.name, keep)
    }
    return removed
  }

  private fun readFile(pageId: String, id: String, path: (String, String) -> Path): ByteArray? {
    if (!safe(pageId) || !safe(id)) return null
    val p = path(pageId, id)
    if (!fs.exists(p)) return null
    return runCatching { fs.read(p) { readByteArray() } }.getOrNull()
  }

  private fun dir(pageId: String) = root / pageId
  private fun bin(pageId: String, id: String) = dir(pageId) / "$id.bin"
  private fun txt(pageId: String, id: String) = dir(pageId) / "$id.txt"

  /** Ids become path segments: no separators, no dots-only names. */
  private fun safe(s: String) = s.isNotEmpty() && s.all { it.isLetterOrDigit() || it == '-' || it == '_' }
}
