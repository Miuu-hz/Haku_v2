package com.bbpillow.haku.thinking.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceCommandParserTest {
  @Test
  fun parsesAllElevenDeviceCommandsInThai() {
    assertEquals(DeviceCommand.Torch(true), DeviceCommandParser.parse("เปิดไฟฉาย"))
    assertEquals(DeviceCommand.Torch(false), DeviceCommandParser.parse("ปิดไฟฉายหน่อย"))

    assertEquals(DeviceCommand.Alarm(7, 30, "ไปทำงาน"), DeviceCommandParser.parse("ตั้งปลุก 07:30 ไปทำงาน"))
    assertEquals(DeviceCommand.Timer(300, "ต้มมาม่า"), DeviceCommandParser.parse("จับเวลา 5 นาที ต้มมาม่า"))

    assertEquals(DeviceCommand.Volume("up"), DeviceCommandParser.parse("เพิ่มเสียงหน่อย"))
    assertEquals(DeviceCommand.Volume("down"), DeviceCommandParser.parse("ลดเสียงลง"))
    assertEquals(DeviceCommand.Volume("60"), DeviceCommandParser.parse("ปรับเสียง 60%"))

    assertEquals(DeviceCommand.Silent(true), DeviceCommandParser.parse("เปิดโหมดเงียบ"))
    assertEquals(DeviceCommand.Silent(false), DeviceCommandParser.parse("ปิดโหมดเงียบ"))

    assertEquals(DeviceCommand.OpenApp("YouTube"), DeviceCommandParser.parse("เปิดแอป YouTube"))
    assertEquals(DeviceCommand.Dial("0812345678"), DeviceCommandParser.parse("โทรหา 081-234-5678"))
    assertEquals(DeviceCommand.Sms("0812345678", "ถึงบ้านแล้ว"), DeviceCommandParser.parse("ส่งข้อความหา 081-234-5678 ว่า ถึงบ้านแล้ว"))
    assertEquals(DeviceCommand.OpenLink("https://example.com/news"), DeviceCommandParser.parse("เปิดลิงก์ https://example.com/news"))
    assertEquals(DeviceCommand.OpenSettings("wifi"), DeviceCommandParser.parse("เปิดการตั้งค่า wifi"))
    assertEquals(DeviceCommand.CheckIn("สยามพารากอน"), DeviceCommandParser.parse("เช็คอินที่ สยามพารากอน"))
  }

  @Test
  fun commandsWrittenWithoutSpacesAreRead() {
    assertEquals(DeviceCommand.Alarm(6, 0), DeviceCommandParser.parse("ตั้งปลุก6โมงเช้า"))
    assertEquals(DeviceCommand.Timer(300), DeviceCommandParser.parse("จับเวลา5นาที"))
    assertEquals(DeviceCommand.Timer(300), DeviceCommandParser.parse("จับเวลา 5 นาทีหน่อยครับ"))
    assertEquals(DeviceCommand.Dial("0812345678"), DeviceCommandParser.parse("โทรหา0812345678"))
    assertEquals(DeviceCommand.OpenApp("ไลน์"), DeviceCommandParser.parse("เปิดแอป ไลน์"))
    assertEquals(DeviceCommand.OpenApp("ไลน์"), DeviceCommandParser.parse("เปิดแอปไลน์"))
    assertEquals(DeviceCommand.Alarm(6, 0), DeviceCommandParser.parse("ตั้งปลุก 6 โมงแล้วกัน"))
    assertEquals(null, DeviceCommandParser.parse("โทรหาแม่เมื่อวาน"))
    assertEquals(null, DeviceCommandParser.parse("ปลุกใจทีมงาน"))
  }

  @Test
  fun thaiDigitsAndSpokenTimesForAlarmAndTimer() {
    val dtee = assertIs<DeviceCommand.Alarm>(DeviceCommandParser.parse("ตั้งปลุก ตี ๕"))
    assertEquals(5, dtee.hour)
    assertEquals(0, dtee.minute)

    val mong = assertIs<DeviceCommand.Alarm>(DeviceCommandParser.parse("ปลุก ๖ โมงเช้า"))
    assertEquals(6, mong.hour)
    assertEquals(0, mong.minute)

    val thum = assertIs<DeviceCommand.Alarm>(DeviceCommandParser.parse("ตั้งปลุก ๒ ทุ่มครึ่ง"))
    assertEquals(20, thum.hour)
    assertEquals(30, thum.minute)

    val timer = assertIs<DeviceCommand.Timer>(DeviceCommandParser.parse("จับเวลา ๑๕ นาที ๓๐ วินาที"))
    assertEquals(15 * 60 + 30, timer.seconds)
  }

  @Test
  fun dialAndSmsSanitizeNumbersAndNeverCallDirectly() {
    val dial = assertIs<DeviceCommand.Dial>(DeviceCommandParser.parse("โทรออก +66 (81) 234-5678"))
    assertEquals("+66812345678", dial.number)

    val dialThai = assertIs<DeviceCommand.Dial>(DeviceCommandParser.parse("โทรหา ๐๘๑-๒๓๔-๕๖๗๘"))
    assertEquals("0812345678", dialThai.number)

    val sms = assertIs<DeviceCommand.Sms>(DeviceCommandParser.parse("ส่งข้อความไปที่ 089 111 2222 ว่า \"เจอกัน 10 โมง\""))
    assertEquals("0891112222", sms.number)
    assertEquals("เจอกัน 10 โมง", sms.body)

    assertNull(DeviceCommandParser.parse("โทรหาแม่"))
    assertNull(DeviceCommandParser.parse("โทรหา 12"))
  }

  @Test
  fun openLinkRejectsJavascriptAndFileSchemes() {
    assertNull(DeviceCommandParser.parse("เปิดลิงก์ javascript:alert(1)"))
    assertNull(DeviceCommandParser.parse("เปิดลิงก์ file:///etc/passwd"))
    assertNull(DeviceCommandParser.parse("เปิดเว็บ data:text/html,<script>alert(1)</script>"))
    assertNull(DeviceCommandParser.parse("เปิดลิงก์ tel:0812345678"))

    val ok = assertIs<DeviceCommand.OpenLink>(DeviceCommandParser.parse("เปิดเว็บ http://haku.app/docs"))
    assertEquals("http://haku.app/docs", ok.url)
  }

  @Test
  fun negativeThaiCorpus100SentencesFalsePositiveUnder2Percent() {
    val negativeCorpus = listOf(
      "เมื่อวานโทรหาแม่",
      "ลืมปิดไฟฉายไหม",
      "ตั้งปลุกไว้กี่โมง",
      "ส่งข้อความไปหรือยัง",
      "วันนี้ฝนตกหนักมาก",
      "พรุ่งนี้มีประชุมตอนสิบโมง",
      "ฉันเปิดประตูให้แล้วนะ",
      "ผมเปิดแอร์ทิ้งไว้หรือเปล่า",
      "เมื่อเช้าลืมตั้งปลุกเลยมาสาย",
      "เมื่อคืนไฟดับต้องใช้ไฟฉาย",
      "เขาโทรมาบอกว่าจะมาถึงช้า",
      "เธอส่งข้อความมาตอนเที่ยง",
      "เราเปิดเพลงฟังระหว่างทำงาน",
      "แม่บอกว่าให้รีบกลับบ้าน",
      "พ่อกำลังซ่อมรถอยู่หน้าบ้าน",
      "เพื่อนชวนไปกินข้าวเย็นที่สยาม",
      "วันนี้เหนื่อยมากอยากนอนพัก",
      "กาแฟร้านนี้อร่อยดีนะ",
      "ช่วยอธิบายเรื่องนี้ให้ฟังหน่อย",
      "เปิดไฟในห้องนอนสว่างมาก",
      "เปิดหน้าต่างรับลมหน่อยสิ",
      "เปิดหนังสือหน้ายี่สิบดูสิ",
      "เปิดใจคุยกันดีกว่าไหม",
      "เมื่อกี้เห็นลิงก์ข่าวแปลกๆ",
      "ลิงก์นี้เปิดไม่ได้เลย",
      "แอปนี้ใช้งานยากจัง",
      "เสียงเพลงดังเกินไปไหม",
      "ทำไมวันนี้เครื่องเงียบจัง",
      "เมื่อวานเช็คอินที่ร้านกาแฟแล้ว",
      "เคยเช็คอินที่นี่มาก่อนไหม",
      "ถ้าถึงบ้านแล้วทักมาบอกด้วย",
      "หากฝนตกก็ไม่ต้องออกมานะ",
      "ตอนที่โทรไปเขาไม่รับสาย",
      "ไม่ได้เปิดเสียงโทรศัพท์ไว้เลย",
      "ไม่ได้ตั้งปลุกพรุ่งนี้วันหยุด",
      "ไม่ได้ส่งข้อความหาใครเลย",
      "ลืมเปิดโหมดเงียบตอนเข้าประชุม",
      "ลืมตั้งเวลาต้มไข่เลยสุกเกิน",
      "อยากรู้ว่าตั้งปลุกยังไง",
      "ตั้งปลุกตอนเช้าดีไหม",
      "เปิดไฟฉายทำไมตอนกลางวัน",
      "ปิดเสียงทีวีหน่อยได้ไหม",
      "เพิ่มเสียงแอร์ให้เย็นขึ้นอีกนิด",
      "ลดเสียงหัวเราะลงหน่อยนะ",
      "จับเวลาวิ่งเมื่อวานได้กี่นาที",
      "นับถอยหลังวันปีใหม่กันเถอะ",
      "โทรหาหมอฟันเมื่ออาทิตย์ที่แล้ว",
      "ส่งข้อความอวยพรวันเกิดไปแล้ว",
      "เปิดเว็บข่าวอ่านทุกเช้าเลย",
      "เข้าไปตั้งค่าอะไรในบัญชีหรือเปล่า",
      "สวัสดีตอนเช้าครับ",
      "กินข้าวหรือยัง",
      "วันนี้อากาศดีจัง",
      "พรุ่งนี้ต้องตื่นเช้าไปส่งของ",
      "รถติดมากบนถนนสุขุมวิท",
      "งานเยอะจนทำไม่ทันแล้ว",
      "ขอตัวไปอาบน้ำก่อนนะ",
      "เดี๋ยวตอนบ่ายมีนัดกับลูกค้า",
      "ช่วยจำหน่อยว่าจอดรถไว้ชั้นไหน",
      "เมื่อวานไปเดินห้างกับครอบครัว",
      "ซื้อของเข้าบ้านเรียบร้อยแล้ว",
      "ค่าไฟเดือนนี้แพงขึ้นมาก",
      "แมวที่บ้านนอนหลับปุ๋ยเลย",
      "ดูหนังเรื่องนี้สนุกมาก",
      "เพลงนี้เพราะดีชอบมาก",
      "ฝนจะตกไหมเย็นนี้",
      "กี่โมงแล้วตอนนี้",
      "อยู่ไหนแล้วกำลังจะถึงหรือยัง",
      "ทำไมเน็ตช้าจังวันนี้",
      "แบตใกล้หมดแล้วต้องรีบชาร์จ",
      "หน้าจอมือถือสว่างเกินไปหรือเปล่า",
      "บลูทูธต่อกับหูฟังไม่ติดเลย",
      "ไวไฟที่ร้านนี้แรงดี",
      "การแจ้งเตือนเด้งทั้งวันเลย",
      "สถานที่นี้อยู่ตรงไหนของกรุงเทพ",
      "ปักหมุดร้านอาหารไว้หรือยัง",
      "ฉันชอบทำงานตอนกลางคืน",
      "ผมกำลังเดินทางกลับบ้าน",
      "หนูทำการบ้านเสร็จหมดแล้ว",
      "เราไปเที่ยวทะเลกันเดือนหน้าไหม",
      "คุณลืมกระเป๋าไว้ที่โต๊ะทำงาน",
      "พี่เขาลาพักร้อนสัปดาห์นี้",
      "น้องกำลังอ่านหนังสือสอบ",
      "แฟนส่งรูปอาหารมาให้ดู",
      "หมอนัดตรวจสุขภาพเดือนหน้า",
      "ครูสั่งการบ้านเยอะมาก",
      "คนอื่นเขาทำกันเสร็จหมดแล้ว",
      "เปิดร้านกาแฟเล็กๆ เป็นความฝัน",
      "เปิดบริษัทใหม่ต้องเตรียมอะไรบ้าง",
      "เปิดบัญชีธนาคารต้องใช้เอกสารอะไร",
      "เปิดพัดลมเบอร์สามเลยร้อนมาก",
      "เปิดทีวีดูข่าวตอนค่ำ",
      "เปิดตู้เย็นแล้วไม่มีอะไรกินเลย",
      "เปิดกล่องพัสดุที่เพิ่งมาส่ง",
      "เปิดสมุดบันทึกดูตารางงาน",
      "โทรไปถามร้านแล้วว่าเปิดกี่โมง",
      "ส่งงานให้อาจารย์ทางอีเมลแล้ว",
      "ตั้งใจจะออกกำลังกายทุกวัน",
      "ตั้งเป้าหมายปีนี้ไว้ว่าอย่างไร",
      "จับมือเดินไปด้วยกันนะ",
      "เวลาผ่านไปเร็วจังเลย",
      "ช่วงนี้ยุ่งมากไม่ค่อยมีเวลาพัก",
      "ขอบคุณที่ช่วยดูแลนะครับ",
      "ไว้เจอกันใหม่โอกาสหน้านะ",
      "ฝันดีราตรีสวัสดิ์ครับ",
    )
    assertTrue(negativeCorpus.size >= 100)

    val falsePositives = negativeCorpus.filter { DeviceCommandParser.parse(it) != null }
    val rate = falsePositives.size * 100.0 / negativeCorpus.size
    assertTrue(
      rate < 2.0,
      "Expected < 2% false positives, got ${falsePositives.size}/${negativeCorpus.size} ($rate%): $falsePositives",
    )
  }

  @Test
  fun ordinaryThaiSentencesAndRejectedVariantsReturnNull() {
    val ordinarySentences = listOf(
      "ส่งข้อความ 0812345678 ได้ไหม",
      "ส่งข้อความ 0812345678 ไปแล้วเมื่อวาน",
      "ส่งข้อความหา 0812345678 ทำไมไม่ตอบ",
      "เปิด 10 โมง",
      "เปิด ประชุมบ่ายสอง",
      "เปิด จองบัตรพรุ่งนี้",
      "เปิดแอปไม่ได้",
      "เข้าแอปแล้วเด้งออก",
      "เช็คอินโรงแรมบ่ายสอง",
      "เช็คอินเสร็จแล้ว",
      "จับเวลาวิ่งได้ 25 นาที",
      "ตั้งปลุก 7 โมงแล้วยังตื่นสาย",
      "ปลุกลูก 7 โมงทุกเช้า",
      "เสียงดังขึ้น",
      "ระดับเสียง 80",
      "เปิดตั้งค่า ไม่ได้",
      "เปิดเว็บ google.com",
      "เปิด google.com",
      "ปิดโหมดปิดเสียง",
      "เปิดไลน์แล้ว",
      "เปิดไลน์ไม่ได้",
      "เปิดแอป ไม่ได้",
      "ตั้งปลุก 7 โมง 75",
      "จับเวลา 10 วิ่ง",
      "ส่งข้อความ 0812345678 ไปแล้วเมื่อวาน ว่า ถึงแล้ว",
    )
    ordinarySentences.forEach { sentence ->
      assertNull(DeviceCommandParser.parse(sentence), "Expected null for: $sentence")
    }
  }

  @Test
  fun commonThaiCommandsWithoutSpacesPoliteParticlesAndSpokenTimes() {
    assertEquals(DeviceCommand.OpenApp("ไลน์"), DeviceCommandParser.parse("เปิดไลน์"))
    assertEquals(DeviceCommand.OpenApp("ยูทูบ"), DeviceCommandParser.parse("เปิดยูทูบ"))
    assertEquals(DeviceCommand.OpenApp("กล้อง"), DeviceCommandParser.parse("เปิดกล้อง"))
    assertEquals(DeviceCommand.OpenApp("แผนที่"), DeviceCommandParser.parse("เปิดแผนที่"))
    assertEquals(DeviceCommand.OpenApp("YouTube"), DeviceCommandParser.parse("เปิด YouTube"))

    assertEquals(DeviceCommand.Torch(true), DeviceCommandParser.parse("ฮาคุ เปิดไฟฉาย"))
    assertEquals(DeviceCommand.Alarm(6, 0), DeviceCommandParser.parse("ฮาคุ ตั้งปลุก 6 โมง"))
    assertEquals(DeviceCommand.Torch(true), DeviceCommandParser.parse("เปิดไฟฉายนะคะ"))
    assertEquals(DeviceCommand.Silent(true), DeviceCommandParser.parse("ปิดเสียงนะคะ"))
    assertEquals(DeviceCommand.Volume("down"), DeviceCommandParser.parse("ลดเสียงนะคะ"))
    assertEquals(DeviceCommand.Torch(true), DeviceCommandParser.parse("เปิดไฟแฟลช"))

    assertEquals(DeviceCommand.OpenSettings("wifi"), DeviceCommandParser.parse("เปิดตั้งค่าไวไฟ"))
    assertEquals(DeviceCommand.OpenSettings("bluetooth"), DeviceCommandParser.parse("เปิดตั้งค่าบลูทูธ"))
    assertEquals(DeviceCommand.OpenSettings("sound"), DeviceCommandParser.parse("เปิดการตั้งค่าเสียง"))

    assertEquals(DeviceCommand.Volume("up"), DeviceCommandParser.parse("ปรับเสียงขึ้น"))
    assertEquals(DeviceCommand.Volume("down"), DeviceCommandParser.parse("ปรับเสียงลง"))
    assertEquals(DeviceCommand.Dial("0812345678"), DeviceCommandParser.parse("โทรเบอร์ 0812345678"))

    assertEquals(DeviceCommand.Sms("0812345678", "ถึงแล้ว"), DeviceCommandParser.parse("ส่งข้อความ 0812345678 ว่าถึงแล้ว"))
    assertEquals(DeviceCommand.Sms("0812345678", "ถึงแล้วนะครับ"), DeviceCommandParser.parse("ส่งข้อความ 0812345678 ว่า ถึงแล้วนะครับ"))
    assertEquals(DeviceCommand.Sms("0812345678", "วันนี้ไปไม่ได้นะครับ"), DeviceCommandParser.parse("ส่งข้อความ 0812345678 ว่า วันนี้ไปไม่ได้นะครับ"))

    assertEquals(DeviceCommand.Timer(1500), DeviceCommandParser.parse("จับเวลายี่สิบห้านาที"))
    assertEquals(DeviceCommand.Timer(1800), DeviceCommandParser.parse("จับเวลาครึ่งชั่วโมง"))
    assertEquals(DeviceCommand.Timer(3600), DeviceCommandParser.parse("จับเวลาชั่วโมงนึง"))

    assertEquals(DeviceCommand.Alarm(7, 0), DeviceCommandParser.parse("ตั้งปลุก 7 โมง"))
    assertEquals(DeviceCommand.Alarm(5, 0), DeviceCommandParser.parse("ตั้งปลุก 5 โมง"))
    assertEquals(DeviceCommand.Alarm(0, 0), DeviceCommandParser.parse("ตั้งปลุก 6 ทุ่ม"))
    assertEquals(DeviceCommand.Alarm(1, 0), DeviceCommandParser.parse("ตั้งปลุกตีนึง"))
    assertEquals(DeviceCommand.Alarm(13, 0), DeviceCommandParser.parse("ตั้งปลุกบ่ายนึง"))
    assertEquals(DeviceCommand.Alarm(6, 0), DeviceCommandParser.parse("ตั้งเวลาปลุก 6 โมง"))
    assertEquals(DeviceCommand.Alarm(7, 15), DeviceCommandParser.parse("ตั้งปลุก 7 โมงสิบห้า"))
    assertEquals(DeviceCommand.Alarm(7, 20), DeviceCommandParser.parse("ตั้งปลุกเจ็ดโมงยี่สิบ"))

    assertEquals(DeviceCommand.CheckIn("ร้านกาแฟ"), DeviceCommandParser.parse("เช็คอินที่ร้านกาแฟ"))
    assertEquals(DeviceCommand.CheckIn(null), DeviceCommandParser.parse("เช็คอินตรงนี้"))
    assertEquals(DeviceCommand.CheckIn(null), DeviceCommandParser.parse("เช็คอินที่นี่"))
    assertEquals(DeviceCommand.CheckIn(null), DeviceCommandParser.parse("เช็คอิน"))
  }

  @Test
  fun sentencesFromTheSecondReview() {
    val none = listOf(
      "เปิด เทอม", "เปิด ขวด", "เปิด บริการตามปกติ", "เปิดแอป ไม่ขึ้น", "เปิดแอป ไลน์แล้วจอดำ", "เช็คอินที่พักบ่ายสอง", "เช็คอินที่โรงแรมบ่ายสอง",
      "เช็คอินที่ร้านกาแฟแล้วนะ", "ส่งข้อความหา 0812345678 ไม่ตอบ", "ส่งข้อความ 0812345678 ผิดเบอร์", "ส่งข้อความ 500 ตัวอักษร",
      "ตั้งปลุก 6 โมง ไม่ดัง", "ปลุก สามีตอน 6 โมง", "ตั้งเวลาปิดไฟ 30 นาที", "จับเวลาวิ่ง 5 นาทีต่อรอบ", "ขึ้นเสียง",
    )
    for (q in none) assertEquals(null, DeviceCommandParser.parse(q), q)
    assertEquals(DeviceCommand.Sms("0812345678", "สวัสดี"), DeviceCommandParser.parse("ส่งข้อความ 081 234 5678 สวัสดี"))
    assertEquals(DeviceCommand.Alarm(21, 0), DeviceCommandParser.parse("ตั้งปลุกตอนสามทุ่ม"))
    assertEquals(DeviceCommand.Alarm(20, 0), DeviceCommandParser.parse("ตั้งปลุกตอน2ทุ่ม"))
    assertEquals(DeviceCommand.OpenApp("ไลน์"), DeviceCommandParser.parse("เข้าแอปไลน์"))
    assertEquals(DeviceCommand.OpenApp("Spotify"), DeviceCommandParser.parse("เปิด Spotify"))
    for (q in listOf("ตั้งปลุก 9 โมง ไปห้าง", "ตั้งปลุก 6 โมง ไปตีแบด", "ตั้งปลุก 12:30 ประชุมบ่าย", "ตั้งปลุก 8 โมง กินยา 2 เม็ด")) {
      assertTrue(DeviceCommandParser.parse(q) is DeviceCommand.Alarm, q)
    }
  }

  @Test
  fun addContactNeedsNameAndNumberOrEmail() {
    assertEquals(DeviceCommand.AddContact("สมชาย", "0812345678"), DeviceCommandParser.parse("เพิ่มเบอร์ สมชาย 0812345678"))
    assertEquals(DeviceCommand.AddContact("สมชาย ใจดี", "0812345678"), DeviceCommandParser.parse("เพิ่มรายชื่อ สมชาย ใจดี 081-234-5678 ด้วย"))
    assertEquals(DeviceCommand.AddContact("แม่", "0812345678", "mom@example.com"), DeviceCommandParser.parse("บันทึกเบอร์ แม่ เบอร์โทร 081 234 5678 อีเมล mom@example.com"))
    assertEquals(DeviceCommand.AddContact("Anna", null, "anna@example.com"), DeviceCommandParser.parse("add contact Anna anna@example.com"))
    assertEquals(DeviceCommand.AddContact("สมศรี", "0812345678"), DeviceCommandParser.parse("เพิ่มเบอร์ ชื่อ สมศรี ๐๘๑๒๓๔๕๖๗๘"))
    listOf(
      "เพิ่มเบอร์ สมชาย", "เพิ่มรายชื่อเพื่อนใหม่", "เพิ่มเบอร์ 0812345678", "เพิ่มเบอร์ สมชาย 123",
      "เพิ่มเบอร์ สมชาย 0812345678 ไปแล้ว", "ฉันเพิ่มเบอร์ สมชาย 0812345678", "เพิ่มเบอร์ สมชาย 0812345678 ได้ไหม",
      "เพิ่มเพื่อน สมชาย 0812345678", "เพิ่มเสียง 0812345678",
    ).forEach { assertNull(DeviceCommandParser.parse(it), "Expected null for: $it") }
  }

  @Test
  fun composeEmailReadsAddressSubjectAndBody() {
    assertEquals(DeviceCommand.ComposeEmail("a@b.com", "ประชุม"), DeviceCommandParser.parse("เขียนอีเมลถึง a@b.com เรื่อง ประชุม"))
    assertEquals(DeviceCommand.ComposeEmail("a@b.co.th"), DeviceCommandParser.parse("ส่งเมลหา a@b.co.th"))
    assertEquals(
      DeviceCommand.ComposeEmail("boss@example.com", "ลาป่วย", "พรุ่งนี้ไม่ได้เข้างาน ขอลา 1 วัน"),
      DeviceCommandParser.parse("ช่วยร่างอีเมลถึง boss@example.com เรื่อง ลาป่วย ว่า พรุ่งนี้ไม่ได้เข้างาน ขอลา 1 วัน"),
    )
    listOf(
      "ส่งอีเมลถึงลูกค้า", "ส่งอีเมลไปแล้ว", "เขียนอีเมลยังไง", "อีเมลของฉันคือ a@b.com", "เมื่อวานส่งอีเมลถึง a@b.com",
      "ผมส่งอีเมลถึง a@b.com", "ส่งอีเมลถึง a@b.com ได้ไหม",
    ).forEach { assertNull(DeviceCommandParser.parse(it), "Expected null for: $it") }
  }

  @Test
  fun showMapNeedsAPlaceAndIgnoresMapComplaints() {
    assertEquals(DeviceCommand.ShowMap("สยามพารากอน"), DeviceCommandParser.parse("เปิดแผนที่ สยามพารากอน"))
    assertEquals(DeviceCommand.ShowMap("สยามพารากอน"), DeviceCommandParser.parse("ดูแผนที่ที่ สยามพารากอน หน่อย"))
    assertEquals(DeviceCommand.ShowMap("โรงพยาบาลใกล้ฉัน"), DeviceCommandParser.parse("นำทางไปโรงพยาบาลใกล้ฉัน"))
    assertEquals(DeviceCommand.OpenApp("แผนที่"), DeviceCommandParser.parse("เปิดแผนที่"))
    // the app's name is not a place
    listOf("เปิดแผนที่กูเกิล", "เปิดแผนที่ google maps").forEach { assertFalse(DeviceCommandParser.parse(it) is DeviceCommand.ShowMap, it) }
    listOf(
      "เปิดแผนที่ไม่ขึ้น", "แผนที่ค้างอีกแล้ว", "นำทางไปไหน", "เมื่อวานดูแผนที่ สยาม", "เปิดแผนที่โหลดช้า", "แผนที่ประเทศไทย",
    ).forEach { assertNull(DeviceCommandParser.parse(it), "Expected null for: $it") }
  }

  @Test
  fun wifiSettingsNeedsAVerbOrSettingsWord() {
    val wifi = DeviceCommand.OpenSettings("wifi")
    listOf("เปิดไวไฟ", "เปิด wifi", "ตั้งค่า wifi", "ตั้งค่าไวไฟ", "ไปที่ Wi-Fi", "เปิดการตั้งค่า wifi", "เปิดไวไฟหน่อยครับ")
      .forEach { assertEquals(wifi, DeviceCommandParser.parse(it), it) }
    listOf("wifi", "ไวไฟช้า", "ไวไฟเสีย", "รหัสไวไฟคืออะไร", "เมื่อวานเปิดไวไฟ", "ปิดไวไฟ", "บ้านมีไวไฟ")
      .forEach { assertNull(DeviceCommandParser.parse(it), "Expected null for: $it") }
  }
}
