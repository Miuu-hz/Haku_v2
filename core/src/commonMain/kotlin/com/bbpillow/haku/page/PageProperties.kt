package com.bbpillow.haku.page

/** One row of the category picker: [depth] 0 = top level. */
data class CategoryPickItem(val id: String, val name: String, val depth: Int)

/** The editable property fields of a page (everything on [PageRecord] the property rows change). */
data class PageProps(
  val categoryId: String?,
  val tags: List<String>,
  val aiExternal: Boolean,
  val kind: PageKind = PageKind.NOTE,
  val hideTitle: Boolean = false,
) {
  /** TASK and JOURNAL pages live under งาน / บันทึกประจำวัน, never in a category. */
  val hasCategory: Boolean get() = kind == PageKind.NOTE || kind == PageKind.MEETING

  companion object {
    fun of(page: PageRecord) = PageProps(page.categoryId, page.tags, page.aiExternal, page.kind, page.hideTitle)
  }
}

/** Pure helpers for the page property rows (category, tags) and the breadcrumb. */
object PageProperties {
  const val MAX_TAGS = 20
  const val MAX_TAG_CHARS = 40
  const val NO_CATEGORY = "ไม่มีหมวด"
  private const val MAX_PICK_DEPTH = 8

  /** Splits comma/newline separated text into clean, distinct tags (limits applied). */
  fun parseTags(text: String): List<String> =
    text.split(',', '\n', '\r')
      .map { it.trim().take(MAX_TAG_CHARS) }
      .filter { it.isNotEmpty() }
      .distinct()
      .take(MAX_TAGS)

  fun formatTags(tags: List<String>): String = tags.joinToString(", ")

  /** "งาน / โปรเจกต์ร้านสาขาใหม่" for [categoryId], or [NO_CATEGORY] when null or unknown. */
  /** Breadcrumb for a page: its home for TASK/JOURNAL pages, else its category path. */
  fun breadcrumb(props: PageProps, categories: List<CategoryRecord>): String = when (props.kind) {
    PageKind.TASK -> "งาน"
    PageKind.JOURNAL -> "บันทึกประจำวัน"
    else -> breadcrumb(props.categoryId, categories)
  }

  fun breadcrumb(categoryId: String?, categories: List<CategoryRecord>): String {
    if (categoryId == null) return NO_CATEGORY
    val byId = categories.associateBy { it.id }
    val names = ArrayDeque<String>()
    val seen = mutableSetOf<String>()
    var cur: String? = categoryId
    while (cur != null && seen.add(cur)) {
      val cat = byId[cur] ?: break
      names.addFirst(cat.name.trim())
      cur = cat.parentId
    }
    val clean = names.filter { it.isNotEmpty() }
    return if (clean.isEmpty()) NO_CATEGORY else clean.joinToString(" / ")
  }

  /** Categories flattened depth-first (siblings by sort, then id) for the picker tree. */
  fun pickerItems(categories: List<CategoryRecord>): List<CategoryPickItem> {
    val children = categories.groupBy { it.parentId }
    val ids = categories.mapTo(HashSet()) { it.id }
    val out = mutableListOf<CategoryPickItem>()
    val seen = mutableSetOf<String>()
    fun walk(parentId: String?, depth: Int) {
      if (depth > MAX_PICK_DEPTH) return
      children[parentId].orEmpty().sortedWith(compareBy({ it.sort }, { it.id })).forEach { c ->
        if (seen.add(c.id)) {
          out += CategoryPickItem(c.id, c.name, depth)
          walk(c.id, depth + 1)
        }
      }
    }
    walk(null, 0)
    // orphans whose parent no longer exists still need to be pickable
    categories.filter { it.parentId != null && it.parentId !in ids && it.id !in seen }
      .sortedWith(compareBy({ it.sort }, { it.id }))
      .forEach { c -> if (seen.add(c.id)) { out += CategoryPickItem(c.id, c.name, 0); walk(c.id, 1) } }
    return out
  }

  /** [categoryId] plus all of its descendants. */
  fun categoryAndDescendants(categoryId: String, categories: List<CategoryRecord>): Set<String> {
    val children = categories.groupBy { it.parentId }
    val result = linkedSetOf(categoryId)
    val queue = ArrayDeque(listOf(categoryId))
    while (queue.isNotEmpty()) {
      children[queue.removeFirst()].orEmpty().forEach { if (result.add(it.id)) queue.addLast(it.id) }
    }
    return result
  }

  /** Ids of pages whose index text contains the name of [categoryId] (the category and everything below it). */
  fun pageIdsUnderCategory(
    categoryId: String,
    categories: List<CategoryRecord>,
    pages: List<PageRecord>,
  ): List<String> {
    val under = categoryAndDescendants(categoryId, categories)
    return pages.filter { it.categoryId in under }.map { it.id }
  }
}
