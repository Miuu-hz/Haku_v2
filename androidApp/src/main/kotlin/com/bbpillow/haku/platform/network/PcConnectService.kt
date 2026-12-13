package com.bbpillow.haku.platform.network

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.BuildConfig
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.network.external.ExternalAccess
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalGrantRecord
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.network.external.ExternalTool
import com.bbpillow.haku.network.external.ExternalToolArgs
import com.bbpillow.haku.network.external.ExternalToolOutput
import com.bbpillow.haku.network.external.PcConnectConfig
import java.io.IOException
import java.net.BindException
import java.net.Inet4Address
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * `connectedDevice` foreground service hosting [ExternalMcpHttpServer] on the phone's private Wi-Fi IPv4.
 * Keeps the pairing token in RAM only and auto-stops after [PcConnectConfig.IDLE_TIMEOUT_MS] of inactivity.
 */
class PcConnectService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val lifecycleMutex = Mutex()
  private val server = ExternalMcpHttpServer()

  private val idleLock = Any()
  private var idleJob: Job? = null

  @Volatile private var stopped = false
  @Volatile private var lastActivityMs = 0L

  private val graph: AppGraph get() = (application as HakuApplication).graph
  private val controller: PcConnectController get() = graph.pcConnect

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_START, ACTION_ROTATE -> {
        stopped = false
        ensureChannel()
        if (!startForegroundConnectedDevice(buildOngoingNotification(), startId)) {
          return START_NOT_STICKY
        }
        serviceScope.launch {
          lifecycleMutex.withLock {
            if (!stopped) startOrRotateServer()
          }
        }
      }
      ACTION_STOP -> {
        shutdownAndStop()
      }
      else -> {
        if (!server.running) stopSelf(startId)
      }
    }
    return START_NOT_STICKY
  }

  override fun onTimeout(startId: Int) {
    shutdownAndStop()
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    shutdownAndStop()
  }

  override fun onDestroy() {
    stopped = true
    cancelIdleTimer()
    runCatching { server.stop() }
    val current = controller.state.value
    if (current.running || current.url != null || current.token != null) {
      controller.setState(PcConnectServerState(running = false))
    }
    stopForegroundSafely()
    serviceScope.cancel()
    super.onDestroy()
  }

  private fun startForegroundConnectedDevice(notification: Notification, startId: Int): Boolean = try {
    ServiceCompat.startForeground(this, FG_NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    true
  } catch (_: ForegroundServiceStartNotAllowedException) {
    controller.setState(
      PcConnectServerState(
        running = false,
        error = "ไม่สามารถเริ่มทำงานในพื้นหลังได้ กรุณาเปิดแอปแล้วลองอีกครั้ง",
      ),
    )
    stopSelf(startId)
    false
  } catch (_: SecurityException) {
    controller.setState(
      PcConnectServerState(
        running = false,
        error = "ไม่สามารถเริ่มบริการเชื่อมคอมได้",
      ),
    )
    stopSelf(startId)
    false
  }

  private suspend fun startOrRotateServer() {
    val addr: Inet4Address = controller.findPrivateWifiIpv4() ?: run {
      failAndStop(PcConnectController.NO_WIFI_ERROR)
      return
    }
    try {
      val now = System.currentTimeMillis()
      graph.io {
        // Start and "สร้างรหัสใหม่" both drop earlier grants and pending requests: a new code always asks again.
        externalMemory.revokeConnection(PcConnectConfig.CONNECTION_ID)
        externalMemory.putProject(
          ExternalProjectRecord(
            id = PcConnectConfig.PROJECT_ID,
            name = PcConnectConfig.PROJECT_NAME,
            categories = setOf(ExternalProjectRecord.ALL_UNLOCKED),
            access = ExternalAccess.READ_PROPOSE,
            createdEpochMs = now,
          ),
        )
        externalMemory.putConnection(
          ExternalConnectionRecord(
            id = PcConnectConfig.CONNECTION_ID,
            label = PcConnectConfig.CONNECTION_LABEL,
            projectIds = setOf(PcConnectConfig.PROJECT_ID),
            createdEpochMs = now,
            revoked = false,
          ),
        )
      }
      val (token, boundPort) = bindServer(addr)
      if (stopped) {
        runCatching { server.stop() }
        return
      }
      controller.setState(
        PcConnectServerState(
          running = true,
          url = "http://${addr.hostAddress}:$boundPort/mcp",
          token = token,
        ),
      )
      startWatchdog(addr)
    } catch (e: IOException) {
      Log.w(TAG, "server start failed: ${e::class.simpleName}")
      failAndStop("ไม่สามารถเปิดเซิร์ฟเวอร์เชื่อมคอมได้ กรุณาลองใหม่อีกครั้ง")
    } catch (e: IllegalArgumentException) {
      Log.w(TAG, "server bind rejected: ${e::class.simpleName}")
      failAndStop(PcConnectController.NO_WIFI_ERROR)
    }
  }

  private fun bindServer(addr: Inet4Address): Pair<String, Int> = try {
    server.start(
      port = PcConnectConfig.DEFAULT_PORT,
      versionName = BuildConfig.VERSION_NAME,
      bindAddress = addr,
      allowLoopback = false,
      onActivity = ::touch,
      callTool = ::handleToolCall,
    )
  } catch (_: BindException) {
    server.start(
      port = 0,
      versionName = BuildConfig.VERSION_NAME,
      bindAddress = addr,
      allowLoopback = false,
      onActivity = ::touch,
      callTool = ::handleToolCall,
    )
  }

  private fun handleToolCall(tool: String, args: ExternalToolArgs): ExternalToolOutput {
    var gatewayCalled = false
    val output = runBlocking {
      executeExternalToolCall(
        isAccepting = { !stopped && controller.acceptingCalls },
        tool = tool,
        args = args,
        hasEligibleGrant = { projectId, toolName ->
          graph.io {
            hasEligibleReadGrant(
              externalMemory,
              PcConnectConfig.CONNECTION_ID,
              projectId,
              System.currentTimeMillis(),
              toolName,
            )
          }
        },
        embedQuery = { question ->
          graph.embedCategoryQuery(question, waitForLoad = false)?.let { it to AppGraph.EMBED_MODEL_ID }
        },
        invokeGateway = { queryVector, embedModel ->
          graph.io {
            if (stopped || !controller.acceptingCalls) {
              ExternalToolOutput(ExternalOutcome.REVOKED, PC_CONNECT_REVOKED_MESSAGE)
            } else {
              gatewayCalled = true
              externalGateway.call(
                PcConnectConfig.CONNECTION_ID,
                tool,
                args,
                queryVector = queryVector,
                embedModel = embedModel,
              )
            }
          }
        },
      )
    }
    if (gatewayCalled) graph.externalDataVersion.update { it + 1 }
    return output
  }

  // elapsedRealtime keeps counting in deep sleep (delay() does not), so a phone left overnight still closes the port.
  private fun idleExpired(): Boolean = SystemClock.elapsedRealtime() - lastActivityMs >= PcConnectConfig.IDLE_TIMEOUT_MS

  /** Called after a request passed the token check. */
  private fun touch() {
    if (stopped) return
    if (idleExpired()) {
      stopped = true // handleToolCall refuses this request
      serviceScope.launch(Dispatchers.Main) { shutdownAndStop() }
      return
    }
    lastActivityMs = SystemClock.elapsedRealtime()
  }

  /** Closes the port after the idle limit, or when the phone leaves the Wi-Fi the URL was built from. */
  private fun startWatchdog(addr: Inet4Address) {
    synchronized(idleLock) {
      idleJob?.cancel()
      lastActivityMs = SystemClock.elapsedRealtime()
      idleJob = serviceScope.launch {
        while (!stopped) {
          delay(WATCHDOG_MS)
          if (stopped) return@launch
          if (idleExpired()) {
            launch(Dispatchers.Main) { shutdownAndStop() }
            return@launch
          }
          if (controller.findPrivateWifiIpv4() != addr) {
            launch(Dispatchers.Main) { failAndStop(WIFI_CHANGED_ERROR) }
            return@launch
          }
        }
      }
    }
  }

  private fun cancelIdleTimer() {
    synchronized(idleLock) {
      idleJob?.cancel()
      idleJob = null
    }
  }

  private fun failAndStop(errorMessage: String) {
    stopped = true
    cancelIdleTimer()
    runCatching { server.stop() }
    controller.setState(PcConnectServerState(running = false, error = errorMessage))
    stopForegroundSafely()
    stopSelf()
  }

  private fun shutdownAndStop() {
    stopped = true
    cancelIdleTimer()
    runCatching { server.stop() }
    controller.setState(PcConnectServerState(running = false))
    stopForegroundSafely()
    stopSelf()
  }

  private fun stopForegroundSafely() {
    runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
  }

  private fun ensureChannel() {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
      },
    )
  }

  private fun buildOngoingNotification(): Notification {
    val open = PendingIntent.getActivity(
      this,
      FG_NOTIF_ID,
      MainActivity.pcConnectIntent(this),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val stop = PendingIntent.getService(
      this,
      STOP_REQUEST_CODE,
      stopIntent(this),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(NOTIF_TITLE)
      .build()
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(NOTIF_TITLE)
      .setContentText(NOTIF_TEXT)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .addAction(0, "ปิดเชื่อมคอม", stop)
      .build()
  }

  companion object {
    private const val TAG = "HakuPcConnect"
    private const val WATCHDOG_MS = 60_000L
    private const val WIFI_CHANGED_ERROR = "Wi-Fi เปลี่ยนหรือหลุด ปิดการเชื่อมคอมแล้ว เปิดใหม่เพื่อรับที่อยู่ใหม่"
    private const val CHANNEL_ID = "pc_connect"
    private const val CHANNEL_NAME = "เชื่อมคอม"
    private const val FG_NOTIF_ID = 7950
    private const val STOP_REQUEST_CODE = 7951
    private const val NOTIF_TITLE = "Haku เปิดให้คอมเชื่อมอยู่"
    private const val NOTIF_TEXT = "แตะเพื่อดูรหัสหรือคำขออนุญาต · ปิดอัตโนมัติเมื่อไม่ใช้งาน 2 ชม."

    const val ACTION_START = "com.bbpillow.haku.pcconnect.START"
    const val ACTION_ROTATE = "com.bbpillow.haku.pcconnect.ROTATE"
    const val ACTION_STOP = "com.bbpillow.haku.pcconnect.STOP"

    fun startIntent(context: Context): Intent = Intent(context, PcConnectService::class.java).setAction(ACTION_START)

    fun rotateIntent(context: Context): Intent = Intent(context, PcConnectService::class.java).setAction(ACTION_ROTATE)

    fun stopIntent(context: Context): Intent = Intent(context, PcConnectService::class.java).setAction(ACTION_STOP)
  }
}

private const val PC_CONNECT_REVOKED_MESSAGE = "the user turned off the PC connection"

internal fun hasEligibleReadGrant(
  repo: ExternalMemoryRepository,
  connectionId: String,
  projectId: String,
  nowMs: Long,
  toolName: String,
): Boolean {
  val grant = repo.activeGrant(connectionId, projectId, nowMs, ExternalGrantRecord.SCOPE_READ)
  return grant != null && (grant.allowedTool == null || grant.allowedTool == toolName)
}

internal suspend fun executeExternalToolCall(
  isAccepting: () -> Boolean,
  tool: String,
  args: ExternalToolArgs,
  hasEligibleGrant: suspend (projectId: String, toolName: String) -> Boolean,
  embedQuery: suspend (question: String) -> Pair<FloatArray, String>?,
  invokeGateway: suspend (queryVector: FloatArray?, embedModel: String?) -> ExternalToolOutput,
): ExternalToolOutput {
  if (!isAccepting()) {
    return ExternalToolOutput(ExternalOutcome.REVOKED, PC_CONNECT_REVOKED_MESSAGE)
  }
  val question = args.question?.trim()
  val embedded = if (
    tool == ExternalTool.RETRIEVE_CONTEXT.toolName &&
    !question.isNullOrEmpty() &&
    hasEligibleGrant(args.project?.trim().orEmpty(), tool)
  ) {
    try {
      embedQuery(question)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }
  } else {
    null
  }
  if (!isAccepting()) {
    return ExternalToolOutput(ExternalOutcome.REVOKED, PC_CONNECT_REVOKED_MESSAGE)
  }
  return invokeGateway(embedded?.first, embedded?.second)
}
