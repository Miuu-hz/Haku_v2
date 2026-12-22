package com.bbpillow.haku.network.external

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.editor.PageEditorState

/**
 * Pure-KMP block reader and optimistic-locking editor for unlocked NOTE/MEETING pages.
 * Enforces [PageContextSource.mayLeave], protected-block guards, size limits, fractional sort
 * assignment, atomic store commits, and immediate search reindexing.
 */
class ExternalPageEditor(
  private val pages: PageRepository,
  private val pageIndexer: PageIndexer,
  private val newId: () -> String,
) {
  fun readBlocks(
    categories: Set<String>,
    itemId: String,
    cursor: String? = null,
    limit: Int? = null,
  ): ExternalPageBlocksResult {
    val pageId = parsePageId(itemId)
      ?: return ExternalPageBlocksResult.BadRequest("Invalid item_id format.")
    if (limit != null && limit < 1) {
      return ExternalPageBlocksResult.BadRequest("limit must be at least 1.")
    }
    val start = if (cursor.isNullOrBlank()) {
      0
    } else {
      CoreMemorySource.parseCursorStrict(cursor.trim(), 'b')
        ?: return ExternalPageBlocksResult.BadRequest("Invalid cursor format.")
    }
    if (ExternalProjectRecord.ALL_UNLOCKED !in categories) {
      return ExternalPageBlocksResult.NotFound
    }
    val page = pages.page(pageId) ?: return ExternalPageBlocksResult.NotFound
    val pageCtx = PageContextSource(pages, ExternalProjectRecord.unlockedPageIds(categories))
    if (!pageCtx.mayLeave(page)) {
      return ExternalPageBlocksResult.NotFound
    }
    if (!isEditablePageKind(page.kind)) {
      return ExternalPageBlocksResult.BadRequest("Only NOTE and MEETING pages are supported.")
    }
    val revision = pages.revision(page.id) ?: return ExternalPageBlocksResult.NotFound
    val allBlocks = pages.blocks(page.id)
    val effLimit = (limit ?: DEFAULT_READ_BLOCKS_LIMIT).coerceIn(1, MAX_READ_BLOCKS_LIMIT)
    val slice: List<BlockRecord>
    val nextCursor: String?
    if (start >= allBlocks.size) {
      slice = emptyList()
      nextCursor = null
    } else {
      val end = minOf(allBlocks.size, start + effLimit)
      slice = allBlocks.subList(start, end)
      nextCursor = if (end < allBlocks.size) "b:$end" else null
    }
    val mapped = slice.map { block ->
      val (editable, reason) = classifyBlock(block)
      ExternalPageBlockOutput(
        id = block.id,
        parentId = block.parentId,
        sort = block.sort,
        type = block.type.name,
        text = block.text,
        checked = block.checked,
        editable = editable,
        readOnlyReason = reason,
      )
    }
    return ExternalPageBlocksResult.Ok(
      ExternalPageBlocksOutput(
        itemId = itemId,
        title = page.title,
        kind = page.kind.name,
        revision = revision,
        updatedEpochMs = page.updatedUtcMs,
        blocks = mapped,
        nextCursor = nextCursor,
      ),
    )
  }

  fun applyEdit(
    categories: Set<String>,
    input: ExternalPageEditInput,
    nowMs: Long,
  ): ExternalPageEditOutput {
    validateInput(input)?.let { return ExternalPageEditOutput.BadRequest(it) }
    if (ExternalProjectRecord.ALL_UNLOCKED !in categories) {
      return ExternalPageEditOutput.NotFound
    }
    val pageId = parsePageId(input.itemId)
      ?: return ExternalPageEditOutput.BadRequest("Invalid item_id format.")
    val page = pages.page(pageId) ?: return ExternalPageEditOutput.NotFound
    val pageCtx = PageContextSource(pages, ExternalProjectRecord.unlockedPageIds(categories))
    if (!pageCtx.mayLeave(page)) {
      return ExternalPageEditOutput.NotFound
    }
    if (!isEditablePageKind(page.kind)) {
      return ExternalPageEditOutput.BadRequest("Only NOTE and MEETING pages are editable.")
    }
    val currentRevision = pages.revision(page.id) ?: return ExternalPageEditOutput.NotFound
    if (currentRevision != input.expectedRevision) {
      return ExternalPageEditOutput.Conflict(currentRevision, page.updatedUtcMs)
    }

    val existingBlocks = pages.blocks(page.id)
    val existingIds = existingBlocks.mapTo(HashSet()) { it.id }
    for (op in input.ops) {
      if (op is ExternalBlockEditOp.Insert && op.id in existingIds) {
        return ExternalPageEditOutput.BadRequest("Insert id conflicts with an existing block.")
      }
    }

    val working = existingBlocks.toMutableList()
    val clientToRealId = linkedMapOf<String, String>()
    val usedRealIds = HashSet<String>()

    for (op in input.ops) {
      when (op) {
        is ExternalBlockEditOp.Update -> {
          val idx = working.indexOfFirst { it.id == op.id }
          if (idx < 0) return ExternalPageEditOutput.BadRequest("Unknown block id.")
          val target = working[idx]
          if (!classifyBlock(target).first) {
            return ExternalPageEditOutput.BadRequest("Block is read-only.")
          }
          val nextType = if (op.type != null) {
            parseEditableBlockType(op.type) ?: return ExternalPageEditOutput.BadRequest("Invalid block type.")
          } else {
            target.type
          }
          val nextChecked = if (nextType == BlockType.TODO) (op.checked ?: target.checked) else false
          if (target.text != op.text || target.type != nextType || target.checked != nextChecked) {
            working[idx] = target.copy(
              type = nextType,
              text = op.text,
              checked = nextChecked,
              updatedUtcMs = nowMs,
            )
          }
        }
        is ExternalBlockEditOp.Delete -> {
          val idx = working.indexOfFirst { it.id == op.id }
          if (idx < 0) return ExternalPageEditOutput.BadRequest("Unknown block id.")
          val target = working[idx]
          if (!classifyBlock(target).first) {
            return ExternalPageEditOutput.BadRequest("Block is read-only.")
          }
          working.removeAt(idx)
        }
        is ExternalBlockEditOp.Insert -> {
          if (working.size >= PageRules.MAX_BLOCKS_PER_PAGE) {
            return ExternalPageEditOutput.BadRequest("Page block count exceeds ${PageRules.MAX_BLOCKS_PER_PAGE}.")
          }
          val insertAt = if (op.afterId == null) {
            0
          } else {
            val resolvedAfterId = clientToRealId[op.afterId] ?: op.afterId
            val afterIdx = working.indexOfFirst { it.id == resolvedAfterId }
            if (afterIdx < 0) return ExternalPageEditOutput.BadRequest("Unknown after_id.")
            val anchor = working[afterIdx]
            if (anchor.parentId != null) {
              return ExternalPageEditOutput.BadRequest("after_id must reference a top-level block.")
            }
            var pos = afterIdx + 1
            if (anchor.type == BlockType.TOGGLE) {
              while (pos < working.size && working[pos].parentId == anchor.id) {
                pos++
              }
            }
            pos
          }

          var realId = newId()
          while (realId.isBlank() || realId in existingIds || realId in usedRealIds) {
            realId = newId()
          }
          usedRealIds += realId
          clientToRealId[op.id] = realId

          val prevSort = working.getOrNull(insertAt - 1)?.sort
          val nextSort = working.getOrNull(insertAt)?.sort
          val tentativeSort = if (prevSort != null && nextSort != null && prevSort >= nextSort) {
            null
          } else {
            FractionalIndex.betweenOrNull(prevSort, nextSort)
          }
          val newType = parseEditableBlockType(op.type)
            ?: return ExternalPageEditOutput.BadRequest("Invalid block type.")
          val newChecked = if (newType == BlockType.TODO) (op.checked ?: false) else false
          val inserted = BlockRecord(
            id = realId,
            pageId = page.id,
            parentId = null,
            sort = tentativeSort ?: 0.0,
            type = newType,
            text = op.text,
            checked = newChecked,
            taskId = null,
            props = "{}",
            updatedUtcMs = nowMs,
          )
          working.add(insertAt, inserted)
          if (tentativeSort == null) {
            rebalanceSorts(working, nowMs)
          }
        }
      }
    }

    val titleChanged = input.title != null && input.title != page.title
    val blocksChanged = existingBlocks.size != working.size ||
      existingBlocks.indices.any { !sameBlockState(existingBlocks[it], working[it]) }
    if (!titleChanged && !blocksChanged) {
      return ExternalPageEditOutput.Ok(
        itemId = input.itemId,
        revision = currentRevision,
        updatedEpochMs = page.updatedUtcMs,
        ids = emptyMap(),
      )
    }

    val updatedPage = page.copy(
      title = input.title ?: page.title,
      updatedUtcMs = nowMs,
    )
    val writeOps = PageEditorState.diffBlocks(existingBlocks, working)
    val newRevision = pages.commit(input.expectedRevision, updatedPage, writeOps)
    if (newRevision == null) {
      val latestRevision = pages.revision(page.id)
      val latestPage = pages.page(page.id)
      return if (latestRevision == null || latestPage == null || !pageCtx.mayLeave(latestPage)) {
        ExternalPageEditOutput.NotFound
      } else {
        ExternalPageEditOutput.Conflict(latestRevision, latestPage.updatedUtcMs)
      }
    }
    pageIndexer.reindex(page.id)
    return ExternalPageEditOutput.Ok(
      itemId = input.itemId,
      revision = newRevision,
      updatedEpochMs = nowMs,
      ids = clientToRealId,
    )
  }

  private fun rebalanceSorts(list: MutableList<BlockRecord>, nowMs: Long) {
    val sorts = FractionalIndex.rebalance(list.size)
    for (i in list.indices) {
      if (list[i].sort != sorts[i]) {
        list[i] = list[i].copy(sort = sorts[i], updatedUtcMs = nowMs)
      }
    }
  }

  private fun sameBlockState(a: BlockRecord, b: BlockRecord): Boolean =
    a.id == b.id &&
      a.pageId == b.pageId &&
      a.parentId == b.parentId &&
      a.sort == b.sort &&
      a.type == b.type &&
      a.text == b.text &&
      a.checked == b.checked &&
      a.taskId == b.taskId &&
      a.props == b.props

  companion object {
    const val DEFAULT_READ_BLOCKS_LIMIT = 200
    const val MAX_READ_BLOCKS_LIMIT = 200
    const val MAX_OPS_PER_EDIT = 200
    const val MAX_EDIT_TOTAL_CHARS = 40_000

    private val PAGE_ITEM_ID_REGEX = Regex("""^PAGE\|([^|\s]+)\|page$""")
    private val CLIENT_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")

    fun parsePageId(itemId: String): String? =
      PAGE_ITEM_ID_REGEX.matchEntire(itemId)?.groupValues?.get(1)

    fun isEditablePageKind(kind: PageKind): Boolean =
      kind == PageKind.NOTE || kind == PageKind.MEETING

    fun parseEditableBlockType(raw: String): BlockType? = when (raw) {
      BlockType.TEXT.name -> BlockType.TEXT
      BlockType.H1.name -> BlockType.H1
      BlockType.H2.name -> BlockType.H2
      BlockType.TODO.name -> BlockType.TODO
      else -> null
    }

    fun classifyBlock(block: BlockRecord): Pair<Boolean, String?> = when {
      block.type == BlockType.IMAGE || block.type == BlockType.FILE -> false to "attachment"
      block.type == BlockType.HAKU_SUMMARY || block.type == BlockType.HAKU_PROPOSAL -> false to "haku_block"
      block.type == BlockType.TOGGLE || block.parentId != null -> false to "toggle"
      block.type == BlockType.TODO && block.taskId != null -> false to "linked_task"
      else -> true to null
    }

    /** Validates request shape and static size limits without touching storage or creating consent prompts. */
    fun validateInput(input: ExternalPageEditInput): String? {
      if (parsePageId(input.itemId) == null) return "Invalid item_id format."
      if (input.expectedRevision < 1L) return "expected_revision must be >= 1."
      if (input.title == null && input.ops.isEmpty()) {
        return "At least one of title or ops must be provided."
      }
      if (input.title != null && input.title.length > PageRules.MAX_TITLE_CHARS) {
        return "title is too long (max ${PageRules.MAX_TITLE_CHARS} characters)."
      }
      if (input.ops.size > MAX_OPS_PER_EDIT) {
        return "Too many ops (max $MAX_OPS_PER_EDIT)."
      }
      var totalChars = input.title?.length ?: 0
      val seenClientIds = HashSet<String>()
      for (op in input.ops) {
        when (op) {
          is ExternalBlockEditOp.Update -> {
            if (op.id.isBlank()) return "update.id must not be blank."
            if (op.type != null && parseEditableBlockType(op.type) == null) {
              return "Invalid block type."
            }
            if (op.text.length > PageRules.MAX_BLOCK_TEXT_CHARS) {
              return "Block text is too long (max ${PageRules.MAX_BLOCK_TEXT_CHARS} characters)."
            }
            totalChars += op.text.length
          }
          is ExternalBlockEditOp.Insert -> {
            if (!CLIENT_ID_REGEX.matches(op.id)) return "Invalid insert.id format."
            if (!seenClientIds.add(op.id)) return "Duplicate insert.id in request."
            if (op.afterId != null && op.afterId.isBlank()) {
              return "after_id must not be blank when provided."
            }
            if (parseEditableBlockType(op.type) == null) {
              return "Invalid block type."
            }
            if (op.text.length > PageRules.MAX_BLOCK_TEXT_CHARS) {
              return "Block text is too long (max ${PageRules.MAX_BLOCK_TEXT_CHARS} characters)."
            }
            totalChars += op.text.length
          }
          is ExternalBlockEditOp.Delete -> {
            if (op.id.isBlank()) return "delete.id must not be blank."
          }
        }
      }
      if (totalChars > MAX_EDIT_TOTAL_CHARS) {
        return "Total edit text exceeds $MAX_EDIT_TOTAL_CHARS characters."
      }
      return null
    }
  }
}
