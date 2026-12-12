package com.bbpillow.haku.surface.note.page

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.editor.BlockInputInterpreter
import com.bbpillow.haku.page.editor.BlockInputInterpreter.Action
import com.bbpillow.haku.page.editor.ToggleProps
import com.bbpillow.haku.page.summary.SummaryBlocks
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * Renders one block row in [PageScreen].
 * Every composed row is a [BasicTextField] (LazyColumn composes only visible rows), so moving
 * focus between blocks never closes the soft keyboard.
 */
@Composable
internal fun BlockRow(
  block: BlockRecord,
  isFocused: Boolean,
  cursorOffset: Int,
  syncRevision: Int,
  canSplit: Boolean,
  canMergeWithPrevious: Boolean,
  showEmptyHint: Boolean,
  onFocus: (blockId: String, cursor: Int) -> Unit,
  onSetText: (blockId: String, text: String, cursor: Int) -> Unit,
  onSplit: (blockId: String, textBeforeSplit: String, at: Int) -> Unit,
  onMergeWithPrevious: (blockId: String) -> Unit,
  onToggleChecked: (blockId: String) -> Unit,
  onToggleExpanded: (blockId: String) -> Unit,
  /** Assignee/due chips of a linked task, read from the task (empty when not linked). */
  chips: List<String> = emptyList(),
  onAcceptProposal: (blockId: String) -> Unit = {},
  onRejectProposal: (blockId: String) -> Unit = {},
  /** IMAGE/FILE blocks: how to read the attachment, and removing the block. */
  attachments: AttachmentRendering? = null,
  onDeleteBlock: (blockId: String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val topPadding = when (block.type) {
    BlockType.H1 -> 12.dp
    BlockType.H2 -> 10.dp
    else -> 2.dp
  }
  val indentStart = if (block.parentId != null) 28.dp else 0.dp
  val textStyle = blockTextStyle(block)
  val placeholder = blockPlaceholder(block.type, showEmptyHint)

  if (block.type == BlockType.HAKU_PROPOSAL) {
    ProposalCard(
      label = if (SummaryBlocks.isSummaryDraft(block)) SummaryBlocks.DRAFT_LABEL else "Haku ร่างงานให้",
      title = block.text,
      chips = chips,
      onAccept = { onAcceptProposal(block.id) },
      onReject = { onRejectProposal(block.id) },
      modifier = modifier.padding(start = indentStart, top = 6.dp, bottom = 6.dp),
    )
    return
  }

  if (block.type == BlockType.FILE) {
    FileAttachmentRow(block, attachments, onDelete = { onDeleteBlock(block.id) }, modifier = modifier.padding(start = indentStart))
    return
  }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(start = indentStart, top = topPadding),
    verticalAlignment = Alignment.Top,
    horizontalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    when (block.type) {
      BlockType.TODO -> TodoCheckboxControl(
        checked = block.checked,
        onToggle = { onToggleChecked(block.id) },
      )
      BlockType.TOGGLE -> ToggleArrowControl(
        expanded = ToggleProps.isExpanded(block.props),
        onToggle = { onToggleExpanded(block.id) },
      )
      else -> Unit
    }

    // every visible row is a real field so focus moves field-to-field and the keyboard never closes on Enter
    Column(Modifier.weight(1f)) {
      // the caption below is the block's text field, so it edits, splits and merges like any other row
      if (block.type == BlockType.IMAGE) ImageThumbnail(block, attachments, onDelete = { onDeleteBlock(block.id) })
      BlockField(
        block = block,
        isFocused = isFocused,
        textStyle = textStyle,
        placeholder = placeholder,
        cursorOffset = cursorOffset,
        syncRevision = syncRevision,
        canSplit = canSplit,
        canMergeWithPrevious = canMergeWithPrevious,
        onFocus = onFocus,
        onSetText = onSetText,
        onSplit = onSplit,
        onMergeWithPrevious = onMergeWithPrevious,
        modifier = Modifier.fillMaxWidth(),
      )
      val shownChips = if (block.type == BlockType.HAKU_SUMMARY) SummaryBlocks.chips(block) else chips
      if (shownChips.isNotEmpty()) TaskChips(shownChips)
    }
  }
}

@Composable
private fun BlockField(
  block: BlockRecord,
  isFocused: Boolean,
  textStyle: TextStyle,
  placeholder: String?,
  cursorOffset: Int,
  syncRevision: Int,
  canSplit: Boolean,
  canMergeWithPrevious: Boolean,
  onFocus: (blockId: String, cursor: Int) -> Unit,
  onSetText: (blockId: String, text: String, cursor: Int) -> Unit,
  onSplit: (blockId: String, textBeforeSplit: String, at: Int) -> Unit,
  onMergeWithPrevious: (blockId: String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val focusRequester = remember(block.id) { FocusRequester() }
  var hasSystemFocus by remember(block.id) { mutableStateOf(false) }
  val isFocusedNow by rememberUpdatedState(isFocused)
  var fieldValue by remember(block.id) {
    mutableStateOf(
      TextFieldValue(
        text = BlockInputInterpreter.toDisplayText(block.text),
        selection = TextRange(BlockInputInterpreter.toDisplayOffset(cursorOffset, block.text.length)),
      ),
    )
  }
  var lastAppliedSync by remember(block.id) { mutableStateOf(syncRevision) }

  LaunchedEffect(block.id, syncRevision, isFocused, block.text) {
    val shown = BlockInputInterpreter.stripSentinel(fieldValue.text)
    val externalOp = syncRevision != lastAppliedSync
    lastAppliedSync = syncRevision
    if (!isFocused) {
      if (shown != block.text) {
        fieldValue = TextFieldValue(
          text = BlockInputInterpreter.toDisplayText(block.text),
          selection = TextRange(BlockInputInterpreter.toDisplayOffset(block.text.length, block.text.length)),
        )
      }
      return@LaunchedEffect
    }
    // a toolbar op (type change, indent, check) keeps the text: keep the user's cursor and any
    // Thai IME composition; only rewrite when the text changed or focus was moved by the editor
    val sameText = shown == block.text
    val keep = sameText && (hasSystemFocus || fieldValue.composition != null)
    if ((externalOp || !hasSystemFocus) && !keep) {
      fieldValue = TextFieldValue(
        text = BlockInputInterpreter.toDisplayText(block.text),
        selection = TextRange(BlockInputInterpreter.toDisplayOffset(cursorOffset, block.text.length)),
      )
    }
    if (!hasSystemFocus) runCatching { focusRequester.requestFocus() }
  }

  BasicTextField(
    value = fieldValue,
    onValueChange = { newValue ->
      val action = BlockInputInterpreter.interpret(
        previousLogicalText = block.text,
        newRawText = newValue.text,
        newSelectionStart = newValue.selection.start,
        newSelectionEnd = newValue.selection.end,
        isComposing = newValue.composition != null,
        canSplit = canSplit,
        canMergeWithPrevious = canMergeWithPrevious,
      )
      when (action) {
        is Action.Composing -> {
          // Never overwrite TextFieldValue while IME composition != null (Thai vowels/tone marks).
          fieldValue = newValue
          if (action.logicalText != block.text) {
            onSetText(block.id, action.logicalText, action.logicalText.length)
          }
        }
        is Action.UpdateText -> {
          fieldValue = if (action.needsFieldRewrite) {
            TextFieldValue(
              text = BlockInputInterpreter.toDisplayText(action.logicalText),
              selection = TextRange(BlockInputInterpreter.toDisplayOffset(action.cursorOffset, action.logicalText.length)),
            )
          } else {
            newValue
          }
          if (action.logicalText != block.text) {
            onSetText(block.id, action.logicalText, action.cursorOffset)
          }
        }
        is Action.Split -> {
          onSplit(block.id, action.textBeforeSplit, action.splitAt)
        }
        Action.MergeWithPrevious -> {
          onMergeWithPrevious(block.id)
        }
      }
    },
    modifier = modifier
      .defaultMinSize(minHeight = 44.dp)
      .focusRequester(focusRequester)
      .onFocusChanged { state ->
        hasSystemFocus = state.isFocused
        if (state.isFocused && !isFocusedNow) {
          // user tapped this row: the field already placed the cursor where they tapped
          onFocus(block.id, (fieldValue.selection.end - 1).coerceIn(0, block.text.length))
        }
      }
      .padding(vertical = 10.dp, horizontal = 2.dp),
    textStyle = textStyle,
    cursorBrush = SolidColor(HakuColors.Ink),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
    decorationBox = { innerTextField ->
      Box(contentAlignment = Alignment.CenterStart) {
        if (BlockInputInterpreter.stripSentinel(fieldValue.text).isEmpty() && placeholder != null) {
          Text(text = placeholder, style = textStyle, color = HakuColors.Muted)
        }
        innerTextField()
      }
    },
  )
}

@Composable
private fun TodoCheckboxControl(
  checked: Boolean,
  onToggle: () -> Unit,
) {
  val label = if (checked) "ยกเลิกติ๊กเสร็จ" else "ติ๊กเสร็จ"
  Box(
    modifier = Modifier
      .size(44.dp)
      .clip(HakuRadius.Button)
      .clickable(role = Role.Checkbox, onClickLabel = label, onClick = onToggle)
      .semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .size(18.dp)
        .clip(HakuRadius.Bar)
        .background(if (checked) HakuColors.Ink else HakuColors.Bg, HakuRadius.Bar)
        .then(if (!checked) Modifier.border(1.6.dp, HakuColors.Grey, HakuRadius.Bar) else Modifier),
      contentAlignment = Alignment.Center,
    ) {
      if (checked) {
        Icon(
          imageVector = HakuIcons.Check,
          contentDescription = null,
          tint = HakuColors.Surface,
          modifier = Modifier.size(13.dp),
        )
      }
    }
  }
}

@Composable
private fun ToggleArrowControl(
  expanded: Boolean,
  onToggle: () -> Unit,
) {
  val label = if (expanded) "ซ่อนเนื้อหา" else "แสดงเนื้อหา"
  Box(
    modifier = Modifier
      .size(44.dp)
      .clip(HakuRadius.Button)
      .clickable(role = Role.Button, onClickLabel = label, onClick = onToggle)
      .semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = HakuIcons.Chevron,
      contentDescription = null,
      tint = HakuColors.Body,
      modifier = Modifier
        .size(16.dp)
        .graphicsLayer { rotationZ = if (expanded) 90f else 0f },
    )
  }
}

@Composable
private fun blockTextStyle(block: BlockRecord): TextStyle = when (block.type) {
  BlockType.H1 -> MaterialTheme.typography.titleLarge.copy(color = HakuColors.Ink)
  BlockType.H2 -> MaterialTheme.typography.titleMedium.copy(color = HakuColors.Ink)
  BlockType.TOGGLE -> MaterialTheme.typography.titleSmall.copy(color = HakuColors.Ink)
  BlockType.TODO -> MaterialTheme.typography.bodyLarge.copy(
    color = if (block.checked) HakuColors.Muted else HakuColors.Ink,
    textDecoration = if (block.checked) TextDecoration.LineThrough else TextDecoration.None,
  )
  else -> MaterialTheme.typography.bodyLarge.copy(color = HakuColors.Ink)
}

private fun blockPlaceholder(type: BlockType, showEmptyHint: Boolean): String? = when (type) {
  BlockType.H1 -> "หัวข้อ 1"
  BlockType.H2 -> "หัวข้อ 2"
  BlockType.TODO -> "สิ่งที่ต้องทำ…"
  BlockType.TOGGLE -> "หัวข้อสลับซ่อน…"
  BlockType.IMAGE -> "คำบรรยายรูป…"
  else -> if (showEmptyHint) "พิมพ์ข้อความ…" else null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskChips(chips: List<String>) {
  FlowRow(
    modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    chips.forEach { StatusChip(text = it, tone = SemanticTone.GREY) }
  }
}

/** "มอบงาน" card: Haku's draft of a task (or, with [label] "ร่างใหม่จาก Haku", new summary text for a summary the user edited). Nothing is a task until ยอมรับ; ไม่เอา just removes the block. */
@Composable
private fun ProposalCard(
  label: String,
  title: String,
  chips: List<String>,
  onAccept: () -> Unit,
  onReject: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(HakuColors.SurfaceSubtle, HakuRadius.Card)
      .border(1.dp, HakuColors.Line, HakuRadius.Card)
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted)
    Text(title, style = MaterialTheme.typography.bodyLarge, color = HakuColors.Ink)
    if (chips.isNotEmpty()) TaskChips(chips)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      CapsuleButton(text = "ยอมรับ", onClick = onAccept)
      CapsuleButton(text = "ไม่เอา", onClick = onReject, outline = true)
    }
  }
}
