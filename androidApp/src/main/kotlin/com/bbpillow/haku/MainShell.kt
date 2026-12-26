package com.bbpillow.haku

import com.bbpillow.haku.job.AiJobRules
import com.bbpillow.haku.job.AiJobSuggestion
import com.bbpillow.haku.surface.chat.BookJobDialog
import com.bbpillow.haku.surface.chat.JobCard
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.agent.AgentFolder
import com.bbpillow.haku.agent.AgentFormat
import com.bbpillow.haku.agent.AgentStore
import com.bbpillow.haku.agent.AgentTools
import com.bbpillow.haku.action.chartAsText
import com.bbpillow.haku.action.ScriptRunOutput
import com.bbpillow.haku.thinking.routing.RoutingLayer
import com.bbpillow.haku.skill.SkillSource
import com.bbpillow.haku.skill.SkillSlot
import com.bbpillow.haku.network.ExternalAiUrls
import com.bbpillow.haku.action.BlockReason
import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.ExternalAiArgs
import com.bbpillow.haku.action.WikipediaActionHandler
import com.bbpillow.haku.action.SummarizeTextActionHandler
import com.bbpillow.haku.action.FollowUpListActionHandler
import com.bbpillow.haku.action.NotesSearchActionHandler
import com.bbpillow.haku.surface.plan.PlanView
import com.bbpillow.haku.action.ExpenseAddActionHandler
import com.bbpillow.haku.surface.chat.ChatRoute
import com.bbpillow.haku.surface.chat.ChatSuggestions
import com.bbpillow.haku.surface.chat.PageChatSuggestions
import com.bbpillow.haku.surface.chat.ContextInspectorScreen
import com.bbpillow.haku.surface.onboarding.PermissionKind
import com.bbpillow.haku.surface.onboarding.AppStart
import com.bbpillow.haku.skill.MentionParser
import com.bbpillow.haku.skill.Mention
import com.bbpillow.haku.skill.SkillRecord
import com.bbpillow.haku.skill.BuiltInSkills
import com.bbpillow.haku.skill.McpResultSummary
import com.bbpillow.haku.skill.SkillActions
import com.bbpillow.haku.skill.SkillCall
import com.bbpillow.haku.skill.ToolMemory
import com.bbpillow.haku.skill.ToolResultRecord
import com.bbpillow.haku.platform.notify.PcTaskNotifier
import com.bbpillow.haku.platform.agent.SkillTool
import com.bbpillow.haku.platform.agent.LiteRtAgentSession
import com.bbpillow.haku.thinking.AgentConfig
import com.bbpillow.haku.thinking.AgentInput
import com.bbpillow.haku.thinking.execute
import com.bbpillow.haku.action.ActionProposalRecord
import com.bbpillow.haku.action.ActionDecision
import com.bbpillow.haku.action.ActionStatus
import com.bbpillow.haku.action.CalendarAddArgs
import com.bbpillow.haku.action.PermissionLevel
import android.Manifest
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.bbpillow.haku.platform.notify.BriefWorker
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.settings.BriefKind
import com.bbpillow.haku.surface.chat.IntentCommand
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.capture.stats.PeriodKind
import com.bbpillow.haku.thinking.summary.SummaryPromptBuilder
import com.bbpillow.haku.platform.BiometricLock
import com.bbpillow.haku.platform.PcFilePrep
import com.bbpillow.haku.platform.PcFilePrepResult
import com.bbpillow.haku.platform.PdfTextExtractor
import com.bbpillow.haku.page.attachment.OfficeTextExtractors
import com.bbpillow.haku.surface.chat.ChatFileChip
import androidx.compose.runtime.produceState
import com.bbpillow.haku.platform.LiteRtLocalModel
import com.bbpillow.haku.platform.NanoFallbackLocalModel
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.platform.signals.CalendarWriter
import com.bbpillow.haku.skill.McpServerRecord
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import androidx.compose.runtime.snapshotFlow
import com.bbpillow.haku.surface.chat.ChatHelp
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.action.PcTaskArgs
import com.bbpillow.haku.network.external.A2aPageAttachmentOutput
import com.bbpillow.haku.network.external.A2aTaskRules
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.surface.chat.A2aIntroScreen
import com.bbpillow.haku.surface.chat.AppointmentProposal
import com.bbpillow.haku.surface.chat.AppointmentStatus
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import com.bbpillow.haku.surface.chat.ChatMode
import com.bbpillow.haku.surface.chat.ChatModes
import com.bbpillow.haku.surface.chat.ChatPresenter
import com.bbpillow.haku.surface.chat.ChatQuestionInput
import com.bbpillow.haku.surface.chat.ChatHistoryScreen
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bbpillow.haku.surface.components.ScreenBackdrop
import com.bbpillow.haku.surface.chat.ChatScreen
import com.bbpillow.haku.surface.chat.ChatTutorial
import com.bbpillow.haku.surface.chat.TutorialScreen
import com.bbpillow.haku.surface.chat.ChatSessionState
import com.bbpillow.haku.surface.chat.ChatTargets
import com.bbpillow.haku.surface.chat.ChatTopicSummary
import com.bbpillow.haku.surface.chat.RunningPcTask
import com.bbpillow.haku.surface.chat.ChatSessionSummary
import com.bbpillow.haku.surface.chat.toSession
import com.bbpillow.haku.surface.chat.ChatTurn
import com.bbpillow.haku.surface.components.AskHakuFab
import com.bbpillow.haku.surface.components.AskHakuFabSize
import com.bbpillow.haku.surface.components.FloatingNav
import com.bbpillow.haku.surface.components.FloatingNavHeight
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.NavItem
import com.bbpillow.haku.surface.home.HomeBriefScreen
import com.bbpillow.haku.surface.home.HomeBriefUiState
import com.bbpillow.haku.surface.onboarding.ActiveModel
import com.bbpillow.haku.surface.onboarding.ModelChoice
import com.bbpillow.haku.surface.onboarding.ModelKind
import com.bbpillow.haku.surface.onboarding.OnboardingPresenter
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.surface.plus.PlusScreen
import com.bbpillow.haku.surface.settings.DownloadProgressInput
import com.bbpillow.haku.surface.settings.ExtensionsScreen
import com.bbpillow.haku.surface.settings.InstalledModelRecord
import com.bbpillow.haku.surface.settings.LlmSettingsPresenter
import com.bbpillow.haku.surface.settings.LlmSettingsScreen
import com.bbpillow.haku.surface.settings.NotificationAppsScreen
import com.bbpillow.haku.capture.notification.NotificationApps
import com.bbpillow.haku.platform.NotificationAppsPrefs
import com.bbpillow.haku.surface.settings.ModelManagerPresenter
import com.bbpillow.haku.surface.settings.ModelManagerScreen
import com.bbpillow.haku.surface.settings.ModelManagerUiState
import com.bbpillow.haku.surface.settings.ModelStatus
import com.bbpillow.haku.surface.settings.LicensesScreen
import com.bbpillow.haku.surface.settings.PrivacyNoticeScreen
import com.bbpillow.haku.surface.settings.BriefSettingsScreen
import com.bbpillow.haku.surface.settings.SettingsScreen
import com.bbpillow.haku.surface.soon.SoonPage
import com.bbpillow.haku.surface.settings.StyleSettingsScreen
import com.bbpillow.haku.surface.settings.SettingsUiState
import com.bbpillow.haku.surface.stats.StatsScreen
import com.bbpillow.haku.surface.stats.StatsUiState
import com.bbpillow.haku.surface.tasks.TaskDraft
import com.bbpillow.haku.surface.tasks.TaskEditScreen
import com.bbpillow.haku.surface.tasks.TaskReplyState
import com.bbpillow.haku.platform.notify.TaskReminderWorker
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.page.CategoryAsk
import com.bbpillow.haku.page.NotesFallback
import com.bbpillow.haku.page.OverviewAsk
import com.bbpillow.haku.page.OverviewContext
import com.bbpillow.haku.page.HakuBlocks
import com.bbpillow.haku.page.PageAsk
import com.bbpillow.haku.page.PageCitationTarget
import com.bbpillow.haku.page.PageProperties
import com.bbpillow.haku.surface.chat.ChatScopeOption
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import com.bbpillow.haku.thinking.ChatBackendInput
import com.bbpillow.haku.thinking.ChatBackendKind
import com.bbpillow.haku.thinking.ChatBackendOutput
import com.bbpillow.haku.thinking.ChatBackendPolicy
import com.bbpillow.haku.thinking.GeminiNanoStatus
import com.bbpillow.haku.thinking.GenerateEvent
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.GenerateOutput
import com.bbpillow.haku.thinking.LlmDefaults
import com.bbpillow.haku.thinking.LlmSettings
import com.bbpillow.haku.thinking.LocalModel
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.ModelLoadPolicy
import com.bbpillow.haku.thinking.ModelConfig
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.resume

private val NavItems = listOf(
  NavItem(HakuIcons.File, "โน้ต"),
  NavItem(HakuIcons.Sun, "วันนี้"),
  NavItem(HakuIcons.Calendar, "แผน"),
  NavItem(HakuIcons.Board, "ตามงาน"),
)
internal const val TAB_NOTES = 0
internal const val TAB_TODAY = 1
internal const val TAB_PLAN = 2
internal const val TAB_FOLLOW = 3
private const val SETTINGS_STATE = "settings"
private const val NEW_TASK = "new"

private const val DAY_MS = 86_400_000L

private val NavMargin = 12.dp

/** Padding for full-screen overlays where [FloatingNav] and [AskHakuFab] are hidden. */
internal val FullScreenPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)

/** Room under every tab so the last row clears both [FloatingNav] and [AskHakuFab]. */
internal val TabPadding = PaddingValues(
  start = 20.dp,
  end = 20.dp,
  top = 16.dp,
  bottom = NavMargin + FloatingNavHeight + AskHakuFabSize + 28.dp,
)

/**
 * Four tabs over one [FloatingNav] (notes, today, plan, follow) with a floating [AskHakuFab] chat overlay.
 * Full-screen overlays hide bottom chrome; back closes the top-most overlay or nested sub-page.
 */
@Composable
fun MainShell(
  graph: AppGraph,
  activity: FragmentActivity,
  onProfileChanged: (ProfileRecord) -> Unit = {},
) {
  val tabStateHolder = rememberSaveableStateHolder()
  val noteDraft = rememberSaveable { mutableStateOf("") }
  var tab by rememberSaveable { mutableIntStateOf(TAB_NOTES) }
  // which Plan view the next entry into the Plan tab opens on (calendar from นัด/ปฏิทิน, table from งาน)
  var planView by rememberSaveable { mutableStateOf(PlanView.TABLE.name) }
  var chatOpen by rememberSaveable { mutableStateOf(false) }
  var editingTaskId by rememberSaveable { mutableStateOf<String?>(null) }
  var tasksVersion by rememberSaveable { mutableIntStateOf(0) }
  var openPageId by rememberSaveable { mutableStateOf<String?>(null) }
  var openPageIsNew by rememberSaveable { mutableStateOf(false) }
  var openAttachment by remember { mutableStateOf<PageCitationTarget.Attachment?>(null) }
  var pagesVersion by rememberSaveable { mutableIntStateOf(0) }
  var meetingOpen by rememberSaveable { mutableStateOf(false) }
  var mailOpen by rememberSaveable { mutableStateOf(false) }
  var notesSub by rememberSaveable { mutableStateOf<NotesSub?>(null) }
  var timelineDay by rememberSaveable { mutableStateOf<String?>(null) }
  var homeStatsOpen by rememberSaveable { mutableStateOf(false) }
  var plusOpen by rememberSaveable { mutableStateOf(false) }
  var settingsOpen by rememberSaveable { mutableStateOf(false) }
  // here, not in SettingsTab: the models page replaces SettingsTab, and back from it must land on the LLM page again
  val settingsPage = rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
  var modelsOpen by rememberSaveable { mutableStateOf(false) }
  /** Drawings of features without code (see [SoonHost]); empty = none open. */
  var soonPath by rememberSaveable { mutableStateOf(emptyList<String>()) }
  var a2aOpen by rememberSaveable { mutableStateOf(false) }
  // the chat's model chip lands on the LLM page: back from there returns to the chat, not to the settings list
  var llmFromChat by rememberSaveable { mutableStateOf(false) }
  var habitsFromPlan by rememberSaveable { mutableStateOf(false) }
  val closeSettings = {
    settingsOpen = false
    llmFromChat = false
    habitsFromPlan = false
    settingsPage.value = SettingsPage.MAIN
    tabStateHolder.removeState(SETTINGS_STATE) // opened anew it starts at the top
  }
  // the conversation lives as long as the shell, so opening/closing chat or switching tabs keeps it
  var chatTurns by remember { mutableStateOf(listOf<ChatTurn>()) }
  var chatSession by remember { mutableStateOf(ChatSessionState(System.currentTimeMillis())) }
  var proactiveOpenVersion by remember { mutableIntStateOf(0) }
  // "ถามเกี่ยวกับหน้านี้": the page the sheet is pinned to (null = the ordinary chat)
  var askPage by remember { mutableStateOf<PageAsk?>(null) }
  // main-chat topics left behind, as they looked: a card waiting for a tap, a chart or a tool's source is not in the database
  val parkedTopics = remember { mutableMapOf<Long, List<ChatTurn>>() }
  fun resetChat() {
    parkedTopics.park(chatSession, chatTurns)
    chatTurns = emptyList()
    chatSession = ChatSessionState(System.currentTimeMillis())
  }
  LaunchedEffect(chatOpen) {
    if (!chatOpen && askPage != null) {
      askPage = null
      resetChat()
    }
  }
  val chatStop = remember { ChatStop() }
  val shellScope = rememberCoroutineScope() // an answer still lands if the user closes chat while it is being written
  val finishedChat by graph.downloader.finishedChat.collectAsState()
  val imp by graph.importer.state.collectAsState()
  LaunchedEffect(finishedChat, imp?.done) {
    val choice = finishedChat
    val imported = imp?.takeIf { it.done }?.fileName
    if (choice == null && imported == null) return@LaunchedEffect
    val installed = withContext(Dispatchers.IO) { graph.installedModels() }
    val nanoStatus = activeNanoStatus(graph)
    graph.safeIo {
      if (choice != null) modelManager.activateIfNoneReady(ActiveModel.Catalog(choice), installed, nanoStatus)
      if (imported != null) modelManager.activateIfNoneReady(ActiveModel.Imported(imported), installed, nanoStatus)
      profile.load()
    }?.let(onProfileChanged)
  }
  BackHandler(enabled = plusOpen) { plusOpen = false }
  BackHandler(enabled = !plusOpen && modelsOpen) { modelsOpen = false }
  BackHandler(enabled = !plusOpen && !modelsOpen && settingsOpen) { closeSettings() }
  BackHandler(enabled = !plusOpen && !modelsOpen && !settingsOpen && a2aOpen) { a2aOpen = false }
  BackHandler(enabled = !plusOpen && !modelsOpen && !settingsOpen && !a2aOpen && editingTaskId != null) { editingTaskId = null }
  BackHandler(enabled = !plusOpen && !modelsOpen && !settingsOpen && !a2aOpen && editingTaskId == null && openPageId == null && openAttachment == null && meetingOpen) {
    meetingOpen = false
    pagesVersion++
  }
  BackHandler(enabled = !plusOpen && !modelsOpen && !settingsOpen && !a2aOpen && editingTaskId == null && openPageId == null && openAttachment == null && !meetingOpen && mailOpen) {
    mailOpen = false
  }
  BackHandler(enabled = !plusOpen && !modelsOpen && !settingsOpen && !a2aOpen && editingTaskId == null && openPageId == null && openAttachment == null && !meetingOpen && !mailOpen && chatOpen) { chatOpen = false }
  BackHandler(enabled = !plusOpen && !modelsOpen && !settingsOpen && !a2aOpen && editingTaskId == null && openPageId == null && openAttachment == null && !meetingOpen && !mailOpen && !chatOpen && tab == TAB_TODAY && homeStatsOpen) { homeStatsOpen = false }
  BackHandler(enabled = soonPath.isNotEmpty()) { soonPath = soonPath.dropLast(1) } // last = first asked: it covers every other page

  val switchTab = { next: Int ->
    if (next != tab) tabStateHolder.removeState(tab)
    tab = next
    notesSub = null
    homeStatsOpen = false
    editingTaskId = null
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
  }
  val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (!granted) Toast.makeText(activity, "Haku จะเตือนไม่ได้จนกว่าจะอนุญาตการแจ้งเตือน เปิดได้ในการตั้งค่าเครื่อง", Toast.LENGTH_LONG).show()
  }
  val needNotifications by graph.needNotifications.collectAsState()
  LaunchedEffect(needNotifications) {
    if (!needNotifications) return@LaunchedEffect
    graph.needNotifications.value = false
    if (!NotifyAccess.granted(activity)) notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
  }
  // Ask once on first launch (Android 13+); a denial is not repeated here, later features re-ask via needNotifications.
  LaunchedEffect(Unit) {
    val prefs = activity.getSharedPreferences("haku_permission_prompts", android.content.Context.MODE_PRIVATE)
    if (prefs.getBoolean("notifications_asked", false) || NotifyAccess.granted(activity)) return@LaunchedEffect
    prefs.edit().putBoolean("notifications_asked", true).apply()
    notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
  }
  val requestedTab by graph.openTab.collectAsState()
  LaunchedEffect(requestedTab) {
    val next = requestedTab ?: return@LaunchedEffect
    graph.openTab.value = null
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    a2aOpen = false
    chatOpen = false // the conversation itself stays, and so does an answer being written
    switchTab(next)
  }
  val requestedTaskId by graph.openTaskId.collectAsState()
  LaunchedEffect(requestedTaskId) {
    val id = requestedTaskId ?: return@LaunchedEffect
    graph.openTaskId.value = null
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    a2aOpen = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    chatOpen = false
    // switchTab clears editingTaskId, so the page is set last; the tab (if one came along) is applied by the effect above
    graph.openTab.value?.let { graph.openTab.value = null; switchTab(it) }
    editingTaskId = id
  }
  val requestedAsk by graph.openAsk.collectAsState()
  LaunchedEffect(requestedAsk) {
    if (!requestedAsk) return@LaunchedEffect
    graph.openAsk.value = false
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    a2aOpen = false
    editingTaskId = null
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    if (askPage != null) { // a page-pinned chat is not the ordinary one
      askPage = null
      resetChat()
    }
    chatOpen = true
  }
  val requestedMeeting by graph.openMeeting.collectAsState()
  LaunchedEffect(requestedMeeting) {
    if (!requestedMeeting) return@LaunchedEffect
    graph.openMeeting.value = false
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    a2aOpen = false
    editingTaskId = null
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    chatOpen = false
    mailOpen = false
    meetingOpen = true
  }
  val requestedPageId by graph.openPageId.collectAsState()
  LaunchedEffect(requestedPageId) {
    val id = requestedPageId ?: return@LaunchedEffect
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    a2aOpen = false
    editingTaskId = null
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    chatOpen = false
    if (graph.safeIo { pages.page(id) } == null) {
      Toast.makeText(graph.app, "หน้านี้ถูกลบไปแล้ว", Toast.LENGTH_SHORT).show()
    } else {
      openPageIsNew = false
      openPageId = id
    }
    graph.openPageId.value = null // cleared last: clearing the key before safeIo cancelled this effect
  }
  val requestedPcConnect by graph.openPcConnect.collectAsState()
  LaunchedEffect(requestedPcConnect) {
    if (!requestedPcConnect) return@LaunchedEffect
    graph.openPcConnect.value = false
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    a2aOpen = false
    editingTaskId = null
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    chatOpen = false
    llmFromChat = false
    settingsPage.value = SettingsPage.PC_CONNECT
    settingsOpen = true
  }
  /** The PC waits for the user: the chat that sent the task, else the ordinary chat as it is. The card shows in either. */
  fun openPromptChat() {
    val asking = graph.a2aTasks.state.value.tasks.filter { it.pendingQuestion != null || it.pendingApproval != null }
    val owner = asking.firstNotNullOfOrNull { graph.pcTasks.sessionOf(it.taskId) }
    if (owner != null && (owner != chatSession.id || askPage != null)) {
      graph.openChatSessionId.value = owner
      return
    }
    if (askPage != null) { // a page-pinned chat is not the ordinary one
      askPage = null
      resetChat()
    }
    chatOpen = true
  }
  val requestedA2aApproval by graph.openA2aApproval.collectAsState()
  LaunchedEffect(requestedA2aApproval) {
    val target = requestedA2aApproval ?: return@LaunchedEffect
    graph.openA2aApproval.value = null
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    editingTaskId = null
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    a2aOpen = false
    // no suspend call here: resetting the key above cancels this effect; the chat's prompt card loads the rest
    graph.a2aTasks.requestApprovalOpen(target.taskId, target.approvalId)
    openPromptChat()
  }
  val requestedA2aScreen by graph.openA2aScreen.collectAsState()
  LaunchedEffect(requestedA2aScreen) {
    if (!requestedA2aScreen) return@LaunchedEffect
    graph.openA2aScreen.value = false
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    editingTaskId = null
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    a2aOpen = false
    openPromptChat()
  }
  val requestedChatSessionId by graph.openChatSessionId.collectAsState()
  LaunchedEffect(requestedChatSessionId) {
    val sessionId = requestedChatSessionId ?: return@LaunchedEffect
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    a2aOpen = false
    editingTaskId = null
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    if (sessionId == ChatHistoryStore.MAIN_SESSION_ID) {
      // ChatTab opens the latest topic, the one the notification is about; a question being answered keeps its place
      // asked for one topic: ChatTab switches to it the usual way, which keeps what is on screen
      val toTopic = graph.openChatTopicId.value != null && chatSession.id == sessionId && askPage == null
      if (!toTopic && (chatSession.id != sessionId || chatTurns.lastOrNull()?.let { it.answer == null } != true || askPage != null)) resetChat()
      askPage = null
      graph.safeIo { agents.select(AgentStore.DIARY) }
      proactiveOpenVersion++
      chatOpen = true
      graph.openChatSessionId.value = null
      return@LaunchedEffect
    }
    askPage = null
    var readOnly = false
    val answers = graph.safeIo {
      agents.select(AgentStore.DIARY)
      // a chat of another folder reopens under that folder's own permissions (stays on DIARY when the folder is gone)
      chatHistory.sessions().firstOrNull { it.id == sessionId }?.let { agents.select(it.folderId); readOnly = it.folderId == AgentStore.WORK }
      chatHistory.answers(sessionId)
    }.orEmpty()
    chatTurns = answers.map { ChatTurn(it.question, it) }
    chatSession = answers.toSession(sessionId).copy(lastAtMs = System.currentTimeMillis(), readOnly = readOnly)
    proactiveOpenVersion++
    chatOpen = true
    // cleared last: clearing the key before the safeIo suspension cancelled this effect and the chat never opened (Fold5 19 Dec)
    graph.openChatSessionId.value = null
  }
  LaunchedEffect(Unit) { graph.bookedJobs.start() }
  LaunchedEffect(Unit) { graph.pcTasks.keepLevel() }
  LaunchedEffect(Unit) { graph.bookedJobs.version.drop(1).collect { tasksVersion++ } } // a job is also a task on the to-do list
  // `@pc` results land in the chat that asked, live when it is the one on screen (they are already saved)
  LaunchedEffect(Unit) {
    graph.pcTasks.finished.collect { done ->
      snapshotFlow { chatTurns.lastOrNull()?.let { it.answer == null } != true }.first { it } // a question being answered keeps its place
      val shown = chatTurns.any { it.answer?.turnId == done.answer.turnId } // reopened from history meanwhile
      if (chatSession.id != done.sessionId || chatSession.topicId != done.topicId || shown) return@collect
      chatTurns = chatTurns + ChatTurn(done.answer.question, done.answer) // a question only when it was asked on the PC
      chatSession = chatSession.copy(lastAtMs = System.currentTimeMillis())
    }
  }
  val meetingState by graph.meetingRecorder.state.collectAsState()
  val pcState by graph.pcConnect.state.collectAsState()
  LaunchedEffect(Unit) { graph.meetingRecorder.refreshPending() }
  LaunchedEffect(Unit) { graph.purgeAttachmentsAtStart() } // M2: files of pages deleted in an earlier run
  LaunchedEffect(Unit) {
    graph.pcConnect.refreshState()
    graph.pcConnect.autoConnectIfEnabled()
    graph.aiChatConnect.refreshState()
    graph.aiChatConnect.autoConnectIfEnabled()
  }
  LaunchedEffect(a2aOpen) {
    if (a2aOpen) graph.pcConnect.refreshState()
  }
  val shared by graph.sharedIn.collectAsState()
  LaunchedEffect(shared) {
    if (shared == null) return@LaunchedEffect
    plusOpen = false
    soonPath = emptyList()
    modelsOpen = false
    closeSettings()
    a2aOpen = false
    editingTaskId = null // as a notification tap does
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    chatOpen = true // the chat takes it from there
  }
  val openDay = { d: String ->
    if (tab != TAB_NOTES) tabStateHolder.removeState(tab)
    openPageId = null
    openPageIsNew = false
    openAttachment = null
    meetingOpen = false
    mailOpen = false
    chatOpen = false
    timelineDay = d
    notesSub = NotesSub.TIMELINE
    tab = TAB_NOTES
  }

  val showTabs = soonPath.isEmpty() && !plusOpen && !modelsOpen && !settingsOpen && !a2aOpen && editingTaskId == null && openPageId == null && openAttachment == null && !meetingOpen && !mailOpen
  val contentModifier = if (showTabs && tab == TAB_PLAN) {
    Modifier.fillMaxSize()
  } else {
    Modifier.widthIn(max = 640.dp).fillMaxSize()
  }

  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Box(contentModifier) {
      when {
        soonPath.isNotEmpty() -> SoonHost(soonPath, { soonPath = it }, FullScreenPadding)
        plusOpen -> PlusTab(graph, activity) { plusOpen = false }
        modelsOpen -> ModelManagerTab(graph, activity, onProfileChanged) { modelsOpen = false }
        settingsOpen -> tabStateHolder.SaveableStateProvider(SETTINGS_STATE) {
          SettingsTab(
            settingsPage,
            graph,
            activity,
            { modelsOpen = true },
            onProfileChanged,
            onLlmBack = { if (llmFromChat) closeSettings() else settingsPage.value = SettingsPage.MAIN },
            onHabitsBack = { if (habitsFromPlan) closeSettings() else settingsPage.value = SettingsPage.MAIN },
            onClose = closeSettings,
            onOpenMyData = { closeSettings(); switchTab(TAB_NOTES); notesSub = NotesSub.MEMORY },
            onOpenPlus = { plusOpen = true },
            onOpenSoon = { soonPath = listOf(SOON_LIST) },
          )
        }
        a2aOpen -> if (pcState.pairedDesktopName != null) {
          A2aTaskHost(
            graph = graph,
            activity = activity,
            onBack = { a2aOpen = false },
            onOpenProposals = {
              a2aOpen = false
              chatOpen = false
              llmFromChat = false
              settingsPage.value = SettingsPage.PC_CONNECT
              settingsOpen = true
            },
          )
        } else {
          A2aIntroScreen(
            onBack = { a2aOpen = false },
            onStartPairing = {
              a2aOpen = false
              chatOpen = false
              llmFromChat = false
              settingsPage.value = SettingsPage.PC_CONNECT
              settingsOpen = true
            },
            contentPadding = FullScreenPadding,
          )
        }
        editingTaskId != null -> TaskEditTab(
          graph = graph,
          id = editingTaskId!!,
          onClosed = { editingTaskId = null; tasksVersion++ },
          onBack = { editingTaskId = null },
        )
        openAttachment != null -> AttachmentReaderHost(
          graph = graph,
          target = openAttachment!!,
          onBack = { openAttachment = null },
          onOpenParentPage = { id ->
            shellScope.launch {
              if (graph.safeIo { pages.page(id) } == null) {
                Toast.makeText(graph.app, "หน้านี้ถูกลบไปแล้ว", Toast.LENGTH_SHORT).show()
              } else {
                openAttachment = null
                chatOpen = false
                openPageIsNew = false
                openPageId = id
              }
            }
          },
        )
        openPageId != null -> PageHost(
          graph = graph,
          pageId = openPageId!!,
          isNew = openPageIsNew,
          onOpenTaskEditor = { editingTaskId = it },
          onAskAboutPage = { id ->
            shellScope.launch {
              val ask = graph.safeIo { HakuBlocks.askContext(pages, id, tasks = tasks, tzOffsetMinutes = graph.tzOffsetMinutes) }
              if (ask != null) {
                resetChat()
                askPage = ask
                chatOpen = true
              }
            }
          },
          onSendToPc = { id ->
            shellScope.launch {
              graph.pcConnect.refreshState()
              when (val prepared = graph.safeIo { A2aTaskRules.preparePageAttachment(pages, id) }) {
                is A2aPageAttachmentOutput.Locked -> {
                  Toast.makeText(
                    activity,
                    "หน้านี้ล็อกอยู่ (ในเครื่อง) ปลดล็อกก่อนหากต้องการแนบส่งให้คอม",
                    Toast.LENGTH_LONG,
                  ).show()
                }
                is A2aPageAttachmentOutput.Ready -> {
                  if (graph.pcConnect.state.value.pairedDesktopName != null) {
                    graph.a2aTasks.setDraftAttachment(prepared)
                  }
                  a2aOpen = true
                }
                is A2aPageAttachmentOutput.Empty -> {
                  Toast.makeText(activity, "หน้านี้ยังไม่มีข้อความ", Toast.LENGTH_SHORT).show()
                }
                is A2aPageAttachmentOutput.NotFound -> {
                  Toast.makeText(activity, "หน้านี้ถูกลบไปแล้ว", Toast.LENGTH_SHORT).show()
                }
                null -> {
                  Toast.makeText(activity, "อ่านหน้าไม่สำเร็จ ลองอีกครั้ง", Toast.LENGTH_SHORT).show()
                }
              }
            }
          },
          onReadFile = { openPageIsNew = false; openAttachment = it },
          onBack = { openPageId = null; openPageIsNew = false; pagesVersion++; tasksVersion++ },
        )
        meetingOpen -> MeetingHost(
          graph = graph,
          activity = activity,
          onOpenPage = { id -> meetingOpen = false; openPageIsNew = false; openPageId = id; pagesVersion++ },
          onBack = { meetingOpen = false; pagesVersion++ },
        )
        mailOpen -> MailDayHost(
          graph = graph,
          onOpenTask = { editingTaskId = it },
          onTasksChanged = { tasksVersion++ },
          onBack = { mailOpen = false },
        )
        else -> {
          tabStateHolder.SaveableStateProvider(tab) {
            when (tab) {
              TAB_NOTES -> NotesTab(
                graph = graph,
                sub = notesSub,
                timelineDay = timelineDay,
                onTimelineDay = { timelineDay = it },
                onOpenSub = { notesSub = it },
                onCloseSub = { notesSub = null; timelineDay = null },
                onOpenPlus = { plusOpen = true },
                onOpenSettings = { settingsOpen = true },
                onOpenGoals = { soonPath = listOf(SoonPage.GOALS.name) },
                // forget-everything takes the chat on screen too, not only the saved copy
                onForgotEverything = {
                  chatStop.discard()
                  noteDraft.value = ""
                  openAttachment = null
                  resetChat()
                  parkedTopics.clear()
                },
                contentPadding = TabPadding,
                draft = noteDraft,
                onOpenTasks = { planView = PlanView.TABLE.name; switchTab(TAB_PLAN) },
                onOpenPlan = { planView = PlanView.CALENDAR.name; switchTab(TAB_PLAN) },
                pagesVersion = pagesVersion,
                onNewPage = { openPageIsNew = true; openPageId = UUID.randomUUID().toString() },
                onOpenPage = { openPageIsNew = false; openPageId = it },
                onOpenMeeting = { meetingOpen = true },
                meetingState = meetingState,
              )
              TAB_TODAY -> {
                val homePages = rememberSaveableStateHolder()
                if (homeStatsOpen) {
                  StatsTab(graph, { plusOpen = true }, onBack = { homeStatsOpen = false }, contentPadding = TabPadding)
                } else {
                  homePages.SaveableStateProvider("home") {
                    HomeTab(
                      graph = graph,
                      isCapturing = CaptureController.isEnabled(activity),
                      tasksVersion = tasksVersion,
                      onProfileChanged = onProfileChanged,
                      onOpenDay = openDay,
                      onOpenPlus = { plusOpen = true },
                      onOpenStats = { homeStatsOpen = true },
                      onOpenTasks = { planView = PlanView.TABLE.name; switchTab(TAB_PLAN) },
                      onOpenBoard = { switchTab(TAB_FOLLOW) },
                      onOpenCalendar = { planView = PlanView.CALENDAR.name; switchTab(TAB_PLAN) },
                      onOpenTask = { editingTaskId = it },
                      onOpenMail = { mailOpen = true },
                      onTasksChanged = { tasksVersion++ },
                    )
                  }
                }
              }
              TAB_PLAN -> PlanTab(
                initialView = PlanView.valueOf(planView),
                graph = graph,
                tasksVersion = tasksVersion,
                // the list opens the task as a page (created on first open); the full editor stays one tap away on that page
                onOpenTask = { taskId ->
                  shellScope.launch {
                    val pageId = graph.safeIo { taskPages.openTaskPage(taskId)?.id }
                    if (pageId != null) { openPageIsNew = false; openPageId = pageId } else editingTaskId = taskId
                  }
                },
                onAddTask = { editingTaskId = NEW_TASK },
                onEditTask = { editingTaskId = it },
                onTasksChanged = { tasksVersion++ },
                onOpenHabitSetup = {
                  habitsFromPlan = true
                  settingsPage.value = SettingsPage.HABITS
                  settingsOpen = true
                },
                contentPadding = TabPadding,
              )
              else -> FollowTab(
                graph = graph,
                tasksVersion = tasksVersion,
                onOpenTask = { editingTaskId = it },
                onTasksChanged = { tasksVersion++ },
                contentPadding = TabPadding,
              )
            }
          }
          val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
          if (!imeVisible) {
            Box(Modifier.widthIn(max = 640.dp).fillMaxSize().align(Alignment.TopCenter)) {
              AskHakuFab(
                onClick = { chatOpen = true },
                modifier = Modifier
                  .align(Alignment.BottomEnd)
                  .padding(end = 20.dp, bottom = NavMargin + FloatingNavHeight + 12.dp),
              )
              FloatingNav(
                NavItems,
                tab,
                { next -> if (next == TAB_PLAN) planView = PlanView.TABLE.name; switchTab(next) },
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp, vertical = NavMargin),
              )
            }
          }
        }
      }
      // the sheet floats over the tab; another full-screen page (settings from the model chip, A2A, plus) takes over from it
      // a full-screen page (settings, models, A2A, plus) takes over from the sheet, the page-pinned one too
      if (chatOpen && openAttachment == null && (showTabs || (askPage != null && soonPath.isEmpty() && !settingsOpen && !modelsOpen && !a2aOpen && !plusOpen && !meetingOpen && !mailOpen))) {
        AskHakuSheet(onClose = { chatOpen = false }) {
          ChatTab(
            graph = graph,
            activity = activity,
            scope = shellScope,
            turns = chatTurns,
            onTurns = { chatTurns = it },
            session = chatSession,
            onSession = { chatSession = it },
            parked = parkedTopics,
            chatStop = chatStop,
            onOpenDay = openDay,
            onOpenPage = { id ->
              // a chat reopened from history can cite a page deleted since: opening that id would start a blank page
              shellScope.launch {
                if (graph.safeIo { pages.page(id) } == null) Toast.makeText(graph.app, "หน้านี้ถูกลบไปแล้ว", Toast.LENGTH_SHORT).show()
                else { chatOpen = false; openPageIsNew = false; openPageId = id }
              }
            },
            onOpenAttachment = { target ->
              shellScope.launch {
                if (graph.safeIo { pages.page(target.pageId) } == null) {
                  Toast.makeText(graph.app, "หน้านี้ถูกลบไปแล้ว", Toast.LENGTH_SHORT).show()
                } else {
                  openAttachment = target
                }
              }
            },
            onOpenLlmSettings = { llmFromChat = true; settingsPage.value = SettingsPage.LLM; settingsOpen = true },
            onStoredMain = { topicId, stored ->
              // never while an answer is being written, and only what is not on screen yet
              if (chatSession.id == ChatHistoryStore.MAIN_SESSION_ID && chatSession.topicId == topicId && chatTurns.lastOrNull()?.let { it.answer == null } != true) {
                val (older, newer) = ChatHistoryStore.unseen(chatTurns.mapNotNull { it.answer?.turnId }.toSet(), stored)
                if (older.isNotEmpty() || newer.isNotEmpty()) chatTurns = older.map { ChatTurn(it.question, it) } + chatTurns + newer.map { ChatTurn(it.question, it) }
              }
            },
            // unpaired: this opens the intro, which links straight into Settings -> เชื่อมคอม
            onOpenPcTasks = { a2aOpen = true },
            onOpenTalk = { soonPath = listOf(SoonPage.TALK.name) },
            contextLabel = askPage?.title?.ifBlank { "หน้าไม่มีชื่อ" } ?: NavItems[tab].label,
            pinnedPage = askPage,
            proactiveOpenVersion = proactiveOpenVersion,
            onBack = { chatOpen = false },
          )
        }
      }
    }
  }
}

@Composable
private fun PlusTab(graph: AppGraph, activity: FragmentActivity, onClose: () -> Unit) {
  val state by graph.billing.ui.collectAsState()
  val scope = rememberCoroutineScope()
  LaunchedEffect(Unit) { graph.billing.refresh() } // fresh prices and status each time it opens
  PlusScreen(
    state,
    onBuy = { graph.billing.buy(activity, it) },
    onRestore = { scope.launch { graph.billing.restore() } },
    onBack = onClose,
    contentPadding = FullScreenPadding,
  )
}

@Composable
private fun SettingsTab(
  pageState: MutableState<SettingsPage>,
  graph: AppGraph,
  activity: FragmentActivity,
  onOpenModels: () -> Unit,
  onProfileChanged: (ProfileRecord) -> Unit,
  onLlmBack: () -> Unit,
  onHabitsBack: () -> Unit,
  onClose: () -> Unit,
  onOpenMyData: () -> Unit,
  onOpenPlus: () -> Unit,
  onOpenSoon: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  var state by remember { mutableStateOf<SettingsUiState?>(null) }
  val finishedChat by graph.downloader.finishedChat.collectAsState()
  val imp by graph.importer.state.collectAsState()

  LaunchedEffect(finishedChat, imp?.done) {
    val choice = finishedChat
    val imported = imp?.takeIf { it.done }?.fileName
    val installed = withContext(Dispatchers.IO) { graph.installedModels() }
    val nanoStatus = activeNanoStatus(graph)
    val loaded = graph.safeIo {
      if (choice != null) modelManager.activateIfNoneReady(ActiveModel.Catalog(choice), installed, nanoStatus)
      if (imported != null) modelManager.activateIfNoneReady(ActiveModel.Imported(imported), installed, nanoStatus)
      modelManager.loadSettings(installed, nanoStatus = nanoStatus)
    } ?: return@LaunchedEffect
    state = state?.copy(activeModelLabel = loaded.activeModelLabel) ?: loaded
  }

  fun update(then: (ProfileRecord) -> Unit = {}, block: ModelManagerPresenter.(List<InstalledModelRecord>, GeminiNanoStatus) -> SettingsUiState) {
    scope.launch {
      val installed = withContext(Dispatchers.IO) { graph.installedModels() }
      val nanoStatus = activeNanoStatus(graph)
      graph.safeIo { modelManager.block(installed, nanoStatus) to profile.load() }?.let { (ui, rec) ->
        state = ui
        onProfileChanged(rec)
        then(rec)
      }
    }
  }

  // P5.2: a brief is saved on only after the OS grants POST_NOTIFICATIONS; denied = it stays off
  val syncBriefs: (ProfileRecord) -> Unit = { com.bbpillow.haku.platform.notify.BriefWorker.sync(activity, it) }
  var askingBrief by remember { mutableStateOf<com.bbpillow.haku.surface.settings.BriefKind?>(null) }
  val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    val kind = askingBrief ?: return@rememberLauncherForActivityResult
    askingBrief = null
    if (granted) update(syncBriefs) { installed, nano -> setBrief(kind, true, installed, nano) }
    else Toast.makeText(activity, "ต้องอนุญาตการแจ้งเตือนก่อน เปิดได้ในการตั้งค่าเครื่อง", Toast.LENGTH_LONG).show()
  }

  // P5.8 notification access lives in system settings: re-read it every time the user comes back from there
  fun listenerOn() = androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(activity).contains(activity.packageName)
  var notifOn by remember { mutableStateOf(listenerOn()) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) notifOn = listenerOn() }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  // P2.2 / PDPA s.19: capture is turned off as easily as it was turned on
  var capturing by remember { mutableStateOf(CaptureController.isEnabled(activity)) }
  val startCapture = {
    if (AppStart.shouldStartCapture(grantedKinds(activity))) {
      CaptureController.start(activity)
      capturing = true
    } else {
      Toast.makeText(activity, "ต้องอนุญาตตำแหน่งกับการเคลื่อนไหว หรือปฏิทินก่อน", Toast.LENGTH_LONG).show()
    }
  }
  val capturePermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startCapture() }
  var page by pageState
  val subPages = rememberSaveableStateHolder() // back from a sub-page lands where the list was, not at its top
  BackHandler(enabled = page != SettingsPage.MAIN) {
    when (page) {
      SettingsPage.LLM -> onLlmBack()
      SettingsPage.HABITS -> onHabitsBack()
      else -> page = SettingsPage.MAIN
    }
  }
  when (page) {
    SettingsPage.EXTENSIONS -> return ExtensionsTab(graph) { page = SettingsPage.MAIN }
    SettingsPage.LLM -> return LlmSettingsHost(graph, onOpenModels, onLlmBack)
    SettingsPage.AUDIT -> return AuditTab(graph) { page = SettingsPage.MAIN }
    SettingsPage.EXTERNAL_AI -> return ExternalAiHost(graph) { page = SettingsPage.MAIN }
    SettingsPage.PC_CONNECT -> return PcConnectHost(graph, activity) { page = SettingsPage.MAIN }
    SettingsPage.HEALTH -> return HealthHost(graph, FullScreenPadding) { page = SettingsPage.MAIN }
    SettingsPage.INSPECTOR -> return ContextInspectorScreen(graph.lastContext.last.collectAsState().value, onBack = { page = SettingsPage.MAIN }, contentPadding = FullScreenPadding)
    SettingsPage.PRIVACY -> return PrivacyNoticeScreen(onBack = { page = SettingsPage.MAIN }, contentPadding = FullScreenPadding)
    SettingsPage.LICENSES -> return LicensesScreen(
      onBack = { page = SettingsPage.MAIN },
      loadText = { asset ->
        withContext(Dispatchers.IO) { runCatching { activity.assets.open("licenses/$asset").bufferedReader().use { it.readText() } }.getOrNull() }
      },
      contentPadding = FullScreenPadding,
    )
    SettingsPage.NOTIFICATION_APPS -> return NotificationAppsHost(graph, activity, notifOn) { page = SettingsPage.MAIN }
    SettingsPage.BACKUP -> return BackupHost(graph, activity) { page = SettingsPage.MAIN }
    SettingsPage.HABITS -> return HabitHost(graph, onHabitsBack)
    SettingsPage.MAIN, SettingsPage.STYLE, SettingsPage.BRIEF -> Unit
  }

  val s = state ?: return
  val onNickname = { n: String ->
    val nextStyle = s.style.copy(nickname = n.take(ProfileStore.MAX_NICKNAME))
    state = s.copy(style = nextStyle, stylePreview = OnboardingPresenter.preview(nextStyle))
    scope.launch {
      graph.safeIo {
        modelManager.setNickname(n, emptyList())
        profile.load()
      }?.let(onProfileChanged)
    }
    Unit
  }
  val onToggleBrief = { kind: com.bbpillow.haku.surface.settings.BriefKind, on: Boolean ->
    if (on && !NotifyAccess.granted(activity)) {
      askingBrief = kind
      notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    } else {
      update(syncBriefs) { installed, nano -> setBrief(kind, on, installed, nano) }
    }
  }
  val onPickBriefTime = { kind: com.bbpillow.haku.surface.settings.BriefKind ->
    val rawTime = when (kind) {
      com.bbpillow.haku.surface.settings.BriefKind.MORNING -> s.morningBriefTime
      com.bbpillow.haku.surface.settings.BriefKind.AFTERNOON -> s.afternoonBriefTime
      com.bbpillow.haku.surface.settings.BriefKind.EVENING -> s.eveningBriefTime
    }
    val current = com.bbpillow.haku.surface.settings.DailyBrief.parseMinute(rawTime) ?: 0
    android.app.TimePickerDialog(activity, { _, h, m -> update(syncBriefs) { installed, nano -> setBriefTime(kind, h * 60 + m, installed, nano) } }, current / 60, current % 60, true).show()
  }
  val backToMain = { page = SettingsPage.MAIN }
  when (page) {
    SettingsPage.STYLE -> return StyleSettingsScreen(
      s, backToMain,
      onParticle = { p -> update { installed, nano -> setParticle(p, installed, nano) } },
      onAddress = { a -> update { installed, nano -> setAddress(a, installed, nano) } },
      onNickname = onNickname,
      contentPadding = FullScreenPadding,
    )
    SettingsPage.BRIEF -> return BriefSettingsScreen(s, backToMain, onToggleBrief, onPickBriefTime, contentPadding = FullScreenPadding)
    else -> Unit
  }
  val entitlements by graph.billing.entitlements.collectAsState()
  subPages.SaveableStateProvider("main") {
    SettingsScreen(
      state = s,
      notificationAccessOn = notifOn,
      onOpenNotificationAccess = { page = SettingsPage.NOTIFICATION_APPS },
      onOpenExtensions = { page = SettingsPage.EXTENSIONS },
      onOpenAudit = { page = SettingsPage.AUDIT },
      onOpenInspector = { page = SettingsPage.INSPECTOR },
      onOpenExternalAi = { page = SettingsPage.EXTERNAL_AI },
      pcConnectOn = graph.pcConnect.state.collectAsState().value.enabled ||
        graph.aiChatConnect.state.collectAsState().value.enabled,
      onOpenPcConnect = { page = SettingsPage.PC_CONNECT },
      onOpenHealth = { page = SettingsPage.HEALTH },
      onOpenPrivacyNotice = { page = SettingsPage.PRIVACY },
      onOpenLicenses = { page = SettingsPage.LICENSES },
      onOpenStyle = { page = SettingsPage.STYLE },
      onOpenBrief = { page = SettingsPage.BRIEF },
      onOpenHabits = { page = SettingsPage.HABITS },
      onOpenMyData = onOpenMyData,
      onOpenBackup = { page = SettingsPage.BACKUP },
      onOpenPlus = onOpenPlus,
      onOpenSoon = onOpenSoon,
      planLabel = if (entitlements.plan == com.bbpillow.haku.capture.stats.Plan.PLUS) "Plus" else "ระดับฟรี",
      onBack = onClose,
      onOpenLlmSettings = { page = SettingsPage.LLM },
      onToggleLock = { enabled ->
        if (enabled) {
          if (!BiometricLock.available(activity)) {
            Toast.makeText(activity, "ตั้งล็อกหน้าจอหรือสแกนนิ้วในการตั้งค่าเครื่องก่อน", Toast.LENGTH_LONG).show()
          } else {
            BiometricLock.prompt(activity, "เปิดล็อก Haku") { ok -> if (ok) update { installed, nano -> setLock(true, installed, nano) } }
          }
        } else {
          update { installed, nano -> setLock(false, installed, nano) }
        }
      },
      captureOn = capturing,
      onToggleCapture = { on ->
        when {
          !on -> { CaptureController.stop(activity); capturing = false }
          AppStart.shouldStartCapture(grantedKinds(activity)) -> startCapture()
          else -> capturePermissions.launch(CAPTURE_KINDS.flatMap(::manifestNames).toTypedArray())
        }
      },
      contentPadding = FullScreenPadding,
    )
  }
}

private val CAPTURE_KINDS = listOf(PermissionKind.LOCATION, PermissionKind.ACTIVITY, PermissionKind.CALENDAR)

private enum class SettingsPage { MAIN, STYLE, BRIEF, HABITS, EXTENSIONS, AUDIT, INSPECTOR, EXTERNAL_AI, PC_CONNECT, HEALTH, PRIVACY, LICENSES, LLM, NOTIFICATION_APPS, BACKUP }

/** P5.8: one switch per chat app, each saved at once. The listener reads the same store. */
@Composable
private fun NotificationAppsHost(graph: AppGraph, activity: FragmentActivity, systemAccessOn: Boolean, onBack: () -> Unit) {
  LaunchedEffect(systemAccessOn) { if (systemAccessOn) graph.needNotifications.value = true } // an offer is a notification too
  val apps = remember { NotificationAppsPrefs(activity) }
  var enabled by remember { mutableStateOf(apps.enabled()) }
  NotificationAppsScreen(
    apps = NotificationApps.ALL,
    enabled = enabled,
    systemAccessOn = systemAccessOn,
    onToggle = { packageName, on ->
      apps.setEnabled(packageName, on)
      enabled = apps.enabled()
    },
    onOpenSystemAccess = {
      // straight to Haku's own switch (API 30+); a skin without that page gets the full listener list
      val detail = android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
        android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
        android.content.ComponentName(activity, com.bbpillow.haku.platform.capture.HakuNotificationListener::class.java).flattenToString(),
      )
      try {
        activity.startActivity(detail)
      } catch (e: android.content.ActivityNotFoundException) {
        activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
      }
    },
    onBack = onBack,
    contentPadding = FullScreenPadding,
  )
}

/** P3.8 step 0: the LLM settings page. Each change is saved at once through [AppGraph.applyLlmSettings]. */
@Composable
private fun LlmSettingsHost(graph: AppGraph, onOpenModels: () -> Unit, onBack: () -> Unit) {
  var settings by remember { mutableStateOf(graph.llmSettings.load()) }
  val metrics by graph.llmMetrics.collectAsState()
  val notice by graph.llmNotice.collectAsState()
  // a step-down saves a smaller context behind the screen's back: re-read whenever a notice comes
  LaunchedEffect(notice) { settings = graph.llmSettings.load() }
  var modelLabel by remember { mutableStateOf(ModelManagerPresenter.NO_MODEL_LABEL) }
  LaunchedEffect(Unit) {
    val installed = withContext(Dispatchers.IO) { graph.installedModels() }
    val nanoStatus = activeNanoStatus(graph)
    modelLabel = graph.safeIo { modelManager.activeModelLabel(installed, nanoStatus = nanoStatus) } ?: ModelManagerPresenter.NO_MODEL_LABEL
  }
  val apply = { new: LlmSettings -> settings = new; graph.applyLlmSettings(new) }
  LlmSettingsScreen(
    state = LlmSettingsPresenter.state(settings, graph.llmSettings.totalMemBytes, modelLabel, metrics, notice),
    onBack = onBack,
    onOpenModels = onOpenModels,
    onChange = apply,
    onResetDefaults = { apply(LlmDefaults.forDevice(graph.llmSettings.totalMemBytes)) },
    contentPadding = FullScreenPadding,
  )
}

@Composable
private fun ExtensionsTab(graph: AppGraph, onBack: () -> Unit) {
  val scope = rememberCoroutineScope()
  var servers by remember { mutableStateOf<List<McpServerRecord>>(emptyList()) }
  var serversWithKey by remember { mutableStateOf(emptySet<String>()) }
  // re-read together: the screen only ever learns which servers have a key, never the key
  suspend fun reload() {
    graph.safeIo { mcpServers.all().let { list -> list to list.filter { mcpKeys.find(it.url) != null }.map { it.url }.toSet() } }
      ?.let { (list, withKey) -> servers = list; serversWithKey = withKey }
  }
  var adding by remember { mutableStateOf(false) }
  var addError by remember { mutableStateOf<String?>(null) }
  var addedServer by remember { mutableStateOf<McpServerRecord?>(null) }
  // ponytail: built-ins always on for now, show switch disabled with "เปิดอยู่เสมอ"
  val context = LocalContext.current
  var imported by remember { mutableStateOf<List<SkillRecord>>(emptyList()) }
  var importing by remember { mutableStateOf(false) }
  var importError by remember { mutableStateOf<String?>(null) }
  suspend fun reloadSkills() {
    graph.safeIo { skills.all() }?.let { imported = it }
  }
  fun importSkill(read: suspend () -> Unit) {
    if (importing) return
    importing = true
    importError = null
    scope.launch {
      try {
        read()
        reloadSkills()
        Toast.makeText(context, "เพิ่มทักษะแล้ว", Toast.LENGTH_SHORT).show()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        importError = e.message ?: "เพิ่มทักษะไม่สำเร็จ"
        Toast.makeText(context, importError, Toast.LENGTH_LONG).show()
      } finally {
        importing = false
      }
    }
  }
  val pickSkill = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) importSkill { graph.importSkill(withContext(Dispatchers.IO) { readSkillFile(context, uri) }) }
  }
  val skillList = BuiltInSkills.ALL + imported
  LaunchedEffect(Unit) { reload(); reloadSkills() }
  var llm by remember { mutableStateOf(graph.llmSettings.load()) }
  ExtensionsScreen(
    picksTools = llm.picksTools && ChatModes.canPickTools(llm.contextTokens),
    picksToolsBlocked = ChatModes.AGENT_NEEDS_CONTEXT.takeUnless { ChatModes.canPickTools(llm.contextTokens) },
    onTogglePicksTools = { on -> llm = llm.copy(picksTools = on).also(graph.llmSettings::save) },
    skills = skillList,
    servers = servers,
    adding = adding,
    addError = addError,
    addedServer = addedServer,
    onBack = onBack,
    onToggleTool = { url, tool, enabled ->
      scope.launch {
        graph.safeIo {
          mcpServers.setToolEnabled(url, tool, enabled)
          mcpServers.all()
        }?.let { servers = it }
      }
    },
    onRemoveServer = { url ->
      scope.launch {
        runCatching { graph.removeMcpServer(url) }.onFailure { if (it is CancellationException) throw it else Log.e("HakuShell", "remove server failed: ${it::class.simpleName}") }
        reload()
      }
    },
    onToggleAlwaysAllow = { url, tool, allow ->
      scope.launch {
        graph.safeIo {
          mcpServers.setToolAlwaysAllow(url, tool, allow)
          mcpServers.all()
        }?.let { servers = it }
      }
    },
    onToggleSkill = { name, on -> scope.launch { graph.safeIo { skills.setEnabled(name, on) }; reloadSkills() } },
    onDeleteSkill = { name -> scope.launch { graph.safeIo { skills.remove(name) }; reloadSkills() } },
    onPickSkillFile = { pickSkill.launch(arrayOf("text/*", "application/octet-stream")) },
    onImportSkillUrl = { url -> importSkill { graph.importSkillFrom(url) } },
    importingSkill = importing,
    importSkillError = importError,
    onDismissImportSkill = { importError = null },
    serversWithKey = serversWithKey,
    onConnectServer = { url, apiKey ->
      adding = true
      addError = null
      addedServer = null
      scope.launch {
        try {
          addedServer = graph.addMcpServer(url, apiKey)
          reload()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          addError = e.message ?: "เชื่อมต่อบริการไม่สำเร็จ"
          reload() // a failure after the save leaves the tools off: show that
        } finally {
          adding = false
        }
      }
    },
    onDismissAdd = {
      addError = null
      addedServer = null
    },
    contentPadding = FullScreenPadding,
  )
}

/** P4.8 the user's own AI service. The key is written, never shown again. */
@Composable
private fun ExternalAiHost(graph: AppGraph, onBack: () -> Unit) {
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  var config by remember { mutableStateOf<com.bbpillow.haku.network.ExternalAiConfig?>(null) }
  var hasKey by remember { mutableStateOf(false) }
  suspend fun reload() = withContext(Dispatchers.IO) {
    config = graph.externalAiConfig.load()
    hasKey = graph.externalAiKey.load() != null
  }
  LaunchedEffect(Unit) { reload() }
  com.bbpillow.haku.surface.settings.ExternalAiScreen(
    config = config,
    hasKey = hasKey,
    onSave = { baseUrl, model, apiKey ->
      scope.launch {
        try {
          withContext(Dispatchers.IO) {
            // the key belongs to one host: a new host starts without it, and the new key is written last
            val old = graph.externalAiConfig.load()
            val sameHost = old != null && ExternalAiUrls.hostOf(old.baseUrl) == ExternalAiUrls.hostOf(ExternalAiUrls.validateBaseUrl(baseUrl))
            require(apiKey != null || sameHost) { "เปลี่ยนบริการแล้ว ต้องใส่กุญแจของบริการใหม่" }
            if (!sameHost) graph.externalAiKey.clear()
            graph.externalAiConfig.save(com.bbpillow.haku.network.ExternalAiConfig(baseUrl, model, enabled = true))
            if (apiKey != null) graph.externalAiKey.save(apiKey)
          }
          reload()
          Toast.makeText(context, "บันทึกแล้ว พิมพ์ @ai ในแชทเพื่อถาม", Toast.LENGTH_LONG).show()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Toast.makeText(context, e.message ?: "บันทึกไม่สำเร็จ", Toast.LENGTH_LONG).show()
        }
      }
    },
    onRemove = {
      scope.launch {
        withContext(Dispatchers.IO) { graph.externalAiKey.clear(); graph.externalAiConfig.clear() }
        reload()
      }
    },
    onBack = onBack,
    contentPadding = FullScreenPadding,
  )
}

/** Same cap as a downloaded skill. */
private fun readSkillFile(context: android.content.Context, uri: android.net.Uri): String {
  val max = com.bbpillow.haku.platform.skill.SkillUrlFetcher.MAX_BYTES
  val out = java.io.ByteArrayOutputStream()
  val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("เปิดไฟล์ไม่ได้")
  input.use { stream ->
    val buf = ByteArray(8 * 1024)
    while (true) {
      val n = stream.read(buf)
      if (n < 0) break
      out.write(buf, 0, n)
      if (out.size() > max) throw java.io.IOException("ไฟล์ใหญ่เกิน 64 KB")
    }
  }
  return out.toByteArray().decodeToString()
}

/** P4.1 audit log + emergency stop. The stop flag survives process death (AppGraph.actionGate). */
@Composable
private fun AuditTab(graph: AppGraph, onBack: () -> Unit) {
  val gate = graph.actionGate
  val stopped by gate.stopped.collectAsState()
  var records by remember { mutableStateOf<List<com.bbpillow.haku.action.AuditRecord>>(emptyList()) }
  LaunchedEffect(stopped) { graph.safeIo { audit.recent(AUDIT_PAGE) }?.let { records = it } }
  var counts by remember { mutableStateOf<com.bbpillow.haku.thinking.routing.RoutingCountsOutput?>(null) }
  LaunchedEffect(Unit) { counts = graph.safeIo { routingStats.counts() } }
  com.bbpillow.haku.surface.action.AuditScreen(
    records = records,
    extra = counts?.let { c -> { com.bbpillow.haku.surface.settings.RoutingStatsCard(c) } },
    stopped = stopped,
    onToggleStop = { stop -> if (stop) gate.stopAll() else gate.resume() },
    onBack = onBack,
    contentPadding = FullScreenPadding,
  )
}

private const val AUDIT_PAGE = 200

@Composable
private fun ModelManagerTab(
  graph: AppGraph,
  activity: FragmentActivity,
  onProfileChanged: (ProfileRecord) -> Unit,
  onClose: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val dl by graph.downloader.state.collectAsState()
  val dlQueued by graph.downloader.queued.collectAsState()
  val dlErrors by graph.downloader.errors.collectAsState()
  val imp by graph.importer.state.collectAsState()
  val nano by graph.nanoAvailability.state.collectAsState()
  val nanoHasCollector by graph.nanoAvailability.hasCollector.collectAsState()
  var state by remember { mutableStateOf<ModelManagerUiState?>(null) }
  var message by remember { mutableStateOf<String?>(null) }
  var ask by remember { mutableStateOf<DownloadAsk?>(null) }

  suspend fun refresh(
    activateChoice: ModelChoice? = null,
    activateImport: String? = null,
    activateNano: Boolean = false,
    forceRefreshNano: Boolean = false,
  ) {
    val ram = graph.ramGb()
    val installed = withContext(Dispatchers.IO) { graph.installedModels() }
    val nanoStatus = graph.nanoStatus(forceRefresh = forceRefreshNano)
    val nanoInput = graph.nanoAvailability.state.value.let {
      if (it.status == nanoStatus) it else it.copy(status = nanoStatus)
    }
    val currentDl = graph.downloader.state.value
    val dlInput = currentDl?.let { DownloadProgressInput(it.choice, it.fraction, it.paused, it.done, error = null) }
    val currentQueued = graph.downloader.queued.value
    val currentErrors = graph.downloader.errors.value
    val currentImp = graph.importer.state.value
    val nanoOwned = graph.nanoAvailability.hasCollector.value
    graph.safeIo {
      if (activateChoice != null) modelManager.activateIfNoneReady(ActiveModel.Catalog(activateChoice), installed, nanoStatus)
      if (activateImport != null) modelManager.activateIfNoneReady(ActiveModel.Imported(activateImport), installed, nanoStatus)
      if (activateNano) modelManager.activateIfNoneReady(ActiveModel.GeminiNano, installed, nanoStatus)
      modelManager.load(
        ramGb = ram,
        installed = installed,
        download = dlInput,
        importingFileName = currentImp?.takeIf { !it.done && it.error == null }?.fileName,
        importFraction = currentImp?.takeIf { !it.done && it.error == null }?.fraction ?: 0f,
        message = message ?: currentImp?.error ?: nanoInput.error,
        geminiNano = nanoInput,
        queued = currentQueued,
        downloadErrors = currentErrors,
        nanoOwnedByHaku = nanoOwned,
      ) to profile.load()
    }?.let { (ui, rec) ->
      state = ui
      onProfileChanged(rec)
    }
  }

  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        scope.launch { refresh(forceRefreshNano = true) }
      }
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(nano.status, nanoHasCollector) {
    if (nano.status == GeminiNanoStatus.DOWNLOADING && !nanoHasCollector) {
      while (true) {
        kotlinx.coroutines.delay(3_000L)
        val updated = graph.nanoStatus(forceRefresh = true)
        refresh()
        if (updated != GeminiNanoStatus.DOWNLOADING) break
      }
    }
  }

  var prevNanoStatus by remember { mutableStateOf<GeminiNanoStatus?>(null) }
  LaunchedEffect(nano.status, nano.error) {
    val wasDownloading = prevNanoStatus == GeminiNanoStatus.DOWNLOADING
    prevNanoStatus = nano.status
    if (nano.error != null) {
      message = nano.error
      Toast.makeText(activity, nano.error, Toast.LENGTH_LONG).show()
      graph.nanoAvailability.clearError()
    }
    refresh(activateNano = wasDownloading && nano.status == GeminiNanoStatus.AVAILABLE)
  }

  LaunchedEffect(nano.fraction) {
    val s = state ?: return@LaunchedEffect
    state = s.copy(
      models = s.models.map { card ->
        if (card.isBuiltInSystem && card.status == ModelStatus.DOWNLOADING) {
          card.copy(downloadFraction = nano.fraction)
        } else {
          card
        }
      },
    )
  }

  var lastSeenErrors by remember { mutableStateOf<Map<ModelChoice, String>>(emptyMap()) }
  LaunchedEffect(dlErrors) {
    val newError = dlErrors.entries.firstOrNull { (k, v) -> lastSeenErrors[k] != v }?.value
    lastSeenErrors = dlErrors
    if (newError != null) {
      Toast.makeText(activity, "ดาวน์โหลดหยุด: $newError", Toast.LENGTH_LONG).show()
    }
    refresh()
  }

  var prevDlChoice by remember { mutableStateOf<ModelChoice?>(null) }
  LaunchedEffect(dl?.choice, dl?.paused, dl?.done, dlQueued) {
    val current = dl
    val finishedChoice = current?.takeIf { it.done }?.choice
      ?: prevDlChoice?.takeIf { prev ->
        prev != current?.choice && withContext(Dispatchers.IO) { graph.downloader.file(prev).exists() }
      }
    prevDlChoice = current?.choice
    refresh(activateChoice = finishedChoice)
  }

  LaunchedEffect(dl?.fraction) {
    val current = dl ?: return@LaunchedEffect
    if (current.done || current.error != null) return@LaunchedEffect
    val s = state ?: return@LaunchedEffect
    state = s.copy(
      models = s.models.map { card ->
        if (card.choice == current.choice && card.status == ModelStatus.DOWNLOADING) {
          card.copy(downloadFraction = current.fraction, downloadPaused = current.paused)
        } else {
          card
        }
      },
    )
  }

  LaunchedEffect(imp?.fileName, imp?.done, imp?.error) {
    val current = imp ?: return@LaunchedEffect
    if (current.error != null) {
      message = current.error
      Toast.makeText(activity, current.error, Toast.LENGTH_LONG).show()
      graph.importer.clearError()
    }
    refresh(activateImport = current.takeIf { it.done }?.fileName)
  }

  LaunchedEffect(imp?.fraction) {
    val current = imp ?: return@LaunchedEffect
    if (current.done || current.error != null) return@LaunchedEffect
    state = state?.copy(importingFileName = current.fileName, importFraction = current.fraction)
  }

  fun clearErrors(choice: ModelChoice? = null) {
    message = null
    if (choice != null) graph.downloader.clearError(choice) else graph.downloader.clearError()
    graph.importer.clearError()
    graph.nanoAvailability.clearError()
  }

  val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) {
      clearErrors()
      graph.importer.import(uri) { importedName ->
        scope.launch { refresh(activateImport = importedName) }
      }
    }
  }

  val s = state ?: return
  fun startDownload(choice: ModelChoice, allowMetered: Boolean) {
    clearErrors(choice)
    graph.downloader.start(choice, allowMetered)
    scope.launch { refresh() }
  }
  DownloadConfirmDialog(ask, onConfirm = { choice, allowMetered -> ask = null; startDownload(choice, allowMetered) }, onDismiss = { ask = null })
  ModelManagerScreen(
    state = s,
    onBack = onClose,
    onDownload = { choice -> ask = DownloadAsk(choice, isMeteredNetwork(activity)) },
    onPauseResume = { choice, pause ->
      when {
        pause -> graph.downloader.pause(choice)
        isMeteredNetwork(activity) -> ask = DownloadAsk(choice, metered = true)
        else -> startDownload(choice, allowMetered = false)
      }
    },
    onCancelQueue = { choice ->
      graph.downloader.cancelQueued(choice)
      scope.launch { refresh() }
    },
    onSetActive = { target ->
      clearErrors()
      scope.launch {
        val ram = graph.ramGb()
        val installed = withContext(Dispatchers.IO) { graph.installedModels() }
        val currentDl = graph.downloader.state.value
        val dlInput = currentDl?.let { DownloadProgressInput(it.choice, it.fraction, it.paused, it.done, error = null) }
        val nanoStatus = graph.nanoStatus()
        val nanoInput = graph.nanoAvailability.state.value.let {
          if (it.status == nanoStatus) it else it.copy(status = nanoStatus)
        }
        if (target == ActiveModel.GeminiNano) graph.warmth.stop()
        graph.safeIo {
          modelManager.setActive(
            target = target,
            ramGb = ram,
            installed = installed,
            download = dlInput,
            geminiNano = nanoInput,
            queued = graph.downloader.queued.value,
            downloadErrors = graph.downloader.errors.value,
            nanoOwnedByHaku = graph.nanoAvailability.hasCollector.value,
          ) to profile.load()
        }?.let { (ui, rec) ->
          state = ui
          onProfileChanged(rec)
        }
      }
    },
    onDelete = { card ->
      clearErrors(card.choice)
      scope.launch {
        val choice = card.choice
        if (choice != null) graph.downloader.delete(choice) else if (!card.isBuiltInSystem) graph.importer.delete(card.fileName)
        // the vectors are derived from the user's diary and pages by this model: they go with it (PDPA review stage 3, finding 3)
        if (choice?.kind == ModelKind.EMBEDDING) {
          graph.safeIo {
            vectors.clear()
            pageChunks.clearVectors()
          }
          graph.clearRouteCache(all = true)
        }
        val ram = graph.ramGb()
        val installed = withContext(Dispatchers.IO) { graph.installedModels() }
        val currentDl = graph.downloader.state.value
        val dlInput = currentDl?.let { DownloadProgressInput(it.choice, it.fraction, it.paused, it.done, error = null) }
        val nanoStatus = graph.nanoStatus()
        val nanoInput = graph.nanoAvailability.state.value.let {
          if (it.status == nanoStatus) it else it.copy(status = nanoStatus)
        }
        graph.safeIo {
          modelManager.deleteModel(
            deleted = card.ref,
            ramGb = ram,
            installedAfterDelete = installed,
            download = dlInput,
            geminiNano = nanoInput,
            queued = graph.downloader.queued.value,
            downloadErrors = graph.downloader.errors.value,
            nanoOwnedByHaku = graph.nanoAvailability.hasCollector.value,
          ) to profile.load()
        }?.let { (ui, rec) ->
          state = ui
          onProfileChanged(rec)
        }
      }
    },
    onImport = {
      clearErrors()
      importPicker.launch(arrayOf("*/*"))
    },
    onDownloadNano = {
      clearErrors()
      graph.nanoAvailability.startDownload()
    },
    contentPadding = FullScreenPadding,
  )
}

@Composable
private fun HomeTab(
  graph: AppGraph,
  isCapturing: Boolean,
  tasksVersion: Int,
  onProfileChanged: (ProfileRecord) -> Unit,
  onOpenDay: (String) -> Unit,
  onOpenPlus: () -> Unit,
  onOpenStats: () -> Unit,
  onOpenTasks: () -> Unit,
  onOpenBoard: () -> Unit,
  onOpenCalendar: () -> Unit,
  onOpenTask: (String) -> Unit,
  onOpenMail: () -> Unit = {},
  onTasksChanged: () -> Unit = {},
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var state by remember { mutableStateOf<HomeBriefUiState?>(null) }
  var inviteVersion by remember { mutableIntStateOf(0) }
  val offersVersion by graph.offersVersion.collectAsState()
  val decisionsHandler = rememberOfferDecisionHandler(graph)
  fun enableAfternoonBrief() {
    scope.launch {
      val installed = withContext(Dispatchers.IO) { graph.installedModels() }
      val nanoStatus = activeNanoStatus(graph)
      val rec = graph.safeIo {
        modelManager.setBrief(BriefKind.AFTERNOON, true, installed, nanoStatus)
        profile.load()
      } ?: return@launch
      BriefWorker.sync(context, rec)
      onProfileChanged(rec)
      inviteVersion++
    }
  }
  val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) enableAfternoonBrief()
    else Toast.makeText(context, "ต้องอนุญาตการแจ้งเตือนก่อน เปิดได้ในการตั้งค่าเครื่อง", Toast.LENGTH_LONG).show()
  }
  // back in the foreground: the greeting, the next appointment and the counts all follow the clock
  var resumes by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  // reload when the plan, offers, tasks, or invite choice change (file read at start, a purchase, a restore)
  val entitlements by graph.billing.entitlements.collectAsState()
  LaunchedEffect(entitlements.plan, offersVersion, tasksVersion, resumes, inviteVersion) {
    val now = System.currentTimeMillis()
    state = graph.safeIo {
      syncCalendar(now)
      // the brief reads yesterday in the morning and today later on; write both before reading
      compose(graph.today(now - DAY_MS))
      compose(graph.today(now))
      val p = profile.load()
      val showInvite = p.onboarded && !p.afternoonBriefOn && !p.afternoonInviteDismissed
      home.load(now, p.style, showAfternoonInvite = showInvite)
    }
  }
  val todayMail = rememberTodayMail(graph, resumes)
  val s = state ?: return
  val mail = todayMail ?: return
  HomeBriefScreen(
    s,
    isCapturing = isCapturing,
    onOpenDay = onOpenDay,
    contentPadding = TabPadding,
    onOpenPlus = onOpenPlus,
    onOpenStats = onOpenStats,
    onOpenTasks = onOpenTasks,
    onOpenBoard = onOpenBoard,
    onOpenCalendar = onOpenCalendar,
    onOpenTask = onOpenTask,
    onConfirmDecision = decisionsHandler.onConfirm,
    onDismissDecision = decisionsHandler.onDismiss,
    decisionMessage = decisionsHandler.message,
    onEnableAfternoonInvite = {
      if (NotifyAccess.granted(context)) enableAfternoonBrief()
      else notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    },
    onDismissAfternoonInvite = {
      scope.launch {
        val installed = withContext(Dispatchers.IO) { graph.installedModels() }
        val nanoStatus = activeNanoStatus(graph)
        val rec = graph.safeIo {
          modelManager.dismissAfternoonInvite(installed, nanoStatus)
          profile.load()
        }
        if (rec != null) onProfileChanged(rec)
        inviteVersion++
      }
    },
    mailCard = { MailCard(graph, mail, resumes, onOpenAll = onOpenMail, onOpenTask = onOpenTask, onTasksChanged = onTasksChanged) },
  )
}

@Composable
private fun TaskEditTab(graph: AppGraph, id: String, onClosed: () -> Unit, onBack: () -> Unit) {
  val isNew = id == NEW_TASK
  var initial by remember(id) { mutableStateOf<TaskDraft?>(null) }
  var ready by remember(id) { mutableStateOf(isNew) }
  var reply by remember(id) { mutableStateOf(TaskReplyState()) }
  var assigneeEmail by remember(id) { mutableStateOf<String?>(null) }
  val offersVersion by graph.offersVersion.collectAsState()
  suspend fun reloadReply() {
    reply = TaskReplyState.of(graph.safeIo { tasksPresenter.draftOf(id) })
  }
  LaunchedEffect(id, offersVersion) {
    if (!isNew) {
      // the form is read once; a reply arriving later only refreshes the reply part, so typing is never wiped
      if (!ready) {
        val loaded = graph.safeIo { tasksPresenter.draftOf(id) to appointmentInvites.emailFor(id) }
        initial = loaded?.first
        assigneeEmail = loaded?.second
        if (initial == null) { onBack(); return@LaunchedEffect } // deleted since the widget drew it: back out, not a blank form
        reply = TaskReplyState.of(initial)
      } else {
        reloadReply()
      }
      ready = true
    }
  }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  var pickedContact by remember { mutableStateOf<Pair<String, String?>?>(null) }
  val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    pickedContact = readPickedContact(context, result.data?.data)
  }
  if (!ready) return
  val now = System.currentTimeMillis()
  val taskId = id.takeUnless { isNew }
  val syncReminders = { TaskReminderWorker.sync(context) }
  val sentOk: (TaskRecord?, () -> Unit) -> Unit = { saved, launchSend ->
    if (saved != null) {
      syncReminders()
      graph.needNotifications.value = true
      launchSend()
      onClosed()
    } else context.toastNotSaved()
  }
  TaskEditScreen(
    initial = initial,
    reply = reply,
    nowUtcMs = now,
    todayDay = graph.today(now),
    tomorrowDay = graph.today(now + DAY_MS),
    onSave = { draft ->
      scope.launch {
        if (graph.safeIo { tasksPresenter.save(taskId, draft) } == true) { syncReminders(); onClosed() } else context.toastNotSaved()
      }
    },
    onDelete = if (isNew) null else ({
      scope.launch {
        if (graph.safeIo { tasksPresenter.delete(id) } != null) {
          graph.bookedJobs.cancelForTask(id)
          TaskReminderWorker.cancelFor(context, id)
          syncReminders()
          onClosed()
        } else context.toastNotSaved()
      }
    }),
    onBack = onBack,
    tzOffsetMinutes = graph.tzOffsetMinutes,
    pickedContact = pickedContact,
    onConsumePickedContact = { pickedContact = null },
    onPickContact = {
      runCatching { contactPicker.launch(pickContactIntent()) }
        .onFailure { Toast.makeText(context, "ไม่พบแอปรายชื่อ", Toast.LENGTH_SHORT).show() }
    },
    onSendSms = { draft, body ->
      scope.launch {
        val channel = draft.sentChannel?.takeIf { it == "RCS" || it == "SMS" } ?: "SMS"
        val saved = graph.safeIo { tasksPresenter.recordSent(taskId, draft, channel = channel, appPackage = "messages") }
        val sentBody = TaskRules.withStoredCode(body, draft.code, saved?.code)
        sentOk(saved) { launchSmsOrRcs(context, saved?.assigneePhone ?: draft.assigneePhone.orEmpty(), sentBody) }
      }
    },
    onShareText = { draft, body ->
      scope.launch {
        val saved = graph.safeIo { tasksPresenter.recordSent(taskId, draft, channel = "LINE", appPackage = "share") }
        sentOk(saved) { launchShareText(context, TaskRules.withStoredCode(body, draft.code, saved?.code)) }
      }
    },
    assigneeEmail = assigneeEmail,
    onSendMail = assigneeEmail?.let { email ->
      { draft, body ->
        scope.launch {
          val saved = graph.safeIo { tasksPresenter.recordSent(taskId, draft, channel = "MAIL", appPackage = "mail") }
          val sentBody = TaskRules.withStoredCode(body, draft.code, saved?.code)
          val storedCode = saved?.code ?: draft.code.orEmpty()
          val baseTitle = saved?.title ?: draft.title.trim()
          val subject = if (storedCode.isNotBlank()) "$baseTitle [$storedCode]" else baseTitle
          sentOk(saved) { launchMail(context, email, subject, sentBody) }
        }
      }
    },
    // a reply to the assignee's reply only opens the composer: the task (reply, status) is left as it is
    onSendReply = { channel, target, body ->
      when {
        channel == "MAIL" || channel == "อีเมล" -> {
          val title = initial?.title?.trim().orEmpty()
          val codeSuffix = initial?.code?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
          launchMail(context, target ?: assigneeEmail.orEmpty(), "$title$codeSuffix", body)
        }
        channel == "LINE" -> launchShareText(context, body)
        else -> launchSmsOrRcs(context, target.orEmpty(), body)
      }
    },
    onClearReply = if (isNew) null else ({
      scope.launch {
        if (graph.safeIo { tasksPresenter.clearReply(id) } == true) reloadReply() else context.toastNotSaved()
      }
    }),
    onRejectReply = if (isNew) null else ({
      scope.launch {
        if (graph.safeIo { tasksPresenter.rejectReply(id) } == true) {
          syncReminders()
          reloadReply()
        } else context.toastNotSaved()
      }
    }),
    contentPadding = FullScreenPadding,
  )
}

@Composable
internal fun StatsTab(
  graph: AppGraph,
  onOpenPlus: () -> Unit,
  onBack: () -> Unit,
  contentPadding: PaddingValues = TabPadding,
) {
  var consentOpen by rememberSaveable { mutableStateOf(false) }
  var extras by remember { mutableStateOf<StatsExtrasState?>(null) }
  LaunchedEffect(consentOpen) { if (!consentOpen) extras = loadStatsExtras(graph) }
  BackHandler(enabled = consentOpen) { consentOpen = false }
  if (consentOpen) return HealthHost(graph, contentPadding) { consentOpen = false }
  var kind by rememberSaveable { mutableStateOf(PeriodKind.WEEK) }
  var state by remember { mutableStateOf<StatsUiState?>(null) }
  val entitlements by graph.billing.entitlements.collectAsState()
  LaunchedEffect(kind, entitlements.plan) {
    val now = System.currentTimeMillis()
    state = graph.safeIo { home.stats.load(kind, now, profile.load().style) }
  }
  val s = state ?: return
  StatsScreen(s, onSelect = { kind = it }, onOpenPlus = onOpenPlus, onBack = onBack, contentPadding = contentPadding, extra = extras?.let { x -> { StatsExtras(x) { consentOpen = true } } })
}

@Composable
private fun ChatTab(
  graph: AppGraph,
  /** Not LocalContext: inside the bottom sheet that is a theme wrapper, and casting it crashes. */
  activity: FragmentActivity,
  scope: CoroutineScope,
  turns: List<ChatTurn>,
  onTurns: (List<ChatTurn>) -> Unit,
  session: ChatSessionState,
  onSession: (ChatSessionState) -> Unit,
  parked: MutableMap<Long, List<ChatTurn>>,
  chatStop: ChatStop,
  onOpenDay: (String) -> Unit,
  onOpenPage: (String) -> Unit,
  onOpenAttachment: (PageCitationTarget.Attachment) -> Unit,
  onOpenLlmSettings: () -> Unit,
  /** Saved turns of this topic of the main chat: the shell adds those not on screen, if it is still the open one. */
  onStoredMain: (Long, List<ChatAnswerOutput>) -> Unit,
  onOpenPcTasks: () -> Unit,
  onOpenTalk: () -> Unit,
  contextLabel: String,
  pinnedPage: PageAsk? = null,
  proactiveOpenVersion: Int = 0,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  // read once per visit: the LLM page replaces this tab, so a changed context size re-reads on the way back
  val llmSettings = remember { graph.llmSettings.load() }
  val contextTokens = llmSettings.contextTokens
  val activeMode = ChatModes.of(llmSettings.picksTools, contextTokens)
  // "ถามจากหมวด" (plan M1): never on a page-pinned sheet, which already answers from its one page
  var askScope by remember { mutableStateOf(emptySet<String>()) }
  var scopeOptions by remember { mutableStateOf(emptyList<ChatScopeOption>()) }
  // agent folders (P3.9): a folder's `memory: category:` picks those chips, its standing prompt shapes general answers
  var categories by remember { mutableStateOf(emptyList<CategoryRecord>()) }
  var folders by remember { mutableStateOf(emptyList<AgentFolder>()) }
  var folderId by remember { mutableStateOf(AgentStore.DIARY) }
  var foldersLoaded by remember { mutableStateOf(false) }
  var replyingTo by remember { mutableStateOf<ChatTurn?>(null) }
  val folder = folders.firstOrNull { it.id == folderId }
  // fail closed: until the selected folder is known (or if reading it failed) no question may reach the diary
  val allowDiary = foldersLoaded && folder?.let(AgentTools::allowsDiary) == true
  val isMain = pinnedPage == null && session.id == ChatHistoryStore.MAIN_SESSION_ID
  /** The main chat's saved topics; [turns] holds only the open one. */
  var topics by remember { mutableStateOf(emptyList<ChatTopicSummary>()) }
  /** "เรื่องใหม่". In the main chat the topic so far folds away and the model (and the PC) start empty. */
  val startNewChat = {
    replyingTo = null
    val now = System.currentTimeMillis()
    if (pinnedPage == null && folderId == AgentStore.DIARY && session.id == ChatHistoryStore.MAIN_SESSION_ID) {
      graph.pcTasks.threads.topicSinceMs = now
      parked.park(session, turns)
      onTurns(emptyList())
      onSession(session.newTopic(now))
    } else {
      onTurns(emptyList())
      onSession(ChatSessionState(now))
    }
  }
  LaunchedEffect(session.id) { replyingTo = null }
  fun folderScope(f: AgentFolder?) = f?.let { AgentFormat.resolveCategories(it.agent.memory, categories).first }.orEmpty()
  // a category path the folder points at that no longer exists: say so once per folder per visit, then stay quiet
  val warnedFolders = remember { mutableSetOf<String>() }
  fun warnMissing(f: AgentFolder?, cats: List<CategoryRecord>) {
    if (f == null || !warnedFolders.add(f.id)) return
    AgentFormat.missingNotice(AgentFormat.resolveCategories(f.agent.memory, cats).second)?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
  }
  val pickAgent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    scope.launch {
      try {
        val (made, imported) = graph.importAgent(withContext(Dispatchers.IO) { readSkillFile(context, uri) })
        folders = graph.safeIo { agents.all() } ?: folders
        categories = graph.safeIo { pages.categories() } ?: categories
        folderId = made.id
        askScope = folderScope(made)
        startNewChat()
        Toast.makeText(context, AgentFormat.importNote(imported.copy(agent = made.agent), AgentFormat.resolveCategories(made.agent.memory, categories).second), Toast.LENGTH_LONG).show()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Toast.makeText(context, e.message ?: "นำเข้าแฟ้มไม่สำเร็จ", Toast.LENGTH_LONG).show()
      }
    }
  }
  var exportingFolder by remember { mutableStateOf<AgentFolder?>(null) }
  val exportAgent = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
    val target = exportingFolder
    exportingFolder = null
    if (uri == null || target == null) return@rememberLauncherForActivityResult
    scope.launch {
      val text = AgentFormat.write(target.agent)
      val written = withContext(Dispatchers.IO) {
        // the place the user picked can be gone, full or refuse writing (a cloud drive offline)
        runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null }.getOrDefault(false)
      }
      Toast.makeText(
        context,
        if (written) "ส่งออกไฟล์แล้ว" else "ส่งออกไม่สำเร็จ ลองเลือกที่เก็บอื่น",
        Toast.LENGTH_SHORT,
      ).show()
    }
  }
  LaunchedEffect(pinnedPage) {
    if (pinnedPage != null) {
      foldersLoaded = false
      return@LaunchedEffect
    }
    val (cats, all, selected) = graph.safeIo { Triple(pages.categories(), agents.all(), agents.selectedId()) } ?: return@LaunchedEffect
    categories = cats
    scopeOptions = PageProperties.pickerItems(cats).map { ChatScopeOption(it.id, PageProperties.breadcrumb(it.id, cats)) }
    folders = all
    folderId = selected
    askScope = folderScope(all.firstOrNull { it.id == selected })
    warnMissing(all.firstOrNull { it.id == selected }, cats)
    foldersLoaded = true
  }
  var modelLabel by remember { mutableStateOf(ModelManagerPresenter.NO_MODEL_LABEL) }
  // the calendar insert finishes after recomposition; read the latest turns so a question asked meanwhile is kept
  val latestTurns by rememberUpdatedState(turns)
  val latestSession by rememberUpdatedState(session)
  val latestStartNewChat by rememberUpdatedState(startNewChat)
  // One main chat for the diary folder. Another agent folder reads other things, so it keeps chats of its own.
  val answering = turns.lastOrNull()?.let { it.answer == null } == true
  val mainVersion by graph.mainChatVersion.collectAsState()
  var mainRestored by remember { mutableStateOf(false) }
  LaunchedEffect(foldersLoaded, folderId, session.id, session.topicId, turns.isEmpty(), pinnedPage, mainVersion, answering) {
    if (pinnedPage != null || !foldersLoaded || answering) return@LaunchedEffect
    val main = session.id == ChatHistoryStore.MAIN_SESSION_ID
    val now = System.currentTimeMillis()
    if (folderId != AgentStore.DIARY) {
      if (main && turns.isEmpty()) onSession(ChatSessionState(now))
      return@LaunchedEffect
    }
    if (!main) {
      if (turns.isEmpty()) onSession(ChatSessionState(ChatHistoryStore.MAIN_SESSION_ID))
      return@LaunchedEffect
    }
    val opening = turns.isEmpty() && session.topicId == 0L
    val since = graph.pcTasks.threads.topicSinceMs
    val (all, open, stored) = graph.safeIo {
      val all = chatHistory.topics(session.id)
      // the topic to come back to: still warm, or somebody else (Haku, the PC, a booked job) spoke last in it
      val last = all.lastOrNull()?.takeIf { it.lastAtMs > since && (now - it.lastAtMs < ChatSessionState.IDLE_NEW_CHAT_MS || it.hakuFirst && it.turns == 1 || it.lastSource == ChatAnswerSource.PC || it.lastSource == ChatAnswerSource.CHAT_AI) }
      val open = if (opening) last?.id else session.topicId
      Triple(all, open, open?.let { chatHistory.answers(session.id, topicId = it) }.orEmpty())
    } ?: return@LaunchedEffect
    topics = all
    val shown = if (!opening) session else if (open == null) session.newTopic(now) else stored.toSession(session.id).copy(lastAtMs = now, topicId = open)
    if (opening) {
      onSession(shown)
      parked.remove(shown.topicId)?.let(onTurns)
    }
    onStoredMain(shown.topicId, stored) // right after the session: no suspension between the two
    mainRestored = true
  }
  var savedChats by remember { mutableStateOf(emptyList<ChatSessionSummary>()) }
  var historyOpen by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(proactiveOpenVersion) {
    if (proactiveOpenVersion > 0) {
      historyOpen = false
      if (foldersLoaded) {
        val selected = graph.safeIo { agents.selectedId() } ?: AgentStore.DIARY // the shell just selected the chat's folder
        folderId = selected
        askScope = folderScope(folders.firstOrNull { it.id == selected })
        replyingTo = null
      }
    }
  }
  // re-read after the real folder is loaded so DIARY never flashes before another selected folder loads
  LaunchedEffect(folderId, foldersLoaded, turns.isEmpty(), historyOpen) {
    if (!foldersLoaded) return@LaunchedEffect
    val activeFolderId = folderId
    savedChats = graph.safeIo {
      if (chatHistory.purge(System.currentTimeMillis()) > 0) graph.pcTasks.syncSoon()
      savedChats(activeFolderId)
    } ?: emptyList()
  }
  val openTopic: (Long) -> Unit = { id ->
    if (answering) {
      // ponytail: one answer at a time, tied to the topic on screen; let it run in its own topic if waiting annoys
      Toast.makeText(context, "Haku กำลังตอบอยู่ รอสักครู่หรือกดหยุดก่อน", Toast.LENGTH_SHORT).show()
    } else if (id != session.topicId || turns.isEmpty()) {
      val from = session
      scope.launch {
        val answers = graph.safeIo { chatHistory.answers(ChatHistoryStore.MAIN_SESSION_ID, topicId = id) } ?: return@launch
        // moved on meanwhile (new topic, another folder), or asked something here: that wins over this tap
        if (latestSession.id != from.id || latestSession.topicId != from.topicId || latestTurns.lastOrNull()?.let { it.answer == null } == true || answers.isEmpty()) return@launch
        replyingTo = null
        parked.park(latestSession, latestTurns)
        val kept = parked.remove(id).orEmpty()
        val (older, newer) = ChatHistoryStore.unseen(kept.mapNotNull { it.answer?.turnId }.toSet(), answers)
        onTurns(older.map { ChatTurn(it.question, it) } + kept + newer.map { ChatTurn(it.question, it) })
        onSession(answers.toSession(ChatHistoryStore.MAIN_SESSION_ID).copy(lastAtMs = System.currentTimeMillis(), topicId = id))
      }
    }
  }
  // a notification asked for one topic: opened once the main chat is up; a later tap replaces an earlier one
  val wantedTopic by graph.openChatTopicId.collectAsState()
  LaunchedEffect(wantedTopic, isMain, session.topicId, foldersLoaded, folderId) {
    val id = wantedTopic ?: return@LaunchedEffect
    if (!isMain || session.topicId == 0L || !foldersLoaded || folderId != AgentStore.DIARY) return@LaunchedEffect
    graph.openChatTopicId.value = null
    historyOpen = false
    openTopic(id)
  }
  val backToMain = {
    replyingTo = null
    onTurns(emptyList())
    onSession(ChatSessionState(ChatHistoryStore.MAIN_SESSION_ID))
    historyOpen = false
  }
  val openChat: (Long) -> Unit = { id ->
    if (id == ChatHistoryStore.MAIN_SESSION_ID) backToMain()
    else scope.launch {
      val answers = graph.safeIo { chatHistory.answers(id) } ?: return@launch
      onTurns(answers.map { ChatTurn(it.question, it) })
      onSession(answers.toSession(id).copy(lastAtMs = System.currentTimeMillis(), readOnly = savedChats.any { it.id == id && it.folderId == AgentStore.WORK }))
      historyOpen = false
    }
  }
  // 5ข + P3.8: models load while the user types (unless ON_ASK), and go when the tab is left (ON_CHAT_OPEN only), the app is left, or the idle time passes
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e ->
      if (e == Lifecycle.Event.ON_START && graph.llmSettings.load().loadPolicy != ModelLoadPolicy.ON_ASK) graph.warmth.open()
      // no ON_STOP: AppRoot's app-level observer frees the models when the app is left, under every policy
      if (e == Lifecycle.Event.ON_START && latestSession.isStale(System.currentTimeMillis()) && latestTurns.lastOrNull()?.answer != null) latestStartNewChat()
    }
    lifecycle.addObserver(observer) // replays ON_START when the app is already in front
    onDispose {
      lifecycle.removeObserver(observer)
      if (graph.llmSettings.load().loadPolicy == ModelLoadPolicy.ON_CHAT_OPEN) graph.warmth.stop()
    }
  }
  val finishedChat by graph.downloader.finishedChat.collectAsState()
  val imp by graph.importer.state.collectAsState()
  LaunchedEffect(finishedChat, imp?.done) {
    val choice = finishedChat
    val imported = imp?.takeIf { it.done }?.fileName
    val installed = withContext(Dispatchers.IO) { graph.installedModels() }
    val nanoStatus = activeNanoStatus(graph)
    modelLabel = graph.safeIo {
      if (choice != null) modelManager.activateIfNoneReady(ActiveModel.Catalog(choice), installed, nanoStatus)
      if (imported != null) modelManager.activateIfNoneReady(ActiveModel.Imported(imported), installed, nanoStatus)
      modelManager.activeModelLabel(installed, nanoStatus = nanoStatus)
    } ?: ModelManagerPresenter.NO_MODEL_LABEL
  }

  fun updateAppointment(index: Int, transform: (AppointmentProposal) -> AppointmentProposal) {
    val turn = latestTurns.getOrNull(index) ?: return
    val answer = turn.answer ?: return
    val appointment = answer.appointment ?: return
    val updated = latestTurns.toMutableList()
    updated[index] = turn.copy(answer = answer.copy(appointment = transform(appointment)))
    onTurns(updated)
  }

  fun saveAppointment(index: Int) {
    val turn = turns.getOrNull(index) ?: return
    val appointment = turn.answer?.appointment ?: return
    if (appointment.status == AppointmentStatus.SAVING || appointment.status == AppointmentStatus.ADDED) return
    updateAppointment(index) { it.copy(status = AppointmentStatus.SAVING) }
    scope.launch {
      // P4.1: through the gate like every other action; the tap on add is the user's confirm. confirmAction writes the diary note.
      val done = (graph.actionGate.submit(CalendarAddArgs.toRequest(appointment)) as? ActionDecision.AwaitingUser)
        ?.let { graph.confirmAction(it.proposal.id) }?.status == ActionStatus.DONE
      if (done) {
        updateAppointment(index) { it.copy(status = AppointmentStatus.ADDED) }
      } else {
        updateAppointment(index) { it.copy(status = AppointmentStatus.FAILED) }
      }
    }
  }

  var pendingAppointmentIndex by remember { mutableStateOf<Int?>(null) }
  val calendarPermissionLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions(),
  ) {
    val index = pendingAppointmentIndex ?: return@rememberLauncherForActivityResult
    pendingAppointmentIndex = null
    if (CalendarWriter.canWrite(context)) {
      saveAppointment(index)
    } else {
      updateAppointment(index) { it.copy(status = AppointmentStatus.NEEDS_PERMISSION) }
    }
  }

  val proposals by graph.actionGate.proposals.collectAsState()
  var allSkills by remember { mutableStateOf(BuiltInSkills.ALL) }
  var mentionServiceNames by remember { mutableStateOf(emptyMap<String, String>()) }
  LaunchedEffect(Unit) { // re-read each time the chat tab opens
    allSkills = availableSkills(graph)
    mentionServiceNames = graph.safeIo { mcpServers.all().associate { it.host to it.name } } ?: emptyMap()
  }
  val mentionSkills = if (pinnedPage != null) emptyList() else folder?.let { AgentTools.filter(it, allSkills) } ?: emptyList()
  val sharedIn by graph.sharedIn.collectAsState()
  LaunchedEffect(sharedIn) { if (sharedIn != null) historyOpen = false }
  if (historyOpen) {
    BackHandler { historyOpen = false }
    ChatHistoryScreen(
      savedChats,
      dateLabel = { at -> MemoryFormat.dayOf(at + graph.tzOffsetMinutes * 60_000L).let { "${ThaiDateFormat.shortWeekday(it)} ${ThaiDateFormat.shortDate(it)}" } },
      onBack = { historyOpen = false },
      onOpen = openChat,
      onDelete = { id ->
        scope.launch {
          val activeFolderId = folderId
          savedChats = graph.safeIo { chatHistory.delete(id); savedChats(activeFolderId) } ?: savedChats
          graph.pcTasks.forgetDeleted(id)
          if (id == ChatHistoryStore.MAIN_SESSION_ID) { topics = emptyList(); parked.clear() }
          if (session.id == id) { // the chat on screen was just deleted: its text must not stay up
            replyingTo = null
            onTurns(emptyList())
            onSession(ChatSessionState(System.currentTimeMillis()))
          }
        }
      },
      onTogglePin = { id ->
        scope.launch {
          val pinned = savedChats.firstOrNull { it.id == id }?.pinned ?: return@launch
          val activeFolderId = folderId
          savedChats = graph.safeIo { chatHistory.setPinned(id, !pinned); savedChats(activeFolderId) } ?: savedChats
        }
      },
      contentPadding = FullScreenPadding,
    )
    return
  }
  // here and not in the shell: past this line the chat itself is on screen, not its history or a page over the sheet
  DisposableEffect(lifecycle, session.id, session.topicId) {
    fun update() {
      graph.pcTasks.visibleThread = session.threadKey
      graph.pcTasks.visibleChat = (session.id to session.topicId).takeIf { pinnedPage == null }
      graph.pcTasks.visibleSessionId = session.id.takeIf { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
      if (graph.pcTasks.visibleSessionId != null) PcTaskNotifier.cancel(graph.app, session.id, session.topicId)
    }
    val observer = LifecycleEventObserver { _, _ -> update() }
    lifecycle.addObserver(observer)
    update()
    onDispose {
      lifecycle.removeObserver(observer)
      graph.pcTasks.visibleSessionId = null
    }
  }
  /** One question and its answer; [answerOf] gets the fitted session and where to show progress and partial text. */
  fun submit(q: String, answerOf: suspend (ChatSessionState, (String) -> Unit, (String) -> Unit) -> ChatAnswerOutput?) {
      if (session.readOnly) return // an old work chat: the screen has no input, this stops every other way in
      val activeFolderId = folderId
      // asked before the topics were read: a topic of its own, never the nameless old one
      val current = if (isMain && session.topicId == 0L && latestTurns.isEmpty()) session.newTopic(System.currentTimeMillis()).also(onSession) else session
      graph.pcTasks.visibleThread = current.threadKey // now, not after recomposition: `@pc` reads it within this question
      graph.pcTasks.visibleChat = (current.id to current.topicId).takeIf { pinnedPage == null }
      val asked = latestTurns + ChatTurn(q, null)
      onTurns(asked)
      chatStop.reset()
      // re-read each time: an appointment card tapped during a long answer must not be overwritten by the next piece of
      // text. A smaller list means the screen has not caught up with `asked` yet (a rule answer can arrive within a frame).
      fun show(turn: ChatTurn) = onTurns((if (latestTurns.size == asked.size) latestTurns else asked).dropLast(1) + turn)
      scope.launch {
        val fitted = if (ChatHelp.query(q) != null || AiJobRules.isRunNow(q)) current else compactChat(graph, current, contextTokens) // help never loads a model
        val answer = answerOf(
          fitted,
          { if (!chatStop.discarded) show(ChatTurn(q, null, progress = it)) },
          { if (!chatStop.discarded) show(ChatTurn(q, null, it)) },
        ) ?: ChatAnswerOutput(q, "ค้นบันทึกไม่สำเร็จ ลองใหม่อีกครั้ง", emptyList(), ChatAnswerSource.RETRIEVAL)
        if (chatStop.discarded) return@launch // forget-everything ran meanwhile: this answer must not bring the chat back
        val at = System.currentTimeMillis()
        // a page-pinned chat is thrown away on close; saved, it would come back as "ต่อเรื่องเมื่อกี้" without its page
        val turnId = if (pinnedPage == null) graph.safeIo { chatHistory.append(fitted.id, at, answer, activeFolderId, fitted.topicId) } else null
        onSession(fitted.after(answer).copy(lastAtMs = at))
        show(ChatTurn(q, answer.copy(turnId = turnId?.takeIf { it > 0 })))
      }
  }
  // before the folder is known the share would open a chat of its own instead of landing in the main one
  val chatReady = pinnedPage != null || (foldersLoaded && (folderId != AgentStore.DIARY || (isMain && mainRestored) || (!isMain && turns.isNotEmpty())))
  LaunchedEffect(sharedIn, turns.lastOrNull()?.answer, chatReady, session.readOnly) {
    val s = sharedIn ?: return@LaunchedEffect
    if (session.readOnly) { backToMain(); return@LaunchedEffect }
    if (!chatReady) return@LaunchedEffect
    if (turns.lastOrNull()?.let { it.answer == null } == true) return@LaunchedEffect // a question is being answered: after it
    graph.sharedIn.value = null
    submit(s.label) { _, progress, _ -> progress("กำลังอ่านสิ่งที่แชร์มา"); answerShared(graph, s) }
  }
  // jobs for a big AI: under Haku's own message and in an empty chat, or while some are booked; never on a page-pinned sheet
  val jobsVersion by graph.bookedJobs.version.collectAsState()
  var bookedJobs by remember { mutableStateOf<BookedJobsView?>(null) }
  var booking by remember { mutableStateOf<Pair<String, AiJobSuggestion?>?>(null) } // the text to start from, and its suggestion
  val showJobs = pinnedPage == null && allowDiary && (turns.isEmpty() || isMain)
  val offerJobs = turns.isEmpty() || turns.last().let { it.question.isBlank() && !ChatTargets.isOutside(it.answer) }
  LaunchedEffect(jobsVersion, showJobs, booking) { if (showJobs || booking != null) bookedJobs = graph.bookedJobs.load() }
  booking?.let { (prompt, from) ->
    BookJobDialog(
      initialPrompt = prompt,
      categories = bookedJobs?.categories.orEmpty(),
      preview = { text, categories -> graph.bookedJobs.preview(text, categories) },
      onBook = { text, categories ->
        scope.launch {
          val problem = graph.bookedJobs.book(text, categories, from)
          if (problem == null) booking = null // on a problem the text stays, so nothing typed is lost
          Toast.makeText(context, problem ?: "จองแล้ว ดูสถานะได้ในรายการงาน ผลจะมาในแชทนี้", Toast.LENGTH_LONG).show()
        }
      },
      onDismiss = { booking = null },
    )
  }
  var tutorialPage by rememberSaveable { mutableStateOf<String?>(null) }
  tutorialPage?.let { page ->
    Dialog(onDismissRequest = { tutorialPage = null }, DialogProperties(usePlatformDefaultWidth = false)) {
      ScreenBackdrop(Modifier.fillMaxSize()) {
        TutorialScreen(ChatTutorial.indexOf(page), clip = { id, playing, modifier -> TutorialClip(id, playing, modifier) }, onClose = { tutorialPage = null }, onSystemBack = { enabled, back -> BackHandler(enabled, back) })
      }
    }
  }
  val pcState by graph.a2aTasks.state.collectAsState()
  val pcTopics by graph.pcTasks.topics.collectAsState()
  val pcOnline = graph.pcConnect.state.collectAsState().value.status == PcLinkConnStatus.CONNECTED
  val pcFiles by graph.pcTasks.draftFiles.collectAsState()
  val pcFilePrep = remember { PcFilePrep(context.applicationContext, OfficeTextExtractors.defaults(listOf(PdfTextExtractor(context.applicationContext)))) }
  var readingFile by remember { mutableStateOf(false) }
  val pickPcFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
    if (uris.isEmpty()) return@rememberLauncherForActivityResult
    scope.launch {
      readingFile = true
      try {
        for (uri in uris) {
          val problem = when (val r = withContext(Dispatchers.IO) { pcFilePrep.prepare(uri) }) {
            is PcFilePrepResult.Ready -> graph.pcTasks.addDraftFile(r.file)
            is PcFilePrepResult.Failed -> r.message
          }
          if (problem != null) Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
        }
      } finally {
        readingFile = false
      }
    }
  }
  /** "#A3F91C": the same number the PC shows for this topic. */
  val pcSectionLabel by produceState<String?>(null, session.id, session.topicId, mainVersion, proposals) {
    value = if (pinnedPage != null) null else graph.safeIo { chatHistory.pcSection(session.id, session.topicId) }?.let { A2aTaskRules.sectionLabel(it.sectionId) }
  }
  val pcRunning = pcState.tasks.filter { it.state.isActive }.map {
    RunningPcTask(it.taskId, it.title, if (pcOnline) pcTaskStatus(it.state) else "คอมไม่ได้ต่ออยู่ ยังไม่รู้สถานะล่าสุด", pcTopics[it.taskId], it.taskId in pcState.stoppingTaskIds)
  }
  ChatScreen(
    turns,
    pcPrompt = if (pinnedPage == null) rememberPcChatPrompt(graph, activity) else null,
    onTutorial = { tutorialPage = it },
    engineLabel = modelLabel,
    jobCard = bookedJobs?.takeIf { showJobs && (offerJobs || it.jobs.isNotEmpty()) }?.let { view ->
      {
        JobCard(
          if (offerJobs) view.suggestions else emptyList(), view.jobs, System.currentTimeMillis(),
          onBook = { booking = it?.prompt.orEmpty() to it },
          onSnooze = { scope.launch { graph.bookedJobs.snooze(it) } },
          onCancel = { scope.launch { if (!graph.bookedJobs.cancel(it)) Toast.makeText(context, STOP_FAILED, Toast.LENGTH_LONG).show() } },
        )
      }
    },
    onAsk = ask@{ q ->
      if (pinnedPage == null && AiJobRules.isRunNow(q)) {
        submit(q) { _, _, _ -> ChatAnswerOutput(q, graph.bookedJobs.runNow(), emptyList(), ChatAnswerSource.MODEL) }
        return@ask
      }
      if (pinnedPage == null) AiJobRules.query(q)?.let { booking = it to null; return@ask }
      val chosen = askScope
      val activeFolder = folder
      val diaryAllowed = allowDiary
      val replyTurnId = replyingTo?.answer?.takeIf { it.hasRefs }?.turnId
      replyingTo = null
      submit(q) { fitted, progress, partial ->
        val help = ChatHelp.query(q)
        if (help != null) ChatAnswerOutput(q, ChatHelp.asText(ChatHelp.find(help)), emptyList(), ChatAnswerSource.MODEL)
        // a command the user typed wins over a category left picked
        else if (pinnedPage == null && chosen.isNotEmpty() && MentionParser.parse(q, mentionSkills) == null) askCategories(graph, q, chosen, contextTokens, chatStop, activeFolder?.agent?.instructions.orEmpty(), activeFolder, projectId = activeFolder?.takeIf { folderScope(it) == chosen }?.id, onPartial = partial)
        // no chip: a question the notes clearly hold goes to all note pages, not to the diary or general knowledge (E2E 18 Dec)
        else if (pinnedPage == null && folderScope(activeFolder).isEmpty() && replyTurnId == null && graph.safeIo { categoryAsk.notesFirst(q) } == true) askCategories(graph, q, setOf(CategoryAsk.ALL_PAGES), contextTokens, chatStop, activeFolder?.agent?.instructions.orEmpty(), activeFolder, onPartial = partial)
        else {
          val first = askHaku(graph, q, activeMode, fitted, chatStop, onProgress = progress, onPartial = partial, pinned = pinnedPage, instructions = if (pinnedPage == null) activeFolder?.agent?.instructions.orEmpty() else "", allowDiary = diaryAllowed, folder = if (pinnedPage == null) activeFolder else null, replyToTurnId = replyTurnId)
          if (pinnedPage == null && folderScope(activeFolder).isEmpty() && replyTurnId == null && first != null && NotesFallback.shouldTry(q, first) && !chatStop.discarded) {
            progress("กำลังค้นในโน้ต")
            val notes = askCategories(graph, q, setOf(CategoryAsk.ALL_PAGES), contextTokens, chatStop, activeFolder?.agent?.instructions.orEmpty(), activeFolder, onPartial = partial)
            NotesFallback.pick(first, notes)
          } else {
            first
          }
        }
      }
    },
    onSwitchRoute = { q, target ->
      val activeFolder = folder
      val diaryAllowed = allowDiary
      submit(q) { fitted, progress, partial ->
        graph.saveRouteExample(q, target)
        askHaku(graph, q, activeMode, fitted, chatStop, forcedRoute = target, onProgress = progress, onPartial = partial, instructions = activeFolder?.agent?.instructions.orEmpty(), allowDiary = diaryAllowed, folder = activeFolder)
      }
    },
    onStop = chatStop::stop,
    onNewTopic = startNewChat,
    resumeTitle = savedChats.firstOrNull()?.title,
    onResume = { savedChats.firstOrNull()?.let { openChat(it.id) } },
    hasHistory = savedChats.isNotEmpty(),
    onOpenHistory = { historyOpen = true },
    onOpenDay = onOpenDay,
    showTargets = isMain && allowDiary,
    topics = if (isMain) topics else emptyList(),
    openTopicId = session.topicId.takeIf { isMain },
    topicDateLabel = { at -> topicWhen(at + graph.tzOffsetMinutes * 60_000L, System.currentTimeMillis() + graph.tzOffsetMinutes * 60_000L) },
    onOpenTopic = openTopic,
    onDeleteTopic = { id ->
      scope.launch {
        topics = graph.safeIo { chatHistory.deleteTopic(ChatHistoryStore.MAIN_SESSION_ID, id); chatHistory.topics(ChatHistoryStore.MAIN_SESSION_ID) } ?: return@launch
        graph.pcTasks.forgetDeleted(ChatHistoryStore.MAIN_SESSION_ID, id)
        parked.remove(id)
        if (latestSession.id == ChatHistoryStore.MAIN_SESSION_ID && latestSession.topicId == id) latestStartNewChat()
      }
    },
    runningTasks = if (pinnedPage == null) pcRunning else emptyList(),
    onStopTask = { id -> scope.launch { if (!graph.bookedJobs.stopPcTask(id)) Toast.makeText(context, STOP_FAILED, Toast.LENGTH_LONG).show() } },
    readOnly = session.readOnly,
    onBackToMain = if (pinnedPage == null && folderId == AgentStore.DIARY && !isMain) backToMain else null,
    onOpenPcTasks = onOpenPcTasks,
    pcFiles = pcFiles.map { ChatFileChip(it.name, it.note) },
    readingFile = readingFile,
    onPickFile = {
      if (graph.pcConnect.state.value.pairedDesktopName == null) Toast.makeText(context, "ยังไม่ได้เชื่อมคอม เปิดตั้งค่า → เชื่อมคอม ก่อนส่งไฟล์", Toast.LENGTH_LONG).show()
      else pickPcFile.launch(arrayOf("*/*"))
    },
    onRemoveFile = graph.pcTasks::removeDraftFile,
    pcSectionLabel = pcSectionLabel,
    onOpenTalk = onOpenTalk,
    onOpenLlmSettings = onOpenLlmSettings,
    onAddAppointment = { index ->
      val turn = turns.getOrNull(index) ?: return@ChatScreen
      val appointment = turn.answer?.appointment ?: return@ChatScreen
      if (appointment.status == AppointmentStatus.SAVING || appointment.status == AppointmentStatus.ADDED) return@ChatScreen
      if (!CalendarWriter.canWrite(context)) {
        pendingAppointmentIndex = index
        calendarPermissionLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
      } else {
        saveAppointment(index)
      }
    },
    onDismissAppointment = { index ->
      updateAppointment(index) { it.copy(status = AppointmentStatus.DISMISSED) }
    },
    actions = proposals.associateBy { it.id },
    onConfirmAction = { id ->
      val card = session // the user may open another chat or topic while the PC answers
      scope.launch {
        // read live, and true only after a real prompt: a card this screen does not know must not count as scanned
        val needsScan = graph.actionGate.proposals.value.firstOrNull { it.id == id }?.level == PermissionLevel.BIOMETRIC
        val scanned = needsScan && askBiometric(activity)
        if (needsScan && !scanned) return@launch // the card stays, the user can try again
        val record = graph.confirmAction(id, biometricPassed = scanned) ?: return@launch
        if (record.status != ActionStatus.DONE) return@launch
        // re-read each time: the summary takes seconds and a question asked meanwhile must be kept
        fun update(change: (ChatAnswerOutput) -> ChatAnswerOutput) {
          fun List<ChatTurn>.changed() = map { t -> if (t.answer?.actionId == id) t.copy(answer = t.answer?.let(change)) else t }
          val turn = latestTurns.firstOrNull { it.answer?.actionId == id }
          // the user may have opened another topic meanwhile: the result still belongs to this one
          if (turn != null) onTurns(latestTurns.changed()) else parked[card.topicId]?.let { parked[card.topicId] = it.changed() }
        }
        /** Shows the result and keeps it: the saved turn only says "ดูรายละเอียดในการ์ด". */
        suspend fun finish(change: (ChatAnswerOutput) -> ChatAnswerOutput) {
          val before = (latestTurns + parked[card.topicId].orEmpty()).firstNotNullOfOrNull { t -> t.answer?.takeIf { it.actionId == id } }
          update(change)
          val turnId = before?.turnId ?: return
          graph.safeIo { chatHistory.setAnswerText(turnId, change(before).text) }
        }
        if (record.request.action == PcTaskArgs.ACTION) {
          graph.pcTasks.follow(record, card.id, card.topicId)
          // only the saved copy: on screen the card says it, after a restart there is no card
          (latestTurns + parked[card.topicId].orEmpty()).firstNotNullOfOrNull { t -> t.answer?.takeIf { it.actionId == id }?.turnId }
            ?.let { turnId -> graph.safeIo { chatHistory.setAnswerText(turnId, record.message.orEmpty()) } }
        }
        if (record.request.action == ScriptRunOutput.ACTION) {
          when (val out = ScriptRunOutput.decode(record.message.orEmpty())) {
            is ScriptRunOutput.Chart -> finish { it.copy(text = chartAsText(out), chart = out, actionId = null) }
            is ScriptRunOutput.Text -> finish { it.copy(text = out.text, actionId = null) }
            is ScriptRunOutput.Error -> Unit // the card shows it
          }
          graph.actionGate.dismiss(id) // the answer holds the result; the card's copy is a raw envelope
        }
        if (record.request.action in SHOWN_IN_BUBBLE) finish { it.copy(text = record.message.orEmpty()) }
        if (record.request.action != SkillActions.MCP_ACTION) return@launch
        val question = (latestTurns + parked[card.topicId].orEmpty()).firstOrNull { it.answer?.actionId == id }?.answer?.question ?: return@launch
        update { it.copy(text = "กำลังสรุปผล…", toolSource = null) }
        val text = summarizeMcpResult(graph, question, record)
        val source = graph.toolSourceAfterRun(record)
        finish { it.copy(text = text, toolSource = source) }
      }
    },
    onDismissAction = { id -> graph.actionGate.dismiss(id) },
    onRefreshTool = { turn ->
      val key = turn.answer?.toolSource?.key ?: return@ChatScreen
      scope.launch {
        val card = proposeToolRefresh(graph, key)
        // an always-allowed tool already ran: there is no card, so its result is shown like a confirmed one
        val fresh = card?.takeIf { it.status == ActionStatus.DONE }?.let { ran ->
          graph.rememberToolResult(ran)
          summarizeMcpResult(graph, turn.answer?.question.orEmpty(), ran) to graph.toolSourceAfterRun(ran)
        }
        val i = latestTurns.indexOfFirst { it === turn }.takeIf { it >= 0 } ?: return@launch
        val answer = turn.answer ?: return@launch
        // the old answer and its chip stay until the card is confirmed: dismissing it loses nothing
        val updated = if (fresh != null) answer.copy(text = fresh.first, toolSource = fresh.second) else if (card != null) answer.copy(actionId = card.id) else answer.copy(text = answer.text + "\n\nดึงใหม่ไม่ได้ตอนนี้ เครื่องมือนี้อาจถูกปิดอยู่")
        onTurns(latestTurns.toMutableList().also { it[i] = turn.copy(answer = updated) })
      }
    },
    tzOffsetMinutes = graph.tzOffsetMinutes,
    nowUtcMs = System::currentTimeMillis,
    mentionSkills = if (pinnedPage == null) mentionSkills + ChatHelp.MENTION + AiJobRules.MENTION else mentionSkills,
    mentionServiceNames = mentionServiceNames,
    contextLabel = contextLabel,
    // the examples are diary questions: a folder that cannot read the diary would only get the gated notice
    suggestions = if (pinnedPage != null) PageChatSuggestions else if (allowDiary) ChatSuggestions else emptyList(),
    scopeOptions = if (pinnedPage != null) emptyList() else scopeOptions,
    scope = askScope,
    onToggleScope = { id -> askScope = if (id in askScope) askScope - id else askScope + id },
    onOpenPage = onOpenPage,
    onOpenAttachment = onOpenAttachment,
    folders = if (pinnedPage != null) emptyList() else folders.map { ChatScopeOption(it.id, it.agent.name) },
    folderId = folderId,
    onSelectFolder = { id ->
      if (id != folderId) {
        folderId = id
        askScope = folderScope(folders.firstOrNull { it.id == id })
        warnMissing(folders.firstOrNull { it.id == id }, categories)
        startNewChat()
        scope.launch { graph.safeIo { agents.select(id) } }
      }
    },
    onImportFolder = if (pinnedPage == null) { { pickAgent.launch(arrayOf("text/*", "application/octet-stream")) } } else null,
    onExportFolder = folder?.let { current ->
      {
        exportingFolder = current
        exportAgent.launch(AgentFormat.exportFileName(current.agent.name))
      }
    },
    deletableFolders = folders.filterNot { it.builtIn }.map { it.id }.toSet(),
    onDeleteFolder = { id ->
      scope.launch {
        val (all, selected, sessions) = graph.safeIo {
          // folder first: if removing it fails, its chats must still be there
          agents.remove(id)
          chatHistory.deleteFolder(id)
          val remaining = agents.all()
          val nextId = agents.selectedId()
          Triple(remaining, nextId, savedChats(nextId))
        } ?: return@launch
        graph.pcTasks.syncSoon()
        folders = all
        folderId = selected
        askScope = folderScope(all.firstOrNull { it.id == selected })
        savedChats = sessions
        startNewChat()
      }
    },
    contentPadding = FullScreenPadding,
    replyingToPreview = replyingTo?.answer?.takeIf { it.hasRefs }?.text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(80),
    onReplyToTurn = { turn -> val a = turn.answer; if (a?.turnId != null && a.hasRefs) replyingTo = turn },
    onCancelReply = { replyingTo = null },
    onBack = onBack,
  )
}

private const val STOP_FAILED = "ยังหยุดงานบนคอมไม่ได้ ตรวจว่าคอมเปิด Haku Desktop อยู่ แล้วกดหยุดอีกครั้ง"

private fun pcTaskStatus(state: A2aTaskState): String = when (state) {
  A2aTaskState.QUEUED -> "รอคิวบนคอม"
  A2aTaskState.WAITING_APPROVAL -> "คอมรอคุณอนุญาต"
  A2aTaskState.WAITING_ANSWER -> "คอมรอคำตอบจากคุณ"
  else -> "คอมกำลังทำ"
}

/** "14:05" today, else "ศ. 25 ธ.ค."; both times already in local ms. */
private fun topicWhen(atLocalMs: Long, nowLocalMs: Long): String {
  val day = MemoryFormat.dayOf(atLocalMs)
  return if (day == MemoryFormat.dayOf(nowLocalMs)) MemoryFormat.formatUtc(atLocalMs).substring(11, 16) else ThaiDateFormat.shortDate(day)
}

private fun MutableMap<Long, List<ChatTurn>>.park(session: ChatSessionState, turns: List<ChatTurn>) {
  if (session.id == ChatHistoryStore.MAIN_SESSION_ID && turns.isNotEmpty() && turns.last().answer != null) this[session.topicId] = turns
}

/** The chats "แชทก่อนหน้า" lists. Those of the removed work folder show with the diary's, to read only. */
private fun AppGraph.Data.savedChats(folderId: String): List<ChatSessionSummary> =
  if (folderId != AgentStore.DIARY) chatHistory.sessions(folderId)
  else (chatHistory.sessions(AgentStore.DIARY) + chatHistory.sessions(AgentStore.WORK)).sortedByDescending { it.lastAtMs }

/** P4.1 BIOMETRIC cards. No screen lock on the phone = not passed, the action stays on its card. */
private suspend fun askBiometric(activity: FragmentActivity): Boolean {
  if (!BiometricLock.available(activity)) {
    Toast.makeText(activity, "ตั้งล็อกหน้าจอหรือสแกนนิ้วในการตั้งค่าเครื่องก่อน", Toast.LENGTH_LONG).show()
    return false
  }
  return suspendCancellableCoroutine { done ->
    BiometricLock.prompt(activity, "ยืนยันคำสั่ง") { ok -> if (done.isActive) done.resume(ok) }
  }
}

/**
 * Retrieval on the DB thread, then the downloaded model if there is one. The engine comes from [AppGraph.warmth] when the
 * chat tab warmed it (the per-question load/unload below then only moves a reference); otherwise this question warms it.
 * internal: the debug AskDebugReceiver ASK_FULL action drives this exact path over adb, in [ChatMode.AGENT] so it can
 * reach the skill picker.
 */
internal suspend fun askHaku(
  graph: AppGraph,
  question: String,
  mode: ChatMode = ChatMode.AGENT,
  session: ChatSessionState? = null,
  stop: ChatStop? = null,
  forcedRoute: ChatRoute? = null,
  /** "ถามเกี่ยวกับหน้านี้": answer from this page only, on the on-device model (an external provider is never used here). */
  pinned: PageAsk? = null,
  /** The chosen agent folder's standing prompt (P3.9). */
  instructions: String = "",
  allowDiary: Boolean = true,
  folder: AgentFolder? = null,
  replyToTurnId: Long? = null,
  onProgress: (String) -> Unit = {},
  onPartial: (String) -> Unit = {},
): ChatAnswerOutput? {
  if (pinned != null) return askPinned(graph, question, pinned, stop, onPartial)
  val skills = availableSkills(graph).let { all -> folder?.let { AgentTools.filter(it, all) } ?: all }
  val mention = MentionParser.parse(question, skills)
  if (forcedRoute == null) {
    answerWithoutModel(graph, question, mention, allowDiary)?.let { graph.safeIo { routingStats.increment(RoutingLayer.RULE) }; return it }
  }
  return graph.warmth.use { askOnce(graph, question, skills, mention, mode, session, stop, forcedRoute, onProgress, onPartial, instructions, allowDiary, replyToTurnId) }
}

/** [askHaku] pinned to one page: only that page's text goes in the prompt, and only to the on-device model. */
private suspend fun askPinned(
  graph: AppGraph,
  question: String,
  pinned: PageAsk,
  stop: ChatStop?,
  onPartial: (String) -> Unit,
  prompt: String = HakuBlocks.askPrompt(pinned, question),
): ChatAnswerOutput? {
  val plan = chatBackendOrNull(graph)
  plan.decision.notice?.let { graph.llmNotice.value = it }
  val noModelMsg = plan.decision.errorMessage ?: "ยังไม่มีโมเดลในเครื่อง ต้องมีโมเดลก่อนถึงจะถามเกี่ยวกับหน้านี้ได้"
  val failed = ChatAnswerOutput(question, "ตอบไม่ได้ ลองถามใหม่อีกครั้ง", emptyList(), ChatAnswerSource.RETRIEVAL)
  return when (plan.decision.kind) {
    ChatBackendKind.NONE -> ChatAnswerOutput(question, noModelMsg, emptyList(), ChatAnswerSource.RETRIEVAL)
    ChatBackendKind.LITERT -> {
      val config = plan.gemmaConfig
        ?: return ChatAnswerOutput(question, noModelMsg, emptyList(), ChatAnswerSource.RETRIEVAL)
      graph.warmth.use {
        withLocalModel(config, "page ask failed", failed, graph::recordAnswerMetrics) { client ->
          collectPinned(question, prompt, stop, onPartial, client, failed)
        }
      }
    }
    ChatBackendKind.GEMINI_NANO -> {
      val nanoModel = NanoFallbackLocalModel(
        gemmaConfig = plan.gemmaConfig,
        onNotice = { graph.llmNotice.value = it },
        onNanoSuccess = { graph.llmNotice.compareAndSet(ChatBackendPolicy.NANO_FALLBACK_NOTICE, null) },
        onNanoUnavailable = { graph.nanoAvailability.markUnavailable() },
      )
      val config = plan.gemmaConfig ?: nanoDummyConfig(graph)
      val run: suspend () -> ChatAnswerOutput = {
        withCustomLocalModel(nanoModel, config, "page ask failed", failed, graph::recordAnswerMetrics) { client ->
          collectPinned(question, prompt, stop, onPartial, client, failed)
        }
      }
      val answer = if (plan.gemmaConfig != null) graph.warmth.use { run() } else run()
      val err = nanoModel.terminalError
      if (err != null && answer === failed) answer.copy(text = err) else answer
    }
  }
}

private suspend fun collectPinned(
  question: String,
  prompt: String,
  stop: ChatStop?,
  onPartial: (String) -> Unit,
  client: LocalModelClient,
  failed: ChatAnswerOutput,
): ChatAnswerOutput {
  stop?.attach(client)
  val streamed = StringBuilder()
  var finished = ""
  client.generate(GenerateInput(prompt)).collect { event ->
    when (event) {
      is GenerateEvent.Token -> { streamed.append(event.text); onPartial(streamed.toString()) }
      is GenerateEvent.Finished -> finished = event.output.text
    }
  }
  val text = finished.trim().ifBlank { streamed.toString().trim() }.ifBlank { failed.text }
  return ChatAnswerOutput(question, text, emptyList(), ChatAnswerSource.MODEL)
}

/** "ถามจากหมวด" (plan M1): only the NOTE pages of [categoryIds] go in, only to the on-device model, and the answer cites them. */
internal suspend fun askCategories(
  graph: AppGraph,
  question: String,
  categoryIds: Set<String>,
  contextTokens: Int,
  stop: ChatStop?,
  instructions: String = "",
  folder: AgentFolder? = null,
  projectId: String? = null,
  onPartial: (String) -> Unit,
): ChatAnswerOutput? {
  val skills = availableSkills(graph).let { all -> folder?.let { AgentTools.filter(it, all) } ?: all }
  val allowDiary = folder?.let(AgentTools::allowsDiary) ?: true
  // a picked chip must not swallow "เปิดไวไฟ" or "นัดหมอพรุ่งนี้ 10 โมง": rule answers go first, as in askHaku
  answerWithoutModel(graph, question, MentionParser.parse(question, skills), allowDiary)?.let { return it }
  val budget = (contextTokens * 3 / 5).coerceAtLeast(CategoryAsk.MIN_BUDGET_TOKENS)
  val qVec = try {
    graph.embedCategoryQuery(question)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Log.e("HakuAsk", "category query embed failed: ${e::class.simpleName}")
    null
  }
  // M4: page-first routing in core; summaries only add to the pages (or stand alone when no page matched)
  val routed = graph.safeIo {
    routedAsk.context(
      question = question,
      categoryIds = categoryIds,
      projectId = projectId,
      budgetTokens = budget,
      tzOffsetMinutes = graph.tzOffsetMinutes,
      queryVector = qVec,
      embedModel = AppGraph.EMBED_MODEL_ID,
    )
  } ?: return ChatAnswerOutput(question, "อ่านหน้าในหมวดไม่ได้ ลองใหม่อีกครั้ง", emptyList(), ChatAnswerSource.RETRIEVAL)
  val ctx = routed.context.ask
  // counts only, never page text
  Log.d("HakuAsk", "category ask: ${routed.level} ${ctx.sources.size} sent, ${ctx.text.length} chars, budget $budget")
  if (routed.withSummaries) return askOverview(graph, question, routed.context, stop, instructions, onPartial)
  if (ctx.sources.isEmpty()) return ChatAnswerOutput(question, CategoryAsk.emptyAnswer(ctx), emptyList(), ChatAnswerSource.RETRIEVAL)
  val pinned = PageAsk(pageId = "", title = ctx.scopeLabel, text = ctx.text)
  val answer = askPinned(graph, question, pinned, stop, onPartial, prompt = CategoryAsk.prompt(ctx, question, instructions)) ?: return null
  if (answer.source != ChatAnswerSource.MODEL) return answer
  val cleaned = CategoryAsk.cleanAnswer(answer.text, question)
  val guarded = CategoryAsk.guardAnswer(cleaned, question, ctx)
  val cites = CategoryAsk.citations(cleaned, ctx)
  return answer.copy(
    text = guarded.text,
    citations = cites,
    rejectedReasons = answer.rejectedReasons + guarded.flaggedReasons,
  )
}

/** One on-device answer over an overview/mixed context: notice first when big summaries are missing, `[n]` cite pages or summaries. */
private suspend fun askOverview(graph: AppGraph, question: String, ov: OverviewContext, stop: ChatStop?, instructions: String, onPartial: (String) -> Unit): ChatAnswerOutput? {
  Log.d("HakuAsk", "overview ask: ${ov.ask.sources.size} sources sent, needsBig=${ov.needsBigSummary}")
  if (ov.ask.sources.isEmpty()) return ChatAnswerOutput(question, OverviewAsk.emptyAnswer(ov), emptyList(), ChatAnswerSource.RETRIEVAL, needsBigSummary = ov.needsBigSummary)
  val pinned = PageAsk(pageId = "", title = ov.ask.scopeLabel, text = ov.ask.text)
  val answer = askPinned(graph, question, pinned, stop, onPartial, prompt = OverviewAsk.prompt(ov, question, instructions)) ?: return null
  if (answer.source != ChatAnswerSource.MODEL) return answer.copy(needsBigSummary = ov.needsBigSummary)
  val cleaned = CategoryAsk.cleanAnswer(answer.text, question)
  val guarded = CategoryAsk.guardAnswer(cleaned, question, ov.ask)
  val cites = CategoryAsk.citations(cleaned, ov.ask)
  return answer.copy(
    text = OverviewAsk.withNotice(ov, guarded.text),
    citations = cites,
    rejectedReasons = answer.rejectedReasons + guarded.flaggedReasons,
    needsBigSummary = ov.needsBigSummary,
  )
}

/** Loads the on-device model for [block] and always unloads it after; a failure is logged as [what] and gives [fallback]. */
private suspend fun <T> withLocalModel(
  config: ModelConfig,
  what: String,
  fallback: T,
  onFinished: (GenerateOutput) -> Unit = {},
  block: suspend (LocalModelClient) -> T,
): T = withCustomLocalModel(LiteRtLocalModel(), config, what, fallback, onFinished, block)

private suspend fun <T> withCustomLocalModel(
  model: LocalModel,
  config: ModelConfig,
  what: String,
  fallback: T,
  onFinished: (GenerateOutput) -> Unit = {},
  block: suspend (LocalModelClient) -> T,
): T {
  return try {
    val client = LocalModelClient(model, onFinished = onFinished)
    client.load(config)
    block(client)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    logFailure("HakuShell", what, e)
    fallback
  } finally {
    withContext(NonCancellable) { runCatching { model.unload() } }
  }
}

/** Past 60% of the context: the older part of [session] as a summary, or forgotten when there is no model to write one; capped at 10% of [maxTokens]. */
internal suspend fun compactChat(graph: AppGraph, session: ChatSessionState, maxTokens: Int): ChatSessionState {
  val fitted = if (!session.needsFitting(maxTokens)) {
    session
  } else {
    val forgotten = session.fitted(maxTokens)
    val config = modelConfigOrNull(graph)
    val presenter = if (config != null) graph.safeIo { chat } else null
    if (config == null || presenter == null) {
      forgotten
    } else {
      graph.warmth.use {
        withLocalModel(config, "chat summary failed, forgetting the older turns", forgotten) { presenter.compact(session, it, maxTokens) }
      }
    }
  }
  return capHistory(fitted, maxTokens)
}

/** Keeps the most recent exchanges within 10% of [maxTokens] (2 chars/token, matching [ChatSessionState]). */
private fun capHistory(session: ChatSessionState, maxTokens: Int): ChatSessionState {
  val charBudget = (maxTokens / 10) * 2
  if (session.general.sumOf { it.user.length + it.model.length } <= charBudget) return session
  var used = 0
  val kept = session.general.asReversed().takeWhile {
    used += it.user.length + it.model.length
    used <= charBudget
  }.asReversed()
  return session.copy(general = kept)
}

/** Lets the stop button reach the answer being written: the button shows at once, the model's client exists only later in [askOnce]. */
internal class ChatStop {
  @Volatile private var client: LocalModelClient? = null
  @Volatile private var stopped = false
  @Volatile var discarded = false
    private set

  fun reset() { client = null; stopped = false; discarded = false }

  fun attach(c: LocalModelClient) { client = c; if (stopped) c.cancel() }

  fun stop() { stopped = true; client?.cancel() }

  /** Stops, and whatever was being answered is dropped rather than saved or shown. */
  fun discard() { discarded = true; stop() }
}

/**
 * The rule-only answers (appointment card, "ถ้า … ให้เตือน …", unknown @name). No model is used, so these never wait for
 * the warm-up (a cold load is ~18 s). Null = the question needs the model.
 */
private suspend fun answerWithoutModel(graph: AppGraph, question: String, mention: Mention?, allowDiary: Boolean = true): ChatAnswerOutput? = when (mention) {
  // "@ปฏิทิน พรุ่งนี้ 10 โมง ทำฟัน": the pick itself is the appointment cue, so "นัด" is put in front for the parser
  is Mention.Skill ->
    if (mention.skill.action == CalendarAddArgs.ACTION && mention.rest.isNotBlank()) proposeAppointment(graph, "นัด ${mention.rest}")
    else directArguments(mention.skill, mention.rest)?.let { runDirect(graph, question, mention.skill, it) }
  is Mention.Service -> null
  is Mention.NotFound -> {
    val what = if (mention.trigger == MentionParser.SERVICE) "บริการ" else "คำสั่ง"
    ChatAnswerOutput(question, "ไม่พบ$what ${mention.trigger}${mention.name} ลองพิมพ์ ${mention.trigger} เพื่อดูรายการที่มี", emptyList(), ChatAnswerSource.MODEL)
  }
  null -> graph.deviceCommand.tryHandle(question) // P4.4: "เปิดไฟฉาย" never waits for a model
    ?: proposeAppointment(graph, question)
    ?: if (allowDiary) {
      graph.safeIo { intentCommand.tryHandle(question, System.currentTimeMillis()) } // P5.3 "ถ้า … ให้เตือน …"
        ?.also { if (it.text != IntentCommand.UNCLEAR) graph.needNotifications.value = true }
    } else null
}

/** `@ค้นบันทึก หมอฟัน`: the skills whose slots the typed text fills by itself, so no model is needed. Null = let the model fill them. */
private fun directArguments(skill: SkillRecord, rest: String): Map<String, String>? = when (skill.action) {
  FollowUpListActionHandler.ACTION -> emptyMap()
  NotesSearchActionHandler.ACTION, WikipediaActionHandler.ACTION -> mapOf("query" to rest)
  SummarizeTextActionHandler.ACTION -> mapOf("text" to rest)
  ExternalAiArgs.ACTION -> mapOf(ExternalAiArgs.KEY_PROMPT to rest)
  PcTaskArgs.ACTION -> mapOf(PcTaskArgs.KEY_PROMPT to rest)
  ExpenseAddActionHandler.ACTION -> mapOf("amount" to rest, "label" to rest.replace(MONEY_WORDS, " ").trim().ifEmpty { "ไม่ระบุ" })
  else -> null
}?.takeIf { rest.isNotBlank() || skill.action == FollowUpListActionHandler.ACTION || skill.action == ExternalAiArgs.ACTION || skill.action == PcTaskArgs.ACTION }

private val MONEY_WORDS = Regex("""[+]?[\d๐-๙][\d๐-๙,.]*\s*(?:บาท|฿)?""")

internal suspend fun runDirect(graph: AppGraph, question: String, skill: SkillRecord, arguments: Map<String, String>): ChatAnswerOutput {
  fun answer(t: String, actionId: String? = null) = ChatAnswerOutput(question, t, emptyList(), ChatAnswerSource.MODEL, actionId = actionId)
  val call = if (skill.action == ExternalAiArgs.ACTION) {
    if (arguments.getValue(ExternalAiArgs.KEY_PROMPT).isBlank()) return answer("พิมพ์ข้อความที่จะส่งต่อท้าย @ai")
    val config = withContext(Dispatchers.IO) { graph.externalAiConfig.load() } ?: return answer("ยังไม่ได้ตั้งค่า AI ภายนอก (ตั้งค่า → AI ภายนอก)")
    SkillCall.Propose(ExternalAiArgs.toRequest(ExternalAiUrls.hostOf(config.baseUrl), config.model, arguments.getValue(ExternalAiArgs.KEY_PROMPT), ActionOrigin.CHAT_RULE))
  } else if (skill.action == PcTaskArgs.ACTION) {
    val prompt = arguments.getValue(PcTaskArgs.KEY_PROMPT)
    val desktop = graph.pcConnect.state.value.pairedDesktopName ?: return answer("ยังไม่ได้เชื่อมคอม เปิดตั้งค่า → เชื่อมคอม แล้วสั่งใหม่ได้เลย")
    if (prompt.isBlank()) return answer("พิมพ์งานที่จะให้คอมทำต่อท้าย @${skill.name} เช่น @${skill.name} ร่างอีเมลขอเลื่อนประชุม")
    SkillCall.Propose(graph.pcTasks.request(prompt, desktop))
  } else {
    SkillActions.prepare(skill, arguments, System.currentTimeMillis(), graph.tzOffsetMinutes)
  }
  return when (call) {
    is SkillCall.AskUser -> answer(call.message)
    is SkillCall.Propose -> when (val d = graph.actionGate.submit(call.request)) {
      is ActionDecision.Ran -> answer(d.proposal.message.orEmpty())
      is ActionDecision.AwaitingUser -> answer("ดูรายละเอียดในการ์ด แล้วกดยืนยันถ้าถูกต้อง", d.proposal.id)
      is ActionDecision.Blocked -> answer(if (d.reason == BlockReason.STOPPED) "คุณหยุดการทำงานทั้งหมดไว้ เปิดได้ที่ตั้งค่า → ประวัติการทำงาน" else "ทำไม่ได้ตอนนี้ ลองใหม่อีกครั้ง")
    }
  }
}

/** Shared text → a short summary from the on-device model; null = no model or it failed, the caller has its own fallback. */
internal suspend fun summarizeShared(graph: AppGraph, text: String): String? {
  if (modelConfigOrNull(graph) == null) return null
  return graph.warmth.use { summarizeToolText(graph, "สรุปข้อความนี้เป็นข้อสั้นๆ", "ข้อความที่ผู้ใช้แชร์", text) }.takeIf { it != McpResultSummary.FALLBACK }
}

/** Everything that needs a model, after [answerWithoutModel] found nothing. */
private suspend fun askOnce(
  graph: AppGraph,
  question: String,
  skills: List<SkillRecord>,
  mention: Mention?,
  mode: ChatMode,
  session: ChatSessionState?,
  stop: ChatStop?,
  forcedRoute: ChatRoute? = null,
  onProgress: (String) -> Unit,
  onPartial: (String) -> Unit,
  instructions: String = "",
  allowDiary: Boolean = true,
  replyToTurnId: Long? = null,
): ChatAnswerOutput? {
  if (forcedRoute == null) {
    // "@ปฏิทิน …" / "@host …" (popup pick) = use exactly that, no picker; the gate card still asks before anything runs
    when (mention) {
      is Mention.Skill -> return runSkill(graph, question, mention.rest.ifBlank { question }, listOf(mention.skill), chosen = true, onProgress = onProgress)
      is Mention.Service -> return runSkill(graph, question, mention.rest.ifBlank { question }, mention.tools.take(MAX_SERVICE_TOOLS), chosen = true, onProgress = onProgress)
      is Mention.NotFound, null -> Unit
    }
    if (replyToTurnId == null && ChatModes.picksToolsByItself(mode)) {
      val pickable = skills.filter { it.source != SkillSource.BUILT_IN || it.name in BuiltInSkills.AUTO_PICKED }
      if (pickable.isNotEmpty()) {
        graph.pickSkill(question, pickable)?.let { graph.safeIo { routingStats.increment(RoutingLayer.EMBEDDING) }; if (BuildConfig.DEBUG) Log.d("HakuSkill", "picked ${it.name}"); return runSkill(graph, question, question, listOf(it), onProgress = onProgress) }
      }
    }
  }
  val now = System.currentTimeMillis()
  val embedRoute = if (allowDiary && forcedRoute == null && replyToTurnId == null && ChatPresenter.shouldRunEmbedRoute(question, now, graph.tzOffsetMinutes, session)) graph.routeQuestion(question) else null
  val semantic = if (allowDiary) graph.questionSemantic(question) else null // words-only while the embedder is cold or absent
  val categories = if (allowDiary) graph.questionCategories(question) else null
  val (presenter, retrieval) = graph.safeIo {
    if (allowDiary) composeRecent(now)
    chat to chat.retrieve(ChatQuestionInput(question, now, profile.load().style, session, instructions, allowDiary = allowDiary, replyToTurnId = replyToTurnId), semantic, categories, embedVerdict = embedRoute, forcedRoute = forcedRoute)
  } ?: return null
  // numbers only, no question text: the evidence the router saw (tuning the retrieval gate on device)
  if (BuildConfig.DEBUG) Log.d("HakuRoute", "route=${retrieval.route} layer=${retrieval.routeLayer} margin=${retrieval.routeMargin?.let { "%.4f".format(it) } ?: "null"} wordHit=${retrieval.wordHit} topCos=${retrieval.context.topSemanticCosine} semantic=${semantic != null}")
  val plan = chatBackendOrNull(graph)
  plan.decision.notice?.let { graph.llmNotice.value = it }
  return when (plan.decision.kind) {
    ChatBackendKind.NONE -> plan.decision.errorMessage?.let { retrieval.fallback.copy(text = it) } ?: retrieval.fallback
    ChatBackendKind.LITERT -> {
      val config = plan.gemmaConfig ?: return retrieval.fallback
      graph.safeIo { routingStats.increment(RoutingLayer.MODEL) }
      // general chat, a statement and a question with no matching record send none, so there is nothing to inspect
      if (presenter.sendsRecords(retrieval)) graph.lastContext.record(retrieval.context) else graph.lastContext.clear()
      withLocalModel(config, "chat model failed, showing the retrieval answer", retrieval.fallback, graph::recordAnswerMetrics) { client ->
        stop?.attach(client)
        presenter.answer(retrieval, client, onPartial)
      }
    }
    ChatBackendKind.GEMINI_NANO -> {
      graph.safeIo { routingStats.increment(RoutingLayer.MODEL) }
      if (presenter.sendsRecords(retrieval)) graph.lastContext.record(retrieval.context) else graph.lastContext.clear()
      val nanoModel = NanoFallbackLocalModel(
        gemmaConfig = plan.gemmaConfig,
        onNotice = { graph.llmNotice.value = it },
        onNanoSuccess = { graph.llmNotice.compareAndSet(ChatBackendPolicy.NANO_FALLBACK_NOTICE, null) },
        onNanoUnavailable = { graph.nanoAvailability.markUnavailable() },
      )
      val config = plan.gemmaConfig ?: nanoDummyConfig(graph)
      val answer = withCustomLocalModel(nanoModel, config, "chat model failed, showing the retrieval answer", retrieval.fallback, graph::recordAnswerMetrics) { client ->
        stop?.attach(client)
        presenter.answer(retrieval, client, onPartial)
      }
      val err = nanoModel.terminalError
      if (err != null && answer.rejectedReasons.any { it.startsWith("model-error:") }) answer.copy(text = err) else answer
    }
  }
}

/** P3.8: a chat answer's speed for the LLM settings band. Characters, not tokens: MTP chunks hold several tokens. */
private fun AppGraph.recordAnswerMetrics(out: GenerateOutput) {
  val first = out.metrics.timeToFirstTokenMillis
  val decodeMs = first?.let { out.metrics.totalMillis - it }?.takeIf { it > 0 }
  llmMetrics.update { it.copy(firstTokenMillis = first, charsPerSecond = decodeMs?.let { ms -> out.text.length * 1000.0 / ms }, ramMb = pssMb()) }
}

/** The rule parser's appointment card for [text] with its calendar clash line, or null when [text] holds no appointment. */
private suspend fun proposeAppointment(graph: AppGraph, text: String): ChatAnswerOutput? {
  val tz = graph.tzOffsetMinutes
  val answer = graph.safeIo { appointmentCommand.tryPropose(text, System.currentTimeMillis(), tz) } ?: return null
  val proposal = answer.appointment ?: return null
  val conflict = withContext(Dispatchers.IO) {
    runCatching { CalendarWriter.conflictLine(graph.app, proposal.startUtcMs, proposal.endUtcMs, tz, proposal.allDay) }.getOrNull()
  }
  return answer.copy(appointment = proposal.copy(conflict = conflict ?: proposal.conflict))
}

/** Built-ins plus the MCP tools the user turned on (Settings → ความสามารถเสริม). */
private suspend fun availableSkills(graph: AppGraph): List<SkillRecord> =
  BuiltInSkills.ALL + listOfNotNull(EXTERNAL_AI_SKILL.takeIf { withContext(Dispatchers.IO) { graph.externalAiConfig.load()?.enabled == true } }) + PC_SKILLS +
    (graph.safeIo { skills.all().filter { it.enabled } } ?: emptyList()) +
    (graph.safeIo { mcpServers.all().flatMap { it.tools }.filter { it.enabled } } ?: emptyList())

private const val MAX_SERVICE_TOOLS = 3

/** Confirmed results worth reading in full; the card only keeps the first lines. */
private val SHOWN_IN_BUBBLE = setOf(WikipediaActionHandler.ACTION, ExternalAiArgs.ACTION)

/** `@ai`: the user's own service, listed only once it is set up. */
internal val EXTERNAL_AI_SKILL = SkillRecord(
  name = "ai",
  title = "ถาม AI ภายนอก",
  description = "Ask the user's own external AI service",
  instructions = "",
  slots = listOf(SkillSlot(ExternalAiArgs.KEY_PROMPT, "ข้อความที่จะส่ง")),
  action = ExternalAiArgs.ACTION,
  aliases = listOf("ถามเอไอ"),
)

/**
 * One skill turn: the model gets only [skills] as tools (built from their slots) and the skills' short instructions.
 * A call becomes a gate card under the answer; nothing runs or leaves the phone until the user confirms it. A read-only
 * call the user already confirmed answers from what was kept instead: no card, nothing leaves.
 */
private suspend fun runSkill(
  graph: AppGraph,
  question: String,
  text: String,
  skills: List<SkillRecord>,
  chosen: Boolean = false,
  onProgress: (String) -> Unit = {},
): ChatAnswerOutput {
  fun answer(t: String, actionId: String? = null) = ChatAnswerOutput(question, t, emptyList(), ChatAnswerSource.MODEL, actionId = actionId)
  val config = modelConfigOrNull(graph) ?: return answer("ต้องมี AI ในเครื่องก่อน จึงจะใช้ ${skills.joinToString { it.title }} ได้")
  var proposal: ActionProposalRecord? = null
  var kept: Pair<SkillRecord, ToolResultRecord>? = null
  onProgress("กำลังใช้ ${skills.joinToString { it.title }}")
  val tools = skills.map { s ->
    SkillTool(
      s, graph.actionGate, graph.tzOffsetMinutes,
      recalled = { request ->
        val found = graph.safeIo { ToolMemory.recall(s, request, toolMemory, System.currentTimeMillis()) }
        found?.let { kept = s to it }
        found != null
      },
    ) { proposal = it }
  }
  val session = LiteRtAgentSession(emptyList(), tools)
  // the user's ending (onboarding) as in chat; without it the model falls back to a generic ผม/ดิฉัน … ครับ/ค่ะ
  val particle = graph.safeIo { profile.load().style.particle } ?: EndingParticle.NONE
  val system = "คุณคือ Haku ตอบภาษาไทยสั้นๆ ใช้ tool ที่ให้ไว้เท่านั้น\n" +
    (if (chosen) "ผู้ใช้เลือกเครื่องมือนี้เอง ต้องเรียก tool ถ้าข้อมูลไม่พอให้ถามสั้นๆ ว่าขาดอะไร\n" else "") +
    SummaryPromptBuilder.particleRule(particle) +
    skills.joinToString("") { "\n${it.title}: ${it.instructions}" }
  val direct = try {
    session.start(AgentConfig(config, system))
    val out = session.execute(AgentInput(text))
    val p = proposal
    when {
      p != null && p.status == ActionStatus.PENDING -> answer("ดูรายละเอียดในการ์ด แล้วกดยืนยันถ้าถูกต้อง", p.id)
      p != null -> answer(p.message ?: out.text.trim()) // already ran: no card to point at
      else -> answer(out.text.trim().ifBlank { "ยังทำไม่ได้ ลองบอกรายละเอียดเพิ่มอีกนิด" })
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    logFailure("HakuShell", "skill turn failed", e)
    answer("ใช้ ${skills.joinToString { it.title }} ไม่สำเร็จ ลองใหม่อีกครั้ง")
  } finally {
    withContext(NonCancellable) { runCatching { session.close() } }
  }
  // an always-allowed read-only tool already ran: its outside text is summarised here, like a confirmed one
  val ran = proposal?.takeIf { it.request.action == SkillActions.MCP_ACTION && it.status == ActionStatus.DONE }
  if (ran != null) {
    onProgress("ได้ผลแล้ว กำลังสรุป")
    graph.rememberToolResult(ran)
    val text = ran.message?.takeIf { it.isNotBlank() }?.let { summarizeToolText(graph, question, ran.request.title, it) } ?: McpResultSummary.FALLBACK
    return answer(text).copy(toolSource = graph.toolSourceAfterRun(ran))
  }
  val (skill, record) = kept ?: return direct
  // the model may have asked for a second call beside the kept one: this answer has no place for its card
  proposal?.takeIf { it.status == ActionStatus.PENDING }?.let { graph.actionGate.dismiss(it.id) }
  onProgress("เจอในความจำ กำลังสรุป")
  return answer(summarizeToolText(graph, question, skill.title, record.text)).copy(toolSource = ToolMemory.sourceOf(record, fromMemory = true))
}

/** "ดึงใหม่": the kept call goes back through the gate, so the user sees the card before anything leaves. Null = it cannot run now. */
private suspend fun proposeToolRefresh(graph: AppGraph, key: String): ActionProposalRecord? {
  val (record, tool) = graph.safeIo { toolMemory.find(key)?.let { it to mcpTool(it.service, it.tool) } } ?: return null
  if (tool == null || !tool.enabled) return null
  val call = SkillActions.prepare(tool, record.arguments, System.currentTimeMillis(), graph.tzOffsetMinutes) as? SkillCall.Propose ?: return null
  return when (val d = graph.actionGate.submit(call.request)) {
    is ActionDecision.AwaitingUser -> d.proposal
    is ActionDecision.Ran -> d.proposal.takeIf { it.status == ActionStatus.DONE }
    is ActionDecision.Blocked -> null
  }
}

/**
 * Task T: the confirmed `mcp.call` result → a short Thai answer for the bubble.
 * internal: the debug McpDebugReceiver MCP_CONFIRM drives it over adb.
 */
internal suspend fun summarizeMcpResult(graph: AppGraph, question: String, record: ActionProposalRecord): String {
  val raw = record.message?.takeIf { it.isNotBlank() } ?: return McpResultSummary.FALLBACK
  return graph.warmth.use { summarizeToolText(graph, question, record.request.title, raw) }
}

/**
 * The result is untrusted external text, so this is a plain generate with no tools; no model, a failure or a blank reply
 * give [McpResultSummary.FALLBACK]. The caller holds [AppGraph.warmth].
 */
private suspend fun summarizeToolText(graph: AppGraph, question: String, title: String, raw: String): String {
  val particle = graph.safeIo { profile.load().style.particle } ?: EndingParticle.NONE
  val config = modelConfigOrNull(graph) ?: return McpResultSummary.FALLBACK
  val prompt = McpResultSummary.prompt(question, title, raw, particle)
  return withLocalModel(config, "mcp summary failed, showing the fallback line", McpResultSummary.FALLBACK) { client ->
    val out = client.generate(GenerateInput(prompt)).filterIsInstance<GenerateEvent.Finished>().first().output.text
    McpResultSummary.finish(out, particle)
  }
}

/** External storage can be missing: that is "no model", the chat still answers from the diary. */
private suspend fun modelConfigOrNull(graph: AppGraph): ModelConfig? = try {
  graph.modelConfig()
} catch (e: CancellationException) {
  throw e
} catch (e: Exception) {
  logFailure("HakuShell", "model config unavailable", e)
  null
}

private suspend fun chatBackendOrNull(graph: AppGraph): AppGraph.ChatBackendPlan = try {
  graph.chatBackend()
} catch (e: CancellationException) {
  throw e
} catch (e: Exception) {
  logFailure("HakuShell", "chat backend unavailable", e)
  AppGraph.ChatBackendPlan(ChatBackendOutput(ChatBackendKind.NONE), null)
}

private fun nanoDummyConfig(graph: AppGraph): ModelConfig =
  graph.llmSettings.load().toModelConfig("", graph.app.cacheDir.path)

private suspend fun activeNanoStatus(graph: AppGraph): GeminiNanoStatus =
  if (graph.safeIo { profile.load().model } == ActiveModel.GeminiNano) graph.nanoStatus()
  else GeminiNanoStatus.UNAVAILABLE
