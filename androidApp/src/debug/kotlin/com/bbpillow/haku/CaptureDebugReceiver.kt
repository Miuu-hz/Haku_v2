package com.bbpillow.haku

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.diary.DiaryComposeInput
import com.bbpillow.haku.platform.NightlyWorker
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.platform.capture.LocationWakeReceiver
import com.google.android.gms.common.internal.safeparcel.SafeParcelableSerializer
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionEvent
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import java.time.LocalDate
import java.time.ZoneId

/**
 * Debug-only capture switch (onboarding starts capture in the real app) (docs/permissions.md). Output goes to logcat tag HakuCapture.
 * adb shell am broadcast -n com.bbpillow.haku/.CaptureDebugReceiver -a com.bbpillow.haku.debug.START
 * ... -a com.bbpillow.haku.debug.STOP
 * ... -a com.bbpillow.haku.debug.DUMP  --es day 2026-10-01   (captured events of that local day; default today)
 * ... -a com.bbpillow.haku.debug.DIARY --es day 2026-10-01   (compose the rule-based diary for that day and print it)
 * ... -a com.bbpillow.haku.debug.NIGHTLY   (run NightlyWorker once now, no charging/idle constraints; logcat tag HakuNightly)
 * ... -a com.bbpillow.haku.debug.FORGET_SUMMARY --es day 2026-10-01   (drop that day's stored summary so NIGHTLY writes it again)
 * ... -a com.bbpillow.haku.debug.ARRIVE   (the "now still" wake-up Play services sends, through the real receiver; set the position first)
 * ... -a com.bbpillow.haku.debug.DEMO_SEED (two weeks of demo data, see DemoTools.kt; logs DEMO_SEED counts)
 */
class CaptureDebugReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val day = intent.getStringExtra("day") ?: LocalDate.now().toString()
    when (intent.action) {
      "com.bbpillow.haku.debug.START" -> CaptureController.start(context)
      "com.bbpillow.haku.debug.STOP" -> CaptureController.stop(context)
      "com.bbpillow.haku.debug.DUMP" -> CaptureController.runAsync(this, context) { dump(context, day) }
      "com.bbpillow.haku.debug.DIARY" -> CaptureController.runAsync(this, context) { diary(context, day) }
      "com.bbpillow.haku.debug.NIGHTLY" -> NightlyWorker.runNow(context)
      "com.bbpillow.haku.debug.FORGET_SUMMARY" -> CaptureController.runAsync(this, context) {
        Log.i(TAG, "FORGET_SUMMARY $day deleted=${(context.applicationContext as HakuApplication).graph.onCaptureThread().summaries.delete(day)}")
      }
      "com.bbpillow.haku.debug.ARRIVE" -> arrive(context)
      "com.bbpillow.haku.debug.DEMO_SEED" -> CaptureController.runAsync(this, context) { (context.applicationContext as HakuApplication).graph.seedDemo() }
    }
  }

  private fun arrive(context: Context) {
    val event = ActivityTransitionEvent(DetectedActivity.STILL, ActivityTransition.ACTIVITY_TRANSITION_ENTER, SystemClock.elapsedRealtimeNanos())
    val wake = Intent(context, LocationWakeReceiver::class.java)
    SafeParcelableSerializer.serializeToIntentExtra(ActivityTransitionResult(listOf(event)), wake, "com.google.android.location.internal.EXTRA_ACTIVITY_TRANSITION_RESULT")
    context.sendBroadcast(wake)
  }

  private fun dump(context: Context, day: String) {
    val zone = ZoneId.systemDefault()
    val date = LocalDate.parse(day)
    val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
    val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val events = CaptureEventStore(CaptureController.connection(context)).query(CaptureQueryInput(from, to))
    Log.i(TAG, "DUMP $day enabled=${CaptureController.isEnabled(context)} events=${events.size}")
    events.forEach { Log.i(TAG, "EVENT ${it.id} ${it.source} place=${it.place} end=${it.endUtcMs}") }
  }

  private fun diary(context: Context, day: String) {
    // runAsync already runs on the capture thread, where the app graph's stores live
    val composer = (context.applicationContext as HakuApplication).graph.onCaptureThread().diary
    val tz = ZoneId.systemDefault().rules.getOffset(LocalDate.parse(day).atStartOfDay()).totalSeconds / 60
    val out = composer.compose(DiaryComposeInput(day, tz))
    Log.i(TAG, "DIARY ${out.header} written=${out.written.size} existing=${out.existing} suppressed=${out.suppressed}")
    composer.readDay(day, tz).forEach { Log.i(TAG, "LINE ${it.text}") }
  }

  private companion object {
    const val TAG = CaptureController.TAG
  }
}
