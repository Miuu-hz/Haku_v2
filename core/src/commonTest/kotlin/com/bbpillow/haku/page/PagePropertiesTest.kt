package com.bbpillow.haku.page

import com.bbpillow.haku.page.editor.PageSaveDiff
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PagePropertiesTest {
  private fun cat(id: String, name: String, parent: String? = null, sort: Double = 1.0) =
    CategoryRecord(id = id, parentId = parent, name = name, sort = sort, createdUtcMs = 1L)

  private val cats = listOf(
    cat("w", "งาน", sort = 1.0),
    cat("p", "โปรเจกต์ร้านสาขาใหม่", parent = "w"),
    cat("l", "ส่วนตัว", sort = 2.0),
  )

  @Test fun parseTagsTrimsDedupesAndDropsBlanks() {
    assertEquals(listOf("a", "b ข", "c"), PageProperties.parseTags(" a, b ข ,, a,\nc "))
    assertEquals(emptyList(), PageProperties.parseTags("  , ,"))
    assertEquals(PageProperties.MAX_TAGS, PageProperties.parseTags((1..50).joinToString(",")).size)
    assertEquals(PageProperties.MAX_TAG_CHARS, PageProperties.parseTags("x".repeat(100)).single().length)
  }

  @Test fun formatTagsRoundTrips() {
    val tags = listOf("ลูกค้า", "ด่วน")
    assertEquals(tags, PageProperties.parseTags(PageProperties.formatTags(tags)))
  }

  @Test fun breadcrumbJoinsPathOrSaysNoCategory() {
    assertEquals("งาน / โปรเจกต์ร้านสาขาใหม่", PageProperties.breadcrumb("p", cats))
    assertEquals("ส่วนตัว", PageProperties.breadcrumb("l", cats))
    assertEquals("ไม่มีหมวด", PageProperties.breadcrumb(null, cats))
    assertEquals("ไม่มีหมวด", PageProperties.breadcrumb("gone", cats))
    assertEquals("งาน", PageProperties.breadcrumb(PageProps("p", emptyList(), false, PageKind.TASK), cats))
    assertEquals("บันทึกประจำวัน", PageProperties.breadcrumb(PageProps(null, emptyList(), false, PageKind.JOURNAL), cats))
    assertEquals("ส่วนตัว", PageProperties.breadcrumb(PageProps("l", emptyList(), false), cats))
  }

  @Test fun pickerItemsAreDepthFirstWithDepth() {
    assertEquals(
      listOf("w" to 0, "p" to 1, "l" to 0),
      PageProperties.pickerItems(cats).map { it.id to it.depth },
    )
  }

  @Test fun pickerSurvivesCyclesAndOrphans() {
    val weird = listOf(cat("a", "A", parent = "b"), cat("b", "B", parent = "a"), cat("o", "O", parent = "missing"))
    val ids = PageProperties.pickerItems(weird).map { it.id }
    assertTrue("o" in ids)
  }

  @Test fun pagesUnderCategoryIncludeDescendants() {
    fun page(id: String, c: String?) = PageRecord(id = id, categoryId = c, createdUtcMs = 1L, updatedUtcMs = 1L)
    val pages = listOf(page("1", "w"), page("2", "p"), page("3", "l"), page("4", null))
    assertEquals(listOf("1", "2"), PageProperties.pageIdsUnderCategory("w", cats, pages))
    assertEquals(listOf("2"), PageProperties.pageIdsUnderCategory("p", cats, pages))
  }

  // ---- save diff: property changes must produce a page write ----

  private val saved = PageRecord(id = "x", title = "t", createdUtcMs = 1L, updatedUtcMs = 1L)

  private fun plan(
    category: String? = saved.categoryId,
    tags: List<String> = saved.tags,
    ai: Boolean = saved.aiExternal,
  ) = PageSaveDiff.plan(saved, emptyList(), "t", emptyList(), 9L, category, tags, ai)

  @Test fun unchangedPropertiesProduceNoWrite() {
    assertNull(plan().pageToPut)
    assertTrue(!plan().hasChanges)
  }

  @Test fun categoryTagsAndLockChangesAreSaved() {
    assertEquals("p", assertNotNull(plan(category = "p").pageToPut).categoryId)
    assertEquals(listOf("a"), assertNotNull(plan(tags = listOf(" a ", "")).pageToPut).tags)
    val ai = assertNotNull(plan(ai = true).pageToPut)
    assertTrue(ai.aiExternal)
    assertEquals(9L, ai.updatedUtcMs)
  }

  @Test fun clearingCategoryIsSavedToo() {
    val withCat = saved.copy(categoryId = "w")
    val p = PageSaveDiff.plan(withCat, emptyList(), "t", emptyList(), 9L, currentCategoryId = null)
    assertNull(assertNotNull(p.pageToPut).categoryId)
  }

  @Test fun pagePropsCarriesHideTitleAndSaveDiffPersistsChanges() {
    val lockedVisible = saved.copy(aiExternal = false, hideTitle = false)
    val lockedHidden = saved.copy(aiExternal = false, hideTitle = true)
    assertEquals(false, PageProps.of(lockedVisible).hideTitle)
    assertEquals(true, PageProps.of(lockedHidden).hideTitle)

    val unchanged = PageSaveDiff.plan(lockedHidden, emptyList(), "t", emptyList(), 9L, currentHideTitle = true)
    assertNull(unchanged.pageToPut)

    val hide = assertNotNull(PageSaveDiff.plan(lockedVisible, emptyList(), "t", emptyList(), 9L, currentHideTitle = true).pageToPut)
    assertEquals(true, hide.hideTitle)

    val unhide = assertNotNull(PageSaveDiff.plan(lockedHidden, emptyList(), "t", emptyList(), 9L, currentHideTitle = false).pageToPut)
    assertEquals(false, unhide.hideTitle)
  }
}
