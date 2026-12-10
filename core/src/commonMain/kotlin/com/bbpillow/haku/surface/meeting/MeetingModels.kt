package com.bbpillow.haku.surface.meeting

/** Lifecycle phase of an on-device meeting recording and transcription session. */
enum class MeetingPhase {
  IDLE,
  RECORDING,
  LOADING_MODEL,
  TRANSCRIBING,
  SUMMARIZING,
  SAVING,
  DONE,
  FAILED,
}

/** UI state for [MeetingRecordScreen] and the Workspace meeting status banner. */
data class MeetingRecorderUiState(
  val phase: MeetingPhase = MeetingPhase.IDLE,
  val elapsedSec: Long = 0L,
  val doneClips: Int = 0,
  val totalClips: Int = 0,
  val failedClips: Int = 0,
  val savedPageId: String? = null,
  val savedTitle: String? = null,
  val errorMessage: String? = null,
  val canRetry: Boolean = false,
  val hasPendingRecording: Boolean = false,
)

/** Formats [elapsedSec] as `MM:SS` or `H:MM:SS` without JVM-only formatting APIs. */
fun formatMeetingDuration(elapsedSec: Long): String {
  val total = elapsedSec.coerceAtLeast(0L)
  val hours = total / 3600L
  val minutes = (total % 3600L) / 60L
  val seconds = total % 60L
  val mm = minutes.toString().padStart(2, '0')
  val ss = seconds.toString().padStart(2, '0')
  return if (hours > 0L) "$hours:$mm:$ss" else "$mm:$ss"
}
