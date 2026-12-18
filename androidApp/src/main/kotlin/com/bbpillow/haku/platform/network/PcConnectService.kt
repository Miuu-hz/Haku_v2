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
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.BuildConfig
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.network.external.A2aApprovalKind
import com.bbpillow.haku.network.external.ExternalGrantRecord
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalTool
import com.bbpillow.haku.network.external.ExternalToolArgs
import com.bbpillow.haku.network.external.ExternalToolOutput
import com.bbpillow.haku.network.external.PcConnectConfig
import com.bbpillow.haku.platform.notify.A2aApprovalNotifier
import com.bbpillow.haku.platform.notify.A2aQuestionNotifier
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * `connectedDevice` foreground service running the outbound E2E-encrypted [PcLinkClient] long-poll
 * through the HTTPS relay to Haku Desktop. Stays connected on any validated internet connection (Wi-Fi,
 * 4G, 5G) without an idle kill, and pauses/resumes automatically across network drops/changes via
 * [ConnectivityManager.NetworkCallback].
 */
class PcConnectService : Service() {
  private val serviceScope = CoroutineScope(
    SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
      Log.e(TAG, "serviceScope uncaught: ${e::class.simpleName}")
      shutdownAndStop()
    },
  )
  private val lifecycleMutex = Mutex()
  private val linkClient = PcLinkClient(log = { msg -> Log.i(TAG, msg) })

  @Volatile private var stopped = false
  @Volatile private var lastNetworkAvailable: Boolean? = null
  @Volatile private var lastActiveNetwork: Network? = null
  private var networkCallback: ConnectivityManager.NetworkCallback? = null

  private val graph: AppGraph get() = (application as HakuApplication).graph
  private val controller: PcConnectController get() = graph.pcConnect

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_START -> {
        stopped = false
        ensureChannel()
        if (!startForegroundConnectedDevice(buildOngoingNotification(), startId)) {
          return START_NOT_STICKY
        }
        val gen = intent.getLongExtra(EXTRA_GEN, -1L)
        if (staleOrStop(gen)) {
          return START_NOT_STICKY
        }
        serviceScope.launch {
          lifecycleMutex.withLock {
            if (!staleOrStop(gen)) startLinkClient(gen)
          }
        }
      }
      ACTION_STOP -> {
        if (!controller.shouldServiceRun(-1L)) {
          shutdownAndStop()
        }
      }
      ACTION_STOP_FROM_NOTIFICATION -> {
        controller.stopFromService()
        shutdownAndStop()
      }
      else -> {
        if (!linkClient.running) stopSelf(startId)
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
    unregisterNetworkCallback()
    controller.detachLinkClient(linkClient)
    runCatching { linkClient.stop() }
    controller.setServiceRunning(false)
    controller.onLinkStatusChanged(PcLinkConnStatus.OFF)
    stopForegroundSafely()
    serviceScope.cancel()
    super.onDestroy()
  }

  private fun startForegroundConnectedDevice(notification: Notification, startId: Int): Boolean = try {
    ServiceCompat.startForeground(this, FG_NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    true
  } catch (_: ForegroundServiceStartNotAllowedException) {
    controller.setError("ไม่สามารถเริ่มทำงานในพื้นหลังได้ กรุณาเปิดแอปแล้วลองอีกครั้ง")
    controller.onLinkStatusChanged(PcLinkConnStatus.OFF)
    stopSelf(startId)
    false
  } catch (_: SecurityException) {
    controller.setError("ไม่สามารถเริ่มบริการเชื่อมคอมได้")
    controller.onLinkStatusChanged(PcLinkConnStatus.OFF)
    stopSelf(startId)
    false
  }

  private fun staleOrStop(gen: Long): Boolean =
    when (decideServiceStart(stopped, controller.shouldServiceRun(-1L), controller.shouldServiceRun(gen))) {
      ServiceStartDecision.PROCEED -> false
      ServiceStartDecision.SKIP_QUIETLY -> true
      ServiceStartDecision.SHUTDOWN_AND_STOP -> {
        shutdownAndStop()
        true
      }
    }

  private suspend fun startLinkClient(gen: Long) {
    try {
      if (staleOrStop(gen)) return
      val link = graph.io { externalMemory.pcLink() }
      if (staleOrStop(gen)) return
      if (link == null) {
        shutdownAndStop()
        return
      }
      val now = System.currentTimeMillis()
      graph.io { PcConnectController.ensureExternalRecords(externalMemory, now) }
      if (staleOrStop(gen)) return

      registerNetworkCallback()
      if (staleOrStop(gen)) {
        if (!stopped) unregisterNetworkCallback()
        return
      }
      controller.setServiceRunning(true)
      controller.attachLinkClient(linkClient)
      linkClient.start(
        link = link,
        isNetworkReady = { !stopped && controller.hasValidatedInternet() },
        onStatus = { status ->
          if (!stopped) controller.onLinkStatusChanged(status)
        },
        onUnpaired = {
          serviceScope.launch {
            controller.unpair(notifyDesktop = false)
          }
        },
        dispatchJsonRpc = { reqBytes ->
          val t0 = System.currentTimeMillis()
          dispatchPcLinkJsonRpc(
            body = reqBytes,
            versionName = BuildConfig.VERSION_NAME,
            callTool = ::handleToolCall,
            onToolCallLogged = { tool, outcome, chars ->
              Log.i(TAG, "tools/call tool=$tool outcome=$outcome chars=$chars ms=${System.currentTimeMillis() - t0}")
              if (outcome == ExternalOutcome.NEEDS_CONSENT) Log.i(TAG, "consent pending")
            },
            onApprovalNotify = { taskId, approvalId, workspaceName, kind ->
              if (!stopped && controller.acceptingCalls) {
                Log.i(TAG, "a2a_approval_notify taskId=$taskId approvalId=$approvalId")
                A2aApprovalNotifier.show(
                  context = this@PcConnectService,
                  taskId = taskId,
                  approvalId = approvalId,
                  workspaceName = workspaceName,
                  kind = kind,
                )
                graph.a2aTasks.onApprovalWakeup(taskId, approvalId)
              }
            },
            onQuestionNotify = { taskId, questionId ->
              if (!stopped && controller.acceptingCalls) {
                Log.i(TAG, "a2a_question_notify taskId=$taskId questionId=$questionId")
                A2aQuestionNotifier.show(this@PcConnectService, taskId, questionId)
                graph.a2aTasks.onQuestionWakeup(taskId, questionId)
              }
            },
          )
        },
      )
      if (staleOrStop(gen)) {
        if (!stopped) {
          controller.detachLinkClient(linkClient)
          runCatching { linkClient.stop() }
          controller.setServiceRunning(false)
          unregisterNetworkCallback()
        }
        return
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "startLinkClient failed: ${e::class.simpleName}")
      if (!staleOrStop(gen)) {
        controller.setError(PcConnectController.READ_FAILED_ERROR)
        shutdownAndStop()
      }
    }
  }

  @Synchronized
  private fun registerNetworkCallback() {
    lastNetworkAvailable = null
    lastActiveNetwork = null
    if (networkCallback != null) return
    val cm = getSystemService(ConnectivityManager::class.java) ?: return
    val request = NetworkRequest.Builder()
      .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
      .build()
    val cb = object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) = onNetworkChanged()
      override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = onNetworkChanged()
      override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = onNetworkChanged()
      override fun onLost(network: Network) = onNetworkChanged()
    }
    networkCallback = cb
    runCatching { cm.registerNetworkCallback(request, cb) }
      .onFailure { networkCallback = null }
  }

  @Synchronized
  private fun unregisterNetworkCallback() {
    lastNetworkAvailable = null
    lastActiveNetwork = null
    val cb = networkCallback ?: return
    networkCallback = null
    runCatching {
      getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
    }
  }

  private fun onNetworkChanged() {
    if (stopped) return
    val netUp = controller.hasValidatedInternet()
    val activeNet = getSystemService(ConnectivityManager::class.java)?.activeNetwork
    if (netUp == lastNetworkAvailable && (!netUp || activeNet == lastActiveNetwork)) {
      return
    }
    lastNetworkAvailable = netUp
    lastActiveNetwork = activeNet
    if (!netUp) {
      controller.onLinkStatusChanged(PcLinkConnStatus.WAITING_NETWORK)
    }
    linkClient.notifyNetworkChanged(available = netUp)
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

  private fun shutdownAndStop() {
    stopped = true
    unregisterNetworkCallback()
    controller.detachLinkClient(linkClient)
    runCatching { linkClient.stop() }
    controller.setServiceRunning(false)
    controller.onLinkStatusChanged(PcLinkConnStatus.OFF)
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
      notificationStopIntent(this),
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
    private const val CHANNEL_ID = "pc_connect"
    private const val CHANNEL_NAME = "เชื่อมคอม"
    private const val FG_NOTIF_ID = 7950
    private const val STOP_REQUEST_CODE = 7951
    private const val NOTIF_TITLE = "Haku เชื่อมต่อกับ Haku Desktop อยู่"
    private const val NOTIF_TEXT = "แตะเพื่อดูสถานะหรือคำขออนุญาต"

    const val ACTION_START = "com.bbpillow.haku.pcconnect.START"
    const val ACTION_STOP = "com.bbpillow.haku.pcconnect.STOP"
    const val ACTION_STOP_FROM_NOTIFICATION = "com.bbpillow.haku.pcconnect.STOP_FROM_NOTIFICATION"
    private const val EXTRA_GEN = "gen"

    fun startIntent(context: Context, gen: Long = -1L): Intent =
      Intent(context, PcConnectService::class.java).setAction(ACTION_START).putExtra(EXTRA_GEN, gen)

    fun stopIntent(context: Context, gen: Long = -1L): Intent =
      Intent(context, PcConnectService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_GEN, gen)

    fun notificationStopIntent(context: Context): Intent =
      Intent(context, PcConnectService::class.java).setAction(ACTION_STOP_FROM_NOTIFICATION)
  }
}

private const val PC_CONNECT_REVOKED_MESSAGE = "the user turned off the PC connection"

internal enum class ServiceStartDecision {
  PROCEED,
  SKIP_QUIETLY,
  SHUTDOWN_AND_STOP,
}

internal fun decideServiceStart(
  stopped: Boolean,
  anyShouldRun: Boolean,
  genShouldRun: Boolean,
): ServiceStartDecision = when {
  !anyShouldRun -> ServiceStartDecision.SHUTDOWN_AND_STOP
  stopped || !genShouldRun -> ServiceStartDecision.SKIP_QUIETLY
  else -> ServiceStartDecision.PROCEED
}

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

internal const val METHOD_A2A_APPROVAL_NOTIFY = "haku/a2a_approval_notify"
internal const val METHOD_A2A_QUESTION_NOTIFY = "haku/a2a_question_notify"
private val HEX32_REGEX = Regex("^[0-9a-f]{32}$")
private val serviceJson = Json { ignoreUnknownKeys = true }

internal fun dispatchPcLinkJsonRpc(
  body: ByteArray,
  versionName: String,
  callTool: (String, ExternalToolArgs) -> ExternalToolOutput,
  onToolCallLogged: (tool: String, outcome: ExternalOutcome, chars: Int) -> Unit = { _, _, _ -> },
  onApprovalNotify: (
    taskId: String,
    approvalId: String,
    workspaceName: String?,
    kind: A2aApprovalKind?,
  ) -> Unit,
  onQuestionNotify: (taskId: String, questionId: String) -> Unit = { _, _ -> },
  handleMcp: (ByteArray) -> McpHttpResponse = { raw ->
    ExternalMcpProtocol.handleJsonRpc(
      body = raw,
      versionName = versionName,
      callTool = callTool,
      onToolCallLogged = onToolCallLogged,
    )
  },
): McpHttpResponse {
  val element = try {
    serviceJson.parseToJsonElement(String(body, Charsets.UTF_8))
  } catch (_: Exception) {
    return handleMcp(body)
  }
  val obj = element as? JsonObject ?: return handleMcp(body)
  val method = (obj["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return handleMcp(body)
  if (method == METHOD_A2A_QUESTION_NOTIFY) return handleQuestionNotify(obj, onQuestionNotify)
  if (method != METHOD_A2A_APPROVAL_NOTIFY) return handleMcp(body)

  if ("id" !in obj) return McpHttpResponse(202)
  val id: JsonElement = obj["id"] ?: JsonNull
  val params = obj["params"] as? JsonObject
    ?: return serviceJsonRpcError(id, -32602, "invalid params")

  val taskId = (params["taskId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
  val approvalId = (params["approvalId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
  if (taskId == null || approvalId == null || !HEX32_REGEX.matches(taskId) || !HEX32_REGEX.matches(approvalId)) {
    return serviceJsonRpcError(id, -32602, "invalid params")
  }

  val workspaceName = (params["workspaceName"] as? JsonPrimitive)
    ?.takeIf { it.isString }
    ?.content
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.take(120)
  val kind = (params["kind"] as? JsonPrimitive)
    ?.takeIf { it.isString }
    ?.content
    ?.let(A2aApprovalKind::fromWire)

  onApprovalNotify(taskId, approvalId, workspaceName, kind)

  val payload = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    put("result", buildJsonObject { put("ok", true) })
  }
  return McpHttpResponse(200, serviceJson.encodeToString(JsonObject.serializer(), payload))
}

private fun handleQuestionNotify(
  obj: JsonObject,
  onQuestionNotify: (taskId: String, questionId: String) -> Unit,
): McpHttpResponse {
  if ("id" !in obj) return McpHttpResponse(202)
  val id: JsonElement = obj["id"] ?: JsonNull
  val params = obj["params"] as? JsonObject ?: return serviceJsonRpcError(id, -32602, "invalid params")
  val taskId = (params["taskId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
  val questionId = (params["questionId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
  if (taskId == null || questionId == null || !HEX32_REGEX.matches(taskId) || !HEX32_REGEX.matches(questionId)) {
    return serviceJsonRpcError(id, -32602, "invalid params")
  }
  onQuestionNotify(taskId, questionId)
  val payload = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    put("result", buildJsonObject { put("ok", true) })
  }
  return McpHttpResponse(200, serviceJson.encodeToString(JsonObject.serializer(), payload))
}

private fun serviceJsonRpcError(id: JsonElement, code: Int, message: String): McpHttpResponse {
  val payload = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    put("error", buildJsonObject {
      put("code", code)
      put("message", message)
    })
  }
  return McpHttpResponse(200, serviceJson.encodeToString(JsonObject.serializer(), payload))
}
