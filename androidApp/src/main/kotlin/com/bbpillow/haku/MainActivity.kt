package com.bbpillow.haku

import com.bbpillow.haku.platform.SlipReader
import com.bbpillow.haku.action.SummarizeTextActionHandler
import androidx.lifecycle.lifecycleScope
import android.net.Uri
import android.widget.Toast
import android.content.Intent
import android.content.Context
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.platform.BiometricLock
import com.bbpillow.haku.platform.DataKeys
import com.bbpillow.haku.security.DataKeyStatus
import com.bbpillow.haku.surface.keylost.KeyLostScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.bbpillow.haku.platform.NightlyWorker
import com.bbpillow.haku.platform.notify.A2aApprovalNotifier
import com.bbpillow.haku.platform.notify.A2aQuestionNotifier
import com.bbpillow.haku.platform.notify.BriefDismissReceiver
import com.bbpillow.haku.platform.notify.BriefWorker
import com.bbpillow.haku.platform.notify.TaskReminderWorker
import com.bbpillow.haku.platform.widget.HakuWidget
import androidx.work.ExistingWorkPolicy
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.ScreenBackdrop
import com.bbpillow.haku.surface.onboarding.ActiveModel
import com.bbpillow.haku.surface.onboarding.AppStart
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.StartScreen
import com.bbpillow.haku.surface.settings.BriefKind
import com.bbpillow.haku.surface.theme.HakuTheme
import com.bbpillow.haku.thinking.ModelLoadPolicy
import com.bbpillow.haku.thinking.prep.BriefMetric
import androidx.compose.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The app: onboarding until done, then the D11 lock if on, then Home / Timeline / Memory. FragmentActivity for BiometricPrompt. */
class MainActivity : FragmentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val graph = (application as HakuApplication).graph
    if (savedInstanceState == null) {
      openRequestedTab(intent)
      takeShared(intent)
    }
    setContent {
      HakuTheme {
        // safeDrawingPadding consumes the insets, so the screens below do not pad twice
        ScreenBackdrop(Modifier.fillMaxSize()) {
          Box(Modifier.fillMaxSize().safeDrawingPadding()) { AppRoot(graph, this@MainActivity) }
        }
      }
    }
  }

  /** A tap on a notification group only launches the app and clears it: an approval or question still counting down opens itself. */
  override fun onResume() {
    super.onResume()
    val now = SystemClock.elapsedRealtime()
    val approval = A2aApprovalNotifier.pending.takeDue(now)
    val question = A2aQuestionNotifier.pending.takeDue(now) // both, so neither opens the screen a second time
    if (approval || question) (application as HakuApplication).graph.openA2aScreen.value = true
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    openRequestedTab(intent)
    takeShared(intent)
  }

  /** Another app can send this too: it only ever picks one of the four tabs, behind the app lock. */
  private fun openRequestedTab(intent: Intent) {
    val tab = runCatching { intent.getIntExtra(EXTRA_TAB, NO_TAB) }.getOrDefault(NO_TAB) // extras from another app may not unparcel
    val graph = (application as HakuApplication).graph
    if (tab in TAB_NOTES..TAB_FOLLOW) graph.openTab.value = tab
    // untrusted like the tab: capped, trimmed, blank means none. A made-up id only opens nothing (the edit page closes on an unknown id)
    val taskId = runCatching { intent.getStringExtra(EXTRA_TASK_ID) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_TASK_ID_CHARS }
    if (taskId != null) graph.openTaskId.value = taskId
    if (intent.action == ACTION_ASK) graph.openAsk.value = true
    val openMeeting = runCatching { intent.getBooleanExtra(EXTRA_OPEN_MEETING, false) }.getOrDefault(false)
    if (openMeeting) graph.openMeeting.value = true
    val openPcConnect = runCatching { intent.getBooleanExtra(EXTRA_OPEN_PC_CONNECT, false) }.getOrDefault(false)
    if (openPcConnect) graph.openPcConnect.value = true
    val a2aTaskId = runCatching { intent.getStringExtra(EXTRA_A2A_TASK_ID) }.getOrNull()?.trim()
      ?.takeIf { HEX32_REGEX.matches(it) }
    val a2aApprovalId = runCatching { intent.getStringExtra(EXTRA_A2A_APPROVAL_ID) }.getOrNull()?.trim()
      ?.takeIf { HEX32_REGEX.matches(it) }
    if (runCatching { intent.getBooleanExtra(EXTRA_OPEN_A2A, false) }.getOrDefault(false)) graph.openA2aScreen.value = true
    if (a2aTaskId != null && a2aApprovalId != null) {
      graph.openA2aApproval.value = A2aApprovalNavTarget(a2aTaskId, a2aApprovalId)
    }
    val pageId = runCatching { intent.getStringExtra(EXTRA_PAGE_ID) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_PAGE_ID_CHARS }
    if (pageId != null) graph.openPageId.value = pageId
    val chatSessionId = validChatSessionId(runCatching { intent.getLongExtra(EXTRA_CHAT_SESSION_ID, NO_CHAT_SESSION) }.getOrDefault(NO_CHAT_SESSION))
    if (chatSessionId != null) {
      // a topic only means something in the main chat; set first, so the chat sees both together
      val topic = runCatching { intent.getLongExtra(EXTRA_CHAT_TOPIC_ID, 0L) }.getOrDefault(0L)
      graph.openChatTopicId.value = topic.takeIf { it > 0L && chatSessionId == ChatHistoryStore.MAIN_SESSION_ID }
      graph.openChatSessionId.value = chatSessionId
    }
    val brief = BriefDismissReceiver.parseKind(runCatching { intent.getStringExtra(EXTRA_BRIEF_KIND) }.getOrNull())
    if (brief != null) graph.scope.launch { graph.safeIo { briefMetrics.increment(brief, BriefMetric.OPENED) } }
  }

  /** P4.7 share sheet. Untrusted: text is capped, a picture is decoded here while its read grant lasts; the chat shows it after the app lock. */
  private fun takeShared(intent: Intent) {
    // reopened from Recents: the task's first intent comes again, it was answered already
    if (intent.action != Intent.ACTION_SEND || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
    runCatching { readShared(intent) } // extras from another app may not unparcel
  }

  private fun readShared(intent: Intent) {
    val graph = (application as HakuApplication).graph
    val type = intent.type.orEmpty()
    if (type.startsWith("image/")) {
      @Suppress("DEPRECATION") val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
      // content only: a file path could name Haku's own private files
      if (uri?.scheme != "content") return
      lifecycleScope.launch { graph.sharedIn.value = SlipReader.load(this@MainActivity, uri)?.let { SharedIn.Picture(it) } ?: SharedIn.Unreadable }
    } else if (type == "text/plain" && !intent.getCharSequenceExtra(Intent.EXTRA_TEXT).isNullOrEmpty()) {
      val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()?.take(SummarizeTextActionHandler.MAX_INPUT_CHARS)
      if (!text.isNullOrEmpty()) graph.sharedIn.value = SharedIn.Text(text)
    } else {
      // M2: a document (PDF, DOCX, XLSX, TXT, MD, CSV) becomes a new note holding it; read here while the grant lasts
      @Suppress("DEPRECATION") val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
      if (uri?.scheme != "content") return
      lifecycleScope.launch {
        val (pageId, message) = graph.saveSharedDocument(uri)
        if (pageId != null) graph.openPageId.value = pageId
        else if (message != null) Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
      }
    }
  }

  /** P3.5: edits, deletes, lock or capture switched in the app show on the widget once the user leaves. */
  override fun onStop() {
    super.onStop()
    HakuWidget.refresh(this)
  }

  companion object {
    private const val ACTION_ASK = "com.bbpillow.haku.action.ASK"
    private const val EXTRA_TAB = "tab"
    private const val NO_TAB = -1
    private const val EXTRA_TASK_ID = "task_id"
    private const val MAX_TASK_ID_CHARS = 64
    private const val EXTRA_OPEN_MEETING = "open_meeting"
    private const val EXTRA_OPEN_PC_CONNECT = "open_pc_connect"
    private const val EXTRA_A2A_TASK_ID = "a2a_task_id"
    private const val EXTRA_A2A_APPROVAL_ID = "a2a_approval_id"
    private const val EXTRA_OPEN_A2A = "open_a2a"
    private const val EXTRA_PAGE_ID = "page_id"
    private const val MAX_PAGE_ID_CHARS = 64
    private const val EXTRA_CHAT_SESSION_ID = "chat_session_id"
    private const val EXTRA_CHAT_TOPIC_ID = "chat_topic_id"
    private const val EXTRA_BRIEF_KIND = "brief_kind"
    private const val NO_CHAT_SESSION = -1L
    private val HEX32_REGEX = Regex("^[0-9a-f]{32}$")

    internal fun validChatSessionId(raw: Long): Long? = raw.takeIf { it > 0L }

    /** A notification's tap: the app as it is (a chat being answered goes on), on [tab]. */
    fun intent(context: Context, tab: Int): Intent = Intent(context, MainActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      .putExtra(EXTRA_TAB, tab)

    /** The widget's "ถาม Haku": the chat sheet, behind the app lock. An action of its own, so no tab PendingIntent replaces it. */
    fun askIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
      .setAction(ACTION_ASK)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** A widget row's tap: [tab] first, then that task's edit page. */
    fun taskIntent(context: Context, tab: Int, taskId: String): Intent = intent(context, tab).putExtra(EXTRA_TASK_ID, taskId)

    /** Meeting notification tap: brings up [MainActivity] and routes to the meeting recorder screen. */
    fun meetingIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      .putExtra(EXTRA_OPEN_MEETING, true)

    /** Meeting completion notification tap: brings up [MainActivity] and opens the saved [pageId]. */
    fun pageIntent(context: Context, pageId: String): Intent = Intent(context, MainActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      .putExtra(EXTRA_PAGE_ID, pageId)

    /** Brief notification tap: brings up [MainActivity] and opens Chat directly to [sessionId] behind the app lock. */
    fun chatIntent(context: Context, sessionId: Long, topicId: Long = 0L): Intent = Intent(context, MainActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      .putExtra(EXTRA_CHAT_SESSION_ID, sessionId)
      .putExtra(EXTRA_CHAT_TOPIC_ID, topicId)

    /** Tap on a daily brief: the chat where Haku speaks first. The kind is only for counting opens. */
    fun briefIntent(context: Context, kind: BriefKind): Intent =
      chatIntent(context, ChatHistoryStore.MAIN_SESSION_ID).putExtra(EXTRA_BRIEF_KIND, kind.name)

    /** PC-connect notification tap: brings up [MainActivity] and routes to Settings -> เชื่อมคอม. */
    fun pcConnectIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      .putExtra(EXTRA_OPEN_PC_CONNECT, true)

    /** A2A question notification tap: brings up [MainActivity] and opens [A2aTaskHost] behind the app lock. */
    fun a2aOpenIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      .putExtra(EXTRA_OPEN_A2A, true)

    /** A2A approval notification tap: brings up [MainActivity] and routes to [A2aTaskHost] behind the app lock. */
    fun a2aApprovalIntent(context: Context, taskId: String, approvalId: String): Intent =
      Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(EXTRA_A2A_TASK_ID, taskId)
        .putExtra(EXTRA_A2A_APPROVAL_ID, approvalId)
  }
}

@Composable
private fun AppRoot(graph: AppGraph, activity: FragmentActivity) {
  // Before anything touches the data: a lost device key gets its own screen (never a silent new key, never an auto-wipe).
  var keyStatus by remember { mutableStateOf<DataKeyStatus?>(null) }
  var keyCheckAttempt by remember { mutableIntStateOf(0) }
  var keyCheckFailed by remember { mutableStateOf(false) }
  LaunchedEffect(keyCheckAttempt) {
    keyCheckFailed = false
    keyStatus = try {
      withContext(Dispatchers.IO) { DataKeys.inspect(activity) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) { // a Keystore hiccup is not proof of loss: no reset offered, just try again
      logFailure("HakuD11", "key check failed", e)
      null
    }
    keyCheckFailed = keyStatus == null
  }
  if (keyCheckFailed) {
    LoadFailed { keyCheckAttempt++ }
    return
  }
  when (keyStatus) {
    null -> return
    DataKeyStatus.KEY_LOST -> {
      val scope = rememberCoroutineScope()
      KeyLostScreen(onReset = {
        scope.launch {
          withContext(Dispatchers.IO) { DataKeys.wipeAfterKeyLoss(activity) }
          restartApp(activity)
        }
      })
      return
    }
    DataKeyStatus.NOTHING, DataKeyStatus.OK -> Unit
  }
  var record by remember { mutableStateOf<ProfileRecord?>(null) }
  // never saved: a process the system killed must come back locked, however long it was away
  var unlocked by remember { mutableStateOf(false) }
  var loadAttempt by remember { mutableIntStateOf(0) }
  var loadFailed by remember { mutableStateOf(false) }
  // never default to ProfileRecord() on a failed read: that would look "not onboarded", skip the lock and overwrite the real profile
  LaunchedEffect(loadAttempt) {
    loadFailed = false
    record = graph.safeIo { profile.load() }
    loadFailed = record == null
  }
  if (loadFailed) {
    LoadFailed { loadAttempt++ }
    return
  }
  val profile = record ?: return
  val lockOn = profile.lockEnabled
  // Screenshots are allowed (owner, 2026-12-22: needed to report bugs); the app switcher still hides content while the lock is on.
  // Screens that show a secret (recovery words, connect code, approval) set FLAG_SECURE on their own.
  LaunchedEffect(lockOn) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(!lockOn)
    else if (lockOn) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) // Android 12 can only hide both
    else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }
  DisposableEffect(activity, lockOn) {
    var stoppedAt = 0L
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_STOP) stoppedAt = SystemClock.elapsedRealtime()
      if (event == Lifecycle.Event.ON_START && stoppedAt != 0L) {
        if (lockOn && AppStart.shouldRelock(SystemClock.elapsedRealtime() - stoppedAt)) unlocked = false
        stoppedAt = 0L
      }
    }
    activity.lifecycle.addObserver(observer)
    onDispose { activity.lifecycle.removeObserver(observer) }
  }
  when (AppStart.screen(profile, unlocked)) {
    StartScreen.ONBOARDING -> OnboardingHost(graph, activity) { done ->
      unlocked = true // they just passed the prompt while turning the lock on
      record = done
    }
    StartScreen.LOCKED -> LockGate(activity) { unlocked = true }
    StartScreen.MAIN -> {
      // P3.8 load policy, only once onboarded and unlocked: ON_APP_OPEN warms on start; leaving the app frees the models under every policy
      DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, e ->
          if (e == Lifecycle.Event.ON_START && graph.llmSettings.load().loadPolicy == ModelLoadPolicy.ON_APP_OPEN) graph.warmth.open()
          if (e == Lifecycle.Event.ON_STOP) graph.warmth.stop()
        }
        activity.lifecycle.addObserver(observer) // replays ON_START when the app is already in front
        onDispose { activity.lifecycle.removeObserver(observer) }
      }
      LaunchedEffect(Unit) {
        (profile.model as? ActiveModel.Catalog)?.let { graph.downloader.resumeIfPartial(it.choice) }
        val lastExit = activity.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull()
        val wasForceStopped = lastExit?.reason == ApplicationExitInfo.REASON_USER_REQUESTED
        if (AppStart.shouldStartCaptureOnMain(grantedKinds(activity), CaptureController.isEnabled(activity), wasForceStopped, CaptureController.isTurnedOff(activity))) CaptureController.start(activity)
        NightlyWorker.schedule(activity) // onboarded from here on; UPDATE keeps the timing, refreshes constraints
        // cheap check (row count + a directory list); the rebuild itself queues on the DB thread, the screen does not wait
        graph.scope.launch { graph.safeIo { rebuildIndexIfEmpty() }?.let { Log.i("HakuIndex", "index rebuilt: ${it.indexed} records") } }
        BriefWorker.sync(activity, profile, ExistingWorkPolicy.KEEP) // P5.2: pending briefs stay; a lost chain is re-made
        TaskReminderWorker.sync(activity, ExistingWorkPolicy.KEEP)
        graph.billing.refresh() // P9.4 restore on start; offline = keep the saved plan within its 7-day grace
      }
      MainShell(graph, activity) { updated ->
        unlocked = true
        record = updated
      }
    }
  }
}

/** A new process, so no connection or cached key from the lost state survives. */
private fun restartApp(activity: FragmentActivity) {
  activity.packageManager.getLaunchIntentForPackage(activity.packageName)?.let {
    activity.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
  }
  activity.finishAffinity()
  android.os.Process.killProcess(android.os.Process.myPid())
}

@Composable
private fun LoadFailed(onRetry: () -> Unit) {
  Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
      Text("เปิดข้อมูลของคุณไม่สำเร็จ ข้อมูลยังอยู่ ลองใหม่อีกครั้ง")
      CapsuleButton("ลองใหม่", onRetry)
    }
  }
}

@Composable
private fun LockGate(activity: FragmentActivity, onUnlocked: () -> Unit) {
  val ask = { BiometricLock.prompt(activity, "ปลดล็อก Haku") { if (it) onUnlocked() } }
  // screen lock removed since: nothing left to check against, so the gate cannot hold
  LaunchedEffect(Unit) { if (BiometricLock.available(activity)) ask() else onUnlocked() }
  Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) { CapsuleButton("ปลดล็อก", ask) }
}

/** [AppGraph.io] that logs and returns null on failure, for screen loads: a broken read leaves the screen as it was. */
suspend fun <T> AppGraph.safeIo(block: AppGraph.Data.() -> T): T? = try {
  io(block)
} catch (e: CancellationException) {
  throw e
} catch (e: Exception) {
  logFailure("HakuShell", "data call failed", e)
  null
}

/** A message from the model, a tool or a store can quote the user's own words: release logs get the type only. */
internal fun logFailure(tag: String, what: String, e: Throwable) {
  if (BuildConfig.DEBUG) Log.e(tag, what, e) else Log.e(tag, "$what: ${e::class.simpleName}")
}
