package com.bbpillow.haku.voice

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PendingAudioExpiryTest {
  private val base = 1_790_000_000_000L

  @Test
  fun expiresExactlyAtTwentyFourHoursAfterStart() {
    assertFalse(isPendingAudioExpired(startedUtcMs = base, fileModifiedUtcMs = base, nowUtcMs = base + PENDING_AUDIO_MAX_AGE_MS - 1L))
    assertTrue(isPendingAudioExpired(startedUtcMs = base, fileModifiedUtcMs = base, nowUtcMs = base + PENDING_AUDIO_MAX_AGE_MS))
  }

  @Test
  fun missingMetaFallsBackToFileModifiedTime() {
    val fileTime = base - PENDING_AUDIO_MAX_AGE_MS
    assertTrue(isPendingAudioExpired(startedUtcMs = null, fileModifiedUtcMs = fileTime, nowUtcMs = base))
    assertFalse(isPendingAudioExpired(startedUtcMs = null, fileModifiedUtcMs = fileTime + 1L, nowUtcMs = base))
  }

  @Test
  fun futureStartTimeFallsBackToFileModifiedTime() {
    val futureStart = base + 60_000L
    val oldFile = base - PENDING_AUDIO_MAX_AGE_MS
    val freshFile = base - 1_000L

    assertTrue(isPendingAudioExpired(startedUtcMs = futureStart, fileModifiedUtcMs = oldFile, nowUtcMs = base))
    assertFalse(isPendingAudioExpired(startedUtcMs = futureStart, fileModifiedUtcMs = freshFile, nowUtcMs = base))
  }

  @Test
  fun usesMetaStartTimeEvenIfFileWasTouchedLater() {
    val started = base - PENDING_AUDIO_MAX_AGE_MS - 1_000L
    val recentFileTouch = base - 60_000L
    assertTrue(isPendingAudioExpired(startedUtcMs = started, fileModifiedUtcMs = recentFileTouch, nowUtcMs = base))
  }
}
