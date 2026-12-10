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
