package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.FractionalIndex

/**
 * Pure three-way merge for page blocks and titles when an outside writer (such as Haku Desktop)
 * modifies the same page concurrently.
 */
object PageMerge {
  fun mergeTitle(base: String, mine: String, theirs: String): String =
    if (mine != base) mine else theirs

  fun merge(
    base: List<BlockRecord>,
    mine: List<BlockRecord>,
    theirs: List<BlockRecord>,
    newId: () -> String,
  ): List<BlockRecord> {
    val baseById = base.associateBy { it.id }
    val mineById = mine.associateBy { it.id }
    val theirsById = theirs.associateBy { it.id }
    val allIds = LinkedHashSet<String>(base.size + mine.size + theirs.size).apply {
      mine.forEach { add(it.id) }
      theirs.forEach { add(it.id) }
      base.forEach { add(it.id) }
    }

    val entries = mutableListOf<MergedEntry>()
    for (id in allIds) {
      resolveBlock(baseById[id], mineById[id], theirsById[id], newId)?.let { entries += it }
    }

    entries.sortWith(compareBy({ it.primary.sort }, { it.primary.id }))

    val combined = ArrayList<BlockRecord>(entries.size * 2)
    for (i in entries.indices) {
      val entry = entries[i]
      combined += entry.primary
      val extra = entry.extra ?: continue
      val prevSort = entry.primary.sort
      val nextSort = entries.getOrNull(i + 1)?.primary?.sort
      val gapSort = if (nextSort == null || prevSort < nextSort) {
        FractionalIndex.betweenOrNull(prevSort, nextSort)
      } else {
        null
      }
      if (gapSort != null) {
        combined += extra.copy(sort = gapSort)
      } else {
        combined += extra.copy(sort = prevSort)
      }
    }

    val survivingIds = combined.mapTo(HashSet()) { it.id }
    val grouped = childrenAfterParent(
      combined.map { if (it.parentId != null && it.parentId !in survivingIds) it.copy(parentId = null) else it },
    )
    // Both sides can pick the same gap: the editor needs strictly rising sorts to insert between two blocks.
    if ((1 until grouped.size).all { grouped[it - 1].sort < grouped[it].sort }) return grouped
    val sorts = FractionalIndex.rebalance(grouped.size)
    return grouped.mapIndexed { index, block ->
      if (block.sort == sorts[index]) block else block.copy(sort = sorts[index])
    }
  }

  /** A block added by the other side must not land between a toggle and its children. */
  private fun childrenAfterParent(blocks: List<BlockRecord>): List<BlockRecord> {
    val children = blocks.filter { it.parentId != null }.groupBy { it.parentId }
    val grouped = blocks.filter { it.parentId == null }.flatMap { listOf(it) + children[it.id].orEmpty() }
    // ponytail: the editor nests one level; a deeper or broken tree keeps its order instead of losing blocks
    return if (grouped.size == blocks.size) grouped else blocks
  }

  private data class MergedEntry(
    val primary: BlockRecord,
    val extra: BlockRecord? = null,
  )

  private fun resolveBlock(
    base: BlockRecord?,
    mine: BlockRecord?,
    theirs: BlockRecord?,
    newId: () -> String,
  ): MergedEntry? = when {
    base == null -> when {
      mine != null && theirs == null -> MergedEntry(mine)
      mine == null && theirs != null -> MergedEntry(theirs)
      mine != null && theirs != null -> {
        if (sameContent(mine, theirs)) MergedEntry(mine) else MergedEntry(mine, extraCopy(mine, theirs, newId))
      }
      else -> null
    }
    mine == null && theirs == null -> null
    mine == null && theirs != null -> if (sameContent(base, theirs)) null else MergedEntry(theirs)
    mine != null && theirs == null -> if (sameContent(base, mine)) null else MergedEntry(mine)
    mine != null && theirs != null -> mergeFields(base, mine, theirs, newId)
    else -> null
  }

  /** Field by field: a block moved on one side and reworded on the other keeps both changes without a copy. */
  private fun mergeFields(base: BlockRecord, mine: BlockRecord, theirs: BlockRecord, newId: () -> String): MergedEntry {
    fun <T> pick(field: (BlockRecord) -> T): T = if (field(mine) != field(base)) field(mine) else field(theirs)
    val merged = mine.copy(
      parentId = pick { it.parentId },
      sort = pick { it.sort },
      type = pick { it.type },
      text = pick { it.text },
      checked = pick { it.checked },
      taskId = pick { it.taskId },
      props = pick { it.props },
    )
    val bothReworded = mine.text != base.text && theirs.text != base.text
    val result = if (merged == mine) mine else merged.copy(updatedUtcMs = maxOf(mine.updatedUtcMs, theirs.updatedUtcMs))
    return MergedEntry(result, if (bothReworded) extraCopy(mine, theirs, newId) else null)
  }

  private fun extraCopy(mine: BlockRecord, theirs: BlockRecord, newId: () -> String): BlockRecord? =
    if (theirs.text.isBlank() || theirs.text == mine.text) null else theirs.copy(id = newId(), taskId = null)

  private fun sameContent(a: BlockRecord, b: BlockRecord): Boolean =
    a.copy(updatedUtcMs = 0L) == b.copy(updatedUtcMs = 0L)
}
