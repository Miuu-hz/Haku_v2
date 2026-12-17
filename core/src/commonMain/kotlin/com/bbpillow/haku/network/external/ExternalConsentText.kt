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

/** The Thai texts of the consent notification and pending-request summary (pure, so tested). */
object ExternalConsentText {
  const val PUBLIC_BODY = "มีคำขอเข้าถึงข้อมูล Haku รอคุณตัดสินใจ"
  const val MAX_QUERY_CHARS = 80
  private val LINE_BREAKS = Regex("[\\r\\n]+")

  fun summaryLine(connectionLabel: String, projectName: String, tool: ExternalTool, query: String = ""): String =
    "$connectionLabel ${actionPhrase(projectName, tool, query)}"

  fun prompt(requestId: String, connectionLabel: String, projectName: String, tool: ExternalTool, query: String): ExternalConsentPromptOutput {
    val what = actionPhrase(projectName, tool, query)
    return ExternalConsentPromptOutput(
      requestId, connectionLabel, projectName, tool.toolName,
      title = "$connectionLabel ขอเข้าถึงข้อมูลของคุณ",
      body = "$what\nอนุญาตแล้วให้ถามใหม่อีกครั้งใน $connectionLabel",
      publicBody = PUBLIC_BODY,
    )
  }

  private fun actionPhrase(projectName: String, tool: ExternalTool, query: String): String = when (tool) {
    ExternalTool.LIST_PROJECTS -> "ขอดูรายชื่อโปรเจกต์ที่แชร์"
    ExternalTool.LIST_ITEMS -> "ขอดูรายการบันทึกในโปรเจกต์ \"$projectName\""
    ExternalTool.SEARCH -> "ขอค้นหา \"${shorten(query.replace(LINE_BREAKS, " "))}\" ในโปรเจกต์ \"$projectName\""
    ExternalTool.READ_ITEM -> "ขออ่านโน้ตในโปรเจกต์ \"$projectName\""
    ExternalTool.PROPOSE_NOTE -> "ขอเสนอโน้ตใหม่ในโปรเจกต์ \"$projectName\" (คุณตรวจก่อนเข้าความจำ)"
    ExternalTool.LIST_ATTACHMENTS -> "ขอดูรายชื่อไฟล์แนบในโปรเจกต์ \"$projectName\""
    ExternalTool.READ_ATTACHMENT_TEXT -> "ขออ่านข้อความจากไฟล์แนบในโปรเจกต์ \"$projectName\""
    ExternalTool.RETRIEVE_CONTEXT -> "ขอค้นบริบทคำถาม \"${shorten(query.replace(LINE_BREAKS, " "))}\" ในโปรเจกต์ \"$projectName\""
    ExternalTool.READ_PAGE_BLOCKS -> "ขออ่านบล็อกของหน้าบันทึกในโปรเจกต์ \"$projectName\""
    ExternalTool.EDIT_PAGE -> "ขอแก้ไขหน้าบันทึกในโปรเจกต์ \"$projectName\""
  }

  /** Cuts to [MAX_QUERY_CHARS] with an ellipsis, without splitting a surrogate pair. */
  private fun shorten(q: String): String {
    if (q.length <= MAX_QUERY_CHARS) return q
    var end = MAX_QUERY_CHARS
    if (q[end - 1].isHighSurrogate() && q[end].isLowSurrogate()) end--
    return q.substring(0, end) + "…"
  }
}
