package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.job.AiJobRules

/** One page of the how-to tour. [command] is shown as text only. */
data class TutorialPage(val id: String, val title: String, val body: String, val command: String? = null)

object ChatTutorial {
  val PAGES: List<TutorialPage> = listOf(
    TutorialPage(
      id = "connect",
      title = "เชื่อมคอมครั้งเดียว",
      body = "เปิด Haku Desktop บนคอม แล้วไปที่ ตั้งค่า → เชื่อมคอมและแชท AI ใส่รหัส 8 ตัวจากจอคอม ตรวจว่าเลข 6 หลักตรงกัน แล้วกดยืนยันทั้งสองเครื่อง",
    ),
    TutorialPage(
      id = "pc",
      title = "สั่งคอมจากแชท",
      body = "เลือกส่งถึง “คอมของฉัน” หรือพิมพ์ @pc ตามด้วยงาน Haku ให้ตรวจข้อความก่อนส่ง กดยืนยันแล้ว Claude บนคอมเริ่มทำ ผลกลับมาในแชทเดิม",
      command = "@pc ร่างอีเมลขอเลื่อนประชุมเป็นวันศุกร์",
    ),
    TutorialPage(
      id = "ask",
      title = "คอมถามกลับได้",
      body = "ถ้าข้อมูลไม่พอ Claude จะถามมาที่มือถือ แตะแจ้งเตือนหรือเปิดแชท เลือกหรือพิมพ์คำตอบบนการ์ด แล้วคอมทำต่อ",
    ),
    TutorialPage(
      id = "job",
      title = "จองงานให้ AI",
      body = "พิมพ์ @job ตามด้วยงาน เลือกหมวดความจำที่ให้อ่านได้ และดูชื่อหน้าที่จะแนบก่อนกดจอง จองได้สูงสุด 5 งาน คอมปิดอยู่ก็จองไว้ก่อนได้",
      command = "@job ร่างอีเมลขอใบเสนอราคาจากผู้ขาย 3 ราย",
    ),
    TutorialPage(
      id = "status",
      title = "ดูสถานะในหน้าแผน",
      body = "งานที่จองขึ้นในรายการงานพร้อมป้าย “AI ทำ” จาก รอดำเนินการ เป็น กำลังดำเนินการ แล้วติ๊กเสร็จให้เอง",
    ),
    TutorialPage(
      id = "result",
      title = "รับผลในแชทเดียวกัน",
      body = "งานเสร็จแล้วมีแจ้งเตือน แตะเพื่อเปิดผลในแชทเดียวกัน",
    ),
    TutorialPage(
      id = "aichat",
      title = "ให้แชท AI ทำแทนคอม",
      body = "คอมทำไม่ได้ก็ใช้แชท AI ที่เชื่อมไว้ เปิดแชทนั้นแล้วพิมพ์ประโยคด้านล่าง ผลจะกลับมาที่ Haku",
      command = AiJobRules.RUN_COMMAND,
    ),
  )

  /** 0 when unknown. */
  fun indexOf(id: String): Int = PAGES.indexOfFirst { it.id == id }.coerceAtLeast(0)
}
