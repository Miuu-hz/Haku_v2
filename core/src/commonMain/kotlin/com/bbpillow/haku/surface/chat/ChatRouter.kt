package com.bbpillow.haku.surface.chat

import kotlin.math.abs

/** DIARY = the existing path, checked against the user's records. GENERAL = the model's own knowledge, labelled as possibly wrong. */
enum class ChatRoute {
  DIARY, GENERAL;

  fun other(): ChatRoute = if (this == DIARY) GENERAL else DIARY
}

/** Which layer of the 4-layer chat router made the final decision. */
enum class RouteDecisionLayer { RULE, EXEMPLARS, FALLBACK, FORCED }

/** Layer 2 embedding similarity scores and margin (`lifeScore - generalScore`). */
data class RouteEmbedOutput(val lifeScore: Float, val generalScore: Float, val margin: Float)

/** Full routing decision including layer provenance and whether the question landed in the grey zone. */
data class RouteDecisionOutput(
  val route: ChatRoute,
  val layer: RouteDecisionLayer,
  val margin: Float? = null,
  val greyZone: Boolean = false,
)

object ChatRouter {
  const val ROUTE_MARGIN = 0.01f
  private val STRONG_LIFE = listOf("ฉัน", "ตัวเอง", "ล่าสุด", "ครั้งก่อน", "ไปไหน", "ไปที่ไหน", "นัด", "บันทึก", "จำได้", "วันไหน", "เดือนไหน", "ที่แล้ว")

  // Thai drops the subject: "ไปเซ็นทรัลเวิลด์ทำไม" is about the user even with a knowledge cue. Not ไปรษณีย์.
  // "แวะร้านหนังสือ สยาม ได้หนังสืออะไรมา" (Fold5 2026-12-06 went GENERAL by fallback): stopping by is the user's trip too.
  private val STARTS_WITH_GOING = Regex("""^(?:ไป(?!รษณีย์)|แวะ)""") // "ไป(?!ร)" also dropped "ไปร้าน…"

  // Evaluated after KNOWLEDGE because pronouns appear inside ordinary words such as ผมร่วง and เราเตอร์.
  private val WEAK_PRONOUN = listOf("ผม", "เรา", "หนู")
  private val OWN_WHEREABOUTS = listOf("ไปไหน", "ไปที่ไหน", "ครั้งก่อน", "จำได้")

  private val KNOWLEDGE = listOf(
    "สูตร", "วิธี", "ทำยังไง", "ทำอย่างไร", "แก้ยังไง", "ใช้ยังไง", "ควร", "ต่างกัน",
    "ข้อดี", "ข้อเสีย", "คืออะไร", "หมายถึง", "แปล", "ของคำว่า", "อธิบาย", "คำนวณ", "เท่ากับ",
    "ทำไม", "เล่า", "แต่ง", "เขียน", "แนะนำ"
  )

  private val COMPARISON_ADVICE = Regex("""หรือ.+ดีกว่า""")
  private val ADVICE_QUESTION = Regex("""หรือ.+ดีกว่า|ควร.+(?:ไหม|มั้ย|มั๊ย)|ดี(?:ไหม|มั้ย|มั๊ย)""")
  private val PERSONAL_PAST_CUE = Regex(
    """เมื่อวาน|เมื่อเช้า|เมื่อคืน|วันนี้(?:ฉัน|ผม)|ไปไหนมา|กี่โมงที่|(?:ฉัน|(?<![ก-๛])ผม(?!ร่วง|หงอก|แห้ง|มัน|เสีย)).*(?:เคย|เพิ่ง|แล้ว|ไว้|มา)""",
  )
  // T4: "เกรงใจ ภาษาอังกฤษว่าอะไร" asks for a translation (the "ของคำว่า"/"แปลว่า" forms are already KNOWLEDGE cues)
  private val TRANSLATION_ASK = Regex("""ภาษา(?:อังกฤษ|ไทย|จีน|ญี่ปุ่น|เกาหลี|ฝรั่งเศส|เยอรมัน|สเปน)ว่า""")
  private val ASSISTANT_SELF = Regex(
    """^(?:(?:สวัสดี|หวัดดี|เฮ้|นี่|แล้ว|เอ่อ)\s*)*(?:คุณ|haku|ฮากุ)\s*(?:นี่|น่ะ)?\s*(?:ชื่อ(?:ว่า)?อะไร|คือ(?:อะไร|ใคร)|เป็น\s*(?:ใคร|อะไร|ตัวอะไร|เอไอ|ai\b|บอท)|(?:สามารถ)?(?:ทำ|ช่วย)(?:อะไร|ไร)ได้|มี(?:หน้าที่|ความสามารถ)อะไร|ทำงาน(?:ยังไง|อย่างไร))""",
    RegexOption.IGNORE_CASE,
  )

  // knowledge cues with no topic of their own: in a follow-up they ask about the turn before
  private val POINTS_BACK = setOf("ทำไม", "เล่า", "อธิบาย", "หมายถึง")

  // how far or how long a trip takes: general knowledge even when the message starts with ไป
  private val TRAVEL_INFO = listOf("กี่ชั่วโมง", "กี่นาที", "กี่กิโล", "กี่กม", "ไกลไหม", "ไกลแค่ไหน", "ไกลเท่าไหร่")

  // "12 คูณ 3", or "คูณ 10" after a number. ponytail: "ลบ 5" reads as minus, not delete; there is no delete-by-count command
  private val ARITHMETIC_REGEX = Regex("""\d\s*([-+*/x×]|คูณ|หาร|บวก|ลบ)\s*\d|^(คูณ|หาร|บวก|ลบ|ยกกำลัง)\s*\d""")

  // an English request with no question mark ("Explain…", "multiply that by 10"); "tell me where I went" is about the user
  private val ENGLISH_REQUEST = Regex("""^(explain|describe|define|tell|write|give|list|translate|summari[sz]e|compare|calculate|multiply|divide|add|subtract|convert)\b""", RegexOption.IGNORE_CASE)
  private val ENGLISH_SELF = Regex("""\b(i|my|mine)\b""", RegexOption.IGNORE_CASE)

  private val FOLLOW_UP = listOf(
    "อันนั้น", "อันนี้", "เรื่องนั้น", "เรื่องนี้", "ข้อนั้น", "ข้อนี้", "ที่ว่า", "ที่บอก",
    "ต่อสิ", "ต่อเลย", "ต่ออีก", "ขยายความ", "ยกตัวอย่าง", "อีกที", "กว่านี้",
  )
  private val ENDS_LIKE_FOLLOW_UP = Regex("""(ล่ะ|หละ)[\s?？]*$""")

  /** The message leans on the turn before it ("แล้วอันนั้นล่ะ"), so on its own it says little about where it belongs. */
  fun isFollowUp(question: String): Boolean {
    val trimmed = question.trim()
    return trimmed.startsWith("แล้ว") || ENDS_LIKE_FOLLOW_UP.containsMatchIn(trimmed) || FOLLOW_UP.any { it in trimmed }
  }

  private val CHAT_REFERENCE = listOf(
    "ถามอะไร", "ที่ถาม", "ถามไป", "ที่ตอบ", "ตอบว่า", "ตอบไป", "ที่คุย", "คุยกัน", "ที่บอก",
    "เมื่อกี้ถาม", "เมื่อกี้ตอบ", "เมื่อกี้พูด", "เมื่อกี้บอก", "เมื่อกี้คุย",
  )

  /** The message asks about this conversation ("เมื่อกี้ถามอะไรไป"), which only the chat's own history can answer. */
  fun refersToChat(question: String): Boolean = CHAT_REFERENCE.any { it in question }

  /**
   * Layers 1 & 2 word rules only (step 1, follow-up continuity, step 2). Returns null when the question
   * is ambiguous enough for Layer 2 embeddings / Layer 3 fallback.
   */
  /**
   * Asks where the user went or what they did at a time ("เมื่อวานไปไหนมา"): only the diary knows. Narrower than the DIARY rule,
   * because a folder without diary:read answers this with a notice instead of the model, and "ช่วยฉันสรุป" is still its work.
   */
  fun asksAboutOwnPast(question: String, hasTimeWord: Boolean): Boolean {
    val trimmed = question.trim()
    if (ADVICE_QUESTION.containsMatchIn(trimmed) && !PERSONAL_PAST_CUE.containsMatchIn(trimmed)) return false
    return hasTimeWord || OWN_WHEREABOUTS.any { it in trimmed } || (STARTS_WITH_GOING.containsMatchIn(trimmed) && TRAVEL_INFO.none { it in trimmed })
  }

  fun sureRuleRoute(question: String, hasTimeWord: Boolean, previous: ChatRoute? = null): ChatRoute? {
    val trimmed = question.trim()

    // 1. hasTimeWord or any STRONG_LIFE cue -> DIARY. "ไปเชียงใหม่ขับรถกี่ชั่วโมง" asks about the trip, not about the user.
    val adviceWithoutPast = ADVICE_QUESTION.containsMatchIn(trimmed) && !PERSONAL_PAST_CUE.containsMatchIn(trimmed)
    val effectiveTimeWord = hasTimeWord && !adviceWithoutPast
    val goingAboutUser = STARTS_WITH_GOING.containsMatchIn(trimmed) && TRAVEL_INFO.none { it in trimmed }
    if (effectiveTimeWord || STRONG_LIFE.any { trimmed.contains(it) } || goingAboutUser) {
      return ChatRoute.DIARY
    }

    // a follow-up stays where the chat already is, also with a cue that only points back ("แล้วทำไมถึงไป"); "แล้วสูตรต้มยำล่ะ" names a new topic
    val knowledge = KNOWLEDGE.filter { it in trimmed }
    val comparison = COMPARISON_ADVICE.containsMatchIn(trimmed)
    val aboutAssistant = ASSISTANT_SELF.containsMatchIn(trimmed) || TRANSLATION_ASK.containsMatchIn(trimmed)
    val task = ARITHMETIC_REGEX.containsMatchIn(trimmed) ||
      (ENGLISH_REQUEST.containsMatchIn(trimmed) && !ENGLISH_SELF.containsMatchIn(trimmed))
    if (previous != null && isFollowUp(trimmed) && !task && !comparison && !aboutAssistant && knowledge.all { it in POINTS_BACK }) {
      return previous
    }

    // 2. any KNOWLEDGE cue, an arithmetic expression, an English request or how far/long a trip is -> GENERAL.
    // The trip rule is sure: without it the example questions read "ไปเชียงใหม่ขับรถกี่ชั่วโมง" as about the user.
    val tripInfo = STARTS_WITH_GOING.containsMatchIn(trimmed) && TRAVEL_INFO.any { it in trimmed }
    if (knowledge.isNotEmpty() || task || tripInfo || comparison || aboutAssistant) {
      return ChatRoute.GENERAL
    }

    return null
  }

  /**
   * Full 4-layer decision: forced route -> sure word rules -> statement guard -> exemplar embeddings -> steps 3-5 fallback.
   */
  fun decide(
    question: String,
    isQuestion: Boolean,
    hasTimeWord: Boolean,
    hasWordHit: Boolean,
    previous: ChatRoute? = null,
    embedVerdict: RouteEmbedOutput? = null,
    forcedRoute: ChatRoute? = null,
  ): RouteDecisionOutput {
    if (forcedRoute != null) {
      return RouteDecisionOutput(forcedRoute, RouteDecisionLayer.FORCED, margin = null, greyZone = false)
    }

    sureRuleRoute(question, hasTimeWord, previous)?.let {
      return RouteDecisionOutput(it, RouteDecisionLayer.RULE, margin = null, greyZone = false)
    }

    // 6. Statements keep today's short acknowledgement path and never enter Layer 2 or the grey zone.
    if (!isQuestion) {
      return RouteDecisionOutput(ChatRoute.DIARY, RouteDecisionLayer.RULE, margin = null, greyZone = false)
    }

    if (embedVerdict != null && abs(embedVerdict.margin) >= ROUTE_MARGIN) {
      val route = if (embedVerdict.margin >= 0f) ChatRoute.DIARY else ChatRoute.GENERAL
      return RouteDecisionOutput(route, RouteDecisionLayer.EXEMPLARS, margin = embedVerdict.margin, greyZone = false)
    }

    val trimmed = question.trim()
    val fallbackRoute = when {
      // 3. any WEAK_PRONOUN cue -> DIARY
      WEAK_PRONOUN.any { trimmed.contains(it) } -> ChatRoute.DIARY
      // 4. hasWordHit -> DIARY
      hasWordHit -> ChatRoute.DIARY
      // 5. isQuestion -> GENERAL
      else -> ChatRoute.GENERAL
    }
    return RouteDecisionOutput(fallbackRoute, RouteDecisionLayer.FALLBACK, margin = embedVerdict?.margin, greyZone = true)
  }

  /**
   * @param isQuestion the message asks something (ChatPresenter.isQuestion)
   * @param hasTimeWord the message names a date or period the diary can look up, or asks about right now
   * @param hasWordHit the word search found a record or core fact for this message
   * @param previous the route of the turn before, null at the start of a chat
   */
  fun route(
    question: String,
    isQuestion: Boolean,
    hasTimeWord: Boolean,
    hasWordHit: Boolean,
    previous: ChatRoute? = null,
    embedVerdict: RouteEmbedOutput? = null,
  ): ChatRoute = decide(question, isQuestion, hasTimeWord, hasWordHit, previous, embedVerdict).route
}
