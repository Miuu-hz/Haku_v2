package com.bbpillow.haku.memory

import com.bbpillow.haku.task.TaskProposalRecord
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.normalized

/** One message inside an exported chat conversation (PDPA s.30 right of access). */
data class ExportChatMessageRecord(val role: String, val text: String, val atEpochMs: Long)

/** One exported chat conversation with its messages in order. */
data class ExportChatConversationRecord(
  val title: String,
  val lastAtMs: Long,
  val pinned: Boolean,
  val messages: List<ExportChatMessageRecord>,
)

/** One saved routing example exported under PDPA s.30. */
data class ExportRouteExampleRecord(val question: String, val route: String, val atEpochMs: Long)

/**
 * P3.4 export: every personal-data record as one readable Markdown document (standing, intentions, core by category,
 * daily log, dream reports, chat conversations, saved router examples, tasks/replies and task proposals). Text is written verbatim so nothing is cut.
 * User-initiated and handed to the OS file picker by the caller: it is not network egress.
 */
object MemoryExport {
  fun markdown(
    memory: MemoryRepository,
    chats: List<ExportChatConversationRecord> = emptyList(),
    routeExamples: List<ExportRouteExampleRecord> = emptyList(),
    tasks: List<TaskRecord> = emptyList(),
    proposals: List<TaskProposalRecord> = emptyList(),
  ): String = buildString {
    appendLine("# Haku: ความจำทั้งหมดของคุณ")
    section("คำสั่งถาวร", memory.readStanding())
    section("สิ่งที่ต้องจำไว้ทำ", memory.readIntentions())
    for (c in memory.listCategories()) section("หมวด ${c.slug}", memory.readCategory(c.slug))
    for (day in memory.listDays()) section("บันทึกประจำวัน $day", memory.readDay(day))
    for (day in memory.listDreamDays()) memory.readDreamReport(day)?.let { appendLine("\n## รายงานการย่อยความจำ $day\n\n$it") }
    for (chat in chats) chatSection(chat)
    routeExamplesSection(routeExamples)
    if (tasks.isNotEmpty()) {
      appendLine("\n## งานและการติดตาม")
      for (raw in tasks) {
        val t = raw.normalized()
        val assignee = t.assigneeName ?: "ฉัน"
        val phonePart = t.assigneePhone?.let { " ($it)" }.orEmpty()
        val codePart = t.code?.let { " #$it" }.orEmpty()
        val duePart = t.dueUtcMs?.let { " · ครบกำหนด ${MemoryFormat.formatUtc(it)}" }.orEmpty()
        appendLine("\n### ${t.title}$codePart")
        appendLine("- สถานะ: ${t.status.thai} · ผู้รับผิดชอบ: $assignee$phonePart$duePart")
        if (t.replyText != null || t.replyUtcMs != null || t.replyApp != null) {
          val app = t.replyApp?.let { " ($it)" }.orEmpty()
          val at = t.replyUtcMs?.let { " @ ${MemoryFormat.formatUtc(it)}" }.orEmpty()
          val reply = t.replyText.orEmpty()
          appendLine("- คำตอบล่าสุด$app$at: $reply")
        }
      }
    }
    if (proposals.isNotEmpty()) {
      appendLine("\n## ข้อเสนองานจากข้อความ")
      for (p in proposals) {
        appendLine("\n### #${p.tag} ${p.title}")
        appendLine("- ผู้ส่ง: ${p.sender} (${p.appName}) · ${MemoryFormat.formatUtc(p.createdUtcMs)}")
      }
    }
  }

  private fun StringBuilder.section(title: String, records: List<MemoryRecord>) {
    if (records.isEmpty()) return
    appendLine("\n## $title")
    for (r in records) appendLine("\n### ${MemoryFormat.formatUtc(r.atEpochMs)} (${r.provenance.key})\n\n${r.text}")
  }

  private fun StringBuilder.chatSection(chat: ExportChatConversationRecord) {
    if (chat.messages.isEmpty()) return
    val heading = chat.title.ifBlank { MemoryFormat.formatUtc(chat.lastAtMs) }
    val pin = if (chat.pinned) " (ปักหมุด)" else ""
    appendLine("\n## ประวัติการสนทนา: $heading$pin")
    for (m in chat.messages) appendLine("\n### ${MemoryFormat.formatUtc(m.atEpochMs)} (${m.role})\n\n${m.text}")
  }

  private fun StringBuilder.routeExamplesSection(examples: List<ExportRouteExampleRecord>) {
    if (examples.isEmpty()) return
    appendLine("\n## ตัวอย่างการเลือกเส้นทางคำถาม")
    for (e in examples) appendLine("\n### ${MemoryFormat.formatUtc(e.atEpochMs)} (${e.route})\n\n${e.question}")
  }
}
