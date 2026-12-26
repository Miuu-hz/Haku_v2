package com.bbpillow.haku.platform.network

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.logFailure
import com.bbpillow.haku.network.external.ExternalAccess
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.network.external.PcConnectConfig
import com.bbpillow.haku.network.external.PcLinkCrypto
import com.bbpillow.haku.network.external.PcLinkRecord
import com.bbpillow.haku.network.external.PcLinkSlot
import com.bbpillow.haku.network.external.hex32AsUuid
import com.bbpillow.haku.platform.notify.ExternalConsentNotifier
import com.bbpillow.haku.safeIo
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import com.bbpillow.haku.surface.settings.PendingPairingUi
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PcConnectServerState(
  val enabled: Boolean = false,
  val status: PcLinkConnStatus = PcLinkConnStatus.OFF,
  val pairedDesktopName: String? = null,
  val pendingPairing: PendingPairingUi? = null,
  val pairingInProgress: Boolean = false,
  val error: String? = null,
)

internal sealed interface LinkReadResult {
  data class Ok(val link: PcLinkRecord?) : LinkReadResult
  data object Failed : LinkReadResult
}

/**
 * Serializes PC Connect lifecycle transitions using [transitionMutex] and generation checks
 * ([transitionGen]) so interleaved start/stop/unpair/autoConnect/confirmPairing calls cannot
 * revive a stopped or unpaired link. Pure-JVM testable without Android framework stubs.
 */
internal class PcConnectTransitionCoordinator(
  private val transitionMutex: Mutex = Mutex(),
  private val transitionGen: AtomicLong = AtomicLong(0L),
  private val readLink: suspend () -> LinkReadResult,
  private val getEnabledPref: () -> Boolean,
  private val setEnabledPref: (Boolean) -> Unit,
  private val getAcceptingCalls: () -> Boolean,
  private val setAcceptingCalls: (Boolean) -> Unit,
  private val isServiceRunning: () -> Boolean,
  private val isNetworkReady: () -> Boolean,
  private val ensureRecords: suspend (nowMs: Long) -> Unit,
  private val saveAndEnsurePairing: suspend (record: PcLinkRecord, nowMs: Long) -> Boolean,
  private val deletePairingAndRevoke: suspend () -> Unit,
  private val clearGrantsAndContinuations: suspend () -> Unit,
  private val cancelPendingOnStop: () -> Unit = {},
  private val removeAllPrefs: () -> Unit = {},
  private val startService: (silent: Boolean, gen: Long) -> Unit,
  private val stopService: (gen: Long) -> Unit,
  private val notifyExternalDataChanged: () -> Unit = {},
  private val updateState: ((PcConnectServerState) -> PcConnectServerState) -> Unit,
  private val nowMs: () -> Long = System::currentTimeMillis,
  private val notPairedError: String = PcConnectController.NOT_PAIRED_ERROR,
  /** AI-chat slot only: pairs by itself when the switch is turned on without a pairing. Null = needs a manual pairing. */
  private val enroll: (suspend () -> PcLinkRecord)? = null,
  private val enrollError: (Exception) -> String = { PcConnectController.ENROLL_FAILED_ERROR },
  /** Tells the server to forget an enrollment that was dropped before it was saved. */
  private val abandonEnrolled: suspend (PcLinkRecord) -> Unit = {},
) {
  /** Generation that is enrolling now, or [PcConnectController.NOT_ENROLLING]. A stopped enrollment must not clear the mark of a newer one. */
  private val enrollingGen = AtomicLong(PcConnectController.NOT_ENROLLING)

  fun currentGen(): Long = transitionGen.get()

  fun bumpGen(): Long = transitionGen.incrementAndGet()

  fun shouldServiceRun(gen: Long): Boolean =
    getAcceptingCalls() && getEnabledPref() && (gen < 0L || transitionGen.get() == gen)

  suspend fun autoConnectIfEnabled() {
    if (!getEnabledPref() || isServiceRunning()) return
    val gen = transitionGen.get()
    transitionMutex.withLock {
      if (transitionGen.get() != gen || !getEnabledPref() || isServiceRunning()) return@withLock
      val read = readLink()
      if (transitionGen.get() != gen || !getEnabledPref() || isServiceRunning()) return@withLock
      when (read) {
        is LinkReadResult.Failed -> {
          setAcceptingCalls(false)
          updateState { it.copy(status = PcLinkConnStatus.OFF, error = PcConnectController.READ_FAILED_ERROR) }
        }
        is LinkReadResult.Ok -> {
          val link = read.link
          if (link == null) {
            setEnabledPref(false)
            setAcceptingCalls(false)
            updateState {
              it.copy(
                enabled = false,
                status = PcLinkConnStatus.OFF,
                pairedDesktopName = null,
              )
            }
          } else {
            updateState {
              it.copy(
                enabled = true,
                pairedDesktopName = link.desktopName,
                error = null,
              )
            }
            ensureRecords(nowMs())
            if (transitionGen.get() != gen || !getEnabledPref() || isServiceRunning()) return@withLock
            setAcceptingCalls(true)
            startService(true, gen)
          }
        }
      }
    }
  }

  suspend fun refreshState() {
    if (enrollingGen.get() != PcConnectController.NOT_ENROLLING) return
    val gen = transitionGen.get()
    transitionMutex.withLock {
      if (transitionGen.get() != gen) return@withLock
      val read = readLink()
      if (transitionGen.get() != gen) return@withLock
      when (read) {
        is LinkReadResult.Failed -> {
          setAcceptingCalls(false)
          updateState { it.copy(status = PcLinkConnStatus.OFF, error = PcConnectController.READ_FAILED_ERROR) }
        }
        is LinkReadResult.Ok -> {
          val link = read.link
          if (link == null) {
            if (getEnabledPref()) setEnabledPref(false)
            setAcceptingCalls(false)
            updateState {
              it.copy(
                enabled = false,
                status = PcLinkConnStatus.OFF,
                pairedDesktopName = null,
              )
            }
          } else {
            val enabled = getEnabledPref()
            updateState {
              it.copy(
                enabled = enabled,
                pairedDesktopName = link.desktopName,
              )
            }
          }
        }
      }
    }
  }

  suspend fun start(gen: Long = bumpGen()) {
    var needEnroll = false
    transitionMutex.withLock {
      if (transitionGen.get() != gen) return@withLock
      val read = readLink()
      if (transitionGen.get() != gen) return@withLock
      when (read) {
        is LinkReadResult.Failed -> {
          setAcceptingCalls(false)
          updateState { it.copy(status = PcLinkConnStatus.OFF, error = PcConnectController.READ_FAILED_ERROR) }
        }
        is LinkReadResult.Ok -> {
          val link = read.link
          if (link == null && enroll != null) {
            enrollingGen.set(gen)
            needEnroll = true
            updateState {
              it.copy(enabled = true, status = PcLinkConnStatus.CONNECTING, pairingInProgress = true, error = null)
            }
          } else if (link == null) {
            setEnabledPref(false)
            setAcceptingCalls(false)
            updateState {
              it.copy(
                enabled = false,
                status = PcLinkConnStatus.OFF,
                pairedDesktopName = null,
                error = notPairedError,
              )
            }
          } else {
            ensureRecords(nowMs())
            if (transitionGen.get() != gen) return@withLock
            setEnabledPref(true)
            setAcceptingCalls(true)
            updateState {
              it.copy(
                enabled = true,
                status = if (isNetworkReady()) PcLinkConnStatus.CONNECTING else PcLinkConnStatus.WAITING_NETWORK,
                pairedDesktopName = link.desktopName,
                error = null,
              )
            }
            startService(false, gen)
          }
        }
      }
    }
    if (needEnroll) enrollAndActivate(gen)
  }

  /** Enrolls outside the mutex (a slow network must not block stop/unpair); a stale [gen] drops the result. */
  private suspend fun enrollAndActivate(gen: Long) {
    try {
      val record = enroll!!.invoke()
      if (!activateConfirmedPairing(gen, record)) {
        if (transitionGen.get() == gen) updateState { it.copy(enabled = false, status = PcLinkConnStatus.OFF) }
        // stopped meanwhile: do not leave a paired phone on the server that nobody uses
        val kept = readLink()
        if (kept is LinkReadResult.Ok && kept.link?.mailbox != record.mailbox) abandonEnrolled(record)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (transitionGen.get() == gen) {
        updateState {
          it.copy(enabled = false, status = PcLinkConnStatus.OFF, pairingInProgress = false, error = enrollError(e))
        }
      }
    } finally {
      enrollingGen.compareAndSet(gen, PcConnectController.NOT_ENROLLING)
    }
  }

  fun beginStop(stopServiceNow: Boolean = true): Long {
    val gen = transitionGen.incrementAndGet()
    cancelPendingOnStop()
    setEnabledPref(false)
    setAcceptingCalls(false)
    if (stopServiceNow) stopService(gen)
    updateState {
      it.copy(
        enabled = false,
        status = PcLinkConnStatus.OFF,
        pendingPairing = null,
        pairingInProgress = false,
        error = null,
      )
    }
    return gen
  }

  suspend fun finishStop(@Suppress("UNUSED_PARAMETER") gen: Long) {
    transitionMutex.withLock {
      clearGrantsAndContinuations()
    }
    notifyExternalDataChanged()
  }

  fun beginUnpair(): Long {
    val gen = transitionGen.incrementAndGet()
    setEnabledPref(false)
    setAcceptingCalls(false)
    stopService(gen)
    updateState {
      it.copy(
        enabled = false,
        status = PcLinkConnStatus.OFF,
        pairedDesktopName = null,
        pendingPairing = null,
        pairingInProgress = false,
        error = null,
      )
    }
    return gen
  }

  suspend fun finishUnpair(
    gen: Long,
    afterDbCleanup: suspend (oldLink: PcLinkRecord?) -> Unit = {},
  ) {
    var didDelete = false
    var oldLink: PcLinkRecord? = null
    transitionMutex.withLock {
      clearGrantsAndContinuations()
      if (transitionGen.get() == gen) {
        oldLink = (readLink() as? LinkReadResult.Ok)?.link
        deletePairingAndRevoke()
        didDelete = true
      }
    }
    notifyExternalDataChanged()
    if (didDelete) {
      afterDbCleanup(oldLink)
    }
  }

  suspend fun forgetAll(afterDbCleanup: suspend (oldLink: PcLinkRecord?) -> Unit = {}) {
    val gen = beginUnpair()
    removeAllPrefs()
    finishUnpair(gen, afterDbCleanup = afterDbCleanup)
  }

  suspend fun activateConfirmedPairing(gen: Long, record: PcLinkRecord): Boolean {
    return transitionMutex.withLock {
      if (transitionGen.get() != gen) {
        updateState { it.copy(pairingInProgress = false, pendingPairing = null) }
        return@withLock false
      }
      clearGrantsAndContinuations()
      if (transitionGen.get() != gen) {
        updateState { it.copy(pairingInProgress = false, pendingPairing = null) }
        return@withLock false
      }
      val saved = saveAndEnsurePairing(record, nowMs())
      if (!saved) {
        if (transitionGen.get() == gen) {
          updateState {
            it.copy(
              pairingInProgress = false,
              pendingPairing = null,
              error = "บันทึกการจับคู่ไม่สำเร็จ กรุณาลองใหม่",
            )
          }
        } else {
          updateState { it.copy(pairingInProgress = false, pendingPairing = null) }
        }
        return@withLock false
      }
      if (transitionGen.get() != gen) {
        updateState { it.copy(pairingInProgress = false, pendingPairing = null) }
        return@withLock false
      }
      val nextGen = transitionGen.incrementAndGet()
      setEnabledPref(true)
      setAcceptingCalls(true)
      updateState {
        it.copy(
          enabled = true,
          status = if (isNetworkReady()) PcLinkConnStatus.CONNECTING else PcLinkConnStatus.WAITING_NETWORK,
          pairedDesktopName = record.desktopName,
          pendingPairing = null,
          pairingInProgress = false,
          error = null,
        )
      }
      startService(false, nextGen)
      true
    }
  }
}

/**
 * Coordinates Phone Link v1 pairing, persistent enable flag, and [PcConnectService] lifecycle.
 */
class PcConnectController(private val app: Application, val slot: PcLinkSlot = PcLinkSlot.DESKTOP) {
  private val graph: AppGraph get() = (app as HakuApplication).graph
  private val prefsName = prefsNameFor(slot)
  private val prefs by lazy { app.getSharedPreferences(prefsName, Context.MODE_PRIVATE) }
  private val linkClient = PcLinkClient(relayBaseUrl = slot.baseUrl, log = { msg -> Log.i(TAG, msg) })

  private val _state = MutableStateFlow(
    PcConnectServerState(
      enabled = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false),
    ),
  )
  val state: StateFlow<PcConnectServerState> = _state.asStateFlow()

  /** False from the moment stop() or unpair() is called, so a tool call already in flight cannot read memory. */
  @Volatile var acceptingCalls = false
    private set

  @Volatile private var serviceRunning = false
  @Volatile private var activePendingPairing: PendingPairing? = null
  private val activeLinkClient = AtomicReference<PcLinkClient?>(null)
  private val unpairedListeners = CopyOnWriteArrayList<() -> Unit>()

  private val transitionMutex = Mutex()
  private val transitionGen = AtomicLong(0L)
  private val pairingOpSeq = AtomicLong(0L)

  private val coordinator = PcConnectTransitionCoordinator(
    transitionMutex = transitionMutex,
    transitionGen = transitionGen,
    readLink = ::readPcLink,
    getEnabledPref = { prefs.getBoolean(KEY_ENABLED, false) },
    setEnabledPref = { enabled -> prefs.edit().putBoolean(KEY_ENABLED, enabled).apply() },
    getAcceptingCalls = { acceptingCalls },
    setAcceptingCalls = { accepting -> acceptingCalls = accepting },
    isServiceRunning = { serviceRunning },
    isNetworkReady = { hasValidatedInternet() },
    ensureRecords = { now -> graph.safeIo { ensureExternalRecords(externalMemory, now, slot) } },
    saveAndEnsurePairing = { record, now ->
      try {
        graph.io {
          // a fresh pairing is a new trust decision: clients revoked by an earlier unpair may connect again
          if (slot.cloud) externalMemory.deleteRevokedConnections(PcLinkSlot.AI_CHAT_CLIENT_PREFIX)
          externalMemory.putPcLink(record, slot)
          ensureExternalRecords(externalMemory, now, slot)
          true
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        logFailure(TAG, "save pairing failed", e)
        false
      }
    },
    deletePairingAndRevoke = {
      graph.safeIo {
        externalMemory.deletePcLink(slot)
        externalGateway.revokeSlot(slot)
      }
    },
    clearGrantsAndContinuations = { clearSlotGrants() },
    cancelPendingOnStop = ::cancelPendingPairingOnStop,
    removeAllPrefs = {
      prefs.edit().remove(KEY_ENABLED).apply()
      // one Haku ID per phone, kept in the desktop prefs file; "forget everything" (desktop slot) replaces it
      if (!slot.cloud) prefs.edit().remove(KEY_PHONE_ID).apply()
    },
    startService = { silent, gen -> startServiceSafely(PcConnectService.startIntent(app, gen, slot), silent = silent) },
    stopService = ::stopServiceUnconditionally,
    notifyExternalDataChanged = { graph.externalDataVersion.update { it + 1 } },
    updateState = { transform -> _state.update(transform) },
    notPairedError = if (slot.cloud) NOT_PAIRED_ERROR_AI_CHAT else NOT_PAIRED_ERROR,
    // AI chats pair by themselves: a generic label, never the device model
    enroll = if (slot.cloud) {
      { withContext(Dispatchers.IO) { linkClient.enroll(getOrCreatePhoneId(), AI_CHAT_PHONE_LABEL) } }
    } else {
      null
    },
    enrollError = ::mapEnrollError,
    abandonEnrolled = { withContext(Dispatchers.IO) { linkClient.notifyUnpaired(it) } },
  )

  /** The three AI-chat ops and the "เพิ่มแชท AI" sheet state. Only meaningful on the AI-chat slot. */
  internal val setup = AiChatSetup(
    send = ::sendSetupRpc,
    pending = PendingRevokes(
      load = { prefs.getStringSet(KEY_PENDING_REVOKES, null)?.toSet().orEmpty() },
      save = { ids -> prefs.edit().putStringSet(KEY_PENDING_REVOKES, ids).apply() },
    ),
    onError = { logFailure(TAG, "ai chat setup failed", it) },
  )

  fun autoConnectIfEnabled() {
    if (!prefs.getBoolean(KEY_ENABLED, false) || serviceRunning) return
    graph.scope.launch {
      coordinator.autoConnectIfEnabled()
    }
  }

  suspend fun refreshState() {
    coordinator.refreshState()
  }

  fun start() {
    if (slot.cloud && _state.value.pairingInProgress) return // already enrolling
    val gen = coordinator.bumpGen()
    graph.scope.launch {
      coordinator.start(gen)
    }
  }

  /**
   * Owner Decision (2): Switch OFF keeps pairing (`ext_pc_link` and `ext_connections.revoked = 0`)
   * while immediately revoking grants, pending consent requests, and paged read continuations.
   */
  fun stop() {
    val gen = coordinator.beginStop(stopServiceNow = true)
    graph.scope.launch {
      coordinator.finishStop(gen)
    }
  }

  internal fun stopFromService() {
    val gen = coordinator.beginStop(stopServiceNow = false)
    graph.scope.launch {
      coordinator.finishStop(gen)
    }
  }

  fun unpair(notifyDesktop: Boolean = true) {
    val stalePending = activePendingPairing
    activePendingPairing = null
    pairingOpSeq.incrementAndGet()
    setup.close()
    val gen = coordinator.beginUnpair()
    notifyUnpairedListeners()
    graph.scope.launch {
      coordinator.finishUnpair(
        gen = gen,
        afterDbCleanup = { oldLink ->
          if (notifyDesktop && oldLink != null) {
            tellUnpaired(oldLink, gen)
          }
          if (stalePending != null) {
            try {
              withContext(Dispatchers.IO) { linkClient.cancelPairing(stalePending) }
            } finally {
              stalePending.secrets.rootKey.fill(0)
              stalePending.secrets.authKey.fill(0)
            }
          }
        },
      )
    }
  }

  suspend fun forgetAll() {
    val stalePending = activePendingPairing
    activePendingPairing = null
    stalePending?.secrets?.rootKey?.fill(0)
    stalePending?.secrets?.authKey?.fill(0)
    pairingOpSeq.incrementAndGet()
    setup.close()
    coordinator.forgetAll { oldLink ->
      if (oldLink != null) {
        // not awaited: deleting on the phone never waits for the network
        val gen = coordinator.currentGen()
        graph.scope.launch { tellUnpaired(oldLink, gen) }
      }
      if (stalePending != null) {
        graph.scope.launch(Dispatchers.IO) { linkClient.cancelPairing(stalePending) }
      }
    }
    notifyUnpairedListeners()
  }

  /** The AI-chat link keeps nothing on a PC, so only the desktop slot tells the user when this fails. */
  private suspend fun tellUnpaired(link: PcLinkRecord, gen: Long) {
    val told = withContext(Dispatchers.IO) { linkClient.notifyUnpaired(link) }
    if (!told && !slot.cloud && coordinator.currentGen() == gen) setError(UNPAIR_NOT_TOLD)
  }

  fun addOnUnpairedListener(listener: () -> Unit) {
    unpairedListeners.add(listener)
  }

  suspend fun sendTaskRpc(payloadUtf8: ByteArray): PcLinkTaskRpcResult {
    val client = activeLinkClient.get()
    // A2A task RPC is Haku Desktop only; the cloud AI-chat link never carries it.
    if (slot.cloud || !serviceRunning || !acceptingCalls || client == null || !client.running) {
      return PcLinkTaskRpcResult.NotConnected
    }
    return withContext(Dispatchers.IO) {
      client.sendTaskRpc(payloadUtf8)
    }
  }

  /** The AI-chat ops (code, list, revoke) go over the same encrypted channel; A2A stays refused by [sendTaskRpc]. */
  private suspend fun sendSetupRpc(payloadUtf8: ByteArray): PcLinkTaskRpcResult {
    val client = activeLinkClient.get()
    if (!slot.cloud || !serviceRunning || !acceptingCalls || client == null || !client.running) {
      return PcLinkTaskRpcResult.NotConnected
    }
    return withContext(Dispatchers.IO) { client.sendTaskRpc(payloadUtf8) }
  }

  private fun cancelPendingPairingOnStop() {
    pairingOpSeq.incrementAndGet()
    setup.close()
    val stale = activePendingPairing
    activePendingPairing = null
    if (stale != null) {
      graph.scope.launch(Dispatchers.IO) {
        try {
          linkClient.cancelPairing(stale)
        } finally {
          stale.secrets.rootKey.fill(0)
          stale.secrets.authKey.fill(0)
        }
      }
    }
  }

  fun startPairing(pairingCode: String) {
    if (_state.value.pairingInProgress) return
    val gen = coordinator.currentGen()
    val opId = pairingOpSeq.incrementAndGet()
    val previousPending = activePendingPairing
    activePendingPairing = null
    _state.update { it.copy(pairingInProgress = true, error = null) }
    graph.scope.launch {
      try {
        if (previousPending != null) {
          try {
            withContext(Dispatchers.IO) { linkClient.cancelPairing(previousPending) }
          } finally {
            previousPending.secrets.rootKey.fill(0)
            previousPending.secrets.authKey.fill(0)
          }
        }
        val pending = withContext(Dispatchers.IO) {
          linkClient.startPairing(
            pairingCode = pairingCode,
            phoneId = getOrCreatePhoneId(),
            phoneLabel = phoneLabel(),
          )
        }
        if (coordinator.currentGen() != gen || pairingOpSeq.get() != opId) {
          try {
            withContext(Dispatchers.IO) { linkClient.cancelPairing(pending) }
          } finally {
            pending.secrets.rootKey.fill(0)
            pending.secrets.authKey.fill(0)
          }
          if (pairingOpSeq.get() == opId) {
            _state.update { it.copy(pairingInProgress = false, pendingPairing = null) }
          }
          return@launch
        }
        activePendingPairing = pending
        _state.update {
          it.copy(
            pairingInProgress = false,
            pendingPairing = PendingPairingUi(
              desktopName = pending.desktopName,
              sas6 = pending.sas6,
            ),
            error = null,
          )
        }
        expirePendingPairing(pending)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "startPairing failed: ${e::class.simpleName}")
        if (coordinator.currentGen() == gen && pairingOpSeq.get() == opId) {
          _state.update {
            it.copy(
              pairingInProgress = false,
              pendingPairing = null,
              error = mapPairingError(e),
            )
          }
        } else if (pairingOpSeq.get() == opId) {
          _state.update { it.copy(pairingInProgress = false, pendingPairing = null) }
        }
      } finally {
        if (pairingOpSeq.get() == opId) {
          _state.update { it.copy(pairingInProgress = false) }
        }
      }
    }
  }

  /**
   * Takes the 6 digits off the screen once the other side has closed its pairing window, so it does not look stuck.
   * ponytail: counted from here, as the relay does not send its expiry; confirming in the gap gets the "expired" error.
   */
  private fun expirePendingPairing(pending: PendingPairing) {
    graph.scope.launch {
      delay(PAIRING_WINDOW_MS)
      if (activePendingPairing !== pending) return@launch
      cancelPairing()
      _state.update { it.copy(error = mapPairingError(PcLinkApiException(410, "pairing_expired", "pairing window closed"))) }
    }
  }

  fun confirmPairing() {
    if (_state.value.pairingInProgress) return
    val pending = activePendingPairing ?: return
    activePendingPairing = null
    val gen = coordinator.currentGen()
    val opId = pairingOpSeq.incrementAndGet()
    _state.update { it.copy(pairingInProgress = true, error = null) }
    graph.scope.launch {
      try {
        val record = withContext(Dispatchers.IO) { linkClient.confirmPairing(pending) }
        if (coordinator.currentGen() != gen || pairingOpSeq.get() != opId) {
          if (pairingOpSeq.get() == opId) {
            _state.update { it.copy(pairingInProgress = false, pendingPairing = null) }
          }
          return@launch
        }
        coordinator.activateConfirmedPairing(gen, record)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "confirmPairing failed: ${e::class.simpleName}")
        if (coordinator.currentGen() == gen && pairingOpSeq.get() == opId) {
          _state.update {
            it.copy(
              pairingInProgress = false,
              pendingPairing = null,
              error = mapPairingError(e),
            )
          }
        } else if (pairingOpSeq.get() == opId) {
          _state.update { it.copy(pairingInProgress = false, pendingPairing = null) }
        }
      } finally {
        pending.secrets.rootKey.fill(0)
        pending.secrets.authKey.fill(0)
        if (pairingOpSeq.get() == opId) {
          _state.update { it.copy(pairingInProgress = false) }
        }
      }
    }
  }

  fun cancelPairing() {
    pairingOpSeq.incrementAndGet()
    val pending = activePendingPairing
    activePendingPairing = null
    _state.update {
      it.copy(
        pendingPairing = null,
        pairingInProgress = false,
        error = null,
      )
    }
    if (pending != null) {
      graph.scope.launch(Dispatchers.IO) {
        try {
          linkClient.cancelPairing(pending)
        } finally {
          pending.secrets.rootKey.fill(0)
          pending.secrets.authKey.fill(0)
        }
      }
    }
  }

  internal fun shouldServiceRun(gen: Long): Boolean = coordinator.shouldServiceRun(gen)

  internal fun setServiceRunning(running: Boolean) {
    serviceRunning = running
  }

  internal fun attachLinkClient(client: PcLinkClient) {
    activeLinkClient.set(client)
  }

  internal fun detachLinkClient(client: PcLinkClient) {
    activeLinkClient.compareAndSet(client, null)
  }

  internal fun hasActiveSession(): Boolean =
    serviceRunning && acceptingCalls && activeLinkClient.get()?.hasActiveSession == true

  private fun notifyUnpairedListeners() {
    for (listener in unpairedListeners) {
      runCatching { listener() }
    }
  }

  internal fun onLinkStatusChanged(status: PcLinkConnStatus) {
    val isEnabled = prefs.getBoolean(KEY_ENABLED, false)
    if (!isEnabled && status != PcLinkConnStatus.OFF) return
    _state.update { it.copy(status = status, enabled = isEnabled) }
    // a revoke that could not reach the server goes out as soon as the link is up
    if (slot.cloud && status == PcLinkConnStatus.CONNECTED && setup.pendingIds().isNotEmpty()) {
      graph.scope.launch { setup.flushPending() }
    }
  }

  internal fun setError(message: String?) {
    _state.update { it.copy(error = message) }
  }

  /** True when the active network (Wi-Fi, 4G, 5G, ...) has internet that the OS has validated. */
  internal fun hasValidatedInternet(): Boolean {
    val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
  }

  private suspend fun readPcLink(): LinkReadResult = try {
    LinkReadResult.Ok(graph.io { externalMemory.pcLink(slot) })
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    logFailure(TAG, "pcLink read failed", e)
    LinkReadResult.Failed
  }

  private fun stopServiceUnconditionally(gen: Long) {
    val sent = runCatching { app.startService(PcConnectService.stopIntent(app, gen, slot)) }.isSuccess
    if (!sent) runCatching { app.stopService(Intent(app, PcConnectService.serviceClass(slot))) }
  }

  private val idPrefs by lazy { app.getSharedPreferences(phoneIdPrefsName(), Context.MODE_PRIVATE) }

  /** The one random phone id, shared by both links. It lives in the desktop prefs file so existing pairings keep working. */
  private fun getOrCreatePhoneId(): String {
    val existing = idPrefs.getString(KEY_PHONE_ID, null)
    if (existing != null && HEX32_REGEX.matches(existing)) return existing
    val created = PcLinkCrypto.randomHex(16)
    idPrefs.edit().putString(KEY_PHONE_ID, created).apply()
    return created
  }

  /** "Haku ID ของเครื่องนี้": the phone id written as a UUID. Not a secret, but never logged. */
  fun hakuId(): String = hex32AsUuid(getOrCreatePhoneId()).orEmpty()

  /** Clears grants, pending requests and paged reads of every connection of this slot, and its pending notifications. */
  private suspend fun clearSlotGrants() {
    val pendingIds = if (slot.cloud) {
      graph.safeIo { externalMemory.consentRequests().filter { PcLinkSlot.byConnectionId(it.connectionId) == slot }.map { it.id } }.orEmpty()
    } else {
      emptyList()
    }
    graph.safeIo { externalGateway.clearSlotGrants(slot) }
    pendingIds.forEach { ExternalConsentNotifier.cancel(app, it) }
  }

  /** Revokes one AI chat client. It stays revoked for its uuid; its grants and pending requests go away. */
  suspend fun revokeClient(connectionId: String, label: String? = null) {
    if (!slot.cloud || !connectionId.startsWith(PcLinkSlot.AI_CHAT_CLIENT_PREFIX)) return
    val pendingIds = graph.safeIo { externalMemory.consentRequests().filter { it.connectionId == connectionId }.map { it.id } }.orEmpty()
    graph.safeIo {
      // a chat the server lists but that never asked has no local row yet: make one, already revoked
      if (externalMemory.connection(connectionId) == null) {
        externalMemory.putConnection(
          ExternalConnectionRecord(connectionId, label ?: slot.connectionLabel, setOf(PcConnectConfig.PROJECT_ID), System.currentTimeMillis(), revoked = true),
        )
      }
      externalMemory.revokeConnection(connectionId)
      externalGateway.clearContinuations(connectionId)
    }
    pendingIds.forEach { ExternalConsentNotifier.cancel(app, it) }
    graph.externalDataVersion.update { it + 1 }
    // local first (works offline), then the server; kept pending until the server has it
    setup.revoke(connectionId.removePrefix(PcLinkSlot.AI_CHAT_CLIENT_PREFIX))
  }

  private fun phoneLabel(): String =
    Build.MODEL?.trim()?.takeIf { it.isNotEmpty() }?.take(64) ?: "Android"

  private fun startServiceSafely(intent: Intent, silent: Boolean) {
    try {
      ContextCompat.startForegroundService(app, intent)
    } catch (_: SecurityException) {
      if (!silent) {
        _state.update { it.copy(status = PcLinkConnStatus.OFF, error = "ไม่สามารถเริ่มบริการเชื่อม${peerWord()}ได้") }
      }
    } catch (_: RuntimeException) {
      if (!silent) {
        _state.update {
          it.copy(
            status = PcLinkConnStatus.OFF,
            error = "ไม่สามารถเริ่มทำงานในพื้นหลังได้ กรุณาเปิดแอปแล้วลองอีกครั้ง",
          )
        }
      }
    }
  }

  private fun mapEnrollError(e: Exception): String = when {
    e is PcLinkApiException && e.httpStatus == 429 -> "ลองบ่อยเกินไป กรุณารอสักครู่แล้วลองใหม่"
    e is PcLinkApiException && e.httpStatus == 503 -> "เซิร์ฟเวอร์ Haku MCP เต็มชั่วคราว กรุณาลองใหม่ภายหลัง"
    e is IOException -> "เชื่อมต่อเซิร์ฟเวอร์ Haku MCP ไม่ได้ กรุณาตรวจสอบอินเทอร์เน็ตแล้วลองใหม่"
    else -> ENROLL_FAILED_ERROR
  }

  private fun peerWord() = if (slot.cloud) "แชท AI" else "คอม"

  private fun mapPairingError(e: Exception): String {
    val cloud = slot.cloud
    return when (e) {
      is PcLinkApiException -> when {
        e.httpStatus == 404 && e.code == "invalid_code" ->
          if (cloud) "ไม่พบรหัสจับคู่หรือรหัสหมดอายุแล้ว กรุณาขอรหัสจับคู่ใหม่จากเซิร์ฟเวอร์ Haku MCP" else "ไม่พบรหัสจับคู่หรือรหัสหมดอายุแล้ว กรุณากดเริ่มจับคู่ใหม่บนคอม"
        e.httpStatus == 429 -> "ลองบ่อยเกินไป กรุณารอสักครู่แล้วลองใหม่"
        e.httpStatus == 503 -> if (cloud) "เซิร์ฟเวอร์ Haku MCP ยังไม่พร้อมจับคู่ กรุณาลองใหม่" else "คอมพิวเตอร์ออฟไลน์อยู่ กรุณาเปิด Haku Desktop บนคอมแล้วลองใหม่"
        e.httpStatus == 504 -> if (cloud) "เซิร์ฟเวอร์ Haku MCP ไม่ตอบสนองทันเวลา กรุณาลองใหม่" else "คอมพิวเตอร์ไม่ตอบสนองทันเวลา กรุณาลองใหม่"
        e.code == "pairing_busy" || e.httpStatus == 409 ->
          if (cloud) "เซิร์ฟเวอร์ Haku MCP กำลังจับคู่กับเครื่องอื่นอยู่ กรุณาลองใหม่" else "คอมพิวเตอร์กำลังจับคู่กับเครื่องอื่นอยู่ กรุณาลองใหม่"
        e.code == "pairing_locked" || e.httpStatus == 403 ->
          if (cloud) "ลองผิดเกินกำหนด กรุณาขอรหัสจับคู่ใหม่จากเซิร์ฟเวอร์ Haku MCP" else "ลองผิดเกินกำหนด กรุณากดเริ่มจับคู่ใหม่บนคอมพิวเตอร์"
        e.httpStatus == 410 ->
          if (cloud) "หน้าต่างจับคู่หมดอายุแล้ว กรุณาขอรหัสจับคู่ใหม่จากเซิร์ฟเวอร์ Haku MCP" else "หน้าต่างจับคู่หมดอายุแล้ว กรุณากดเริ่มจับคู่ใหม่บนคอมพิวเตอร์"
        e.code == "commit_mismatch" -> "รหัสจับคู่ไม่ตรง กรุณาลองใหม่"
        else -> "จับคู่ไม่สำเร็จ (${e.httpStatus})"
      }
      is PcLinkException -> when (e.code) {
        "invalid_code" -> if (cloud) "กรุณาใส่รหัสจับคู่ 8 ตัวอักษรจากเซิร์ฟเวอร์ Haku MCP ให้ถูกต้อง" else "กรุณาใส่รหัสจับคู่ 8 ตัวอักษรจากหน้าจอคอมให้ถูกต้อง"
        "server_mac_mismatch", "invalid_pc_pub" ->
          if (cloud) "การยืนยันจากเซิร์ฟเวอร์ Haku MCP ไม่ถูกต้อง กรุณาลองใหม่" else "การยืนยันจากคอมไม่ถูกต้อง กรุณาลองใหม่"
        else -> "จับคู่ไม่สำเร็จ กรุณาลองใหม่"
      }
      is IOException -> "ไม่สามารถเชื่อมต่อ relay.phopy.net ได้ กรุณาตรวจสอบอินเทอร์เน็ต"
      is IllegalArgumentException -> "จับคู่ไม่สำเร็จ กรุณาลองใหม่"
      else -> "จับคู่ไม่สำเร็จ กรุณาลองใหม่"
    }
  }

  internal companion object {
    private const val TAG = "HakuPcConnect"
    internal const val NOT_ENROLLING = -1L
    private const val PREFS_NAME = "pc_connect"
    private const val AI_CHAT_PREFS_NAME = "pc_connect_ai_chat"

    /** The one Haku ID lives in the desktop prefs file for both slots, so an existing desktop pairing keeps its phone_id. */
    internal fun phoneIdPrefsName() = PREFS_NAME

    /** Desktop keeps its original prefs file so an update does not lose the enabled flag. */
    internal fun prefsNameFor(slot: PcLinkSlot) = if (slot.cloud) AI_CHAT_PREFS_NAME else PREFS_NAME
    private const val KEY_ENABLED = "enabled"
    private const val PAIRING_WINDOW_MS = 5 * 60_000L
    private const val KEY_PHONE_ID = "phone_id"
    internal const val NOT_PAIRED_ERROR = "กรุณาจับคู่กับคอมพิวเตอร์ก่อน"
    internal const val NOT_PAIRED_ERROR_AI_CHAT = "กรุณาจับคู่กับแชท AI ก่อน"
    internal const val ENROLL_FAILED_ERROR = "เปิดการเชื่อมแชท AI ไม่สำเร็จ กรุณาลองใหม่"
    private const val AI_CHAT_PHONE_LABEL = "Android"
    private const val KEY_PENDING_REVOKES = "pending_revokes"
    internal const val UNPAIR_NOT_TOLD =
      "เลิกจับคู่บนมือถือแล้ว แต่บอกคอมไม่ได้ เปิด Haku Desktop แล้วกดเลิกจับคู่ด้วย เพื่อลบเรื่องที่เก็บไว้บนคอม"
    internal const val READ_FAILED_ERROR = "อ่านข้อมูลการจับคู่ไม่สำเร็จ กรุณาลองใหม่"
    private val HEX32_REGEX = Regex("^[0-9a-f]{32}$")

    internal fun ensureExternalRecords(repo: ExternalMemoryRepository, nowMs: Long, slot: PcLinkSlot = PcLinkSlot.DESKTOP) {
      if (repo.project(PcConnectConfig.PROJECT_ID) == null) {
        repo.putProject(
          ExternalProjectRecord(
            id = PcConnectConfig.PROJECT_ID,
            name = PcConnectConfig.PROJECT_NAME,
            categories = setOf(ExternalProjectRecord.ALL_UNLOCKED),
            access = ExternalAccess.READ_PROPOSE,
            createdEpochMs = nowMs,
          ),
        )
      }
      val conn = repo.connection(slot.connectionId)
      if (conn == null || conn.revoked || PcConnectConfig.PROJECT_ID !in conn.projectIds) {
        repo.putConnection(
          ExternalConnectionRecord(
            id = slot.connectionId,
            label = slot.connectionLabel,
            projectIds = setOf(PcConnectConfig.PROJECT_ID),
            createdEpochMs = if (conn != null && !conn.revoked) conn.createdEpochMs else nowMs,
            revoked = false,
          ),
        )
      }
    }
  }
}
