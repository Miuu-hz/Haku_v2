package com.bbpillow.haku.network.external

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRecord
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository

/**
 * What an outside AI may see: CORE facts only, in the project's categories, written by the user (not EXTERNAL/SYSTEM).
 * The diary (DAILY), standing instructions and intentions are never reachable. Item id = [MemoryRef.key].
 */
class CoreMemorySource(
  private val memory: MemoryRepository,
  private val search: SearchRepository,
) : ExternalMemorySource {
  override fun search(categories: Set<String>, query: String, limit: Int): List<ExternalItemOutput> {
    if (categories.isEmpty() || limit <= 0 || query.isBlank()) return emptyList()
    val hits = search.search(
      SearchQueryInput(
        text = query,
        limit = SEARCH_POOL,
        levels = setOf(MemoryLevel.CORE),
        provenances = ALLOWED,
      ),
    )
    val out = ArrayList<ExternalItemOutput>()
    for (h in hits) {
      val m = h.memory ?: continue
      if (m.ref.level != MemoryLevel.CORE || m.ref.group !in categories || m.provenance !in ALLOWED) continue
      out += ExternalItemOutput(m.ref.key, m.ref.group, h.text, m.atEpochMs)
      if (out.size >= limit) break
    }
    return out
  }

  override fun read(categories: Set<String>, itemId: String): ExternalItemOutput? {
    val parts = itemId.split('|', limit = 3)
    if (parts.size != 3 || parts[0] != MemoryLevel.CORE.name) return null
    val ref = MemoryRef(MemoryLevel.CORE, parts[1], parts[2])
    if (ref.group !in categories || ref.key != itemId) return null
    val r: MemoryRecord = memory.find(ref) ?: return null
    if (r.provenance !in ALLOWED) return null
    return ExternalItemOutput(ref.key, ref.group, r.text, r.atEpochMs)
  }

  private companion object {
    val ALLOWED = setOf(Provenance.USER_TYPED, Provenance.INFERRED_FROM_USER_DATA)
    const val SEARCH_POOL = 200
  }
}
