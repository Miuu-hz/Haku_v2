package com.bbpillow.haku

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.bbpillow.haku.mail.ImportantMailInput
import com.bbpillow.haku.mail.ImportantMailRule
import com.bbpillow.haku.mail.MailCategory
import com.bbpillow.haku.platform.capture.ImportantMailHooks
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Made-up mails through the same rule and hook as a real notification, so sorting can be checked without anyone's mail.
 * `--es do seed|report|clean`, logcat tag `HakuMailTest`. Touches and logs only its own mails (sender starts with [MARK]):
 * `adb shell am broadcast -n com.bbpillow.haku/.MailDebugReceiver -a com.bbpillow.haku.debug.MAIL --es do seed`
 */
class MailDebugReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != ACTION) return
    val graph = (context.applicationContext as HakuApplication).graph
    val now = System.currentTimeMillis()
    val pending = goAsync()
    graph.scope.launch {
      try {
        when (intent.getStringExtra("do")) {
          "seed" -> SAMPLES.forEachIndexed { i, (_, subject) ->
            val input = ImportantMailInput(GMAIL, "Gmail", "$MARK ${i + 1}", subject, null, now - i * 1_000L, graph.tzOffsetMinutes)
            val draft = ImportantMailRule.extract(input)
            if (draft == null) Log.i(TAG, "${i + 1} dropped by rule") else ImportantMailHooks.onMail?.invoke(draft)
          }
          "report" -> {
            val mine = graph.io { importantMails.active(now) }.filter { it.sender.startsWith(MARK) }
            val expected = SAMPLES.associate { (category, subject) -> subject to category }
            val right = mine.count { expected[it.subject] == it.category }
            mine.forEach { Log.i(TAG, "want=${expected[it.subject]} got=${it.category} byModel=${it.classifiedByModel} | ${it.subject}") }
            Log.i(TAG, "right=$right of ${mine.size}, by model=${mine.count { it.classifiedByModel }}")
          }
          "clean" -> {
            val mine = graph.io {
              val rows = importantMails.active(now).filter { it.sender.startsWith(MARK) }
              rows.forEach { importantMails.put(it.copy(expiresUtcMs = 1)) }
              importantMails.purgeExpired(now)
              rows.size
            }
            graph.mailsVersion.update { it + 1 }
            Log.i(TAG, "cleaned $mine")
          }
        }
      } catch (t: Throwable) {
        Log.e(TAG, "mail test failed", t)
      } finally {
        pending.finish()
      }
    }
  }

  private companion object {
    const val ACTION = "com.bbpillow.haku.debug.MAIL"
    const val TAG = "HakuMailTest"
    const val GMAIL = "com.google.android.gm"
    const val MARK = "ZZ ทดสอบ"

    /** Half say it outright, half avoid the rule's keywords so only the model can get them right. */
    val SAMPLES = listOf(
      MailCategory.REPLY to "รบกวนยืนยันวันส่งงานภายในวันศุกร์นี้",
      MailCategory.REPLY to "พี่คิดว่าโลโก้แบบ A หรือ B ดีกว่าคะ",
      MailCategory.WORK to "ช่วยแก้สไลด์หน้า 5 ก่อนบ่ายสาม",
      MailCategory.WORK to "ตัวเลขยอดขายเดือนพฤศจิกายนยังไม่ครบ ต้องเติมให้เสร็จพรุ่งนี้",
      MailCategory.DELEGATE to "ฝากส่งต่อให้ทีมบัญชีตรวจด้วย",
      MailCategory.MEETING to "เชิญประชุมทีมการตลาด วันพุธ 10:00",
      MailCategory.MEETING to "เจอกันพฤหัส 14:00 ห้อง 302 คุยแผนปีหน้า",
      MailCategory.DOCUMENT to "ใบเสนอราคาเลขที่ QT-1042",
      MailCategory.DOCUMENT to "แนบไฟล์รายงานประจำปีฉบับสมบูรณ์",
      MailCategory.GENERAL to "ขอบคุณสำหรับเมื่อวานนะครับ",
      MailCategory.GENERAL to "แจ้งวันหยุดบริษัทช่วงปีใหม่",
      MailCategory.NEWS to "Flash sale ลด 50% วันนี้วันเดียว",
    )
  }
}
