package com.bbpillow.haku.network.external

/** What the phone shows for a new consent request. [publicBody] is the lock-screen text: no content. */
data class ExternalConsentPromptOutput(
  val requestId: String,
  val connectionLabel: String,
  val projectName: String,
  val tool: String,
  val title: String,
  val body: String,
  val publicBody: String,
)

/** The Thai texts of the consent notification (pure, so tested). */
object ExternalConsentText {
  const val PUBLIC_BODY = "มีคำขอเข้าถึงข้อมูล Haku รอคุณตัดสินใจ"
  const val MAX_QUERY_CHARS = 80

  fun prompt(requestId: String, connectionLabel: String, projectName: String, tool: ExternalTool, query: String): ExternalConsentPromptOutput {
    val what = when (tool) {
      ExternalTool.SEARCH -> "ขอค้นหา \"${shorten(query)}\" ในโปรเจกต์ \"$projectName\""
      ExternalTool.READ_ITEM -> "ขออ่านโน้ตในโปรเจกต์ \"$projectName\""
      else -> "ขอเสนอโน้ตใหม่ในโปรเจกต์ \"$projectName\" (คุณตรวจก่อนเข้าความจำ)"
    }
    return ExternalConsentPromptOutput(
      requestId, connectionLabel, projectName, tool.toolName,
      title = "$connectionLabel ขอเข้าถึงข้อมูลของคุณ",
      body = "$what\nอนุญาตแล้วให้ถามใหม่อีกครั้งใน $connectionLabel",
      publicBody = PUBLIC_BODY,
    )
  }

  /** Cuts to [MAX_QUERY_CHARS] with an ellipsis, without splitting a surrogate pair. */
  private fun shorten(q: String): String {
    if (q.length <= MAX_QUERY_CHARS) return q
    var end = MAX_QUERY_CHARS
    if (q[end - 1].isHighSurrogate() && q[end].isLowSurrogate()) end--
    return q.substring(0, end) + "…"
  }
}
