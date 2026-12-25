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
  /** True when the answer goes to an AI service on the internet: the notification needs an unlocked phone to allow. */
  val cloud: Boolean = false,
  val pageId: String? = null,
) {
  /** The AI chat's single read consent: answered with "1 hour" or "today", never "once". */
  val chatRead: Boolean get() = cloud && ExternalTool.byName(tool)?.grantScope() == ExternalGrantRecord.SCOPE_READ
}

/** The Thai texts of the consent notification and pending-request summary (pure, so tested). */
object ExternalConsentText {
  const val PUBLIC_BODY = "มีคำขอเข้าถึงข้อมูล Haku รอคุณตัดสินใจ"
  const val MAX_QUERY_CHARS = 80
  const val MAX_UNLOCK_REASON_CHARS = 140
  private val LINE_BREAKS = Regex("[\\r\\n]+")

  fun summaryLine(connectionLabel: String, projectName: String, tool: ExternalTool, query: String = "", cloud: Boolean = false): String =
    if (cloud && tool.grantScope() == ExternalGrantRecord.SCOPE_READ) "$connectionLabel $CHAT_READ_PHRASE"
    else "$connectionLabel ${actionPhrase(projectName, tool, query)}"

  /** An AI chat asks once for all reads: one answer lets it list, search and read every unlocked note. */
  const val CHAT_READ_PHRASE = "ขออ่านบันทึกและความจำของคุณใน Haku (ไม่รวมหน้าที่ล็อก)"

  const val CLOUD_NOTICE = "ข้อมูลที่อนุญาตจะถูกส่งให้ AI บนอินเทอร์เน็ต\nถ้าอนุญาตภายในประมาณ 1 นาที แชทจะทำต่อเอง ถ้าไม่ทัน ให้ถามใหม่"

  fun prompt(
    requestId: String,
    connectionLabel: String,
    projectName: String,
    tool: ExternalTool,
    query: String,
    cloud: Boolean = false,
  ): ExternalConsentPromptOutput {
    val first = actionPhrase(projectName, tool, query)
    val what = if (cloud && tool.grantScope() == ExternalGrantRecord.SCOPE_READ) "$CHAT_READ_PHRASE\nคำขอแรก: $first" else first
    return ExternalConsentPromptOutput(
      requestId, connectionLabel, projectName, tool.toolName,
      title = "$connectionLabel ขอเข้าถึงข้อมูลของคุณ",
      body = if (cloud) "$what\n$CLOUD_NOTICE" else "$what\nอนุญาตแล้วให้ถามใหม่อีกครั้งใน $connectionLabel",
      publicBody = PUBLIC_BODY,
      cloud = cloud,
    )
  }

  fun unlockSummaryLine(connectionLabel: String, pageTitle: String, reason: String): String {
    val safeTitle = clean(pageTitle).ifEmpty { CoreMemorySource.UNTITLED_PAGE }
    val safeReason = shorten(clean(reason), MAX_UNLOCK_REASON_CHARS)
    return "$connectionLabel ขอเปิด '$safeTitle'\nเหตุผลจาก AI: $safeReason"
  }

  fun unlockPrompt(
    requestId: String,
    connectionLabel: String,
    projectName: String,
    pageId: String,
    pageTitle: String,
    reason: String,
    cloud: Boolean = true,
  ): ExternalConsentPromptOutput {
    val safeTitle = clean(pageTitle).ifEmpty { CoreMemorySource.UNTITLED_PAGE }
    val safeReason = shorten(clean(reason), MAX_UNLOCK_REASON_CHARS)
    val what = "$connectionLabel ขอเปิด '$safeTitle' เป็นเวลา 30 นาที\nเหตุผลจาก AI: $safeReason"
    return ExternalConsentPromptOutput(
      requestId = requestId,
      connectionLabel = connectionLabel,
      projectName = projectName,
      tool = ExternalTool.REQUEST_UNLOCK.toolName,
      title = "$connectionLabel ขอเปิด '$safeTitle'",
      body = if (cloud) "$what\n$CLOUD_NOTICE" else "$what\nอนุญาตแล้วให้ถามใหม่อีกครั้งใน $connectionLabel",
      publicBody = PUBLIC_BODY,
      cloud = cloud,
      pageId = pageId,
    )
  }

  private fun actionPhrase(projectName: String, tool: ExternalTool, query: String): String = when (tool) {
    ExternalTool.LIST_PROJECTS -> "ขอดูรายชื่อโปรเจกต์ที่แชร์"
    ExternalTool.LIST_ITEMS -> "ขอดูรายการบันทึกในโปรเจกต์ \"$projectName\""
    ExternalTool.SEARCH -> "ขอค้นหา \"${shorten(clean(query))}\" ในโปรเจกต์ \"$projectName\""
    ExternalTool.READ_ITEM -> "ขออ่านโน้ตในโปรเจกต์ \"$projectName\""
    ExternalTool.PROPOSE_NOTE -> "ขอเสนอโน้ตใหม่ในโปรเจกต์ \"$projectName\" (คุณตรวจก่อนเข้าความจำ)"
    ExternalTool.LIST_ATTACHMENTS -> "ขอดูรายชื่อไฟล์แนบในโปรเจกต์ \"$projectName\""
    ExternalTool.READ_ATTACHMENT_TEXT -> "ขออ่านข้อความจากไฟล์แนบในโปรเจกต์ \"$projectName\""
    ExternalTool.RETRIEVE_CONTEXT -> "ขอค้นบริบทคำถาม \"${shorten(clean(query))}\" ในโปรเจกต์ \"$projectName\""
    ExternalTool.READ_PAGE_BLOCKS -> "ขออ่านบล็อกของหน้าบันทึกในโปรเจกต์ \"$projectName\""
    ExternalTool.EDIT_PAGE -> "ขอแก้ไขหน้าบันทึกในโปรเจกต์ \"$projectName\""
    ExternalTool.LIST_LOCKED_TITLES -> "ขอดูรายชื่อหน้าที่ล็อกในโปรเจกต์ \"$projectName\""
    ExternalTool.REQUEST_UNLOCK -> "ขอเปิดหน้าที่ล็อกชั่วคราวในโปรเจกต์ \"$projectName\""
    ExternalTool.CHECK_ITEMS -> "ตรวจว่าหน้ายังเปิดอยู่ในโปรเจกต์ \"$projectName\""
    // these three never ask on the phone: booking the job was the consent
    ExternalTool.LIST_JOBS -> "ขอดูงานที่จองไว้"
    ExternalTool.TAKE_JOB -> "ขอรับงานที่จองไว้"
    ExternalTool.FINISH_JOB -> "ขอส่งผลงานที่จองไว้"
  }

  /** Outside text: one line, without control or bidi/format characters that could make the prompt read differently. */
  private fun clean(q: String): String =
    q.replace(LINE_BREAKS, " ").filterNot { it.category == CharCategory.CONTROL || it.category == CharCategory.FORMAT }

  /** Cuts to [maxChars] with an ellipsis, without splitting a surrogate pair. */
  private fun shorten(q: String, maxChars: Int = MAX_QUERY_CHARS): String {
    if (q.length <= maxChars) return q
    var end = maxChars
    if (q[end - 1].isHighSurrogate() && q[end].isLowSurrogate()) end--
    return q.substring(0, end) + "…"
  }
}
