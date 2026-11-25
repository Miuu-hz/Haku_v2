package com.bbpillow.haku

import com.bbpillow.haku.expense.ExpenseParser
import com.bbpillow.haku.expense.SlipText
import com.bbpillow.haku.platform.SlipReader
import com.bbpillow.haku.skill.HakuBuiltInSkills
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource

/** What another app shared to Haku (P4.7). RAM only. */
sealed interface SharedIn {
  /** The bubble's text: never the whole shared text. */
  val label: String

  class Text(val text: String) : SharedIn {
    override val label = "สรุปข้อความที่แชร์มา: " + text.replace(Regex("\\s+"), " ").take(LABEL_CHARS) + (if (text.length > LABEL_CHARS) "…" else "")
  }

  class Picture(val jpeg: ByteArray) : SharedIn {
    override val label = "อ่านสลิปจากภาพที่แชร์มา"
  }

  data object Unreadable : SharedIn {
    override val label = "ภาพที่แชร์มา"
  }

  companion object {
    private const val LABEL_CHARS = 60
  }
}

/** Text is summarised; a slip's amount becomes an expense card that waits for the user. */
internal suspend fun answerShared(graph: AppGraph, shared: SharedIn): ChatAnswerOutput {
  fun answer(text: String) = ChatAnswerOutput(shared.label, text, emptyList(), ChatAnswerSource.MODEL)
  return when (shared) {
    is SharedIn.Text -> runDirect(graph, shared.label, HakuBuiltInSkills.SUMMARIZE_TEXT, mapOf("text" to shared.text))
    SharedIn.Unreadable -> answer("เปิดภาพนี้ไม่ได้ ลองแชร์เป็นภาพ JPG หรือ PNG")
    is SharedIn.Picture -> {
      val satang = SlipReader.read(graph, shared.jpeg)
        ?: return answer("อ่านยอดเงินจากภาพนี้ไม่ได้ พิมพ์ @รายจ่าย ตามด้วยยอดและชื่อรายการแทนได้")
      val baht = ExpenseParser.formatBaht(satang)
      val card = runDirect(graph, shared.label, HakuBuiltInSkills.RECORD_EXPENSE, mapOf("amount" to baht, "label" to SlipText.LABEL))
      if (card.actionId == null) card
      else card.copy(text = "อ่านยอดได้ $baht บาท ตรวจกับสลิปก่อนกดยืนยัน ถ้าอยากใส่ชื่อรายการ พิมพ์ @รายจ่าย $baht ตามด้วยชื่อแทนได้")
    }
  }
}
