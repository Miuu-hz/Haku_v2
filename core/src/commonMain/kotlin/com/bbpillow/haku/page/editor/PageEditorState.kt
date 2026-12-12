package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageRules

/**
 * Pure Kotlin grapheme-cluster and surrogate-pair boundary helpers.
 * Ensures Thai combining vowels/tone marks/sara-am and multi-code-unit emoji
 * (surrogate pairs, variation selectors, skin tones, flags, ZWJ sequences) are never split.
 */
object GraphemeBoundary {
  /**
   * Snaps [rawIndex] to a valid grapheme boundary within `0..text.length`.
   * If [rawIndex] falls inside a cluster, snaps forward to the end of that cluster.
   */
  fun snapForward(text: String, rawIndex: Int): Int {
    val target = rawIndex.coerceIn(0, text.length)
    if (target == 0 || target == text.length) return target
    var pos = 0
    while (pos < target) {
      pos = nextGraphemeEnd(text, pos)
    }
    return pos
  }

  /** Returns the exclusive UTF-16 index of the grapheme cluster starting at [start]. */
  fun nextGraphemeEnd(text: String, start: Int): Int {
    if (start >= text.length) return text.length
    val firstCp = codePointAt(text, start)
    var i = start + charCount(firstCp)
    if (firstCp == '\r'.code && i < text.length && text[i] == '\n') {
      return i + 1
    }
    if (isRegionalIndicator(firstCp) && i < text.length) {
      val secondCp = codePointAt(text, i)
      if (isRegionalIndicator(secondCp)) {
        i += charCount(secondCp)
      }
    }
    while (i < text.length) {
      val nextCp = codePointAt(text, i)
      if (nextCp == ZWJ) {
        i += 1
        if (i < text.length) {
          val joinedCp = codePointAt(text, i)
          i += charCount(joinedCp)
        }
      } else if (isClusterContinuation(nextCp)) {
        i += charCount(nextCp)
      } else {
        break
      }
    }
    return i
  }

  private fun codePointAt(text: String, index: Int): Int {
    val c1 = text[index]
    if (c1.isHighSurrogate() && index + 1 < text.length) {
      val c2 = text[index + 1]
      if (c2.isLowSurrogate()) {
        return 0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
      }
    }
    return c1.code
  }

  private fun charCount(cp: Int): Int = if (cp >= 0x10000) 2 else 1

  private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

  private fun isClusterContinuation(cp: Int): Boolean =
    cp == 0x0E31 ||
      cp == 0x0E33 ||
      cp in 0x0E34..0x0E3A ||
      cp in 0x0E47..0x0E4E ||
      cp in 0x0300..0x036F ||
      cp in 0x1AB0..0x1AFF ||
      cp in 0x1DC0..0x1DFF ||
      cp in 0x20D0..0x20FF ||
      cp in 0xFE20..0xFE2F ||
      cp == ZWNJ ||
      cp in 0xFE00..0xFE0F ||
      cp in 0xE0100..0xE01EF ||
      cp in 0x1F3FB..0x1F3FF ||
      cp in 0xE0020..0xE007F

  private const val ZWNJ = 0x200C
  private const val ZWJ = 0x200D
}

/**
 * Immutable pure-Kotlin state for editing a page's blocks.
 * All mutations return a new [PageEditorState] and leave no-op commands unchanged.
 */
data class PageEditorState(
  val pageId: String,
  val title: String = "",
  val blocks: List<BlockRecord> = emptyList(),
  val focusedBlockId: String? = null,
  val cursorOffset: Int = 0,
  val undoStack: UndoStack = UndoStack(),
) {
  fun apply(op: BlockOp, nowUtcMs: Long): PageEditorState = when (op) {
    is BlockOp.SetText -> applySetText(op, nowUtcMs)
    is BlockOp.Split -> applySplit(op, nowUtcMs)
    is BlockOp.MergeWithPrevious -> applyMergeWithPrevious(op, nowUtcMs)
    is BlockOp.ChangeType -> applyChangeType(op, nowUtcMs)
    is BlockOp.Move -> applyMove(op, nowUtcMs)
    is BlockOp.Indent -> applyIndent(op, nowUtcMs)
    is BlockOp.Outdent -> applyOutdent(op, nowUtcMs)
    is BlockOp.Delete -> applyDelete(op, nowUtcMs)
    is BlockOp.ToggleChecked -> applyToggleChecked(op, nowUtcMs)
  }

  fun undo(): PageEditorState {
    val popped = undoStack.popUndo(snapshot()) ?: return this
    val (prev, nextStack) = popped
    return copy(
      blocks = prev.blocks,
      focusedBlockId = prev.focusedBlockId,
      cursorOffset = prev.cursorOffset,
      undoStack = nextStack,
    )
  }

  fun redo(): PageEditorState {
    val popped = undoStack.popRedo(snapshot()) ?: return this
    val (next, nextStack) = popped
    return copy(
      blocks = next.blocks,
      focusedBlockId = next.focusedBlockId,
      cursorOffset = next.cursorOffset,
      undoStack = nextStack,
    )
  }

  fun toMarkdown(includeTitle: Boolean = true): String {
    val lines = mutableListOf<String>()
    if (includeTitle && title.isNotBlank()) {
      lines += "# $title"
    }
    val toggleIds = blocks.asSequence()
      .filter { it.type == BlockType.TOGGLE }
      .map { it.id }
      .toSet()
    val childrenByParent = blocks
      .filter { it.parentId != null && it.parentId in toggleIds }
      .groupBy { it.parentId!! }

    for (block in blocks) {
      if (block.parentId != null && block.parentId in toggleIds) continue
      if (block.type == BlockType.TOGGLE) {
        val children = childrenByParent[block.id].orEmpty()
        lines += buildString {
          append("<details>\n<summary>")
          append(block.text)
          append("</summary>")
          for (child in children) {
            append('\n')
            append(renderSingleMarkdownBlock(child))
          }
          append("\n</details>")
        }
      } else {
        lines += renderSingleMarkdownBlock(block)
      }
    }
    return lines.joinToString("\n\n")
  }

  fun toPlainText(includeTitle: Boolean = true): String {
    val lines = mutableListOf<String>()
    if (includeTitle && title.isNotBlank()) {
      lines += title
    }
    for (block in blocks) {
      if (block.text.isEmpty()) continue
      val prefix = if (block.parentId != null) "  " else ""
      lines += "$prefix${block.text}"
    }
    return lines.joinToString("\n")
  }

  private fun snapshot(): EditorSnapshot =
    EditorSnapshot(blocks = blocks, focusedBlockId = focusedBlockId, cursorOffset = cursorOffset)

  private fun recordAndReplace(
    nextBlocks: List<BlockRecord>,
    nextFocusId: String?,
    nextCursor: Int,
    mergeKey: String?,
    nowUtcMs: Long,
  ): PageEditorState = copy(
    blocks = nextBlocks,
    focusedBlockId = nextFocusId,
    cursorOffset = nextCursor,
    undoStack = undoStack.record(snapshot(), mergeKey = mergeKey, timestampMs = nowUtcMs),
  )

  private fun applySetText(op: BlockOp.SetText, nowUtcMs: Long): PageEditorState {
    val idx = indexOfBlock(op.blockId) ?: return this
    require(op.text.length <= PageRules.MAX_BLOCK_TEXT_CHARS) {
      "block text exceeds ${PageRules.MAX_BLOCK_TEXT_CHARS} chars (${op.text.length})"
    }
    val current = blocks[idx]
    val nextCursor = op.cursorOffset.coerceIn(0, op.text.length)
    if (current.text == op.text) {
      return if (focusedBlockId == op.blockId && cursorOffset == nextCursor) {
        this
      } else {
        copy(focusedBlockId = op.blockId, cursorOffset = nextCursor)
      }
    }
    val updated = current.copy(text = op.text, updatedUtcMs = nowUtcMs)
    val nextBlocks = blocks.toMutableList().apply { set(idx, updated) }
    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = op.blockId,
      nextCursor = nextCursor,
      mergeKey = "typing:${op.blockId}",
      nowUtcMs = nowUtcMs,
    )
  }

  private fun applySplit(op: BlockOp.Split, nowUtcMs: Long): PageEditorState {
    val idx = indexOfBlock(op.blockId) ?: return this
    require(blocks.size < PageRules.MAX_BLOCKS_PER_PAGE) {
      "page block count cannot exceed ${PageRules.MAX_BLOCKS_PER_PAGE}"
    }
    require(op.newBlockId.isNotBlank()) { "newBlockId must not be blank" }
    require(blocks.none { it.id == op.newBlockId }) { "duplicate block id ${op.newBlockId}" }

    val current = blocks[idx]
    val splitAt = GraphemeBoundary.snapForward(current.text, op.at)
    val leftText = current.text.substring(0, splitAt)
    val rightText = current.text.substring(splitAt)

    val nextSibling = blocks.getOrNull(idx + 1)
    val newParentId = if (current.type == BlockType.TOGGLE && nextSibling?.parentId == current.id) {
      current.id
    } else {
      current.parentId
    }
    val newType = if (current.type == BlockType.TODO) BlockType.TODO else BlockType.TEXT

    val leftBlock = current.copy(text = leftText, updatedUtcMs = nowUtcMs)
    val tentativeSort = FractionalIndex.betweenOrNull(current.sort, nextSibling?.sort)
    val rightBlock = BlockRecord(
      id = op.newBlockId,
      pageId = pageId,
      parentId = newParentId,
      sort = tentativeSort ?: 0.0,
      type = newType,
      text = rightText,
      checked = false,
      taskId = null,
      props = "{}",
      updatedUtcMs = nowUtcMs,
    )

    val rawNext = blocks.toMutableList().apply {
      set(idx, leftBlock)
      add(idx + 1, rightBlock)
    }
    val nextBlocks = if (tentativeSort == null) rebalanceSorts(rawNext, nowUtcMs) else rawNext
    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = op.newBlockId,
      nextCursor = 0,
      mergeKey = null,
      nowUtcMs = nowUtcMs,
    )
  }

  private fun applyMergeWithPrevious(op: BlockOp.MergeWithPrevious, nowUtcMs: Long): PageEditorState {
    val idx = indexOfBlock(op.blockId) ?: return this
    if (idx == 0) return this
    val prev = blocks[idx - 1]
    val current = blocks[idx]
    val mergedLen = prev.text.length + current.text.length
    require(mergedLen <= PageRules.MAX_BLOCK_TEXT_CHARS) {
      "merged block text exceeds ${PageRules.MAX_BLOCK_TEXT_CHARS} chars ($mergedLen)"
    }
    val cursorAfter = prev.text.length
    val merged = prev.copy(text = prev.text + current.text, updatedUtcMs = nowUtcMs)
    val nextBlocks = buildList(blocks.size - 1) {
      for (i in blocks.indices) {
        when {
          i == idx - 1 -> add(merged)
          i == idx -> Unit
          blocks[i].parentId == current.id -> {
            val reparentedTo = if (prev.type == BlockType.TOGGLE) prev.id else null
            add(blocks[i].copy(parentId = reparentedTo, updatedUtcMs = nowUtcMs))
          }
          else -> add(blocks[i])
        }
      }
    }
    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = prev.id,
      nextCursor = cursorAfter,
      mergeKey = null,
      nowUtcMs = nowUtcMs,
    )
  }

  private fun applyChangeType(op: BlockOp.ChangeType, nowUtcMs: Long): PageEditorState {
    val idx = indexOfBlock(op.blockId) ?: return this
    val current = blocks[idx]
    if (current.type == op.newType) return this

    val updated = current.copy(
      type = op.newType,
      checked = if (op.newType == BlockType.TODO) current.checked else false,
      updatedUtcMs = nowUtcMs,
    )
    val demotedToggle = current.type == BlockType.TOGGLE && op.newType != BlockType.TOGGLE
    val nextBlocks = blocks.mapIndexed { i, b ->
      when {
        i == idx -> updated
        demotedToggle && b.parentId == current.id -> b.copy(parentId = null, updatedUtcMs = nowUtcMs)
        else -> b
      }
    }
    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = current.id,
      nextCursor = cursorOffset.coerceIn(0, updated.text.length),
      mergeKey = null,
      nowUtcMs = nowUtcMs,
    )
  }

  private fun applyMove(op: BlockOp.Move, nowUtcMs: Long): PageEditorState {
    if (blocks.size <= 1) return this
    val idx = indexOfBlock(op.blockId) ?: return this
    val targetIdx = op.toIndex.coerceIn(0, blocks.lastIndex)
    val current = blocks[idx]

    val groupEnd = if (current.type == BlockType.TOGGLE) {
      var end = idx
      while (end + 1 < blocks.size && blocks[end + 1].parentId == current.id) {
        end++
      }
      end
    } else {
      idx
    }
    val groupSize = groupEnd - idx + 1
    val group = blocks.subList(idx, groupEnd + 1)
    val remaining = blocks.subList(0, idx) + blocks.subList(groupEnd + 1, blocks.size)
    if (remaining.isEmpty()) return this

    val insertAt = if (targetIdx > groupEnd) {
      (targetIdx - groupSize + 1).coerceIn(0, remaining.size)
    } else {
      targetIdx.coerceIn(0, remaining.size)
    }

    val movedGroup = if (current.type != BlockType.TOGGLE && current.parentId != null) {
      val prevInRemaining = remaining.getOrNull(insertAt - 1)
      val staysUnderParent = prevInRemaining != null &&
        (prevInRemaining.id == current.parentId || prevInRemaining.parentId == current.parentId)
      if (staysUnderParent) group else listOf(current.copy(parentId = null, updatedUtcMs = nowUtcMs))
    } else {
      group
    }

    if (insertAt == idx && movedGroup == group) return this

    val prevSort = remaining.getOrNull(insertAt - 1)?.sort
    val nextSort = remaining.getOrNull(insertAt)?.sort
    val assigned = assignContiguousSorts(movedGroup, prevSort, nextSort, nowUtcMs)

    val nextBlocks = if (assigned != null) {
      remaining.subList(0, insertAt) + assigned + remaining.subList(insertAt, remaining.size)
    } else {
      rebalanceSorts(remaining.subList(0, insertAt) + movedGroup + remaining.subList(insertAt, remaining.size), nowUtcMs)
    }

    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = current.id,
      nextCursor = cursorOffset.coerceIn(0, current.text.length),
      mergeKey = null,
      nowUtcMs = nowUtcMs,
    )
  }

  private fun applyIndent(op: BlockOp.Indent, nowUtcMs: Long): PageEditorState {
    val idx = indexOfBlock(op.blockId) ?: return this
    if (idx == 0) return this
    val current = blocks[idx]
    if (current.parentId != null || current.type == BlockType.TOGGLE) return this

    val prev = blocks[idx - 1]
    val targetToggleId = when {
      prev.type == BlockType.TOGGLE -> prev.id
      prev.parentId != null && blocks.any { it.id == prev.parentId && it.type == BlockType.TOGGLE } -> prev.parentId
      else -> null
    } ?: return this

    val updated = current.copy(parentId = targetToggleId, updatedUtcMs = nowUtcMs)
    val nextBlocks = blocks.toMutableList().apply { set(idx, updated) }
    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = current.id,
      nextCursor = cursorOffset.coerceIn(0, current.text.length),
      mergeKey = null,
      nowUtcMs = nowUtcMs,
    )
  }

  private fun applyOutdent(op: BlockOp.Outdent, nowUtcMs: Long): PageEditorState {
    val idx = indexOfBlock(op.blockId) ?: return this
    val current = blocks[idx]
    val oldParentId = current.parentId ?: return this

    val outdented = current.copy(parentId = null, updatedUtcMs = nowUtcMs)
    var lastSiblingIdx = idx
    while (lastSiblingIdx + 1 < blocks.size && blocks[lastSiblingIdx + 1].parentId == oldParentId) {
      lastSiblingIdx++
    }

    val nextBlocks = if (lastSiblingIdx == idx) {
      blocks.toMutableList().apply { set(idx, outdented) }
    } else {
      val remaining = blocks.toMutableList().apply { removeAt(idx) }
      val insertAt = lastSiblingIdx
      val prevSort = remaining.getOrNull(insertAt - 1)?.sort
      val nextSort = remaining.getOrNull(insertAt)?.sort
      val newSort = FractionalIndex.betweenOrNull(prevSort, nextSort)
      if (newSort != null) {
        remaining.add(insertAt, outdented.copy(sort = newSort))
        remaining
      } else {
        remaining.add(insertAt, outdented)
        rebalanceSorts(remaining, nowUtcMs)
      }
    }

    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = current.id,
      nextCursor = cursorOffset.coerceIn(0, current.text.length),
      mergeKey = null,
      nowUtcMs = nowUtcMs,
    )
  }

  private fun applyDelete(op: BlockOp.Delete, nowUtcMs: Long): PageEditorState {
    val idx = indexOfBlock(op.blockId) ?: return this
    val target = blocks[idx]
    val nextBlocks = buildList(blocks.size - 1) {
      for (i in blocks.indices) {
        if (i == idx) continue
        val b = blocks[i]
        if (target.type == BlockType.TOGGLE && b.parentId == target.id) {
          add(b.copy(parentId = null, updatedUtcMs = nowUtcMs))
        } else {
          add(b)
        }
      }
    }
    val (nextFocusId, nextCursor) = when {
      nextBlocks.isEmpty() -> null to 0
      idx > 0 -> nextBlocks[idx - 1].let { it.id to it.text.length }
      else -> nextBlocks[0].id to 0
    }
    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = nextFocusId,
      nextCursor = nextCursor,
      mergeKey = null,
      nowUtcMs = nowUtcMs,
    )
  }

  private fun applyToggleChecked(op: BlockOp.ToggleChecked, nowUtcMs: Long): PageEditorState {
    val idx = indexOfBlock(op.blockId) ?: return this
    val current = blocks[idx]
    if (current.type != BlockType.TODO) return this
    val updated = current.copy(checked = !current.checked, updatedUtcMs = nowUtcMs)
    val nextBlocks = blocks.toMutableList().apply { set(idx, updated) }
    return recordAndReplace(
      nextBlocks = nextBlocks,
      nextFocusId = current.id,
      nextCursor = cursorOffset.coerceIn(0, current.text.length),
      mergeKey = null,
      nowUtcMs = nowUtcMs,
    )
  }

  private fun indexOfBlock(blockId: String): Int? =
    blocks.indexOfFirst { it.id == blockId }.takeIf { it >= 0 }

  private fun assignContiguousSorts(
    group: List<BlockRecord>,
    prevSort: Double?,
    nextSort: Double?,
    nowUtcMs: Long,
  ): List<BlockRecord>? {
    val out = ArrayList<BlockRecord>(group.size)
    var cursor = prevSort
    for (item in group) {
      val next = FractionalIndex.betweenOrNull(cursor, nextSort) ?: return null
      out += item.copy(sort = next, updatedUtcMs = nowUtcMs)
      cursor = next
    }
    return out
  }

  private fun rebalanceSorts(list: List<BlockRecord>, nowUtcMs: Long): List<BlockRecord> {
    val sorts = FractionalIndex.rebalance(list.size)
    return list.mapIndexed { i, b ->
      if (b.sort == sorts[i]) b else b.copy(sort = sorts[i], updatedUtcMs = nowUtcMs)
    }
  }

  private fun renderSingleMarkdownBlock(block: BlockRecord): String = when (block.type) {
    BlockType.TEXT -> block.text
    BlockType.H1 -> "# ${block.text}"
    BlockType.H2 -> "## ${block.text}"
    BlockType.TODO -> if (block.checked) "- [x] ${block.text}" else "- [ ] ${block.text}"
    BlockType.TOGGLE -> "<details>\n<summary>${block.text}</summary>\n</details>"
    BlockType.HAKU_PROPOSAL, BlockType.HAKU_SUMMARY -> "> ${block.text}"
    BlockType.IMAGE -> "[รูป] ${block.text}".trimEnd()
    BlockType.FILE -> "[ไฟล์] ${block.text}".trimEnd()
  }

  companion object {
    /** Computes minimal incremental [BlockWriteOp]s to persist transitions from [before] to [after]. */
    fun diffBlocks(before: List<BlockRecord>, after: List<BlockRecord>): List<BlockWriteOp> {
      val beforeById = before.associateBy { it.id }
      val afterById = after.associateBy { it.id }
      val ops = mutableListOf<BlockWriteOp>()
      for (b in before) {
        if (b.id !in afterById) {
          ops += BlockWriteOp.Delete(b.id)
        }
      }
      for (a in after) {
        if (beforeById[a.id] != a) {
          ops += BlockWriteOp.Upsert(a)
        }
      }
      return ops
    }
  }
}
