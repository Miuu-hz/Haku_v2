package com.bbpillow.haku.platform.network

import android.app.Application
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import com.bbpillow.haku.network.external.LanIpPolicy
import java.net.Inet4Address
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PcConnectServerState(
  val running: Boolean = false,
  val url: String? = null,
  val token: String? = null,
  val error: String? = null,
)

/**
 * Coordinates [PcConnectService] and exposes live RAM-only Wi-Fi pairing state to the UI.
 */
class PcConnectController(private val app: Application) {
  private val _state = MutableStateFlow(PcConnectServerState())
  val state: StateFlow<PcConnectServerState> = _state.asStateFlow()

  /** False from the moment stop() is called, so a tool call already in flight cannot read memory during a wipe. */
  @Volatile var acceptingCalls = false
    private set

  fun start() {
    acceptingCalls = true
    if (findPrivateWifiIpv4() == null) {
      _state.value = PcConnectServerState(running = false, error = NO_WIFI_ERROR)
      return
    }
    startServiceSafely(PcConnectService.startIntent(app))
  }

  fun stop() {
    acceptingCalls = false
    // ACTION_STOP goes through onStartCommand after any queued START, so the service never dies before startForeground.
    val sent = runCatching { app.startService(PcConnectService.stopIntent(app)) }.isSuccess
    if (!sent) runCatching { app.stopService(Intent(app, PcConnectService::class.java)) }
    _state.value = PcConnectServerState(running = false)
  }

  fun rotateToken() {
    acceptingCalls = true
    if (findPrivateWifiIpv4() == null) {
      stop()
      _state.value = PcConnectServerState(running = false, error = NO_WIFI_ERROR)
      return
    }
    startServiceSafely(PcConnectService.rotateIntent(app))
  }

  internal fun setState(newState: PcConnectServerState) {
    _state.value = newState
  }

  internal fun findPrivateWifiIpv4(): Inet4Address? {
    val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
    val active = cm.activeNetwork
    val candidates = buildList {
      if (active != null) add(active)
      @Suppress("DEPRECATION")
      for (network in cm.allNetworks) {
        if (network != active) add(network)
      }
    }
    for (network in candidates) {
      val caps = cm.getNetworkCapabilities(network) ?: continue
      if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
      val linkProps = cm.getLinkProperties(network) ?: continue
      for (linkAddress in linkProps.linkAddresses) {
        val addr = linkAddress.address
        if (addr is Inet4Address && LanIpPolicy.isPrivateLanIpv4(addr.address)) {
          return addr
        }
      }
    }
    return null
  }

  private fun startServiceSafely(intent: Intent) {
    try {
      ContextCompat.startForegroundService(app, intent)
    } catch (_: SecurityException) {
      _state.value = PcConnectServerState(running = false, error = "ไม่สามารถเริ่มบริการเชื่อมคอมได้")
    } catch (_: RuntimeException) {
      _state.value = PcConnectServerState(running = false, error = "ไม่สามารถเริ่มทำงานในพื้นหลังได้ กรุณาเปิดแอปแล้วลองอีกครั้ง")
    }
  }

  internal companion object {
    const val NO_WIFI_ERROR = "ไม่พบ Wi-Fi ส่วนตัว กรุณาเชื่อมต่อ Wi-Fi ในบ้านหรือออฟฟิศก่อน"
  }
}
