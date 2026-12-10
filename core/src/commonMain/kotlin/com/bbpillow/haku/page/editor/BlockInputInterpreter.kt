package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.PageRules

/**
 * Pure Kotlin interpreter for block `BasicTextField` edits using the zero-width-space (`\u200B`)
 * prefix trick to detect soft-keyboard Backspace at column 0 and Enter (`\n`) for block splitting.
 *
 * Also guards Thai IME composing sessions: while [isComposing] is true, [Action.Composing] is
 * returned so the UI keeps the IME's `TextFieldValue` untouched and never corrupts combining marks.
 */
object BlockInputInterpreter {
  const val SENTINEL: Char = '\u200B'
  const val SENTINEL_STR: String = "\u200B"

  sealed interface Action {
    data class Composing(val logicalText: String) : Action
    data class UpdateText(
      val logicalText: String,
      val cursorOffset: Int,
      val needsFieldRewrite: Boolean,
    ) : Action

    data class Split(val textBeforeSplit: String, val splitAt: Int) : Action
    data object MergeWithPrevious : Action
  }

  fun toDisplayText(logicalText: String): String =
    SENTINEL_STR + logicalText.replace(SENTINEL_STR, "")

  fun toDisplayOffset(logicalOffset: Int, logicalLength: Int): Int =
    logicalOffset.coerceIn(0, logicalLength) + 1

  fun stripSentinel(rawText: String): String =
    rawText.replace(SENTINEL_STR, "")

  fun interpret(
    previousLogicalText: String,
    newRawText: String,
    newSelectionStart: Int,
    newSelectionEnd: Int,
    isComposing: Boolean,
    canSplit: Boolean = true,
    canMergeWithPrevious: Boolean = true,
  ): Action {
    val normalizedRaw = newRawText.replace("\r\n", "\n").replace('\r', '\n')
    val withoutSentinel = normalizedRaw.replace(SENTINEL_STR, "")

    if ('\n' in withoutSentinel) {
      if (canSplit) {
        val nlIdx = withoutSentinel.indexOf('\n')
        val left = withoutSentinel.substring(0, nlIdx)
        val right = withoutSentinel.substring(nlIdx + 1).replace('\n', ' ')
        val combined = (left + right).take(PageRules.MAX_BLOCK_TEXT_CHARS)
        val safeSplitAt = nlIdx.coerceIn(0, combined.length)
        return Action.Split(textBeforeSplit = combined, splitAt = safeSplitAt)
      }
      val cleaned = withoutSentinel.replace('\n', ' ').take(PageRules.MAX_BLOCK_TEXT_CHARS)
      val prefixLen = if (normalizedRaw.startsWith(SENTINEL)) 1 else 0
      val cursor = (newSelectionEnd - prefixLen).coerceIn(0, cleaned.length)
      return Action.UpdateText(cleaned, cursor, needsFieldRewrite = true)
    }

    if (!normalizedRaw.startsWith(SENTINEL)) {
      val clean = withoutSentinel
      val isBackspaceAtStart =
        (previousLogicalText.isEmpty() && clean.isEmpty()) ||
          (!isComposing && clean == previousLogicalText && newSelectionStart == 0 && newSelectionEnd == 0)
      if (isBackspaceAtStart) {
        return if (canMergeWithPrevious) {
          Action.MergeWithPrevious
        } else {
          Action.UpdateText(previousLogicalText, 0, needsFieldRewrite = true)
        }
      }
      if (isComposing) {
        return Action.Composing(clean.take(PageRules.MAX_BLOCK_TEXT_CHARS))
      }
      val truncated = clean.take(PageRules.MAX_BLOCK_TEXT_CHARS)
      val cursor = newSelectionEnd.coerceIn(0, truncated.length)
      return Action.UpdateText(truncated, cursor, needsFieldRewrite = true)
    }

    if (isComposing) {
      val clean = normalizedRaw.drop(1).replace(SENTINEL_STR, "").take(PageRules.MAX_BLOCK_TEXT_CHARS)
      return Action.Composing(clean)
    }

    val afterSentinel = normalizedRaw.drop(1)
    val hadExtraSentinel = SENTINEL in afterSentinel
    val rawLogical = if (hadExtraSentinel) afterSentinel.replace(SENTINEL_STR, "") else afterSentinel
    val truncated = rawLogical.length > PageRules.MAX_BLOCK_TEXT_CHARS
    val logical = if (truncated) rawLogical.take(PageRules.MAX_BLOCK_TEXT_CHARS) else rawLogical
    val cursorBeforeSentinel = newSelectionStart < 1 || newSelectionEnd < 1
    val logicalCursor = (newSelectionEnd - 1).coerceIn(0, logical.length)
    val needsRewrite = hadExtraSentinel || truncated || cursorBeforeSentinel
    return Action.UpdateText(logical, logicalCursor, needsRewrite)
  }
}
