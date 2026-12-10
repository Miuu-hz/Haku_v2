package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockRecord

/** Snapshot of editable block list and cursor focus for undo/redo. */
data class EditorSnapshot(
  val blocks: List<BlockRecord>,
  val focusedBlockId: String?,
  val cursorOffset: Int,
)

/** One entry on the undo stack, optionally coalescing consecutive typing within 1 second. */
data class UndoEntry(
  val before: EditorSnapshot,
  val mergeKey: String?,
  val timestampMs: Long,
)

/**
 * In-memory bounded undo/redo stack for a single page editor session.
 * Consecutive typing operations sharing the same [mergeKey] within [typingMergeWindowMs]
 * collapse into one undo step, keeping the pre-edit snapshot from the start of the burst.
 */
data class UndoStack(
  val undoEntries: List<UndoEntry> = emptyList(),
  val redoEntries: List<EditorSnapshot> = emptyList(),
  val maxDepth: Int = MAX_DEPTH,
  val typingMergeWindowMs: Long = TYPING_MERGE_WINDOW_MS,
) {
  init {
    require(maxDepth > 0) { "maxDepth must be > 0" }
    require(typingMergeWindowMs >= 0L) { "typingMergeWindowMs must be >= 0" }
  }

  val canUndo: Boolean get() = undoEntries.isNotEmpty()
  val canRedo: Boolean get() = redoEntries.isNotEmpty()
  val size: Int get() = undoEntries.size

  fun record(before: EditorSnapshot, mergeKey: String?, timestampMs: Long): UndoStack {
    if (mergeKey != null && undoEntries.isNotEmpty()) {
      val last = undoEntries.last()
      val delta = timestampMs - last.timestampMs
      if (last.mergeKey == mergeKey && delta in 0L..typingMergeWindowMs) {
        val merged = last.copy(timestampMs = timestampMs)
        return copy(
          undoEntries = undoEntries.dropLast(1) + merged,
          redoEntries = emptyList(),
        )
      }
    }
    val nextEntries = (undoEntries + UndoEntry(before, mergeKey, timestampMs)).takeLast(maxDepth)
    return copy(undoEntries = nextEntries, redoEntries = emptyList())
  }

  fun popUndo(current: EditorSnapshot): Pair<EditorSnapshot, UndoStack>? {
    val last = undoEntries.lastOrNull() ?: return null
    val nextRedo = (redoEntries + current).takeLast(maxDepth)
    return last.before to copy(
      undoEntries = undoEntries.dropLast(1),
      redoEntries = nextRedo,
    )
  }

  fun popRedo(current: EditorSnapshot): Pair<EditorSnapshot, UndoStack>? {
    val next = redoEntries.lastOrNull() ?: return null
    val nextUndo = (undoEntries + UndoEntry(current, mergeKey = null, timestampMs = 0L)).takeLast(maxDepth)
    return next to copy(
      undoEntries = nextUndo,
      redoEntries = redoEntries.dropLast(1),
    )
  }

  companion object {
    const val MAX_DEPTH = 50
    const val TYPING_MERGE_WINDOW_MS = 1_000L
  }
}
