package com.bbpillow.haku.skill

import okio.ByteString.Companion.encodeUtf8

/**
 * A server's tool names as skill names ([SkillRecord.NAME_RULE]) and back. The same list must give the same names after a
 * restart: the user confirms a card for one tool, and no other tool may run instead.
 */
object McpToolNames {
  private const val MAX_CHARS = 40
  private const val HASH_CHARS = 6
  private val NOT_SLUG = Regex("[^a-z0-9]+")

  /** Skill names in the order of [raw]. Names that read the same once cleaned carry a hash of the original, whatever the order. */
  fun assign(raw: List<String>): List<String> {
    val clean = raw.map(::sanitize)
    val shared = clean.groupingBy { it }.eachCount()
    return raw.mapIndexed { i, name ->
      if (shared.getValue(clean[i]) == 1) clean[i]
      else clean[i].take(MAX_CHARS - HASH_CHARS - 1).trimEnd('-') + "-" + name.encodeUtf8().sha256().hex().take(HASH_CHARS)
    }
  }

  /** The server's own name for [skillName], or null when the server no longer has exactly that tool. */
  fun rawFor(raw: List<String>, skillName: String): String? =
    assign(raw).indexOf(skillName).takeIf { it >= 0 }?.let(raw::get)

  private fun sanitize(raw: String): String =
    raw.lowercase().replace(NOT_SLUG, "-").trim('-').take(MAX_CHARS).trimEnd('-').ifEmpty { "tool" }
}
