package com.bbpillow.haku.skill

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.ActionRequestInput
import com.bbpillow.haku.action.ExpenseAddActionHandler
import com.bbpillow.haku.action.FollowUpListActionHandler
import com.bbpillow.haku.action.NotesSearchActionHandler
import com.bbpillow.haku.action.SummarizeTextActionHandler
import com.bbpillow.haku.action.WikipediaActionHandler
import com.bbpillow.haku.expense.ExpenseKind
import com.bbpillow.haku.expense.ExpenseParser

/**
 * P4.7 built-in skills pack: five local/external skills routed through [ActionGate].
 * Kept under <= 3 slots and <= 600 instruction chars so the 2-4B on-device model fills them reliably.
 */
object HakuBuiltInSkills {
  val RECORD_EXPENSE = SkillRecord(
    name = "record-expense",
    title = "บันทึกรายรับรายจ่าย",
    description = "Record an income or expense entry with amount and label",
    instructions = "เรียก tool ครั้งเดียว ใส่ amount เป็นจำนวนเงิน (ห้ามเดาถ้าผู้ใช้ไม่ได้บอก) label เป็นชื่อรายการ และ kind เป็น \"รายรับ\" หรือ \"รายจ่าย\" ถ้าขาดจำนวนเงินหรือรายการให้ถามก่อน",
    slots = listOf(
      SkillSlot("amount", "จำนวนเงิน เช่น 85.50 หรือ 1,200", required = true),
      SkillSlot("label", "ชื่อรายการ เช่น ค่ากาแฟ", required = true),
      SkillSlot("kind", "รายรับ หรือ รายจ่าย (ค่าเริ่มต้น รายจ่าย)", required = false),
    ),
    action = ExpenseAddActionHandler.ACTION,
    aliases = listOf("รายจ่าย", "รายรับ", "จ่ายเงิน", "บันทึกเงิน"),
    source = SkillSource.BUILT_IN,
  )

  val SEARCH_NOTES = SkillRecord(
    name = "search-notes",
    title = "ค้นหาบันทึกเก่า",
    description = "Search past notes and diary entries by keyword, time period, or category",
    instructions = "เรียก tool ครั้งเดียว ใส่ query เป็นคำที่ต้องการค้นหา และใส่ period (เช่น เมื่อวาน สัปดาห์นี้) หรือ category ถ้าผู้ใช้ระบุ",
    slots = listOf(
      SkillSlot("query", "คำค้นหา", required = true),
      SkillSlot("period", "ช่วงเวลา เช่น เมื่อวาน สัปดาห์นี้", required = false),
      SkillSlot("category", "หมวดหมู่ เช่น daily core projects", required = false),
    ),
    action = NotesSearchActionHandler.ACTION,
    aliases = listOf("ค้นหา", "หาบันทึก", "บันทึกเก่า", "ค้นบันทึก"),
    source = SkillSource.BUILT_IN,
    readOnly = true,
  )

  val SUMMARIZE_TEXT = SkillRecord(
    name = "summarize-text",
    title = "สรุปข้อความ",
    description = "Summarize shared or pasted text into concise Thai bullet points",
    instructions = "เรียก tool ครั้งเดียว ใส่ text เป็นข้อความที่ผู้ใช้ส่งมาให้สรุป ห้ามแต่งข้อเท็จจริงเพิ่มเอง",
    slots = listOf(
      SkillSlot("text", "ข้อความที่ต้องการสรุป", required = true),
    ),
    action = SummarizeTextActionHandler.ACTION,
    aliases = listOf("สรุป", "ย่อความ", "สรุปข้อความ"),
    source = SkillSource.BUILT_IN,
    readOnly = true,
  )

  val FOLLOW_UPS = SkillRecord(
    name = "follow-ups",
    title = "รายการที่ต้องติดตาม",
    description = "List open tasks, pending appointment offers, and standing intentions to follow up",
    instructions = "เรียก tool ครั้งเดียวเพื่อรวมรายการงานค้าง นัดที่รอยืนยัน และความตั้งใจที่ตั้งไว้",
    slots = emptyList(),
    action = FollowUpListActionHandler.ACTION,
    aliases = listOf("ติดตาม", "งานค้าง", "ค้างอยู่", "ต้องทำ"),
    source = SkillSource.BUILT_IN,
    readOnly = true,
  )

  val LOOKUP_WIKIPEDIA = SkillRecord(
    name = "lookup-wikipedia",
    title = "ค้นหา Wikipedia",
    description = "Look up a short factual summary from official Wikipedia",
    instructions = "เรียก tool ครั้งเดียว ใส่ query เป็นหัวข้อที่ต้องการค้นหาใน Wikipedia และ lang เป็น th หรือ en ถ้าไม่ได้ระบุให้ใช้ th",
    slots = listOf(
      SkillSlot("query", "หัวข้อที่ต้องการค้นหา", required = true),
      SkillSlot("lang", "รหัสภาษา เช่น th หรือ en (ค่าเริ่มต้น th)", required = false),
    ),
    action = WikipediaActionHandler.ACTION,
    aliases = listOf("วิกิ", "วิกิพีเดีย", "wikipedia", "wiki"),
    source = SkillSource.BUILT_IN,
    readOnly = true,
  )

  val ALL: List<SkillRecord> = listOf(
    RECORD_EXPENSE,
    SEARCH_NOTES,
    SUMMARIZE_TEXT,
    FOLLOW_UPS,
    LOOKUP_WIKIPEDIA,
  )

  /** Converts a validated P4.7 skill call into an [ActionGate] card or a question; null = not one of these skills. */
  fun prepare(skill: SkillRecord, args: Map<String, String>, nowUtcMs: Long, tz: Int): SkillCall? {
    if (skill.action !in ACTIONS) return null
    // text.summarize accepts up to 10,000 chars, whereas SkillRecord.validate caps slots at 300 chars.
    if (skill.action == SummarizeTextActionHandler.ACTION) {
      return prepareSummarize(args)
    }
    val validated = when (val r = skill.validate(args)) {
      is SlotResult.Missing -> {
        val missingText = r.slots.joinToString { n -> skill.slots.first { it.name == n }.description }
        return SkillCall.AskUser("ยังขาด: $missingText")
      }
      is SlotResult.Ok -> r.arguments
    }
    return when (skill.action) {
      ExpenseAddActionHandler.ACTION -> prepareExpense(validated, nowUtcMs, tz)
      NotesSearchActionHandler.ACTION -> prepareSearch(skill, validated, nowUtcMs, tz)
      FollowUpListActionHandler.ACTION -> prepareFollowUps(skill, nowUtcMs, tz)
      WikipediaActionHandler.ACTION -> prepareWikipedia(validated)
      else -> null
    }
  }

  private fun prepareExpense(args: Map<String, String>, nowUtcMs: Long, tz: Int): SkillCall {
    val amountRaw = args.getValue("amount")
    val label = args.getValue("label")
    val (amountKind, satang) = ExpenseParser.parse(amountRaw)
      ?: return SkillCall.AskUser("จำนวนเงินไม่ถูกต้อง กรุณาระบุจำนวนเงินเป็นตัวเลขที่มากกว่า 0")
    val kindRaw = args["kind"]
    val kind = if (!kindRaw.isNullOrBlank()) {
      ExpenseParser.parseKind(kindRaw)
    } else if (amountKind == ExpenseKind.INCOME) {
      amountKind
    } else {
      ExpenseParser.parseKind(label)
    }
    val kindThai = if (kind == ExpenseKind.INCOME) "รายรับ" else "รายจ่าย"
    val preparedArgs = mapOf(
      "amount" to amountRaw,
      "label" to label,
      "kind" to kind.name,
      "atUtcMs" to nowUtcMs.toString(),
      "tzOffsetMinutes" to tz.toString(),
    )
    return SkillCall.Propose(
      ActionRequestInput(
        action = ExpenseAddActionHandler.ACTION,
        arguments = preparedArgs,
        title = "บันทึก$kindThai ${ExpenseParser.formatBaht(satang)} บาท",
        detail = label,
        origin = ActionOrigin.SKILL,
      ),
    )
  }

  private fun prepareSearch(skill: SkillRecord, args: Map<String, String>, nowUtcMs: Long, tz: Int): SkillCall {
    val detail = listOfNotNull(args["query"], args["period"], args["category"]).joinToString(" · ")
    val preparedArgs = args + mapOf(
      "nowUtcMs" to nowUtcMs.toString(),
      "tzOffsetMinutes" to tz.toString(),
    )
    return SkillCall.Propose(
      ActionRequestInput(
        action = NotesSearchActionHandler.ACTION,
        arguments = preparedArgs,
        title = "${skill.title}: ${args.getValue("query")}",
        detail = detail,
        origin = ActionOrigin.SKILL,
      ),
    )
  }

  private fun prepareSummarize(args: Map<String, String>): SkillCall {
    val raw = args["text"]?.trim()?.takeIf { it.isNotEmpty() }
      ?: return SkillCall.AskUser("ยังขาด: ข้อความที่ต้องการสรุป")
    val capped = raw.take(SummarizeTextActionHandler.MAX_INPUT_CHARS).let {
      if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it
    }
    return SkillCall.Propose(
      ActionRequestInput(
        action = SummarizeTextActionHandler.ACTION,
        arguments = mapOf("text" to capped),
        title = SUMMARIZE_TEXT.title,
        detail = "${capped.length} ตัวอักษร",
        origin = ActionOrigin.SKILL,
      ),
    )
  }

  private fun prepareFollowUps(skill: SkillRecord, nowUtcMs: Long, tz: Int): SkillCall =
    SkillCall.Propose(
      ActionRequestInput(
        action = FollowUpListActionHandler.ACTION,
        arguments = mapOf(
          "nowUtcMs" to nowUtcMs.toString(),
          "tzOffsetMinutes" to tz.toString(),
        ),
        title = skill.title,
        detail = "งานค้าง · นัดรอยืนยัน · ความตั้งใจ",
        origin = ActionOrigin.SKILL,
      ),
    )

  private fun prepareWikipedia(args: Map<String, String>): SkillCall {
    val query = args.getValue("query")
    val lang = args["lang"]?.lowercase()?.takeIf { LANG_RULE.matches(it) } ?: "th"
    val host = "$lang.wikipedia.org"
    return SkillCall.Propose(
      ActionRequestInput(
        action = WikipediaActionHandler.ACTION,
        arguments = mapOf("query" to query, "lang" to lang),
        title = "ค้นหา Wikipedia · $query",
        detail = "$host · $query",
        origin = ActionOrigin.SKILL,
        warning = "ข้อมูลนี้จะออกจากเครื่องไปที่ $host",
      ),
    )
  }

  private val LANG_RULE = Regex("[a-z]{2,3}")
  private val ACTIONS = setOf(
    ExpenseAddActionHandler.ACTION,
    NotesSearchActionHandler.ACTION,
    SummarizeTextActionHandler.ACTION,
    FollowUpListActionHandler.ACTION,
    WikipediaActionHandler.ACTION,
  )
}
