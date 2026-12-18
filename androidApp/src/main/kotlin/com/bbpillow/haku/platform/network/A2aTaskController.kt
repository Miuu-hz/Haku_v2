package com.bbpillow.haku.platform.network

import android.util.Log
import com.bbpillow.haku.network.external.A2aPageAttachmentOutput
import com.bbpillow.haku.network.external.A2aTaskJson
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskRpcOutput
import com.bbpillow.haku.network.external.A2aTaskRules
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskStateStore
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import com.bbpillow.haku.surface.a2a.A2aDraftAttachmentUi
import com.bbpillow.haku.surface.a2a.A2aTasksUiState
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates phone-to-PC A2A task RPCs (`task.start`, `task.status`, `task.result`, `task.stop`)
 * over the active [PcConnectController] session, backed by RAM-only [A2aTaskStateStore].
 * All [A2aTaskStateStore] mutations are serialized onto [mainDispatcher].
 */
class A2aTaskController internal constructor(
  private val sendRpc: suspend (ByteArray) -> PcLinkTaskRpcResult,
  private val hasActiveSession: () -> Boolean,
  private val isConnectionEnabled: () -> Boolean,
  private val preparePageAttachment: (suspend (pageId: String) -> A2aPageAttachmentOutput?)? = null,
  private val stateStore: A2aTaskStateStore = A2aTaskStateStore(),
  private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
  private val sessionReopenWaitMs: Long = SESSION_REOPEN_WAIT_MS,
  private val log: (String) -> Unit = {},
) {
  constructor(
    pcConnect: PcConnectController,
    preparePageAttachment: (suspend (pageId: String) -> A2aPageAttachmentOutput?)? = null,
  ) : this(
    sendRpc = pcConnect::sendTaskRpc,
    hasActiveSession = pcConnect::hasActiveSession,
    isConnectionEnabled = { pcConnect.state.value.enabled },
    preparePageAttachment = preparePageAttachment,
    log = { msg -> Log.i(TAG, msg) },
  )

  private val mainScope = CoroutineScope(SupervisorJob() + mainDispatcher)
  private val generation = AtomicLong(0L)
  private val mutationSeq = AtomicLong(0L)
  private val pinnedResults = LinkedHashMap<String, String>()

  private val _state = MutableStateFlow(A2aTasksUiState())
  val state: StateFlow<A2aTasksUiState> = _state.asStateFlow()

  fun hasActiveTasks(): Boolean = stateStore.hasActiveTasks()

  fun setDraftPrompt(prompt: String) {
    val opGen = generation.get()
    mainScope.launch {
      if (generation.get() == opGen) {
        _state.update { it.copy(draftPrompt = prompt, error = null) }
      }
    }
  }

  fun setDraftAttachment(ready: A2aPageAttachmentOutput.Ready) {
    val opGen = generation.get()
    mainScope.launch {
      if (generation.get() == opGen) {
        setDraftAttachmentLocked(ready)
      }
    }
  }

  fun clearDraftAttachment() {
    val opGen = generation.get()
    mainScope.launch {
      if (generation.get() == opGen) {
        _state.update { it.copy(draftAttachment = null, error = null) }
      }
    }
  }

  fun clearError() {
    val opGen = generation.get()
    mainScope.launch {
      if (generation.get() == opGen) {
        _state.update { it.copy(error = null) }
      }
    }
  }

  private var startBusy = false

  fun clear() {
    generation.incrementAndGet()
    mainScope.launch {
      // bump again on Main: an op that started between the off-Main bump and this wipe must not commit after it
      generation.incrementAndGet()
      pinnedResults.clear()
      stateStore.clear()
      _state.value = A2aTasksUiState()
    }
  }

  suspend fun revalidateDraftAttachment(): A2aPageAttachmentOutput? = withContext(mainDispatcher) {
    val opGen = generation.get()
    val currentAtt = _state.value.draftAttachment ?: return@withContext null
    val verifier = preparePageAttachment ?: return@withContext null
    val prepared = verifier.invoke(currentAtt.pageId) ?: return@withContext null
    if (generation.get() != opGen) return@withContext null
    val latestAtt = _state.value.draftAttachment
    if (latestAtt == null || latestAtt.pageId != currentAtt.pageId) return@withContext null
    when (prepared) {
      is A2aPageAttachmentOutput.Ready -> setDraftAttachmentLocked(prepared)
      is A2aPageAttachmentOutput.Locked -> _state.update {
        it.copy(draftAttachment = null, error = MSG_ATTACHMENT_LOCKED)
      }
      is A2aPageAttachmentOutput.NotFound -> _state.update {
        it.copy(draftAttachment = null, error = MSG_ATTACHMENT_NOT_FOUND)
      }
      is A2aPageAttachmentOutput.Empty -> _state.update {
        it.copy(draftAttachment = null, error = MSG_ATTACHMENT_EMPTY)
      }
    }
    prepared
  }

  suspend fun startTask(
    input: A2aTaskStartInput,
    attachmentPageId: String? = null,
    onAttachmentRejected: ((A2aPageAttachmentOutput) -> Unit)? = null,
  ): A2aTaskSummaryRecord? = withContext(mainDispatcher) {
    val opGen = generation.get()
    if (_state.value.starting || startBusy) return@withContext null
    // ponytail: Main-only flag covers the attachment check before `starting` is set (double tap on confirm)
    startBusy = true
    try {

    val pageIdToVerify = attachmentPageId
      ?: if (input.attachment != null) _state.value.draftAttachment?.pageId else null

    val effectiveInput = if (pageIdToVerify != null && preparePageAttachment != null) {
      val verified = preparePageAttachment.invoke(pageIdToVerify)
      if (generation.get() != opGen) return@withContext null
      when (verified) {
        is A2aPageAttachmentOutput.Ready -> input.copy(attachment = verified.attachment)
        is A2aPageAttachmentOutput.Locked -> {
          _state.update { it.copy(draftAttachment = null, error = MSG_ATTACHMENT_LOCKED) }
          onAttachmentRejected?.invoke(verified)
          return@withContext null
        }
        is A2aPageAttachmentOutput.NotFound -> {
          _state.update { it.copy(draftAttachment = null, error = MSG_ATTACHMENT_NOT_FOUND) }
          onAttachmentRejected?.invoke(verified)
          return@withContext null
        }
        is A2aPageAttachmentOutput.Empty -> {
          _state.update { it.copy(draftAttachment = null, error = MSG_ATTACHMENT_EMPTY) }
          onAttachmentRejected?.invoke(verified)
          return@withContext null
        }
        null -> {
          _state.update { it.copy(error = MSG_ATTACHMENT_READ_FAILED) }
          return@withContext null
        }
      }
    } else {
      input
    }

    val validationError = A2aTaskRules.validateInput(effectiveInput)
    if (validationError != null) {
      _state.update { it.copy(error = mapValidationError(effectiveInput, validationError)) }
      return@withContext null
    }

    _state.update { it.copy(starting = true, error = null) }
    try {
      val payload = A2aTaskJson.encodeStartRequest(effectiveInput).toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (generation.get() != opGen) return@withContext null
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        log("task.start failed result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return@withContext null
      }
      val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))
      when (decoded) {
        is A2aTaskRpcOutput.Task -> {
          mutationSeq.incrementAndGet()
          stateStore.mergeTask(decoded.task)
          log("task.start ok taskId=${decoded.task.taskId} state=${decoded.task.state}")
          _state.update {
            it.copy(
              draftPrompt = "",
              draftAttachment = null,
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              error = null,
            )
          }
          decoded.task
        }
        is A2aTaskRpcOutput.Error -> {
          log("task.start error code=${decoded.error.code}")
          _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
          null
        }
        else -> {
          log("task.start bad_reply")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      if (generation.get() == opGen) {
        _state.update { it.copy(starting = false) }
      }
    }
    } finally {
      startBusy = false
    }
  }

  suspend fun refreshTasks(silent: Boolean = false): List<A2aTaskSummaryRecord>? = withContext(mainDispatcher) {
    val opGen = generation.get()
    val seqBeforeSend = mutationSeq.get()
    if (!silent) {
      _state.update { it.copy(refreshing = true, error = null) }
    }
    try {
      val payload = A2aTaskJson.encodeStatusRequest().toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (generation.get() != opGen) return@withContext null
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        if (!silent) {
          log("task.status list failed result=${rpc::class.simpleName}")
          _state.update { it.copy(error = mapTransportError(rpc)) }
        }
        return@withContext null
      }
      if (mutationSeq.get() != seqBeforeSend) {
        log("task.status list skipped_stale_poll")
        return@withContext null
      }
      val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))
      when (decoded) {
        is A2aTaskRpcOutput.TaskList -> {
          stateStore.mergeTaskList(decoded.tasks)
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              error = if (silent) it.error else null,
            )
          }
          decoded.tasks
        }
        is A2aTaskRpcOutput.Error -> {
          if (!silent) {
            log("task.status list error code=${decoded.error.code}")
            _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
          }
          null
        }
        else -> {
          if (!silent) {
            log("task.status list bad_reply")
            _state.update { it.copy(error = MSG_BAD_REPLY) }
          }
          null
        }
      }
    } finally {
      if (!silent && generation.get() == opGen) {
        _state.update { it.copy(refreshing = false) }
      }
    }
  }

  suspend fun refreshTask(taskId: String): A2aTaskSummaryRecord? = withContext(mainDispatcher) {
    if (taskId.isBlank()) return@withContext null
    val opGen = generation.get()
    val seqBeforeSend = mutationSeq.get()
    val payload = A2aTaskJson.encodeStatusRequest(taskId).toByteArray(Charsets.UTF_8)
    val rpc = sendWithSessionRetry(payload)
    if (generation.get() != opGen) return@withContext null
    if (rpc !is PcLinkTaskRpcResult.Ok) {
      log("task.status failed taskId=$taskId result=${rpc::class.simpleName}")
      _state.update { it.copy(error = mapTransportError(rpc)) }
      return@withContext null
    }
    if (mutationSeq.get() != seqBeforeSend) {
      log("task.status skipped_stale taskId=$taskId")
      return@withContext null
    }
    when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
      is A2aTaskRpcOutput.Task -> {
        mutationSeq.incrementAndGet()
        stateStore.mergeTask(decoded.task)
        _state.update {
          it.copy(
            tasks = stateStore.tasks(),
            results = mergedResultsLocked(),
            error = null,
          )
        }
        decoded.task
      }
      is A2aTaskRpcOutput.Error -> {
        log("task.status error taskId=$taskId code=${decoded.error.code}")
        _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
        null
      }
      else -> {
        log("task.status bad_reply taskId=$taskId")
        _state.update { it.copy(error = MSG_BAD_REPLY) }
        null
      }
    }
  }

  suspend fun fetchResult(taskId: String): A2aTaskSummaryRecord? = withContext(mainDispatcher) {
    if (taskId.isBlank()) return@withContext null
    val opGen = generation.get()
    _state.update {
      it.copy(
        loadingResultTaskIds = it.loadingResultTaskIds + taskId,
        failedResultTaskIds = it.failedResultTaskIds - taskId,
        error = null,
      )
    }
    try {
      val payload = A2aTaskJson.encodeResultRequest(taskId).toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (generation.get() != opGen) return@withContext null
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        log("task.result failed taskId=$taskId result=${rpc::class.simpleName}")
        _state.update {
          it.copy(
            failedResultTaskIds = it.failedResultTaskIds + taskId,
            error = mapTransportError(rpc),
          )
        }
        return@withContext null
      }
      when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
        is A2aTaskRpcOutput.TaskResult -> {
          mutationSeq.incrementAndGet()
          stateStore.putResult(decoded.result)
          val fullText = decoded.result.resultText
          if (fullText != null) {
            pinnedResults.remove(taskId)
            pinnedResults[taskId] = fullText
            while (pinnedResults.size > A2aTaskLimits.MAX_RECENT_TASKS) {
              val oldestKey = pinnedResults.keys.firstOrNull() ?: break
              pinnedResults.remove(oldestKey)
            }
          } else {
            pinnedResults.remove(taskId)
          }
          log("task.result ok taskId=${decoded.result.task.taskId} chars=${fullText?.length ?: 0}")
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              failedResultTaskIds = it.failedResultTaskIds - taskId,
              error = null,
            )
          }
          decoded.result.task
        }
        is A2aTaskRpcOutput.Error -> {
          log("task.result error taskId=$taskId code=${decoded.error.code}")
          _state.update {
            it.copy(
              failedResultTaskIds = it.failedResultTaskIds + taskId,
              error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) },
            )
          }
          null
        }
        else -> {
          log("task.result bad_reply taskId=$taskId")
          _state.update {
            it.copy(
              failedResultTaskIds = it.failedResultTaskIds + taskId,
              error = MSG_BAD_REPLY,
            )
          }
          null
        }
      }
    } finally {
      if (generation.get() == opGen) {
        _state.update { it.copy(loadingResultTaskIds = it.loadingResultTaskIds - taskId) }
      }
    }
  }

  suspend fun stopTask(taskId: String): A2aTaskSummaryRecord? = withContext(mainDispatcher) {
    if (taskId.isBlank()) return@withContext null
    val opGen = generation.get()
    _state.update { it.copy(stoppingTaskIds = it.stoppingTaskIds + taskId, error = null) }
    try {
      val payload = A2aTaskJson.encodeStopRequest(taskId).toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (generation.get() != opGen) return@withContext null
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        log("task.stop failed taskId=$taskId result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return@withContext null
      }
      when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
        is A2aTaskRpcOutput.Task -> {
          mutationSeq.incrementAndGet()
          stateStore.mergeTask(decoded.task)
          log("task.stop ok taskId=${decoded.task.taskId} state=${decoded.task.state}")
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              error = null,
            )
          }
          decoded.task
        }
        is A2aTaskRpcOutput.Error -> {
          log("task.stop error taskId=$taskId code=${decoded.error.code}")
          _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
          null
        }
        else -> {
          log("task.stop bad_reply taskId=$taskId")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      if (generation.get() == opGen) {
        _state.update { it.copy(stoppingTaskIds = it.stoppingTaskIds - taskId) }
      }
    }
  }

  private fun setDraftAttachmentLocked(ready: A2aPageAttachmentOutput.Ready) {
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

  private fun mergedResultsLocked(): Map<String, String> {
    val storeResults = stateStore.resultsFlow.value
    if (pinnedResults.isEmpty()) return storeResults
    val combined = LinkedHashMap<String, String>(pinnedResults.size + storeResults.size)
    combined.putAll(pinnedResults)
    combined.putAll(storeResults)
    return combined
  }

  private suspend fun sendWithSessionRetry(payloadUtf8: ByteArray): PcLinkTaskRpcResult {
    val first = sendRpc(payloadUtf8)
    if (first !is PcLinkTaskRpcResult.SessionExpired) return first
    val deadlineMs = System.currentTimeMillis() + sessionReopenWaitMs
    while (isConnectionEnabled() && System.currentTimeMillis() < deadlineMs) {
      if (hasActiveSession()) break
      delay(SESSION_REOPEN_POLL_MS)
    }
    if (!isConnectionEnabled()) return PcLinkTaskRpcResult.NotConnected
    if (!hasActiveSession()) return PcLinkTaskRpcResult.SessionExpired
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
    PcLinkTaskRpcResult.SessionExpired -> "กำลังเชื่อมต่อคอมใหม่ ลองอีกครั้ง"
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

  internal companion object {
    private const val TAG = "HakuA2aTask"
    private const val SESSION_REOPEN_WAIT_MS = 2_500L
    private const val SESSION_REOPEN_POLL_MS = 50L
    private const val MSG_BAD_REPLY = "คำตอบจากคอมไม่ถูกต้อง"
    internal const val MSG_ATTACHMENT_LOCKED = "หน้านี้ล็อกอยู่ (ในเครื่อง) ปลดล็อกก่อนหากต้องการแนบส่งให้คอม"
    internal const val MSG_ATTACHMENT_EMPTY = "หน้านี้ยังไม่มีข้อความ"
    internal const val MSG_ATTACHMENT_NOT_FOUND = "หน้านี้ถูกลบไปแล้ว"
    internal const val MSG_ATTACHMENT_READ_FAILED = "อ่านหน้าไม่สำเร็จ ลองอีกครั้ง"
  }
}
