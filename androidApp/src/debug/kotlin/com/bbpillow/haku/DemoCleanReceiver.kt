package com.bbpillow.haku

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.bbpillow.haku.demo.DemoClean
import kotlinx.coroutines.launch

/**
 * Takes the demo data back out of a phone that also holds real data. Counts only in the log (tag `HakuDemo`), and a dry
 * run unless `--ez confirm true`:
 * `adb shell am broadcast -n com.bbpillow.haku/.DemoCleanReceiver -a com.bbpillow.haku.debug.DEMO_CLEAN --ez confirm true`
 */
class DemoCleanReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != ACTION) return
    val dryRun = !intent.getBooleanExtra("confirm", false)
    val app = context.applicationContext as HakuApplication
    val pending = goAsync()
    app.graph.scope.launch {
      try {
        val tz = app.graph.tzOffsetMinutes
        val out = app.graph.io {
          DemoClean(events, places, memory, diary, summaries, profile).run(System.currentTimeMillis(), tz, dryRun)
        }
        Log.i(TAG, "dryRun=$dryRun $out")
      } catch (t: Throwable) {
        Log.e(TAG, "demo clean failed", t)
      } finally {
        pending.finish()
      }
    }
  }

  private companion object {
    const val ACTION = "com.bbpillow.haku.debug.DEMO_CLEAN"
    const val TAG = "HakuDemo"
  }
}
