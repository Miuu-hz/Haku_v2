package com.bbpillow.haku.platform.network

import android.util.Log
import com.bbpillow.haku.action.PcTaskFollow
import com.bbpillow.haku.network.external.A2aApprovalDecision
import com.bbpillow.haku.network.external.A2aApprovalDetailRecord
import com.bbpillow.haku.network.external.A2aPageAttachmentOutput
import com.bbpillow.haku.network.external.A2aQuestionDetailRecord
import com.bbpillow.haku.network.external.A2aTaskJson
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskMode
import com.bbpillow.haku.network.external.A2aTaskRpcOutput
import com.bbpillow.haku.network.external.A2aTaskRules
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskStateStore
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import com.bbpillow.haku.network.external.A2aWorkspaceInfoRecord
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
 * Coordinates phone-to-PC A2A task RPCs (`task.start`, `task.status`, `task.result`, `task.stop`,
 * `workspace.info`, `approval.get`, `approval.respond`) over the active [PcConnectController]
 * session, backed by RAM-only [A2aTaskStateStore].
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
  private val onCancelApprovalNotification: (approvalId: String?) -> Unit = {},
  private val onCancelQuestionNotification: (questionId: String?) -> Unit = {},
  private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L },
  private val log: (String) -> Unit = {},
) {
  constructor(
    pcConnect: PcConnectController,
    preparePageAttachment: (suspend (pageId: String) -> A2aPageAttachmentOutput?)? = null,
    onCancelApprovalNotification: (approvalId: String?) -> Unit = {},
    onCancelQuestionNotification: (questionId: String?) -> Unit = {},
  ) : this(
    sendRpc = pcConnect::sendTaskRpc,
    hasActiveSession = pcConnect::hasActiveSession,
    isConnectionEnabled = { pcConnect.state.value.enabled },
    preparePageAttachment = preparePageAttachment,
    onCancelApprovalNotification = onCancelApprovalNotification,
    onCancelQuestionNotification = onCancelQuestionNotification,
    log = { msg -> Log.i(TAG, msg) },
  )

  private val mainScope = CoroutineScope(SupervisorJob() + mainDispatcher)
  private val generation = AtomicLong(0L)
  private val mutationSeq = AtomicLong(0L)
  private val pinnedResults = LinkedHashMap<String, String>()

  private val _state = MutableStateFlow(A2aTasksUiState())
  val state: StateFlow<A2aTasksUiState> = _state.asStateFlow()

  private val _pendingApprovalTarget = MutableStateFlow<Pair<String, String>?>(null)
  val pendingApprovalTarget: StateFlow<Pair<String, String>?> = _pendingApprovalTarget.asStateFlow()

  fun hasActiveTasks(): Boolean = stateStore.hasActiveTasks()

  fun setSelectedMode(mode: A2aTaskMode) {
    val opGen = generation.get()
    mainScope.launch {
      if (generation.get() == opGen) {
        val allowed = mode == A2aTaskMode.THINK || _state.value.workspaceInfo?.configured == true
        if (allowed) {
          _state.update { it.copy(selectedMode = mode, error = null) }
        }
      }
    }
  }

  fun requestApprovalOpen(taskId: String, approvalId: String) {
    if (taskId.isBlank() || approvalId.isBlank()) return
    _pendingApprovalTarget.value = taskId to approvalId
  }

  fun consumePendingApprovalTarget(target: Pair<String, String>) {
    _pendingApprovalTarget.compareAndSet(target, null)
  }

  fun dismissApprovalSheet() {
    val opGen = generation.get()
    mainScope.launch {
      if (generation.get() == opGen) {
        stateStore.putActiveApprovalDetail(null)
        _state.update { it.copy(activeApprovalDetail = null) }
      }
    }
  }

  fun onApprovalWakeup(taskId: String, approvalId: String) {
    if (taskId.isBlank() || approvalId.isBlank()) return
    val opGen = generation.get()
    log("approval.wakeup taskId=$taskId approvalId=$approvalId")
    mainScope.launch {
      if (generation.get() != opGen) return@launch
      if (!isConnectionEnabled() || !hasActiveSession()) return@launch
      refreshTask(taskId)
      if (generation.get() != opGen) return@launch
      val currentTask = stateStore.task(taskId)
      if (currentTask == null || (currentTask.state == A2aTaskState.WAITING_APPROVAL && currentTask.pendingApproval?.approvalId == approvalId)) {
        loadApprovalDetail(taskId, approvalId)
      }
    }
  }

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
  private var respondingApprovalBusy: String? = null
  private var respondingQuestionBusy: String? = null

  fun clear() {
    generation.incrementAndGet()
    _pendingApprovalTarget.value = null
    onCancelApprovalNotification(null)
    onCancelQuestionNotification(null)
    mainScope.launch {
      // bump again on Main: an op that started between the off-Main bump and this wipe must not commit after it
      generation.incrementAndGet()
      startBusy = false
      respondingApprovalBusy = null
      respondingQuestionBusy = null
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
    /** False = [input] carries its own attachment: the page waiting on the A2A page must not take its place. */
    attachmentFromDraft: Boolean = true,
  ): A2aTaskSummaryRecord? = withContext(mainDispatcher) {
    val opGen = generation.get()
    if (_state.value.starting || startBusy) return@withContext null
    // ponytail: Main-only flag covers the attachment check before `starting` is set (double tap on confirm)
    startBusy = true
    try {

    val pageIdToVerify = attachmentPageId
      ?: if (attachmentFromDraft && input.attachment != null) _state.value.draftAttachment?.pageId else null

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
            // a task sent from chat or the job queue must not wipe what the user is writing on the A2A page
            val sentDraft = it.draftPrompt.trim() == effectiveInput.prompt.trim()
            it.copy(
              draftPrompt = if (sentDraft) "" else it.draftPrompt,
              draftAttachment = if (sentDraft) null else it.draftAttachment,
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              activeApprovalDetail = stateStore.activeApprovalDetail(),
              activeQuestionDetail = stateStore.activeQuestionDetail(),
              error = null,
            )
          }
          decoded.task
        }
        is A2aTaskRpcOutput.Error -> {
          log("task.start error code=${decoded.error.code}")
          // the fixed text is what the chat matches on, so the PC's own wording must not replace it
          val msg = if (decoded.error.code == A2aTaskLimits.ERROR_CONTINUE_NOT_FOUND) MSG_CONTINUE_NOT_FOUND
          else decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }
          _state.update { it.copy(error = msg) }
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
          val beforeIds = pendingIdsLocked()
          stateStore.mergeTaskList(decoded.tasks)
          cancelStaleNotifications(beforeIds)
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              activeApprovalDetail = stateStore.activeApprovalDetail(),
              activeQuestionDetail = stateStore.activeQuestionDetail(),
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
        val beforeIds = pendingIdsLocked()
        mutationSeq.incrementAndGet()
        stateStore.mergeTask(decoded.task)
        cancelStaleNotifications(beforeIds)
        _state.update {
          it.copy(
            tasks = stateStore.tasks(),
            results = mergedResultsLocked(),
            activeApprovalDetail = stateStore.activeApprovalDetail(),
            activeQuestionDetail = stateStore.activeQuestionDetail(),
            error = null,
          )
        }
        decoded.task
      }
      is A2aTaskRpcOutput.Error -> {
        log("task.status error taskId=$taskId code=${decoded.error.code}")
        // Haku Desktop restarted: it will never know this task again. An end, not an error to show on whatever card is up.
        if (decoded.error.code == PcTaskFollow.UNKNOWN_CODE) return@withContext PcTaskFollow.unknownToPc(taskId)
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
              activeApprovalDetail = stateStore.activeApprovalDetail(),
              activeQuestionDetail = stateStore.activeQuestionDetail(),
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
          val beforeIds = pendingIdsLocked()
          mutationSeq.incrementAndGet()
          stateStore.mergeTask(decoded.task)
          cancelStaleNotifications(beforeIds)
          log("task.stop ok taskId=${decoded.task.taskId} state=${decoded.task.state}")
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              activeApprovalDetail = stateStore.activeApprovalDetail(),
              activeQuestionDetail = stateStore.activeQuestionDetail(),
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

  suspend fun refreshWorkspaceInfo(silent: Boolean = true): A2aWorkspaceInfoRecord? = withContext(mainDispatcher) {
    val opGen = generation.get()
    val payload = A2aTaskJson.encodeWorkspaceInfoRequest().toByteArray(Charsets.UTF_8)
    val rpc = sendWithSessionRetry(payload)
    if (generation.get() != opGen) return@withContext null
    if (rpc !is PcLinkTaskRpcResult.Ok) {
      if (!silent) {
        log("workspace.info failed result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
      }
      return@withContext null
    }
    when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
      is A2aTaskRpcOutput.WorkspaceInfo -> {
        stateStore.putWorkspaceInfo(decoded.workspace)
        log("workspace.info ok configured=${decoded.workspace.configured} caps=${decoded.workspace.capabilities.size}")
        _state.update {
          it.copy(
            workspaceInfo = decoded.workspace,
            selectedMode = if (decoded.workspace.configured) it.selectedMode else A2aTaskMode.THINK,
            error = if (silent) it.error else null,
          )
        }
        decoded.workspace
      }
      is A2aTaskRpcOutput.Error -> {
        if (!silent) {
          log("workspace.info error code=${decoded.error.code}")
          _state.update { it.copy(error = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }) }
        }
        null
      }
      else -> {
        if (!silent) {
          log("workspace.info bad_reply")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
        }
        null
      }
    }
  }

  suspend fun loadApprovalDetail(taskId: String, approvalId: String): A2aApprovalDetailRecord? = withContext(mainDispatcher) {
    if (taskId.isBlank() || approvalId.isBlank()) return@withContext null
    val opGen = generation.get()
    if (approvalId in _state.value.loadingApprovalIds) return@withContext null
    _state.update { it.copy(loadingApprovalIds = it.loadingApprovalIds + approvalId, error = null) }
    try {
      val cachedTask = stateStore.task(taskId)
      if (cachedTask != null &&
        (cachedTask.state != A2aTaskState.WAITING_APPROVAL ||
          (cachedTask.pendingApproval != null && cachedTask.pendingApproval?.approvalId != approvalId))
      ) {
        refreshTask(taskId)
        if (generation.get() != opGen) return@withContext null
      }
      val payload = A2aTaskJson.encodeApprovalGetRequest(taskId, approvalId).toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (generation.get() != opGen) return@withContext null
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        log("approval.get failed taskId=$taskId approvalId=$approvalId result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return@withContext null
      }
      when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
        is A2aTaskRpcOutput.ApprovalDetail -> {
          if (decoded.approval.taskId != taskId || decoded.approval.approvalId != approvalId) {
            log("approval.get id_mismatch taskId=$taskId approvalId=$approvalId")
            _state.update { it.copy(error = MSG_BAD_REPLY) }
            return@withContext null
          }
          stateStore.putActiveApprovalDetail(decoded.approval)
          val stored = stateStore.activeApprovalDetail()
          log("approval.get ok taskId=$taskId approvalId=$approvalId kind=${decoded.approval.kind.wire}")
          val receivedAt = monotonicMs()
          _state.update {
            val keepClock = it.activeApprovalDetail?.approvalId == stored?.approvalId
            it.copy(
              activeApprovalDetail = stored,
              approvalReceivedAtMs = if (keepClock) it.approvalReceivedAtMs else receivedAt,
              error = null,
            )
          }
          stored
        }
        is A2aTaskRpcOutput.Error -> {
          log("approval.get error taskId=$taskId approvalId=$approvalId code=${decoded.error.code}")
          val msg = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }
          if (decoded.error.code == "approval_expired" ||
            decoded.error.code == "approval_not_found" ||
            decoded.error.code == "not_found"
          ) {
            if (stateStore.activeApprovalDetail()?.approvalId == approvalId) {
              stateStore.putActiveApprovalDetail(null)
            }
            onCancelApprovalNotification(approvalId)
            _state.update {
              it.copy(
                activeApprovalDetail = stateStore.activeApprovalDetail(),
                error = msg,
              )
            }
            refreshTasks(silent = true)
          } else {
            _state.update { it.copy(error = msg) }
          }
          null
        }
        else -> {
          log("approval.get bad_reply taskId=$taskId approvalId=$approvalId")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      if (generation.get() == opGen) {
        _state.update { it.copy(loadingApprovalIds = it.loadingApprovalIds - approvalId) }
      }
    }
  }

  /** Deny needs no biometric. ALLOW is only reachable through [approveWithBiometricGate]. */
  suspend fun denyApproval(taskId: String, approvalId: String): A2aTaskSummaryRecord? = withContext(mainDispatcher) {
    val diffSha = diffShaFor(taskId, approvalId) ?: return@withContext null
    respondApproval(taskId, approvalId, A2aApprovalDecision.DENY, diffSha)
  }

  private fun diffShaFor(taskId: String, approvalId: String): String? {
    val detail = stateStore.activeApprovalDetail() ?: return null
    if (detail.taskId != taskId || detail.approvalId != approvalId) return null
    return A2aTaskRules.sha256Hex(detail.diffText)
  }

  private suspend fun respondApproval(
    taskId: String,
    approvalId: String,
    decision: A2aApprovalDecision,
    diffSha256: String,
  ): A2aTaskSummaryRecord? = withContext(mainDispatcher) {
    if (taskId.isBlank() || approvalId.isBlank()) return@withContext null
    val opGen = generation.get()
    if (respondingApprovalBusy != null || _state.value.respondingApprovalId != null) {
      return@withContext null
    }
    respondingApprovalBusy = approvalId
    _state.update { it.copy(respondingApprovalId = approvalId, error = null) }
    try {
      val payload = A2aTaskJson.encodeApprovalRespondRequest(taskId, approvalId, decision, diffSha256)
        .toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (generation.get() != opGen) return@withContext null
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        log("approval.respond failed taskId=$taskId approvalId=$approvalId decision=${decision.wire} result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return@withContext null
      }
      when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
        is A2aTaskRpcOutput.Task -> {
          mutationSeq.incrementAndGet()
          stateStore.mergeTask(decoded.task)
          if (stateStore.activeApprovalDetail()?.approvalId == approvalId) {
            stateStore.putActiveApprovalDetail(null)
          }
          onCancelApprovalNotification(approvalId)
          log("approval.respond ok taskId=${decoded.task.taskId} approvalId=$approvalId decision=${decision.wire} state=${decoded.task.state}")
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              activeApprovalDetail = stateStore.activeApprovalDetail(),
              activeQuestionDetail = stateStore.activeQuestionDetail(),
              error = null,
            )
          }
          decoded.task
        }
        is A2aTaskRpcOutput.Error -> {
          log("approval.respond error taskId=$taskId approvalId=$approvalId decision=${decision.wire} code=${decoded.error.code}")
          val msg = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }
          if (decoded.error.code == "approval_expired" || decoded.error.code == "approval_not_found") {
            if (stateStore.activeApprovalDetail()?.approvalId == approvalId) {
              stateStore.putActiveApprovalDetail(null)
            }
            onCancelApprovalNotification(approvalId)
            _state.update { it.copy(activeApprovalDetail = stateStore.activeApprovalDetail()) }
            // an allow may have landed before a retried send answered "expired": show the real task state, not just "หมดเวลา"
            val refreshed = refreshTask(taskId)
            if (generation.get() != opGen) return@withContext null
            val resolved = refreshed != null && refreshed.pendingApproval?.approvalId != approvalId
            _state.update {
              it.copy(error = if (resolved && decision == A2aApprovalDecision.ALLOW) MSG_APPROVAL_SETTLED else msg)
            }
          } else {
            _state.update { it.copy(error = msg) }
          }
          null
        }
        else -> {
          log("approval.respond bad_reply taskId=$taskId approvalId=$approvalId")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      if (generation.get() == opGen) {
        respondingApprovalBusy = null
        _state.update { it.copy(respondingApprovalId = null) }
      }
    }
  }

  internal fun approveWithBiometricGate(
    taskId: String,
    approvalId: String,
    isBiometricAvailable: () -> Boolean,
    promptBiometric: (onResult: (Boolean) -> Unit) -> Unit,
    onUnavailable: () -> Unit,
    scope: CoroutineScope = mainScope,
  ) {
    if (_state.value.respondingApprovalId != null || respondingApprovalBusy != null) return
    // hash of the diff on screen when the owner tapped: the PC refuses the allow if its diff differs
    val diffSha = diffShaFor(taskId, approvalId) ?: return
    if (!isBiometricAvailable()) {
      onUnavailable()
      return
    }
    promptBiometric { passed ->
      if (passed) {
        scope.launch {
          respondApproval(taskId, approvalId, A2aApprovalDecision.ALLOW, diffSha)
        }
      }
    }
  }

  // ---- ask-owner questions (no biometric: an answer is not a permission) ----

  fun dismissQuestionSheet() {
    val opGen = generation.get()
    mainScope.launch {
      if (generation.get() == opGen) {
        stateStore.putActiveQuestionDetail(null)
        _state.update { it.copy(activeQuestionDetail = null) }
      }
    }
  }

  fun onQuestionWakeup(taskId: String, questionId: String) {
    if (!A2aTaskRules.isHex32(taskId) || !A2aTaskRules.isHex32(questionId)) return
    val opGen = generation.get()
    log("question.wakeup taskId=$taskId questionId=$questionId")
    mainScope.launch {
      if (generation.get() != opGen) return@launch
      if (!isConnectionEnabled() || !hasActiveSession()) return@launch
      refreshTask(taskId)
      if (generation.get() != opGen) return@launch
      val currentTask = stateStore.task(taskId)
      if (currentTask == null ||
        (currentTask.state == A2aTaskState.WAITING_ANSWER && currentTask.pendingQuestion?.questionId == questionId)
      ) {
        loadQuestionDetail(taskId, questionId)
      }
    }
  }

  suspend fun loadQuestionDetail(taskId: String, questionId: String): A2aQuestionDetailRecord? = withContext(mainDispatcher) {
    if (taskId.isBlank() || questionId.isBlank()) return@withContext null
    val opGen = generation.get()
    if (questionId in _state.value.loadingQuestionIds) return@withContext null
    _state.update { it.copy(loadingQuestionIds = it.loadingQuestionIds + questionId, error = null) }
    try {
      val payload = A2aTaskJson.encodeQuestionGetRequest(taskId, questionId).toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (generation.get() != opGen) return@withContext null
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        log("question.get failed taskId=$taskId questionId=$questionId result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return@withContext null
      }
      when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
        is A2aTaskRpcOutput.QuestionDetail -> {
          if (decoded.question.taskId != taskId || decoded.question.questionId != questionId || decoded.task.taskId != taskId) {
            log("question.get id_mismatch taskId=$taskId questionId=$questionId")
            _state.update { it.copy(error = MSG_BAD_REPLY) }
            return@withContext null
          }
          val beforeIds = pendingIdsLocked()
          mutationSeq.incrementAndGet()
          stateStore.mergeTask(decoded.task)
          stateStore.putActiveQuestionDetail(decoded.question)
          cancelStaleNotifications(beforeIds)
          val stored = stateStore.activeQuestionDetail()
          log("question.get ok taskId=$taskId questionId=$questionId options=${decoded.question.options.size} shown=${stored != null}")
          val receivedAt = monotonicMs()
          _state.update {
            val keepClock = it.activeQuestionDetail?.questionId == stored?.questionId
            it.copy(
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              activeApprovalDetail = stateStore.activeApprovalDetail(),
              activeQuestionDetail = stored,
              questionReceivedAtMs = if (keepClock) it.questionReceivedAtMs else receivedAt,
              error = null,
            )
          }
          stored
        }
        is A2aTaskRpcOutput.Error -> {
          log("question.get error taskId=$taskId questionId=$questionId code=${decoded.error.code}")
          val msg = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }
          if (decoded.error.code == A2aTaskLimits.ERROR_QUESTION_EXPIRED || decoded.error.code == "not_found") {
            dropQuestion(questionId)
            _state.update { it.copy(activeQuestionDetail = stateStore.activeQuestionDetail(), error = msg) }
            refreshTask(taskId)
          } else {
            _state.update { it.copy(error = msg) }
          }
          null
        }
        else -> {
          log("question.get bad_reply taskId=$taskId questionId=$questionId")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      if (generation.get() == opGen) {
        _state.update { it.copy(loadingQuestionIds = it.loadingQuestionIds - questionId) }
      }
    }
  }

  /** Exactly one of [choiceIndex] / [text]. Single-flight; the shown question must match the ids. */
  suspend fun answerQuestion(
    taskId: String,
    questionId: String,
    choiceIndex: Int? = null,
    text: String? = null,
  ): A2aTaskSummaryRecord? = withContext(mainDispatcher) {
    if (taskId.isBlank() || questionId.isBlank() || (choiceIndex == null) == (text == null)) return@withContext null
    val shown = stateStore.activeQuestionDetail()
    if (shown == null || shown.taskId != taskId || shown.questionId != questionId) return@withContext null
    if (choiceIndex != null && choiceIndex !in shown.options.indices) return@withContext null
    if (text != null && (!shown.allowFreeText || text.isBlank() || text.length > A2aTaskLimits.MAX_QUESTION_TEXT_CHARS)) {
      return@withContext null
    }
    val opGen = generation.get()
    if (respondingQuestionBusy != null || _state.value.respondingQuestionId != null) return@withContext null
    respondingQuestionBusy = questionId
    _state.update { it.copy(respondingQuestionId = questionId, error = null) }
    try {
      val payload = A2aTaskJson.encodeQuestionAnswerRequest(taskId, questionId, choiceIndex, text)
        .toByteArray(Charsets.UTF_8)
      val rpc = sendWithSessionRetry(payload)
      if (generation.get() != opGen) return@withContext null
      val how = if (choiceIndex != null) "choice" else "text"
      if (rpc !is PcLinkTaskRpcResult.Ok) {
        log("question.answer failed taskId=$taskId questionId=$questionId how=$how result=${rpc::class.simpleName}")
        _state.update { it.copy(error = mapTransportError(rpc)) }
        return@withContext null
      }
      when (val decoded = A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))) {
        is A2aTaskRpcOutput.Task -> {
          val beforeIds = pendingIdsLocked()
          mutationSeq.incrementAndGet()
          stateStore.mergeTask(decoded.task)
          if (stateStore.activeQuestionDetail()?.questionId == questionId) stateStore.putActiveQuestionDetail(null)
          cancelStaleNotifications(beforeIds)
          onCancelQuestionNotification(questionId)
          log("question.answer ok taskId=$taskId questionId=$questionId how=$how state=${decoded.task.state}")
          _state.update {
            it.copy(
              tasks = stateStore.tasks(),
              results = mergedResultsLocked(),
              activeApprovalDetail = stateStore.activeApprovalDetail(),
              activeQuestionDetail = stateStore.activeQuestionDetail(),
              error = null,
            )
          }
          decoded.task
        }
        is A2aTaskRpcOutput.Error -> {
          log("question.answer error taskId=$taskId questionId=$questionId how=$how code=${decoded.error.code}")
          val msg = decoded.error.message.ifBlank { mapRpcErrorCode(decoded.error.code) }
          if (decoded.error.code == A2aTaskLimits.ERROR_QUESTION_EXPIRED || decoded.error.code == "not_found") {
            dropQuestion(questionId)
            _state.update { it.copy(activeQuestionDetail = stateStore.activeQuestionDetail()) }
            refreshTask(taskId)
            if (generation.get() != opGen) return@withContext null
            _state.update { it.copy(error = msg) }
          } else {
            _state.update { it.copy(error = msg) }
          }
          null
        }
        else -> {
          log("question.answer bad_reply taskId=$taskId questionId=$questionId")
          _state.update { it.copy(error = MSG_BAD_REPLY) }
          null
        }
      }
    } finally {
      if (generation.get() == opGen) {
        respondingQuestionBusy = null
        _state.update { it.copy(respondingQuestionId = null) }
      }
    }
  }

  private fun dropQuestion(questionId: String) {
    if (stateStore.activeQuestionDetail()?.questionId == questionId) stateStore.putActiveQuestionDetail(null)
    onCancelQuestionNotification(questionId)
  }

  private data class PendingIds(val approvals: Set<String>, val questions: Set<String>)

  private fun pendingIdsLocked(): PendingIds {
    val approvals = HashSet<String>()
    val questions = HashSet<String>()
    stateStore.tasks().forEach { task ->
      if (task.state == A2aTaskState.WAITING_APPROVAL) task.pendingApproval?.approvalId?.let(approvals::add)
      if (task.state == A2aTaskState.WAITING_ANSWER) task.pendingQuestion?.questionId?.let(questions::add)
    }
    stateStore.activeApprovalDetail()?.approvalId?.let(approvals::add)
    stateStore.activeQuestionDetail()?.questionId?.let(questions::add)
    return PendingIds(approvals, questions)
  }

  private fun cancelStaleNotifications(before: PendingIds) {
    if (before.approvals.isEmpty() && before.questions.isEmpty()) return
    val after = pendingIdsLocked()
    before.approvals.filter { it !in after.approvals }.forEach(onCancelApprovalNotification)
    before.questions.filter { it !in after.questions }.forEach(onCancelQuestionNotification)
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

  /** One request that does not touch the task list (sections, files). Null = no usable answer from the PC. */
  suspend fun call(request: String): A2aTaskRpcOutput? = withContext(mainDispatcher) {
    val opGen = generation.get()
    val rpc = sendWithSessionRetry(request.toByteArray(Charsets.UTF_8))
    if (generation.get() != opGen || rpc !is PcLinkTaskRpcResult.Ok) return@withContext null
    A2aTaskJson.decodeResponse(String(rpc.bodyUtf8, Charsets.UTF_8))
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
    PcLinkTaskRpcResult.NotConnected -> "ต่อคอมไม่ได้ ตรวจว่าเปิด Haku Desktop บนคอมอยู่ และเปิดเชื่อมคอมในตั้งค่าแล้ว"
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
    "workspace_not_configured" -> "ยังไม่ได้เลือกโฟลเดอร์ทำงานบนคอม กรุณาตั้งค่าใน Haku Desktop ก่อน"
    "approval_expired" -> "คำขออนุมัตินี้หมดเวลาหรือถูกดำเนินการไปแล้ว"
    "approval_not_found" -> "ไม่พบคำขออนุมัตินี้บนคอม"
    "question_expired" -> "คำถามนี้หมดเวลาหรือถูกตอบไปแล้ว"
    A2aTaskLimits.ERROR_CONTINUE_NOT_FOUND -> MSG_CONTINUE_NOT_FOUND
    else -> "คอมทำงานไม่สำเร็จ"
  }

  internal companion object {
    private const val TAG = "HakuA2aTask"
    internal const val MSG_CONTINUE_NOT_FOUND = "คอมจำงานก่อนหน้าไม่ได้แล้ว พิมพ์ @pc อีกครั้งเพื่อเริ่มใหม่"
    private const val SESSION_REOPEN_WAIT_MS = 2_500L
    private const val SESSION_REOPEN_POLL_MS = 50L
    private const val MSG_BAD_REPLY = "คำตอบจากคอมไม่ถูกต้อง"
    private const val MSG_APPROVAL_SETTLED = "คำขอนี้ถูกจัดการแล้ว ดูสถานะงานในรายการ"
    internal const val MSG_ATTACHMENT_LOCKED = "หน้านี้ล็อกอยู่ (ในเครื่อง) ปลดล็อกก่อนหากต้องการแนบส่งให้คอม"
    internal const val MSG_ATTACHMENT_EMPTY = "หน้านี้ยังไม่มีข้อความ"
    internal const val MSG_ATTACHMENT_NOT_FOUND = "หน้านี้ถูกลบไปแล้ว"
    internal const val MSG_ATTACHMENT_READ_FAILED = "อ่านหน้าไม่สำเร็จ ลองอีกครั้ง"
  }
}
