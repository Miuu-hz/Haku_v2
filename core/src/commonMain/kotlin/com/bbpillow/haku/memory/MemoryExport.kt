package com.bbpillow.haku.memory

import com.bbpillow.haku.task.TaskProposalRecord
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.normalized

/**
 * P3.4 export: every memory record as one readable Markdown document (standing, intentions, core by category, daily
 * log, dream reports, tasks/replies, and task proposals). Record text is written verbatim, one block per record, so nothing is reworded or cut.
 * User-initiated and handed to the OS file picker by the caller: it is not network egress.
 */
object MemoryExport {
  fun markdown(
    memory: MemoryRepository,
    tasks: List<TaskRecord> = emptyList(),
    proposals: List<TaskProposalRecord> = emptyList(),
  ): String = buildString {
    appendLine("# Haku: ความจำทั้งหมดของคุณ")
    section("คำสั่งถาวร", memory.readStanding())
    section("สิ่งที่ต้องจำไว้ทำ", memory.readIntentions())
    for (c in memory.listCategories()) section("หมวด ${c.slug}", memory.readCategory(c.slug))
    for (day in memory.listDays()) section("บันทึกประจำวัน $day", memory.readDay(day))
    for (day in memory.listDreamDays()) memory.readDreamReport(day)?.let { appendLine("\n## รายงานการย่อยความจำ $day\n\n$it") }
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
}
