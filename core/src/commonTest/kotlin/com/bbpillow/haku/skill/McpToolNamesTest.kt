package com.bbpillow.haku.skill

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpToolNamesTest {
  @Test fun plainNamesBecomeSlugs() {
    assertEquals(listOf("get-weather", "tool"), McpToolNames.assign(listOf("Get_Weather", "ราคา")))
  }

  @Test fun aToolWhoseNameEndsInANumberIsNeverTakenForAnother() {
    val raw = listOf("get_v", "get_v_2")
    assertEquals("get_v_2", McpToolNames.rawFor(raw, "get-v-2"))
    assertEquals("get_v", McpToolNames.rawFor(raw, "get-v"))
  }

  @Test fun namesThatCollideStayApartInAnyOrder() {
    val a = McpToolNames.assign(listOf("delete_item", "delete-item"))
    val b = McpToolNames.assign(listOf("delete-item", "delete_item"))
    assertEquals(2, a.toSet().size)
    assertEquals(a, b.reversed())
    assertEquals("delete_item", McpToolNames.rawFor(listOf("delete-item", "delete_item"), a[0]))
  }

  @Test fun aToolTheServerDroppedIsNotReplacedByALookalike() {
    val stored = McpToolNames.assign(listOf("delete_item", "delete-item"))[0]
    assertNull(McpToolNames.rawFor(listOf("delete-item"), stored))
  }

  @Test fun everyNameIsALegalSkillName() {
    val raw = listOf("x".repeat(80), "x".repeat(80) + "y", "--", "A B", "a-b")
    assertTrue(McpToolNames.assign(raw).all { SkillRecord.NAME_RULE.matches(it) })
  }
}
