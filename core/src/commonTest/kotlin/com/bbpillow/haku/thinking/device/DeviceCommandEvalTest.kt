package com.bbpillow.haku.thinking.device

import kotlin.test.Test
import kotlin.test.assertTrue

/** P4.4 pass line: over 90% of the commands read, under 2% of other sentences taken for one. New sentences, not the ones the parser was fixed on. */
class DeviceCommandEvalTest {
  private val commands = listOf(
    "เปิดไฟฉาย" to DeviceCommand.Torch(true), "ช่วยปิดไฟฉายหน่อยค่ะ" to DeviceCommand.Torch(false), "ฮาคุ เปิดไฟฉายที" to DeviceCommand.Torch(true),
    "ปิดแฟลช" to DeviceCommand.Torch(false), "เพิ่มเสียง" to DeviceCommand.Volume("up"), "ลดเสียงหน่อย" to DeviceCommand.Volume("down"),
    "เร่งเสียงอีก" to DeviceCommand.Volume("up"), "ตั้งเสียงเป็น 40%" to DeviceCommand.Volume("40"), "ปรับเสียงที่ ๕๐" to DeviceCommand.Volume("50"),
    "ปรับเสียงสุด" to DeviceCommand.Volume("max"), "หรี่เสียงลง" to DeviceCommand.Volume("down"),
    "เปิดโหมดเงียบ" to DeviceCommand.Silent(true), "ปิดเสียง" to DeviceCommand.Silent(true), "เปิดโหมดสั่น" to DeviceCommand.Silent(true),
    "ปิดโหมดเงียบครับ" to DeviceCommand.Silent(false), "เปิดเสียง" to DeviceCommand.Silent(false),
    "ตั้งปลุก 5:45" to DeviceCommand.Alarm(5, 45), "ตั้งปลุกตีห้าครึ่ง" to DeviceCommand.Alarm(5, 30), "ปลุก 6 โมงเช้า" to DeviceCommand.Alarm(6, 0),
    "ตั้งนาฬิกาปลุกบ่ายสองโมง" to DeviceCommand.Alarm(14, 0), "ตั้งปลุกเที่ยงคืน" to DeviceCommand.Alarm(0, 0), "ตั้งปลุก 4 โมงเย็น" to DeviceCommand.Alarm(16, 0),
    "ตั้งปลุก 22.15 น." to DeviceCommand.Alarm(22, 15), "ตั้งปลุก ๗ โมงครึ่งให้หน่อย" to DeviceCommand.Alarm(7, 30),
    "จับเวลา 10 นาที" to DeviceCommand.Timer(600), "จับเวลาสามนาทีครึ่ง" to DeviceCommand.Timer(210), "นับถอยหลัง 30 วินาที" to DeviceCommand.Timer(30),
    "ตั้งเวลา 1 ชั่วโมง 20 นาที" to DeviceCommand.Timer(4800), "จับเวลาสิบห้านาทีค่ะ" to DeviceCommand.Timer(900),
    "เปิดแอปไลน์" to DeviceCommand.OpenApp("ไลน์"), "เปิด YouTube" to DeviceCommand.OpenApp("YouTube"), "เปิดแอป เป๋าตัง" to DeviceCommand.OpenApp("เป๋าตัง"),
    "เปิดกล้อง" to DeviceCommand.OpenApp("กล้อง"), "เปิด Google Maps" to DeviceCommand.OpenApp("Google Maps"),
    "โทร 1669" to DeviceCommand.Dial("1669"), "โทรหา 089-111-2222" to DeviceCommand.Dial("0891112222"), "ต่อสาย 02 123 4567" to DeviceCommand.Dial("021234567"),
    "ส่งข้อความหา 0891112222 ว่า ใกล้ถึงแล้ว" to DeviceCommand.Sms("0891112222", "ใกล้ถึงแล้ว"),
    "ส่ง sms ไปที่ 0891112222 ว่าประชุมเลื่อนนะครับ" to DeviceCommand.Sms("0891112222", "ประชุมเลื่อนนะครับ"),
    "เปิดลิงก์ https://example.org/a" to DeviceCommand.OpenLink("https://example.org/a"), "เข้าเว็บ https://example.com" to DeviceCommand.OpenLink("https://example.com"),
    "เปิดตั้งค่าบลูทูธ" to DeviceCommand.OpenSettings("bluetooth"), "เปิดการตั้งค่า" to DeviceCommand.OpenSettings("general"), "ไปที่ตั้งค่าแบตเตอรี่" to DeviceCommand.OpenSettings("battery"),
    "เพิ่มเบอร์ สมชาย 0812345678" to DeviceCommand.AddContact("สมชาย", "0812345678"),
    "เขียนอีเมลถึง a@b.com เรื่อง ประชุม" to DeviceCommand.ComposeEmail("a@b.com", "ประชุม"),
    "เปิดแผนที่ สยามพารากอน" to DeviceCommand.ShowMap("สยามพารากอน"), "เปิดไวไฟ" to DeviceCommand.OpenSettings("wifi"), "ตั้งค่า wifi" to DeviceCommand.OpenSettings("wifi"),
    "เช็คอิน" to DeviceCommand.CheckIn(null), "เช็คอินที่นี่" to DeviceCommand.CheckIn(null), "เช็คอินที่ ตลาดสด" to DeviceCommand.CheckIn("ตลาดสด"),
  )

  private val others = listOf(
    "ไฟฉายหายไปไหน", "เมื่อคืนลืมปิดไฟฉาย", "ซื้อไฟฉายใหม่แล้ว", "ไฟฉายเปิดไม่ติด", "ถ้าไฟดับให้เปิดไฟฉาย", "ทำไมเสียงเบาจัง", "เสียงดังมาก", "เพื่อนบ้านเปิดเสียงดัง",
    "ลดเสียงดนตรีในงานเมื่อวาน", "ประชุมนี้ต้องเงียบ", "วันนี้เงียบดี", "ปลุกระดมคนงาน", "แม่ปลุกตอน 6 โมง", "ตื่น 6 โมงเช้า", "นาฬิกาปลุกพัง", "ปลุกตั้งหลายรอบไม่ตื่น",
    "ตั้งใจทำงาน 5 นาทีก็เสร็จ", "ใช้เวลา 10 นาที", "อีก 5 นาทีจะถึง", "ต้มไข่ 7 นาที", "ตั้งเวลานัดใหม่", "เวลา 3 นาทีต่อคน", "จับเวลาได้ดีมาก", "ประชุม 1 ชั่วโมง",
    "เปิดร้าน 9 โมง", "เปิดใจคุยกัน", "เปิดประตูให้หน่อย", "เปิดแอร์", "เปิดเทอมวันไหน", "เปิดบัญชีธนาคาร", "เปิดตัวสินค้าใหม่", "เปิดโอกาสให้ทีม", "เปิดไพ่", "เปิดศึก",
    "แอปไลน์เด้ง", "ไลน์มีคนทักมา", "ยูทูบช่องนี้ดี", "กล้องถ่ายรูปพัง", "โทรหาแม่แล้ว", "เดี๋ยวโทรหาลูกค้า", "โทรศัพท์แบตหมด", "ลูกค้าโทรมา 3 สาย", "เบอร์ 0891112222 ของใคร",
    "ส่งข้อความไม่ไป", "เขาส่งข้อความมาว่า ไม่ว่าง", "ส่งของ 500 ชิ้น", "ฝากบอกแม่ว่าถึงแล้ว", "ลิงก์ประชุมอยู่ไหน", "เว็บล่ม", "ตั้งค่าใหม่หมดแล้ว", "ค่าตั้งต้นคืออะไร",
    "เช็คเอาท์กี่โมง", "โรงแรมให้เช็คอินบ่ายสอง", "เช็คอินออนไลน์ยังไง", "เช็คอินเข้าโรงแรมแล้ว", "พรุ่งนี้มีนัด 9 โมง", "นัดหมอ 10 โมงเช้า", "ซื้อกาแฟ 50 บาท", "ขอบคุณนะ",
    "วันนี้ทำอะไรบ้าง", "จ่ายค่าไฟ 1200", "เตือนให้ซื้อนมด้วย", "ช่วยคิดเมนูเย็น", "แปลว่าอะไร", "สวัสดีตอนเช้า", "เหนื่อยจัง", "รถติดมาก", "ฝนตกหนัก", "ประชุมเสร็จแล้ว",
    "ปิดงานได้แล้ว", "ปิดร้านเร็ววันนี้", "ปิดดีลลูกค้า", "ปิดเทอมไปเที่ยว", "เปิดหนังสือหน้า 40", "ขึ้นราคาอีก 5 บาท", "ลดราคา 20%", "ตั้งราคา 100", "ปรับเงินเดือน 5%",
    "เพิ่มเพื่อนใหม่", "เพิ่มยอดขาย", "เร่งงานหน่อย", "ตั้งทีมใหม่", "เข้าประชุม", "เข้าบ้าน", "ไปที่ตลาด", "ไปที่ธนาคาร", "กดเงิน 2000", "ต่อประกันรถ", "นับถอยหลังวันปีใหม่",
    "เพิ่มรายชื่อเพื่อนใหม่", "อีเมลนี้ส่งถึงใคร", "ส่งอีเมลไปแล้ว", "แผนที่ค้างบ่อย", "แผนที่ประเทศไทย", "ไวไฟช้ามาก", "รหัส wifi คืออะไร",
    "จับเวลานักวิ่งเมื่อเช้า", "ปลุกพลังทีม", "สั่นกลัว", "เงียบเหงา",
  )

  @Test fun passLine() {
    val missed = commands.filter { (q, want) -> DeviceCommandParser.parse(q) != want }
    val wrong = others.filter { DeviceCommandParser.parse(it) != null }
    val report = "read ${commands.size - missed.size}/${commands.size}, wrong ${wrong.size}/${others.size}\n" +
      missed.joinToString("\n") { "missed ${it.first} -> ${DeviceCommandParser.parse(it.first)}" } + "\n" + wrong.joinToString("\n") { "wrong $it -> ${DeviceCommandParser.parse(it)}" }
    println(report)
    assertTrue(missed.size * 10 < commands.size, report)
    assertTrue(wrong.size * 50 < others.size, report)
  }
}
