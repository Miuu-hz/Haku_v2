package com.bbpillow.haku.voice

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TranscriptRefinerTest {
  private val rawMarker = "--- ข้อความดิบ ---\n"
  private fun rawOf(prompt: String) = prompt.substringAfter(rawMarker).substringBefore("\n--- จบข้อความดิบ ---")
  private fun isRefine(p: String) = p.contains(rawMarker)
  private fun isTopic(p: String) = p.startsWith("ข้อความด้านล่างเป็นบทสนทนา")

  @Test fun cleanCutsPromptEcho() {
    val t = "วันนี้ประชุมเรื่องสมุดพก ถอดเสียงพูดภาษาไทยในไฟล์เสียงนี้เป็นข้อความ ตอบเฉพาะข้อความที่ได้ยิน"
    assertEquals("วันนี้ประชุมเรื่องสมุดพก", TranscriptCleaner.clean(t))
    assertEquals("สวัสดี", TranscriptCleaner.clean(" สวัสดี ถอด เสียง พูด ภาษาไทย ใน ไฟล์ เสียง"))
  }

  @Test fun cleanDropsRefusals() {
    listOf(
      "ขออภัยค่ะ ฉันไม่สามารถถอดเสียงพูดภาษาไทยจากไฟล์เสียงที่คุณกล่าวถึงได้",
      "กรุณาอัปโหลดไฟล์เสียงที่คุณต้องการให้ฉันถอดเสียง",
      "(โปรดระบุไฟล์เสียงที่คุณต้องการให้ถอดเสียง)",
      "ฉันไม่สามารถดำเนินการตามคำขอของคุณได้",
    ).forEach { assertEquals("", TranscriptCleaner.clean(it), it) }
  }

  @Test fun cleanKeepsNormalSentences() {
    assertEquals("กรุณาส่งรายงานภายในวันศุกร์", TranscriptCleaner.clean("กรุณาส่งรายงานภายในวันศุกร์"))
    assertEquals("ไฟล์งบอยู่ในโฟลเดอร์", TranscriptCleaner.clean("ไฟล์งบอยู่ในโฟลเดอร์"))
  }

  @Test fun cleanDropsThaiAndEnglishRefusalsAndMetaAnswers() {
    listOf(
      "ผมไม่สามารถถอดเสียงพูดจากไฟล์เสียงได้ครับ",
      "ขออภัยครับ ผมไม่สามารถถอดเสียงนี้ได้",
      "ขออภัยค่ะ ดิฉันไม่สามารถถอดความจากไฟล์เสียงได้",
      "ไม่สามารถฟังเสียงและไม่สามารถแปลงเสียงในไฟล์นี้ได้",
      "ไม่สามารถประมวลผลไฟล์เสียงได้ในขณะนี้",
      "ไม่สามารถเข้าถึงไฟล์เสียงหรือเล่นไฟล์เสียงได้",
      "ไม่สามารถรับฟังและไม่สามารถทำตามคำขอได้",
      "ไม่มีไฟล์เสียงให้ประมวลผล",
      "ในฐานะโมเดลภาษา ฉันเป็นโมเดลภาษาจึงช่วยเรื่องนี้ไม่ได้",
      "ในฐานะ AI ไม่สามารถตอบได้",
      "ในฐานะเอไอ ไม่สามารถถอดความได้",
      "I cannot transcribe this audio",
      "As an AI language model, I can't listen to audio",
      "I'm sorry, I am unable to process or access this audio.",
      "I do not have the ability to hear audio clips.",
      "Please provide an audio file to continue.",
      "No audio file detected in this message.",
      "I cannot transcribe this audio ถอดเสียงพูดภาษาไทยในไฟล์เสียงนี้เป็นข้อความ",
    ).forEach {
      assertTrue(TranscriptCleaner.isRefusal(it), "expected refusal: $it")
      assertEquals("", TranscriptCleaner.clean(it), "expected empty clean: $it")
    }
    assertFalse(TranscriptCleaner.isRefusal(""))
    assertFalse(TranscriptCleaner.isRefusal("   \n\t "))
  }

  @Test fun isRefusalDetectsVerboseRefusalsWithoutDroppingRealSpeech() {
    val verboseRefusal =
      "ขออภัยค่ะ เนื่องจากฉันเป็นโมเดลภาษา จึงไม่สามารถถอดเสียงหรือเข้าถึงไฟล์เสียงที่คุณส่งมาได้ในขณะนี้ " +
        "กรุณาตรวจสอบและอัปโหลดไฟล์เสียงใหม่อีกครั้งเพื่อให้ระบบสามารถดำเนินการต่อไปได้อย่างถูกต้องครบถ้วน " +
        "ขออภัยในความไม่สะดวกมา ณ ที่นี้ด้วยค่ะ"
    val verboseLen = verboseRefusal.filterNot { it.isWhitespace() }.length
    assertTrue(verboseLen in 201..400, "expected verbose refusal compact length in 201..400, got $verboseLen")
    assertTrue(TranscriptCleaner.isRefusal(verboseRefusal))
    assertEquals("", TranscriptCleaner.clean(verboseRefusal))

    val longSpeech =
      "วันนี้ทีมวิศวกรรมประชุมเรื่องระบบบันทึกเสียงและอัปโหลดไฟล์เสียงขึ้นเซิร์ฟเวอร์ในโปรเจกต์ใหม่ " +
        "เราวางแผนทดสอบการถอดเสียงและปรับปรุงคุณภาพเสียงให้ดีขึ้นในไตรมาสหน้า ".repeat(6)
    val longLen = longSpeech.filterNot { it.isWhitespace() }.length
    assertTrue(longLen > 400, "expected long speech compact length > 400, got $longLen")
    assertFalse(TranscriptCleaner.isRefusal(longSpeech))
    assertEquals(longSpeech.trim(), TranscriptCleaner.clean(longSpeech))

    val shortSpeech = "ไฟล์เสียงประชุมเมื่อเช้าอยู่ในโฟลเดอร์โปรเจกต์แล้ว"
    assertFalse(TranscriptCleaner.isRefusal(shortSpeech))
    assertEquals(shortSpeech, TranscriptCleaner.clean(shortSpeech))
  }

  @Test fun isRefusalKeepsRealMeetingSpeech() {
    listOf(
      "ขออภัยครับ วันนี้ไม่สามารถมาประชุมได้",
      "ลูกค้าบอกว่าไม่สามารถรับฟังข้อเสนอนี้ได้ในตอนนี้",
      "I can't access the server from home today",
      "As an AI team we ship weekly",
      "ทีมเราในฐานะ AI ทีมต้องส่งงานทุกสัปดาห์",
    ).forEach { assertFalse(TranscriptCleaner.isRefusal(it), it) }
    // a refusal phrase deep inside real speech about audio is still speech
    val speech = "วันนี้คุยเรื่องระบบอัดเสียงในห้องประชุมกันนานมากเลยครับ แล้วพบว่าเครื่องเก่าไม่สามารถแปลงเสียงได้"
    assertFalse(TranscriptCleaner.isRefusal(speech))
    assertTrue(TranscriptCleaner.isRefusal("ผมไม่สามารถถอดเสียงพูดจากไฟล์เสียงได้ครับ"))
  }

  @Test fun acceptsSmallCorrection() = runTest {
    val r = TranscriptRefiner({ p ->
      when {
        isTopic(p) -> "ประชุมแอป Haku"
        isRefine(p) -> rawOf(p).replace("หากู้", "Haku")
        else -> "- สรุป"
      }
    }).refine(listOf("เปิดแอปหากู้ แล้วดูสมุดพก", "จบการประชุม"))
    assertEquals("ประชุมแอป Haku", r.topic)
    assertTrue(r.windows.single().accepted)
    assertTrue(r.corrected.contains("Haku"))
    assertEquals("- สรุป", r.summary)
  }

  @Test fun rejectsTooLongAndSummaryLikeOutput() = runTest {
    val clip = "ทดสอบข้อความดิบที่ยาวพอสมควรเพื่อวัดความยาว"
    val long = TranscriptRefiner({ p -> if (isRefine(p)) rawOf(p).repeat(3) else "x" }).refine(listOf(clip))
    assertFalse(long.windows.single().accepted)
    assertEquals(clip, long.corrected)
    val short = TranscriptRefiner({ p -> if (isRefine(p)) "สรุปสั้น" else "x" }).refine(listOf(clip))
    assertFalse(short.windows.single().accepted)
    assertEquals(clip, short.corrected)
  }

  @Test fun throwingGenerateFallsBackToRaw() = runTest {
    val r = TranscriptRefiner({ error("boom") }).refine(listOf("ข้อความหนึ่ง"))
    val w = r.windows.single()
    assertFalse(w.accepted)
    assertTrue(w.reason!!.startsWith("error:"))
    assertEquals("ข้อความหนึ่ง", r.corrected)
  }

  @Test fun windowsNeverSplitClips() = runTest {
    val clips = listOf("a".repeat(60), "b".repeat(60), "c".repeat(60))
    val r = TranscriptRefiner({ p -> if (isRefine(p)) rawOf(p) else "x" }, windowChars = 100).refine(clips)
    assertEquals(listOf("a".repeat(60), "b".repeat(60), "c".repeat(60)), r.windows.map { it.raw })
    val r2 = TranscriptRefiner({ p -> if (isRefine(p)) rawOf(p) else "x" }, windowChars = 130).refine(clips)
    assertEquals(listOf("a".repeat(60) + " " + "b".repeat(60), "c".repeat(60)), r2.windows.map { it.raw })
  }

  @Test fun previousTailPassedAsContext() = runTest {
    val prompts = mutableListOf<String>()
    val a = "ก".repeat(300)
    TranscriptRefiner({ p -> if (isRefine(p)) { prompts += p; rawOf(p) } else "x" }, windowChars = 100)
      .refine(listOf(a, "ข".repeat(50)))
    assertFalse(prompts[0].contains("บริบทก่อนหน้า"))
    assertTrue(prompts[1].contains("บริบทก่อนหน้า"))
    assertTrue(prompts[1].contains("ก".repeat(TranscriptRefiner.CONTEXT_TAIL_CHARS)))
  }

  @Test fun correctFalseSkipsWordFixButSummarizes() = runTest {
    var refineCalls = 0
    val r = TranscriptRefiner({ p ->
      when {
        isRefine(p) -> { refineCalls++; rawOf(p) }
        isTopic(p) -> "ประชุม"
        else -> "- สรุป"
      }
    }).refine(listOf("เปิดแอปหากู้", "", "จบ"), correct = false)
    assertEquals(0, refineCalls)
    assertTrue(r.windows.isEmpty())
    assertEquals("เปิดแอปหากู้ จบ", r.corrected)
    assertEquals("ประชุม", r.topic)
    assertEquals("- สรุป", r.summary)
  }
}
