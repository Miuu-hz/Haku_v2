package com.bbpillow.haku.voice

import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Strips junk (refusals, echoed prompt) from a raw per-clip transcript. */
object TranscriptCleaner {
  private const val MAX_REFUSAL_CHARS = 400

  // Whitespace is allowed between any words because the model sometimes inserts spaces.
  private val ECHO = Regex(
    "ถอด\\s*เสียง\\s*พูด.{0,40}?ไฟล์\\s*เสียง|ตอบ\\s*เฉพาะ\\s*ข้อความ\\s*ที่\\s*ได้\\s*ยิน|ชื่อ\\s*เฉพาะ\\s*ที่\\s*อาจ\\s*ได้\\s*ยิน",
    RegexOption.DOT_MATCHES_ALL,
  )
  private val REFUSAL_PHRASES = listOf(
    "ไม่สามารถถอดเสียง",
    "ไม่สามารถถอดความ",
    "ไม่สามารถฟังเสียง",
    "ไม่สามารถแปลงเสียง",
    "ไม่สามารถประมวลผลไฟล์เสียง",
    "ไม่สามารถเข้าถึงไฟล์เสียง",
    "ไม่สามารถเล่นไฟล์เสียง",
    "ไม่สามารถรับฟัง",
    "ไม่สามารถดำเนินการตามคำขอ",
    "ไม่สามารถทำตามคำขอ",
    "อัปโหลดไฟล์เสียง",
    "อัพโหลดไฟล์เสียง",
    "แนบไฟล์เสียง",
    "ระบุไฟล์เสียง",
    "ไม่ได้รับไฟล์เสียง",
    "ไม่มีไฟล์เสียง",
    "เป็นโมเดลภาษา",
    "ในฐานะai",
    "ในฐานะเอไอ",
  )
  private val THAI_REFUSAL_REGEX = Regex("ขออภัย.{0,60}ไม่สามารถ", RegexOption.DOT_MATCHES_ALL)
  private val ENGLISH_REFUSAL_REGEXES = listOf(
    Regex(
      """\bi\s*(?:can'?t|cannot|am\s+unable\s+to|do\s+not\s+have\s+the\s+ability\s+to)\s+(?:transcribe|listen|hear|process|access)\b""",
      setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    ),
    Regex(
      """\bsorry.{0,60}(?:can'?t|cannot|unable\s+to)\s+(?:transcribe|listen|hear|process|access)\b""",
      setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    ),
    Regex("""\bas\s+an\s+ai\b""", RegexOption.IGNORE_CASE),
    Regex("""\bas\s+a\s+language\s+model\b""", RegexOption.IGNORE_CASE),
    Regex("""\bplease\s+(?:provide|upload|attach)\s+(?:an?\s+)?audio\b""", RegexOption.IGNORE_CASE),
    Regex("""\bno\s+audio\s+(?:file|provided|attached|detected)\b""", RegexOption.IGNORE_CASE),
  )

  fun clean(text: String): String {
    if (isRefusal(text)) return ""
    val cut = ECHO.find(text)?.let { text.substring(0, it.range.first) } ?: text
    val out = cut.trim()
    return if (isRefusal(out)) "" else out
  }

  // A refusal opens with the phrase and talks about the audio itself. Real speech such as
  // "ขออภัยครับ วันนี้ไม่สามารถมาประชุมได้" or "I can't access the server" has no audio cue, so it survives.
  private const val MAX_REFUSAL_START = 40
  private val AUDIO_CUE = Regex("""เสียง|ถอด|คำขอ|โมเดลภาษา|ไม่สามารถตอบ|audio|transcri|listen|hear|request|languagemodel""", RegexOption.IGNORE_CASE)

  fun isRefusal(text: String): Boolean {
    val compact = text.filterNot { it.isWhitespace() }
    if (compact.isEmpty() || compact.length > MAX_REFUSAL_CHARS) return false
    if (!AUDIO_CUE.containsMatchIn(compact)) return false
    val compactLower = compact.lowercase()
    val starts = buildList {
      REFUSAL_PHRASES.forEach { p -> compactLower.indexOf(p).takeIf { it >= 0 }?.let(::add) }
      THAI_REFUSAL_REGEX.find(compact)?.let { add(it.range.first) }
      ENGLISH_REFUSAL_REGEXES.forEach { r -> r.find(text)?.let { m -> add(compactIndex(text, m.range.first)) } }
    }
    return starts.any { it <= MAX_REFUSAL_START }
  }

  private fun compactIndex(text: String, rawIndex: Int): Int = text.substring(0, rawIndex).count { !it.isWhitespace() }
}

data class RefineWindow(val raw: String, val output: String, val accepted: Boolean, val reason: String?)

data class RefineResult(
  val cleaned: List<String>,
  val topic: String,
  val corrected: String,
  val summary: String,
  val windows: List<RefineWindow>,
)

class TranscriptRefiner(
  private val generate: suspend (prompt: String) -> String,
  private val windowChars: Int = 1000,
) {
  companion object {
    const val LENGTH_TOLERANCE = 0.30
    const val MAX_EDIT_RATIO = 0.5
    const val MAX_TOPIC_CHARS = 200
    const val TOPIC_SAMPLE_CHARS = 1500
    const val CONTEXT_TAIL_CHARS = 200
    const val SUMMARY_CHUNK_CHARS = 3000

    fun topicPrompt(sample: String) =
      "ข้อความด้านล่างเป็นบทสนทนา/การประชุมที่ถอดเสียงมา อาจมีคำผิดบ้าง\n" +
        "บอกชื่อหัวข้อสั้น ๆ ของบทสนทนาใน 1 บรรทัด ตอบเฉพาะชื่อหัวข้อ ไม่ต้องใส่คำว่าหัวข้อหรือบริบท ไม่ต้องอธิบายเพิ่ม\n" +
        "--- ข้อความ ---\n$sample\n--- จบข้อความ ---"

    fun refinePrompt(topic: String, glossary: List<String>, prevTail: String, raw: String): String =
      buildString {
        append("คุณช่วยแก้คำที่ถอดเสียงผิดในบทสนทนา\n")
        if (topic.isNotBlank()) append("หัวข้อ: $topic\n")
        if (glossary.isNotEmpty()) append("คำเฉพาะที่อาจพูดถึง: ${glossary.joinToString(", ")}\n")
        if (prevTail.isNotBlank()) append("บริบทก่อนหน้า (ใช้ประกอบเท่านั้น ห้ามพิมพ์ซ้ำ): $prevTail\n")
        append("คำสั่ง: แก้เฉพาะคำที่น่าจะฟังผิดให้เข้ากับบริบท รักษาลำดับ ความหมาย และสำนวนพูดเดิม ")
        append("ห้ามเพิ่ม ห้ามตัด ห้ามสรุป ห้ามอธิบาย ตอบเฉพาะข้อความที่แก้แล้ว\n")
        append("--- ข้อความดิบ ---\n$raw\n--- จบข้อความดิบ ---")
      }

    fun summaryPrompt(text: String) =
      "สรุปใจความสำคัญของบทสนทนาด้านล่างเป็นหัวข้อสั้น ๆ 3-7 ข้อ ภาษาไทย ขึ้นต้นแต่ละข้อด้วย \"- \" " +
        "ใช้เฉพาะข้อมูลในข้อความ ห้ามแต่งเติม ตอบเฉพาะรายการสรุป\n" +
        "--- ข้อความ ---\n$text\n--- จบข้อความ ---"
  }

  // correct=false skips the per-window word fix: on E2B it moved CER by ~0.2 points and cost ~4 min per 13 min of audio.
  suspend fun refine(clips: List<String>, glossary: List<String> = emptyList(), correct: Boolean = true): RefineResult {
    val cleaned = clips.map(TranscriptCleaner::clean)
    val parts = cleaned.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return RefineResult(cleaned, "", "", "", emptyList())

    val topic = safe { generate(topicPrompt(parts.joinToString(" ").take(TOPIC_SAMPLE_CHARS))) }
      ?.let { TranscriptCleaner.clean(it).take(MAX_TOPIC_CHARS) }.orEmpty()
    if (!correct) return RefineResult(cleaned, topic, parts.joinToString(" "), summarize(parts), emptyList())

    val windows = ArrayList<RefineWindow>()
    var prevTail = ""
    for (raw in splitWindows(parts)) {
      val w = refineWindow(raw, topic, glossary, prevTail)
      windows += w
      prevTail = w.output.takeLast(CONTEXT_TAIL_CHARS)
    }
    val corrected = windows.joinToString(" ") { it.output }
    return RefineResult(cleaned, topic, corrected, summarize(windows.map { it.output }), windows)
  }

  private fun splitWindows(parts: List<String>): List<String> {
    val out = ArrayList<String>()
    val cur = StringBuilder()
    for (p in parts) {
      if (cur.isNotEmpty() && cur.length + 1 + p.length > windowChars) {
        out += cur.toString(); cur.clear()
      }
      if (cur.isNotEmpty()) cur.append(' ')
      cur.append(p)
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
  }

  private suspend fun refineWindow(raw: String, topic: String, glossary: List<String>, prevTail: String): RefineWindow {
    val out = try {
      TranscriptCleaner.clean(generate(refinePrompt(topic, glossary, prevTail, raw)))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      return RefineWindow(raw, raw, false, "error: ${e.message ?: e::class.simpleName}")
    }
    val reason = rejectReason(raw, out)
    return if (reason == null) RefineWindow(raw, out, true, null) else RefineWindow(raw, raw, false, reason)
  }

  private fun rejectReason(raw: String, out: String): String? {
    if (out.isEmpty()) return "empty"
    val a = raw.filterNot { it.isWhitespace() }
    val b = out.filterNot { it.isWhitespace() }
    if (a.isEmpty()) return null
    if (abs(b.length - a.length) > a.length * LENGTH_TOLERANCE) return "length ${b.length} vs ${a.length}"
    val ratio = levenshtein(a, b).toDouble() / max(a.length, b.length)
    if (ratio > MAX_EDIT_RATIO) return "edit ratio ${"%.2f".format(ratio)}"
    return null
  }

  private suspend fun summarize(outputs: List<String>): String {
    val text = outputs.joinToString(" ")
    if (text.length <= SUMMARY_CHUNK_CHARS) return summaryOf(text)
    val chunks = ArrayList<String>()
    val cur = StringBuilder()
    for (o in outputs) {
      if (cur.isNotEmpty() && cur.length + o.length > SUMMARY_CHUNK_CHARS) { chunks += cur.toString(); cur.clear() }
      cur.append(o).append(' ')
    }
    if (cur.isNotEmpty()) chunks += cur.toString()
    val partial = chunks.map { summaryOf(it.trim()) }.filter { it.isNotEmpty() }
    return if (partial.size <= 1) partial.joinToString("\n") else summaryOf(partial.joinToString("\n"))
  }

  private suspend fun summaryOf(text: String): String =
    safe { generate(summaryPrompt(text)) }?.let(TranscriptCleaner::clean).orEmpty()

  private suspend fun safe(block: suspend () -> String): String? =
    try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

  private fun levenshtein(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    var cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
      cur[0] = i
      for (j in 1..b.length) {
        cur[j] = min(min(cur[j - 1], prev[j]) + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
      }
      val t = prev; prev = cur; cur = t
    }
    return prev[b.length]
  }
}
