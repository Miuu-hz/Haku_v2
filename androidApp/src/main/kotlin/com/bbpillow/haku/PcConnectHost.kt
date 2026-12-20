package com.bbpillow.haku

import android.content.ClipData
import android.content.ClipboardManager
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
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalProposalAcceptOutput
import com.bbpillow.haku.network.external.PcLinkSlot
import com.bbpillow.haku.surface.settings.AiChatClientUi
import com.bbpillow.haku.network.external.ExternalProposalViewOutput
import com.bbpillow.haku.platform.notify.ExternalConsentNotifier
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.settings.PcConnectScreen
import com.bbpillow.haku.surface.settings.PcConnectUiState
import com.bbpillow.haku.surface.settings.PcLinkActions
import com.bbpillow.haku.platform.network.PcConnectController
import com.bbpillow.haku.platform.network.PcConnectServerState
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val CONSENT_HOUR_MS = 3_600_000L
private const val ACCESS_LOG_LIMIT = 20
private const val ACCESS_LOG_STATS_LIMIT = 1_000
private const val SHORT_ID_CHARS = 8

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
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) resumeTick++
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
  LaunchedEffect(dataVersion, resumeTick) {
    graph.pcConnect.refreshState()
    graph.aiChatConnect.refreshState()
    hakuId = graph.pcConnect.hakuId()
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
    aiChatState = aiChatServerState.toUi().copy(aiChatClients = aiChatClients),
    onRevokeClient = { id -> scope.launch { graph.aiChatConnect.revokeClient(id) } },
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
