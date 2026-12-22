package com.bbpillow.haku

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.network.external.AiChatClient
import com.bbpillow.haku.network.external.AiChatService
import com.bbpillow.haku.network.external.AiChatSetupStage
import com.bbpillow.haku.network.external.CloudMemoryOptions
import com.bbpillow.haku.network.external.ConnectCodeView
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalProposalAcceptOutput
import com.bbpillow.haku.network.external.PcLinkSlot
import com.bbpillow.haku.surface.settings.AiChatClientUi
import com.bbpillow.haku.surface.settings.AiChatSetupActions
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import com.bbpillow.haku.platform.network.SETUP_FAILED
import com.bbpillow.haku.platform.network.SetupResult
import com.bbpillow.haku.network.external.ExternalProposalViewOutput
import com.bbpillow.haku.platform.notify.ExternalConsentNotifier
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.settings.PcConnectScreen
import com.bbpillow.haku.surface.settings.PcConnectUiState
import com.bbpillow.haku.surface.settings.PcLinkActions
import com.bbpillow.haku.platform.network.PcConnectController
import com.bbpillow.haku.platform.network.PcConnectServerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val CONSENT_HOUR_MS = 3_600_000L
private const val ACCESS_LOG_LIMIT = 20
private const val ACCESS_LOG_STATS_LIMIT = 1_000
private const val SHORT_ID_CHARS = 8
private const val CLIENT_POLL_MS = 3_000L
private const val CONNECT_TIMEOUT_MS = 20_000L

/** One save at a time, so quick taps on the two switches cannot overwrite each other. */
private val memoryOptionsLock = Mutex()

/**
 * Host for [PcConnectScreen]: binds [AppGraph.pcConnect] state to the UI, refreshes pairing state,
 * pending consent requests, and recent access logs on [AppGraph.externalDataVersion] and `ON_RESUME`,
 * and forwards pairing and consent decisions.
 */
@Composable
internal fun PcConnectHost(
  graph: AppGraph,
  activity: FragmentActivity,
  onBack: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val serverState by graph.pcConnect.state.collectAsState()
  val aiChatServerState by graph.aiChatConnect.state.collectAsState()
  val dataVersion by graph.externalDataVersion.collectAsState()
  var resumeTick by remember { mutableIntStateOf(0) }
  var foreground by remember { mutableStateOf(true) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) { resumeTick++; foreground = true }
      if (event == Lifecycle.Event.ON_PAUSE) foreground = false
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }

  var pendingRequests by remember { mutableStateOf<List<ExternalConsentRequestRecord>>(emptyList()) }
  var pendingProposals by remember { mutableStateOf<List<ExternalProposalViewOutput>>(emptyList()) }
  var accessLogs by remember { mutableStateOf<List<ExternalAccessLogRecord>>(emptyList()) }
  var aiChatClients by remember { mutableStateOf<List<AiChatClientUi>>(emptyList()) }
  var sourceLabels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
  var hakuId by remember { mutableStateOf("") }
  var busyProposalIds by remember { mutableStateOf<Set<String>>(emptySet()) }
  var serverClients by remember { mutableStateOf<List<AiChatClient>>(emptyList()) }
  var memoryOptions by remember { mutableStateOf(CloudMemoryOptions.OFF) }
  val setup = graph.aiChatConnect.setup
  val setupStage by setup.stage.collectAsState()
  // the code lives in the controller (memory); rotation keeps it, leaving the screen for good drops it
  DisposableEffect(Unit) {
    onDispose { if (!activity.isChangingConfigurations) setup.close() }
  }
  LaunchedEffect(dataVersion, resumeTick, aiChatServerState.status) {
    if (aiChatServerState.status == PcLinkConnStatus.CONNECTED) {
      (setup.clients() as? SetupResult.Ok)?.let { serverClients = it.value }
    }
  }
  // while the code is on screen and the app is in front: look every 3 s for a chat that was not there before
  LaunchedEffect(setupStage, foreground) {
    val showing = setupStage as? AiChatSetupStage.Showing ?: return@LaunchedEffect
    if (!foreground) return@LaunchedEffect
    while (!showing.view.isExpired(System.currentTimeMillis())) {
      delay(CLIENT_POLL_MS)
      val joined = (setup.clients() as? SetupResult.Ok)?.let { showing.view.newClient(it.value) }
      if (joined != null) {
        if (setup.joined(showing, joined.label)) graph.externalDataVersion.update { it + 1 }
        break
      }
    }
  }
  LaunchedEffect(dataVersion, resumeTick) {
    graph.pcConnect.refreshState()
    graph.aiChatConnect.refreshState()
    hakuId = graph.pcConnect.hakuId()
    memoryOptions = graph.safeIo { externalMemory.cloudMemory() } ?: CloudMemoryOptions.OFF
    graph.safeIo {
      Quad(
        externalMemory.consentRequests(),
        externalNoteAcceptor.listPending(),
        externalMemory.log(ACCESS_LOG_STATS_LIMIT),
        externalMemory.connections(),
      )
    }?.let { (requests, proposals, allLogs, connections) ->
      pendingRequests = requests
      pendingProposals = proposals
      accessLogs = allLogs.take(ACCESS_LOG_LIMIT)
      sourceLabels = connections.associate { it.id to it.label }
      aiChatClients = connections.toClientUi(allLogs)
      if (proposals.isEmpty()) ExternalConsentNotifier.cancelProposalNotice(activity)
    }
  }

  fun decideConsent(id: String, decision: AppGraph.Data.() -> Boolean) {
    scope.launch {
      graph.safeIo { decision() }
      ExternalConsentNotifier.cancel(activity, id)
      graph.externalDataVersion.update { it + 1 }
    }
  }

  // chats the server lists but that never asked have no local row yet: show them too, joined by id
  val mergedClients = remember(aiChatClients, serverClients) {
    val local = aiChatClients.map { it.connectionId }.toSet()
    aiChatClients + serverClients.map { c ->
      AiChatClientUi(PcLinkSlot.clientConnectionId(c.id), c.label, c.id.take(SHORT_ID_CHARS), null, 0, false)
    }.filter { it.connectionId !in local }
  }

  val desktop = linkActions(graph.pcConnect, graph, activity)
  PcConnectScreen(
    state = serverState.toUi().copy(
      hakuId = hakuId,
      sourceLabels = sourceLabels,
      pendingRequests = pendingRequests,
      pendingProposals = pendingProposals,
      busyProposalIds = busyProposalIds,
      accessLogs = accessLogs,
    ),
    aiChatState = aiChatServerState.toUi().copy(aiChatClients = mergedClients, aiChatSetup = setupStage, aiChatMemory = memoryOptions),
    aiChatSetupActions = AiChatSetupActions(
      onAdd = { startSetup(graph, activity) },
      onSubmit = { service, name -> submitSetup(graph, activity, service, name) },
      onClose = setup::close,
      onCopy = { text, sensitive -> copyText(activity, text, sensitive) },
      nowMs = System::currentTimeMillis,
      onMemoryOptions = { next ->
        memoryOptions = next
        // the gateway reads this at every call, so turning one off also stops a paged read at once
        graph.scope.launch {
          memoryOptionsLock.withLock {
            val wanted = memoryOptions
            val saved = graph.safeIo { externalMemory.putCloudMemory(wanted); true } ?: false
            if (!saved) {
              // never show "off" while chats can still see it: go back to what is really stored
              memoryOptions = graph.safeIo { externalMemory.cloudMemory() } ?: CloudMemoryOptions.OFF
              withContext(Dispatchers.Main) { Toast.makeText(activity, "บันทึกการตั้งค่าไม่สำเร็จ กรุณาลองใหม่", Toast.LENGTH_LONG).show() }
            }
          }
        }
      },
    ),
    onRevokeClient = { id ->
      val label = mergedClients.firstOrNull { it.connectionId == id }?.label
      serverClients = serverClients.filterNot { PcLinkSlot.clientConnectionId(it.id) == id }
      graph.scope.launch { graph.aiChatConnect.revokeClient(id, label) }
    },
    onCopyHakuId = {
      val clipboard = activity.getSystemService(ClipboardManager::class.java)
      clipboard?.setPrimaryClip(ClipData.newPlainText("Haku ID", hakuId))
      Toast.makeText(activity, "คัดลอก Haku ID แล้ว", Toast.LENGTH_SHORT).show()
    },
    aiChatActions = linkActions(graph.aiChatConnect, graph, activity),
    onToggle = desktop.onToggle,
    onStartPairing = desktop.onStartPairing,
    onConfirmPairing = desktop.onConfirmPairing,
    onCancelPairing = desktop.onCancelPairing,
    onUnpair = desktop.onUnpair,
    onAllowOnce = { id -> decideConsent(id) { externalGateway.allowOnce(id) } },
    onAllowHour = { id -> decideConsent(id) { externalGateway.allowFor(id, CONSENT_HOUR_MS) } },
    onDeny = { id -> decideConsent(id) { externalGateway.deny(id) } },
    onAllowToday = { id -> decideConsent(id) { externalGateway.allowToday(id) } },
    onAllowUnlock = { id -> decideConsent(id) { externalGateway.allowUnlock(id) } },
    onAcceptProposal = { noteId ->
      if (noteId !in busyProposalIds) {
        busyProposalIds = busyProposalIds + noteId
        scope.launch {
          try {
            val toastText = when (val res = graph.acceptExternalProposal(noteId)) {
              is ExternalProposalAcceptOutput.AppendedToPage -> "แนบสรุปลงหน้า \"${res.pageTitle}\" แล้ว"
              is ExternalProposalAcceptOutput.CreatedPage -> "บันทึกเป็นโน้ตใหม่แล้ว"
              ExternalProposalAcceptOutput.NotFound -> "ไม่พบข้อเสนอนี้แล้ว"
              ExternalProposalAcceptOutput.TargetUnavailable -> "หน้าปลายทางถูกล็อก ลบไปแล้ว หรือไม่มีสิทธิ์เข้าถึง"
              ExternalProposalAcceptOutput.PageFull -> "หน้าปลายทางมีบล็อกเต็มแล้ว ไม่สามารถเพิ่มได้"
              null -> "บันทึกข้อเสนอไม่สำเร็จ กรุณาลองใหม่"
            }
            Toast.makeText(activity, toastText, Toast.LENGTH_SHORT).show()
            graph.externalDataVersion.update { it + 1 }
          } finally {
            busyProposalIds = busyProposalIds - noteId
          }
        }
      }
    },
    onRejectProposal = { noteId ->
      if (noteId !in busyProposalIds) {
        busyProposalIds = busyProposalIds + noteId
        scope.launch {
          try {
            val removed = graph.rejectExternalProposal(noteId)
            val toastText = if (removed) "ปฏิเสธข้อเสนอแล้ว" else "ไม่พบข้อเสนอนี้แล้ว"
            Toast.makeText(activity, toastText, Toast.LENGTH_SHORT).show()
            graph.externalDataVersion.update { it + 1 }
          } finally {
            busyProposalIds = busyProposalIds - noteId
          }
        }
      }
    },
    onBack = onBack,
    tzOffsetMinutes = graph.tzOffsetMinutes,
    contentPadding = FullScreenPadding,
  )
}

private fun PcConnectServerState.toUi() = PcConnectUiState(
  enabled = enabled,
  status = status,
  pairedDesktopName = pairedDesktopName,
  pendingPairing = pendingPairing,
  pairingInProgress = pairingInProgress,
  error = error,
)

/** The same five actions for either link, so one slot's switch or unpair never reaches the other. */
private fun linkActions(controller: PcConnectController, graph: AppGraph, activity: FragmentActivity) = PcLinkActions(
  onToggle = { on ->
    if (on) {
      if (!NotifyAccess.granted(activity)) graph.needNotifications.value = true
      controller.start()
    } else {
      controller.stop()
    }
  },
  onStartPairing = controller::startPairing,
  onConfirmPairing = {
    if (!NotifyAccess.granted(activity)) graph.needNotifications.value = true
    controller.confirmPairing()
  },
  onCancelPairing = controller::cancelPairing,
  onUnpair = {
    controller.unpair()
    Toast.makeText(activity, "ยกเลิกการจับคู่แล้ว", Toast.LENGTH_SHORT).show()
  },
)

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

/** One row per stored AI chat client: label, short id, last request and request count from the access log. */
private fun List<ExternalConnectionRecord>.toClientUi(logs: List<com.bbpillow.haku.network.external.ExternalAccessLogRecord>): List<AiChatClientUi> =
  filter { it.id.startsWith(PcLinkSlot.AI_CHAT_CLIENT_PREFIX) }.map { c ->
    val mine = logs.filter { it.connectionId == c.id }
    AiChatClientUi(
      connectionId = c.id,
      label = c.label,
      shortId = c.id.removePrefix(PcLinkSlot.AI_CHAT_CLIENT_PREFIX).take(SHORT_ID_CHARS),
      lastRequestEpochMs = mine.maxOfOrNull { it.atEpochMs },
      requestCount = mine.size,
      revoked = c.revoked,
    )
  }

/** "เพิ่มแชท AI": make sure the link is up (switch on, at most 20 s), then show the choice. */
private fun startSetup(graph: AppGraph, activity: FragmentActivity) {
  val ctl = graph.aiChatConnect
  ctl.setup.run(graph.scope) {
    if (ctl.state.value.status != PcLinkConnStatus.CONNECTED) {
      ctl.setError(null)
      linkActions(ctl, graph, activity).onToggle(true)
      val up = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
        ctl.state.first { it.status == PcLinkConnStatus.CONNECTED || (it.error != null && !it.pairingInProgress) }
      }
      if (up?.status != PcLinkConnStatus.CONNECTED) {
        return@run AiChatSetupStage.Failed(up?.error ?: "เชื่อมต่อเซิร์ฟเวอร์ Haku MCP ไม่ทัน กรุณาลองใหม่")
      }
    }
    AiChatSetupStage.Choosing
  }
}

/** Unlock the phone, ask the server for a code, show it. Same path for "ขอรหัสใหม่". */
private fun submitSetup(graph: AppGraph, activity: FragmentActivity, service: AiChatService, name: String) {
  val label = service.label(name) ?: return
  val setup = graph.aiChatConnect.setup
  setup.run(graph.scope) {
    // no screen lock: askBackupBiometric tells the user to set one and refuses, as for backups
    if (!askBackupBiometric(activity, "ปลดล็อกเพื่อขอรหัสเชื่อมแชท AI")) {
      return@run AiChatSetupStage.Choosing
    }
    val known = (setup.clients() as? SetupResult.Ok)?.value?.map { it.id }?.toSet()
    val code = (setup.connectCode(label) as? SetupResult.Ok)?.value
    if (known == null || code == null) {
      AiChatSetupStage.Failed(SETUP_FAILED)
    } else {
      AiChatSetupStage.Showing(ConnectCodeView(code, known), service, label)
    }
  }
}

/** Sensitive entries are hidden from clipboard previews (API 33+). */
private fun copyText(activity: FragmentActivity, text: String, sensitive: Boolean) {
  val clip = ClipData.newPlainText("Haku", text).apply {
    if (sensitive) description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
  }
  activity.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
  Toast.makeText(activity, if (sensitive) "คัดลอกรหัสแล้ว" else "คัดลอกที่อยู่แล้ว", Toast.LENGTH_SHORT).show()
}
