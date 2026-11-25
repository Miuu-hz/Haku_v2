package com.bbpillow.haku.expense

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SlipTextTest {
  @Test fun readsOnlyAnExplicitAmount() {
    assertEquals(125050, SlipText.parse("ยอด: 1,250.50 บาท"))
    assertEquals(8500, SlipText.parse("- ยอด: 85\n- รายการ: ไม่พบ"))
    for (bad in listOf("ไม่พบ", "", "ยอด: ไม่พบ", "น่าจะ 500 บาท", "ยอด: 0", "ยอด: -20")) assertNull(SlipText.parse(bad), bad)
  }
}
