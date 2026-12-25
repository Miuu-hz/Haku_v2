package com.bbpillow.haku.platform.voice

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.voice.PENDING_AUDIO_MAX_AGE_MS
import java.util.concurrent.TimeUnit

/**
 * Deletes audio of a meeting that was never transcribed, a day after recording, even if the app is not opened again.
 * No constraints: the nightly run waits for a charger. Doze may still delay it a little.
 */
class PendingAudioPurgeWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
  override fun doWork(): Result {
    val recorder = (applicationContext as HakuApplication).graph.meetingRecorder
    recorder.purgeExpiredPending()
    return if (recorder.hasPendingPcm()) Result.retry() else Result.success() // busy transcribing right now
  }

  companion object {
    private const val NAME = "pending-audio-purge"
    private const val MARGIN_MS = 5L * 60_000L // the start time is written a moment after the tap

    fun schedule(context: Context) {
      val request = OneTimeWorkRequestBuilder<PendingAudioPurgeWorker>()
        .setInitialDelay(PENDING_AUDIO_MAX_AGE_MS + MARGIN_MS, TimeUnit.MILLISECONDS)
        .build()
      runCatching { WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request) }
        .onFailure { Log.w("HakuMeeting", "purge not scheduled: ${it::class.simpleName}") }
    }
  }
}
