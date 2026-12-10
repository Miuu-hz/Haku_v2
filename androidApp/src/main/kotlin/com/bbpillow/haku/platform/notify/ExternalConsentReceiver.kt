package com.bbpillow.haku.platform.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bbpillow.haku.HakuApplication
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** X1b: the three buttons of [ExternalConsentNotifier], answered through the gateway. An unknown or already answered request just clears the notification. */
class ExternalConsentReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val id = intent.getStringExtra(ExternalConsentNotifier.EXTRA_REQUEST_ID) ?: return
    val action = intent.action ?: return
    if (action != ExternalConsentNotifier.ACTION_ALLOW_ONCE && action != ExternalConsentNotifier.ACTION_ALLOW_HOUR && action != ExternalConsentNotifier.ACTION_DENY) return
    val app = context.applicationContext
    val pending = goAsync()
    (app as HakuApplication).graph.scope.launch {
      try {
        val graph = app.graph
        graph.io {
          when (action) {
            ExternalConsentNotifier.ACTION_ALLOW_ONCE -> externalGateway.allowOnce(id)
            ExternalConsentNotifier.ACTION_ALLOW_HOUR -> externalGateway.allowFor(id, HOUR_MS)
            else -> externalGateway.deny(id)
          }
        }
        ExternalConsentNotifier.cancel(app, id)
        graph.externalDataVersion.update { it + 1 }
      } finally {
        pending.finish()
      }
    }
  }

  private companion object {
    const val HOUR_MS = 60 * 60 * 1000L
  }
}
