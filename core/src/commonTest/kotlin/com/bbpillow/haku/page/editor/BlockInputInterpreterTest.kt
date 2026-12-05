package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.editor.BlockInputInterpreter.Action
import com.bbpillow.haku.page.editor.BlockInputInterpreter.SENTINEL_STR
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlockInputInterpreterTest {
  @Test fun imeRecomposingWholeWordAtColumnZeroDoesNotMerge() {
    // Samsung/Gboard Thai can re-open composition over the word with the sentinel dropped
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "น้ำ",
      newRawText = "น้ำ",
      newSelectionStart = 0,
      newSelectionEnd = 0,
      isComposing = true,
      canMergeWithPrevious = true,
    )
    assertEquals(Action.Composing("น้ำ"), action)
  }

  @Test fun backspaceOnEmptyBlockTriggersMergeWithPrevious() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "",
      newRawText = "",
      newSelectionStart = 0,
      newSelectionEnd = 0,
      isComposing = false,
      canMergeWithPrevious = true,
    )
    assertEquals(Action.MergeWithPrevious, action)
  }

  @Test fun backspaceAtColumnZeroOfNonEmptyBlockTriggersMergeWithPrevious() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "สวัสดี",
      newRawText = "สวัสดี",
      newSelectionStart = 0,
      newSelectionEnd = 0,
      isComposing = false,
      canMergeWithPrevious = true,
    )
    assertEquals(Action.MergeWithPrevious, action)
  }

  @Test fun backspaceAtStartOfFirstBlockRestoresSentinelInsteadOfMerging() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "แรกสุด",
      newRawText = "แรกสุด",
      newSelectionStart = 0,
      newSelectionEnd = 0,
      isComposing = false,
      canMergeWithPrevious = false,
    )
    assertEquals(Action.UpdateText("แรกสุด", 0, needsFieldRewrite = true), action)
  }

  @Test fun selectAllAndBackspaceClearsTextInsteadOfMerging() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "ข้อความเดิม",
      newRawText = "",
      newSelectionStart = 0,
      newSelectionEnd = 0,
      isComposing = false,
      canMergeWithPrevious = true,
    )
    assertEquals(Action.UpdateText("", 0, needsFieldRewrite = true), action)
  }

  @Test fun selectAllAndReplaceRestoresSentinelWithNewText() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "เก่า",
      newRawText = "ใหม่",
      newSelectionStart = 4,
      newSelectionEnd = 4,
      isComposing = false,
    )
    assertEquals(Action.UpdateText("ใหม่", 4, needsFieldRewrite = true), action)
  }

  @Test fun enterSplitsAtNewlineMidStartEndAndNormalizesCrLf() {
    val mid = BlockInputInterpreter.interpret(
      previousLogicalText = "ab",
      newRawText = "${SENTINEL_STR}a\nb",
      newSelectionStart = 3,
      newSelectionEnd = 3,
      isComposing = false,
    )
    assertEquals(Action.Split("ab", 1), mid)

    val start = BlockInputInterpreter.interpret(
      previousLogicalText = "abc",
      newRawText = "${SENTINEL_STR}\nabc",
      newSelectionStart = 2,
      newSelectionEnd = 2,
      isComposing = false,
    )
    assertEquals(Action.Split("abc", 0), start)

    val end = BlockInputInterpreter.interpret(
      previousLogicalText = "ไทย",
      newRawText = "${SENTINEL_STR}ไทย\r\n",
      newSelectionStart = 6,
      newSelectionEnd = 6,
      isComposing = false,
    )
    assertEquals(Action.Split("ไทย", 3), end)
  }

  @Test fun enterWhenCanSplitFalseReplacesNewlineWithSpace() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "ab",
      newRawText = "${SENTINEL_STR}a\nb",
      newSelectionStart = 3,
      newSelectionEnd = 3,
      isComposing = false,
      canSplit = false,
    )
    assertEquals(Action.UpdateText("a b", 2, needsFieldRewrite = true), action)
  }

  @Test fun thaiImeComposingReturnsComposingWithoutRewrite() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "ก",
      newRawText = "${SENTINEL_STR}กำ",
      newSelectionStart = 3,
      newSelectionEnd = 3,
      isComposing = true,
    )
    assertEquals(Action.Composing("กำ"), action)
  }

  @Test fun normalTypingWithSentinelDoesNotRequestRewrite() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "ก",
      newRawText = "${SENTINEL_STR}กข",
      newSelectionStart = 3,
      newSelectionEnd = 3,
      isComposing = false,
    )
    val update = action as Action.UpdateText
    assertEquals("กข", update.logicalText)
    assertEquals(2, update.cursorOffset)
    assertFalse(update.needsFieldRewrite)
  }

  @Test fun cursorMovedBeforeSentinelTriggersRewriteToClamp() {
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "abc",
      newRawText = "${SENTINEL_STR}abc",
      newSelectionStart = 0,
      newSelectionEnd = 0,
      isComposing = false,
    )
    val update = action as Action.UpdateText
    assertEquals("abc", update.logicalText)
    assertEquals(0, update.cursorOffset)
    assertTrue(update.needsFieldRewrite)
  }

  @Test fun exceedsMaxBlockCharsTruncatesAndRequestsRewrite() {
    val longText = "x".repeat(PageRules.MAX_BLOCK_TEXT_CHARS + 25)
    val action = BlockInputInterpreter.interpret(
      previousLogicalText = "",
      newRawText = "${SENTINEL_STR}$longText",
      newSelectionStart = longText.length + 1,
      newSelectionEnd = longText.length + 1,
      isComposing = false,
    )
    val update = action as Action.UpdateText
    assertEquals(PageRules.MAX_BLOCK_TEXT_CHARS, update.logicalText.length)
    assertEquals(PageRules.MAX_BLOCK_TEXT_CHARS, update.cursorOffset)
    assertTrue(update.needsFieldRewrite)
  }
}
