package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockType

/**
 * One row of the "/" menu. [blockType] is null for items that are not built yet ([comingSoon] = true):
 * they are listed greyed with "เร็ว ๆ นี้" and cannot be picked.
 */
data class SlashMenuItem(
  val key: String,
  val label: String,
  val keywords: List<String>,
  val blockType: BlockType?,
  /** Not a block type: the host runs it on the focused block (e.g. "totask"). */
  val isAction: Boolean = false,
) {
  val comingSoon: Boolean get() = blockType == null && !isAction
}

/** Pure rules for the "/" menu: which items exist, how a typed query filters them, when it opens or closes. */
object SlashMenu {
  val items: List<SlashMenuItem> = listOf(
    SlashMenuItem("text", "ข้อความ", listOf("text", "paragraph", "ธรรมดา"), BlockType.TEXT),
    SlashMenuItem("h1", "หัวข้อ 1", listOf("h1", "heading", "title", "ใหญ่"), BlockType.H1),
    SlashMenuItem("h2", "หัวข้อ 2", listOf("h2", "heading", "subtitle", "รอง"), BlockType.H2),
    SlashMenuItem("todo", "รายการเช็ก", listOf("todo", "check", "checkbox", "task", "เช็ก", "ติ๊ก"), BlockType.TODO),
    SlashMenuItem("toggle", "สลับซ่อน", listOf("toggle", "collapse", "ซ่อน", "พับ"), BlockType.TOGGLE),
    SlashMenuItem("totask", "สร้างงานจากรายการนี้", listOf("task", "assign", "งาน", "มอบ", "@"), null, isAction = true),
    SlashMenuItem("assign", "มอบงานแล้วตามให้", listOf("assign", "follow", "มอบ", "ตาม"), null, isAction = true),
    SlashMenuItem("ask", "ถามเกี่ยวกับหน้านี้", listOf("ask", "haku", "ถาม"), null, isAction = true),
    SlashMenuItem("image", "รูป", listOf("image", "photo", "picture", "รูปภาพ", "ภาพ", "แนบ"), null, isAction = true),
    SlashMenuItem("file", "ไฟล์", listOf("file", "pdf", "doc", "docx", "xlsx", "เอกสาร", "แนบ"), null, isAction = true),
    SlashMenuItem("meeting", "สรุปประชุมจากเสียง", listOf("meeting", "voice", "summary", "ประชุม", "เสียง", "สรุป"), null),
    SlashMenuItem("schedule", "ใส่ลงตารางเวลา", listOf("schedule", "calendar", "ตารางเวลา", "นัด"), null),
    SlashMenuItem("database", "ฐานข้อมูลแบบตาราง", listOf("database", "table", "ฐานข้อมูล", "ตาราง"), null),
  )

  /** Text after the leading "/", or null when [blockText] does not start with "/". */
  fun queryOf(blockText: String): String? =
    if (blockText.startsWith("/")) blockText.substring(1) else null

  /** The menu opens by typing only when the block was empty before the "/" appeared. */
  fun opensOnTyping(previousText: String, newText: String): Boolean =
    previousText.isEmpty() && newText.startsWith("/")

  /** Substring match, case-insensitive, on the label or any keyword. Blank query lists everything. */
  fun filter(query: String): List<SlashMenuItem> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return items
    return items.filter { item ->
      item.label.lowercase().contains(q) || item.keywords.any { it.lowercase().contains(q) }
    }
  }

  /** A space typed after "/..." with nothing left to match closes the menu (the typed text stays). */
  fun shouldCloseOnTyping(blockText: String): Boolean {
    val q = queryOf(blockText) ?: return false
    return q.any { it.isWhitespace() } && filter(q).isEmpty()
  }

  /** What stays in the block after a pick: a "/..." text is cleared, any other text is kept. */
  fun textAfterPick(blockText: String): String =
    if (blockText.startsWith("/")) "" else blockText
}

/**
 * Applies a slash-menu pick as ONE undo step: changes the type of [blockId] and sets its text to
 * [remainingText] together, so undo restores both the type and the "/..." text.
 */
fun PageEditorState.applySlashPick(
  blockId: String,
  type: BlockType,
  remainingText: String,
  nowUtcMs: Long,
): PageEditorState {
  val changed = apply(BlockOp.ChangeType(blockId, type), nowUtcMs)
    .apply(BlockOp.SetText(blockId, remainingText, remainingText.length), nowUtcMs)
  if (changed.blocks == blocks) return this
  val before = EditorSnapshot(blocks = blocks, focusedBlockId = focusedBlockId, cursorOffset = cursorOffset)
  return changed.copy(undoStack = undoStack.record(before, mergeKey = null, timestampMs = nowUtcMs))
}
