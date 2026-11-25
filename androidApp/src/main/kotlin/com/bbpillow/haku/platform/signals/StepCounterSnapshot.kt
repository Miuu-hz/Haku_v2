package com.bbpillow.haku.platform.signals

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One-shot reader for `Sensor.TYPE_STEP_COUNTER` (no polling service). Returns null when the sensor or permission is
 * absent or hardware batching does not deliver within [timeoutMs], avoiding bogus zero resets in the step store.
 */
object StepCounterSnapshot {
  suspend fun readOnce(context: Context, timeoutMs: Long = 3_000L): Long? {
    if (context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
      return null
    }
    val manager = context.getSystemService(SensorManager::class.java) ?: return null
    val sensor = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return null
    return withTimeoutOrNull(timeoutMs) {
      suspendCancellableCoroutine { cont ->
        val listener = object : SensorEventListener {
          override fun onSensorChanged(event: SensorEvent) {
            val steps = event.values.firstOrNull()?.toLong()
            manager.unregisterListener(this)
            if (cont.isActive) cont.resume(steps)
          }

          override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val registered = manager.registerListener(
          listener,
          sensor,
          SensorManager.SENSOR_DELAY_NORMAL,
          0,
          Handler(Looper.getMainLooper()),
        )
        // after registering, so a cancel in between still unregisters (it runs at once when already cancelled)
        cont.invokeOnCancellation { manager.unregisterListener(listener) }
        if (!registered) {
          manager.unregisterListener(listener)
          if (cont.isActive) cont.resume(null)
        }
      }
    }
  }
}
