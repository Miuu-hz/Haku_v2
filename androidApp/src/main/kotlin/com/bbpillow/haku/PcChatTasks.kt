package com.bbpillow.haku

import com.bbpillow.haku.action.ActionProposalRecord
import com.bbpillow.haku.action.PcTaskActionHandler
import com.bbpillow.haku.action.PcTaskArgs
import com.bbpillow.haku.action.PcTaskFollow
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

  private val jobs = ConcurrentHashMap<String, Job>()

  fun handler() = PcTaskActionHandler { input ->
    if (graph.a2aTasks.startTask(input) != null) null else graph.a2aTasks.state.value.error ?: "กำลังส่งงานอื่นอยู่ ลองอีกครั้ง"
  }

  /** Call once the card [record] is DONE; [sessionId] = the chat that holds the card. */
  fun follow(record: ActionProposalRecord, sessionId: Long) {
    val clientTaskId = record.request.arguments[PcTaskArgs.KEY_CLIENT_TASK_ID] ?: return
    val taskId = graph.a2aTasks.state.value.tasks.firstOrNull { it.clientTaskId == clientTaskId }?.taskId ?: return
    graph.needNotifications.value = true
    val job = graph.scope.launch(start = CoroutineStart.LAZY) {
      val tasks = graph.a2aTasks
      val text = PcTaskFollow.await(taskId, tasks::refreshTask) { id -> if (tasks.fetchResult(id) == null) null else tasks.state.value.results[id] }
      deliver(sessionId, taskId, text)
    }
    if (jobs.putIfAbsent(taskId, job) != null) return
    job.invokeOnCompletion { jobs.remove(taskId, job) }
    job.start()
  }

  private suspend fun deliver(sessionId: Long, taskId: String, text: String) {
    // an unpair from the service thread can slip in before [follow] has registered its job, so [cancelAll] alone is not enough
    if (graph.pcConnect.state.value.pairedDesktopName == null) return
    val saved = graph.safeIo {
      // the user deleted that chat meanwhile: do not bring it back, the result is still on the A2A page
      if (chatHistory.answers(sessionId).isEmpty()) return@safeIo null
      chatHistory.append(sessionId, System.currentTimeMillis(), ChatAnswerOutput("", text, emptyList(), ChatAnswerSource.MODEL))
      chatHistory.answers(sessionId).lastOrNull() // read back for its turnId
    } ?: return
    finished.emit(PcTaskFinished(sessionId, saved))
    if (visibleSessionId != sessionId) PcTaskNotifier.show(graph.app, taskId, sessionId)
  }

  /** Forget everything / unpaired: a late result must not write a chat again. */
  fun cancelAll() {
    jobs.values.forEach { it.cancel() }
    PcTaskNotifier.cancelAll(graph.app)
  }
}
