package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageEditorHelpersTest {
  private fun block(
    id: String,
    type: BlockType = BlockType.TEXT,
    text: String = "",
    parentId: String? = null,
    props: String = "{}",
    sort: Double = FractionalIndex.STEP,
  ) = BlockRecord(
    id = id,
    pageId = "p1",
    parentId = parentId,
    sort = sort,
    type = type,
    text = text,
    props = props,
    updatedUtcMs = 1_000L,
  )

  @Test fun togglePropsDefaultsToExpandedAndPreservesExistingKeys() {
    assertTrue(ToggleProps.isExpanded("{}"))
    assertTrue(ToggleProps.isExpanded("""{"expanded":true}"""))
    assertFalse(ToggleProps.isExpanded("""{"expanded": false}"""))

    val collapsed = ToggleProps.withExpanded("{}", false)
    assertFalse(ToggleProps.isExpanded(collapsed))

    val withOther = ToggleProps.withExpanded("""{"color":"blue"}""", false)
    assertFalse(ToggleProps.isExpanded(withOther))
    assertTrue(""""color":"blue"""" in withOther)

    val reExpanded = ToggleProps.withExpanded(withOther, true)
    assertTrue(ToggleProps.isExpanded(reExpanded))
    assertTrue(""""color":"blue"""" in reExpanded)
  }

  @Test fun visibleBlocksHidesChildrenOfCollapsedToggleOnly() {
    val blocks = listOf(
      block("t1", BlockType.TOGGLE, "หัวข้อพับ", props = """{"expanded":false}"""),
      block("c1", BlockType.TEXT, "ซ่อนอยู่", parentId = "t1"),
      block("t2", BlockType.TOGGLE, "หัวข้อเปิด", props = """{"expanded":true}"""),
      block("c2", BlockType.TEXT, "แสดงอยู่", parentId = "t2"),
      block("p1", BlockType.TEXT, "ทั่วไป"),
    )
    assertEquals(listOf("t1", "t2", "c2", "p1"), BlockTreeRules.visibleBlocks(blocks).map { it.id })
  }

  @Test fun indentOutdentAndMergeRulesMatchEditorState() {
    val blocks = listOf(
      block("t1", BlockType.TOGGLE, "หัวข้อ"),
      block("b1", BlockType.TEXT, "ลูก", parentId = "t1"),
      block("b2", BlockType.TEXT, "ต่อได้"),
      block("t2", BlockType.TOGGLE, "สลับซ่อนอื่น"),
    )
    assertFalse(BlockTreeRules.canIndent(blocks, "t1"))
    assertFalse(BlockTreeRules.canIndent(blocks, "b1"))
    assertTrue(BlockTreeRules.canIndent(blocks, "b2"))
    assertEquals("t1", BlockTreeRules.indentTargetToggleId(blocks, "b2"))
    assertFalse(BlockTreeRules.canIndent(blocks, "t2"))

    assertFalse(BlockTreeRules.canOutdent(blocks, "t1"))
    assertTrue(BlockTreeRules.canOutdent(blocks, "b1"))
    assertFalse(BlockTreeRules.canOutdent(blocks, "b2"))

    assertFalse(BlockTreeRules.canMergeWithPrevious(blocks, "t1"))
    assertTrue(BlockTreeRules.canMergeWithPrevious(blocks, "b1"))

    val tooLong = listOf(
      block("a", text = "x".repeat(PageRules.MAX_BLOCK_TEXT_CHARS)),
      block("b", text = "y"),
    )
    assertFalse(BlockTreeRules.canMergeWithPrevious(tooLong, "b"))
  }

  @Test fun pageSaveDiffPlansOnlyChangedBlocksAndCleanTitle() {
    val savedPage = PageRecord(
      id = "p1",
      kind = PageKind.NOTE,
      title = "เดิม",
      createdUtcMs = 100L,
      updatedUtcMs = 100L,
    )
    val b1 = block("b1", text = "หนึ่ง", sort = 1024.0)
    val b2 = block("b2", text = "สอง", sort = 2048.0)
    val savedBlocks = listOf(b1, b2)

    val emptyPlan = PageSaveDiff.plan(savedPage, savedBlocks, "เดิม", savedBlocks, 200L)
    assertFalse(emptyPlan.hasChanges)
    assertNull(emptyPlan.pageToPut)
    assertTrue(emptyPlan.blockOps.isEmpty())

    val titleOnly = PageSaveDiff.plan(savedPage, savedBlocks, "ใหม่\nบรรทัด", savedBlocks, 300L)
    assertTrue(titleOnly.hasChanges)
    assertEquals("ใหม่ บรรทัด", titleOnly.pageToPut?.title)
    assertTrue(titleOnly.blockOps.isEmpty())

    val b2Edited = b2.copy(text = "สองแก้", updatedUtcMs = 400L)
    val b3Added = block("b3", text = "สาม", sort = 3072.0)
    val blockDiff = PageSaveDiff.plan(
      savedPage = savedPage,
      savedBlocks = savedBlocks,
      currentTitle = "เดิม",
      currentBlocks = listOf(b2Edited, b3Added),
      nowUtcMs = 400L,
    )
    assertTrue(blockDiff.hasChanges)
    assertEquals(400L, blockDiff.pageToPut?.updatedUtcMs)
    assertEquals(
      listOf(
        BlockWriteOp.Delete("b1"),
        BlockWriteOp.Upsert(b2Edited),
        BlockWriteOp.Upsert(b3Added),
      ),
      blockDiff.blockOps,
    )
  }
}
