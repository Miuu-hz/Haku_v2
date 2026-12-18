package com.bbpillow.haku.platform.network

import android.util.Log
import com.bbpillow.haku.network.external.A2aPageAttachmentOutput
import com.bbpillow.haku.network.external.A2aTaskJson
import com.bbpillow.haku.network.external.A2aTaskRpcOutput
import com.bbpillow.haku.network.external.A2aTaskRules
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskStateStore
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import com.bbpillow.haku.surface.a2a.A2aDraftAttachmentUi
import com.bbpillow.haku.surface.a2a.A2aTasksUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Coordinates phone-to-PC A2A task RPCs (`task.start`, `task.status`, `task.result`, `task.stop`)
 * over the active [PcConnectController] session, backed by RAM-only [A2aTaskStateStore].
 */
class A2aTaskController internal constructor(
  private val sendRpc: suspend (ByteArray) -> PcLinkTaskRpcResult,
  private val hasActiveSession: () -> Boolean,
  private val isConnectionEnabled: () -> Boolean,
  private val stateStore: A2aTaskStateStore = A2aTaskStateStore(),
) {
  constructor(pcConnect: PcConnectController) : this(
    sendRpc = pcConnect::sendTaskRpc,
    hasActiveSession = pcConnect::hasActiveSession,
    isConnectionEnabled = { pcConnect.state.value.enabled },
  )

  private val _state = MutableStateFlow(A2aTasksUiState())
  val state: StateFlow<A2aTasksUiState> = _state.asStateFlow()

  fun hasActiveTasks(): Boolean = stateStore.hasActiveTasks()

  fun setDraftPrompt(prompt: String) {
    _state.update { it.copy(draftPrompt = prompt, error = null) }
  }

  fun setDraftAttachment(ready: A2aPageAttachmentOutput.Ready) {
    _state.update {
      it.copy(
        draftAttachment = A2aDraftAttachmentUi(
          pageId = ready.pageId,
          title = ready.attachment.title,
          text = ready.attachment.text,
          truncated = ready.truncated,
        ),
        error = null,
      )
    }
  }

  fun clearDraftAttachment() {
    _state.update { it.copy(draftAttachment = null, error = null) }
  }

  fun clearError() {
    _state.update { it.copy(error = null) }
  }

  fun clear() {
    stateStore.clear()
    _state.value = A2aTasksUiState()
  }

  suspend fun startTask(input: A2aTaskStartInput): A2aTaskSummaryRecord? {
    val validationError = A2aTaskRules.validateInput(input)
    if (validationError != null) {
      _state.update { it.copy(error = mapValidationError(input, validationError)) }
      return null
    }
    if (_state.value.starting) return null

    _state.update { it.copy(starting = true, error = null) }
    try {
      val payload = A2aTaskJson.encodeStartRequest(input).toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        Log.w(TAG, "task.start failed result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return null
      }
      val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))
      return when (decoded) {
        is A2aTaskRpcOutput.Task -> {
          stateStore.mergeTask(decoded.task)
          Log.i(TAG, "task.start ok taskId=${decoded.task.taskId} state=${decoded.task.state}")
          _state.update {
            it.copy(
              draftPrompt = "",
              draftAttachment = null,
              tasks = stateStore.tasks(),
              results = stateStore.resultsFlow.value,
              error = null,
            )
          }
          decoded.task
        }
        is A2aTaskRpcOutput.Error -> {
          Log.w(TAG, "task.start error code=${decoded.error.code}")
          _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
          null
        }
        else -> {
          Log.w(TAG, "task.start bad_reply")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      _state.update { it.copy(starting = false) }
    }
  }

  suspend fun refreshTasks(silent: Boolean = false): List<A2aTaskSummaryRecord>? {
    if (!silent) {
      _state.update { it.copy(refreshing = true, error = null) }
    }
    try {
      val payload = A2aTaskJson.encodeStatusRequest().toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        if (!silent) {
          Log.w(TAG, "task.status list failed result=${rpc::class.simpleName}")
          _state.update { it.copy(error = mapTransportError(rpc)) }
        }
        return null
      }
      val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))
      return when (decoded) {
        is A2aTaskRpcOutput.TaskList -> {
          stateStore.mergeTaskList(decoded.tasks)
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = stateStore.resultsFlow.value,
              error = if (silent) it.error else null,
            )
          }
          decoded.tasks
        }
        is A2aTaskRpcOutput.Error -> {
          if (!silent) {
            Log.w(TAG, "task.status list error code=${decoded.error.code}")
            _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
          }
          null
        }
        else -> {
          if (!silent) {
            Log.w(TAG, "task.status list bad_reply")
            _state.update { it.copy(error = MSG_BAD_REPLY) }
          }
          null
        }
      }
    } finally {
      if (!silent) {
        _state.update { it.copy(refreshing = false) }
      }
    }
  }

  suspend fun refreshTask(taskId: String): A2aTaskSummaryRecord? {
    if (taskId.isBlank()) return null
    val payload = A2aTaskJson.encodeStatusRequest(taskId).toByteArray(Charsets.UTF_8)
    val rpc = sendWithSessionRetry(payload)
    if (rpc !is PcLinkTaskRpcResult.Ok) {
      Log.w(TAG, "task.status failed taskId=$taskId result=${rpc::class.simpleName}")
      _state.update { it.copy(error = mapTransportError(rpc)) }
      return null
    }
    return when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
      is A2aTaskRpcOutput.Task -> {
        stateStore.mergeTask(decoded.task)
        _state.update {
          it.copy(
            tasks = stateStore.tasks(),
            results = stateStore.resultsFlow.value,
            error = null,
          )
        }
        decoded.task
      }
      is A2aTaskRpcOutput.Error -> {
        Log.w(TAG, "task.status error taskId=$taskId code=${decoded.error.code}")
        _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
        null
      }
      else -> {
        Log.w(TAG, "task.status bad_reply taskId=$taskId")
        _state.update { it.copy(error = MSG_BAD_REPLY) }
        null
      }
    }
  }

  suspend fun fetchResult(taskId: String): A2aTaskSummaryRecord? {
    if (taskId.isBlank()) return null
    _state.update { it.copy(loadingResultTaskIds = it.loadingResultTaskIds + taskId, error = null) }
    try {
      val payload = A2aTaskJson.encodeResultRequest(taskId).toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        Log.w(TAG, "task.result failed taskId=$taskId result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return null
      }
      return when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
        is A2aTaskRpcOutput.TaskResult -> {
          stateStore.putResult(decoded.result)
          Log.i(TAG, "task.result ok taskId=${decoded.result.task.taskId} chars=${decoded.result.resultText?.length ?: 0}")
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = stateStore.resultsFlow.value,
              error = null,
            )
          }
          decoded.result.task
        }
        is A2aTaskRpcOutput.Error -> {
          Log.w(TAG, "task.result error taskId=$taskId code=${decoded.error.code}")
          _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
          null
        }
        else -> {
          Log.w(TAG, "task.result bad_reply taskId=$taskId")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      _state.update { it.copy(loadingResultTaskIds = it.loadingResultTaskIds - taskId) }
    }
  }

  suspend fun stopTask(taskId: String): A2aTaskSummaryRecord? {
    if (taskId.isBlank()) return null
    _state.update { it.copy(stoppingTaskIds = it.stoppingTaskIds + taskId, error = null) }
    try {
      val payload = A2aTaskJson.encodeStopRequest(taskId).toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        Log.w(TAG, "task.stop failed taskId=$taskId result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return null
      }
      return when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
        is A2aTaskRpcOutput.Task -> {
          stateStore.mergeTask(decoded.task)
          Log.i(TAG, "task.stop ok taskId=${decoded.task.taskId} state=${decoded.task.state}")
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = stateStore.resultsFlow.value,
              error = null,
            )
          }
          decoded.task
        }
        is A2aTaskRpcOutput.Error -> {
          Log.w(TAG, "task.stop error taskId=$taskId code=${decoded.error.code}")
          _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
          null
        }
        else -> {
          Log.w(TAG, "task.stop bad_reply taskId=$taskId")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      _state.update { it.copy(stoppingTaskIds = it.stoppingTaskIds - taskId) }
    }
  }

  private suspend fun sendWithSessionRetry(payloadUtf8: ByteArray): PcLinkTaskRpcResult {
    val first = sendRpc(payloadUtf8)
    if (first !is PcLinkTaskRpcResult.SessionExpired) return first
    val deadlineMs = System.currentTimeMillis() + SESSION_REOPEN_WAIT_MS
    while (isConnectionEnabled() && System.currentTimeMillis() < deadlineMs) {
      if (hasActiveSession()) break
      delay(SESSION_REOPEN_POLL_MS)
    }
    if (!isConnectionEnabled()) return PcLinkTaskRpcResult.NotConnected
    return sendRpc(payloadUtf8)
  }

  private fun mapValidationError(input: A2aTaskStartInput, reason: String): String = when {
    input.prompt.trim().isEmpty() -> "กรุณาพิมพ์คำสั่งก่อน"
    reason.contains("exceeds", ignoreCase = true) || reason.contains("exceed", ignoreCase = true) ->
      "ข้อความยาวเกินกำหนด กรุณาย่อข้อความแล้วลองใหม่"
    else -> "ข้อมูลคำสั่งไม่ถูกต้อง"
  }

  private fun mapTransportError(result: PcLinkTaskRpcResult): String = when (result) {
    is PcLinkTaskRpcResult.Ok -> ""
    PcLinkTaskRpcResult.NotConnected -> "ยังไม่ได้เชื่อมคอม กรุณาเปิดเชื่อมคอมก่อน"
    PcLinkTaskRpcResult.PcOffline -> "คอมออฟไลน์หรือไม่ตอบสนอง กรุณาลองใหม่"
    PcLinkTaskRpcResult.SessionExpired -> "เซสชันเชื่อมคอมหมดอายุ กรุณาลองใหม่อีกครั้ง"
    PcLinkTaskRpcResult.Unpaired -> "ยกเลิกการจับคู่กับคอมแล้ว"
    is PcLinkTaskRpcResult.HttpError -> when (result.httpStatus) {
      413 -> "ข้อความยาวเกินกำหนด กรุณาย่อข้อความแล้วลองใหม่"
      else -> "ส่งคำสั่งไม่สำเร็จ (${result.httpStatus})"
    }
    is PcLinkTaskRpcResult.BadReply -> MSG_BAD_REPLY
  }

  private fun mapRpcErrorCode(code: String): String = when (code) {
    "queue_full" -> "คิวงานบนคอมเต็มแล้ว กรุณารอสักครู่"
    "not_found" -> "ไม่พบงานนี้บนคอม"
    "bad_request" -> "คำสั่งไม่ถูกต้อง"
    else -> "คอมทำงานไม่สำเร็จ"
  }

  private companion object {
    const val TAG = "HakuA2aTask"
    const val SESSION_REOPEN_WAIT_MS = 2_500L
    const val SESSION_REOPEN_POLL_MS = 50L
    const val MSG_BAD_REPLY = "คำตอบจากคอมไม่ถูกต้อง"
  }
}
