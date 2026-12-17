package com.bbpillow.haku.page

import com.bbpillow.haku.page.attachment.AttachmentStore

/**
 * SQL lives in [PageStore] (same DB as capture/task; not thread-safe, callers serialize).
 * [clear] is called by ForgetEverything.
 */
interface PageRepository {
  /**
   * Where this repository's attachment files live, if any. [clear] removes them too ([deletePage] does not: undo), and
   * the indexer, the external-AI source and the PDPA export read attachment text through it.
   */
  val attachments: AttachmentStore? get() = null

  fun page(id: String): PageRecord?

  /**
   * When [categoryId] is null, returns all pages ordered by `updated_ms DESC, id ASC`.
   * When non-null, returns pages in that category.
   */
  fun pages(categoryId: String? = null): List<PageRecord>

  /** Pages with `category_id IS NULL`, ordered by `updated_ms DESC, id ASC`. */
  fun uncategorizedPages(): List<PageRecord>

  /** Most recently opened or updated pages, capped at [limit]. */
  fun recent(limit: Int): List<PageRecord>

  fun blocks(pageId: String): List<BlockRecord>

  fun putPage(page: PageRecord)

  /** Applies [ops] for [pageId] in a single transaction and enforces [PageRules]. */
  fun putBlocks(pageId: String, ops: List<BlockWriteOp>)

  /** Deletes the page and all of its blocks atomically. */
  fun deletePage(id: String)

  fun category(id: String): CategoryRecord?
  fun categories(): List<CategoryRecord>
  fun childCategories(parentId: String?): List<CategoryRecord>
  fun putCategory(category: CategoryRecord)

  /** Detaches child categories and pages, then deletes the category row atomically. */
  fun deleteCategory(id: String)

  /** Removes all blocks, pages, and categories. */
  fun clear()

  /** Current optimistic-concurrency revision of [pageId], or null when the page is missing. */
  fun revision(pageId: String): Long?

  /** Updates `opened_ms` for [pageId] without bumping its revision. */
  fun markOpened(pageId: String, ms: Long)

  /**
   * Atomically validates and writes [page] and [ops] if [page]'s stored revision equals [expectedRevision],
   * bumping the revision by 1 and returning the new revision; returns null when the page is missing or stale.
   */
  fun commit(expectedRevision: Long, page: PageRecord, ops: List<BlockWriteOp>): Long?
}
