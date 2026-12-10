package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockType

/** Pure block editing operations applied to [PageEditorState]. */
sealed interface BlockOp {
  data class SetText(
    val blockId: String,
    val text: String,
    val cursorOffset: Int = text.length,
  ) : BlockOp

  data class Split(
    val blockId: String,
    val at: Int,
    val newBlockId: String,
  ) : BlockOp

  data class MergeWithPrevious(val blockId: String) : BlockOp

  data class ChangeType(val blockId: String, val newType: BlockType) : BlockOp

  data class Move(val blockId: String, val toIndex: Int) : BlockOp

  data class Indent(val blockId: String) : BlockOp

  data class Outdent(val blockId: String) : BlockOp

  data class Delete(val blockId: String) : BlockOp

  data class ToggleChecked(val blockId: String) : BlockOp
}
