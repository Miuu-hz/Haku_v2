package com.bbpillow.haku.surface.memory

import com.bbpillow.haku.skill.ToolMemoryRepository
import com.bbpillow.haku.surface.onboarding.ProfileRepository
import com.bbpillow.haku.thinking.prep.NotificationCueRepository
import com.bbpillow.haku.action.AuditRepository
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.ArrivalNudge
import com.bbpillow.haku.capture.DailyStepRepository
import com.bbpillow.haku.capture.PlaceRepository
import com.bbpillow.haku.capture.ScreenTimeRepository
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLineKind
import com.bbpillow.haku.expense.ExpenseRepository
import com.bbpillow.haku.health.HealthRepository
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.mail.ImportantMailRepository
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.ExportChatConversationRecord
import com.bbpillow.haku.goal.GoalRepository
import com.bbpillow.haku.goal.HabitDayRecord
import com.bbpillow.haku.goal.HabitPlan
import com.bbpillow.haku.memory.ExportChatMessageRecord
import com.bbpillow.haku.memory.ExportExternalAccessRecord
import com.bbpillow.haku.memory.ExportExternalConnectionRecord
import com.bbpillow.haku.memory.ExportExternalNoteRecord
import com.bbpillow.haku.memory.ExportExternalProjectRecord
import com.bbpillow.haku.memory.ExportGoalRecord
import com.bbpillow.haku.memory.ExportGoalStepRecord
import com.bbpillow.haku.memory.ExportLifeAreaRecord
import com.bbpillow.haku.memory.ExportMinimumRecord
import com.bbpillow.haku.memory.ExportPageRecord
import com.bbpillow.haku.memory.ExportPlaceRecord
import com.bbpillow.haku.memory.ExportRouteExampleRecord
import com.bbpillow.haku.memory.ExportWeeklyReviewRecord
import com.bbpillow.haku.memory.MemoryExport
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.network.ConnectionRepository
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.network.external.PcLinkSlot
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.attachment.AttachmentLimits
import com.bbpillow.haku.page.attachment.attachmentTexts
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.chat.ChatRoute
import com.bbpillow.haku.surface.chat.RouteExampleRepository
import com.bbpillow.haku.surface.note.QuickNote
import com.bbpillow.haku.surface.plan.AppointmentInviteRepository
import com.bbpillow.haku.surface.plan.AppointmentNoteRepository
import com.bbpillow.haku.surface.settings.ModelManagerPresenter
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.thinking.summary.EveningSummaryRepository

/** One remembered fact. [date] is the local short Thai date it was recorded (`23 ก.ย.`). */
data class MemoryFact(val category: String, val id: String, val text: String, val date: String, val provenance: Provenance)

/** One core-memory category with its facts; [title]/[description] are the Thai display names. */
data class MemoryCategoryItem(
  val slug: String,
  val title: String,
  val description: String,
  val count: Int,
  val facts: List<MemoryFact>,
)

/**
 * The categories whose facts (or title) match [query] (case-insensitive), keeping only the matching facts; a blank query
 * returns [categories] unchanged. [MemoryCategoryItem.count] is the number shown, so it follows the filtered facts.
 */
fun filterCategories(categories: List<MemoryCategoryItem>, query: String): List<MemoryCategoryItem> {
  val q = query.trim()
  if (q.isEmpty()) return categories
  return categories.mapNotNull { c ->
    val facts = c.facts.filter { it.text.contains(q, ignoreCase = true) }
    when {
      facts.isNotEmpty() -> c.copy(facts = facts, count = facts.size)
      c.title.contains(q, ignoreCase = true) -> c
      else -> null
    }
  }
}

/** One "always do this" line the user wrote; the chat reads all of them before every answer. */
data class StandingItem(val id: String, val text: String)

/** A line type the diary stopped writing after three deletes. [text] e.g. "ถึงร้านกาแฟ". */
data class StoppedLine(val typeKey: String, val text: String)

/** One night's Dream report: [day] as stored, [title] the Thai date, [text] the Thai report as written by the engine. */
data class DreamReportItem(val day: String, val title: String, val text: String)

/** One row of the connection report (E3): [time] local `29 ต.ค. 14:05`, [received] null when nothing came in. */
data class ConnectionItem(val time: String, val host: String, val purpose: String, val received: String?, val result: String)

/**
 * Everything the Transparency screen draws. [egressToday] = connections today that carried personal data out plus
 * external desktop/AI-chat reads today with charsSent > 0. [connections] = every connection and external read in the
 * last 30 days, newest first, with [connectionsTotal] as one line. [dreamReports] = latest nights first (E4).
 */
data class TransparencyUiState(
  val categories: List<MemoryCategoryItem>,
  val egressToday: Int,
  val dreamReports: List<DreamReportItem> = emptyList(),
  val connections: List<ConnectionItem> = emptyList(),
  val connectionsTotal: String = "",
  val standing: List<StandingItem> = emptyList(),
  val stoppedLines: List<StoppedLine> = emptyList(),
  val pageCount: Int = 0,
  val blockCount: Int = 0,
  val pagesSummary: String = "หน้า $pageCount · บล็อก $blockCount",
)

/** "What Haku remembers about you" (P3.4, assets E1/E2/E3): core memory by category, forget per fact, connections. Stateless. */
class TransparencyPresenter(
  private val memory: MemoryRepository,
  private val forgetAll: ForgetEverything,
  private val connections: ConnectionRepository,
  private val tzOffsetMinutes: Int,
  private val diary: DiaryComposer,
  private val places: PlaceRepository,
  private val tasks: TaskRepository,
  private val chats: ChatHistoryStore? = null,
  private val routeExamples: RouteExampleRepository? = null,
  /** Goals and life areas for the export; null only in older tests. */
  private val goals: GoalRepository? = null,
  /** Outside-AI projects, connections, proposed notes and access log for the export; null only in older tests. */
  private val external: ExternalMemoryRepository? = null,
  /** Block pages for transparency counts and export; null only in older tests. */
  private val pages: PageRepository? = null,
  /** Income/expense records and stored mail for the export; null only in older tests. */
  private val expenses: ExpenseRepository? = null,
  private val importantMails: ImportantMailRepository? = null,
  private val summaries: EveningSummaryRepository? = null,
  private val steps: DailyStepRepository? = null,
  private val screenTime: ScreenTimeRepository? = null,
  private val health: HealthRepository? = null,
  private val offers: PendingOfferRepository? = null,
  private val appointmentInvites: AppointmentInviteRepository? = null,
  private val appointmentNotes: AppointmentNoteRepository? = null,
  private val audit: AuditRepository? = null,
  private val notificationCues: NotificationCueRepository? = null,
  private val toolMemory: ToolMemoryRepository? = null,
  private val profile: ProfileRepository? = null,
  private val nowMs: () -> Long,
) {
  fun load(): TransparencyUiState {
    val now = nowMs()
    val cutoff = now - ConnectionRepository.RETENTION_MS
    val log = connections.since(cutoff)
    val today = localDay(now)
    val personal = log.filter { it.purpose.carriesPersonalData }
    val externalReads = external?.log(Int.MAX_VALUE)
      ?.filter { it.charsSent > 0 && it.atEpochMs >= cutoff }
      .orEmpty()
    val externalLabels = if (externalReads.isEmpty()) {
      emptyMap()
    } else {
      external!!.connections().associate { it.id to it.label }
    }
    val mergedConnections = (
      log.map { it.atEpochMs to item(it) } +
        externalReads.map { it.atEpochMs to externalItem(it, externalLabels) }
      ).sortedByDescending { it.first }.map { it.second }
    val externalTotalPart = if (externalReads.isEmpty()) {
      ""
    } else {
      " · คอมและแชท AI อ่าน ${externalReads.size} ครั้ง"
    }
    return state(
      egressToday = personal.count { localDay(it.atEpochMs) == today } +
        externalReads.count { localDay(it.atEpochMs) == today },
      connections = mergedConnections,
      connectionsTotal = "30 วันล่าสุด ${log.size} ครั้ง · รับเข้า ${bytes(log.sumOf { it.bytesIn ?: 0L })} · " +
        "ข้อมูลส่วนตัวที่ส่งออก ${bytes(personal.sumOf { it.bytesOut ?: 0L })}$externalTotalPart",
    )
  }

  private fun state(egressToday: Int, connections: List<ConnectionItem>, connectionsTotal: String): TransparencyUiState {
    val allPages = pages?.pages(null).orEmpty()
    val pageCount = allPages.size
    val blockCount = if (pages == null) 0 else allPages.sumOf { pages.blocks(it.id).size }
    return TransparencyUiState(
      categories = memory.listCategories().map { c ->
        val facts = memory.readCategory(c.slug).map {
          MemoryFact(c.slug, it.id, it.text, ThaiDateFormat.shortDate(MemoryFormat.dayOf(it.atEpochMs + tzOffsetMinutes * 60_000L)), it.provenance)
        }
        val (title, description) = thaiNames[c.slug] ?: (c.slug to c.description)
        MemoryCategoryItem(c.slug, title, description, facts.size, facts)
      },
      egressToday = egressToday,
      dreamReports = memory.listDreamDays().takeLast(MAX_DREAM_REPORTS).reversed().mapNotNull { d ->
        memory.readDreamReport(d)?.let { DreamReportItem(d, ThaiDateFormat.shortDate(d), it.trim()) }
      },
      connections = connections,
      connectionsTotal = connectionsTotal,
      standing = memory.readStanding().map { StandingItem(it.id, it.text) },
      stoppedLines = stoppedLines(),
      pageCount = pageCount,
      blockCount = blockCount,
      pagesSummary = "หน้า $pageCount · บล็อก $blockCount",
    )
  }

  private fun stoppedLines(): List<StoppedLine> {
    val names = places.list().associate { p -> p.id to (p.label.takeIf { p.confirmed } ?: p.autoName) }
    return diary.suppressedTypes().map { type ->
      val what = type.typeKey.substringAfter(':')
      val text = when (type.typeKey.substringBefore(':')) {
        DiaryLineKind.ARRIVE.name -> "ถึง ${names[what] ?: UNNAMED_PLACE}"
        DiaryLineKind.DEPART.name -> "ออกจาก ${names[what] ?: UNNAMED_PLACE}"
        else -> "นัด “$what”"
      }
      StoppedLine(type.typeKey, text)
    }
  }

  private fun localDay(ms: Long) = MemoryFormat.dayOf(ms + tzOffsetMinutes * 60_000L)

  private fun formatTime(epochMs: Long): String {
    val local = MemoryFormat.formatUtc(epochMs + tzOffsetMinutes * 60_000L)
    return "${ThaiDateFormat.shortDate(local.substring(0, 10))} ${local.substring(11, 16)}"
  }

  private fun item(r: ConnectionRecord): ConnectionItem =
    ConnectionItem(formatTime(r.atEpochMs), r.host, r.purpose.thai, r.bytesIn?.takeIf { it > 0 }?.let(::bytes), r.result)

  private fun externalItem(r: ExternalAccessLogRecord, labels: Map<String, String>): ConnectionItem {
    val host = labels[r.connectionId] ?: PcLinkSlot.byConnectionId(r.connectionId)?.connectionLabel ?: r.connectionId
    return ConnectionItem(formatTime(r.atEpochMs), host, EXTERNAL_READ_PURPOSE, null, "สำเร็จ (${r.charsSent} ตัวอักษร)")
  }

  // formatSize rounds up to 1 MB (model files); a few hundred bytes sent out must not read as a megabyte
  private fun bytes(n: Long) = when {
    n < 1_024L -> "${n.coerceAtLeast(0L)} ไบต์"
    n < 1_048_576L -> "${n / 1_024L} KB"
    else -> ModelManagerPresenter.formatSize(n)
  }

  fun forget(fact: MemoryFact): TransparencyUiState {
    memory.deleteCoreFact(fact.category, fact.id)
    return load()
  }

  /** Forget one whole category (files + index rows). */
  fun forgetCategory(slug: String): TransparencyUiState {
    memory.deleteCategory(slug)
    return load()
  }

  /** Null when [text] is blank: nothing to keep. */
  fun addStanding(text: String): TransparencyUiState? {
    val line = QuickNote.clean(text) ?: return null
    memory.addStanding(NoteInput(line, Provenance.USER_TYPED, nowMs()))
    return load()
  }

  fun deleteStanding(id: String): TransparencyUiState {
    memory.deleteStanding(id)
    return load()
  }

  /** The diary writes this line type again from the next compose on. */
  fun resumeLine(typeKey: String): TransparencyUiState {
    diary.unsuppress(typeKey)
    return load()
  }

  /** Forget everything Haku captured or wrote; the screen must have asked for a strong confirm first. */
  fun forgetEverything(): TransparencyUiState {
    forgetAll.run()
    return load()
  }

  /** All memory as one readable Markdown text. The Android side writes it where the user picks (SAF). User-initiated, not egress. */
  fun exportMarkdown(): String = MemoryExport.markdown(
    memory = memory,
    tasks = tasks.all(),
    proposals = tasks.proposals(),
    chats = exportChats(),
    routeExamples = routeExamples?.list().orEmpty().map { e ->
      ExportRouteExampleRecord(e.question, routeLabel(e.route), e.atEpochMs)
    },
    externalProjects = external?.projects().orEmpty().map { ExportExternalProjectRecord(it.name, it.categories.sorted(), it.access.name) },
    externalConnections = external?.let { e ->
      val names = e.projects().associate { it.id to it.name }
      e.connections().map { c -> ExportExternalConnectionRecord(c.label, c.projectIds.mapNotNull(names::get), c.revoked, c.createdEpochMs) }
    }.orEmpty(),
    externalNotes = external?.let { e ->
      val labels = e.connections().associate { it.id to it.label }
      val names = e.projects().associate { it.id to it.name }
      e.notes().map { ExportExternalNoteRecord(labels[it.connectionId] ?: it.connectionId, names[it.projectId] ?: it.projectId, it.text, it.atEpochMs) }
    }.orEmpty(),
    externalAccess = external?.let { e ->
      val labels = e.connections().associate { it.id to it.label }
      val names = e.projects().associate { it.id to it.name }
      e.log(Int.MAX_VALUE).map {
        ExportExternalAccessRecord(it.atEpochMs, labels[it.connectionId] ?: it.connectionId, it.projectId?.let { p -> names[p] ?: p }, it.tool, it.outcome.name, it.charsSent)
      }
    }.orEmpty(),
    goals = exportGoals(),
    reviews = exportReviews(),
    lifeAreas = exportLifeAreas(),
    // every remembered place by name (user label, else auto name, else unnamed); coordinates stay out
    places = places.list().map { p ->
      val name = p.label?.takeIf { it.isNotBlank() } ?: p.autoName?.takeIf { it.isNotBlank() } ?: UNNAMED_PLACE
      ExportPlaceRecord(name, p.lifeArea, p.arrivalNudge)
    },
    pages = exportPages(),
    mails = importantMails?.all().orEmpty(),
    expenses = expenses?.range(Long.MIN_VALUE, Long.MAX_VALUE).orEmpty(),
    eveningSummaries = summaries?.all().orEmpty(),
    dailySteps = steps?.all().orEmpty(),
    screenTime = screenTime?.all().orEmpty(),
    health = health?.range(MIN_DAY, MAX_DAY).orEmpty(),
    offers = offers?.active(nowMs()).orEmpty(),
    appointmentInvites = appointmentInvites?.all().orEmpty(),
    appointmentNotes = appointmentNotes?.all().orEmpty(),
    audit = audit?.recent(EXPORT_AUDIT_ROWS).orEmpty(),
    connections = connections.since(0L),
    nickname = profile?.load()?.style?.nickname.orEmpty(),
    notificationCues = notificationCues?.recent(nowMs()).orEmpty(),
    toolResults = toolMemory?.all().orEmpty(),
  )

  private fun exportPages(): List<ExportPageRecord> {
    val store = pages ?: return emptyList()
    val categoryById = store.categories().associateBy { it.id }
    return store.pages(null).map { page ->
      val blocks = store.blocks(page.id)
      ExportPageRecord(
        title = page.title,
        categoryPath = categoryPath(page.categoryId, categoryById),
        tags = page.tags,
        aiExternal = page.aiExternal,
        blocks = blocks,
        attachments = attachmentTexts(blocks, store.attachments, AttachmentLimits.MAX_EXTRACTED_CHARS),
        hideTitle = page.hideTitle,
      )
    }
  }

  private fun categoryPath(categoryId: String?, categoryById: Map<String, CategoryRecord>): List<String> {
    if (categoryId == null) return emptyList()
    val names = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    var curId: String? = categoryId
    while (curId != null && seen.add(curId)) {
      val cat = categoryById[curId] ?: break
      names += cat.name
      curId = cat.parentId
    }
    return names.asReversed()
  }

  private fun exportGoals(): List<ExportGoalRecord> {
    val store = goals ?: return emptyList()
    return store.goals().map { g ->
      ExportGoalRecord(
        title = g.title,
        kind = g.kind,
        seasonKey = g.seasonKey,
        startsDay = g.startsDay,
        endsDay = g.endsDay,
        status = g.status,
        reason = g.reason,
        weeklyHours = g.weeklyHours,
        steps = store.steps(g.id).map { ExportGoalStepRecord(it.title, it.doneUtcMs != null, it.dueDay, it.delegateName) },
      )
    }
  }

  private fun exportReviews(): List<ExportWeeklyReviewRecord> =
    goals?.reviews().orEmpty().map { ExportWeeklyReviewRecord(it.weekKey, it.skipped, it.note) }

  private fun exportLifeAreas(): List<ExportLifeAreaRecord> {
    val store = goals ?: return emptyList()
    return store.areas().map { a ->
      ExportLifeAreaRecord(
        name = a.name,
        rate = a.rate,
        minimums = store.minimums(a.id).map { m ->
          val days = store.habitDays(m.id)
          ExportMinimumRecord(
            rule = m.rule,
            perWeek = m.perWeek,
            hitDays = store.hits(m.id).map { if (it.light) "${it.day} (แบบเบา)" else it.day },
            restDays = days.filter { it.plan == HabitPlan.REST }.map { it.day },
            dayPlans = days.filter { it.plan != HabitPlan.REST }.mapNotNull(::dayPlanText),
          )
        },
      )
    }
  }

  /** Null when the row holds no choice (full version at the habit's own time). */
  private fun dayPlanText(d: HabitDayRecord): String? {
    val light = if (d.plan == HabitPlan.LIGHT) "แบบเบา" else null
    val time = d.minute?.takeIf { it in 0..1439 }?.let {
      "${(it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}"
    }
    if (light == null && time == null) return null
    return listOfNotNull(d.day, light, time).joinToString(" ")
  }

  private fun exportChats(): List<ExportChatConversationRecord> {
    val chatStore = chats ?: return emptyList()
    return chatStore.sessions().map { s ->
      ExportChatConversationRecord(
        title = s.title,
        lastAtMs = s.lastAtMs,
        pinned = s.pinned,
        messages = chatStore.turns(s.id).flatMap { t ->
          listOf(
            ExportChatMessageRecord(ROLE_USER, t.question, t.atEpochMs),
            ExportChatMessageRecord(ROLE_ASSISTANT, t.answer, t.atEpochMs),
          )
        },
      )
    }
  }

  private fun routeLabel(route: ChatRoute): String = when (route) {
    ChatRoute.DIARY -> "บันทึกส่วนตัว (DIARY)"
    ChatRoute.GENERAL -> "ความรู้ทั่วไป (GENERAL)"
  }

  private companion object {
    const val MAX_DREAM_REPORTS = 7
    const val EXPORT_AUDIT_ROWS = 10_000
    const val MIN_DAY = "0000-01-01"
    const val MAX_DAY = "9999-12-31"
    const val UNNAMED_PLACE = "สถานที่ที่ยังไม่มีชื่อ"
    const val EXTERNAL_READ_PURPOSE = "อ่านโดยคอมหรือแชท AI"
    const val ROLE_USER = "ผู้ใช้"
    const val ROLE_ASSISTANT = "Haku"

    // the store's descriptions are English prompts for the model; the user reads these
    val thaiNames = mapOf(
      CoreCategories.YOU to ("ตัวคุณ" to "ความชอบและโปรไฟล์"),
      CoreCategories.TOPICS to ("เรื่องที่สนใจ" to "เรื่องที่คุณติดตามหรือใส่ใจ"),
      CoreCategories.AREAS to ("ด้านของชีวิต" to "งาน สุขภาพ ครอบครัว"),
      CoreCategories.PROJECTS to ("โครงการ" to "สิ่งที่คุณกำลังทำอยู่"),
    )
  }
}
