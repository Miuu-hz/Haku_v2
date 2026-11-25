package com.bbpillow.haku.action

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * P4.1 single action gate. Every caller submits an [ActionRequestInput]; only this gate invokes [ActionHandler.run].
 *
 * [PermissionLevel.CONFIRM] and [PermissionLevel.BIOMETRIC] never run on [submit]—they wait as a [ActionStatus.PENDING]
 * proposal until the user triggers [confirm]. Every submit and status change is recorded through [onAudit] under [mutex].
 */
class DefaultActionGate(
  handlers: List<ActionHandler>,
  /** Each audit line; the app hands it to [AuditRepository.append] on the DB thread. */
  private val onAudit: (AuditRecord) -> Unit,
  private val clock: () -> Long,
  private val newId: () -> String,
  /** The emergency stop as it was kept, so it holds after the process dies; every change goes to [onStoppedChange]. */
  initiallyStopped: Boolean = false,
  private val onStoppedChange: (Boolean) -> Unit = {},
  /** True when the user allowed this CONFIRM request for good (a read-only tool): it runs at once, as NOTIFY. Never asked for BIOMETRIC. */
  private val isAutoAllowed: suspend (ActionRequestInput) -> Boolean = { false },
) : ActionGate {
  private val handlersByAction = handlers.associateBy { it.action }
  private val _proposals = MutableStateFlow<List<ActionProposalRecord>>(emptyList())
  override val proposals: StateFlow<List<ActionProposalRecord>> = _proposals.asStateFlow()

  private val _stopped = MutableStateFlow(initiallyStopped)
  val stopped: StateFlow<Boolean> = _stopped.asStateFlow()

  // ponytail: single gate mutex serializes state transitions, rate-limit history, and non-thread-safe audit writes.
  // Never held across handler.run(), so non-suspend dismiss/stopAll/resume can acquire it without suspension.
  private val mutex = Mutex()
  private val submitHistory = mutableMapOf<Pair<String, ActionOrigin>, MutableList<Long>>()

  override suspend fun submit(request: ActionRequestInput): ActionDecision {
    val autoProposal: ActionProposalRecord
    val handler: ActionHandler
    // read before the lock: it opens files, and dismiss/stopAll spin while the lock is held
    val autoAllowed = handlersByAction[request.action]?.level == PermissionLevel.CONFIRM && isAutoAllowed(request)
    mutex.withLock {
      val now = clock()
      val found = handlersByAction[request.action]
      if (found == null) {
        recordAudit(newId(), request, PermissionLevel.CONFIRM, ActionStatus.BLOCKED, now)
        return ActionDecision.Blocked(BlockReason.UNKNOWN_ACTION)
      }
      handler = found
      if (_stopped.value) {
        recordAudit(newId(), request, handler.level, ActionStatus.BLOCKED, now)
        return ActionDecision.Blocked(BlockReason.STOPPED)
      }
      // per origin: a flood of chat messages must not use up the user's own turns
      val history = submitHistory.getOrPut(request.action to request.origin) { mutableListOf() }
      history.removeAll { now - it >= RATE_LIMIT_WINDOW_MS }
      if (history.size >= MAX_SUBMITS_PER_WINDOW) {
        recordAudit(newId(), request, handler.level, ActionStatus.BLOCKED, now)
        return ActionDecision.Blocked(BlockReason.RATE_LIMITED)
      }
      history.add(now)

      val existing = _proposals.value.firstOrNull {
        it.status == ActionStatus.PENDING && it.request.dedupeKey == request.dedupeKey
      }
      if (existing != null) {
        recordAudit(existing.id, request, existing.level, ActionStatus.PENDING, now)
        return ActionDecision.AwaitingUser(existing)
      }

      val effectiveLevel = if (autoAllowed) PermissionLevel.NOTIFY else handler.level

      when (effectiveLevel) {
        PermissionLevel.CONFIRM, PermissionLevel.BIOMETRIC -> {
          val pending = ActionProposalRecord(
            id = newId(),
            request = request,
            level = effectiveLevel,
            status = ActionStatus.PENDING,
            createdUtcMs = now,
          )
          _proposals.update { it + pending }
          recordAudit(pending, now)
          return ActionDecision.AwaitingUser(pending)
        }
        PermissionLevel.AUTO, PermissionLevel.NOTIFY -> {
          autoProposal = ActionProposalRecord(
            id = newId(),
            request = request,
            level = effectiveLevel,
            status = ActionStatus.RUNNING,
            createdUtcMs = now,
          )
          if (autoAllowed) recordAudit(autoProposal, now) // data may leave the phone: logged before it does
        }
      }
    }

    val outcome = runOrClose(autoProposal, handler)
    return mutex.withLock {
      val finished = autoProposal.copy(status = statusFromResult(outcome), message = outcome.message)
      recordAudit(finished, clock())
      ActionDecision.Ran(finished)
    }
  }

  /** Runs [running]; when cancelled (chat left, stop tapped) closes it as FAILED, so the card can be retried and the audit has its last line. */
  private suspend fun runOrClose(running: ActionProposalRecord, handler: ActionHandler): ActionResultOutput =
    try {
      runHandler(handler, running.request.arguments)
    } catch (e: CancellationException) {
      withContext(NonCancellable) {
        mutex.withLock {
          val closed = running.copy(status = ActionStatus.FAILED, message = INTERRUPTED_MESSAGE)
          _proposals.update { list -> list.map { if (it.id == closed.id) closed else it } }
          recordAudit(closed, clock())
        }
      }
      throw e
    }

  override suspend fun confirm(proposalId: String, biometricPassed: Boolean): ActionProposalRecord? {
    val running: ActionProposalRecord
    val handler: ActionHandler
    mutex.withLock {
      val current = _proposals.value.firstOrNull { it.id == proposalId } ?: return null
      if (_stopped.value) return current
      if (current.status !in RUNNABLE_STATUSES) return current
      if (current.level == PermissionLevel.BIOMETRIC && !biometricPassed) return current
      handler = handlersByAction[current.request.action] ?: return current

      running = current.copy(status = ActionStatus.RUNNING, message = null)
      _proposals.update { list -> list.map { if (it.id == proposalId) running else it } }
      recordAudit(running, clock())
    }

    val outcome = runOrClose(running, handler)
    return mutex.withLock {
      val finished = running.copy(status = statusFromResult(outcome), message = outcome.message)
      _proposals.update { list -> list.map { if (it.id == proposalId) finished else it } }
      recordAudit(finished, clock())
      finished
    }
  }

  override fun dismiss(proposalId: String) = withSyncLock {
    val current = _proposals.value.firstOrNull { it.id == proposalId } ?: return@withSyncLock
    if (current.status == ActionStatus.DISMISSED) return@withSyncLock
    val dismissed = current.copy(status = ActionStatus.DISMISSED)
    _proposals.update { list -> list.map { if (it.id == proposalId) dismissed else it } }
    recordAudit(dismissed, clock())
  }

  override fun stopAll() = withSyncLock {
    _stopped.value = true
    onStoppedChange(true)
    val now = clock()
    val dismissed = mutableListOf<ActionProposalRecord>()
    _proposals.update { list ->
      list.map { p ->
        if (p.status == ActionStatus.PENDING) {
          p.copy(status = ActionStatus.DISMISSED).also { dismissed += it }
        } else {
          p
        }
      }
    }
    dismissed.forEach { recordAudit(it, now) }
  }

  override fun resume() = withSyncLock {
    _stopped.value = false
    onStoppedChange(false)
  }

  /** Forget everything: cards hold titles from the user's chats, and a forgotten one must not run any more. */
  fun clear() = withSyncLock {
    _proposals.value = emptyList()
    submitHistory.clear()
  }

  private suspend fun runHandler(handler: ActionHandler, arguments: Map<String, String>): ActionResultOutput =
    try {
      handler.run(arguments)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Throwable) {
      ActionResultOutput(ok = false, message = HANDLER_ERROR_MESSAGE)
    }

  private fun statusFromResult(result: ActionResultOutput): ActionStatus = when {
    result.needsPermission -> ActionStatus.NEEDS_PERMISSION
    result.ok -> ActionStatus.DONE
    else -> ActionStatus.FAILED
  }

  private fun recordAudit(proposal: ActionProposalRecord, atUtcMs: Long) {
    recordAudit(proposal.id, proposal.request, proposal.level, proposal.status, atUtcMs)
  }

  private fun recordAudit(
    proposalId: String,
    request: ActionRequestInput,
    level: PermissionLevel,
    status: ActionStatus,
    atUtcMs: Long,
  ) {
    onAudit(
      AuditRecord(
        proposalId = proposalId,
        action = request.action,
        origin = request.origin,
        level = level,
        status = status,
        title = request.title,
        atUtcMs = atUtcMs,
      ),
    )
  }

  private inline fun <T> withSyncLock(block: () -> T): T {
    while (!mutex.tryLock()) {
      // mutex is only held for in-memory updates + synchronous audit append, never across suspension points
    }
    return try {
      block()
    } finally {
      mutex.unlock()
    }
  }

  companion object {
    const val MAX_SUBMITS_PER_WINDOW = 5
    const val RATE_LIMIT_WINDOW_MS = 60_000L
    const val HANDLER_ERROR_MESSAGE = "ทำรายการไม่สำเร็จ"
    const val INTERRUPTED_MESSAGE = "ถูกหยุดกลางทาง อาจทำไปแล้วบางส่วน"
    private val RUNNABLE_STATUSES = setOf(ActionStatus.PENDING, ActionStatus.NEEDS_PERMISSION, ActionStatus.FAILED)
  }
}
