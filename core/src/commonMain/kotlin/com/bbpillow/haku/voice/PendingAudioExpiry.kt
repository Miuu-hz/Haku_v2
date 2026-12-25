package com.bbpillow.haku.voice

const val PENDING_AUDIO_MAX_AGE_MS: Long = 24L * 3_600_000L

/**
 * Pending meeting audio left behind by a failure, crash, or kill expires 24 hours after recording started.
 * Missing metadata or a start timestamp in the future falls back to [fileModifiedUtcMs].
 */
fun isPendingAudioExpired(startedUtcMs: Long?, fileModifiedUtcMs: Long, nowUtcMs: Long): Boolean {
  val anchor = if (startedUtcMs != null && startedUtcMs <= nowUtcMs) startedUtcMs else fileModifiedUtcMs
  return nowUtcMs - anchor >= PENDING_AUDIO_MAX_AGE_MS
}
