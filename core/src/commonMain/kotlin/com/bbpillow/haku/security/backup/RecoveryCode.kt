package com.bbpillow.haku.security.backup

sealed interface PassphraseValidation {
  data object Valid : PassphraseValidation

  data class Invalid(val reason: Reason, val thaiMessage: String) : PassphraseValidation

  enum class Reason {
    TOO_SHORT,
    TOO_LONG,
    DIGITS_ONLY,
    REPEATED_CHAR,
  }
}

object RecoveryCode {
  const val WORD_COUNT = 6
  const val MIN_CUSTOM_LENGTH = 12
  const val MAX_PASSPHRASE_LENGTH = 256

  private val WHITESPACE = Regex("\\s+")

  fun fromWordIndices(indices: IntArray): String {
    require(indices.size == WORD_COUNT) { "Expected $WORD_COUNT word indices, got ${indices.size}" }
    return indices.joinToString(" ") { idx ->
      require(idx in 0 until Bip39Words.WORD_COUNT) { "Word index out of range: $idx" }
      Bip39Words.WORDS[idx]
    }
  }

  /**
   * Trims, collapses whitespace runs to a single space, and lowercases.
   * If the result has exactly 6 tokens and every token resolves via [Bip39Words.resolve],
   * expands prefixes to full canonical words joined by single spaces.
   */
  fun normalize(raw: String): String {
    val collapsed = raw.trim().replace(WHITESPACE, " ").lowercase()
    if (collapsed.isEmpty()) return ""
    val tokens = collapsed.split(' ')
    if (tokens.size == WORD_COUNT) {
      val resolved = ArrayList<String>(WORD_COUNT)
      for (token in tokens) {
        val word = Bip39Words.resolve(token) ?: return collapsed
        resolved += word
      }
      return resolved.joinToString(" ")
    }
    return collapsed
  }

  fun isValidWordCode(raw: String): Boolean {
    val collapsed = raw.trim().replace(WHITESPACE, " ").lowercase()
    if (collapsed.isEmpty()) return false
    val tokens = collapsed.split(' ')
    return tokens.size == WORD_COUNT && tokens.all { Bip39Words.resolve(it) != null }
  }

  fun validateCustomPassphrase(raw: String): PassphraseValidation {
    val normalized = raw.trim().replace(WHITESPACE, " ")
    if (raw.length > MAX_PASSPHRASE_LENGTH || normalized.length > MAX_PASSPHRASE_LENGTH) {
      return PassphraseValidation.Invalid(
        PassphraseValidation.Reason.TOO_LONG,
        "รหัสผ่านยาวเกิน $MAX_PASSPHRASE_LENGTH ตัวอักษร",
      )
    }
    if (normalized.length < MIN_CUSTOM_LENGTH) {
      return PassphraseValidation.Invalid(
        PassphraseValidation.Reason.TOO_SHORT,
        "รหัสผ่านต้องมีอย่างน้อย $MIN_CUSTOM_LENGTH ตัวอักษร",
      )
    }
    val nonWs = normalized.filterNot { it.isWhitespace() }
    if (nonWs.isNotEmpty() && nonWs.all { it.isDigit() }) {
      return PassphraseValidation.Invalid(
        PassphraseValidation.Reason.DIGITS_ONLY,
        "ห้ามใช้ตัวเลขล้วน",
      )
    }
    if (nonWs.isEmpty() || nonWs.all { it == nonWs[0] }) {
      return PassphraseValidation.Invalid(
        PassphraseValidation.Reason.REPEATED_CHAR,
        "ห้ามใช้ตัวอักษรซ้ำตัวเดียว",
      )
    }
    return PassphraseValidation.Valid
  }
}
