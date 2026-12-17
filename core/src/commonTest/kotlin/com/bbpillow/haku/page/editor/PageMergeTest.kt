package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.FractionalIndex
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageMergeTest {
  private fun block(
    id: String,
    text: String = "",
    sort: Double = FractionalIndex.STEP,
    type: BlockType = BlockType.TEXT,
    parentId: String? = null,
    checked: Boolean = false,
    updatedUtcMs: Long = 100L,
  ) = BlockRecord(
    id = id,
    pageId = "p1",
    parentId = parentId,
    sort = sort,
    type = type,
    text = text,
    checked = checked,
    updatedUtcMs = updatedUtcMs,
  )

  private fun newIdCounter(): () -> String {
    var n = 0
    return { "extra-${++n}" }
  }

  @Test fun identicalResultWhenNothingChangedOutside() {
    val b1 = block("b1", "เดิม 1", sort = 1024.0, updatedUtcMs = 100L)
    val b2 = block("b2", "เดิม 2", sort = 2048.0, updatedUtcMs = 100L)
    val base = listOf(b1, b2)

    val mineEdited = b1.copy(text = "แก้ในมือถือ", updatedUtcMs = 200L)
    val mineAdded = block("b3", "เพิ่มในมือถือ", sort = 3072.0, updatedUtcMs = 200L)
    val mine = listOf(mineEdited, mineAdded)
    // theirs has identical content to base, only updatedUtcMs differs
    val theirs = listOf(b1.copy(updatedUtcMs = 999L), b2.copy(updatedUtcMs = 999L))

    val merged = PageMerge.merge(base, mine, theirs, newIdCounter())
    assertEquals(mine, merged)
  }

  @Test fun movedOnOneSideAndRewordedOnTheOtherKeepsBothWithoutACopy() {
    val b1 = block("b1", "เดิม", sort = 1024.0)
    val mine = listOf(b1.copy(text = "แก้ในมือถือ"))
    val theirs = listOf(b1.copy(sort = 5120.0, checked = true))

    val expected = listOf(b1.copy(text = "แก้ในมือถือ", sort = 5120.0, checked = true))
    assertEquals(expected, PageMerge.merge(listOf(b1), mine, theirs, newIdCounter()))
    assertEquals(expected, PageMerge.merge(listOf(b1), theirs, mine, newIdCounter()))
  }

  @Test fun oneSideEditAddDeleteAndSameChangeOnBothSides() {
    val b1 = block("b1", "หนึ่ง", sort = 1024.0, updatedUtcMs = 100L)
    val b2 = block("b2", "สอง", sort = 2048.0, updatedUtcMs = 100L)
    val b3 = block("b3", "สาม", sort = 3072.0, updatedUtcMs = 100L)
    val b4 = block("b4", "สี่", sort = 4096.0, updatedUtcMs = 100L)
    val base = listOf(b1, b2, b3, b4)

    val mine = listOf(
      b1.copy(text = "หนึ่ง-มือถือ", updatedUtcMs = 200L), // mine edited b1
      b2.copy(updatedUtcMs = 200L), // mine untouched b2
      // mine deleted b3
      b4.copy(text = "เหมือนกัน", updatedUtcMs = 200L), // both edited b4 identically
      block("m5", "เพิ่มมือถือ", sort = 5120.0, updatedUtcMs = 200L),
    )
    val theirs = listOf(
      b1.copy(updatedUtcMs = 300L), // theirs untouched b1 (only updatedUtcMs differs)
      b2.copy(text = "สอง-คอม", updatedUtcMs = 300L), // theirs edited b2
      b3.copy(updatedUtcMs = 300L), // theirs untouched b3 -> mine's delete wins
      b4.copy(text = "เหมือนกัน", updatedUtcMs = 400L), // same content, different updatedUtcMs
      block("t6", "เพิ่มคอม", sort = 6144.0, updatedUtcMs = 300L),
    )

    val merged = PageMerge.merge(base, mine, theirs, newIdCounter())
    assertEquals(
      listOf("b1", "b2", "b4", "m5", "t6"),
      merged.map { it.id },
    )
    assertEquals("หนึ่ง-มือถือ", merged[0].text)
    assertEquals("สอง-คอม", merged[1].text)
    assertEquals("เหมือนกัน", merged[2].text)
    assertEquals("เพิ่มมือถือ", merged[3].text)
    assertEquals("เพิ่มคอม", merged[4].text)
  }

  @Test fun conflictingEditsKeepMineAndInsertTheirsCopyAfterWithGapSort() {
    val b1 = block("b1", "เดิม", sort = 1024.0)
    val b2 = block("b2", "ถัดไป", sort = 2048.0)
    val base = listOf(b1, b2)

    val mine = listOf(b1.copy(text = "แก้วันนี้", updatedUtcMs = 200L), b2)
    val theirs = listOf(b1.copy(text = "แก้จากคอม", type = BlockType.H2, updatedUtcMs = 300L), b2)

    val merged = PageMerge.merge(base, mine, theirs, newIdCounter())
    assertEquals(listOf("b1", "extra-1", "b2"), merged.map { it.id })
    assertEquals("แก้วันนี้", merged[0].text)
    assertEquals("แก้จากคอม", merged[1].text)
    assertEquals(BlockType.H2, merged[1].type)
    assertTrue(merged[1].sort > merged[0].sort && merged[1].sort < merged[2].sort)
    assertEquals(FractionalIndex.between(1024.0, 2048.0), merged[1].sort)
  }

  @Test fun conflictingEditsSkipExtraCopyWhenTheirsBlankOrSameText() {
    val b1 = block("b1", "เดิม", sort = 1024.0, type = BlockType.TODO, checked = false)
    val base = listOf(b1)

    // Theirs cleared text to blank -> keep mine only, no extra block
    val blankConflict = PageMerge.merge(
      base = base,
      mine = listOf(b1.copy(text = "ข้อความของฉัน", updatedUtcMs = 200L)),
      theirs = listOf(b1.copy(text = "   ", updatedUtcMs = 300L)),
      newId = newIdCounter(),
    )
    assertEquals(listOf("b1"), blankConflict.map { it.id })
    assertEquals("ข้อความของฉัน", blankConflict.single().text)

    // Same text, only checked/type differs -> keep mine only, no duplicate text block
    val sameTextConflict = PageMerge.merge(
      base = base,
      mine = listOf(b1.copy(text = "เดิมแก้", checked = true, updatedUtcMs = 200L)),
      theirs = listOf(b1.copy(text = "เดิมแก้", type = BlockType.H1, updatedUtcMs = 300L)),
      newId = newIdCounter(),
    )
    assertEquals(listOf("b1"), sameTextConflict.map { it.id })
    assertTrue(sameTextConflict.single().checked)
  }

  @Test fun deletedOnOneSideEditedOnTheOtherKeepsEditedBlock() {
    val b1 = block("b1", "หนึ่ง", sort = 1024.0)
    val b2 = block("b2", "สอง", sort = 2048.0)
    val base = listOf(b1, b2)

    val mine = listOf(b1.copy(text = "หนึ่ง-แก้ในมือถือ", updatedUtcMs = 200L)) // deleted b2
    val theirs = listOf(b2.copy(text = "สอง-แก้ในคอม", updatedUtcMs = 300L)) // deleted b1

    val merged = PageMerge.merge(base, mine, theirs, newIdCounter())
    assertEquals(listOf("b1", "b2"), merged.map { it.id })
    assertEquals("หนึ่ง-แก้ในมือถือ", merged[0].text)
    assertEquals("สอง-แก้ในคอม", merged[1].text)
  }

  @Test fun noGapReassignsSortsWithStep() {
    val s1 = 1.0
    val s2 = s1.nextUp()
    assertNull(FractionalIndex.betweenOrNull(s1, s2))

    val b1 = block("b1", "หนึ่ง", sort = s1)
    val b2 = block("b2", "สอง", sort = s2)
    val base = listOf(b1, b2)

    val mine = listOf(b1.copy(text = "มือถือ", updatedUtcMs = 200L), b2)
    val theirs = listOf(b1.copy(text = "คอม", updatedUtcMs = 300L), b2)

    val merged = PageMerge.merge(base, mine, theirs, newIdCounter())
    assertEquals(listOf("b1", "extra-1", "b2"), merged.map { it.id })
    assertEquals(
      listOf(FractionalIndex.STEP, 2 * FractionalIndex.STEP, 3 * FractionalIndex.STEP),
      merged.map { it.sort },
    )
  }

  @Test fun deletedParentMakesSurvivingChildrenTopLevel() {
    val toggle = block("t1", "หัวข้อพับ", sort = 1024.0, type = BlockType.TOGGLE)
    val c1 = block("c1", "ลูก 1", sort = 2048.0, parentId = "t1")
    val c2 = block("c2", "ลูก 2", sort = 3072.0, parentId = "t1")
    val base = listOf(toggle, c1, c2)

    // Mine deleted toggle t1 and c1, kept c2? Say mine deleted t1 (and c2), theirs edited c2
    val mine = listOf(c1.copy(parentId = "t1"))
    val theirs = listOf(toggle, c1, c2.copy(text = "ลูก 2 แก้แล้ว", updatedUtcMs = 300L))

    val merged = PageMerge.merge(base, mine, theirs, newIdCounter())
    assertEquals(listOf("c1", "c2"), merged.map { it.id })
    assertNull(merged[0].parentId)
    assertNull(merged[1].parentId)
    assertEquals("ลูก 2 แก้แล้ว", merged[1].text)
  }

  @Test fun resultOrderedBySortThenId() {
    val base = emptyList<BlockRecord>()
    val mine = listOf(block("b-z", "จากมือถือ", sort = 1024.0))
    val theirs = listOf(block("b-a", "จากคอม", sort = 1024.0))

    val merged = PageMerge.merge(base, mine, theirs, newIdCounter())
    assertEquals(listOf("b-a", "b-z"), merged.map { it.id })
  }

  @Test fun mergeTitleUsesMineWhenChangedElseTheirs() {
    assertEquals("เดิม", PageMerge.mergeTitle("เดิม", "เดิม", "เดิม"))
    assertEquals("คอม", PageMerge.mergeTitle("เดิม", "เดิม", "คอม"))
    assertEquals("มือถือ", PageMerge.mergeTitle("เดิม", "มือถือ", "เดิม"))
    assertEquals("มือถือ", PageMerge.mergeTitle("เดิม", "มือถือ", "คอม"))
  }

  @Test
  fun bothSidesInsertingInTheSameGapStillGetRisingSorts() {
    val b1 = block("b1", "หนึ่ง", sort = 1024.0)
    val b2 = block("b2", "สอง", sort = 2048.0)
    val mine = listOf(b1, block("m1", "มือถือ", sort = 1536.0), b2)
    val theirs = listOf(b1, block("p1", "คอม", sort = 1536.0), b2)
    val merged = PageMerge.merge(listOf(b1, b2), mine, theirs) { "copy" }
    assertEquals(listOf("b1", "m1", "p1", "b2"), merged.map { it.id })
    assertTrue(merged.zipWithNext().all { (a, b) -> a.sort < b.sort })
  }

  @Test
  fun aBlockFromTheOtherSideNeverSplitsAToggleFromItsChildren() {
    val t1 = block("t1", "พับ", sort = 1024.0, type = BlockType.TOGGLE)
    val c1 = block("c1", "ลูก 1", sort = 2048.0, parentId = "t1")
    val b2 = block("b2", "ถัดไป", sort = 3072.0)
    val mine = listOf(t1, c1, block("z9", "ลูก 2", sort = 2560.0, parentId = "t1"), b2)
    val theirs = listOf(t1, c1, block("a1", "คอม", sort = 2560.0), b2)
    val merged = PageMerge.merge(listOf(t1, c1, b2), mine, theirs) { "copy" }
    assertEquals(listOf("t1", "c1", "z9", "a1", "b2"), merged.map { it.id })
    assertTrue(merged.zipWithNext().all { (a, b) -> a.sort < b.sort })
  }
}
