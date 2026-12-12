package com.bbpillow.haku.language

/** normalize -> script runs -> word segmentation -> language token rules. Language is a parameter (D20). */
class TextPipeline(private val segmenter: WordSegmenter) {
  fun process(input: TextInput): ProcessedText {
    val normalized = Normalizer.normalize(input).normalized
    val words = ScriptSplitter.split(normalized).flatMap { wordsOf(normalized, it, input.languageCode) }
    val tokens = rulesFor(input.languageCode)?.expandTokens(words) ?: words
    return ProcessedText(input.text, normalized, tokens, tokens.joinToString(" ") { it.text })
  }

  /**
   * Word end offsets into raw [text] (UTF-16 indices) without normalization so offsets match [text] 1:1.
   * Used by chunking to avoid splitting inside unspaced Thai words.
   */
  fun wordEnds(text: String, languageCode: String = "th"): List<Int> {
    if (text.isEmpty()) return emptyList()
    val ends = mutableListOf<Int>()
    for (run in ScriptSplitter.split(text)) {
      when (run.script) {
        Script.LATIN, Script.DIGIT, Script.SPACE, Script.PUNCTUATION -> ends += run.end
        Script.THAI, Script.OTHER -> {
          val slice = text.substring(run.start, run.end)
          segmenter.segment(slice, languageCode).forEach { ends += it.end + run.start }
        }
      }
    }
    return ends
  }

  private fun wordsOf(text: String, run: ScriptRun, languageCode: String): List<WordToken> {
    val slice = text.substring(run.start, run.end)
    return when (run.script) {
      Script.SPACE, Script.PUNCTUATION -> emptyList()
      // ponytail: Latin/digit runs are already single words; only unspaced scripts need the OS breaker.
      Script.LATIN, Script.DIGIT -> listOf(WordToken(slice, run.start, run.end))
      Script.THAI, Script.OTHER ->
        segmenter.segment(slice, languageCode).map { it.copy(start = it.start + run.start, end = it.end + run.start) }
    }
  }
}
