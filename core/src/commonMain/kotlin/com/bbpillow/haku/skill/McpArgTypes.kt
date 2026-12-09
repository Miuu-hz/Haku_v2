package com.bbpillow.haku.skill

/** The JSON type a tool's `inputSchema` declares for one input, reduced to what Haku can turn text into. */
enum class McpArgType { TEXT, INTEGER, NUMBER, BOOLEAN }

/** One argument as it goes to the server: the model only ever produces text, the schema decides what the server gets. */
sealed interface McpArgValue {
  data class Text(val value: String) : McpArgValue
  data class Whole(val value: Long) : McpArgValue
  data class Decimal(val value: Double) : McpArgValue
  data class Flag(val value: Boolean) : McpArgValue
}

/**
 * Text from a small model → the JSON type the server's schema asked for ("5" → 5, "ใช่" → true). Pure: the one place the
 * conversion lives, called by whatever sends the arguments. What cannot be read as the declared type stays text, because
 * the server is the one to judge a value; guessing here could send a different number than the user meant.
 */
object McpArgTypes {
  private val WHOLE = Regex("""[+-]?\d+""")
  private val DECIMAL = Regex("""[+-]?(\d+(\.\d*)?|\.\d+)""")
  private val THOUSANDS = Regex("""[+-]?\d{1,3}(,\d{3})+(\.\d*)?""")
  private val TRUE_WORDS = setOf("true", "yes", "ใช่", "จริง")
  private val FALSE_WORDS = setOf("false", "no", "ไม่", "เท็จ")

  /**
   * The type of an input from its schema `type`, which is one name or a list ("integer", ["integer","null"]): the first
   * name that is not "null". Unknown or missing → [McpArgType.TEXT].
   */
  fun typeOf(declared: List<String>): McpArgType {
    val first = declared.map { it.trim().lowercase() }.firstOrNull { it != "null" && it.isNotEmpty() }
    return when (first) {
      "integer" -> McpArgType.INTEGER
      "number" -> McpArgType.NUMBER
      "boolean" -> McpArgType.BOOLEAN
      else -> McpArgType.TEXT
    }
  }

  fun coerce(raw: String, type: McpArgType): McpArgValue {
    val text = McpArgValue.Text(raw)
    return when (type) {
      McpArgType.TEXT -> text
      McpArgType.INTEGER -> digits(raw)?.takeIf { WHOLE.matches(it) }?.toLongOrNull()?.let(McpArgValue::Whole) ?: text
      McpArgType.NUMBER -> {
        val d = digits(raw)
        if (d == null) text
        else if (WHOLE.matches(d)) d.toLongOrNull()?.let(McpArgValue::Whole) ?: text
        else if (DECIMAL.matches(d)) d.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(McpArgValue::Decimal) ?: text
        else text
      }
      McpArgType.BOOLEAN -> when (raw.trim().lowercase()) {
        in TRUE_WORDS -> McpArgValue.Flag(true)
        in FALSE_WORDS -> McpArgValue.Flag(false)
        else -> text
      }
    }
  }

  /** Every argument by its input's type; an input the schema does not list stays text. */
  fun coerceAll(arguments: Map<String, String>, types: Map<String, McpArgType>): Map<String, McpArgValue> =
    arguments.mapValues { (name, raw) -> coerce(raw, types[name] ?: McpArgType.TEXT) }

  /** Trimmed, Thai digits as ASCII, "1,000" thousands commas dropped; null when empty. */
  private fun digits(raw: String): String? {
    val ascii = raw.trim().map { if (it in '๐'..'๙') '0' + (it - '๐') else it }.joinToString("")
    if (ascii.isEmpty()) return null
    return if (THOUSANDS.matches(ascii)) ascii.replace(",", "") else ascii
  }
}
