package com.bbpillow.haku.page

/**
 * SQL lives in [PageStore] (same DB as capture/task; not thread-safe, callers serialize).
 * [clear] is called by ForgetEverything.
 */
interface PageRepository {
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
}
