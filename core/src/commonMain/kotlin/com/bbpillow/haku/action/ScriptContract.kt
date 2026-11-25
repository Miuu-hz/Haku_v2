package com.bbpillow.haku.action

import okio.ByteString.Companion.decodeBase64

/*
 * P4.3 shared contract for sandboxed JavaScript skill execution.
 * Core defines limits, input/output types, and envelope parsing so Android WebView stays behind [ScriptRunner].
 */

/** Hard resource and payload limits for sandboxed script runs. */
object ScriptLimits {
  const val MAX_SCRIPT_BYTES = 64 * 1024
  const val MAX_ARGS_BYTES = 32 * 1024
  const val MAX_TEXT_CHARS = 16_000
  const val MAX_PNG_BYTES = 2 * 1024 * 1024
  const val DEFAULT_TIMEOUT_MS = 5_000L
  const val MAX_TIMEOUT_MS = 10_000L
}

/** Input to [ScriptRunner.run]: JavaScript source, JSON arguments string, and bounded timeout. */
data class ScriptRunInput(
  val script: String,
  val argsJson: String,
  val timeoutMs: Long = ScriptLimits.DEFAULT_TIMEOUT_MS,
)

/** Validated result returned by a sandboxed script. */
sealed interface ScriptRunOutput {
  data class Text(val text: String) : ScriptRunOutput

  data class Png(val bytes: ByteArray, val caption: String = "") : ScriptRunOutput {
    override fun equals(other: Any?): Boolean {
      if (this === other) return true
      if (other !is Png) return false
      return bytes.contentEquals(other.bytes) && caption == other.caption
    }

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + caption.hashCode()
  }

  data class Error(val message: String) : ScriptRunOutput
}

/** Runs untrusted skill scripts in an isolated runtime. */
interface ScriptRunner {
  suspend fun run(input: ScriptRunInput): ScriptRunOutput
}

/**
 * Validates script inputs and parses the JSON envelope returned from the WebView bridge without `java.*` / `android.*`.
 * Rejects oversized, malformed, or non-PNG payloads with Thai messages.
 */
object ScriptResultParser {
  /** Caps raw bridge JSON before parsing so an untrusted script cannot force huge allocations. */
  const val MAX_RAW_ENVELOPE_CHARS = 3 * 1024 * 1024
  private const val MAX_CAPTION_CHARS = 500
  private const val MAX_ERROR_DETAIL_CHARS = 200
  private const val PNG_DATA_URL_PREFIX = "data:image/png;base64,"
  private val PNG_MAGIC = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47,
    0x0D, 0x0A, 0x1A, 0x0A,
  )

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

  /** Parses `{"type":"text","text":"..."}` or `{"type":"png","data":"<base64>","caption":"..."}`. */
  fun parseJsonEnvelope(rawJson: String): ScriptRunOutput {
    if (rawJson.isBlank()) return ScriptRunOutput.Error("สคริปต์ไม่ส่งผลลัพธ์กลับมา")
    if (rawJson.length > MAX_RAW_ENVELOPE_CHARS) {
      return ScriptRunOutput.Error("ผลลัพธ์จากสคริปต์มีขนาดเกินกำหนด")
    }
    val fields = JsonObjectReader(rawJson).parseRoot()
      ?: return ScriptRunOutput.Error("รูปแบบผลลัพธ์จากสคริปต์ไม่ถูกต้อง")
    val type = (fields["type"] as? JsonVal.Str)?.value
      ?: return ScriptRunOutput.Error("ไม่พบชนิดผลลัพธ์จากสคริปต์")

    return when (type) {
      "text" -> parseText(fields)
      "png" -> parsePng(fields)
      "error" -> parseError(fields)
      else -> ScriptRunOutput.Error("ไม่รู้จักชนิดผลลัพธ์จากสคริปต์")
    }
  }

  private fun parseText(fields: Map<String, JsonVal>): ScriptRunOutput {
    val text = (fields["text"] as? JsonVal.Str)?.value
      ?: return ScriptRunOutput.Error("ผลลัพธ์ข้อความไม่ถูกต้อง")
    return ScriptRunOutput.Text(text.trim().take(ScriptLimits.MAX_TEXT_CHARS))
  }

  private fun parsePng(fields: Map<String, JsonVal>): ScriptRunOutput {
    val rawData = (fields["data"] as? JsonVal.Str)?.value?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?: return ScriptRunOutput.Error("ไม่มีข้อมูลภาพ PNG")
    val caption = when (val c = fields["caption"]) {
      null, JsonVal.Null -> ""
      is JsonVal.Str -> c.value.trim().take(MAX_CAPTION_CHARS)
      JsonVal.Other -> return ScriptRunOutput.Error("คำอธิบายภาพไม่ถูกต้อง")
    }
    val cleanBase64 = if (rawData.startsWith(PNG_DATA_URL_PREFIX)) {
      rawData.removePrefix(PNG_DATA_URL_PREFIX)
    } else {
      rawData
    }
    if (cleanBase64.isBlank()) return ScriptRunOutput.Error("ไม่มีข้อมูลภาพ PNG")
    val bytes = cleanBase64.decodeBase64()?.toByteArray()
      ?: return ScriptRunOutput.Error("ข้อมูลภาพ Base64 ไม่ถูกต้อง")
    if (bytes.size > ScriptLimits.MAX_PNG_BYTES) {
      return ScriptRunOutput.Error("ภาพผลลัพธ์มีขนาดเกินกำหนด")
    }
    if (!hasPngMagic(bytes)) {
      return ScriptRunOutput.Error("ไฟล์ภาพไม่ใช่ PNG ที่ถูกต้อง")
    }
    return ScriptRunOutput.Png(bytes = bytes, caption = caption)
  }

  private fun parseError(fields: Map<String, JsonVal>): ScriptRunOutput.Error {
    val detail = (fields["message"] as? JsonVal.Str)?.value?.trim()?.take(MAX_ERROR_DETAIL_CHARS).orEmpty()
    val msg = if (detail.isNotEmpty()) "สคริปต์ทำงานผิดพลาด: $detail" else "สคริปต์ทำงานผิดพลาด"
    return ScriptRunOutput.Error(msg)
  }

  private fun hasPngMagic(bytes: ByteArray): Boolean {
    if (bytes.size < PNG_MAGIC.size) return false
    for (i in PNG_MAGIC.indices) {
      if (bytes[i] != PNG_MAGIC[i]) return false
    }
    return true
  }

  private sealed interface JsonVal {
    data class Str(val value: String) : JsonVal
    data object Null : JsonVal
    data object Other : JsonVal
  }

  /** Minimal strict JSON object reader so `core` needs no JSON library dependency. */
  private class JsonObjectReader(private val s: String) {
    private var pos = 0

    fun parseRoot(): Map<String, JsonVal>? {
      skipWs()
      val map = readObject(depth = 0) ?: return null
      skipWs()
      return if (pos == s.length) map else null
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

    private fun readValue(depth: Int): JsonVal? {
      if (depth > MAX_DEPTH || pos >= s.length) return null
      return when (s[pos]) {
        '"' -> readString()?.let(JsonVal::Str)
        '{' -> readObject(depth)?.let { JsonVal.Other }
        '[' -> if (skipArray(depth)) JsonVal.Other else null
        't' -> if (consumeLiteral("true")) JsonVal.Other else null
        'f' -> if (consumeLiteral("false")) JsonVal.Other else null
        'n' -> if (consumeLiteral("null")) JsonVal.Null else null
        '-', in '0'..'9' -> if (skipNumber()) JsonVal.Other else null
        else -> null
      }
    }

    private fun skipArray(depth: Int): Boolean {
      if (depth > MAX_DEPTH || !consume('[')) return false
      skipWs()
      if (peek() == ']') {
        pos++
        return true
      }
      while (true) {
        skipWs()
        if (readValue(depth + 1) == null) return false
        skipWs()
        if (peek() == ',') {
          pos++
        } else if (peek() == ']') {
          pos++
          return true
        } else {
          return false
        }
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

    private fun skipNumber(): Boolean {
      val start = pos
      if (peek() == '-') pos++
      if (pos >= s.length) return false
      if (s[pos] == '0') {
        pos++
      } else if (s[pos] in '1'..'9') {
        while (pos < s.length && s[pos] in '0'..'9') pos++
      } else {
        return false
      }
      if (peek() == '.') {
        pos++
        if (pos >= s.length || s[pos] !in '0'..'9') return false
        while (pos < s.length && s[pos] in '0'..'9') pos++
      }
      if (peek() == 'e' || peek() == 'E') {
        pos++
        if (peek() == '+' || peek() == '-') pos++
        if (pos >= s.length || s[pos] !in '0'..'9') return false
        while (pos < s.length && s[pos] in '0'..'9') pos++
      }
      return pos > start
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
