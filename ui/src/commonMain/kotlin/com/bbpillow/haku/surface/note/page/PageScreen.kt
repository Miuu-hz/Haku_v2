package com.bbpillow.haku.surface.note.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageProperties
import com.bbpillow.haku.page.PageProps
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.HakuBlocks
import com.bbpillow.haku.page.ProposalDraft
import com.bbpillow.haku.page.editor.BlockTreeRules
import com.bbpillow.haku.page.editor.PageEditorState
import com.bbpillow.haku.page.editor.SlashMenu
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.task.TaskRecord

/**
 * State-hoisted Notion-style block page editor screen.
 * The editing toolbar renders only while the IME is visible and a block is focused.
 */
@Composable
fun PageScreen(
  state: PageEditorState,
  props: PageProps,
  categories: List<CategoryRecord>,
  syncRevision: Int,
  focusTitleOnStart: Boolean,
  saveError: String?,
  onBack: () -> Unit,
  onTitleChange: (String) -> Unit,
  onFocusTitle: () -> Unit,
  onTitleNext: () -> Unit,
  onFocusBlock: (blockId: String, cursor: Int) -> Unit,
  onSetBlockText: (blockId: String, text: String, cursor: Int) -> Unit,
  onSplitBlock: (blockId: String, textBeforeSplit: String, at: Int) -> Unit,
  onMergeBlockWithPrevious: (blockId: String) -> Unit,
  onChangeBlockType: (blockId: String, type: BlockType) -> Unit,
  onToggleChecked: (blockId: String) -> Unit,
  onToggleExpanded: (blockId: String) -> Unit,
  onIndentBlock: (blockId: String) -> Unit,
  onOutdentBlock: (blockId: String) -> Unit,
  onDeleteBlock: (blockId: String) -> Unit,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  onSlashPick: (blockId: String, type: BlockType) -> Unit,
  onCategoryChange: (String?) -> Unit,
  onTagsChange: (List<String>) -> Unit,
  onAiExternalChange: (Boolean) -> Unit,
  onHideTitleChange: (Boolean) -> Unit = {},
  onDeletePage: () -> Unit,
  onTapEmptyArea: () -> Unit,
  /** Tasks behind linked TODO blocks (by task id); checked/due/assignee are read from them, never from the block. */
  linkedTasks: Map<String, TaskRecord> = emptyMap(),
  chipsOf: (TaskRecord) -> List<String> = { emptyList() },
  chipsOfDraft: (ProposalDraft) -> List<String> = { emptyList() },
  onLinkTask: (blockId: String) -> Unit = {},
  onProposeTask: (blockId: String) -> Unit = {},
  onAcceptProposal: (blockId: String) -> Unit = {},
  onRejectProposal: (blockId: String) -> Unit = {},
  onAskPage: (blockId: String) -> Unit = {},
  /** Attach a picture / a document at the focused block (the host opens the system picker); null hides the entry. */
  onAttachImage: ((blockId: String?) -> Unit)? = null,
  onAttachFile: ((blockId: String?) -> Unit)? = null,
  /** How IMAGE/FILE blocks read their bytes; null shows placeholders. */
  attachments: AttachmentRendering? = null,
  /** TASK and JOURNAL pages: rows shown under the page properties. */
  extraRows: (@Composable () -> Unit)? = null,
  onSendToPc: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val listState = rememberLazyListState()
  val titleFocusRequester = remember { FocusRequester() }

  val visibleBlocks = remember(state.blocks) { BlockTreeRules.visibleBlocks(state.blocks) }
  val focusedBlock = remember(state.blocks, state.focusedBlockId) {
    state.focusedBlockId?.let { id -> state.blocks.firstOrNull { it.id == id } }
  }
  val canSplit = state.blocks.size < PageRules.MAX_BLOCKS_PER_PAGE

  LaunchedEffect(focusTitleOnStart) {
    if (focusTitleOnStart) {
      withFrameNanos { }
      runCatching { titleFocusRequester.requestFocus() }
    }
  }

  LaunchedEffect(state.focusedBlockId) {
    val focusedId = state.focusedBlockId ?: return@LaunchedEffect
    val idx = visibleBlocks.indexOfFirst { it.id == focusedId }
    if (idx >= 0) {
      val itemIndex = idx + 2 + (if (extraRows != null) 1 else 0) // items before blocks: __title__, __props__, optional __extra_rows__
      if (listState.layoutInfo.visibleItemsInfo.none { it.index == itemIndex }) {
        listState.animateScrollToItem(itemIndex)
      }
    }
  }

  val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

  // "/" menu: open for one block; byTyping = opened by typing "/" (closes when the "/" is deleted)
  var slashBlockId by remember { mutableStateOf<String?>(null) }
  var slashByTyping by remember { mutableStateOf(false) }
  LaunchedEffect(state.focusedBlockId) {
    if (slashBlockId != state.focusedBlockId) slashBlockId = null
  }
  val slashVisible = imeVisible && focusedBlock != null && slashBlockId == focusedBlock.id
  val slashItems = remember(slashVisible, focusedBlock?.text) {
    if (slashVisible) SlashMenu.filter(SlashMenu.queryOf(focusedBlock?.text.orEmpty()).orEmpty()).filter { slashAvailable(it.key, onAttachImage, onAttachFile) } else emptyList()
  }
  val setBlockTextWithSlash: (String, String, Int) -> Unit = { id, text, cursor ->
    val previous = state.blocks.firstOrNull { it.id == id }?.text.orEmpty()
    if (SlashMenu.opensOnTyping(previous, text)) {
      slashBlockId = id
      slashByTyping = true
    } else if (slashBlockId == id) {
      val slashDeleted = slashByTyping && SlashMenu.queryOf(text) == null
      if (slashDeleted || SlashMenu.shouldCloseOnTyping(text)) slashBlockId = null
    }
    onSetBlockText(id, text, cursor)
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(HakuColors.Bg)
      .imePadding()
      .onPreviewKeyEvent { e ->
        val escape = e.key == Key.Escape && slashBlockId != null
        if (escape && e.type == KeyEventType.KeyUp) slashBlockId = null
        escape
      },
  ) {
    PageTopBar(
      breadcrumb = PageProperties.breadcrumb(props, categories),
      aiExternal = props.aiExternal,
      onBack = onBack,
      onDeletePage = onDeletePage,
      onSendToPc = onSendToPc,
    )

    if (saveError != null) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp, vertical = 4.dp)
          .background(HakuColors.OrangeSoft, HakuRadius.Chip)
          .padding(horizontal = 12.dp, vertical = 8.dp),
      ) {
        Text(
          text = saveError,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.OrangeInk,
        )
      }
    }

    LazyColumn(
      modifier = Modifier.weight(1f).fillMaxWidth(),
      state = listState,
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
    ) {
      item(key = "__title__") {
        PageTitleField(
          title = state.title,
          onTitleChange = onTitleChange,
          onFocusTitle = onFocusTitle,
          onTitleNext = onTitleNext,
          focusRequester = titleFocusRequester,
        )
      }

      item(key = "__props__") {
        PagePropertyRows(
          props = props,
          categories = categories,
          onCategoryChange = onCategoryChange,
          onTagsChange = onTagsChange,
          onAiExternalChange = onAiExternalChange,
          onHideTitleChange = onHideTitleChange,
        )
      }

      if (extraRows != null) item(key = "__extra_rows__") { extraRows() }

      items(items = visibleBlocks, key = { it.id }) { block ->
        val isFocused = block.id == state.focusedBlockId
        val showEmptyHint = isFocused || visibleBlocks.size == 1
        val linked = block.taskId?.let { linkedTasks[it] }
        BlockRow(
          // a linked TODO shows the task's done state; the block itself never stores it
          block = if (linked != null) block.copy(checked = linked.doneUtcMs != null) else block,
          chips = when {
            linked != null -> chipsOf(linked)
            block.type == BlockType.HAKU_PROPOSAL -> HakuBlocks.decodeDraft(block.props)?.let(chipsOfDraft).orEmpty()
            else -> emptyList()
          },
          isFocused = isFocused,
          cursorOffset = if (isFocused) state.cursorOffset else 0,
          syncRevision = syncRevision,
          canSplit = canSplit,
          // only the focused row has a text field, so skip the O(n) check for the others
          canMergeWithPrevious = isFocused && BlockTreeRules.canMergeWithPrevious(state.blocks, block.id),
          showEmptyHint = showEmptyHint,
          onFocus = onFocusBlock,
          onSetText = setBlockTextWithSlash,
          onSplit = onSplitBlock,
          onMergeWithPrevious = onMergeBlockWithPrevious,
          onToggleChecked = onToggleChecked,
          onToggleExpanded = onToggleExpanded,
          onAcceptProposal = onAcceptProposal,
          onRejectProposal = onRejectProposal,
          attachments = attachments,
          onDeleteBlock = onDeleteBlock,
        )
      }

      item(key = "__bottom_tap__") {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 160.dp)
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              onClick = onTapEmptyArea,
            )
            .padding(top = 12.dp),
          contentAlignment = Alignment.TopStart,
        ) {
          if (visibleBlocks.isEmpty()) {
            Text(
              text = "แตะเพื่อเริ่มเขียน…",
              style = MaterialTheme.typography.bodyLarge,
              color = HakuColors.Muted,
            )
          }
        }
      }
    }

    if (slashVisible) {
      SlashMenuPanel(
        items = slashItems,
        onPick = { item ->
          val type = item.blockType
          if (focusedBlock != null && item.isAction) {
            slashBlockId = null
            when (item.key) {
              "totask" -> onLinkTask(focusedBlock.id)
              "assign" -> onProposeTask(focusedBlock.id)
              "ask" -> onAskPage(focusedBlock.id)
              "image" -> onAttachImage?.invoke(focusedBlock.id)
              "file" -> onAttachFile?.invoke(focusedBlock.id)
            }
          } else if (type != null && focusedBlock != null) {
            slashBlockId = null
            onSlashPick(focusedBlock.id, type)
          }
        },
      )
    }

    if (imeVisible && focusedBlock != null) {
      PageEditorToolbar(
        currentType = focusedBlock.type,
        canIndent = BlockTreeRules.canIndent(state.blocks, focusedBlock.id),
        canOutdent = BlockTreeRules.canOutdent(state.blocks, focusedBlock.id),
        canMergeWithPrevious = BlockTreeRules.canMergeWithPrevious(state.blocks, focusedBlock.id),
        canUndo = state.undoStack.canUndo,
        canRedo = state.undoStack.canRedo,
        slashOpen = slashBlockId == focusedBlock.id,
        onToggleSlash = {
          if (slashBlockId == focusedBlock.id) {
            slashBlockId = null
          } else {
            slashBlockId = focusedBlock.id
            slashByTyping = false
          }
        },
        onChangeType = { type -> onChangeBlockType(focusedBlock.id, type) },
        onIndent = { onIndentBlock(focusedBlock.id) },
        onOutdent = { onOutdentBlock(focusedBlock.id) },
        onMergeWithPrevious = { onMergeBlockWithPrevious(focusedBlock.id) },
        onUndo = onUndo,
        onRedo = onRedo,
        onDeleteBlock = { onDeleteBlock(focusedBlock.id) },
        onAttachImage = onAttachImage?.let { f -> { f(focusedBlock.id) } },
        onAttachFile = onAttachFile?.let { f -> { f(focusedBlock.id) } },
      )
    }
  }
}

private fun slashAvailable(key: String, image: Any?, file: Any?): Boolean = when (key) {
  "image" -> image != null
  "file" -> file != null
  else -> true
}

@Composable
private fun PageTitleField(
  title: String,
  onTitleChange: (String) -> Unit,
  onFocusTitle: () -> Unit,
  onTitleNext: () -> Unit,
  focusRequester: FocusRequester,
) {
  val titleStyle = MaterialTheme.typography.headlineMedium.copy(color = HakuColors.Ink)
  BasicTextField(
    value = title,
    onValueChange = { raw ->
      val cleaned = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').take(PageRules.MAX_TITLE_CHARS)
      onTitleChange(cleaned)
    },
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 48.dp)
      .focusRequester(focusRequester)
      .onFocusChanged { if (it.isFocused) onFocusTitle() }
      .padding(top = 4.dp, bottom = 10.dp),
    textStyle = titleStyle,
    singleLine = true,
    cursorBrush = SolidColor(HakuColors.Ink),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
    keyboardActions = KeyboardActions(onNext = { onTitleNext() }),
    decorationBox = { innerTextField ->
      Box(contentAlignment = Alignment.CenterStart) {
        if (title.isEmpty()) {
          Text(
            text = "ไม่มีชื่อ",
            style = titleStyle,
            color = HakuColors.Muted,
          )
        }
        innerTextField()
      }
    },
  )
}
