package com.bbpillow.haku

import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageProps
import com.bbpillow.haku.page.PageRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageHostMergeTest {
  private val base = PageRecord(
    id = "p1",
    kind = PageKind.NOTE,
    categoryId = "cat-base",
    title = "Title",
    tags = listOf("base"),
    aiExternal = false,
    hideTitle = false,
    createdUtcMs = 1L,
    updatedUtcMs = 1L,
  )

  @Test
  fun mergePagePropsNeverLoosensHideTitleOrAiExternal() {
    // Local turned hideTitle on while stored still false -> keeps true
    val localHid = mergePageProps(
      basePage = base,
      curProps = PageProps.of(base).copy(hideTitle = true),
      storedPage = base.copy(hideTitle = false),
    )
    assertTrue(localHid.hideTitle)

    // Stored turned hideTitle on while local is false -> keeps true
    val storedHid = mergePageProps(
      basePage = base,
      curProps = PageProps.of(base).copy(hideTitle = false),
      storedPage = base.copy(hideTitle = true),
    )
    assertTrue(storedHid.hideTitle)

    // Both false -> stays false
    val bothFalse = mergePageProps(
      basePage = base,
      curProps = PageProps.of(base).copy(hideTitle = false),
      storedPage = base.copy(hideTitle = false),
    )
    assertFalse(bothFalse.hideTitle)

    // aiExternal never loosens: false wins over true
    val openBase = base.copy(aiExternal = true)
    assertFalse(
      mergePageProps(
        basePage = openBase,
        curProps = PageProps.of(openBase).copy(aiExternal = false),
        storedPage = openBase.copy(aiExternal = true),
      ).aiExternal,
    )
    assertFalse(
      mergePageProps(
        basePage = openBase,
        curProps = PageProps.of(openBase).copy(aiExternal = true),
        storedPage = openBase.copy(aiExternal = false),
      ).aiExternal,
    )
    assertTrue(
      mergePageProps(
        basePage = openBase,
        curProps = PageProps.of(openBase).copy(aiExternal = true),
        storedPage = openBase.copy(aiExternal = true),
      ).aiExternal,
    )
  }

  @Test
  fun mergePagePropsKeepsLocalOrStoredCategoryAndTagsChanges() {
    val merged = mergePageProps(
      basePage = base,
      curProps = PageProps.of(base).copy(categoryId = "cat-local"),
      storedPage = base.copy(tags = listOf("from-pc"), kind = PageKind.MEETING),
    )
    assertEquals("cat-local", merged.categoryId)
    assertEquals(listOf("from-pc"), merged.tags)
    assertEquals(PageKind.MEETING, merged.kind)
  }
}
