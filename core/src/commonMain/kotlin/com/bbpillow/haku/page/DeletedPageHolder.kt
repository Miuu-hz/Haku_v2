package com.bbpillow.haku.page

/** A page and its blocks copied to RAM when the user deletes it, so "ยกเลิก" can bring it back. */
data class DeletedPageSnapshot(
  val page: PageRecord,
  val blocks: List<BlockRecord>,
  val deletedAtUtcMs: Long,
)

/**
 * In-memory only holder of the last deleted page for [WINDOW_MS]. Nothing is ever written to disk
 * (PDPA: a deleted page must really be gone). Only the latest deletion is kept.
 */
class DeletedPageHolder {
  private var held: DeletedPageSnapshot? = null

  fun hold(snapshot: DeletedPageSnapshot) {
    held = snapshot
  }

  /** The snapshot while it is still within [WINDOW_MS]; an older one is dropped and null is returned. */
  fun peekFresh(nowUtcMs: Long): DeletedPageSnapshot? {
    val s = held ?: return null
    if (nowUtcMs - s.deletedAtUtcMs >= WINDOW_MS) {
      held = null
      return null
    }
    return s
  }

  /** Removes and returns the snapshot (used by undo). Null when none or expired. */
  fun take(nowUtcMs: Long): DeletedPageSnapshot? = peekFresh(nowUtcMs)?.also { held = null }

  /** Drops the snapshot only if it is still the one for [pageId]. */
  fun expire(pageId: String) {
    if (held?.page?.id == pageId) held = null
  }

  fun clear() {
    held = null
  }

  /** Puts the page and its blocks back; a category deleted meanwhile is dropped from the page. */
  fun restore(snapshot: DeletedPageSnapshot, pages: PageRepository) {
    val categoryId = snapshot.page.categoryId?.takeIf { pages.category(it) != null }
    pages.putPage(snapshot.page.copy(categoryId = categoryId))
    pages.putBlocks(snapshot.page.id, snapshot.blocks.map { BlockWriteOp.Upsert(it) })
  }

  companion object {
    const val WINDOW_MS = 10_000L
  }
}
