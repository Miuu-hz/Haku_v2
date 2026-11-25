package com.bbpillow.haku.action

import kotlin.math.abs
import kotlin.math.round

/*
 * P4.3 shared contract for sandboxed JavaScript skill execution.
 * Core defines limits, input/output types, and envelope parsing so the Android JS sandbox stays behind [ScriptRunner].
 */

/** Hard resource and payload limits for sandboxed script runs. */
object ScriptLimits {
  const val MAX_SCRIPT_BYTES = 64 * 1024
  const val MAX_ARGS_BYTES = 32 * 1024
  const val MAX_TEXT_CHARS = 16_000
  const val MAX_CHART_BARS = 24
  const val MAX_CHART_TITLE_CHARS = 80
  const val MAX_CHART_LABEL_CHARS = 40
  const val MAX_CHART_NOTE_CHARS = 500
  const val DEFAULT_TIMEOUT_MS = 5_000L
  const val MAX_TIMEOUT_MS = 10_000L
}

/** One horizontal bar in [ScriptRunOutput.Chart]. */
data class ChartBar(val label: String, val value: Double)

/** Input to [ScriptRunner.run]: JavaScript source, JSON arguments string, and bounded timeout. */
data class ScriptRunInput(
  val script: String,
  val argsJson: String,
  val timeoutMs: Long = ScriptLimits.DEFAULT_TIMEOUT_MS,
)

/** Validated result returned by a sandboxed script. */
sealed interface ScriptRunOutput {
  data class Text(val text: String) : ScriptRunOutput
  data class Chart(val title: String, val bars: List<ChartBar>, val note: String = "") : ScriptRunOutput
  data class Error(val message: String) : ScriptRunOutput

  /**
   * Serializes for [ActionResultOutput.message]: [Chart] travels as its JSON envelope so the chat UI can render
   * `ScriptChart`, while [Text] and [Error] travel as plain Thai text.
   */
  fun encode(): String = when (this) {
    is Text -> text
    is Chart -> encodeChartEnvelope(this)
    is Error -> message
  }

  companion object {
    const val ACTION = "script.run"
    const val KEY_SCRIPT = "_script"

    /** Decodes a valid chart envelope into [Chart]; anything else stays plain [Text]. */
    fun decode(message: String): ScriptRunOutput {
      if (!message.trimStart().startsWith("{")) return Text(message)
      return ScriptResultParser.parseJsonEnvelope(message) as? Chart ?: Text(message)
    }
  }
}

/** Plain Thai fallback representation of a [ScriptRunOutput.Chart] (`label: value` lines). */
fun chartAsText(chart: ScriptRunOutput.Chart): String = buildString {
  if (chart.title.isNotBlank()) appendLine(chart.title)
  chart.bars.forEachIndexed { i, bar ->
    if (i > 0) appendLine()
    append("${bar.label}: ${formatChartNumber(bar.value)}")
  }
  if (chart.note.isNotBlank()) {
    appendLine()
    append(chart.note)
  }
}

/** Formats finite chart values cleanly in `commonMain` without `java.*` formatters. */
fun formatChartNumber(value: Double): String {
  if (!value.isFinite()) return "0"
  if (value == 0.0) return "0"
  val absVal = abs(value)
  if (absVal >= 1e15) return value.toString()
  val sign = if (value < 0) "-" else ""
  val scaled = round(absVal * 100.0).toLong()
  val whole = scaled / 100L
  val frac = (scaled % 100L).toInt()
  val wholeWithCommas = whole.toString().reversed().chunked(3).joinToString(",").reversed()
  return when {
    frac == 0 -> "$sign$wholeWithCommas"
    frac % 10 == 0 -> "$sign$wholeWithCommas.${frac / 10}"
    else -> "$sign$wholeWithCommas.${frac.toString().padStart(2, '0')}"
  }
}

/** Runs untrusted skill scripts in an isolated runtime. */
interface ScriptRunner {
  suspend fun run(input: ScriptRunInput): ScriptRunOutput
}

/**
 * Validates script inputs and parses the JSON envelope returned from the JS sandbox without `java.*` / `android.*`.
 * Rejects oversized, malformed, or non-finite chart payloads with Thai messages.
 */
object ScriptResultParser {
  /** Caps raw envelope JSON before parsing so script output cannot force huge allocations. */
  const val MAX_RAW_ENVELOPE_CHARS = 64 * 1024
  private const val MAX_ERROR_DETAIL_CHARS = 200

  /** Returns a Thai error message if [input] exceeds size limits or has no code; null when valid. */
  fun validateInput(input: ScriptRunInput): String? {
    if (input.script.isBlank()) return "ไม่มีโค้ดสคริปต์"
    if (input.script.encodeToByteArray().size > ScriptLimits.MAX_SCRIPT_BYTES) {
      return "สคริปต์มีขนาดเกินกำหนด (${ScriptLimits.MAX_SCRIPT_BYTES / 1024} KB)"
    }
    if (input.argsJson.encodeToByteArray().size > ScriptLimits.MAX_ARGS_BYTES) {
      return "ข้อมูลอินพุตมีขนาดเกินกำหนด (${ScriptLimits.MAX_ARGS_BYTES / 1024} KB)"
    }
    return null
  }

  /** Parses `{"type":"text","text":"..."}` or `{"type":"chart","title":"...","bars":[...],"note":"..."}`. */
  fun parseJsonEnvelope(rawJson: String): ScriptRunOutput {
    if (rawJson.isBlank()) return ScriptRunOutput.Error("สคริปต์ไม่ส่งผลลัพธ์กลับมา")
    if (rawJson.length > MAX_RAW_ENVELOPE_CHARS) {
      return ScriptRunOutput.Error("ผลลัพธ์จากสคริปต์มีขนาดเกินกำหนด")
    }
    val fields = JsonReader(rawJson).parseRootObject()
      ?: return ScriptRunOutput.Error("รูปแบบผลลัพธ์จากสคริปต์ไม่ถูกต้อง")
    val type = (fields["type"] as? JsonVal.Str)?.value
      ?: return ScriptRunOutput.Error("ไม่พบชนิดผลลัพธ์จากสคริปต์")

    return when (type) {
      "text" -> parseText(fields)
      "chart" -> parseChart(fields)
      "error" -> parseError(fields)
      else -> ScriptRunOutput.Error("ไม่รู้จักชนิดผลลัพธ์จากสคริปต์")
    }
  }

  private fun parseText(fields: Map<String, JsonVal>): ScriptRunOutput {
    val text = (fields["text"] as? JsonVal.Str)?.value
      ?: return ScriptRunOutput.Error("ผลลัพธ์ข้อความไม่ถูกต้อง")
    return ScriptRunOutput.Text(text.trim().take(ScriptLimits.MAX_TEXT_CHARS))
  }

  private fun parseChart(fields: Map<String, JsonVal>): ScriptRunOutput {
    val title = (fields["title"] as? JsonVal.Str)?.value?.trim()?.take(ScriptLimits.MAX_CHART_TITLE_CHARS)
      ?.takeIf { it.isNotEmpty() }
      ?: return ScriptRunOutput.Error("กราฟต้องมีชื่อหัวข้อ")

    val barsArr = (fields["bars"] as? JsonVal.Arr)?.items
      ?: return ScriptRunOutput.Error("กราฟไม่มีข้อมูลแท่ง")
    if (barsArr.isEmpty()) return ScriptRunOutput.Error("กราฟไม่มีข้อมูลแท่ง")
    if (barsArr.size > ScriptLimits.MAX_CHART_BARS) {
      return ScriptRunOutput.Error("จำนวนแท่งกราฟเกินกำหนด (${ScriptLimits.MAX_CHART_BARS})")
    }

    val bars = ArrayList<ChartBar>(barsArr.size)
    for (item in barsArr) {
      val obj = (item as? JsonVal.Obj)?.fields
        ?: return ScriptRunOutput.Error("ข้อมูลแท่งกราฟไม่ถูกต้อง")
      val label = (obj["label"] as? JsonVal.Str)?.value?.trim()?.take(ScriptLimits.MAX_CHART_LABEL_CHARS)
        ?.takeIf { it.isNotEmpty() }
        ?: return ScriptRunOutput.Error("ป้ายชื่อแท่งกราฟไม่ถูกต้อง")
      val value = (obj["value"] as? JsonVal.Num)?.value
        ?: return ScriptRunOutput.Error("ค่าในกราฟไม่ถูกต้อง")
      if (!value.isFinite()) return ScriptRunOutput.Error("ค่าในกราฟไม่ถูกต้อง")
      bars += ChartBar(label = label, value = value)
    }

    val note = when (val n = fields["note"]) {
      null, JsonVal.Null -> ""
      is JsonVal.Str -> n.value.trim().take(ScriptLimits.MAX_CHART_NOTE_CHARS)
      else -> return ScriptRunOutput.Error("หมายเหตุกราฟไม่ถูกต้อง")
    }
    return ScriptRunOutput.Chart(title = title, bars = bars, note = note)
  }

  private fun parseError(fields: Map<String, JsonVal>): ScriptRunOutput.Error {
    val detail = (fields["message"] as? JsonVal.Str)?.value?.trim()?.take(MAX_ERROR_DETAIL_CHARS).orEmpty()
    val msg = if (detail.isNotEmpty()) "สคริปต์ทำงานผิดพลาด: $detail" else "สคริปต์ทำงานผิดพลาด"
    return ScriptRunOutput.Error(msg)
  }

  private sealed interface JsonVal {
    data class Str(val value: String) : JsonVal
    data class Num(val value: Double) : JsonVal
    data class Obj(val fields: Map<String, JsonVal>) : JsonVal
    data class Arr(val items: List<JsonVal>) : JsonVal
    data object Null : JsonVal
    data object Other : JsonVal
  }

  /** Minimal strict JSON reader so `core` needs no JSON library dependency. */
  private class JsonReader(private val s: String) {
    private var pos = 0

    fun parseRootObject(): Map<String, JsonVal>? {
      skipWs()
      val obj = readObject(depth = 0) ?: return null
      skipWs()
      return if (pos == s.length) obj else null
    }

    private fun readObject(depth: Int): Map<String, JsonVal>? {
      if (depth > MAX_DEPTH || !consume('{')) return null
      skipWs()
      val out = mutableMapOf<String, JsonVal>()
      if (peek() == '}') {
        pos++
        return out
      }
      while (true) {
        skipWs()
        val key = readString() ?: return null
        skipWs()
        if (!consume(':')) return null
        skipWs()
        val value = readValue(depth + 1) ?: return null
        out[key] = value
        skipWs()
        if (peek() == ',') {
          pos++
        } else if (peek() == '}') {
          pos++
          return out
        } else {
          return null
        }
      }
    }

    private fun readArray(depth: Int): List<JsonVal>? {
      if (depth > MAX_DEPTH || !consume('[')) return null
      skipWs()
      val out = mutableListOf<JsonVal>()
      if (peek() == ']') {
        pos++
        return out
      }
      while (true) {
        skipWs()
        val value = readValue(depth + 1) ?: return null
        out += value
        skipWs()
        if (peek() == ',') {
          pos++
        } else if (peek() == ']') {
          pos++
          return out
        } else {
          return null
        }
      }
    }

    private fun readValue(depth: Int): JsonVal? {
      if (depth > MAX_DEPTH || pos >= s.length) return null
      return when (s[pos]) {
        '"' -> readString()?.let(JsonVal::Str)
        '{' -> readObject(depth)?.let(JsonVal::Obj)
        '[' -> readArray(depth)?.let(JsonVal::Arr)
        't' -> if (consumeLiteral("true")) JsonVal.Other else null
        'f' -> if (consumeLiteral("false")) JsonVal.Other else null
        'n' -> if (consumeLiteral("null")) JsonVal.Null else null
        '-', in '0'..'9' -> readNumber()?.let(JsonVal::Num)
        else -> null
      }
    }

    private fun readString(): String? {
      if (!consume('"')) return null
      val sb = StringBuilder()
      while (pos < s.length) {
        val c = s[pos++]
        when {
          c == '"' -> return sb.toString()
          c < ' ' -> return null
          c == '\\' -> {
            if (pos >= s.length) return null
            when (val esc = s[pos++]) {
              '"' -> sb.append('"')
              '\\' -> sb.append('\\')
              '/' -> sb.append('/')
              'b' -> sb.append('\b')
              'f' -> sb.append('\u000C')
              'n' -> sb.append('\n')
              'r' -> sb.append('\r')
              't' -> sb.append('\t')
              'u' -> {
                if (pos + 4 > s.length) return null
                val code = s.substring(pos, pos + 4).toIntOrNull(16) ?: return null
                pos += 4
                sb.append(code.toChar())
              }
              else -> return null
            }
          }
          else -> sb.append(c)
        }
      }
      return null
    }

    private fun readNumber(): Double? {
      val start = pos
      if (peek() == '-') pos++
      if (pos >= s.length) return null
      if (s[pos] == '0') {
        pos++
      } else if (s[pos] in '1'..'9') {
        while (pos < s.length && s[pos] in '0'..'9') pos++
      } else {
        return null
      }
      if (peek() == '.') {
        pos++
        if (pos >= s.length || s[pos] !in '0'..'9') return null
        while (pos < s.length && s[pos] in '0'..'9') pos++
      }
      if (peek() == 'e' || peek() == 'E') {
        pos++
        if (peek() == '+' || peek() == '-') pos++
        if (pos >= s.length || s[pos] !in '0'..'9') return null
        while (pos < s.length && s[pos] in '0'..'9') pos++
      }
      if (pos <= start) return null
      return s.substring(start, pos).toDoubleOrNull()
    }

    private fun consumeLiteral(lit: String): Boolean {
      if (!s.startsWith(lit, pos)) return false
      pos += lit.length
      return true
    }

    private fun consume(expected: Char): Boolean {
      if (peek() != expected) return false
      pos++
      return true
    }

    private fun peek(): Char? = if (pos < s.length) s[pos] else null

    private fun skipWs() {
      while (pos < s.length) {
        when (s[pos]) {
          ' ', '\t', '\r', '\n' -> pos++
          else -> return
        }
      }
    }

    companion object {
      private const val MAX_DEPTH = 32
    }
  }
}

private fun encodeChartEnvelope(chart: ScriptRunOutput.Chart): String = buildString {
  append("""{"type":"chart","title":""")
  appendJsonString(chart.title)
  append(""","bars":[""")
  chart.bars.forEachIndexed { i, bar ->
    if (i > 0) append(',')
    append("""{"label":""")
    appendJsonString(bar.label)
    append(""","value":""")
    append(if (bar.value.isFinite()) bar.value.toString() else "0")
    append('}')
  }
  append(']')
  if (chart.note.isNotEmpty()) {
    append(""","note":""")
    appendJsonString(chart.note)
  }
  append('}')
}

private fun StringBuilder.appendJsonString(value: String) {
  append('"')
  for (c in value) {
    when (c) {
      '"' -> append("\\\"")
      '\\' -> append("\\\\")
      '\b' -> append("\\b")
      '\u000C' -> append("\\f")
      '\n' -> append("\\n")
      '\r' -> append("\\r")
      '\t' -> append("\\t")
      else -> if (c < ' ') {
        append("\\u")
        append(c.code.toString(16).padStart(4, '0'))
      } else {
        append(c)
      }
    }
  }
  append('"')
}
