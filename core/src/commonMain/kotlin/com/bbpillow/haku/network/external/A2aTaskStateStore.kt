package com.bbpillow.haku.network.external

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure-KMP RAM-only state holder for recent PC-side A2A tasks and cached full results.
 * Keeps tasks sorted newest first, capped at [maxTasks] (20 by default), and drops cached
 * results for evicted or removed tasks.
 */
class A2aTaskStateStore(
  private val maxTasks: Int = A2aTaskLimits.MAX_RECENT_TASKS,
) {
  init {
    require(maxTasks >= 1) { "maxTasks must be at least 1" }
  }

  private val _tasks = MutableStateFlow<List<A2aTaskSummaryRecord>>(emptyList())
  private val _results = MutableStateFlow<Map<String, String>>(emptyMap())
  private val _workspaceInfo = MutableStateFlow<A2aWorkspaceInfoRecord?>(null)
  private val _activeApprovalDetail = MutableStateFlow<A2aApprovalDetailRecord?>(null)

  private val _activeQuestionDetail = MutableStateFlow<A2aQuestionDetailRecord?>(null)

  val tasksFlow: StateFlow<List<A2aTaskSummaryRecord>> = _tasks.asStateFlow()
  val resultsFlow: StateFlow<Map<String, String>> = _results.asStateFlow()
  val workspaceInfoFlow: StateFlow<A2aWorkspaceInfoRecord?> = _workspaceInfo.asStateFlow()
  val activeApprovalDetailFlow: StateFlow<A2aApprovalDetailRecord?> = _activeApprovalDetail.asStateFlow()

  val activeQuestionDetailFlow: StateFlow<A2aQuestionDetailRecord?> = _activeQuestionDetail.asStateFlow()

  fun tasks(): List<A2aTaskSummaryRecord> = _tasks.value

  fun task(taskId: String): A2aTaskSummaryRecord? =
    _tasks.value.firstOrNull { it.taskId == taskId }

  fun resultText(taskId: String): String? = _results.value[taskId]

  fun workspaceInfo(): A2aWorkspaceInfoRecord? = _workspaceInfo.value

  fun activeApprovalDetail(): A2aApprovalDetailRecord? = _activeApprovalDetail.value

  fun activeQuestionDetail(): A2aQuestionDetailRecord? = _activeQuestionDetail.value

  /** Accepted only while the task is WAITING_ANSWER with a matching pendingQuestion id; otherwise cleared. */
  fun putActiveQuestionDetail(detail: A2aQuestionDetailRecord?) {
    val currentTask = detail?.let { task(it.taskId) }
    _activeQuestionDetail.value =
      if (detail != null && currentTask != null && isQuestionValidForTask(detail, currentTask)) detail else null
  }

  fun putWorkspaceInfo(info: A2aWorkspaceInfoRecord?) {
    _workspaceInfo.value = info
  }

  fun putActiveApprovalDetail(detail: A2aApprovalDetailRecord?) {
    if (detail == null) {
      _activeApprovalDetail.value = null
      return
    }
    val currentTask = task(detail.taskId)
    _activeApprovalDetail.value =
      if (currentTask != null && isApprovalValidForTask(detail, currentTask)) detail else null
  }

  fun mergeTask(task: A2aTaskSummaryRecord) {
    val byId = LinkedHashMap<String, A2aTaskSummaryRecord>(_tasks.value.size + 1)
    for (existing in _tasks.value) {
      byId[existing.taskId] = existing
    }
    byId[task.taskId] = task
    applyNormalized(byId.values)
  }

  fun mergeTaskList(tasks: List<A2aTaskSummaryRecord>) {
    val byId = LinkedHashMap<String, A2aTaskSummaryRecord>(tasks.size)
    for (task in tasks) {
      byId[task.taskId] = task
    }
    applyNormalized(byId.values)
  }

  fun putResult(taskId: String, resultText: String?) {
    if (taskId.isBlank()) return
    val next = LinkedHashMap(_results.value)
    if (resultText == null) {
      next.remove(taskId)
    } else {
      next[taskId] = resultText
    }
    _results.value = next
  }

  fun putResult(result: A2aTaskResultOutput) {
    mergeTask(result.task)
    putResult(result.task.taskId, result.resultText)
  }

  fun hasActiveTasks(): Boolean = _tasks.value.any { task ->
    task.state.isActive || task.proposalState.isInFlight
  }

  fun clear() {
    _tasks.value = emptyList()
    _results.value = emptyMap()
    _workspaceInfo.value = null
    _activeApprovalDetail.value = null
    _activeQuestionDetail.value = null
  }

  private fun applyNormalized(items: Collection<A2aTaskSummaryRecord>) {
    val sortedCapped = items
      .sortedWith(NEWEST_FIRST)
      .take(maxTasks)
    _tasks.value = sortedCapped

    if (_results.value.isNotEmpty()) {
      val retainedIds = sortedCapped.mapTo(HashSet(sortedCapped.size)) { it.taskId }
      if (_results.value.keys.any { it !in retainedIds }) {
        val pruned = LinkedHashMap<String, String>(_results.value.size)
        for ((id, text) in _results.value) {
          if (id in retainedIds) pruned[id] = text
        }
        _results.value = pruned
      }
    }

    val active = _activeApprovalDetail.value
    if (active != null) {
      val matchingTask = sortedCapped.firstOrNull { it.taskId == active.taskId }
      if (matchingTask == null || !isApprovalValidForTask(active, matchingTask)) {
        _activeApprovalDetail.value = null
      }
    }

    val question = _activeQuestionDetail.value
    if (question != null) {
      val matchingTask = sortedCapped.firstOrNull { it.taskId == question.taskId }
      if (matchingTask == null || !isQuestionValidForTask(question, matchingTask)) {
        _activeQuestionDetail.value = null
      }
    }
  }

  private fun isQuestionValidForTask(
    detail: A2aQuestionDetailRecord,
    task: A2aTaskSummaryRecord,
  ): Boolean =
    task.taskId == detail.taskId &&
      task.state == A2aTaskState.WAITING_ANSWER &&
      task.pendingQuestion?.questionId == detail.questionId

  private fun isApprovalValidForTask(
    detail: A2aApprovalDetailRecord,
    task: A2aTaskSummaryRecord,
  ): Boolean =
    task.taskId == detail.taskId &&
      task.state == A2aTaskState.WAITING_APPROVAL &&
      task.pendingApproval?.approvalId == detail.approvalId

  private companion object {
    val NEWEST_FIRST = compareByDescending<A2aTaskSummaryRecord> { it.createdAtMs }
      .thenBy { it.taskId }
  }
}
