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
import com.bbpillow.haku.safeIo
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import com.bbpillow.haku.surface.settings.PendingPairingUi
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
) {
  val running: Boolean get() = enabled && status != PcLinkConnStatus.OFF
}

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
  private val setAcceptingCalls: (Boolean) -> Unit,
  private val isServiceRunning: () -> Boolean,
  private val isNetworkReady: () -> Boolean,
  private val ensureRecords: suspend (nowMs: Long) -> Unit,
  private val saveAndEnsurePairing: suspend (record: PcLinkRecord, nowMs: Long) -> Boolean,
  private val deletePairingAndRevoke: suspend () -> Unit,
  private val clearGrantsAndContinuations: suspend () -> Unit,
  private val startService: (silent: Boolean) -> Unit,
  private val stopService: () -> Unit,
  private val notifyExternalDataChanged: () -> Unit = {},
  private val updateState: ((PcConnectServerState) -> PcConnectServerState) -> Unit,
  private val nowMs: () -> Long = System::currentTimeMillis,
) {
  fun currentGen(): Long = transitionGen.get()

  fun bumpGen(): Long = transitionGen.incrementAndGet()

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
            startService(true)
          }
        }
      }
    }
  }

  suspend fun refreshState() {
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
            setEnabledPref(false)
            setAcceptingCalls(false)
            updateState {
              it.copy(
                enabled = false,
                status = PcLinkConnStatus.OFF,
                pairedDesktopName = null,
                error = PcConnectController.NOT_PAIRED_ERROR,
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
            startService(false)
          }
        }
      }
    }
  }

  fun beginStop(stopServiceNow: Boolean = true): Long {
    val gen = transitionGen.incrementAndGet()
    setEnabledPref(false)
    setAcceptingCalls(false)
    if (stopServiceNow) stopService()
    updateState {
      it.copy(
        enabled = false,
        status = PcLinkConnStatus.OFF,
        error = null,
      )
    }
    return gen
  }

  suspend fun finishStop() {
    transitionMutex.withLock {
      clearGrantsAndContinuations()
    }
    notifyExternalDataChanged()
  }

  fun beginUnpair(): Long {
    val gen = transitionGen.incrementAndGet()
    setEnabledPref(false)
    setAcceptingCalls(false)
    stopService()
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

  suspend fun finishUnpair(beforeDbCleanup: suspend () -> Unit = {}) {
    beforeDbCleanup()
    transitionMutex.withLock {
      deletePairingAndRevoke()
    }
    notifyExternalDataChanged()
  }

  suspend fun activateConfirmedPairing(gen: Long, record: PcLinkRecord): Boolean {
    return transitionMutex.withLock {
      if (transitionGen.get() != gen) return@withLock false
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
        }
        return@withLock false
      }
      if (transitionGen.get() != gen) return@withLock false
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
      startService(false)
      true
    }
  }
}

/**
 * Coordinates Phone Link v1 pairing, persistent enable flag, and [PcConnectService] lifecycle.
 */
class PcConnectController(private val app: Application) {
  private val graph: AppGraph get() = (app as HakuApplication).graph
  private val prefs by lazy { app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
  private val linkClient = PcLinkClient(log = { msg -> Log.i(TAG, msg) })

  private val _state = MutableStateFlow(
    PcConnectServerState(
      enabled = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false),
    ),
  )
  val state: StateFlow<PcConnectServerState> = _state.asStateFlow()

  /** False from the moment stop() or unpair() is called, so a tool call already in flight cannot read memory. */
  @Volatile var acceptingCalls = false
    private set

  @Volatile private var serviceRunning = false
  @Volatile private var activePendingPairing: PendingPairing? = null

  private val transitionMutex = Mutex()
  private val transitionGen = AtomicLong(0L)

  private val coordinator = PcConnectTransitionCoordinator(
    transitionMutex = transitionMutex,
    transitionGen = transitionGen,
    readLink = ::readPcLink,
    getEnabledPref = { prefs.getBoolean(KEY_ENABLED, false) },
    setEnabledPref = { enabled -> prefs.edit().putBoolean(KEY_ENABLED, enabled).apply() },
    setAcceptingCalls = { accepting -> acceptingCalls = accepting },
    isServiceRunning = { serviceRunning },
    isNetworkReady = { hasValidatedInternet() },
    ensureRecords = { now -> graph.safeIo { ensureExternalRecords(externalMemory, now) } },
    saveAndEnsurePairing = { record, now ->
      try {
        graph.io {
          externalMemory.putPcLink(record)
          ensureExternalRecords(externalMemory, now)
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
        externalMemory.deletePcLink()
        externalMemory.revokeConnection(PcConnectConfig.CONNECTION_ID)
        externalGateway.clearContinuations(PcConnectConfig.CONNECTION_ID)
      }
    },
    clearGrantsAndContinuations = {
      graph.safeIo { externalGateway.clearGrantsAndContinuations(PcConnectConfig.CONNECTION_ID) }
    },
    startService = { silent -> startServiceSafely(PcConnectService.startIntent(app), silent = silent) },
    stopService = ::stopServiceUnconditionally,
    notifyExternalDataChanged = { graph.externalDataVersion.update { it + 1 } },
    updateState = { transform -> _state.update(transform) },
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
    coordinator.beginStop(stopServiceNow = true)
    graph.scope.launch {
      coordinator.finishStop()
    }
  }

  internal fun stopFromService() {
    coordinator.beginStop(stopServiceNow = false)
    graph.scope.launch {
      coordinator.finishStop()
    }
  }

  fun unpair() {
    val stalePending = activePendingPairing
    activePendingPairing = null
    coordinator.beginUnpair()
    graph.scope.launch {
      coordinator.finishUnpair(
        beforeDbCleanup = {
          if (stalePending != null) {
            withContext(Dispatchers.IO) { linkClient.cancelPairing(stalePending) }
          }
        },
      )
    }
  }

  fun startPairing(pairingCode: String) {
    if (_state.value.pairingInProgress) return
    val gen = coordinator.currentGen()
    val previousPending = activePendingPairing
    activePendingPairing = null
    _state.update { it.copy(pairingInProgress = true, error = null) }
    graph.scope.launch {
      if (previousPending != null) {
        withContext(Dispatchers.IO) { linkClient.cancelPairing(previousPending) }
      }
      try {
        val pending = withContext(Dispatchers.IO) {
          linkClient.startPairing(
            pairingCode = pairingCode,
            phoneId = getOrCreatePhoneId(),
            phoneLabel = phoneLabel(),
          )
        }
        if (coordinator.currentGen() != gen) {
          withContext(Dispatchers.IO) { linkClient.cancelPairing(pending) }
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
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "startPairing failed: ${e::class.simpleName}")
        if (coordinator.currentGen() == gen) {
          _state.update {
            it.copy(
              pairingInProgress = false,
              pendingPairing = null,
              error = mapPairingError(e),
            )
          }
        }
      }
    }
  }

  fun confirmPairing() {
    val pending = activePendingPairing ?: return
    if (_state.value.pairingInProgress) return
    val gen = coordinator.currentGen()
    _state.update { it.copy(pairingInProgress = true, error = null) }
    graph.scope.launch {
      try {
        val record = withContext(Dispatchers.IO) { linkClient.confirmPairing(pending) }
        activePendingPairing = null
        coordinator.activateConfirmedPairing(gen, record)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        activePendingPairing = null
        Log.w(TAG, "confirmPairing failed: ${e::class.simpleName}")
        if (coordinator.currentGen() == gen) {
          _state.update {
            it.copy(
              pairingInProgress = false,
              pendingPairing = null,
              error = mapPairingError(e),
            )
          }
        }
      }
    }
  }

  fun cancelPairing() {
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
        linkClient.cancelPairing(pending)
      }
    }
  }

  internal fun setServiceRunning(running: Boolean) {
    serviceRunning = running
  }

  internal fun onLinkStatusChanged(status: PcLinkConnStatus) {
    val isEnabled = prefs.getBoolean(KEY_ENABLED, false)
    if (!isEnabled && status != PcLinkConnStatus.OFF) return
    _state.update { it.copy(status = status, enabled = isEnabled) }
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
    LinkReadResult.Ok(graph.io { externalMemory.pcLink() })
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    logFailure(TAG, "pcLink read failed", e)
    LinkReadResult.Failed
  }

  private fun stopServiceUnconditionally() {
    val sent = runCatching { app.startService(PcConnectService.stopIntent(app)) }.isSuccess
    if (!sent) runCatching { app.stopService(Intent(app, PcConnectService::class.java)) }
  }

  private fun getOrCreatePhoneId(): String {
    val existing = prefs.getString(KEY_PHONE_ID, null)
    if (existing != null && HEX32_REGEX.matches(existing)) return existing
    val created = PcLinkCrypto.randomHex(16)
    prefs.edit().putString(KEY_PHONE_ID, created).apply()
    return created
  }

  private fun phoneLabel(): String =
    Build.MODEL?.trim()?.takeIf { it.isNotEmpty() }?.take(64) ?: "Android"

  private fun startServiceSafely(intent: Intent, silent: Boolean) {
    try {
      ContextCompat.startForegroundService(app, intent)
    } catch (_: SecurityException) {
      if (!silent) {
        _state.update { it.copy(status = PcLinkConnStatus.OFF, error = "ไม่สามารถเริ่มบริการเชื่อมคอมได้") }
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

  private fun mapPairingError(e: Exception): String = when (e) {
    is PcLinkApiException -> when {
      e.httpStatus == 404 && e.code == "invalid_code" -> "ไม่พบรหัสจับคู่หรือรหัสหมดอายุแล้ว กรุณากดเริ่มจับคู่ใหม่บนคอม"
      e.httpStatus == 429 -> "ลองบ่อยเกินไป กรุณารอสักครู่แล้วลองใหม่"
      e.httpStatus == 503 -> "คอมพิวเตอร์ออฟไลน์อยู่ กรุณาเปิด Haku Desktop บนคอมแล้วลองใหม่"
      e.httpStatus == 504 -> "คอมพิวเตอร์ไม่ตอบสนองทันเวลา กรุณาลองใหม่"
      e.code == "pairing_busy" || e.httpStatus == 409 -> "คอมพิวเตอร์กำลังจับคู่กับเครื่องอื่นอยู่ กรุณาลองใหม่"
      e.code == "pairing_locked" || e.httpStatus == 403 -> "ลองผิดเกินกำหนด กรุณากดเริ่มจับคู่ใหม่บนคอมพิวเตอร์"
      e.httpStatus == 410 -> "หน้าต่างจับคู่หมดอายุแล้ว กรุณากดเริ่มจับคู่ใหม่บนคอมพิวเตอร์"
      e.code == "commit_mismatch" -> "รหัสจับคู่ไม่ตรง กรุณาลองใหม่"
      else -> "จับคู่ไม่สำเร็จ (${e.httpStatus})"
    }
    is PcLinkException -> when (e.code) {
      "invalid_code" -> "กรุณาใส่รหัสจับคู่ 8 ตัวอักษรจากหน้าจอคอมให้ถูกต้อง"
      "server_mac_mismatch", "invalid_pc_pub" -> "การยืนยันจากคอมไม่ถูกต้อง กรุณาลองใหม่"
      else -> "จับคู่ไม่สำเร็จ กรุณาลองใหม่"
    }
    is IOException -> "ไม่สามารถเชื่อมต่อ relay.phopy.net ได้ กรุณาตรวจสอบอินเทอร์เน็ต"
    is IllegalArgumentException -> "จับคู่ไม่สำเร็จ กรุณาลองใหม่"
    else -> "จับคู่ไม่สำเร็จ กรุณาลองใหม่"
  }

  internal companion object {
    private const val TAG = "HakuPcConnect"
    private const val PREFS_NAME = "pc_connect"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PHONE_ID = "phone_id"
    internal const val NOT_PAIRED_ERROR = "กรุณาจับคู่กับคอมพิวเตอร์ก่อน"
    internal const val READ_FAILED_ERROR = "อ่านข้อมูลการจับคู่ไม่สำเร็จ กรุณาลองใหม่"
    private val HEX32_REGEX = Regex("^[0-9a-f]{32}$")
    const val NO_WIFI_ERROR = "ไม่พบ Wi-Fi ส่วนตัว กรุณาเชื่อมต่อ Wi-Fi ในบ้านหรือออฟฟิศก่อน"

    internal fun ensureExternalRecords(repo: ExternalMemoryRepository, nowMs: Long) {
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
      val conn = repo.connection(PcConnectConfig.CONNECTION_ID)
      if (conn == null || conn.revoked || PcConnectConfig.PROJECT_ID !in conn.projectIds) {
        repo.putConnection(
          ExternalConnectionRecord(
            id = PcConnectConfig.CONNECTION_ID,
            label = PcConnectConfig.CONNECTION_LABEL,
            projectIds = setOf(PcConnectConfig.PROJECT_ID),
            createdEpochMs = if (conn != null && !conn.revoked) conn.createdEpochMs else nowMs,
            revoked = false,
          ),
        )
      }
    }
  }
}
