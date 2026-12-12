package com.bbpillow.haku.page

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class PageCitationRefTest {
  @Test fun attachmentTargetRoundTripsWithSafeMemoryRef() {
    val target = PageCitationTarget.Attachment(
      pageId = "page-42",
      attachmentId = "att_01-abc",
      charStart = 1200,
      charEnd = 1900,
      chunkOrdinal = 3,
    )
    val ref = PageCitationRef.encode(target)
    assertEquals(MemoryLevel.PAGE, ref.level)
    assertEquals("page-42", ref.group)
    assertFalse('|' in ref.id)
    assertEquals("att:att_01-abc:1200:1900:3", ref.id)
    assertEquals(target, PageCitationRef.decode(ref))
  }

  @Test fun bodyChunkPageTargetRoundTrips() {
    val target = PageCitationTarget.Page(
      pageId = "page-7",
      charStart = 50,
      charEnd = 420,
      chunkOrdinal = 1,
    )
    val ref = PageCitationRef.encode(target)
    assertEquals(MemoryLevel.PAGE, ref.level)
    assertEquals("page-7", ref.group)
    assertEquals("body:50:420:1", ref.id)
    assertEquals(target, PageCitationRef.decode(ref))
  }

  @Test fun plainPageEncodesEmptyIdAndDecodesToPlainPage() {
    val target = PageCitationTarget.Page("page-plain")
    val ref = PageCitationRef.encode(target)
    assertEquals("", ref.id)
    assertEquals(PageCitationTarget.Page("page-plain", null, null, null), PageCitationRef.decode(ref))
  }

  @Test fun legacyAndMalformedIdsDecodeSafelyToPlainPage() {
    val cases = listOf(
      "",
      "att:bad",
      "att:att1:-1:10:0",
      "att:att1:20:10:0",
      "att:att1:0:10:-1",
      "att::0:10:0",
      "att:att|bad:0:10:0",
      "body:bad",
      "body:1:2",
      "body:-1:5:0",
      "body:10:5:0",
      "legacy-arbitrary-id",
    )
    for (id in cases) {
      val ref = MemoryRef(MemoryLevel.PAGE, "p-old", id)
      assertEquals(PageCitationTarget.Page("p-old"), PageCitationRef.decode(ref), "failed for id='$id'")
    }
  }

  @Test fun nonPageLevelsDecodeToNull() {
    val nonPage = listOf(
      MemoryLevel.DAILY,
      MemoryLevel.CORE,
      MemoryLevel.STANDING,
      MemoryLevel.INTENTION,
    )
    for (level in nonPage) {
      assertNull(PageCitationRef.decode(MemoryRef(level, "g", "att:a:0:10:0")))
    }
  }
}
