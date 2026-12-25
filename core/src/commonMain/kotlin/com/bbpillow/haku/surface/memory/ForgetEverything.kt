package com.bbpillow.haku.surface.memory

import com.bbpillow.haku.expense.ExpenseRepository
import com.bbpillow.haku.thinking.routing.RoutingStatsRepository
import com.bbpillow.haku.health.HealthRepository
import com.bbpillow.haku.capture.ScreenTimeRepository
import com.bbpillow.haku.capture.DailyStepRepository
import com.bbpillow.haku.action.AuditRepository
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.PlaceRepository
import com.bbpillow.haku.capture.diary.DiaryLedgerRepository
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.network.ConnectionRepository
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.skill.ToolMemoryRepository
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.chat.RouteExampleRepository
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.ProfileRepository
import com.bbpillow.haku.surface.plan.AppointmentImportanceRepository
import com.bbpillow.haku.surface.plan.AppointmentInviteRepository
import com.bbpillow.haku.surface.plan.AppointmentNoteRepository
import com.bbpillow.haku.surface.widget.WidgetConfigRepository
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.thinking.prep.BriefMetricsRepository
import com.bbpillow.haku.thinking.prep.NotificationCueRepository
import com.bbpillow.haku.thinking.prep.SuggestionSnoozeRepository
import com.bbpillow.haku.thinking.summary.EveningSummaryRepository
import com.bbpillow.haku.capture.EventMarkRepository
import com.bbpillow.haku.goal.GoalRepository
import com.bbpillow.haku.job.AiJobRepository
import com.bbpillow.haku.mail.ImportantMailRepository
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.chunk.PageChunkRepository
import com.bbpillow.haku.security.backup.RecoveryCodeRepository

/**
 * "Forget everything" (PDPA s.33). Order matters: capture events go first (tombstoned, so a calendar re-read cannot
 * refill them), then what was generated from them (places, ledger, summaries), then the memory files and index.
 * The onboarding profile keeps its choices (particle, address, model, lock) so the app still works, but the nickname
 * is personal data and is erased; all daily brief switches (morning, afternoon, evening) are turned off and the brief, quiet-hour and muted-kind settings go back to their defaults. The dreams level (reports and Dream's ledger day) goes with memory.deleteAll().
 * The connection log (E3) goes too: its rows say when the user used the app. Pending offers, tasks, and block pages (pages, blocks, categories) are cleared too.
 * The memory is last because it compacts the database file.
 * Runs on the capture thread like every store call.
 */
class ForgetEverything(
  private val events: CaptureEventRepository,
  private val places: PlaceRepository,
  private val ledger: DiaryLedgerRepository,
  private val summaries: EveningSummaryRepository,
  private val memory: MemoryRepository,
  private val profile: ProfileRepository,
  private val connections: ConnectionRepository,
  /** P4.1 action audit log; null only in tests that predate it. */
  private val audit: AuditRepository? = null,
  /** P3.8 saved chats; null only in tests that predate it. */
  private val chats: ChatHistoryStore? = null,
  /** Results fetched from tools: real business data. Null only in tests that predate it. */
  private val toolMemory: ToolMemoryRepository? = null,
  /** Pending appointment offers; null only in tests that predate it. */
  private val offers: PendingOfferRepository? = null,
  /** Tasks; null only in tests that predate it. */
  private val tasks: TaskRepository? = null,
  /** Everything measured or typed since layers 2 and 4: steps, screen time, health, routing counts, money. Null only in older tests. */
  private val steps: DailyStepRepository? = null,
  private val screenTime: ScreenTimeRepository? = null,
  private val health: HealthRepository? = null,
  private val routing: RoutingStatsRepository? = null,
  private val expenses: ExpenseRepository? = null,
  /** User-corrected router examples; null only in older tests. */
  private val routeExamples: RouteExampleRepository? = null,
  /** Goals, life areas, minimums and their hits; null only in older tests. */
  private val goals: GoalRepository? = null,
  /** The user's "done" ticks on calendar activities; null only in older tests. */
  private val eventMarks: EventMarkRepository? = null,
  /** Widget settings: no personal data, but forget-everything resets them too. */
  private val widgets: WidgetConfigRepository? = null,
  /** Outside-AI projects, connections, grants, proposed notes and access log; null only in older tests. */
  private val external: ExternalMemoryRepository? = null,
  /** Block pages, blocks, and categories; null only in older tests. */
  private val pages: PageRepository? = null,
  /** Device backup recovery code; null only in older tests. */
  private val recoveryCode: RecoveryCodeRepository? = null,
  /** Page and attachment chunks, FTS5 index, and chunk vectors; null only in older tests. */
  private val pageChunks: PageChunkRepository? = null,
  /** Staged and surfaced notification work cues; null only in older tests. */
  private val notificationCues: NotificationCueRepository? = null,
  /** Daily brief metrics counters; null only in older tests. */
  private val briefMetrics: BriefMetricsRepository? = null,
  /** Snoozed free-time suggestions; null only in older tests. */
  private val suggestionSnoozes: SuggestionSnoozeRepository? = null,
  /** User-selected importance of device-calendar appointments; null only in older tests. */
  private val appointmentImportance: AppointmentImportanceRepository? = null,
  /** Links between device-calendar appointments and delegated invite tasks; null only in older tests. */
  private val appointmentInvites: AppointmentInviteRepository? = null,
  /** Links between device-calendar appointments and MEETING note pages; null only in older tests. */
  private val appointmentNotes: AppointmentNoteRepository? = null,
  /** Important mails caught from mail notifications; null only in older tests. */
  private val importantMails: ImportantMailRepository? = null,
  /** Work booked for a big AI; null only in older tests. */
  private val aiJobs: AiJobRepository? = null,
) {
  /** Returns how many capture events were erased. */
  fun run(): Int {
    val erased = events.forgetAll()
    places.deleteAll()
    ledger.clear()
    summaries.clear()
    connections.clear()
    audit?.clear()
    chats?.clear()
    toolMemory?.clear()
    offers?.clear()
    tasks?.clear()
    steps?.clear()
    screenTime?.clear()
    health?.clear()
    routing?.clear()
    expenses?.clear()
    routeExamples?.clear()
    goals?.clear()
    eventMarks?.clear()
    widgets?.clear()
    external?.clear()
    pages?.clear()
    pageChunks?.clear()
    recoveryCode?.clear()
    notificationCues?.clear()
    briefMetrics?.clear()
    suggestionSnoozes?.clear()
    appointmentImportance?.clear()
    appointmentInvites?.clear()
    appointmentNotes?.clear()
    importantMails?.clear()
    aiJobs?.clear()
    memory.deleteAll() // last: it ends by compacting the database, which erases the rows every store above just freed
    val p = profile.load()
    val cleared = p.copy(
      style = p.style.copy(nickname = ""),
      morningBriefOn = false,
      afternoonBriefOn = false,
      eveningBriefOn = false,
      briefMaxPerDay = ProfileRecord.DEFAULT_BRIEF_MAX_PER_DAY,
      quietFromMinute = null,
      quietToMinute = null,
      mutedKinds = emptyList(),
      afternoonInviteDismissed = false,
    )
    if (cleared != p) profile.save(cleared)
    return erased
  }
}
