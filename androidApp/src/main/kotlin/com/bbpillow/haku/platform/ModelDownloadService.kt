package com.bbpillow.haku.platform

import android.annotation.SuppressLint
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
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.platform.notify.NotifyAccess
import com.bbpillow.haku.surface.onboarding.ModelChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Data-sync foreground service keeping catalog model downloads alive when the app moves to the background.
 * Updates its ongoing notification at most once per second and stops itself once nothing is active or queued.
 */
class ModelDownloadService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private var observerJob: Job? = null
  private var latestStartId = 0

  private val wakeLockLock = Any()
  private var wakeLock: PowerManager.WakeLock? = null

  private val graph: AppGraph get() = (application as HakuApplication).graph
  private val downloader: ModelDownloader get() = graph.downloader

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    latestStartId = startId
    when (intent?.action) {
      ACTION_START -> {
        ensureChannel()
        val initial = downloader.state.value?.takeIf { !it.done && !it.paused && it.error == null }
        val pct = ((initial?.fraction ?: 0f) * 100).toInt().coerceIn(0, 100)
        val notif = buildOngoingNotification(
          choice = initial?.choice,
          pct = pct,
          indeterminate = initial == null || initial.fraction <= 0f,
          queuedCount = downloader.queued.value.size,
        )
        if (!startForegroundDataSync(notif, startId)) return START_NOT_STICKY
        if (!downloader.hasActiveOrQueued()) {
          shutdownAndStop()
          return START_NOT_STICKY
        }
        acquireWakeLock()
        ensureObserver()
      }
      ACTION_PAUSE -> {
        val choice = intent.getStringExtra(EXTRA_CHOICE)?.let { name ->
          ModelChoice.entries.firstOrNull { it.name == name }
        }
        downloader.pause(choice)
        if (!downloader.hasActiveOrQueued()) shutdownAndStop()
      }
      ACTION_STOP -> shutdownAndStop()
      else -> {
        if (!downloader.hasActiveOrQueued()) stopSelf(startId)
      }
    }
    return START_NOT_STICKY
  }

  override fun onTimeout(startId: Int) {
    downloader.pauseAll()
    shutdownAndStop()
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    downloader.pauseAll()
    shutdownAndStop()
  }

  override fun onDestroy() {
    observerJob?.cancel()
    observerJob = null
    serviceScope.cancel()
    releaseWakeLock()
    stopForegroundSafely()
    super.onDestroy()
  }

  private fun ensureObserver() {
    if (observerJob?.isActive == true) return
    observerJob = serviceScope.launch {
      var lastPostMs = 0L
      var lastKey: Triple<ModelChoice?, Int, Int>? = null
      combine(downloader.state, downloader.queued, downloader.busy) { dl, q, busy -> Triple(dl, q, busy) }
        .collectLatest { (dl, q, busy) ->
          val active = dl?.takeIf { !it.done && !it.paused && it.error == null }
          if (!busy) {
            shutdownAndStop()
            return@collectLatest
          }
          val pct = ((active?.fraction ?: 0f) * 100).toInt().coerceIn(0, 100)
          val key = Triple(active?.choice, pct, q.size)
          if (key == lastKey) return@collectLatest
          val waitMs = NOTIF_THROTTLE_MS - (SystemClock.elapsedRealtime() - lastPostMs)
          if (waitMs > 0L) delay(waitMs)
          if (!downloader.hasActiveOrQueued()) {
            shutdownAndStop()
            return@collectLatest
          }
          lastPostMs = SystemClock.elapsedRealtime()
          lastKey = key
          postOngoingNotification(
            choice = active?.choice,
            pct = pct,
            indeterminate = active == null || active.fraction <= 0f,
            queuedCount = q.size,
          )
        }
    }
  }

  private fun startForegroundDataSync(notification: Notification, startId: Int): Boolean = try {
    ServiceCompat.startForeground(this, FG_NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    true
  } catch (_: ForegroundServiceStartNotAllowedException) {
    stopSelf(startId)
    false
  } catch (_: SecurityException) {
    stopSelf(startId)
    false
  }

  private fun shutdownAndStop() {
    observerJob?.cancel()
    observerJob = null
    releaseWakeLock()
    stopForegroundSafely()
    stopSelf(latestStartId)
  }

  private fun acquireWakeLock() {
    synchronized(wakeLockLock) {
      wakeLock?.takeIf { it.isHeld }?.let { it.acquire(WAKE_LOCK_TIMEOUT_MS); return }
      val pm = getSystemService(PowerManager::class.java) ?: return
      wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
        setReferenceCounted(false)
        acquire(WAKE_LOCK_TIMEOUT_MS)
      }
    }
  }

  private fun releaseWakeLock() {
    synchronized(wakeLockLock) {
      wakeLock?.let { wl -> runCatching { if (wl.isHeld) wl.release() } }
      wakeLock = null
    }
  }

  private fun stopForegroundSafely() {
    runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
  }

  private fun ensureChannel() {
    val nm = getSystemService(NotificationManager::class.java) ?: return
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
      },
    )
  }

  @SuppressLint("MissingPermission") // guarded by NotifyAccess.canPost
  private fun postOngoingNotification(choice: ModelChoice?, pct: Int, indeterminate: Boolean, queuedCount: Int) {
    if (!NotifyAccess.canPost(this, CHANNEL_ID)) return
    NotificationManagerCompat.from(this).notify(
      FG_NOTIF_ID,
      buildOngoingNotification(choice, pct, indeterminate, queuedCount),
    )
  }

  private fun buildOngoingNotification(
    choice: ModelChoice?,
    pct: Int,
    indeterminate: Boolean,
    queuedCount: Int,
  ): Notification {
    val open = PendingIntent.getActivity(
      this,
      FG_NOTIF_ID,
      Intent(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val pauseIntent = Intent(this, ModelDownloadService::class.java)
      .setAction(ACTION_PAUSE)
      .apply { if (choice != null) putExtra(EXTRA_CHOICE, choice.name) }
    val pausePending = PendingIntent.getService(
      this,
      PAUSE_REQ_CODE,
      pauseIntent,
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val lockScreen = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(PUBLIC_TEXT)
      .build()
    val title = if (choice != null) "กำลังดาวน์โหลด ${choice.title}" else PUBLIC_TEXT
    val text = if (queuedCount > 0) "$pct% · รอคิวอีก $queuedCount" else "$pct%"
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_haku)
      .setContentTitle(title)
      .setContentText(text)
      .setProgress(100, pct, indeterminate)
      .addAction(0, "หยุดชั่วคราว", pausePending)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_PROGRESS)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setPublicVersion(lockScreen)
      .setContentIntent(open)
      .build()
  }

  companion object {
    private const val CHANNEL_ID = "model_download"
    private const val CHANNEL_NAME = "ดาวน์โหลดโมเดล AI"
    private const val PUBLIC_TEXT = "กำลังดาวน์โหลดโมเดล AI"
    private const val FG_NOTIF_ID = 7703
    private const val PAUSE_REQ_CODE = 7704

    private const val WAKE_LOCK_TAG = "haku:model_download"
    private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L
    private const val NOTIF_THROTTLE_MS = 1_000L

    private const val EXTRA_CHOICE = "choice"
    const val ACTION_START = "com.bbpillow.haku.model_download.START"
    const val ACTION_PAUSE = "com.bbpillow.haku.model_download.PAUSE"
    const val ACTION_STOP = "com.bbpillow.haku.model_download.STOP"

    fun startIntent(context: Context): Intent = Intent(context, ModelDownloadService::class.java).setAction(ACTION_START)
  }
}
