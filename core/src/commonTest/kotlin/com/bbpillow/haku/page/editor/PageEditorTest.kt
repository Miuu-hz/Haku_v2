package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PageEditorTest {
  private fun block(
    id: String,
    text: String = "",
    type: BlockType = BlockType.TEXT,
    sort: Double = FractionalIndex.STEP,
    parentId: String? = null,
    checked: Boolean = false,
    updatedUtcMs: Long = 1_000L,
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

  private fun stateOf(vararg blocks: BlockRecord, title: String = "My Page") = PageEditorState(
    pageId = "p1",
    title = title,
    blocks = blocks.toList(),
    focusedBlockId = blocks.firstOrNull()?.id,
    cursorOffset = 0,
  )

  @Test fun splitAtStartMiddleEndAndMergeRoundTrip() {
    val initial = stateOf(block("b1", "abcdef"))

    val atStart = initial.apply(BlockOp.Split("b1", 0, "b2"), 10L)
    assertEquals(listOf("", "abcdef"), atStart.blocks.map { it.text })
    assertEquals("b2", atStart.focusedBlockId)
    assertEquals(0, atStart.cursorOffset)

    val mergedFromStart = atStart.apply(BlockOp.MergeWithPrevious("b2"), 20L)
    assertEquals(listOf("abcdef"), mergedFromStart.blocks.map { it.text })
    assertEquals("b1", mergedFromStart.focusedBlockId)
    assertEquals(0, mergedFromStart.cursorOffset)

    val atMiddle = initial.apply(BlockOp.Split("b1", 3, "b2"), 30L)
    assertEquals(listOf("abc", "def"), atMiddle.blocks.map { it.text })

    val mergedFromMiddle = atMiddle.apply(BlockOp.MergeWithPrevious("b2"), 40L)
    assertEquals(listOf("abcdef"), mergedFromMiddle.blocks.map { it.text })
    assertEquals(3, mergedFromMiddle.cursorOffset)

    val atEnd = initial.apply(BlockOp.Split("b1", 6, "b2"), 50L)
    assertEquals(listOf("abcdef", ""), atEnd.blocks.map { it.text })

    val mergedFromEnd = atEnd.apply(BlockOp.MergeWithPrevious("b2"), 60L)
    assertEquals(listOf("abcdef"), mergedFromEnd.blocks.map { it.text })
    assertEquals(6, mergedFromEnd.cursorOffset)

    // First block merge is a no-op
    assertSame(initial, initial.apply(BlockOp.MergeWithPrevious("b1"), 70L))
  }

  @Test fun thaiCombiningMarksAndEmojiSurrogatesNeverCutInsideCluster() {
    val thaiSamples = listOf("ก่ข", "กิ่ข", "น้ำใจ", "สวัสดี", "ผู้ใหญ่")
    val combiningOrTone = setOf(
      '\u0E31', '\u0E33',
      '\u0E34', '\u0E35', '\u0E36', '\u0E37', '\u0E38', '\u0E39', '\u0E3A',
      '\u0E47', '\u0E48', '\u0E49', '\u0E4A', '\u0E4B', '\u0E4C', '\u0E4D', '\u0E4E',
    )

    for (sample in thaiSamples) {
      val s = stateOf(block("b1", sample))
      for (i in 0..sample.length) {
        val split = s.apply(BlockOp.Split("b1", i, "b2"), 100L + i)
        val left = split.blocks[0].text
        val right = split.blocks[1].text
        assertEquals(sample, left + right)
        if (right.isNotEmpty()) {
          assertFalse(
            right.first() in combiningOrTone,
            "Right half '$right' started with Thai combining mark after splitting '$sample' at $i",
          )
        }
      }
    }

    val emojiSamples = listOf("a😀b", "👍🏽x", "❤️x", "👨‍👩‍👧x", "🇹🇭ไทย", "1️⃣x")
    for (sample in emojiSamples) {
      val s = stateOf(block("b1", sample))
      for (i in 0..sample.length) {
        val split = s.apply(BlockOp.Split("b1", i, "b2"), 200L + i)
        val left = split.blocks[0].text
        val right = split.blocks[1].text
        assertEquals(sample, left + right)
        if (left.isNotEmpty()) {
          assertFalse(left.last().isHighSurrogate(), "Left half ended on high surrogate for '$sample' at $i")
        }
        if (right.isNotEmpty()) {
          assertFalse(right.first().isLowSurrogate(), "Right half started on low surrogate for '$sample' at $i")
          assertFalse(right.first() == '\u200D', "Right half started with ZWJ for '$sample' at $i")
          assertFalse(right.first() == '\uFE0F', "Right half started with variation selector for '$sample' at $i")
          assertFalse(right.first() == '\u20E3', "Right half started with keycap mark for '$sample' at $i")
        }
      }
    }

    // Specific cluster assertions
    val zwjSplit = stateOf(block("b1", "👨‍👩‍👧x")).apply(BlockOp.Split("b1", 2, "b2"), 300L)
    assertEquals(listOf("👨‍👩‍👧", "x"), zwjSplit.blocks.map { it.text })

    val flagSplit = stateOf(block("b1", "🇹🇭ไทย")).apply(BlockOp.Split("b1", 1, "b2"), 301L)
    assertEquals(listOf("🇹🇭", "ไทย"), flagSplit.blocks.map { it.text })
  }

  @Test fun undoDepthCapsAtFiftyAndDropsOldest() {
    var state = stateOf(block("b1", "0"))
    // Use ChangeType / SetText spaced > 1s apart so none merge
    for (step in 1..55) {
      state = state.apply(BlockOp.SetText("b1", "$step"), step * 2_000L)
    }
    assertEquals("55", state.blocks.single().text)
    assertEquals(UndoStack.MAX_DEPTH, state.undoStack.size)

    repeat(50) {
      assertTrue(state.undoStack.canUndo)
      state = state.undo()
    }
    // 55 edits - 50 undo steps = stops at state after edit #5 ("5")
    assertEquals("5", state.blocks.single().text)
    assertFalse(state.undoStack.canUndo)
    assertSame(state, state.undo())

    // Redo restores step #6, and a new edit clears redo
    val redone = state.redo()
    assertEquals("6", redone.blocks.single().text)
    assertTrue(redone.undoStack.canRedo)
    val edited = redone.apply(BlockOp.SetText("b1", "new"), 999_000L)
    assertFalse(edited.undoStack.canRedo)
  }

  @Test fun typingWithinOneSecondMergesIntoOneUndoStep() {
    var state = stateOf(block("b1", ""))
    state = state.apply(BlockOp.SetText("b1", "ส"), 1_000L)
    state = state.apply(BlockOp.SetText("b1", "สว"), 1_400L)
    state = state.apply(BlockOp.SetText("b1", "สวั"), 1_900L)
    state = state.apply(BlockOp.SetText("b1", "สวัส"), 2_800L)

    assertEquals(1, state.undoStack.size)
    val afterUndo = state.undo()
    assertEquals("", afterUndo.blocks.single().text)

    // Gap > 1000 ms starts a separate undo step
    var separated = stateOf(block("b1", ""))
    separated = separated.apply(BlockOp.SetText("b1", "a"), 1_000L)
    separated = separated.apply(BlockOp.SetText("b1", "ab"), 2_001L)
    assertEquals(2, separated.undoStack.size)
    assertEquals("a", separated.undo().blocks.single().text)
    assertEquals("", separated.undo().undo().blocks.single().text)
  }

  @Test fun indentOnlyAllowedIntoToggleAndOutdentKeepsChildrenContiguous() {
    val t = block("t1", "Section", type = BlockType.TOGGLE, sort = 1024.0)
    val c1 = block("c1", "Item 1", sort = 2048.0)
    val c2 = block("c2", "Item 2", sort = 3072.0)
    val c3 = block("c3", "Item 3", sort = 4096.0)
    val h = block("h1", "Heading", type = BlockType.H1, sort = 5120.0)
    val plain = block("p", "Plain", sort = 6144.0)

    var state = stateOf(t, c1, c2, c3, h, plain)

    // Cannot indent first block, toggle itself, or block below H1
    assertSame(state, state.apply(BlockOp.Indent("t1"), 10L))
    assertSame(state, state.apply(BlockOp.Indent("p"), 10L))

    val todoBelowPlain = stateOf(
      block("x1", "Plain", sort = 1024.0),
      block("x2", "Task", type = BlockType.TODO, sort = 2048.0),
    )
    assertSame(todoBelowPlain, todoBelowPlain.apply(BlockOp.Indent("x2"), 10L))

    // Indent c1 directly under t1, then c2 and c3 under t1 via previous sibling
    state = state
      .apply(BlockOp.Indent("c1"), 20L)
      .apply(BlockOp.Indent("c2"), 30L)
      .apply(BlockOp.Indent("c3"), 40L)

    assertEquals(listOf("t1", "t1", "t1"), state.blocks.slice(1..3).map { it.parentId })

    // Outdent middle child c2: moves after c3 so t1's children stay contiguous
    val afterOutdent = state.apply(BlockOp.Outdent("c2"), 50L)
    assertEquals(listOf("t1", "c1", "c3", "c2", "h1", "p"), afterOutdent.blocks.map { it.id })
    assertNull(afterOutdent.blocks[3].parentId)
    assertEquals(listOf("t1", "t1"), afterOutdent.blocks.slice(1..2).map { it.parentId })
    assertEquals(afterOutdent.blocks.map { it.sort }.sorted(), afterOutdent.blocks.map { it.sort })
  }

  @Test fun changeTypeMoveDeleteToggleCheckedAndProjections() {
    val b1 = block("b1", "Title", type = BlockType.H1, sort = 1024.0)
    val b2 = block("b2", "Sub", type = BlockType.H2, sort = 2048.0)
    val b3 = block("b3", "Buy milk", type = BlockType.TODO, sort = 3072.0)
    val b4 = block("b4", "Details", type = BlockType.TOGGLE, sort = 4096.0)
    val b5 = block("b5", "Inside toggle", sort = 5120.0, parentId = "b4")
    val b6 = block("b6", "Draft task", type = BlockType.HAKU_PROPOSAL, sort = 6144.0)

    var state = stateOf(b1, b2, b3, b4, b5, b6, title = "Shopping")
      .apply(BlockOp.ToggleChecked("b3"), 100L)

    assertTrue(state.blocks[2].checked)

    val md = state.toMarkdown()
    assertEquals(
      """
      # Shopping

      # Title

      ## Sub

      - [x] Buy milk

      <details>
      <summary>Details</summary>
      Inside toggle
      </details>

      > Draft task
      """.trimIndent(),
      md,
    )

    val plain = state.toPlainText()
    assertEquals(
      "Shopping\nTitle\nSub\nBuy milk\nDetails\n  Inside toggle\nDraft task",
      plain,
    )

    // Move toggle group (b4 + b5) to top
    state = state.apply(BlockOp.Move("b4", 0), 200L)
    assertEquals(listOf("b4", "b5", "b1", "b2", "b3", "b6"), state.blocks.map { it.id })
    assertEquals("b4", state.blocks[1].parentId)

    // Demoting TOGGLE to TEXT unparents children; demoting TODO clears checked
    state = state
      .apply(BlockOp.ChangeType("b4", BlockType.TEXT), 300L)
      .apply(BlockOp.ChangeType("b3", BlockType.TEXT), 400L)
    assertNull(state.blocks[1].parentId)
    assertFalse(state.blocks[4].checked)

    // Delete block updates focus cleanly
    val deleted = state.apply(BlockOp.Delete("b5"), 500L)
    assertEquals(listOf("b4", "b1", "b2", "b3", "b6"), deleted.blocks.map { it.id })
    assertEquals("b4", deleted.focusedBlockId)
  }

  @Test fun editorEnforcesPageSizeLimits() {
    val tooLong = "x".repeat(PageRules.MAX_BLOCK_TEXT_CHARS + 1)
    assertFailsWith<IllegalArgumentException> {
      stateOf(block("b1", "ok")).apply(BlockOp.SetText("b1", tooLong), 10L)
    }

    val halfPlus = "a".repeat(3_000)
    assertFailsWith<IllegalArgumentException> {
      stateOf(
        block("b1", halfPlus, sort = 1024.0),
        block("b2", halfPlus, sort = 2048.0),
      ).apply(BlockOp.MergeWithPrevious("b2"), 10L)
    }

    val fullPage = PageEditorState(
      pageId = "p1",
      blocks = List(PageRules.MAX_BLOCKS_PER_PAGE) { i ->
        block("b-$i", "row $i", sort = (i + 1) * FractionalIndex.STEP)
      },
    )
    assertFailsWith<IllegalArgumentException> {
      fullPage.apply(BlockOp.Split("b-0", 1, "b-extra"), 10L)
    }
  }
}
