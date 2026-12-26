package com.bbpillow.haku

import com.bbpillow.haku.job.AiJobMemory
import com.bbpillow.haku.job.AiJobRecord
import com.bbpillow.haku.job.AiJobRules
import com.bbpillow.haku.job.AiJobRunner
import com.bbpillow.haku.job.AiJobState
import com.bbpillow.haku.job.AiJobSuggestion
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.platform.notify.PcTaskNotifier
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.chat.ChatTarget
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskStatus
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the chat card shows. */
class BookedJobsView(
  val suggestions: List<AiJobSuggestion>,
  val jobs: List<AiJobRecord>,
  /** Page categories a job can be allowed to read: id to name. */
  val categories: List<Pair<String, String>>,
)

/**
 * Work booked for a big AI: feeds the queue to the user's PC, and turns every result (from the PC or an AI chat) into its own
 * chat with a notification. An AI chat takes jobs through [com.bbpillow.haku.network.external.ExternalMemoryGateway].
 */
class BookedJobs(private val graph: AppGraph) {
  /** Changes whenever the queue does. */
  val version = MutableStateFlow(0)

  private val wake = Channel<Unit>(Channel.CONFLATED)
  private val started = AtomicBoolean(false)

  private val runner = AiJobRunner(
    pcOnline = { graph.pcConnect.hasActiveSession() && graph.a2aTasks.refreshTasks(silent = true) != null },
    db = { block -> graph.safeIo { block(aiJobs) }.also { version.update { it + 1 } } },
    memory = { job -> graph.safeIo { aiJobMemory.read(job.prompt, job.categoryIds)?.text } },
    start = { graph.a2aTasks.startTask(it, attachmentFromDraft = false)?.taskId },
    refresh = { graph.a2aTasks.refreshTask(it) },
    resultText = { id -> if (graph.a2aTasks.fetchResult(id) == null) null else graph.a2aTasks.state.value.results[id] },
    deliver = { job, text, taskId ->
      graph.safeIo {
        if (aiJobs.find(job.id) != null) { // cancelled or forgotten meanwhile: nothing is written
          saveResult(this, job, text, taskId)
          aiJobs.delete(job.id)
        }
      }
      version.update { it + 1 }
    },
    clock = System::currentTimeMillis,
  )

  /** Call when the app's screen starts; later calls do nothing. */
  fun start() {
    if (!started.compareAndSet(false, true)) return
    graph.scope.launch {
      while (true) {
        while (runner.runNext()) Unit
        val waiting = graph.safeIo { aiJobs.all().any { !it.pcFailed } } == true
        // ponytail: looks again every 30 s while a job waits for the PC; listen to the link instead if that costs battery
        if (waiting) withTimeoutOrNull(RETRY_MS) { wake.receive() } else wake.receive()
      }
    }
  }

  suspend fun load(): BookedJobsView? = graph.safeIo {
    val now = System.currentTimeMillis()
    val jobs = aiJobs.all()
    BookedJobsView(AiJobRules.suggest(tasks.all(), jobs, suggestionSnoozes.activeKeys(now), graph.tzOffsetMinutes), jobs, categoriesOf(pages.categories()))
  }

  /** Parents before children, a child shown as "parent / child"; picking a parent covers its children. */
  private fun categoriesOf(all: List<CategoryRecord>): List<Pair<String, String>> {
    val byId = all.associateBy { it.id }
    val named = all.map { c -> c.id to listOfNotNull(c.parentId?.let(byId::get)?.name, c.name).joinToString(" / ") { it.trim() } }
    return named.sortedBy { it.second } + AiJobMemory.UNCATEGORIZED
  }

  /** Titles of the pages that would go out if the job started now. */
  suspend fun preview(prompt: String, categoryIds: Set<String>): List<String> =
    graph.safeIo { aiJobMemory.read(prompt, categoryIds)?.titles }.orEmpty()

  /** `@job ทำงานที่จองไว้ใน Haku`: starts the queue, also what the PC failed at before. Returns the answer for the chat. */
  suspend fun runNow(): String {
    val jobs = graph.safeIo {
      aiJobs.all().filter { it.pcFailed }.forEach { aiJobs.update(it.copy(pcFailed = false)) }
      aiJobs.all()
    } ?: return "อ่านคิวไม่สำเร็จ ลองอีกครั้ง"
    if (jobs.isEmpty()) return "ยังไม่มีงานที่จองไว้ พิมพ์ @job ตามด้วยงานที่อยากให้ทำ"
    version.update { it + 1 }
    wake.trySend(Unit)
    val now = System.currentTimeMillis()
    val head = if (graph.pcConnect.hasActiveSession()) "คอมจะทำทีละงาน ผลจะมาในแชทนี้"
    else "คอมยังไม่ได้เชื่อมต่อ เปิด Haku Desktop หรือเปิดแชท AI ที่เชื่อมไว้แล้วพิมพ์ “${AiJobRules.RUN_COMMAND}”"
    return (listOf(head) + jobs.map { "- ${it.title}: ${AiJobRules.statusLabel(running = !it.isFree(now))}" }).joinToString("\n")
  }

  /** Null = booked; otherwise what to tell the user. */
  suspend fun book(prompt: String, categoryIds: Set<String>, from: AiJobSuggestion?): String? {
    val now = System.currentTimeMillis()
    val key = from?.key ?: (AiJobRules.OWN_KEY + UUID.randomUUID())
    val job = AiJobRules.newJob(UUID.randomUUID().toString(), prompt, now, from?.title, key, categoryIds)
      ?: return "ข้อความว่างหรือยาวเกิน ${AiJobRules.MAX_PROMPT_CHARS} ตัวอักษร"
    val booked = graph.safeIo {
      aiJobs.book(job).also { ok ->
        if (ok && job.ownsTask) tasks.put(TaskRecord(job.taskId!!, job.title, dueUtcMs = null, important = false, createdUtcMs = now))
      }
    } ?: return "จองไม่สำเร็จ ลองอีกครั้ง"
    if (!booked) return AiJobRules.FULL_MESSAGE
    graph.needNotifications.value = true
    version.update { it + 1 }
    wake.trySend(Unit)
    return null
  }

  /** False = the PC could not be told to stop, so it may still be working on it; its result is dropped either way. */
  suspend fun cancel(job: AiJobRecord): Boolean {
    // read again: the PC may have started it after the card was drawn
    val state = graph.safeIo {
      val current = aiJobs.find(job.id) ?: return@safeIo null // finished meanwhile: its task is ticked and stays
      aiJobs.delete(job.id)
      if (current.ownsTask) current.taskId?.let(tasks::delete)
      current.state
    }
    version.update { it + 1 }
    if (state != AiJobState.ON_PC) return true
    val task = graph.a2aTasks.state.value.tasks.firstOrNull { it.clientTaskId == job.id } ?: return false
    return task.state.isTerminal || graph.a2aTasks.stopTask(task.taskId) != null
  }

  /** "หยุด" on a running PC task: a booked one leaves the queue too, or an AI chat would pick it up again. */
  suspend fun stopPcTask(taskId: String): Boolean {
    val clientTaskId = graph.a2aTasks.state.value.tasks.firstOrNull { it.taskId == taskId }?.clientTaskId
    val job = clientTaskId?.let { id -> graph.safeIo { aiJobs.find(id) } }
    if (job != null) cancel(job)
    // the job may have left ON_PC while its task still runs there, so the task itself is stopped too
    val ended = graph.a2aTasks.state.value.tasks.firstOrNull { it.taskId == taskId }?.state?.isTerminal == true
    return ended || graph.a2aTasks.stopTask(taskId) != null
  }

  /** The user deleted the task from the to-do list: its job goes too. */
  suspend fun cancelForTask(taskId: String) {
    graph.safeIo { aiJobs.all().firstOrNull { it.taskId == taskId } }?.let { cancel(it) }
  }

  suspend fun snooze(suggestion: AiJobSuggestion) {
    graph.safeIo { suggestionSnoozes.snooze(suggestion.key, System.currentTimeMillis() + SNOOZE_MS) }
    version.update { it + 1 }
  }

  /** On the DB thread. In the main chat, like everything else. [taskId] = the PC task, null for an AI chat. */
  fun saveResult(data: AppGraph.Data, job: AiJobRecord, text: String, taskId: String? = null) {
    val now = System.currentTimeMillis()
    val sessionId = ChatHistoryStore.MAIN_SESSION_ID
    val source = if (taskId != null) ChatAnswerSource.PC else ChatAnswerSource.CHAT_AI
    data.chatHistory.append(sessionId, now, ChatAnswerOutput(ChatTarget.JOB.prefix + job.prompt, text, emptyList(), source), topicId = now)
    graph.mainChatVersion.update { it + 1 }
    // not remembered as the chat's PC thread: a job in the background must not take over what the user is discussing with the PC
    // work the user wrote for the AI is done with its result; their own task may need more than the AI's draft, so it stays open
    if (job.ownsTask) job.taskId?.let(data.tasks::find)?.let { data.tasks.put(it.copy(doneUtcMs = now, status = TaskStatus.DONE)) }
    if (graph.pcTasks.visibleSessionId != sessionId) PcTaskNotifier.show(graph.app, job.id, sessionId, "งานที่จองไว้เสร็จแล้ว")
  }

  private companion object {
    const val RETRY_MS = 30_000L
    const val SNOOZE_MS = 7L * 24 * 60 * 60_000L
  }
}
