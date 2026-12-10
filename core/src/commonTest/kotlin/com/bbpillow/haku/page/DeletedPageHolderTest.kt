package com.bbpillow.haku.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DeletedPageHolderTest {
  private fun snap(id: String, at: Long) = DeletedPageSnapshot(
    page = PageRecord(id = id, createdUtcMs = 1L, updatedUtcMs = 1L),
    blocks = listOf(BlockRecord(id = "b", pageId = id, sort = 1.0, updatedUtcMs = 1L)),
    deletedAtUtcMs = at,
  )

  @Test fun snapshotIsAvailableForTenSecondsThenDropped() {
    val h = DeletedPageHolder()
    h.hold(snap("p", 1_000L))
    assertNotNull(h.peekFresh(10_999L))
    assertNull(h.peekFresh(11_000L))
    assertNull(h.peekFresh(11_001L)) // really dropped, not only hidden
  }

  @Test fun takeReturnsOnceAndLaterDeleteReplacesEarlier() {
    val h = DeletedPageHolder()
    h.hold(snap("a", 0L))
    h.hold(snap("b", 100L))
    assertEquals("b", h.take(200L)?.page?.id)
    assertNull(h.take(200L))
  }

  @Test fun expireOnlyDropsTheMatchingPage() {
    val h = DeletedPageHolder()
    h.hold(snap("b", 0L))
    h.expire("a")
    assertNotNull(h.peekFresh(1L))
    h.expire("b")
    assertNull(h.peekFresh(1L))
  }

  @Test fun clearDropsEverything() {
    val h = DeletedPageHolder()
    h.hold(snap("a", 0L))
    h.clear()
    assertNull(h.peekFresh(1L))
  }
}
