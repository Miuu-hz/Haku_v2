package com.bbpillow.haku.language

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SynonymTableTest {
  @Test
  fun expandsToWholeGroupAndUnknownTermsToThemselves() {
    val table = SynonymTable(listOf(listOf("a", "b"), listOf("b", "c")))
    assertEquals(setOf("a", "b", "c"), table.expand("b"))
    assertEquals(setOf("a", "b"), table.expand("a"))
    assertEquals(setOf("zzz"), table.expand("zzz"))
  }

  @Test
  fun thaiTableIsSymmetricAndBigEnough() {
    assertTrue(thaiSynonyms.terms.size >= 300, "got ${thaiSynonyms.terms.size}")
    for (t in thaiSynonyms.terms) for (s in thaiSynonyms.expand(t)) assertTrue(t in thaiSynonyms.expand(s), "$t <-> $s")
  }

  @Test
  fun ambiguousShortWordsDoNotExpandAndTrueSynonymsStillDo() {
    for (w in listOf("เขา", "คืน", "เสีย", "วัด", "ตา", "งาน", "ยา", "หา", "จำ", "เลิก", "เลี้ยง", "ไอ", "อาทิตย์", "แก้ไข")) {
      assertEquals(setOf(w), thaiSynonyms.expand(w), "$w should not expand")
    }
    assertTrue("ทาน" in thaiSynonyms.expand("กิน"))
    assertTrue("coffee" in thaiSynonyms.expand("กาแฟ"))
  }
}
