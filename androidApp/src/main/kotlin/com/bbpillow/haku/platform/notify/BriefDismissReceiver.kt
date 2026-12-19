package com.bbpillow.haku.platform.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.safeIo
import com.bbpillow.haku.surface.settings.BriefKind
import com.bbpillow.haku.thinking.prep.BriefMetric
import com.bbpillow.haku.thinking.prep.BriefMetricsRepository
import kotlinx.coroutines.launch

/**
 * Records [BriefMetric.DISMISSED] when the user swipes away or clears a daily brief notification.
 * Registered non-exported in `AndroidManifest.xml` and triggered via [BriefNotifier]'s `setDeleteIntent`.
 */
class BriefDismissReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val kind = parseKind(intent.getStringExtra(EXTRA_KIND)) ?: return
    val pending = goAsync()
    val app = context.applicationContext as HakuApplication
    app.graph.scope.launch {
      try {
        app.graph.safeIo { recordDismissed(briefMetrics, kind) }
      } finally {
        pending.finish()
      }
    }
  }

  internal companion object {
    const val EXTRA_KIND = "kind"

    fun parseKind(raw: String?): BriefKind? =
      BriefKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }

    fun recordDismissed(metrics: BriefMetricsRepository, kind: BriefKind?) {
      if (kind != null) metrics.increment(kind, BriefMetric.DISMISSED)
    }

    fun pendingIntent(context: Context, kind: BriefKind, requestCode: Int): PendingIntent =
      PendingIntent.getBroadcast(
        context,
        requestCode,
        Intent(context, BriefDismissReceiver::class.java)
          .setData(Uri.fromParts("haku-brief-dismiss", kind.name, null))
          .putExtra(EXTRA_KIND, kind.name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
  }
}
