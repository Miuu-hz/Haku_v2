package com.bbpillow.haku.job

import com.bbpillow.haku.action.PcTaskFollow
import com.bbpillow.haku.network.external.A2aTaskAttachmentInput
import com.bbpillow.haku.network.external.A2aTaskMode
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord

/** Gives booked jobs to Claude on the user's PC, one at a time. What the PC cannot do goes back to the queue for an AI chat. */
class AiJobRunner(
  /** Asks the PC: a job is marked as running only when it answers. */
  private val pcOnline: suspend () -> Boolean,
  /** Runs a block against the store on its thread. */
  private val db: suspend ((AiJobRepository) -> AiJobRecord?) -> AiJobRecord?,
  /** What the job may read from memory ([AiJobMemory]), looked up at the start of the job; null = nothing. */
  private val memory: suspend (AiJobRecord) -> String?,
  /** The PC's task id, or null when it was not taken. The PC returns the same task for a clientTaskId it already has. */
  private val start: suspend (A2aTaskStartInput) -> String?,
  private val refresh: suspend (taskId: String) -> A2aTaskSummaryRecord?,
  private val resultText: suspend (taskId: String) -> String?,
  /** Saves the result as a chat and drops the job. [taskId] lets that chat carry the PC task on. */
  private val deliver: suspend (AiJobRecord, text: String, taskId: String) -> Unit,
  private val clock: () -> Long,
) {
  /** Runs the next job to its end. False = nothing to do for the PC now. Call it from one coroutine only. */
  suspend fun runNext(): Boolean {
    // this is the only place that sets ON_PC, so a job found in that state was cut off (the app was closed)
    db { jobs -> jobs.all().filter { it.state == AiJobState.ON_PC }.forEach { jobs.update(it.copy(state = AiJobState.WAITING)) }; null }
    if (!pcOnline()) return false
    val job = db { jobs ->
      AiJobRules.nextForPc(jobs.all(), clock())
        ?.copy(state = AiJobState.ON_PC, claimedBy = null, claimUntilMs = 0L)?.also(jobs::update)
    } ?: return false
    val input = A2aTaskStartInput(
      clientTaskId = job.id,
      prompt = job.prompt,
      attachment = memory(job)?.let { A2aTaskAttachmentInput("บันทึกจากหมวดที่เลือกไว้", it) },
      mode = A2aTaskMode.READ,
    )
    // no folder chosen on the PC, or a Haku Desktop that does not know READ: the job still runs, without files
    val taskId = start(input) ?: start(input.copy(mode = A2aTaskMode.THINK))
    if (taskId == null) return back(job, pcFailed = false).let { false }
    val end = PcTaskFollow.awaitEnd(taskId, refresh)
    // lost, not failed: the PC may try it again
    if (end == null || end.errorCode == PcTaskFollow.UNKNOWN_CODE) return back(job, pcFailed = false).let { false }
    val text = if (end.state == A2aTaskState.DONE) resultText(taskId)?.trim().orEmpty() else ""
    if (text.isEmpty()) back(job, pcFailed = true) else deliver(job, text, taskId)
    return true
  }

  private suspend fun back(job: AiJobRecord, pcFailed: Boolean) {
    db { jobs -> jobs.update(job.copy(state = AiJobState.WAITING, pcFailed = pcFailed)); null }
  }
}
