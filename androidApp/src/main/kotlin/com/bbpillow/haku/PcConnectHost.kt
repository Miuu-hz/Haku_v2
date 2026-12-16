package com.bbpillow.haku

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
import com.bbpillow.haku.network.external.ExternalProposalAcceptOutput
import com.bbpillow.haku.network.external.ExternalProposalViewOutput
import com.bbpillow.haku.platform.notify.ExternalConsentNotifier
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.settings.PcConnectScreen
import com.bbpillow.haku.surface.settings.PcConnectUiState
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val CONSENT_HOUR_MS = 3_600_000L
private const val ACCESS_LOG_LIMIT = 20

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
  var busyProposalIds by remember { mutableStateOf<Set<String>>(emptySet()) }
  LaunchedEffect(dataVersion, resumeTick) {
    graph.pcConnect.refreshState()
    graph.safeIo {
      Triple(
        externalMemory.consentRequests(),
        externalNoteAcceptor.listPending(),
        externalMemory.log(ACCESS_LOG_LIMIT),
      )
    }?.let { (requests, proposals, logs) ->
      pendingRequests = requests
      pendingProposals = proposals
      accessLogs = logs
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

  PcConnectScreen(
    state = PcConnectUiState(
      enabled = serverState.enabled,
      status = serverState.status,
      pairedDesktopName = serverState.pairedDesktopName,
      pendingPairing = serverState.pendingPairing,
      pairingInProgress = serverState.pairingInProgress,
      error = serverState.error,
      pendingRequests = pendingRequests,
      pendingProposals = pendingProposals,
      busyProposalIds = busyProposalIds,
      accessLogs = accessLogs,
    ),
    onToggle = { on ->
      if (on) {
        if (!NotifyAccess.granted(activity)) graph.needNotifications.value = true
        graph.pcConnect.start()
      } else {
        graph.pcConnect.stop()
      }
    },
    onStartPairing = { code ->
      graph.pcConnect.startPairing(code)
    },
    onConfirmPairing = {
      if (!NotifyAccess.granted(activity)) graph.needNotifications.value = true
      graph.pcConnect.confirmPairing()
    },
    onCancelPairing = {
      graph.pcConnect.cancelPairing()
    },
    onUnpair = {
      graph.pcConnect.unpair()
      Toast.makeText(activity, "ยกเลิกการจับคู่แล้ว", Toast.LENGTH_SHORT).show()
    },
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
