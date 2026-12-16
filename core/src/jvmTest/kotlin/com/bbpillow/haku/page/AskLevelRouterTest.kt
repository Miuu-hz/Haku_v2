package com.bbpillow.haku.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AskLevelRouterTest {
  private val overview = listOf(
    "ขอภาพรวมโปรเจกต์นี้หน่อย", "สรุปทั้งหมดของหมวดการตลาด", "สรุปหมวดนี้ให้หน่อย", "สรุปโปรเจกต์ให้ที", "วิเคราะห์ธุรกิจร้านกาแฟ",
    "จุดแข็งจุดอ่อนของร้านเราคืออะไร", "ทำ SWOT ให้หน่อย", "ช่วยทำ canvas ของธุรกิจ", "แผนการตลาดเดือนหน้า", "ร่างแผนธุรกิจปีหน้า",
    "ทำ 4P ของสินค้าตัวนี้", "กลยุทธ์ของเราเป็นยังไง", "เทียบคู่แข่งทั้งหมดให้หน่อย", "โปรเจกต์นี้เป็นยังไงบ้าง", "ธุรกิจโดยรวมเป็นยังไง",
    "สรุปให้หน่อย", "เปรียบเทียบทุกหน้าแล้วบอกความต่าง", "give me an overview", "summarize the project", "SWOT analysis please",
    "วิเคราะห์ต้นทุนทั้งหมวด",
  )
  private val specific = listOf(
    "ราคาทุนสินค้า A เท่าไร", "งบโฆษณาเดือนนี้เท่าไหร่", "ประชุมวันไหน", "ใครเป็นคนดูแลบัญชี", "ร้านซัพพลายเออร์อยู่ที่ไหน",
    "ต้นทุนกาแฟต่อแก้วกี่บาท", "เบอร์โทรร้านวัสดุคือเบอร์อะไร", "นัดลูกค้าเมื่อไหร่", "สินค้า B ราคาเท่าไร", "สรุปราคาสินค้า A",
    "เลขที่ใบเสนอราคาคืออะไร", "ชื่อลูกค้ารายใหญ่", "รหัสผ่านไวไฟร้าน", "ส่งของไปที่ไหน", "ใครเซ็นสัญญา",
    "when is the meeting", "how much is product A", "where is the supplier", "ค่าส่งกี่บาท", "โฆษณาเริ่มวันไหน",
  )

  // round 2: written before the rules were generalised, one intent family per group
  private val overview2 = listOf(
    "ภาพใหญ่ของธุรกิจตอนนี้เป็นไง", "มองในมุมกว้างแล้วเราอยู่จุดไหน", "ถ้ามองทั้งระบบ มีอะไรน่าห่วง", "เล่าเรื่องทั้งหมดให้ฟังหน่อย",
    "ควรปรับตัวยังไงกับตลาดนี้", "ต่อไปควรทำอะไร", "ควรโฟกัสอะไรก่อนดี", "แนะนำทิศทางธุรกิจหน่อย",
    "เราได้เปรียบคู่แข่งตรงไหน", "เสียเปรียบอะไรบ้าง", "จุดเด่นของร้านคืออะไร", "โอกาสของเรามีอะไรบ้าง", "ความเสี่ยงมีอะไรบ้าง", "อุปสรรคอะไรบ้าง",
    "โปรเจกต์ไปถึงไหนแล้ว", "งานคืบหน้าแค่ไหน", "สถานะโปรเจกต์ตอนนี้",
    "กลุ่มลูกค้าหลักคือใคร", "พฤติกรรมลูกค้าเป็นยังไง", "ลูกค้าของเราเป็นใคร", "กลุ่มเป้าหมายเป็นใครบ้าง", "what should we do next",
  )
  private val specific2 = listOf(
    "ลูกค้าชื่อสมชายโทรมาเมื่อไหร่", "ควรจ่ายซัพพลายเออร์วันไหน", "ความคืบหน้าใบสั่งซื้อ 123 ราคาเท่าไร", "ใครดูแลบัญชี", "เบอร์ร้านวัสดุคืออะไร",
  )

  // round 3: open-ended whole-scope questions with no strong cue and no one-fact cue = MIXED
  private val mixed3 = listOf(
    "ปัญหาหลักของร้านคืออะไร", "ช่วยประเมินธุรกิจจากโน้ตทั้งหมด", "ทีมทำอะไรไปแล้วบ้าง", "ลูกค้าส่วนใหญ่มาจากไหน", "how is the project going overall",
    "ตอนนี้เป็นไงบ้าง", "มีปัญหาอะไรค้างอยู่บ้าง", "in general what do we sell", "จุดที่ต้องแก้มีอะไร", "evaluate our supplier setup",
  )
  private val specific3 = listOf("ปัญหาเครื่องพิมพ์รหัส E12 คืออะไร", "ลูกค้าบ้านไหนสั่งเท่าไร", "ทั้งหมดกี่ชิ้น", "ซัพพลายเออร์ชื่ออะไรบ้าง", "ปัญหานี้แก้เมื่อไหร่")

  @Test fun `a specific question is never routed to overview and MIXED rows are found`() {
    val allSpecific = specific + specific2 + specific3
    val specToOverview = allSpecific.filter { AskLevelRouter.route(it).level == AskLevel.OVERVIEW }
    val specToMixed = allSpecific.filter { AskLevelRouter.route(it).level == AskLevel.MIXED }
    val allOverview = overview + overview2
    val overviewToSpecific = allOverview.filter { AskLevelRouter.route(it).level == AskLevel.SPECIFIC }
    val overviewToMixed = allOverview.filter { AskLevelRouter.route(it).level == AskLevel.MIXED }
    val mixedWrong = mixed3.filter { AskLevelRouter.route(it).level != AskLevel.MIXED }
    println("ROUTER classes: specific=${allSpecific.size} overview=${allOverview.size} mixed=${mixed3.size}; specific->overview=${specToOverview.size} $specToOverview; specific->mixed=${specToMixed.size} $specToMixed; overview->specific=${overviewToSpecific.size} $overviewToSpecific; overview->mixed=${overviewToMixed.size} $overviewToMixed; mixed wrong=$mixedWrong")
    assertTrue(specToOverview.isEmpty(), "$specToOverview")
    assertTrue(specToMixed.isEmpty(), "$specToMixed")
    assertTrue(mixedWrong.isEmpty(), "$mixedWrong")
  }

  private fun accuracy(name: String, over: List<String>, spec: List<String>): Double {
    val wrong = over.filter { AskLevelRouter.route(it).level != AskLevel.OVERVIEW } + spec.filter { AskLevelRouter.route(it).level != AskLevel.SPECIFIC }
    val total = over.size + spec.size
    val acc = (total - wrong.size) * 100.0 / total
    println("ROUTER $name accuracy=${"%.1f".format(acc)}% (${total - wrong.size}/$total) wrong=$wrong")
    return acc
  }

  @Test fun `router classifies the old table at 90 percent or better`() {
    assertTrue(overview.size + specific.size >= 40)
    assertTrue(accuracy("old", overview, specific) >= 90.0)
  }

  @Test fun `router classifies the intent-family table at 90 percent or better`() {
    assertTrue(accuracy("new", overview2, specific2) >= 90.0)
  }

  @Test fun `task hints follow the cue`() {
    assertEquals(AskTask.TEMPLATE, AskLevelRouter.route("ทำ SWOT ให้หน่อย").task)
    assertEquals(AskTask.ANALYSIS, AskLevelRouter.route("วิเคราะห์จุดอ่อน").task)
    assertEquals(AskTask.SUMMARY, AskLevelRouter.route("ขอภาพรวม").task)
    assertEquals(AskTask.SEARCH, AskLevelRouter.route("ราคาเท่าไร").task)
  }

  @Test fun `unsure defaults to specific`() {
    assertEquals(AskLevel.SPECIFIC, AskLevelRouter.route("เอ่อ ไม่รู้").level)
  }

  @Test fun `a document name or a tool function question is one fact not an overview`() {
    assertEquals(AskLevel.SPECIFIC, AskLevelRouter.route("ในแผนกลยุทธ์ภาษาไทย Unsloth มีไว้ทำอะไร").level)
    assertEquals(AskLevel.SPECIFIC, AskLevelRouter.route("เครื่องมือนี้ใช้ทำอะไร").level)
    assertEquals(AskLevel.SPECIFIC, AskLevelRouter.route("กลุ่มลูกค้าแพ็กเกจนี้ราคาเท่าไร").level)
  }

  @Test fun `a version or date in a document name does not hide a summary ask`() {
    assertEquals(AskLevel.OVERVIEW, AskLevelRouter.route("สรุปภาพรวมเอกสาร 01-แนวทางและหลักคิด v1 v2 หน่อย").level)
    assertEquals(AskLevel.OVERVIEW, AskLevelRouter.route("สรุปไฟล์ 2026-05-01-notes ให้หน่อย").level)
    assertEquals(AskLevel.OVERVIEW, AskLevelRouter.route("สรุปเอกสาร v2 ให้ทีหน่อย").level)
  }

  @Test fun `existing one-fact and overview behaviour does not change`() {
    assertEquals(AskLevel.SPECIFIC, AskLevelRouter.route("ความคืบหน้าใบสั่งซื้อ 123 ราคาเท่าไร").level)
    assertEquals(AskLevel.SPECIFIC, AskLevelRouter.route("ประชุมวันที่ 5 สรุปว่าอะไร").level)
    assertEquals(AskLevel.SPECIFIC, AskLevelRouter.route("ปัญหาเครื่องพิมพ์รหัส E12 คืออะไร").level)
    assertEquals(AskLevel.OVERVIEW, AskLevelRouter.route("กลยุทธ์ของเราเป็นยังไง").level)
    assertEquals(AskLevel.OVERVIEW, AskLevelRouter.route("กลุ่มลูกค้าหลักคือใคร").level)
    assertEquals(AskLevel.OVERVIEW, AskLevelRouter.route("ขอภาพรวมโปรเจกต์นี้หน่อย").level)
  }
}
