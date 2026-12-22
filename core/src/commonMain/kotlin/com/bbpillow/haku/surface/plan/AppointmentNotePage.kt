package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRules

/** Pure output of creating a `PageKind.MEETING` page linked to a calendar appointment. */
data class AppointmentNotePageOutput(
  val page: PageRecord,
  val blocks: List<BlockRecord>,
)

/** Summary of an appointment's linked note page shown in the appointment detail dialog. */
data class AppointmentNoteSummaryUi(
  val pageId: String,
  val previewText: String?,
  val imageCount: Int,
  val fileCount: Int,
) {
  fun attachmentsLabel(): String? = when {
    imageCount > 0 && fileCount > 0 -> "รูป $imageCount · ไฟล์ $fileCount"
    imageCount > 0 -> "รูป $imageCount"
    fileCount > 0 -> "ไฟล์ $fileCount"
    else -> null
  }
}

/** UI chip model for a pending attachment in the add-appointment form. */
data class PendingAttachmentUi(
  val id: String,
  val label: String,
  val isImage: Boolean,
)

/** Pure builder and summary helper for appointment-linked `PageKind.MEETING` pages. */
object AppointmentNotePage {
  const val MAX_PREVIEW_CHARS = 120
  const val MAX_PREVIEW_LINES = 2
  private const val TITLE_SEP = " · "

  fun title(appointmentTitle: String, day: String): String {
    val cleanTitle = appointmentTitle.trim()
    val dayPart = runCatching { "${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}" }
      .getOrElse { day }
    val suffix = "$TITLE_SEP$dayPart"
    val maxTitleChars = (PageRules.MAX_TITLE_CHARS - suffix.length).coerceAtLeast(0)
    val fittedTitle = cleanTitle.truncateSafe(maxTitleChars).trimEnd()
    return if (fittedTitle.isEmpty()) dayPart.truncateSafe(PageRules.MAX_TITLE_CHARS) else "$fittedTitle$suffix"
  }

  fun build(
    pageId: String,
    appointmentTitle: String,
    day: String,
    noteText: String?,
    nowUtcMs: Long,
    attachmentBlocks: List<BlockRecord> = emptyList(),
    newBlockId: () -> String,
  ): AppointmentNotePageOutput {
    val page = PageRecord(
      id = pageId,
      kind = PageKind.MEETING,
      title = title(appointmentTitle, day),
      icon = null,
      day = day,
      createdUtcMs = nowUtcMs,
      updatedUtcMs = nowUtcMs,
      openedUtcMs = nowUtcMs,
    )
    val initialText = noteText?.trim()?.truncateSafe(PageRules.MAX_BLOCK_TEXT_CHARS).orEmpty()
    val firstSort = FractionalIndex.STEP
    val textBlock = BlockRecord(
      id = newBlockId(),
      pageId = pageId,
      parentId = null,
      sort = firstSort,
      type = BlockType.TEXT,
      text = initialText,
      updatedUtcMs = nowUtcMs,
    )
    var lastSort = firstSort
    val placedAttachments = attachmentBlocks.map { block ->
      lastSort = FractionalIndex.after(lastSort)
      block.copy(
        pageId = pageId,
        parentId = null,
        sort = lastSort,
        updatedUtcMs = nowUtcMs,
      )
    }
    return AppointmentNotePageOutput(
      page = page,
      blocks = listOf(textBlock) + placedAttachments,
    )
  }

  fun summarize(pageId: String, blocks: List<BlockRecord>): AppointmentNoteSummaryUi {
    val imageCount = blocks.count { it.type == BlockType.IMAGE }
    val fileCount = blocks.count { it.type == BlockType.FILE }
    val lines = blocks
      .asSequence()
      .filter { it.type != BlockType.IMAGE && it.type != BlockType.FILE }
      .flatMap { it.text.lineSequence() }
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .take(MAX_PREVIEW_LINES)
      .toList()
    val preview = lines
      .takeIf { it.isNotEmpty() }
      ?.joinToString("\n")
      ?.truncateSafe(MAX_PREVIEW_CHARS)
      ?.trimEnd()
      ?.takeIf { it.isNotEmpty() }
    return AppointmentNoteSummaryUi(
      pageId = pageId,
      previewText = preview,
      imageCount = imageCount,
      fileCount = fileCount,
    )
  }

  private fun String.truncateSafe(maxChars: Int): String =
    take(maxChars).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
}
