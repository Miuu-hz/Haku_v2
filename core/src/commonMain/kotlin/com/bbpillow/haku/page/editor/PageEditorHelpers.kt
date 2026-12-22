package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRules

/** Reads and updates the `expanded` flag inside a TOGGLE block's JSON `props` without external JSON deps. */
object ToggleProps {
  private val EXPANDED_REGEX = Regex("\"expanded\"\\s*:\\s*(true|false)")

  fun isExpanded(props: String): Boolean {
    val match = EXPANDED_REGEX.find(props) ?: return true
    return match.groupValues[1] != "false"
  }

  fun withExpanded(props: String, expanded: Boolean): String {
    if (EXPANDED_REGEX.containsMatchIn(props)) {
      return EXPANDED_REGEX.replaceFirst(props, "\"expanded\":$expanded")
    }
    val trimmed = props.trim()
    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
      return "{\"expanded\":$expanded}"
    }
    val inner = trimmed.substring(1, trimmed.length - 1).trim()
    return if (inner.isEmpty()) {
      "{\"expanded\":$expanded}"
    } else {
      "{\"expanded\":$expanded,$inner}"
    }
  }
}

/** UI tree rules for TOGGLE visibility, indentation, and merge eligibility matching [PageEditorState]. */
object BlockTreeRules {
  fun visibleBlocks(blocks: List<BlockRecord>): List<BlockRecord> {
    val collapsedToggleIds = blocks.asSequence()
      .filter { it.type == BlockType.TOGGLE && !ToggleProps.isExpanded(it.props) }
      .map { it.id }
      .toSet()
    if (collapsedToggleIds.isEmpty()) return blocks
    return blocks.filter { it.parentId == null || it.parentId !in collapsedToggleIds }
  }

  fun indentTargetToggleId(blocks: List<BlockRecord>, blockId: String): String? {
    val idx = blocks.indexOfFirst { it.id == blockId }
    if (idx <= 0) return null
    val current = blocks[idx]
    if (current.parentId != null || current.type == BlockType.TOGGLE) return null
    val prev = blocks[idx - 1]
    return when {
      prev.type == BlockType.TOGGLE -> prev.id
      prev.parentId != null && blocks.any { it.id == prev.parentId && it.type == BlockType.TOGGLE } -> prev.parentId
      else -> null
    }
  }

  fun canIndent(blocks: List<BlockRecord>, blockId: String): Boolean =
    indentTargetToggleId(blocks, blockId) != null

  fun canOutdent(blocks: List<BlockRecord>, blockId: String): Boolean =
    blocks.firstOrNull { it.id == blockId }?.parentId != null

  fun canMergeWithPrevious(blocks: List<BlockRecord>, blockId: String): Boolean {
    val idx = blocks.indexOfFirst { it.id == blockId }
    if (idx <= 0) return false
    return blocks[idx - 1].text.length + blocks[idx].text.length <= PageRules.MAX_BLOCK_TEXT_CHARS
  }
}

data class PageSavePlan(
  val pageToPut: PageRecord?,
  val blockOps: List<BlockWriteOp>,
) {
  val hasChanges: Boolean get() = pageToPut != null || blockOps.isNotEmpty()
}

/** Computes minimal persistence writes for a page and its blocks between saved and current editor state. */
object PageSaveDiff {
  fun cleanTitle(rawTitle: String): String =
    rawTitle.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').take(PageRules.MAX_TITLE_CHARS)

  /** The property fields default to the saved values, so title/block-only callers are unchanged. */
  fun plan(
    savedPage: PageRecord,
    savedBlocks: List<BlockRecord>,
    currentTitle: String,
    currentBlocks: List<BlockRecord>,
    nowUtcMs: Long,
    currentCategoryId: String? = savedPage.categoryId,
    currentTags: List<String> = savedPage.tags,
    currentAiExternal: Boolean = savedPage.aiExternal,
    currentHideTitle: Boolean = savedPage.hideTitle,
  ): PageSavePlan {
    val nextTitle = cleanTitle(currentTitle)
    val nextTags = PageRules.decodeTags(PageRules.encodeTags(currentTags))
    val ops = PageEditorState.diffBlocks(savedBlocks, currentBlocks)
    val propsSame = currentCategoryId == savedPage.categoryId &&
      nextTags == savedPage.tags &&
      currentAiExternal == savedPage.aiExternal &&
      currentHideTitle == savedPage.hideTitle
    if (nextTitle == savedPage.title && propsSame && ops.isEmpty()) {
      return PageSavePlan(pageToPut = null, blockOps = emptyList())
    }
    return PageSavePlan(
      pageToPut = savedPage.copy(
        title = nextTitle,
        categoryId = currentCategoryId,
        tags = nextTags,
        aiExternal = currentAiExternal,
        hideTitle = currentHideTitle,
        updatedUtcMs = nowUtcMs,
      ),
      blockOps = ops,
    )
  }
}
