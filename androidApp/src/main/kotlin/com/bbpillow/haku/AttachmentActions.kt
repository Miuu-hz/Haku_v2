package com.bbpillow.haku

import com.bbpillow.haku.platform.AttachmentSharer
import android.widget.Toast
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.BatchImportOutput
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.page.attachment.titleFromFileName
import com.bbpillow.haku.page.editor.PageEditorState
import com.bbpillow.haku.page.editor.SlashMenu
import com.bbpillow.haku.platform.AttachmentIntake
import com.bbpillow.haku.platform.PickResult
import com.bbpillow.haku.platform.PickedFile
import com.bbpillow.haku.surface.note.page.AttachmentRendering
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What storing a picked file gave: the block to add, or a Thai message for the user. */
internal sealed interface AttachOutcome {
  class Added(val block: BlockRecord) : AttachOutcome
  class Message(val text: String) : AttachOutcome
}

internal const val MSG_TOO_LARGE = "ไฟล์ใหญ่เกิน 20 MB"
internal const val MSG_UNREADABLE = "เปิดไฟล์นี้ไม่ได้"
internal const val MSG_NOT_SAVED = "แนบไฟล์ไม่สำเร็จ ลองอีกครั้ง"
internal const val MSG_PAGE_FULL = "หน้านี้มีบล็อกเต็มแล้ว"

/** What document pickers list: PDF, DOC/DOCX, XLSX, HTML, Markdown and text files. */
internal val ATTACH_FILE_TYPES = arrayOf(
  "application/pdf",
  "application/msword",
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
  "text/html",
  "text/markdown",
  "text/x-markdown",
  "text/plain",
  "text/*",
)

/** Category-level multi-file import accepts all documents above plus pictures. */
internal val CATEGORY_IMPORT_TYPES = ATTACH_FILE_TYPES + "image/*"

/**
 * Saves [file] sealed under [pageId] (extraction included) and builds the IMAGE/FILE block for it.
 * The caller puts the block in the editor and saves the page; until then the file is not referenced,
 * which is why [AppGraph.attachmentsInFlight] must be held around the whole add.
 */
internal suspend fun AppGraph.storeAttachment(pageId: String, file: PickedFile, isImage: Boolean): AttachOutcome {
  val result = safeIo { pages.attachments?.save(pageId, file.name, file.mime, file.bytes) }
  return when (result) {
    is SaveResult.Saved -> AttachOutcome.Added(
      BlockRecord(
        id = UUID.randomUUID().toString(),
        pageId = pageId,
        sort = 0.0,
        type = if (isImage) BlockType.IMAGE else BlockType.FILE,
        text = if (isImage) "" else file.name,
        props = AttachmentMeta(result.attachmentId, file.name, file.mime, file.bytes.size.toLong()).encode(),
        updatedUtcMs = System.currentTimeMillis(),
      ),
    )
    is SaveResult.TooLarge -> AttachOutcome.Message(MSG_TOO_LARGE)
    is SaveResult.Failed, null -> AttachOutcome.Message(MSG_NOT_SAVED)
  }
}

/**
 * Puts [block] after the focused block (or at the end). A blank text block (e.g. the "/" the menu was opened from)
 * is replaced instead; a text block follows when the attachment would be last, so the user can keep typing.
 */
internal fun PageEditorState.withAttachment(block: BlockRecord, nowUtcMs: Long): PageEditorState {
  val target = blocks.firstOrNull { it.id == focusedBlockId } ?: blocks.lastOrNull()
  val idx = blocks.indexOf(target)
  val replace = target != null && target.type == BlockType.TEXT && SlashMenu.textAfterPick(target.text).isBlank()
  val prev = if (replace) blocks.getOrNull(idx - 1) else target
  val following = blocks.getOrNull(idx + 1)
  val between = FractionalIndex.betweenOrNull(prev?.sort, following?.sort)
  val placed = block.copy(
    parentId = target?.parentId,
    sort = between ?: FractionalIndex.after(blocks.lastOrNull()?.sort),
    updatedUtcMs = nowUtcMs,
  )
  val list = blocks.toMutableList()
  if (replace) list.removeAt(idx)
  // no room between two sorts (rare): the end of the page
  list.add(if (between == null) list.size else idx + (if (replace) 0 else 1), placed)
  var focus: BlockRecord? = null
  if (list.last().id == placed.id) {
    focus = BlockRecord(UUID.randomUUID().toString(), pageId, sort = FractionalIndex.after(placed.sort), updatedUtcMs = nowUtcMs)
    list.add(focus)
  }
  return copy(blocks = list, focusedBlockId = focus?.id, cursorOffset = 0)
}

/** True when one more block fits (an attachment may add a trailing text block too). */
internal fun PageEditorState.hasRoomForAttachment(): Boolean = blocks.size + 2 <= PageRules.MAX_BLOCKS_PER_PAGE

/** Hands a decrypted copy of a file to the phone's app for its type. The page keeps the original: edits made there do not come back. */
internal suspend fun AppGraph.openInOtherApp(context: Context, pageId: String, meta: AttachmentMeta) {
  val prepared = safeIo { pages.attachments?.read(pageId, meta.attachmentId) }
    ?.let { withContext(Dispatchers.IO) { AttachmentSharer.prepareShare(context, it, meta.name) } }
  val problem = when {
    prepared == null -> "เปิดไฟล์ไม่สำเร็จ"
    !AttachmentSharer.launchViewer(context, prepared.first, prepared.second, meta.mime) -> "ไม่มีแอปในเครื่องที่เปิดไฟล์นี้ได้"
    else -> return
  }
  Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
}

/** Thumbnails and "text read" flags for the editor, read through the DB thread and decoded off the main thread. */
internal fun AppGraph.attachmentRendering(onOpenFile: (BlockRecord) -> Unit): AttachmentRendering {
  val thumbs = object : LinkedHashMap<String, ImageBitmap>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > THUMB_CACHE
  }
  return AttachmentRendering(
    loadThumbnail = { block ->
      val meta = block.attachmentMeta() ?: return@AttachmentRendering null
      synchronized(thumbs) { thumbs[meta.attachmentId] }?.let { return@AttachmentRendering it }
      val bytes = safeIo { pages.attachments?.read(block.pageId, meta.attachmentId) } ?: return@AttachmentRendering null
      withContext(Dispatchers.Default) { decodeThumb(bytes) }?.also { synchronized(thumbs) { thumbs[meta.attachmentId] = it } }
    },
    hasText = { block ->
      val meta = block.attachmentMeta() ?: return@AttachmentRendering false
      safeIo { pages.attachments?.text(block.pageId, meta.attachmentId) }?.isNotBlank() == true
    },
    onOpenFile = onOpenFile,
  )
}

private const val THUMB_CACHE = 12
private const val THUMB_SIDE = 1080

/** Downsampled (long side about [THUMB_SIDE]) so a 2048 px picture never sits in RAM at full size. */
private fun decodeThumb(bytes: ByteArray): ImageBitmap? {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
  var sample = 1
  while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMB_SIDE) sample *= 2
  val opts = BitmapFactory.Options().apply { inSampleSize = sample }
  return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
}

/**
 * Share-in of a document (PDF, DOC/DOCX, XLSX, HTML, MD, TXT, CSV): a new NOTE page titled by the file name,
 * holding it as a FILE block plus a trailing empty TEXT block so the page is editable.
 * Returns the page id, or a Thai message when it could not be saved. Blocking IO runs off the main thread.
 */
internal suspend fun AppGraph.saveSharedDocument(uri: Uri): Pair<String?, String?> {
  attachmentsInFlight.incrementAndGet() // the file exists before the page does: keep the orphan purge away
  try {
    val picked = withContext(Dispatchers.IO) {
      try {
        AttachmentIntake.readFile(app, uri)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        PickResult.Unreadable
      }
    }
    val file = when (picked) {
      PickResult.TooLarge -> return null to MSG_TOO_LARGE
      PickResult.Unreadable -> return null to MSG_UNREADABLE
      is PickResult.Ok -> picked.file
    }
    return saveAttachmentAsPage(categoryId = null, file = file, isImage = false, displayName = file.name)
  } finally {
    attachmentsInFlight.decrementAndGet()
  }
}

/**
 * Imports picked [uris] into [categoryId], creating one NOTE page (`aiExternal = false`) per file
 * with an IMAGE/FILE block and a trailing empty TEXT block. Caller should hold no extra lock;
 * [attachmentsInFlight] is held across the batch.
 */
internal suspend fun AppGraph.importFilesToCategory(categoryId: String, uris: List<Uri>): BatchImportOutput {
  if (uris.isEmpty()) return BatchImportOutput(added = 0, tooLarge = 0, unreadable = 0, notSaved = 0)
  attachmentsInFlight.incrementAndGet()
  var added = 0
  var tooLarge = 0
  var unreadable = 0
  var notSaved = 0
  try {
    for (uri in uris) {
      val (picked, isImage, displayName) = withContext(Dispatchers.IO) {
        try {
          AttachmentIntake.readForCategoryImport(app, uri)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          Triple(PickResult.Unreadable, false, "ไฟล์")
        }
      }
      val file = when (picked) {
        PickResult.TooLarge -> { tooLarge++; continue }
        PickResult.Unreadable -> { unreadable++; continue }
        is PickResult.Ok -> picked.file
      }
      val (pageId, error) = saveAttachmentAsPage(categoryId = categoryId, file = file, isImage = isImage, displayName = displayName)
      when {
        pageId != null -> added++
        error == MSG_TOO_LARGE -> tooLarge++
        else -> notSaved++
      }
    }
  } finally {
    attachmentsInFlight.decrementAndGet()
  }
  return BatchImportOutput(added = added, tooLarge = tooLarge, unreadable = unreadable, notSaved = notSaved)
}

private suspend fun AppGraph.saveAttachmentAsPage(
  categoryId: String?,
  file: PickedFile,
  isImage: Boolean,
  displayName: String,
): Pair<String?, String?> {
  val pageId = UUID.randomUUID().toString()
  val block = when (val stored = storeAttachment(pageId, file, isImage = isImage)) {
    is AttachOutcome.Added -> stored.block.copy(sort = FractionalIndex.STEP)
    is AttachOutcome.Message -> return null to stored.text
  }
  val now = System.currentTimeMillis()
  val trailing = BlockRecord(
    id = UUID.randomUUID().toString(),
    pageId = pageId,
    sort = FractionalIndex.after(FractionalIndex.STEP),
    type = BlockType.TEXT,
    text = "",
    updatedUtcMs = now,
  )
  val ok = safeIo {
    pages.putPage(
      PageRecord(
        id = pageId,
        kind = PageKind.NOTE,
        categoryId = categoryId,
        title = titleFromFileName(displayName),
        aiExternal = false,
        createdUtcMs = now,
        updatedUtcMs = now,
        openedUtcMs = now,
      ),
    )
    pages.putBlocks(pageId, listOf(BlockWriteOp.Upsert(block), BlockWriteOp.Upsert(trailing)))
    true
  } == true
  if (!ok) {
    safeIo {
      pages.deletePage(pageId)
      pages.attachments?.deleteForPage(pageId)
    }
    return null to MSG_NOT_SAVED
  }
  schedulePageReindex(pageId)
  return pageId to null
}
