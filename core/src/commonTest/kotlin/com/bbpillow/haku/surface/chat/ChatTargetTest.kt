package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.job.AiJobRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatTargetTest {
  private fun answer(question: String, source: ChatAnswerSource) = ChatAnswerOutput(question, "ตอบ", emptyList(), source)

  @Test fun aPickedTargetBecomesTheCommandAndATypedCommandWins() {
    assertEquals("@pc ร่างอีเมล", ChatTargets.message(ChatTarget.PC, "ร่างอีเมล"))
    assertEquals("ร่างอีเมล", ChatTargets.message(ChatTarget.HAKU, "ร่างอีเมล"))
    assertEquals("/help pc", ChatTargets.message(ChatTarget.PC, "/help pc"))
    assertEquals("ร่างอีเมล", AiJobRules.query(ChatTargets.message(ChatTarget.JOB, "ร่างอีเมล")))
  }

  @Test fun aSentCommandReadsBackAsItsTargetAndPlainText() {
    assertEquals(ChatTarget.PC to "ร่างอีเมล", ChatTargets.read("@pc ร่างอีเมล"))
    assertEquals(ChatTarget.PC to "ร่างอีเมล", ChatTargets.read("@คอม ร่างอีเมล"))
    assertEquals(ChatTarget.JOB to "หาข้อมูล", ChatTargets.read("@จอง หาข้อมูล"))
    assertEquals(ChatTarget.HAKU to "@pcx ร่าง", ChatTargets.read("@pcx ร่าง"))
    assertEquals(ChatTarget.HAKU to "ส่ง @pc ยังไง", ChatTargets.read("ส่ง @pc ยังไง"))
  }

  @Test fun everyAnswerSaysWhoItIsFrom() {
    assertEquals("Haku", ChatTargets.speaker(null))
    assertEquals("Haku", ChatTargets.speaker(answer("ถาม", ChatAnswerSource.MODEL)))
    assertEquals("Haku ทักมา", ChatTargets.speaker(answer("", ChatAnswerSource.RETRIEVAL)))
    assertEquals("คอมของคุณ", ChatTargets.speaker(answer("", ChatAnswerSource.PC)))
    assertEquals("แชท AI ของคุณ", ChatTargets.speaker(answer("@job x", ChatAnswerSource.CHAT_AI)))
    assertTrue(ChatTargets.isOutside(answer("", ChatAnswerSource.PC)))
    assertFalse(ChatTargets.isOutside(answer("", ChatAnswerSource.RETRIEVAL)))
  }
}
