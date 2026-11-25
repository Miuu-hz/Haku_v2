package com.bbpillow.haku.expense

/**
 * The question about a picture of a transfer slip or receipt, and the strict reading of the on-device model's answer: a wrong
 * answer is dropped, never guessed at, and a card is confirmed before anything is saved. Only the amount: on the Fold5
 * (Gemma 4 E2B, 2026-11-26) made-up slips gave the right amount 3 of 3 and a picture without one gave none, but the Thai payee
 * names came back misspelled 3 of 3, so the name is asked for and thrown away: asking for the amount alone loses the "ยอด:" line.
 */
object SlipText {
  const val PROMPT = "ภาพนี้คือสลิปโอนเงินหรือใบเสร็จ อ่านเฉพาะตัวหนังสือที่เห็นในภาพ ห้ามเดา ตอบสองบรรทัดเท่านั้น\n" +
    "ยอด: <จำนวนเงินรวมเป็นตัวเลข>\nรายการ: <ชื่อผู้รับเงินหรือชื่อร้าน>\nถ้าไม่เห็นจำนวนเงิน ตอบคำเดียวว่า ไม่พบ"
  const val LABEL = "จากภาพสลิป"

  /** Satang, or null when the answer holds no clear amount. */
  fun parse(answer: String): Long? = answer.lineSequence().map { it.trim().trim('*', '-', ' ') }
    .firstNotNullOfOrNull { AMOUNT.matchEntire(it)?.groupValues?.get(1) }
    ?.let(ExpenseParser::parse)?.second

  private val AMOUNT = Regex("""(?:ยอด|จำนวนเงิน|ยอดรวม)\s*[:：]\s*(.+)""")
}
