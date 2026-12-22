package com.bbpillow.haku.page

/** Kind of block page. */
/** SUMMARY = a category summary page (one HAKU_SUMMARY block, written by the big AI); never a normal note. */
enum class PageKind { NOTE, TASK, JOURNAL, MEETING, SUMMARY }

/** Supported block types within a page. */
enum class BlockType {
  TEXT, H1, H2, TODO, TOGGLE, HAKU_PROPOSAL, HAKU_SUMMARY,
  /** Attachment blocks: `text` is the caption (IMAGE) or file name (FILE); metadata is in `props` (see AttachmentMeta). */
  IMAGE, FILE,
}

/**
 * Hierarchical folder/category grouping pages in the workspace.
 * Single-workspace for now (`workspaceId = "me"`).
 */
data class CategoryRecord(
  val id: String,
  val workspaceId: String = PageRules.DEFAULT_WORKSPACE_ID,
  val parentId: String? = null,
  val name: String,
  val icon: String? = null,
  val sort: Double,
  val createdUtcMs: Long,
)

/**
 * Metadata for one page. Body lives in [BlockRecord] rows keyed by `pageId`.
 *
 * @property tags Stored in SQLite as `\n`-delimited text.
 * @property aiExternal False = device-only (`ในเครื่อง`); true = eligible for confirmed external AI prompts.
 * @property hideTitle True = never shown even in locked-title listings and never eligible for temporary unlock.
 */
data class PageRecord(
  val id: String,
  val kind: PageKind = PageKind.NOTE,
  val categoryId: String? = null,
  val title: String = "",
  val icon: String? = null,
  val tags: List<String> = emptyList(),
  val dueUtcMs: Long? = null,
  val aiExternal: Boolean = false,
  val taskId: String? = null,
  val day: String? = null,
  val createdUtcMs: Long,
  val updatedUtcMs: Long,
  val openedUtcMs: Long? = null,
  val hideTitle: Boolean = false,
)

/**
 * One content block on a page.
 *
 * @property parentId Non-null only for direct children of a [BlockType.TOGGLE] block.
 * @property sort Fractional index sort key for ordering within the page.
 * @property props Small JSON payload (e.g. `{"expanded":true}` or Haku proposal draft).
 */
data class BlockRecord(
  val id: String,
  val pageId: String,
  val parentId: String? = null,
  val sort: Double,
  val type: BlockType = BlockType.TEXT,
  val text: String = "",
  val checked: Boolean = false,
  val taskId: String? = null,
  val props: String = "{}",
  val updatedUtcMs: Long,
)

/** Incremental block mutation applied in a single [PageRepository.putBlocks] transaction. */
sealed interface BlockWriteOp {
  data class Upsert(val block: BlockRecord) : BlockWriteOp
  data class Delete(val blockId: String) : BlockWriteOp
}

/** Size limits, defaults, and validation helpers for pages, categories, and blocks. */
object PageRules {
  const val DEFAULT_WORKSPACE_ID = "me"
  const val MAX_BLOCKS_PER_PAGE = 2_000
  const val MAX_BLOCK_TEXT_CHARS = 5_000
  const val MAX_TITLE_CHARS = 120
  private val TAG_LINE_BREAKS = Regex("[\\r\\n]+")

  fun validateCategory(category: CategoryRecord) {
    require(category.id.isNotBlank()) { "category id must not be blank" }
    require(category.name.isNotBlank()) { "category name must not be blank" }
    require(category.name.length <= MAX_TITLE_CHARS) {
      "category name exceeds $MAX_TITLE_CHARS chars (${category.name.length})"
    }
    require(category.sort.isFinite()) { "category sort must be finite" }
  }

  fun validatePage(page: PageRecord) {
    require(page.id.isNotBlank()) { "page id must not be blank" }
    require(page.title.length <= MAX_TITLE_CHARS) {
      "page title exceeds $MAX_TITLE_CHARS chars (${page.title.length})"
    }
  }

  fun validateBlock(block: BlockRecord) {
    require(block.id.isNotBlank()) { "block id must not be blank" }
    require(block.pageId.isNotBlank()) { "block pageId must not be blank" }
    require(block.text.length <= MAX_BLOCK_TEXT_CHARS) {
      "block text exceeds $MAX_BLOCK_TEXT_CHARS chars (${block.text.length})"
    }
    require(block.sort.isFinite()) { "block sort must be finite" }
  }

  fun validateBlockCount(count: Int) {
    require(count in 0..MAX_BLOCKS_PER_PAGE) {
      "page block count $count exceeds $MAX_BLOCKS_PER_PAGE"
    }
  }

  fun encodeTags(tags: List<String>): String =
    tags.asSequence()
      .map { it.replace(TAG_LINE_BREAKS, " ").trim() }
      .filter { it.isNotEmpty() }
      .joinToString("\n")

  fun decodeTags(raw: String): List<String> =
    if (raw.isEmpty()) emptyList() else raw.split('\n').filter { it.isNotEmpty() }
}
