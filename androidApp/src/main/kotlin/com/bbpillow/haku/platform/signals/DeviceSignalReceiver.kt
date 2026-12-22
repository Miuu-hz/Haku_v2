package com.bbpillow.haku.platform.signals

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.platform.notify.HabitReminderWorker

/**
 * Charging, screen-off and unlock (P2.5). These broadcasts cannot be declared in the manifest (Android 8+), so this receiver lives
 * only while the process does. Charging missed while the process was dead is caught up at the next wake-up
 * ([CaptureController.catchUp]); unlocks missed are simply missing.
 */
object DeviceSignalReceiver : BroadcastReceiver() {
  private var registered = false

  @Synchronized fun register(context: Context) {
    if (registered) return
    val filter = IntentFilter().apply {
      addAction(Intent.ACTION_POWER_CONNECTED)
      addAction(Intent.ACTION_POWER_DISCONNECTED)
      addAction(Intent.ACTION_USER_PRESENT)
      addAction(Intent.ACTION_SCREEN_OFF)
      addAction(Intent.ACTION_SCREEN_ON)
    }
    if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(this, filter, Context.RECEIVER_NOT_EXPORTED) else context.registerReceiver(this, filter)
    registered = true
  }

  @Synchronized fun unregister(context: Context) {
    if (!registered) return
    context.unregisterReceiver(this)
    registered = false
  }

  override fun onReceive(context: Context, intent: Intent) {
    val now = System.currentTimeMillis()
    // read now: by the time the recorder runs the user may have unlocked
    val unlocked = intent.action == Intent.ACTION_SCREEN_ON && context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false
    if (intent.action == Intent.ACTION_SCREEN_ON && !unlocked) return // a notification lighting the lock screen
    CaptureController.runAsync(this, context) { recorder ->
      when (intent.action) {
        Intent.ACTION_POWER_CONNECTED -> recorder.recordCharging(true, now)
        Intent.ACTION_POWER_DISCONNECTED -> recorder.recordCharging(false, now)
        Intent.ACTION_SCREEN_OFF -> recorder.recordScreenOff(now)
        Intent.ACTION_SCREEN_ON -> recorder.recordScreenInUse(now)
        Intent.ACTION_USER_PRESENT -> recorder.recordUnlock(now)
      }
      // "ปลดล็อก" habit cue. SCREEN_ON gets here only with no lock screen, where no USER_PRESENT follows.
      if (intent.action == Intent.ACTION_USER_PRESENT || intent.action == Intent.ACTION_SCREEN_ON) HabitReminderWorker.onUnlock(context.applicationContext)
    }
  }
}
