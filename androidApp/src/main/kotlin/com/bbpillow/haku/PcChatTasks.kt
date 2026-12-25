package com.bbpillow.haku

import com.bbpillow.haku.action.ActionProposalRecord
import com.bbpillow.haku.action.PcTaskActionHandler
import com.bbpillow.haku.action.PcTaskArgs
import com.bbpillow.haku.action.PcTaskFollow
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.platform.network.A2aTaskController
import com.bbpillow.haku.platform.notify.PcTaskNotifier
import com.bbpillow.haku.skill.SkillRecord
import com.bbpillow.haku.skill.SkillSlot
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/** `@pc`: always listed, so an unpaired user learns how to connect instead of reading "ไม่พบคำสั่ง". */
internal val PC_SKILLS = listOf(
  SkillRecord(
    name = "pc",
    title = "สั่งงานคอม",
    description = "Send a task to Claude on the user's own PC",
    instructions = "",
    slots = listOf(SkillSlot(PcTaskArgs.KEY_PROMPT, "งานที่จะให้คอมทำ")),
    action = PcTaskArgs.ACTION,
    aliases = listOf("pc", "คอม"),
  ),
)

/** A PC task's end, already saved in chat [sessionId]; [answer] carries its saved turnId. */
class PcTaskFinished(val sessionId: Long, val answer: ChatAnswerOutput)

/**
 * Brings the result of a chat's PC task back into that chat: saves it, tells an open screen, and notifies when the user is
 * not looking at it.
 * ponytail: RAM only, like the A2A list; if the process dies the result is still on the PC (A2A page). Save the ids when that is not enough.
 */
class PcChatTasks(private val graph: AppGraph) {
  val finished = MutableSharedFlow<PcTaskFinished>(extraBufferCapacity = 16)
  /** The chat on screen right now, null when none is. */
  @Volatile var visibleSessionId: Long? = null

  /** Which PC task each chat can carry on. */
  val threads = PcChatThreads(graph.app)

  private class Followed(val sessionId: Long, val job: Job) {
    /** False once the chat moved on to another topic while the PC was still working. */
    @Volatile var carryOn = true
    /** True once the user deleted the chat: the result must not turn up in a new one with the same id. */
    @Volatile var dropped = false
  }

  private val jobs = ConcurrentHashMap<String, Followed>()

  /** The chat of a task being followed now, null for any other task. */
  fun sessionOf(taskId: String): Long? = jobs[taskId]?.sessionId

  /** The next `@pc` of this chat starts fresh, also when a task sent before is still running. */
  fun forgetThread(sessionId: Long, chatDeleted: Boolean = false) {
    jobs.values.filter { it.sessionId == sessionId }.forEach { it.carryOn = false; if (chatDeleted) it.dropped = true }
    threads.forgetChat(sessionId)
  }

  fun handler() = PcTaskActionHandler { input ->
    if (graph.a2aTasks.startTask(input) != null) return@PcTaskActionHandler null
    val error = graph.a2aTasks.state.value.error
    // the PC forgot it (restarted): the next @pc in that chat starts fresh
    if (error == A2aTaskController.MSG_CONTINUE_NOT_FOUND) input.continueTaskId?.let(threads::forgetTask)
    error ?: "กำลังส่งงานอื่นอยู่ ลองอีกครั้ง"
  }

  /** Call once the card [record] is DONE; [sessionId] = the chat that holds the card. */
  fun follow(record: ActionProposalRecord, sessionId: Long) {
    val clientTaskId = record.request.arguments[PcTaskArgs.KEY_CLIENT_TASK_ID] ?: return
    val taskId = graph.a2aTasks.state.value.tasks.firstOrNull { it.clientTaskId == clientTaskId }?.taskId ?: return
    graph.needNotifications.value = true
    val job = graph.scope.launch(start = CoroutineStart.LAZY) {
      val tasks = graph.a2aTasks
      var end: A2aTaskState? = null
      val text = PcTaskFollow.await(
        taskId,
        refresh = { id -> tasks.refreshTask(id)?.also { end = it.state } },
        resultText = { id -> if (tasks.fetchResult(id) == null) null else tasks.state.value.results[id] },
      )
      deliver(sessionId, taskId, text, done = end == A2aTaskState.DONE)
    }
    val followed = Followed(sessionId, job)
    if (jobs.putIfAbsent(taskId, followed) != null) return
    job.invokeOnCompletion { jobs.remove(taskId, followed) }
    job.start()
  }

  private suspend fun deliver(sessionId: Long, taskId: String, text: String, done: Boolean) {
    // an unpair from the service thread can slip in before [follow] has registered its job, so [cancelAll] alone is not enough
    if (graph.pcConnect.state.value.pairedDesktopName == null) return
    val followed = jobs[taskId]
    if (followed?.dropped == true) return
    val saved = graph.safeIo {
      // the user deleted that chat meanwhile: do not bring it back, the result is still on the A2A page
      if (chatHistory.answers(sessionId).isEmpty()) return@safeIo null
      chatHistory.append(sessionId, System.currentTimeMillis(), ChatAnswerOutput("", text, emptyList(), ChatAnswerSource.PC))
      chatHistory.answers(sessionId).lastOrNull() // read back for its turnId
    } ?: return
    // a failed, stopped or lost task keeps the earlier thread
    if (done && followed?.carryOn != false) threads.remember(sessionId, taskId)
    finished.emit(PcTaskFinished(sessionId, saved))
    if (visibleSessionId != sessionId) PcTaskNotifier.show(graph.app, taskId, sessionId)
  }

  /** Forget everything / unpaired: a late result must not write a chat again. */
  fun cancelAll() {
    jobs.values.forEach { it.job.cancel() }
    threads.clear()
    PcTaskNotifier.cancelAll(graph.app)
  }
}
