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
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.platform.notify.ExternalConsentNotifier
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.settings.PcConnectScreen
import com.bbpillow.haku.surface.settings.PcConnectUiState
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val CONSENT_HOUR_MS = 3_600_000L
private const val ACCESS_LOG_LIMIT = 20

/**
 * Host for [PcConnectScreen]: binds [AppGraph.pcConnect] state to the UI, refreshes pending consent requests
 * and recent access logs on [AppGraph.externalDataVersion] and `ON_RESUME`, and forwards consent decisions.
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
  var accessLogs by remember { mutableStateOf<List<ExternalAccessLogRecord>>(emptyList()) }
  LaunchedEffect(dataVersion, resumeTick) {
    graph.safeIo {
      externalMemory.consentRequests() to externalMemory.log(ACCESS_LOG_LIMIT)
    }?.let { (requests, logs) ->
      pendingRequests = requests
      accessLogs = logs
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
      running = serverState.running,
      url = serverState.url,
      token = serverState.token,
      error = serverState.error,
      pendingRequests = pendingRequests,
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
    onRotateToken = {
      graph.pcConnect.rotateToken()
      Toast.makeText(activity, "สร้างรหัสใหม่แล้ว", Toast.LENGTH_SHORT).show()
    },
    onCopyUrl = { url -> copyToClipboard(activity, "Haku PC URL", url, sensitive = false, toast = "คัดลอกที่อยู่แล้ว") },
    onCopyToken = { token -> copyToClipboard(activity, "Haku PC token", token, sensitive = true, toast = "คัดลอกรหัสแล้ว") },
    onAllowOnce = { id -> decideConsent(id) { externalGateway.allowOnce(id) } },
    onAllowHour = { id -> decideConsent(id) { externalGateway.allowFor(id, CONSENT_HOUR_MS) } },
    onDeny = { id -> decideConsent(id) { externalGateway.deny(id) } },
    onBack = onBack,
    tzOffsetMinutes = graph.tzOffsetMinutes,
    contentPadding = FullScreenPadding,
  )
}

private fun copyToClipboard(
  activity: FragmentActivity,
  label: String,
  text: String,
  sensitive: Boolean,
  toast: String,
) {
  val clipboard = activity.getSystemService(ClipboardManager::class.java)
  val clip = ClipData.newPlainText(label, text).apply {
    if (sensitive) {
      description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
      }
    }
  }
  clipboard?.setPrimaryClip(clip)
  Toast.makeText(activity, toast, Toast.LENGTH_SHORT).show()
}
