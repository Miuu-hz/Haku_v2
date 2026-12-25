package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.job.AiJobRules
import com.bbpillow.haku.skill.SkillRecord

/** [text] is put in the input as it is, never sent by itself. */
data class HelpExample(val text: String, val note: String)

data class HelpTopic(
  val id: String,
  val title: String,
  val summary: String,
  val examples: List<HelpExample>,
  val keywords: List<String> = emptyList(),
  val needs: String? = null,
)

object ChatHelp {
  private val COMMAND = Regex("""[/@](?:help|ช่วย|วิธีใช้)(?:\s+(.*))?""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

  /** The popup row only: [query] answers it before any skill is looked up, so it works in every folder. */
  val MENTION = SkillRecord(name = "help", title = "วิธีใช้และตัวอย่างคำสั่ง", description = "", instructions = "", slots = emptyList(), action = "chat.help")

  val TOPICS: List<HelpTopic> = listOf(
    HelpTopic(
      id = "pc",
      title = "สั่งงานคอม",
      summary = "Claude บนคอมของคุณทำงานให้ Haku จะให้ดูข้อความก่อนส่ง แล้วนำผลกลับมาในแชทนี้ งานที่ต้องใช้ไฟล์สั่งได้ที่หน้างานบนคอม",
      examples = listOf(
        HelpExample(
          text = "@pc ร่างอีเมลขอเลื่อนประชุมเป็นวันศุกร์",
          note = "ส่งงานให้ Claude บนคอมทำ แล้วรอผลกลับมาในแชท",
        ),
      ),
      keywords = listOf("pc", "คอม", "claude", "a2a"),
      needs = "ต้องเชื่อม Haku Desktop ก่อน (ตั้งค่า → เชื่อมคอม)",
    ),
    HelpTopic(
      id = "job",
      title = "จองงานให้ AI",
      summary = "จองได้ 5 งาน งานขึ้นในรายการงานเป็น “AI ทำ” พร้อมสถานะ คอมทำให้เมื่อเชื่อมต่ออยู่ ถ้าคอมทำไม่ได้ แชท AI ที่เชื่อมไว้ทำแทน ผลกลับมาในแชทนี้",
      examples = listOf(
        HelpExample(
          text = "@job ร่างอีเมลขอใบเสนอราคาจากผู้ขาย 3 ราย",
          note = "เปิดกล่องให้ตรวจข้อความ และเลือกหมวดความจำที่ให้อ่านได้",
        ),
        HelpExample(
          text = "@job ${AiJobRules.RUN_COMMAND}",
          note = "สั่งเริ่มคิวและดูสถานะ พิมพ์ประโยคหลัง @job ในแชท AI ที่เชื่อมไว้ก็ได้",
        ),
      ),
      keywords = listOf("จอง", "จองงาน", "job", "คิวงาน"),
      needs = "ต้องเชื่อม Haku Desktop หรือแชท AI อย่างน้อยหนึ่งอย่าง (ตั้งค่า → เชื่อมคอม)",
    ),
    HelpTopic(
      id = "diary",
      title = "ถามจากไดอารีและโน้ต",
      summary = "ถามเรื่องที่เคยเกิดขึ้นหรือจดไว้ Haku ค้นจากบันทึกในเครื่องพร้อมแนบที่มา หรือใช้คำสั่งเจาะจง",
      examples = listOf(
        HelpExample(
          text = "เมื่อวานไปไหนมา",
          note = "ถามตรงๆ Haku ค้นจากไดอารีและหน้าโน้ตให้",
        ),
        HelpExample(
          text = "@ค้นหา รายงานประจำเดือน สัปดาห์นี้",
          note = "ค้นหาบันทึกเก่าด้วยคำค้นและช่วงเวลา",
        ),
        HelpExample(
          text = "/สรุป ข้อความที่วางไว้ตรงนี้",
          note = "ย่อข้อความยาวให้เป็นข้อสั้นๆ",
        ),
      ),
      keywords = listOf("ไดอารี", "โน้ต", "บันทึก", "ค้นหา", "ค้นบันทึก", "สรุป", "diary", "notes"),
    ),
    HelpTopic(
      id = "reminders",
      title = "นัดหมายและเตือนความจำ",
      summary = "พิมพ์บอกนัดเพื่อสร้างการ์ดลงปฏิทิน ตั้งเตือนแบบมีเงื่อนไข หรือดูงานค้างที่ต้องติดตาม",
      examples = listOf(
        HelpExample(
          text = "มีนัดขูดหินปูน 10.00น. พรุ่งนี้",
          note = "สร้างการ์ดเสนอนัด กดยืนยันเพื่อเพิ่มลงปฏิทิน",
        ),
        HelpExample(
          text = "ถ้าไปถึงที่ทำงานให้เตือนส่งรายงาน",
          note = "ตั้งเตือนเมื่อถึงสถานที่ เจอนัด หรือเจอคำในบันทึก",
        ),
        HelpExample(
          text = "@ติดตาม",
          note = "รวมงานค้าง นัดรอยืนยัน และความตั้งใจที่ตั้งไว้",
        ),
      ),
      keywords = listOf("นัด", "นัดหมาย", "ปฏิทิน", "เตือน", "เตือนความจำ", "ติดตาม", "งานค้าง", "calendar", "reminder"),
    ),
    HelpTopic(
      id = "expense",
      title = "บันทึกรายรับรายจ่าย",
      summary = "จดรายรับหรือรายจ่ายผ่านการ์ดยืนยัน รวมถึงช่วยคำนวณหารบิลในเครื่อง",
      examples = listOf(
        HelpExample(
          text = "@รายจ่าย ค่ากาแฟ 85 บาท",
          note = "บันทึกรายจ่ายพร้อมแสดงการ์ดให้ตรวจยอดก่อน",
        ),
        HelpExample(
          text = "@รายรับ เงินเดือน 35,000 บาท",
          note = "บันทึกรายรับลงสมุดบัญชีในเครื่อง",
        ),
        HelpExample(
          text = "@หาร ยอด 1,200 บาท 4 คน",
          note = "คำนวณยอดหารต่อคนในเครื่อง",
        ),
      ),
      keywords = listOf("รายจ่าย", "รายรับ", "เงิน", "จ่ายเงิน", "หาร", "หารบิล", "expense"),
    ),
    HelpTopic(
      id = "device",
      title = "สั่งงานมือถือ",
      summary = "สั่งงานพื้นฐานในเครื่องได้ทันที งานที่ติดต่อภายนอกจะมีการ์ดให้ยืนยันก่อน",
      examples = listOf(
        HelpExample(
          text = "เปิดไฟฉาย",
          note = "สั่งเปิดหรือปิดไฟฉาย ปรับเสียง หรือจับเวลา 5 นาที",
        ),
        HelpExample(
          text = "ตั้งปลุก 07:30 ไปทำงาน",
          note = "ตั้งนาฬิกาปลุกหรือเปิดแอปบนเครื่อง",
        ),
        HelpExample(
          text = "เปิดแผนที่ สยามพารากอน",
          note = "เปิดดูแผนที่ โทร ส่งข้อความ หรือเช็คอินสถานที่",
        ),
      ),
      keywords = listOf("มือถือ", "เครื่อง", "ไฟฉาย", "ปลุก", "จับเวลา", "เสียง", "เปิดแอป", "โทร", "แผนที่", "เช็คอิน", "device"),
    ),
    HelpTopic(
      id = "external",
      title = "เว็บและเครื่องมือภายนอกด้วย @",
      summary = "เรียกข้อมูลจากภายนอกอย่าง Wikipedia บริการ MCP หรือ AI ภายนอก ข้อมูลออกนอกเครื่องเมื่อกดยืนยันเท่านั้น",
      examples = listOf(
        HelpExample(
          text = "@วิกิ ประวัติศาสตร์ไทย",
          note = "ค้นหาสรุปสั้นจาก Wikipedia และแสดงการ์ดยืนยันก่อนส่ง",
        ),
        HelpExample(
          text = "@ai ช่วยตรวจแก้ไวยากรณ์ย่อหน้านี้",
          note = "ส่งข้อความให้ AI ภายนอกด้วยคีย์ของคุณ ต้องยืนยันทุกครั้ง",
        ),
      ),
      keywords = listOf("เว็บ", "วิกิ", "wikipedia", "wiki", "ai", "mcp", "ภายนอก", "external"),
      needs = "บางบริการต้องตั้งค่าก่อน: AI ภายนอก (ตั้งค่า → AI ภายนอก) หรือ MCP (ตั้งค่า → ความสามารถเสริม)",
    ),
    HelpTopic(
      id = "prep",
      title = "เตรียมงานกับ Haku",
      summary = "เวลา 14:00 Haku จะทักมาในแชทเพื่อสรุปนัด งาน และเรื่องที่ต้องเตรียมสำหรับวันพรุ่งนี้ แตะตอบกลับเพื่อคุยต่อได้ทันที",
      examples = listOf(
        HelpExample(
          text = "พรุ่งนี้มีอะไรต้องเตรียมบ้าง",
          note = "ถามเองได้ตลอดเวลาโดยไม่ต้องรอ 14:00",
        ),
        HelpExample(
          text = "พรุ่งนี้มีนัดอะไรบ้าง",
          note = "ขอดูตารางนัดและงานค้างของวันพรุ่งนี้",
        ),
      ),
      keywords = listOf("เตรียมงาน", "เตรียมพรุ่งนี้", "บ่าย", "14:00", "ทัก", "สรุป", "prep"),
      needs = "ปิดอยู่เป็นค่าเริ่มต้น เปิดได้ที่ ตั้งค่า → การทักและสรุป → เตรียมงานพรุ่งนี้",
    ),
  )

  /** null = not a help command. "" = plain /help. "/help pc" gives "pc". Also /ช่วย and /วิธีใช้, and `@` for `/`. Case-insensitive, trims. "/helpme" is NOT help. */
  fun query(message: String): String? = COMMAND.matchEntire(message.trim())?.let { it.groupValues[1].trim() }

  /** Blank query = all topics. Else topics whose id/title/keywords start with or contain the query, ignore case. Unknown = all topics. A leading @ or / in the query is dropped. */
  fun find(query: String): List<HelpTopic> {
    val q = query.trim().trimStart('@', '/').trim()
    if (q.isEmpty()) return TOPICS
    val matches = TOPICS.filter { topic ->
      topic.id.contains(q, ignoreCase = true) ||
        topic.title.contains(q, ignoreCase = true) ||
        topic.keywords.any { it.contains(q, ignoreCase = true) }
    }
    return matches.ifEmpty { TOPICS }
  }

  /** Plain text for the saved chat history: title, summary, needs, examples. */
  fun asText(topics: List<HelpTopic>): String = topics.joinToString("\n\n") { topic ->
    buildList {
      add(topic.title)
      add(topic.summary)
      topic.needs?.let { add(it) }
      topic.examples.forEach { example ->
        add("- ${example.text}")
        if (example.note.isNotBlank()) add("  ${example.note}")
      }
    }.joinToString("\n")
  }
}
