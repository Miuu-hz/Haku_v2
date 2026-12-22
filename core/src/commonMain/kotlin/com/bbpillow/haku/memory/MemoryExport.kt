package com.bbpillow.haku.memory

import com.bbpillow.haku.task.TaskProposalRecord
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.normalized
import com.bbpillow.haku.capture.ArrivalNudge
import com.bbpillow.haku.capture.PlaceLifeArea
import com.bbpillow.haku.expense.ExpenseKind
import com.bbpillow.haku.expense.ExpenseParser
import com.bbpillow.haku.expense.ExpenseRecord
import com.bbpillow.haku.mail.ImportantMailRecord
import com.bbpillow.haku.goal.GoalKind
import com.bbpillow.haku.goal.GoalStatus
import com.bbpillow.haku.goal.LifeRate
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.attachment.PageAttachmentText
import com.bbpillow.haku.page.editor.PageEditorState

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

/** One project shared with outside AIs (PDPA s.30). */
data class ExportExternalProjectRecord(val name: String, val categories: List<String>, val access: String)

data class ExportExternalConnectionRecord(val label: String, val projectNames: List<String>, val revoked: Boolean, val createdEpochMs: Long)

/** A note an outside AI proposed, still waiting for the user. */
data class ExportExternalNoteRecord(val connectionLabel: String, val projectName: String, val text: String, val atEpochMs: Long)

/** One access-log row: sizes and outcomes only. */
data class ExportExternalAccessRecord(
  val atEpochMs: Long,
  val connectionLabel: String,
  val projectName: String?,
  val tool: String,
  val outcome: String,
  val charsSent: Int,
)

/** One goal with its steps, for the export. */
data class ExportGoalRecord(
  val title: String,
  val kind: GoalKind,
  val seasonKey: String,
  val startsDay: String,
  val endsDay: String,
  val status: GoalStatus,
  val reason: String,
  val weeklyHours: Double?,
  val steps: List<ExportGoalStepRecord>,
)

data class ExportGoalStepRecord(val title: String, val done: Boolean, val dueDay: String?, val delegateName: String?)

/** One weekly review: [note] null when none was written. */
data class ExportWeeklyReviewRecord(val weekKey: String, val skipped: Boolean, val note: String?)

/** One life area with the user's own rating (null = not answered) and its minimums. */
data class ExportLifeAreaRecord(val name: String, val rate: LifeRate?, val minimums: List<ExportMinimumRecord>)

/** [hitDays] are the local days the minimum was kept. */
data class ExportMinimumRecord(val rule: String, val perWeek: Int, val hitDays: List<String>)

data class ExportPlaceRecord(val name: String, val lifeArea: PlaceLifeArea?, val arrivalNudge: ArrivalNudge)

/** One block page exported under PDPA s.30. */
data class ExportPageRecord(
  val title: String,
  val categoryPath: List<String> = emptyList(),
  val tags: List<String> = emptyList(),
  val aiExternal: Boolean = false,
  val blocks: List<BlockRecord> = emptyList(),
  /** Attachments with their extracted text (the Markdown export carries name + text, not the original bytes). */
  val attachments: List<PageAttachmentText> = emptyList(),
  val hideTitle: Boolean = false,
)

/**
 * P3.4 export: every personal-data record as one readable Markdown document (standing, intentions, core by category,
 * daily log, dream reports, goals, life areas, places, pages, chat conversations, saved router examples, tasks/replies,
 * task proposals, stored mail and income/expense records). Text is written
 * verbatim so nothing is cut. User-initiated and handed to the OS file picker by the caller: it is not network egress.
 */
object MemoryExport {
  fun markdown(
    memory: MemoryRepository,
    chats: List<ExportChatConversationRecord> = emptyList(),
    routeExamples: List<ExportRouteExampleRecord> = emptyList(),
    tasks: List<TaskRecord> = emptyList(),
    proposals: List<TaskProposalRecord> = emptyList(),
    goals: List<ExportGoalRecord> = emptyList(),
    lifeAreas: List<ExportLifeAreaRecord> = emptyList(),
    places: List<ExportPlaceRecord> = emptyList(),
    reviews: List<ExportWeeklyReviewRecord> = emptyList(),
    externalProjects: List<ExportExternalProjectRecord> = emptyList(),
    externalConnections: List<ExportExternalConnectionRecord> = emptyList(),
    externalNotes: List<ExportExternalNoteRecord> = emptyList(),
    externalAccess: List<ExportExternalAccessRecord> = emptyList(),
    pages: List<ExportPageRecord> = emptyList(),
    mails: List<ImportantMailRecord> = emptyList(),
    expenses: List<ExpenseRecord> = emptyList(),
  ): String = buildString {
    appendLine("# Haku: ความจำทั้งหมดของคุณ")
    section("คำสั่งถาวร", memory.readStanding())
    section("สิ่งที่ต้องจำไว้ทำ", memory.readIntentions())
    for (c in memory.listCategories()) section("หมวด ${c.slug}", memory.readCategory(c.slug))
    for (day in memory.listDays()) section("บันทึกประจำวัน $day", memory.readDay(day))
    for (day in memory.listDreamDays()) memory.readDreamReport(day)?.let { appendLine("\n## รายงานการย่อยความจำ $day\n\n$it") }
    goalsSection(goals)
    reviewsSection(reviews)
    lifeAreasSection(lifeAreas)
    placesSection(places)
    pagesSection(pages)
    for (chat in chats) chatSection(chat)
    routeExamplesSection(routeExamples)
    externalSection(externalProjects, externalConnections, externalNotes, externalAccess)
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
    mailsSection(mails)
    expensesSection(expenses)
  }

  private fun StringBuilder.mailsSection(mails: List<ImportantMailRecord>) {
    if (mails.isEmpty()) return
    appendLine("\n## เมลที่เก็บจากแจ้งเตือน")
    for (m in mails) {
      val due = m.dueDay?.let { " · กำหนด $it" }.orEmpty()
      appendLine("\n### ${m.subject}")
      appendLine("- ผู้ส่ง: ${m.sender} (${m.appName}) · ${MemoryFormat.formatUtc(m.capturedUtcMs)}$due")
      appendLine("\n${m.preview}")
    }
  }

  private fun StringBuilder.expensesSection(expenses: List<ExpenseRecord>) {
    if (expenses.isEmpty()) return
    appendLine("\n## รายรับรายจ่าย")
    for (e in expenses) {
      val kind = if (e.kind == ExpenseKind.INCOME) "รายรับ" else "รายจ่าย"
      appendLine("- ${MemoryFormat.formatUtc(e.atUtcMs)} · $kind ${ExpenseParser.formatBaht(e.amountSatang)} บาท · ${e.label}")
    }
  }

  private fun StringBuilder.goalsSection(goals: List<ExportGoalRecord>) {
    if (goals.isEmpty()) return
    appendLine("\n## เป้าหมาย")
    for (g in goals) {
      val hours = g.weeklyHours?.let { " · ชั่วโมงต่อสัปดาห์ $it" }.orEmpty()
      appendLine("\n### ${g.title}\n\nประเภท: ${g.kind.thai()} · ช่วง ${g.seasonKey} (${g.startsDay} ถึง ${g.endsDay}) · สถานะ: ${g.status.thai()}$hours")
      if (g.reason.isNotBlank()) appendLine("\nเหตุผล: ${g.reason}")
      for (s in g.steps) {
        val due = s.dueDay?.let { " · กำหนด $it" }.orEmpty()
        val delegate = s.delegateName?.let { " · มอบให้ $it" }.orEmpty()
        appendLine("- [${if (s.done) "x" else " "}] ${s.title}$due$delegate")
      }
    }
  }

  private fun StringBuilder.reviewsSection(reviews: List<ExportWeeklyReviewRecord>) {
    if (reviews.isEmpty()) return
    appendLine("\n## ทบทวนรายสัปดาห์")
    for (r in reviews) {
      appendLine("\n### ${r.weekKey}\n\nข้ามสัปดาห์นี้: ${if (r.skipped) "ใช่" else "ไม่"}")
      r.note?.takeIf { it.isNotBlank() }?.let { appendLine("\nโน้ต: $it") }
    }
  }

  private fun StringBuilder.lifeAreasSection(areas: List<ExportLifeAreaRecord>) {
    if (areas.isEmpty()) return
    appendLine("\n## ด้านชีวิตและขั้นต่ำ")
    for (a in areas) {
      appendLine("\n### ${a.name} (ระดับ: ${a.rate?.thai() ?: "ยังไม่ได้ตอบ"})")
      for (m in a.minimums) {
        val hits = if (m.hitDays.isEmpty()) "ยังไม่มี" else m.hitDays.joinToString(", ")
        appendLine("- ${m.rule} (ต่อสัปดาห์ ${m.perWeek} ครั้ง) ทำแล้ว: $hits")
      }
    }
  }

  private fun StringBuilder.placesSection(places: List<ExportPlaceRecord>) {
    if (places.isEmpty()) return
    appendLine("\n## สถานที่ (ด้านชีวิตและการทัก)")
    for (p in places) appendLine("- ${p.name}: ด้าน ${p.lifeArea?.thai() ?: "ยังไม่ระบุ"} · ${p.arrivalNudge.thai()}")
  }

  private fun StringBuilder.pagesSection(pages: List<ExportPageRecord>) {
    if (pages.isEmpty()) return
    appendLine("\n## หน้า")
    for (p in pages) {
      val heading = p.title.ifBlank { "ไม่มีชื่อ" }
      appendLine("\n### $heading")
      val meta = buildList {
        if (p.categoryPath.isNotEmpty()) add("หมวด: ${p.categoryPath.joinToString(" / ")}")
        val cleanTags = p.tags.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanTags.isNotEmpty()) add("แท็ก: ${cleanTags.joinToString(", ")}")
        add("AI ภายนอก: ${if (p.aiExternal) "เปิดให้ Claude" else "ในเครื่องเท่านั้น"}")
        if (p.hideTitle) add("ซ่อนหัวข้อจาก AI")
      }
      appendLine("- ${meta.joinToString(" · ")}")
      if (p.blocks.isNotEmpty()) {
        val body = PageEditorState(pageId = "", title = "", blocks = p.blocks).toMarkdown(includeTitle = false).trim()
        if (body.isNotEmpty()) {
          appendLine()
          appendLine(body)
        }
      }
      for (a in p.attachments) {
        appendLine("- ไฟล์แนบ: ${a.meta.name} (${a.meta.mime}, ${a.meta.sizeBytes} ไบต์)")
        if (!a.text.isNullOrBlank()) appendLine("\n${a.text}\n")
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

  private fun StringBuilder.externalSection(
    projects: List<ExportExternalProjectRecord>,
    connections: List<ExportExternalConnectionRecord>,
    notes: List<ExportExternalNoteRecord>,
    access: List<ExportExternalAccessRecord>,
  ) {
    if (projects.isNotEmpty()) {
      appendLine("\n## โปรเจกต์ที่แชร์ให้ AI ภายนอก")
      for (p in projects) appendLine("- ${p.name}: หมวด ${p.categories.joinToString(", ")} · สิทธิ์ ${p.access}")
    }
    if (connections.isNotEmpty()) {
      appendLine("\n## การเชื่อมต่อ AI ภายนอก")
      for (c in connections) {
        val state = if (c.revoked) "ยกเลิกแล้ว" else "ใช้งานอยู่"
        appendLine("- ${c.label} (${MemoryFormat.formatUtc(c.createdEpochMs)}) · $state · โปรเจกต์: ${c.projectNames.joinToString(", ")}")
      }
    }
    if (notes.isNotEmpty()) {
      appendLine("\n## โน้ตที่ AI ภายนอกเสนอ (รอการตัดสินใจ)")
      for (n in notes) appendLine("\n### ${MemoryFormat.formatUtc(n.atEpochMs)} (${n.connectionLabel} · ${n.projectName})\n\n${n.text}")
    }
    if (access.isNotEmpty()) {
      appendLine("\n## บันทึกการเข้าถึงของ AI ภายนอก")
      for (a in access) {
        appendLine("- ${MemoryFormat.formatUtc(a.atEpochMs)} · ${a.connectionLabel} · ${a.projectName ?: "-"} · ${a.tool} · ${a.outcome} · ${a.charsSent} ตัวอักษร")
      }
    }
  }

  private fun StringBuilder.routeExamplesSection(examples: List<ExportRouteExampleRecord>) {
    if (examples.isEmpty()) return
    appendLine("\n## ตัวอย่างการเลือกเส้นทางคำถาม")
    for (e in examples) appendLine("\n### ${MemoryFormat.formatUtc(e.atEpochMs)} (${e.route})\n\n${e.question}")
  }
}

private fun GoalKind.thai(): String = when (this) {
  GoalKind.WORK -> "งาน"
  GoalKind.LIFE -> "ชีวิต"
}

private fun GoalStatus.thai(): String = when (this) {
  GoalStatus.ACTIVE -> "กำลังทำ"
  GoalStatus.PARKED -> "เก็บไว้รอบหน้า"
  GoalStatus.DONE -> "เสร็จแล้ว"
}

private fun LifeRate.thai(): String = when (this) {
  LifeRate.GOOD -> "ไปได้ดี"
  LifeRate.OK -> "พอไหว"
  LifeRate.CHECK -> "ต้องดู"
}

private fun PlaceLifeArea.thai(): String = when (this) {
  PlaceLifeArea.HEALTH -> "สุขภาพ"
  PlaceLifeArea.FAMILY -> "ครอบครัว"
  PlaceLifeArea.WORK -> "งาน"
  PlaceLifeArea.FRIENDS -> "เพื่อน"
  PlaceLifeArea.NONE -> "ไม่นับ"
}

private fun ArrivalNudge.thai(): String = when (this) {
  ArrivalNudge.OFF -> "ไม่ทักเมื่อถึง"
  ArrivalNudge.URGENT_TODAY -> "ทักเมื่อถึงถ้ามีงานด่วนวันนี้"
}
