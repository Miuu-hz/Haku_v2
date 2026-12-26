package com.bbpillow.haku

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.bbpillow.haku.page.PageCitationTarget
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.AttachmentReaderLayout
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.page.attachment.isMarkdown
import com.bbpillow.haku.platform.AttachmentSharer
import com.bbpillow.haku.surface.chat.ChatMarkdown
import com.bbpillow.haku.surface.note.page.AttachmentReaderScreen
import com.bbpillow.haku.surface.note.page.AttachmentReaderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class LoadedAttachment(
  val pageExists: Boolean,
  val pageTitle: String?,
  val meta: AttachmentMeta?,
  val extracted: String?,
  val chunkBadge: String?,
  val chunkText: String?,
  val markdown: String? = null,
)

/**
 * Full-screen read-only attachment reader launched from a chat citation, or for a Markdown file from its page.
 * A citation loads only extracted text; original bytes are decrypted for a whole Markdown file (the extracted text is cut)
 * and on explicit tap of "แชร์ไฟล์ต้นฉบับ".
 */
@Composable
internal fun AttachmentReaderHost(
  graph: AppGraph,
  target: PageCitationTarget.Attachment,
  onBack: () -> Unit,
  onOpenParentPage: (String) -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var state by remember(target) {
    mutableStateOf(AttachmentReaderState(title = "ไฟล์แนบ", loading = true))
  }
  var loadedMeta by remember(target) { mutableStateOf<AttachmentMeta?>(null) }
  var pageExists by remember(target) { mutableStateOf(false) }

  BackHandler { onBack() }

  LaunchedEffect(target) {
    val loaded = graph.safeIo {
      val page = pages.page(target.pageId) ?: return@safeIo LoadedAttachment(
        pageExists = false,
        pageTitle = null,
        meta = null,
        extracted = null,
        chunkBadge = null,
        chunkText = null,
      )
      val meta = pages.blocks(target.pageId).firstNotNullOfOrNull { block ->
        block.attachmentMeta()?.takeIf { it.attachmentId == target.attachmentId }
      }
      if (meta == null) {
        return@safeIo LoadedAttachment(
          pageExists = true,
          pageTitle = page.title,
          meta = null,
          extracted = null,
          chunkBadge = null,
          chunkText = null,
        )
      }
      val extracted = pages.attachments?.text(target.pageId, target.attachmentId)
      val chunk = if (target.isWholeFile) null else pageChunks.chunkRange(
        target.pageId,
        target.attachmentId,
        target.chunkOrdinal,
        target.chunkOrdinal,
      ).firstOrNull()
      LoadedAttachment(
        pageExists = true,
        pageTitle = page.title,
        meta = meta,
        extracted = extracted,
        chunkBadge = chunk?.let { "ช่วงที่ ${it.ordinal + 1}/${it.totalChunks}" },
        chunkText = chunk?.text,
        markdown = if (target.isWholeFile && meta.isMarkdown) pages.attachments?.read(target.pageId, target.attachmentId)?.decodeToString()?.removePrefix("\uFEFF") else null,
      )
    }

    when {
      loaded == null -> {
        state = AttachmentReaderState(title = "ไฟล์แนบ", error = "เปิดเอกสารไม่สำเร็จ")
      }
      !loaded.pageExists -> {
        state = AttachmentReaderState(title = "ไฟล์แนบ", error = "หน้านี้ถูกลบไปแล้ว")
      }
      loaded.meta == null -> {
        pageExists = true
        state = AttachmentReaderState(
          title = "ไฟล์แนบ",
          pageTitle = loaded.pageTitle?.ifBlank { "หน้าไม่มีชื่อ" },
          error = "ไม่พบไฟล์แนบนี้",
        )
      }
      else -> {
        loadedMeta = loaded.meta
        pageExists = true
        val document = loaded.extracted?.let { text ->
          withContext(Dispatchers.Default) {
            val range = AttachmentReaderLayout.resolveRange(
              fullText = text,
              charStart = target.charStart,
              charEnd = target.charEnd,
              chunkText = loaded.chunkText,
            )
            AttachmentReaderLayout.splitParagraphs(text, range)
          }
        }
        val markdown = loaded.markdown?.let { withContext(Dispatchers.Default) { ChatMarkdown.parse(it) } }
        state = AttachmentReaderState(
          title = loaded.meta.name.ifBlank { "ไฟล์แนบ" },
          pageTitle = loaded.pageTitle?.ifBlank { "หน้าไม่มีชื่อ" },
          chunkBadge = loaded.chunkBadge,
          loading = false,
          document = document,
          markdown = markdown,
          canShareOriginal = true,
        )
      }
    }
  }

  AttachmentReaderScreen(
    state = state,
    onBack = onBack,
    onShareOriginal = {
      val meta = loadedMeta ?: return@AttachmentReaderScreen
      if (state.sharing) return@AttachmentReaderScreen
      state = state.copy(sharing = true)
      scope.launch {
        try {
          val bytes = graph.safeIo { pages.attachments?.read(target.pageId, target.attachmentId) }
          if (bytes == null) {
            Toast.makeText(context, "แชร์ไฟล์ไม่สำเร็จ", Toast.LENGTH_SHORT).show()
            return@launch
          }
          val prepared = withContext(Dispatchers.IO) {
            AttachmentSharer.prepareShare(context, bytes, meta.name)
          }
          val ok = prepared != null && AttachmentSharer.launchChooser(
            context,
            prepared.first,
            prepared.second,
            meta.mime,
          )
          if (!ok) {
            Toast.makeText(context, "แชร์ไฟล์ไม่สำเร็จ", Toast.LENGTH_SHORT).show()
          }
        } finally {
          state = state.copy(sharing = false)
        }
      }
    },
    onOpenParentPage = if (pageExists) ({ onOpenParentPage(target.pageId) }) else null,
    contentPadding = FullScreenPadding,
  )
}
