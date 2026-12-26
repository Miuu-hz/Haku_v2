package com.bbpillow.haku

import com.bbpillow.haku.skill.ScriptSkills
import com.bbpillow.haku.platform.script.ScriptActionHandler
import com.bbpillow.haku.platform.script.JsSandboxRunner
import com.bbpillow.haku.expense.ExpenseStore
import com.bbpillow.haku.thinking.context.EmbeddingCategoryPicker
import com.bbpillow.haku.thinking.context.CategoryTier
import com.bbpillow.haku.thinking.TextEmbedder
import com.bbpillow.haku.thinking.routing.RoutingStatsStore
import com.bbpillow.haku.health.HealthDataType
import com.bbpillow.haku.health.HealthStore
import com.bbpillow.haku.capture.ScreenTimeStore
import com.bbpillow.haku.capture.DailyStepStore
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.network.ExternalAiKeyStore
import com.bbpillow.haku.network.ExternalAiConfigStore
import com.bbpillow.haku.platform.signals.StepCounterSnapshot
import com.bbpillow.haku.platform.health.HealthConnectReader
import com.bbpillow.haku.platform.network.KtorExternalAiClient
import com.bbpillow.haku.platform.skill.KtorWikipediaClient
import com.bbpillow.haku.action.ExternalAiArgs
import com.bbpillow.haku.action.ExternalAiActionHandler
import com.bbpillow.haku.action.WikipediaActionHandler
import com.bbpillow.haku.action.SummarizeTextActionHandler
import com.bbpillow.haku.action.FollowUpListActionHandler
import com.bbpillow.haku.action.NotesSearchActionHandler
import com.bbpillow.haku.action.ExpenseAddActionHandler
import com.bbpillow.haku.thinking.device.DeviceActionIds
import com.bbpillow.haku.surface.chat.LastContextHolder
import com.bbpillow.haku.surface.chat.DeviceCommandHandler
import com.bbpillow.haku.skill.SkillStore
import com.bbpillow.haku.agent.AgentFolder
import com.bbpillow.haku.agent.AgentFormat
import com.bbpillow.haku.agent.AgentImport
import com.bbpillow.haku.agent.AgentStore
import com.bbpillow.haku.skill.SkillImportValidator
import com.bbpillow.haku.skill.BuiltInSkills
import com.bbpillow.haku.platform.skill.SkillUrlFetcher
import com.bbpillow.haku.platform.signals.BatteryReader
import com.bbpillow.haku.platform.device.DeviceActionHandlers
import com.bbpillow.haku.platform.action.ActionStopPrefs
import com.bbpillow.haku.action.CheckInActionHandler
import com.bbpillow.haku.action.PermissionLevel
import com.bbpillow.haku.action.ActionResultOutput
import com.bbpillow.haku.action.ActionHandler
import kotlinx.coroutines.CoroutineExceptionHandler
import com.bbpillow.haku.surface.places.PlacesPresenter
import com.bbpillow.haku.surface.memory.TransparencyUiState
import com.bbpillow.haku.platform.signals.CalendarReader
import androidx.core.app.NotificationManagerCompat
import android.content.Context
import com.bbpillow.haku.action.ActionDecision
import com.bbpillow.haku.action.ActionProposalRecord
import com.bbpillow.haku.action.ActionStatus
import com.bbpillow.haku.action.AuditStore
import com.bbpillow.haku.action.CalendarAddArgs
import com.bbpillow.haku.action.DefaultActionGate
import com.bbpillow.haku.action.PendingOfferStore
import com.bbpillow.haku.action.PendingOffers
import com.bbpillow.haku.memory.index.MemoryIndexer
import com.bbpillow.haku.memory.index.RebuildReport
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.surface.note.QuickNoteInput
import com.bbpillow.haku.platform.mcp.KtorMcpClient
import com.bbpillow.haku.platform.mcp.McpActionHandler
import com.bbpillow.haku.platform.signals.CalendarActionHandler
import com.bbpillow.haku.skill.McpKeyStore
import com.bbpillow.haku.skill.McpKeys
import com.bbpillow.haku.skill.McpServerRecord
import com.bbpillow.haku.skill.McpServerStore
import com.bbpillow.haku.skill.SkillActions
import com.bbpillow.haku.skill.SkillRecord
import com.bbpillow.haku.skill.ToolMemory
import com.bbpillow.haku.skill.ToolMemoryStore
import com.bbpillow.haku.skill.ToolSource
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import android.app.ActivityManager
import android.app.Application
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.EventMarkStore
import com.bbpillow.haku.goal.GoalStore
import com.bbpillow.haku.surface.widget.WidgetConfigStore
import com.bbpillow.haku.capture.PlaceGuessOutput
import com.bbpillow.haku.capture.PlaceRecognitionInput
import com.bbpillow.haku.capture.PlaceRecognizer
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryComposeInput
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.capture.stats.Entitlements
import com.bbpillow.haku.capture.stats.Plan
import com.bbpillow.haku.capture.stats.StatsSummarizer
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.thaiSynonyms
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.dream.DreamEngine
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.VectorStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.platform.DataKeys
import com.bbpillow.haku.platform.GeminiNanoAvailability
import com.bbpillow.haku.platform.IcuWordSegmenter
import com.bbpillow.haku.platform.LiteRtTextEmbedder
import com.bbpillow.haku.platform.LlmSettingsPrefs
import com.bbpillow.haku.platform.SharedEngines
import com.bbpillow.haku.platform.voice.MeetingRecorderController
import com.bbpillow.haku.platform.network.A2aTaskController
import com.bbpillow.haku.platform.network.PcConnectController
import com.google.ai.edge.litertlm.Engine
import com.bbpillow.haku.platform.ModelDownloader
import com.bbpillow.haku.platform.ModelImporter
import com.bbpillow.haku.platform.billing.PlayBilling
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.platform.notify.AppointmentOfferNotifier
import com.bbpillow.haku.platform.notify.IntentNotifier
import com.bbpillow.haku.surface.chat.AppointmentCommand
import com.bbpillow.haku.surface.chat.IntentCommand
import com.bbpillow.haku.surface.intent.IntentListPresenter
import com.bbpillow.haku.thinking.intent.IntentFireOutput
import com.bbpillow.haku.thinking.intent.IntentService
import com.bbpillow.haku.surface.chat.ChatPresenter
import com.bbpillow.haku.surface.chat.ChatRoute
import com.bbpillow.haku.surface.chat.EmbeddingRouteClassifier
import com.bbpillow.haku.surface.chat.NowStateBuilder
import com.bbpillow.haku.surface.home.HomeBriefPresenter
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.chat.RouteEmbedOutput
import com.bbpillow.haku.surface.chat.RouteExampleRecord
import com.bbpillow.haku.surface.chat.RouteExampleStore
import com.bbpillow.haku.platform.notify.TaskReminderWorker
import com.bbpillow.haku.platform.backup.BackupManager
import com.bbpillow.haku.security.backup.RecoveryCodeStore
import com.bbpillow.haku.surface.memory.ForgetEverything
import com.bbpillow.haku.surface.memory.TransparencyPresenter
import com.bbpillow.haku.surface.note.NotesPresenter
import com.bbpillow.haku.surface.note.QuickNote
import com.bbpillow.haku.surface.note.WorkspacePresenter
import com.bbpillow.haku.surface.plan.AppointmentImportanceStore
import com.bbpillow.haku.surface.plan.AppointmentInviteStore
import com.bbpillow.haku.surface.plan.AppointmentNoteStore
import com.bbpillow.haku.surface.plan.PlanWeekPresenter
import com.bbpillow.haku.surface.onboarding.ActiveModel
import com.bbpillow.haku.surface.onboarding.ModelChoice
import com.bbpillow.haku.surface.onboarding.ModelKind
import com.bbpillow.haku.surface.onboarding.OnboardingPresenter
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.surface.plus.EntitlementStore
import com.bbpillow.haku.surface.settings.InstalledModelRecord
import com.bbpillow.haku.surface.settings.LlmMetrics
import com.bbpillow.haku.surface.settings.LlmSettingsPresenter
import com.bbpillow.haku.surface.settings.ModelManagerPresenter
import com.bbpillow.haku.surface.tasks.TasksPresenter
import com.bbpillow.haku.surface.timeline.TimelinePresenter
import com.bbpillow.haku.page.CategoryAsk
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageStore
import com.bbpillow.haku.page.attachment.AttachmentStore
import com.bbpillow.haku.page.attachment.OfficeTextExtractors
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.page.chunk.ChunkIndexOutput
import com.bbpillow.haku.page.chunk.PageChunkStore
import com.bbpillow.haku.page.chunk.PageChunkVectorIndexer
import com.bbpillow.haku.platform.PdfTextExtractor
import com.bbpillow.haku.page.TaskPageBridge
import com.bbpillow.haku.task.TaskStore
import com.bbpillow.haku.thinking.ChatBackendInput
import com.bbpillow.haku.thinking.ChatBackendOutput
import com.bbpillow.haku.thinking.ChatBackendPolicy
import com.bbpillow.haku.thinking.GeminiNanoStatus
import com.bbpillow.haku.thinking.LlmDefaults
import com.bbpillow.haku.thinking.LlmSettings
import com.bbpillow.haku.thinking.ModelLoadPolicy
import com.bbpillow.haku.thinking.ModelConfig
import com.bbpillow.haku.thinking.ModelWarmth
import com.bbpillow.haku.thinking.context.SemanticTier
import com.bbpillow.haku.thinking.context.VectorIndexOutput
import com.bbpillow.haku.thinking.context.VectorIndexer
import com.bbpillow.haku.thinking.context.VectorSemanticTier
import com.bbpillow.haku.thinking.prep.BriefMetricsStore
import com.bbpillow.haku.mail.ImportantMailStore
import com.bbpillow.haku.thinking.prep.NotificationCueStore
import com.bbpillow.haku.thinking.prep.ReplyContextResolver
import com.bbpillow.haku.thinking.prep.SuggestionSnoozeStore
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import java.io.File
import java.util.TimeZone
import kotlin.math.ceil
import android.os.Debug
import android.provider.Settings
import android.os.SystemClock
import android.util.Log
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

/** Notification tap target for an A2A PC workspace approval request. */
data class A2aApprovalNavTarget(val taskId: String, val approvalId: String)

/**
 * Manual DI (P3.6): one SQLite connection (CaptureController's, `noBackupFilesDir/haku.db`), the stores over it and the
 * presenters, each built once. Stores and memory files are not thread-safe, so every call goes through [io], which runs
 * on the capture thread. Built in [HakuApplication.onCreate]; nothing opens until the first [io] call.
 * ponytail: tz offset fixed per process (Thailand has no DST); pass it per call if travel across zones matters.
 */
class AppGraph(val app: Application) {
  private val tz = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000

  /** Outlives activities (fold/unfold, backgrounding) so the model download keeps going. */
  val scope = CoroutineScope(
    SupervisorJob() + CoroutineExceptionHandler { _, e -> logFailure("HakuShell", "background work failed", e) }, // one failed job must not take the app down
  )

  /** The tab a notification tap asks for; the shell takes it once it is on screen (so after the app lock). */
  val openTab = MutableStateFlow<Int?>(null)
  /** A widget row tap: the task whose edit page opens, after [openTab] has switched the tab. */
  val openTaskId = MutableStateFlow<String?>(null)
  /** The widget's "ถาม Haku": opens the chat sheet once on screen (after the app lock). */
  val openAsk = MutableStateFlow(false)
  /** Meeting notification tap: opens [MeetingHost] once on screen (after the app lock). */
  val openMeeting = MutableStateFlow(false)
  /** Meeting completion notification tap: opens that meeting page once on screen (after the app lock). */
  val openPageId = MutableStateFlow<String?>(null)
  /** PC-connect notification tap: opens Settings -> เชื่อมคอม once on screen (after the app lock). */
  val openPcConnect = MutableStateFlow(false)
  /** A2A approval notification tap: opens the chat that sent the task and loads that approval once on screen (after the app lock). */
  val openA2aApproval = MutableStateFlow<A2aApprovalNavTarget?>(null)
  /** A2A question tap, or a prompt still waiting on resume: opens the chat that sent the task (it loads the pending item itself). */
  val openA2aScreen = MutableStateFlow(false)
  /** Brief notification tap: opens Chat directly to this saved session id once on screen (after the app lock). */
  val openChatSessionId = MutableStateFlow<Long?>(null)
  /** The main-chat topic that goes with it (PC result tap), null = as the chat opens by itself. */
  val openChatTopicId = MutableStateFlow<Long?>(null)
  /** Bumped after something other than the chat screen wrote to the main chat, so an open chat shows it. */
  val mainChatVersion = MutableStateFlow(0)

  /** On-device meeting recording & transcription controller (foreground service + pending PCM state). */
  val meetingRecorder by lazy { MeetingRecorderController(app) }
  /** E2E-encrypted Phone Link controller for pairing with Haku Desktop. */
  val pcConnect by lazy { PcConnectController(app) }
  /** Second, independent Phone Link: the cloud AI chat (off by default). */
  val aiChatConnect by lazy { PcConnectController(app, com.bbpillow.haku.network.external.PcLinkSlot.AI_CHAT) }

  fun pcLinkController(slot: com.bbpillow.haku.network.external.PcLinkSlot): PcConnectController =
    if (slot.cloud) aiChatConnect else pcConnect
  /** Phone-to-PC A2A task RPC controller (RAM-only). */
  val a2aTasks by lazy {
    A2aTaskController(
      pcConnect = pcConnect,
      preparePageAttachment = { pageId ->
        safeIo { com.bbpillow.haku.network.external.A2aTaskRules.preparePageAttachment(pages, pageId) }
      },
      onCancelApprovalNotification = { approvalId ->
        if (approvalId == null) {
          com.bbpillow.haku.platform.notify.A2aApprovalNotifier.cancelAll(app)
        } else {
          com.bbpillow.haku.platform.notify.A2aApprovalNotifier.cancel(app, approvalId)
        }
      },
      onCancelQuestionNotification = { questionId ->
        if (questionId == null) {
          com.bbpillow.haku.platform.notify.A2aQuestionNotifier.cancelAll(app)
        } else {
          com.bbpillow.haku.platform.notify.A2aQuestionNotifier.cancel(app, questionId)
        }
      },
    ).also { ctrl ->
      pcConnect.addOnUnpairedListener {
        openA2aApproval.value = null
        openA2aScreen.value = false
        pcTasks.cancelAll()
        ctrl.clear()
        com.bbpillow.haku.platform.notify.A2aApprovalNotifier.cancelAll(app)
        com.bbpillow.haku.platform.notify.A2aQuestionNotifier.cancelAll(app)
      }
    }
  }

  /** `@pc` in chat: sends to [a2aTasks] and brings the result back into the chat. */
  val pcTasks by lazy { PcChatTasks(this) }

  /** Jobs booked for a big AI (at most 5): the PC first, an AI chat over MCP when it cannot. */
  val bookedJobs by lazy { BookedJobs(this) }

  /** P4.7: what another app shared; the chat takes it once it is on screen (so after the app lock). */
  val sharedIn = MutableStateFlow<SharedIn?>(null)

  /** Set when the user turned on something that only works through notifications; the shell then asks for them. */
  val needNotifications = MutableStateFlow(false)

  /** P9.4 Haku Plus. Built on first use (not in worker processes that never ask); the file goes through the capture thread. */
  val billing by lazy {
    PlayBilling(app, EntitlementStore(DataKeys.files, app.filesDir.resolve("entitlement.txt").path.toPath()), CaptureController.dispatcher, scope)
  }

  /** Encrypted `.hakubak` backup and staged restore coordinator. */
  val backup by lazy { BackupManager(this) }

  /** What the stats gate asks; follows [PlayBilling.entitlements], so a purchase or an expired grace shows on the next load. */
  val entitlements = object : Entitlements { override val plan: Plan get() = billing.entitlements.value.plan }

  private val modelsDir by lazy { requireNotNull(app.getExternalFilesDir("models")) { "no app-specific storage" } }
  /** Every connection it opens goes into the E3 connection log (Transparency screen). */
  val downloader by lazy { ModelDownloader(app, modelsDir, scope, { isMeteredNetwork(app) }) { record -> io { connections.add(record) } } }
  val importer by lazy { ModelImporter(app, modelsDir, scope) }
  val mcpClient by lazy { KtorMcpClient { record -> io { connections.add(record) } } }

  private val skillFetcher by lazy { SkillUrlFetcher { record -> io { connections.add(record) } } }

  /** A SKILL.md the user picked or pointed at. Throws with a Thai message. */
  suspend fun importSkill(markdown: String) {
    val skill = SkillImportValidator.parseAndValidate(markdown, (BuiltInSkills.ALL + EXTERNAL_AI_SKILL + PC_SKILLS).flatMap { listOf(it.name, it.title) + it.aliases }.toSet(), IMPORTABLE_ACTIONS.keys)
    val needed = IMPORTABLE_ACTIONS.getValue(skill.action)
    require(skill.slots.filter { it.required }.map { it.name }.containsAll(needed)) { "ทักษะนี้ต้องมีช่อง ${needed.joinToString()}" }
    io { skills.put(skill) }
  }

  /** An AGENT.md the user picked (P3.9): a new folder, now selected. Throws with a Thai message. */
  suspend fun importAgent(markdown: String): Pair<AgentFolder, AgentImport> {
    val tools = io { (BuiltInSkills.ALL + EXTERNAL_AI_SKILL + PC_SKILLS + skills.all()).flatMap { listOf(it.name, it.action) }.toSet() } + IMPORTABLE_ACTIONS.keys
    val imported = AgentFormat.import(markdown, tools)
    return io { agents.create(imported.agent).also { agents.select(it.id) } } to imported
  }

  suspend fun importSkillFrom(url: String) = importSkill(withContext(Dispatchers.IO) { skillFetcher.fetch(url, System.currentTimeMillis()) })

  /** What the last chat question sent to the model (E5). RAM only, gone with forget-everything. */
  val lastContext = LastContextHolder()

  /** P4.4 "เปิดไฟฉาย", "ตั้งปลุก 6 โมง": rules only, through the gate. */
  val deviceCommand by lazy { DeviceCommandHandler(actionGate) }

  /** A handler that touches the stores: built and run on the DB thread. */
  private inner class OnDataThread(override val action: String, override val level: PermissionLevel, private val make: Data.() -> ActionHandler) : ActionHandler {
    override suspend fun run(arguments: Map<String, String>): ActionResultOutput =
      withContext(CaptureController.dispatcher) { onCaptureThread().make().run(arguments) }
  }

  private val wikipedia by lazy { KtorWikipediaClient { record -> io { connections.add(record) } } }
  private val externalAi by lazy { KtorExternalAiClient { record -> io { connections.add(record) } } }
  val healthReader by lazy { HealthConnectReader(app) }

  /** P4.8 reads the sealed files, so off the main thread; the call itself must not hold the DB thread for a minute. */
  private inner class ExternalAiOnIo : ActionHandler {
    override val action = ExternalAiArgs.ACTION
    override val level = PermissionLevel.CONFIRM
    override suspend fun run(arguments: Map<String, String>): ActionResultOutput =
      withContext(Dispatchers.IO) { onAi().run(arguments) }
  }

  private fun onAi() = ExternalAiActionHandler(externalAiConfig, externalAiKey, externalAi, System::currentTimeMillis)

  /** Settings, like the MCP keys: sealed, kept apart, untouched by forget-everything. */
  val externalAiConfig by lazy { ExternalAiConfigStore(DataKeys.files, app.filesDir.resolve("external-ai/config").path.toPath()) }
  val externalAiKey by lazy { ExternalAiKeyStore(DataKeys.files, app.filesDir.resolve("external-ai/key").path.toPath()) }

  private fun skillHandlers(): List<ActionHandler> = listOf(
    OnDataThread(DeviceActionIds.CHECK_IN, PermissionLevel.CONFIRM) {
      val now = System.currentTimeMillis()
      CheckInActionHandler(memory, { nowState.build(now).placeName }, { now })
    },
    OnDataThread(ExpenseAddActionHandler.ACTION, PermissionLevel.CONFIRM) {
      ExpenseAddActionHandler(expenses, memory, System::currentTimeMillis, { UUID.randomUUID().toString() }, tz)
    },
    OnDataThread(NotesSearchActionHandler.ACTION, PermissionLevel.AUTO) { NotesSearchActionHandler(memory, searchIndex, System::currentTimeMillis, tz, pageContext) },
    OnDataThread(FollowUpListActionHandler.ACTION, PermissionLevel.AUTO) { FollowUpListActionHandler(tasks, pendingOffers, memory, System::currentTimeMillis, tz) },
    SummarizeTextActionHandler(summarizer = { text -> summarizeShared(this, text) }),
    WikipediaActionHandler(wikipedia),
    ExternalAiOnIo(),
    ScriptActionHandler(JsSandboxRunner(app)) { ScriptSkills.scriptFor(it) },
  )

  /** P2.4 one sensor reading, at the moments Haku is awake anyway. Only with the steps consent: the movement permission was asked for without counting. */
  suspend fun recordSteps() {
    if (safeIo { HealthDataType.STEPS in health.consent() } != true) return
    val raw = StepCounterSnapshot.readOnce(app) ?: return
    val now = System.currentTimeMillis()
    safeIo { if (HealthDataType.STEPS in health.consent()) dailySteps.recordReading(today(now), dayStartUtcMs(now), now, raw, Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0).toLong()) }
  }

  /** P2.9 only the types the user switched on, only while the app is open (no background health permission). */
  suspend fun syncHealth() {
    val now = System.currentTimeMillis()
    val from = today(now - HEALTH_DAYS * 86_400_000L)
    val types = tidyHealth(now)
    if (types.isEmpty()) return
    val days = withContext(Dispatchers.IO) { healthReader.readDays(types, from, today(now), tz) }
    safeIo { days.forEach(health::upsert) } // upsert drops any type switched off meanwhile
  }

  /**
   * PDPA: a permission taken back in Health Connect is a withdrawal here, and nothing is kept past [HEALTH_DAYS]. Runs at night
   * and before anything health is read, so it does not wait for a screen to be opened. Returns the types still consented.
   */
  suspend fun tidyHealth(now: Long = System.currentTimeMillis()): Set<HealthDataType> {
    val consented = safeIo { health.consent() }.orEmpty()
    if (consented.isEmpty()) return emptySet() // switching a type off already deleted it
    val granted = withContext(Dispatchers.IO) { healthReader.grantedTypes() }
    return safeIo {
      if (granted != null) (consented - granted).forEach { setHealthConsent(it, false) }
      val from = today(now - HEALTH_DAYS * 86_400_000L)
      health.prune(from)
      dailySteps.prune(from)
      health.consent()
    }.orEmpty()
  }

  /** The stores and presenters. Touch only inside [io]: their constructors create tables. */
  inner class Data {
    private val db = CaptureController.connection(app)
    init {
      DataKeys.sealLegacyFiles(app) // D11: any pre-D11 plaintext files, once, before the stores below read them
      com.bbpillow.haku.platform.notify.HabitReminderWorker.sync(app, androidx.work.ExistingWorkPolicy.KEEP)
    }

    val profile = ProfileStore(DataKeys.files, app.filesDir.resolve("profile.txt").path.toPath())
    /** Device backup recovery code (sealed in noBackupFilesDir; excluded from backups, cleared by ForgetEverything). */
    val recoveryCode = RecoveryCodeStore(DataKeys.files, app.noBackupFilesDir.resolve("backup.code").path.toPath())
    /** MCP servers are settings (D11 encrypted), not personal memory: untouched by ForgetEverything. */
    val mcpServers = McpServerStore(DataKeys.files, app.filesDir.resolve("mcp").path.toPath())
    /** Keys servers ask for: sealed like the server list, and like it not personal memory, so forget-everything leaves them. */
    val mcpKeys = McpKeyStore(DataKeys.files, app.filesDir.resolve("mcp-keys").path.toPath())
    /** Skills the user imported: settings, like the MCP servers. */
    val skills = SkillStore(DataKeys.files, app.filesDir.resolve("skills").path.toPath())
    /** Agent folders (P3.9 AGENT.md): settings like skills. */
    val agents = AgentStore(DataKeys.files, app.filesDir.resolve("agents").path.toPath())
    val events = CaptureEventStore(db)
    val places = PlaceStore(db)
    private val pipeline = TextPipeline(IcuWordSegmenter())
    private val index = SearchIndexStore(db, pipeline, thaiSynonyms)
    val searchIndex: SearchRepository get() = index
    /** ชิ้น ค embeddings: same no-backup DB as the FTS index, deleted with each line and by forget-everything. */
    val vectors = VectorStore(db)
    val memory = IndexedMemoryRepository(MemoryStore(DataKeys.files, app.filesDir.resolve("memory").path.toPath()), index, vectors)
    val ledger = DiaryLedgerStore(db)
    /** E3: connections the app opened, 30 days. ponytail: Play Billing is IPC to the Play Store app, which connects for us, so not logged. */
    val connections = ConnectionStore(db)
    /** P4.1 who asked for which action and what happened (90 days), shown on the audit screen. */
    val audit = AuditStore(db)
    /** P3.8 saved chats: 7 days unless pinned, gone with forget-everything. */
    val chatHistory = ChatHistoryStore(db)
    /** Results of read-only tools the user confirmed: 30 days, gone with their service and with forget-everything. */
    val toolMemory = ToolMemoryStore(db)
    /** Appointments found in notifications, waiting for a tap: title, times and app name only, gone once decided or over. */
    val pendingOffers = PendingOfferStore(db)
    /** Staged and surfaced notification work cues (chat/mail), purged on expiry and cleared by forget-everything. */
    val notificationCues = NotificationCueStore(db)
    /** Important mails caught from allowed mail notifications (up to 50 rows / 7 days), cleared by forget-everything. */
    val importantMails = ImportantMailStore(db)
    /** Aggregate counters per brief kind (no text, no timestamps), cleared by forget-everything. */
    val briefMetrics = BriefMetricsStore(db)
    /** Snoozed free-time task suggestions, cleared by forget-everything. */
    val suggestionSnoozes = SuggestionSnoozeStore(db)
    /** User-selected importance of phone-calendar appointments, cleared by forget-everything. */
    val appointmentImportance = AppointmentImportanceStore(db)
    /** Links between phone-calendar appointments and delegated invite tasks, cleared by forget-everything. */
    val appointmentInvites = AppointmentInviteStore(db)
    /** Links between phone-calendar appointments and MEETING note pages, cleared by forget-everything. */
    val appointmentNotes = AppointmentNoteStore(db)
    /** P3.7 the user's tasks: done ones go after 30 days, all of them with forget-everything. */
    val tasks = TaskStore(db)
    /** M2 page attachments: sealed files in app-private storage (never external), PDF text via PdfBox, DOCX/XLSX/TXT via core. */
    val pages = PageStore(
      db,
      AttachmentStore(
        DataKeys.files,
        app.filesDir.resolve("attachments").path.toPath(),
        { UUID.randomUUID().toString() },
        OfficeTextExtractors.defaults(listOf(PdfTextExtractor(app))),
      ),
    )
    val pageChunks = PageChunkStore(db, pipeline, thaiSynonyms)
    val pageIndexer = PageIndexer(pages, index, vectors, pageChunks, tasks, tz)
    val pageContext = PageContextSource(pages)
    val categoryAsk = CategoryAsk(pages, index, pipeline, tasks, pageChunks)
    val overviewAsk = com.bbpillow.haku.page.OverviewAsk(pages)
    val routedAsk = com.bbpillow.haku.page.RoutedCategoryAsk(categoryAsk, overviewAsk)
    val taskPages = TaskPageBridge(tasks, pages, tz, System::currentTimeMillis) { UUID.randomUUID().toString() }
    val dailySteps = DailyStepStore(db)
    /** Category totals only; stays empty until the user gives usage access, which the release manifest does not ask for yet. */
    val screenTime = ScreenTimeStore(db)
    /** PDPA s.26: per-type consent and what was read under it. */
    val health = HealthStore(db)
    val routingStats = RoutingStatsStore(db)
    val routeExamples = RouteExampleStore(db)
    /** X0: projects shared with outside AIs, their grants, proposed notes and access log. */
    val externalMemory = com.bbpillow.haku.network.external.ExternalMemoryStore(db)
    val externalRag = com.bbpillow.haku.network.external.ExternalRagSource(pages, index, pipeline, pageChunks, tasks, tzOffsetMinutes = tz)
    val externalNoteAcceptor = com.bbpillow.haku.network.external.ExternalNoteAcceptor(
      externalMemory,
      pages,
      pageIndexer,
      System::currentTimeMillis,
    )
    /** X1: the one door for outside AIs; the local MCP server calls it on the [io] thread. */
    /** Jobs the user booked for a big AI; gone with forget-everything. */
    val aiJobs = com.bbpillow.haku.job.AiJobStore(db)
    val externalGateway = com.bbpillow.haku.network.external.ExternalMemoryGateway(
      externalMemory,
      com.bbpillow.haku.network.external.CoreMemorySource(memory, index, pages, tzOffsetMinutes = tz),
      System::currentTimeMillis,
      rag = externalRag,
      tzOffsetMinutes = tz,
      onConsentRequested = { p ->
        externalDataVersion.update { it + 1 }
        com.bbpillow.haku.platform.notify.ExternalConsentNotifier(app).show(p)
      },
      onProposalSaved = { note ->
        externalDataVersion.update { it + 1 }
        com.bbpillow.haku.platform.notify.ExternalConsentNotifier(app).showProposalNotice(
          fromAiChat = com.bbpillow.haku.network.external.PcLinkSlot.byConnectionId(note.connectionId)?.cloud == true,
        )
      },
      pageEditor = com.bbpillow.haku.network.external.ExternalPageEditor(pages, pageIndexer) { UUID.randomUUID().toString() },
      onPageEdited = { id -> externalPageEdits.tryEmit(id) },
      jobs = aiJobs,
      onJobDone = { job, text -> bookedJobs.saveResult(this, job, text) },
    )
    val aiJobMemory = com.bbpillow.haku.job.AiJobMemory(externalRag)
    val expenses = ExpenseStore(db)
    /** Goals, life areas and minimums (the user's own answers): gone with forget-everything. */
    val goals = GoalStore(db)
    /** "Done" ticks on calendar activities, kept 30 days. */
    val eventMarks = EventMarkStore(db)
    /** Home-screen widget settings: no personal data, reset by forget-everything. */
    val widgetConfigs = WidgetConfigStore(db)
    val tasksPresenter = TasksPresenter(tasks, tz, System::currentTimeMillis, { UUID.randomUUID().toString() }, events, aiJobs)

    /** The enabled-or-not tool a call names, from the servers as stored now. */
    fun mcpTool(service: String, tool: String): SkillRecord? =
      mcpServers.all().firstOrNull { it.host.equals(service, ignoreCase = true) }?.tools?.firstOrNull { it.name == tool }

    val diary = DiaryComposer(events, places, memory, ledger)
    /** P2.7 evening summaries, one file per local day (written by NightlyWorker, read by Home). */
    val summaries = EveningSummaryStore(DataKeys.files, app.filesDir.resolve("summaries").path.toPath())
    val home = HomeBriefPresenter(diary, events, places, tz, summaries, StatsSummarizer(entitlements), pendingOffers, tasks, goals, aiJobs)
    val notes = NotesPresenter(diary, tz, tasks, events)
    val workspace = WorkspacePresenter(pages, diary, tz, tasks, events, goals, newId = { UUID.randomUUID().toString() })
    val planWeek = PlanWeekPresenter(events, tasks, pendingOffers, tz, suggestionSnoozes, goals, appointmentImportance, aiJobs, ::readLookaheadCalendar)
    val placeNames = PlacesPresenter(places, events, diary, tz)
    /** P5.3 standing intentions (INTENTIONS.md): chat adds them, capture and typed notes fire them. */
    val intents = IntentService(memory, places, pipeline)
    val intentCommand = IntentCommand(intents, isStopped = { actionGate.stopped.value })
    val appointmentCommand = AppointmentCommand()
    val intentList = IntentListPresenter(intents, tz, System::currentTimeMillis)
    /** A line the user types (timeline edit, quick note) is a new note: it can set an intention off. */
    private val notesWatched = object : MemoryRepository by memory {
      override fun appendDaily(input: DailyEventInput) = memory.appendDaily(input).also {
        if (input.provenance == Provenance.USER_TYPED) fireIntents { intents.onNote(input.text, System.currentTimeMillis()) }
      }
    }
    val timeline = TimelinePresenter(diary, notesWatched, summaries, tz) { CaptureController.isEnabled(app) }
    /** P3.5 widget / lock-screen / notification-reply notes (write-only). */
    val quickNote = QuickNote(notesWatched, tz) // notesWatched: P5.3 a quick note can fire an intention
    val transparency = TransparencyPresenter(
      memory,
      ForgetEverything(events, places, ledger, summaries, memory, profile, connections, audit, chatHistory, toolMemory, pendingOffers, tasks, dailySteps, screenTime, health, routingStats, expenses, routeExamples, goals, eventMarks, widgetConfigs, externalMemory, pages, recoveryCode, pageChunks = pageChunks, notificationCues = notificationCues, briefMetrics = briefMetrics, suggestionSnoozes = suggestionSnoozes, appointmentImportance = appointmentImportance, appointmentInvites = appointmentInvites, appointmentNotes = appointmentNotes, importantMails = importantMails, aiJobs = aiJobs),
      connections, tz,
      diary, places, tasks, chatHistory, routeExamples, goals, externalMemory, pages, expenses, importantMails,
      summaries = summaries, steps = dailySteps, screenTime = screenTime, health = health, offers = pendingOffers,
      appointmentInvites = appointmentInvites, appointmentNotes = appointmentNotes, audit = audit, notificationCues = notificationCues,
      toolMemory = toolMemory, profile = profile, nowMs = System::currentTimeMillis,
    )
    val onboarding = OnboardingPresenter(profile, places)
    val modelManager = ModelManagerPresenter(profile)
    /** P3.3: retrieval runs here (DB thread); the model part of [ChatPresenter.answer] runs outside [io]. */
    val nowState = NowStateBuilder(events, places, tz, battery = { BatteryReader.read(app) })
    private val replyResolver = ReplyContextResolver(chatHistory, tz, tasks, intents, pendingOffers, events)
    val chat = ChatPresenter(memory, index, pipeline, tz, thaiSynonyms, nowState = nowState::build, replyResolver = replyResolver::resolve)

    /** Today's and tomorrow's appointments as the phone calendar has them now; a failure leaves the last read in place. */
    fun syncCalendar(nowUtcMs: Long) {
      runCatching { CaptureController.refreshCalendar(app, nowUtcMs) }
        .onFailure { Log.e("HakuShell", "calendar read failed: ${it::class.simpleName}") }
    }

    /** Posts what [check] fired. A failure here never breaks capture or the note write that triggered it. */
    fun fireIntents(check: () -> List<IntentFireOutput>) {
      if (!IntentNotifier.canPost(app)) return // the intention stays waiting instead of being spent unseen
      try {
        check().forEach { IntentNotifier.post(app, it) }
      } catch (e: Exception) {
        Log.e("HakuIntent", "intent check failed: ${e::class.simpleName}")
      }
    }

    /**
     * Writes the rule-based diary for a local day before a screen reads it. Idempotent (ledger), so calling it on
     * every open is safe. Also run while charging by NightlyWorker, so the diary exists even when nobody opens the app.
     */
    fun compose(day: String) {
      diary.compose(DiaryComposeInput(day, tz, profile.load().style))
    }

    private var recentComposedAtMs = 0L

    /**
     * Chat: yesterday and today composed before retrieval reads them (as Home does). Each compose renders a whole day, so
     * at most once per [RECENT_COMPOSE_MS]. ponytail: a stay that ended inside that window shows up a few minutes late.
     */
    fun composeRecent(nowUtcMs: Long) {
      if (nowUtcMs - recentComposedAtMs in 0 until RECENT_COMPOSE_MS) return
      // a composer failure must not cost the answer: retrieval then reads what is already written
      runCatching {
        compose(today(nowUtcMs - DAY_MS))
        compose(today(nowUtcMs))
        recentComposedAtMs = nowUtcMs
      }.onFailure { Log.e("HakuShell", "chat-time compose failed: ${it::class.simpleName}") }
    }

    /**
     * haku.db recreated (cleared, restored) while `filesDir/memory` survived: the FTS index would stay empty forever.
     * Null when nothing to do. ponytail: only the empty-index case; a partial desync needs a file-vs-index diff.
     */
    fun rebuildIndexIfEmpty(): RebuildReport? {
      val indexEmpty = index.count() == 0
      val chunksEmpty = pageChunks.count() == 0
      if (!indexEmpty && !chunksEmpty) return null
      val report = if (indexEmpty && (memory.listDays().isNotEmpty() || memory.listCategories().isNotEmpty())) {
        MemoryIndexer(memory, index).rebuild()
      } else {
        null
      }
      if (pages.pages(null).isNotEmpty()) pageIndexer.reindexAll()
      return report
    }

    /**
     * A fresh engine per run on purpose: it caches Dream's ledger at construction, and forget-everything must not be
     * undone by a stale copy written back.
     */
    fun dreamEngine() = DreamEngine(memory, TextPipeline(IcuWordSegmenter()))

    fun vectorIndexer() = VectorIndexer(memory, vectors, EMBED_MODEL_ID)

    fun pageChunkVectorIndexer() = PageChunkVectorIndexer(pages, pageChunks, EMBED_MODEL_ID)

    /** PDPA s.26/s.19: switching a type off deletes what was kept of it, the phone's own step counts included. */
    fun setHealthConsent(type: HealthDataType, on: Boolean) {
      health.setConsent(type, on)
      if (type == HealthDataType.STEPS && !on) dailySteps.clear()
    }

    /** B7: recognize the last two weeks of stays, keep the places, and return one unconfirmed home/work guess. */
    fun firstPlaceGuess(nowUtcMs: Long): PlaceGuessOutput? {
      val stays = events.query(CaptureQueryInput(nowUtcMs - GUESS_WINDOW_MS, nowUtcMs))
      val recognized = PlaceRecognizer.recognize(PlaceRecognitionInput(PlaceRecognizer.pairDwells(stays), places.list(), tz))
      places.addNew(recognized.places)
      return recognized.guesses.firstOrNull()
    }
  }

  private val data by lazy { Data() }

  private val actionStop by lazy { ActionStopPrefs(app) }

  /** P4.1 the one road for actions (chat card, chat notifications, model tools). Audit lines go to the DB thread. */
  val actionGate by lazy {
    DefaultActionGate(
      handlers = listOf(
        CalendarActionHandler(app),
        McpActionHandler({ host -> io { mcpServers.all().firstOrNull { it.host.equals(host, ignoreCase = true) }?.url } }, mcpClient) { url -> io { mcpKeys.find(url) } },
      ) + skillHandlers() + pcTasks.handler() + DeviceActionHandlers.all(app),
      onAudit = { record -> scope.launch { io { audit.append(record) } } },
      clock = System::currentTimeMillis,
      newId = { UUID.randomUUID().toString() },
      initiallyStopped = actionStop.isStopped(),
      onStoppedChange = actionStop::setStopped,
      isAutoAllowed = { r ->
        r.action == SkillActions.MCP_ACTION &&
          io { mcpServers.isToolAlwaysAllowed(r.arguments[SkillActions.KEY_SERVER].orEmpty(), r.arguments[SkillActions.KEY_TOOL].orEmpty()) }
      },
    )
  }

  /**
   * Every confirm goes through here (chat card, heads-up offer, model tool card): a `calendar.add` that ran also gets its
   * diary line "นัด …", so the appointment reaches memory whichever road it came by.
   */
  suspend fun confirmAction(id: String, biometricPassed: Boolean = false): ActionProposalRecord? = actionGate.confirm(id, biometricPassed)?.also { record ->
    if (record.status != ActionStatus.DONE) return@also
    rememberToolResult(record)
    val appointment = CalendarAddArgs.toProposal(record) ?: return@also // not a calendar.add
    val note = "นัด ${appointment.title} ${appointment.dayLabel} ${appointment.timeLabel}"
    safeIo { syncCalendar(System.currentTimeMillis()) } // so Home and the plan show it at once
    if (safeIo { quickNote.save(QuickNoteInput(note, System.currentTimeMillis())) } != null) HakuWidget.refresh(app)
  }

  /** Goes up whenever a kept offer changes, so an open Home screen reloads. */
  val offersVersion = MutableStateFlow(0)
  /** Goes up whenever important mails change, so an open Home screen reloads. */
  val mailsVersion = MutableStateFlow(0)
  /** Goes up whenever external-AI consent requests or access logs change, so an open "เชื่อมคอม" screen reloads. */
  val externalDataVersion = MutableStateFlow(0)
  /** Emits page ids modified outside the phone editor so an open [PageHost] reloads and merges. */
  val externalPageEdits = MutableSharedFlow<String>(extraBufferCapacity = 16)

  /** One decision at a time: a double tap after the process died must not submit the same appointment twice. */
  private val offerLock = Mutex()
  /** Serializes accept/reject on pending PC-proposed notes across double taps. */
  private val proposalLock = Mutex()

  suspend fun acceptExternalProposal(noteId: String): com.bbpillow.haku.network.external.ExternalProposalAcceptOutput? =
    proposalLock.withLock { safeIo { externalNoteAcceptor.accept(noteId) } }

  suspend fun rejectExternalProposal(noteId: String): Boolean =
    proposalLock.withLock { safeIo { externalNoteAcceptor.reject(noteId) } ?: false }

  /** Keeps an offer so the Home card and the heads-up buttons still work after the process dies. */
  suspend fun keepOffer(proposal: ActionProposalRecord, appName: String?) {
    safeIo { PendingOffers.of(proposal, appName, System.currentTimeMillis())?.let(pendingOffers::put) }
    offersVersion.update { it + 1 }
  }

  /**
   * The user's tap on [เพิ่ม], from Home or the heads-up. A proposal the gate no longer holds is submitted again from the
   * kept row, so only this tap can write to the calendar. Null = expired, or the gate refused (stopped, rate limit).
   */
  suspend fun confirmOffer(id: String): ActionProposalRecord? = offerLock.withLock {
    val offer = safeIo { pendingOffers.find(id) }
    val known = confirmAction(id)
    val record = if (offer != null && (known == null || known.status == ActionStatus.DISMISSED)) {
      (actionGate.submit(PendingOffers.toRequest(offer)) as? ActionDecision.AwaitingUser)?.let { confirmAction(it.proposal.id) }
    } else {
      known
    }
    if (record?.status == ActionStatus.DONE) {
      offer?.dedupeKey?.takeIf { it.startsWith(SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX) }
        ?.removePrefix(SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX)
        ?.let { key -> safeIo { suggestionSnoozes.snooze(key, offer.endUtcMs) } }
      forgetOffer(id)
    }
    record
  }

  /** The page the user just deleted, in RAM for 10 s so "ยกเลิก" works; never persisted (PDPA). */
  val deletedPages = com.bbpillow.haku.page.DeletedPageHolder()

  /** Attachments being added right now (file saved, block not yet in the DB): a purge must wait for them. */
  val attachmentsInFlight = java.util.concurrent.atomic.AtomicInteger(0)
  private val startPurgeDone = java.util.concurrent.atomic.AtomicBoolean(false)

  /**
   * Removes attachment files no page references any more. Skipped while a page delete is still undoable
   * (the check runs on the DB thread, in the same turn as the delete + hold) or while an attachment is being added.
   */
  suspend fun purgeAttachments() {
    safeIo {
      if (attachmentsInFlight.get() == 0 && deletedPages.peekFresh(System.currentTimeMillis()) == null) {
        pages.purgeOrphanAttachments()
        val live = pages.pages(null).associate { p ->
          p.id to pages.blocks(p.id).mapNotNull { it.attachmentMeta()?.attachmentId }.toSet()
        }
        pageChunks.purgeOrphans(live.keys, live)
      }
    }
  }

  /** Once per process, after unlock: leftovers of deleted pages and removed blocks from earlier runs. */
  suspend fun purgeAttachmentsAtStart() {
    if (startPurgeDone.compareAndSet(false, true)) purgeAttachments()
  }

  private val pageReindexLock = Any()
  private val pageReindexJobs = mutableMapOf<String, Job>()

  /** Debounces reindexing of [pageId] on the DB thread so typing bursts do not hammer FTS5. */
  fun schedulePageReindex(pageId: String) {
    synchronized(pageReindexLock) {
      pageReindexJobs.remove(pageId)?.cancel()
      pageReindexJobs[pageId] = scope.launch {
        try {
          delay(PAGE_REINDEX_DEBOUNCE_MS)
          safeIo { pageIndexer.reindex(pageId) }
        } finally {
          val self = coroutineContext[Job]
          synchronized(pageReindexLock) {
            if (pageReindexJobs[pageId] === self) pageReindexJobs.remove(pageId)
          }
        }
      }
    }
  }

  /** Drops [pageId] from the page search index and vector store on page deletion. */
  suspend fun removePageIndex(pageId: String) {
    synchronized(pageReindexLock) { pageReindexJobs.remove(pageId)?.cancel() }
    safeIo { pageIndexer.remove(pageId) }
  }

  /**
   * Forget everything, beyond the stores: cards in RAM, notifications still on screen and the widget show the same data.
   * Null = it did not finish; asking again goes on from there.
   */
  suspend fun forgetEverything(): TransparencyUiState? {
    synchronized(pageReindexLock) {
      pageReindexJobs.values.forEach { it.cancel() }
      pageReindexJobs.clear()
    }
    deletedPages.clear() // an undo must not bring a page back after "forget everything"
    CaptureController.stop(app) // first: nothing new may be recorded while the stores empty; the user turns it on again in settings
    com.bbpillow.haku.platform.NotificationAppsPrefs(app).clear() // the listener asks this on every notification
    meetingRecorder.purgeAllForForget()
    pcConnect.forgetAll()
    aiChatConnect.forgetAll()
    openA2aApproval.value = null
    openA2aScreen.value = false
    pcTasks.cancelAll()
    a2aTasks.clear()
    com.bbpillow.haku.platform.notify.A2aApprovalNotifier.cancelAll(app)
    com.bbpillow.haku.platform.notify.A2aQuestionNotifier.cancelAll(app)
    val state = safeIo { transparency.forgetEverything() } ?: return null
    actionGate.clear()
    lastContext.clear()
    clearRouteCache(all = false)
    com.bbpillow.haku.platform.notify.BriefNotifier.cancelAll(app)
    com.bbpillow.haku.platform.notify.BriefWorker.clearPrefs(app)
    safeIo { profile.load() }?.let { com.bbpillow.haku.platform.notify.BriefWorker.sync(app, it) } // briefs are off now: cancels the pending runs
    withContext(Dispatchers.IO) { com.bbpillow.haku.platform.AttachmentSharer.cleanupStale(app) }
    NotificationManagerCompat.from(app).cancelAll() // includes the "task-reminders" channel
    TaskReminderWorker.sync(app) // tasks are gone: cancels the pending reminder run
    com.bbpillow.haku.platform.notify.HabitReminderWorker.clearAndCancel(app)
    offersVersion.update { it + 1 }
    mailsVersion.update { it + 1 }
    externalDataVersion.update { it + 1 }
    HakuWidget.refresh(app)
    return state
  }

  /** The user's tap on [ไม่ใช่], from Home or the heads-up. */
  suspend fun dismissOffer(id: String) = offerLock.withLock {
    val offer = safeIo { pendingOffers.find(id) }
    offer?.dedupeKey?.takeIf { it.startsWith(SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX) }
      ?.removePrefix(SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX)
      ?.let { key ->
        val until = System.currentTimeMillis() + SuggestionSnoozeStore.DEFAULT_SNOOZE_MS
        safeIo { suggestionSnoozes.snooze(key, until) }
      }
    actionGate.dismiss(id)
    forgetOffer(id)
  }

  private suspend fun forgetOffer(id: String) {
    safeIo { pendingOffers.delete(id) }
    offersVersion.update { it + 1 }
    AppointmentOfferNotifier.cancel(app, id)
  }

  /**
   * Connects with [apiKey], then keeps the server and its key. Throws with a Thai message; it never holds the key.
   * Adding the same service again may mean another account, so what it returned before goes.
   * With a new key, the tools that were on and are unchanged stay on; "always allow" never carries over.
   */
  suspend fun addMcpServer(url: String, apiKey: String?): McpServerRecord {
    require(!McpKeys.urlHoldsSecret(url)) { "อย่าใส่กุญแจใน URL ให้ใส่ในช่องกุญแจแทน" }
    require(apiKey == null || McpKeys.isUsable(apiKey)) { "กุญแจมีอักขระที่ใช้ไม่ได้" }
    val described = withContext(Dispatchers.IO) { mcpClient.describe(url, System.currentTimeMillis(), apiKey) }
    // ponytail: tools, kept results and the gate card all name a service by host, so two on one host would mix their data.
    // Refused, not supported: address them by url if one person ever needs two.
    require(io { mcpServers.all().none { it.url != described.url && it.host.equals(described.host, ignoreCase = true) } }) {
      "มีบริการอื่นจากโฮสต์นี้อยู่แล้ว ลบบริการนั้นก่อนจึงเพิ่มได้"
    }
    io {
      val before = mcpServers.all().firstOrNull { it.url == described.url }
      toolMemory.deleteService(described.host)
      mcpServers.upsert(described) // first: it turns every tool off, so a failure below leaves them off
      if (apiKey != null) mcpKeys.put(described.url, apiKey) else mcpKeys.remove(described.url)
      if (apiKey != null && before != null) {
        val after = mcpServers.all().first { it.url == described.url }
        McpServerStore.toolsStillEnabled(before, after).forEach { mcpServers.setToolEnabled(described.url, it, true) }
      }
    }
    return described
  }

  /** The server, its key and what it returned all go together. */
  suspend fun removeMcpServer(url: String) = io {
    mcpServers.all().firstOrNull { it.url == url }?.let { toolMemory.deleteService(it.host) }
    mcpKeys.remove(url)
    mcpServers.remove(url)
  }

  suspend fun rememberToolResult(record: ActionProposalRecord) {
    val request = record.request
    if (request.action != SkillActions.MCP_ACTION) return
    val text = record.message ?: return
    safeIo {
      mcpTool(request.arguments[SkillActions.KEY_SERVER].orEmpty(), request.arguments[SkillActions.KEY_TOOL].orEmpty())
        ?.let { ToolMemory.remember(it, request, text, toolMemory, System.currentTimeMillis(), tz) }
    }
  }

  /** The chip for a call that just ran, when its result was kept. A tool that may change something has none. */
  suspend fun toolSourceAfterRun(record: ActionProposalRecord): ToolSource? = safeIo {
    ToolMemory.keyOf(record.request)?.let(toolMemory::find)
      ?.takeIf { it.fetchedUtcMs >= record.createdUtcMs }
      ?.let { ToolMemory.sourceOf(it, fromMemory = false) }
  }

  /** Runs [block] on the DB thread, one at a time with capture. */
  suspend fun <T> io(block: Data.() -> T): T = withContext(CaptureController.dispatcher) { data.block() }

  /** Blocking variant for code already on the capture thread (debug receiver). */
  fun onCaptureThread(): Data = data

  val tzOffsetMinutes: Int get() = tz

  fun dayStartUtcMs(nowUtcMs: Long): Long = nowUtcMs - Math.floorMod(nowUtcMs + tz * 60_000L, 86_400_000L)

  fun today(nowUtcMs: Long): String = MemoryFormat.dayOf(nowUtcMs + tz * 60_000L)

  /**
   * Reads device calendar rows in `[fromUtcMs, toUtcMs)` only when capture is enabled; returns null when disabled,
   * permission is missing, or the provider read failed.
   */
  fun readLookaheadCalendarChecked(fromUtcMs: Long, toUtcMs: Long): List<com.bbpillow.haku.capture.CalendarRowInput>? =
    if (CaptureController.isEnabled(app)) runCatching { CalendarReader.readChecked(app, fromUtcMs, toUtcMs) }.getOrNull() else null

  /** Reads device calendar rows in `[fromUtcMs, toUtcMs)` only when capture is enabled (matching [planWeek]). */
  fun readLookaheadCalendar(fromUtcMs: Long, toUtcMs: Long): List<com.bbpillow.haku.capture.CalendarRowInput> =
    readLookaheadCalendarChecked(fromUtcMs, toUtcMs).orEmpty()

  /** Whole GB as sold (a "12 GB" phone reports a bit under 12e9 bytes). */
  fun ramGb(): Int {
    val info = ActivityManager.MemoryInfo()
    app.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
    return ceil(info.totalMem / 1e9).toInt()
  }

  /** Catalog and imported `.litertlm` files (plus any catalog `.part` partial files) currently on disk. */
  fun installedModels(): List<InstalledModelRecord> = runCatching {
    val catalog = ModelChoice.entries.mapNotNull { c ->
      val f = downloader.file(c)
      val bytes = if (f.exists()) f.length() else 0L
      val part = File(f.path + ".part")
      val partBytes = if (part.exists()) part.length() else 0L
      if (bytes > 0L || partBytes > 0L) InstalledModelRecord(c.fileName, bytes, imported = false, partBytes = partBytes) else null
    }
    catalog + importer.listInstalled()
  }.getOrDefault(emptyList())

  /** P3.8 step 0: the one source of [modelConfig]'s engine and sampler values and of [warmth]'s idle time. */
  val llmSettings = LlmSettingsPrefs(app)

  /** Process-cached availability and system download state for built-in Gemini Nano (AICore). */
  val nanoAvailability by lazy { GeminiNanoAvailability(scope) }

  suspend fun nanoStatus(forceRefresh: Boolean = false): GeminiNanoStatus = nanoAvailability.status(forceRefresh)

  /** The LLM settings screen's figures: the last warm-up's load and the last chat answer's speed, this process only. */
  val llmMetrics = MutableStateFlow(LlmMetrics())

  /** A step-down or reload for the LLM settings screen to show; null when there is none. */
  val llmNotice = MutableStateFlow<String?>(null)

  /** This process's PSS in MB (the model's native and GPU-mapped memory included as far as Android counts it). */
  fun pssMb(): Int = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1024

  private fun fallbackGemmaFile(): File? {
    val catalog = ModelChoice.entries.firstNotNullOfOrNull { c ->
      if (c.kind == ModelKind.CHAT) downloader.file(c).takeIf { it.exists() && it.length() > 0L } else null
    }
    if (catalog != null) return catalog
    return importer.listInstalled().firstNotNullOfOrNull { rec ->
      importer.file(rec.fileName)?.takeIf { it.exists() && it.length() > 0L }
    }
  }

  /** Where a LiteRtLocalModel loads from (debug spikes, NightlyWorker, Chat), once the active model is on disk; null before that. */
  suspend fun modelConfig(): ModelConfig? {
    val file = when (val active = io { profile.load().model }) {
      is ActiveModel.Catalog -> downloader.file(active.choice)
      is ActiveModel.Imported -> importer.file(active.fileName)
      ActiveModel.GeminiNano -> fallbackGemmaFile()
      ActiveModel.None -> null
    }?.takeIf { it.exists() && it.length() > 0L } ?: return null
    // P3.8: context, backend and sampler from the LLM settings screen
    return llmSettings.load().toModelConfig(file.path, app.cacheDir.path)
  }

  data class ChatBackendPlan(val decision: ChatBackendOutput, val gemmaConfig: ModelConfig?)

  /** Interactive chat backend selection: Nano when active & AVAILABLE, else Gemma or none. */
  suspend fun chatBackend(): ChatBackendPlan {
    val active = io { profile.load().model }
    val gemma = modelConfig()
    if (active != ActiveModel.GeminiNano) {
      return ChatBackendPlan(
        ChatBackendPolicy.select(ChatBackendInput(active, GeminiNanoStatus.UNAVAILABLE, gemma != null)),
        gemma,
      )
    }
    val status = nanoStatus()
    return ChatBackendPlan(
      ChatBackendPolicy.select(ChatBackendInput(active, status, gemma != null)),
      gemma,
    )
  }

  /** EmbeddingGemma for the semantic tier: the model manager's download; debug builds also take the adb-pushed spike copy. */
  fun embeddingModelPath(): String? {
    val f = runCatching { downloader.file(ModelChoice.EMBEDDING_GEMMA_2) }.getOrNull() // external storage can be missing
    if (f != null && f.length() > 0L) return f.path
    return DEBUG_EMBED_PATH.takeIf { BuildConfig.DEBUG && File(it).length() > 0L }
  }

  private val embedLock = Mutex()
  private val indexLock = Mutex()
  private val activeEmbedQueries = java.util.concurrent.atomic.AtomicInteger(0)
  private var embedder: LiteRtTextEmbedder? = null

  /** One embedder for chat and indexing (engine opens on first use); null without a model file. */
  private suspend fun embedder(): LiteRtTextEmbedder? = embedLock.withLock {
    val path = embeddingModelPath() ?: return@withLock null
    // own cache dir, as Gallery OnDeviceEmbedder.getIsolatedContext: sharing the LLM's would collide on the compiled GPU program/weight cache
    val cache = File(app.cacheDir, "embed").apply { mkdirs() }.path
    embedder?.takeIf { it.modelPath == path } ?: LiteRtTextEmbedder(path, cacheDir = cache).also {
      embedder?.close()
      embedder = it
    }
  }

  /**
   * Embeds daily lines that have no vector yet ([cap] per run, newest first), then releases the engine. No pending line =
   * no model load. Null when there is no embedding model. Called by NightlyWorker and after bulk writes.
   */
  suspend fun indexVectors(cap: Int = VectorIndexer.DEFAULT_CAP): VectorIndexOutput? = indexLock.withLock {
    val e = embedder() ?: return@withLock null
    try {
      io { vectorIndexer() }.run(e, cap, CaptureController.dispatcher)
    } finally {
      // ponytail: unlocked read; a warm-up landing exactly now can see its embedder closed (that chat goes words-only
      // until the next warm-up), never leaked. Closing is safe under an in-flight embed: both take the embedder's lock.
      if (!warmth.isWarm && activeEmbedQueries.get() == 0) e.close()
    }
  }

  /**
   * Embeds unembedded page/attachment chunks ([cap] per run, newest first), then releases the engine unless [warmth]
   * is warm. Null when there is no embedding model. Called by NightlyWorker before the LLM loads.
   */
  suspend fun indexPageChunkVectors(cap: Int = PageChunkVectorIndexer.DEFAULT_CAP): ChunkIndexOutput? = indexLock.withLock {
    val e = embedder() ?: return@withLock null
    try {
      io { pageChunkVectorIndexer() }.run(e, cap, CaptureController.dispatcher)
    } finally {
      if (!warmth.isWarm && activeEmbedQueries.get() == 0) e.close()
    }
  }

  /**
   * Embeds a category-ask query when at least one chunk vector exists for [EMBED_MODEL_ID].
   * Returns null without loading the embedding model when 0 chunk vectors exist, no model is installed,
   * or the embedder is cold and ![waitForLoad] (never stalls a question or triggers a [SharedEngines] conflict).
   * [activeEmbedQueries] keeps [indexVectors], [indexPageChunkVectors], and [warmth]'s `coolDown` from closing the
   * embedder under an in-flight query; `coolDown` skips closing when queries are active because this `finally` block
   * closes it once `!warmth.isWarm && activeEmbedQueries == 0`.
   */
  suspend fun embedCategoryQuery(question: String, waitForLoad: Boolean = false): FloatArray? {
    if ((safeIo { pageChunks.vectorCount(EMBED_MODEL_ID) } ?: 0) <= 0) return null
    val e = embedder() ?: return null
    if (!e.isLoaded && !waitForLoad) return null
    activeEmbedQueries.incrementAndGet()
    return try {
      e.embed(listOf(PageChunkVectorIndexer.formatQuery(question))).firstOrNull()
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      Log.e(EMBED_TAG, "category query embed unavailable: ${ex::class.simpleName}")
      null
    } finally {
      if (activeEmbedQueries.decrementAndGet() == 0 && !warmth.isWarm) e.close()
    }
  }

  /** Background [indexVectors] after a bulk write (demo seed); failures only logged. */
  fun indexVectorsSoon() {
    scope.launch {
      try {
        Log.i(EMBED_TAG, "indexed ${indexVectors()}")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(EMBED_TAG, "vector indexing failed: ${e::class.simpleName}")
      }
    }
  }

  /**
   * Chat-time semantic tier: embeds only the question (~0.3 s) when the engine is open. A cold engine takes ~27 s, so
   * unless [waitForLoad] this question goes words-only ([warmth] is loading it). Null = no model, no
   * vectors yet, or a failure (never throws). The engine opens and closes with [warmth].
   */
  private var categoryPicker: Pair<TextEmbedder, EmbeddingCategoryPicker>? = null

  /** P1.9: which core category a question is about when no word matches. Null (words only) while the embedder is cold or absent. */
  suspend fun questionCategories(question: String): CategoryTier? = try {
    embedder()?.takeIf { it.isLoaded }?.let { e ->
      val picker = categoryPicker?.takeIf { it.first === e }?.second ?: EmbeddingCategoryPicker(e).also { categoryPicker = e to it }
      picker.forQuestion(question, io { memory.listCategories() })
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Log.e(EMBED_TAG, "category tier unavailable: ${e::class.simpleName}")
    null
  }

  private var routeClassifier: Pair<TextEmbedder, EmbeddingRouteClassifier>? = null

  /** Layer 2 exemplar classifier (warm embedder only); never logs text and never throws. */
  suspend fun routeQuestion(question: String): RouteEmbedOutput? = try {
    val embed = embedder()?.takeIf { it.isLoaded } ?: return null
    val classifier = routeClassifier?.takeIf { it.first === embed }?.second
      ?: EmbeddingRouteClassifier(embed).also { routeClassifier = embed to it }
    val readAt = classifier.epoch()
    val examples = io { routeExamples.list() }
    classifier.classify(question, examples, readAt)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Log.e(EMBED_TAG, "route classifier unavailable: ${e::class.simpleName}")
    null
  }

  /** Saves a user grey-zone route switch (encrypted DB) and warms the RAM vector cache if loaded. */
  suspend fun saveRouteExample(question: String, route: ChatRoute) {
    val trimmed = question.trim()
    if (trimmed.isEmpty()) return
    val classifier = embedder()?.takeIf { it.isLoaded }?.let { e -> routeClassifier?.takeIf { it.first === e }?.second }
    val readAt = classifier?.epoch() // before the save: a forget-everything after it must win over the warm-up below
    safeIo { routeExamples.save(RouteExampleRecord(trimmed, route, System.currentTimeMillis())) }
    classifier?.warmExample(trimmed, readAt)
  }

  /** Drops cached user vectors (e.g. forget-everything) or the whole classifier on embedding model delete. */
  suspend fun clearRouteCache(all: Boolean = false) {
    if (all) routeClassifier = null else routeClassifier?.second?.clearUserCache()
  }

  suspend fun questionSemantic(question: String, waitForLoad: Boolean = false, force: Boolean = false): SemanticTier? {
    // eval 2026-10-29 (Fold5, 35 items): tier on 94.3% vs off 91.4%. The earlier "stall" was the cached-app freezer.
    if (!SEMANTIC_CHAT && !force) return null
    try {
      val e = embedder() ?: return null
      val store = io { vectors.takeIf { it.count(EMBED_MODEL_ID) > 0 } } ?: return null
      if (!e.isLoaded && !waitForLoad) return null
      return VectorSemanticTier.forQuestion(question, e, store, EMBED_MODEL_ID, CaptureController.dispatcher)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(EMBED_TAG, "semantic tier unavailable: ${e::class.simpleName}")
      return null
    }
  }

  /** Rebuilt when the embedder is (new model file): its description vectors belong to that engine. */
  private var skillPicker: Pair<LiteRtTextEmbedder, com.bbpillow.haku.skill.EmbeddingSkillPicker>? = null

  /**
   * Week 2: the skill for a message nobody mentioned, or null = plain chat. Same embedder as the semantic tier; while it
   * is cold this returns null ([warmth] is loading it) so a first question never waits on the engine.
   */
  suspend fun pickSkill(text: String, skills: List<com.bbpillow.haku.skill.SkillRecord>): com.bbpillow.haku.skill.SkillRecord? = try {
    if (skills.isEmpty()) return null
    val e = embedder()
    when {
      e == null -> null
      !e.isLoaded -> null
      else -> (skillPicker?.takeIf { it.first === e } ?: (e to com.bbpillow.haku.skill.EmbeddingSkillPicker(e)).also { skillPicker = it })
        .second.let { p ->
          if (BuildConfig.DEBUG) Log.d("HakuSkill", "rank=${p.rank(text, skills).joinToString { "${it.first.name}:%.3f".format(it.second) }} chat=%.3f".format(p.anchorScore(text)))
          p.pick(text, skills)
        }
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Log.e(EMBED_TAG, "skill picker unavailable: ${e::class.simpleName}")
    null
  }

  /** The engine reference [warmth] holds; touched only from its event loop. */
  private var warmEngine: Engine? = null

  /**
   * 5ข: the chat tab's LLM engine and embedder, open while the chat is in use. Holds one [SharedEngines] reference, so
   * askHaku's LiteRtLocalModel.load and a skill's LiteRtAgentSession.start (same [modelConfig] key) reuse this engine,
   * and dropping it never closes one a question still holds. Embedder first: LiteRT hangs the next generation when an
   * EmbeddingEngine is created while an LLM engine is open (Fold5, 2026-11-03), so it must never open after the LLM.
   */
  val warmth = ModelWarmth(
    scope,
    { llmSettings.load().idleReleaseSeconds * 1000L },
    warmUp = {
      try {
        embedder()?.load()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(EMBED_TAG, "embedder load failed: ${e::class.simpleName}")
      }
      try {
        if (warmLlm()) llmNotice.compareAndSet(RELOADING_NOTICE, null) // a step-down message stays
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("HakuModel", "warm-up failed: ${e::class.simpleName}")
      }
    },
    coolDown = {
      warmEngine?.let { warmEngine = null; SharedEngines.release(it) }
      // an active query's own finally closes the embedder when !warmth.isWarm && activeEmbedQueries == 0
      if (activeEmbedQueries.get() == 0) embedLock.withLock { embedder }?.close()
    },
  )

  /**
   * [warmth]'s LLM half, after the embedder: [SharedEngines.acquire] timed into [llmMetrics]. A thrown load failure steps
   * the context down one size, saves it, says so in [llmNotice] and retries; false when even the smallest size failed.
   * True with no model file (nothing failed). A [modelConfig] failure propagates to warmUp's own catch.
   * ponytail: a native abort inside LiteRT kills the process before any catch here, so it cannot step down; the next
   * warm-up tries the same size again. Upgrade path: a "loading" flag saved before acquire, read at start.
   */
  private suspend fun warmLlm(): Boolean {
    if (meetingRecorder.isAudioModelBusy) return false
    if (io { profile.load().model } == ActiveModel.GeminiNano) return true
    while (true) {
      val config = modelConfig() ?: return true
      try {
        val start = SystemClock.elapsedRealtime()
        if (meetingRecorder.isAudioModelBusy) return false // re-check after the suspensions above: acquire would wait out the whole transcription
        warmEngine = SharedEngines.acquire(config)
        llmMetrics.update { it.copy(loadMillis = SystemClock.elapsedRealtime() - start, ramMb = pssMb()) }
        return true
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("HakuModel", "warm-up failed at ${config.maxTokens} tokens: ${e::class.simpleName}")
        val smaller = LlmDefaults.stepDown(config.maxTokens)
        if (smaller == null) {
          llmNotice.value = LOAD_FAILED_NOTICE
          return false
        }
        llmSettings.save(llmSettings.load().copy(contextTokens = smaller))
        llmNotice.value = "โหลดบริบท ${LlmSettingsPresenter.label(config.maxTokens)} ไม่สำเร็จ ลดเหลือ ${LlmSettingsPresenter.label(smaller)} ให้แล้ว"
      }
    }
  }

  /**
   * The LLM settings screen's one write. Sampler and idle changes apply from the next conversation / timer; an engine
   * change drops the warm engine and, unless the policy is [ModelLoadPolicy.ON_ASK], loads the new one now. [warmth]
   * runs events in order, so the stop lands before the open.
   * ponytail: an open that arrives while a question still runs cancels that question's pending stop (ModelWarmth.Open
   * clears stopWhenDone), so the old engine stays until the next cool-down and [RELOADING_NOTICE] shows until the next warm-up.
   */
  fun applyLlmSettings(new: LlmSettings) {
    val old = llmSettings.load()
    llmSettings.save(new)
    if (!old.needsReload(new)) return
    warmth.stop()
    val loadsNow = new.loadPolicy != ModelLoadPolicy.ON_ASK
    llmNotice.value = if (loadsNow) RELOADING_NOTICE else null // the user's own choice replaces an older step-down message
    if (loadsNow) warmth.open()
  }

  companion object {
    /** Imported skills may only use these, with the slots each one reads: nothing here leaves the phone. */
    private val IMPORTABLE_ACTIONS = mapOf(
      CalendarAddArgs.ACTION to setOf("title", "when"),
      ExpenseAddActionHandler.ACTION to setOf("amount", "label"),
      NotesSearchActionHandler.ACTION to setOf("query"),
    )
    private const val HEALTH_DAYS = 30
    private const val PAGE_REINDEX_DEBOUNCE_MS = 2_000L
    private const val SEMANTIC_CHAT = true
    private const val RELOADING_NOTICE = "กำลังโหลดโมเดลใหม่"
    private const val LOAD_FAILED_NOTICE = "โหลดโมเดลไม่สำเร็จ ลองเปลี่ยนตัวประมวลผลหรือโมเดล"
    private const val GUESS_WINDOW_MS = 14 * 86_400_000L
    private const val DAY_MS = 86_400_000L
    private const val RECENT_COMPOSE_MS = 5 * 60_000L
    private const val EMBED_TAG = "HakuEmbed"
    private const val DEBUG_EMBED_PATH = "/data/local/tmp/eg2.litertlm"
    /** Vectors are tagged with this; another embedding model means re-embed (VectorRepository.retainModel). */
    val EMBED_MODEL_ID = ModelChoice.EMBEDDING_GEMMA_2.name
  }
}
