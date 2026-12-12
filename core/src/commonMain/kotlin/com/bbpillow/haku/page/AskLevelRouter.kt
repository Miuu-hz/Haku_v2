package com.bbpillow.haku.page

/** How wide a question reaches: one fact from a page, or the whole picture of a category/project. */
/** [MIXED] = unsure: pages first, summaries fill the rest. */
enum class AskLevel { SPECIFIC, OVERVIEW, MIXED }

/** What the answer is for; T5 uses it, M4 only the level. */
enum class AskTask { SEARCH, SUMMARY, ANALYSIS, TEMPLATE }

data class AskRoute(val level: AskLevel, val task: AskTask)

/**
 * Rules-first question router (plan M4): no model call. Unsure = SPECIFIC, the cheaper path that already cites pages.
 * A strong overview cue always wins; a weak one (สรุป, เป็นยังไงบ้าง, เทียบ) loses to a question word asking for one fact.
 */
object AskLevelRouter {
  private val TEMPLATE = listOf("swot", "canvas", "4p", "แผนการตลาด", "แผนธุรกิจ", "businessplan", "marketingplan", "ทำแผน", "ร่างแผน")
  private val ANALYSIS = listOf("วิเคราะห์", "จุดแข็ง", "จุดอ่อน", "กลยุทธ์", "โอกาสและความเสี่ยง", "analy", "strateg", "strengths", "weakness")
  private val STRONG_SUMMARY = listOf(
    "ภาพรวม", "โดยรวม", "สรุปทั้งหมด", "สรุปหมวด", "สรุปโปรเจ", "สรุปโครงการ", "ทั้งโปรเจ", "ทั้งหมวด", "overview", "summarize", "summary",
  )
  // intent families of a whole-picture question: big picture, direction, position/risks, progress, audience segments
  private val BIG_PICTURE = listOf("ภาพใหญ่", "มุมกว้าง", "ทั้งระบบ", "เล่าเรื่องทั้งหมด", "bigpicture")
  private val DIRECTION = listOf("ปรับตัว", "ทิศทาง", "whatshouldwe", "nextstep", "roadmap")
  private val POSITION = listOf("ได้เปรียบ", "เสียเปรียบ", "จุดเด่น", "โอกาส", "ความเสี่ยง", "อุปสรรค", "ข้อจำกัด", "risk", "opportunit")
  private val PROGRESS = listOf("ไปถึงไหน", "คืบหน้า", "สถานะโปรเจ", "สถานะโครงการ", "progress")
  private val AUDIENCE = listOf("กลุ่มลูกค้า", "กลุ่มเป้าหมาย", "พฤติกรรมลูกค้า", "ลูกค้าของเราเป็นใคร", "ลูกค้าเป็นใคร", "targetaudience", "customersegment")
  private val ADVICE = listOf("ควรทำอะไร", "ควรทำยังไง", "ควรยังไง", "ต่อไปควร", "ควรโฟกัส", "ควรเริ่ม", "แนะนำ")
  private val WEAK = listOf("สรุป", "เป็นยังไงบ้าง", "เป็นอย่างไรบ้าง", "เทียบ", "เปรียบเทียบ")
  private val SPECIFIC = listOf("ราคา", "ต้นทุน", "เท่าไร", "เท่าไหร่", "วันไหน", "ใคร", "ที่ไหน", "กี่", "เมื่อไร", "เมื่อไหร่", "เบอร์", "price", "cost", "when", "who", "where", "how much")
  // whole-scope signals with no one-fact cue: not sure enough for OVERVIEW, too wide for pages alone
  private val AGGREGATE = listOf(
    "บ้าง", "ทั้งหมด", "ส่วนใหญ่", "หลักๆ", "หลัก", "overall", "ingeneral", "onthewhole", "ประเมิน", "ปัญหา", "จุดที่ต้องแก้", "เป็นไง", "ทำอะไรไปแล้ว", "ทำอะไรมา", "ทำอะไรไปบ้าง", "evaluate", "problem",
  )
  private val ONE_FACT_EXTRA = listOf("ชื่ออะไร", "รหัส", "เลขที่")
  // one day or an explicit number/date is one fact, whatever else the sentence says (checked after template/analysis cues)
  private val DAY = listOf("เมื่อวาน", "วันนี้", "พรุ่งนี้", "วันที่", "today", "yesterday", "tomorrow")
  private val ALL = listOf("ทั้งหมด", "ทุกอย่าง", "ทุกหน้า")

  fun route(question: String): AskRoute {
    val q = question.lowercase().filterNot { it.isWhitespace() }
    fun has(words: List<String>) = words.any { it in q }
    return when {
      has(TEMPLATE) -> AskRoute(AskLevel.OVERVIEW, AskTask.TEMPLATE)
      has(ANALYSIS) -> AskRoute(AskLevel.OVERVIEW, AskTask.ANALYSIS)
      has(DAY) || q.any { it.isDigit() } -> AskRoute(AskLevel.SPECIFIC, AskTask.SEARCH)
      has(POSITION) || has(DIRECTION) -> AskRoute(AskLevel.OVERVIEW, AskTask.ANALYSIS)
      has(BIG_PICTURE) || has(AUDIENCE) || (has(PROGRESS) && !has(SPECIFIC)) -> AskRoute(AskLevel.OVERVIEW, AskTask.SUMMARY)
      has(STRONG_SUMMARY) -> AskRoute(AskLevel.OVERVIEW, AskTask.SUMMARY)
      "เทียบ" in q && has(ALL) -> AskRoute(AskLevel.OVERVIEW, AskTask.ANALYSIS)
      has(ADVICE) && !has(SPECIFIC) -> AskRoute(AskLevel.OVERVIEW, AskTask.ANALYSIS)
      has(WEAK) && !has(SPECIFIC) -> AskRoute(AskLevel.OVERVIEW, AskTask.SUMMARY)
      has(AGGREGATE) && !has(SPECIFIC) && !has(ONE_FACT_EXTRA) -> AskRoute(AskLevel.MIXED, AskTask.SUMMARY)
      else -> AskRoute(AskLevel.SPECIFIC, AskTask.SEARCH)
    }
  }
}
