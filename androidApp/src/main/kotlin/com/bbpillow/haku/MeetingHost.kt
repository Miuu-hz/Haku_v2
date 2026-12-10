package com.bbpillow.haku

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.bbpillow.haku.surface.meeting.MeetingRecordScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class PendingMicAction { START, RETRY }

/**
 * Host for [MeetingRecordScreen]: refreshes pending recordings on entry, gates start on an available on-device model,
 * requests `RECORD_AUDIO` only when the user taps start/retry, and forwards controls to [AppGraph.meetingRecorder].
 */
@Composable
internal fun MeetingHost(
  graph: AppGraph,
  activity: FragmentActivity,
  onOpenPage: (String) -> Unit,
  onBack: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val state by graph.meetingRecorder.state.collectAsState()
  var pendingAction by remember { mutableStateOf<PendingMicAction?>(null) }
  var checkingModel by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) { graph.meetingRecorder.refreshPending() }

  val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    val action = pendingAction
    pendingAction = null
    if (!granted) {
      Toast.makeText(activity, "ต้องอนุญาตไมโครโฟนก่อนจึงจะอัดประชุมได้ เปิดได้ในการตั้งค่าเครื่อง", Toast.LENGTH_LONG).show()
    } else {
      when (action) {
        PendingMicAction.START -> graph.meetingRecorder.startRecording()
        PendingMicAction.RETRY -> graph.meetingRecorder.retryProcessing()
        null -> Unit
      }
    }
  }

  val launchWithMic: (PendingMicAction) -> Unit = { action ->
    if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
      when (action) {
        PendingMicAction.START -> graph.meetingRecorder.startRecording()
        PendingMicAction.RETRY -> graph.meetingRecorder.retryProcessing()
      }
    } else {
      pendingAction = action
      micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
  }

  val onStart: () -> Unit = {
    if (!checkingModel) {
      checkingModel = true
      scope.launch {
        val config = try {
          graph.modelConfig()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          logFailure("HakuMeeting", "model config unavailable", e)
          null
        } finally {
          checkingModel = false
        }
        if (config == null) {
          Toast.makeText(activity, "ยังไม่มีโมเดล AI ในเครื่อง ดาวน์โหลด Gemma ในตั้งค่า → จัดการโมเดลก่อน", Toast.LENGTH_LONG).show()
        } else {
          launchWithMic(PendingMicAction.START)
        }
      }
    }
  }

  MeetingRecordScreen(
    state = state,
    onStart = onStart,
    onStop = { graph.meetingRecorder.stopAndProcess() },
    onCancelRecording = { graph.meetingRecorder.cancelRecording() },
    onRetry = { launchWithMic(PendingMicAction.RETRY) },
    onDiscardPending = { graph.meetingRecorder.discardPending() },
    onOpenPage = onOpenPage,
    onRecordAgain = { graph.meetingRecorder.resetIfDone() },
    onBack = onBack,
    contentPadding = FullScreenPadding,
  )
}
