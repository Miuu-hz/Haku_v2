package com.bbpillow.haku.platform.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.network.external.ExternalMemoryGateway
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** X1b: the buttons of [ExternalConsentNotifier], answered through the gateway. An unknown or already answered request just clears the notification. */
class ExternalConsentReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val id = intent.getStringExtra(ExternalConsentNotifier.EXTRA_REQUEST_ID) ?: return
    val action = intent.action ?: return
    if (!isSupportedAction(action)) return
    val app = context.applicationContext
    val pending = goAsync()
    (app as HakuApplication).graph.scope.launch {
      try {
        val graph = app.graph
        graph.io { dispatchAction(action, id, externalGateway) }
        ExternalConsentNotifier.cancel(app, id)
        graph.externalDataVersion.update { it + 1 }
      } finally {
        pending.finish()
      }
    }
  }

  internal companion object {
    const val HOUR_MS = 60 * 60 * 1000L
    val ACTIONS = setOf(
      ExternalConsentNotifier.ACTION_ALLOW_ONCE,
      ExternalConsentNotifier.ACTION_ALLOW_HOUR,
      ExternalConsentNotifier.ACTION_ALLOW_TODAY,
      ExternalConsentNotifier.ACTION_ALLOW_UNLOCK,
      ExternalConsentNotifier.ACTION_DENY,
    )

    internal fun isSupportedAction(action: String?): Boolean = action in ACTIONS

    internal fun dispatchAction(action: String, id: String, gateway: ExternalMemoryGateway): Boolean = when (action) {
      ExternalConsentNotifier.ACTION_ALLOW_ONCE -> gateway.allowOnce(id)
      ExternalConsentNotifier.ACTION_ALLOW_HOUR -> gateway.allowFor(id, HOUR_MS)
      ExternalConsentNotifier.ACTION_ALLOW_TODAY -> gateway.allowToday(id)
      ExternalConsentNotifier.ACTION_ALLOW_UNLOCK -> gateway.allowUnlock(id)
      else -> gateway.deny(id)
    }
  }
}
