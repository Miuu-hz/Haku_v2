package com.bbpillow.haku

import com.bbpillow.haku.action.ActionProposalRecord
import com.bbpillow.haku.action.ActionRequestInput
import com.bbpillow.haku.action.PcTaskActionHandler
import com.bbpillow.haku.action.PcTaskArgs
import com.bbpillow.haku.action.PcTaskFollow
import com.bbpillow.haku.network.external.A2aFileRef
import com.bbpillow.haku.network.external.A2aTaskJson
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskRpcOutput
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import com.bbpillow.haku.network.external.PcFilePayload
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import com.bbpillow.haku.network.external.PcSectionCursor
import com.bbpillow.haku.network.external.PcSectionTurn
import com.bbpillow.haku.platform.PcDraftFile
import com.bbpillow.haku.platform.network.A2aTaskController
import com.bbpillow.haku.platform.network.PcFileSender
import com.bbpillow.haku.platform.notify.PcTaskNotifier
import com.bbpillow.haku.skill.SkillRecord
import com.bbpillow.haku.skill.SkillSlot
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.chat.ChatSessionState
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

/**
 * What a `section.sync` reply means: true = sections, false = a Haku Desktop too old for the op (it refuses any unknown
 * request as `bad_request`), null = no usable answer this time.
 */
internal fun pcSyncSupport(reply: A2aTaskRpcOutput?): Boolean? = when {
  reply is A2aTaskRpcOutput.Sections -> true
  reply is A2aTaskRpcOutput.Error && reply.error.code == "bad_request" -> false
  else -> null
}

/** The owner stopped or refused it themselves: nothing to tell. */
internal fun pcResultNotifiable(state: A2aTaskState?): Boolean = state != A2aTaskState.STOPPED

/**
 * The result is on screen. [visibleChat] stays set while the app is folded, so it counts only together with
 * [visibleSessionId]; it is null on a page-pinned sheet.
 */
internal fun pcResultSeen(visibleSessionId: Long?, visibleChat: Pair<Long, Long>?, sessionId: Long, topicId: Long): Boolean =
  visibleSessionId == sessionId && (visibleChat == null || visibleChat.second == topicId)

/**
 * One notice per (session, topic) for everything [block] adds, also when it fails or is cancelled part way (what it saved
 * is not fetched again). None when [alive] says the pairing went meanwhile.
 */
internal inline fun <T> pcNoticeRound(alive: () -> Boolean, show: (Long, Long) -> Unit, block: (MutableSet<Pair<Long, Long>>) -> T): T {
  val due = LinkedHashSet<Pair<Long, Long>>()
  try {
    return block(due)
  } finally {
    if (alive()) due.forEach { show(it.first, it.second) }
  }
}

/** A PC task's end, already saved in chat [sessionId]; [answer] carries its saved turnId. */
class PcTaskFinished(val sessionId: Long, val topicId: Long, val answer: ChatAnswerOutput)

/**
 * Pairs each chat topic with a section on the PC. Results wait there until this phone has them, so either side may be
 * closed meanwhile; [sync] fetches what is new, saves it, tells an open screen, and notifies when the user is not looking.
 */
class PcChatTasks(private val graph: AppGraph) {
  val finished = MutableSharedFlow<PcTaskFinished>(extraBufferCapacity = 16)
  /** The chat on screen right now, null when none is. */
  @Volatile var visibleSessionId: Long? = null

  /** [ChatSessionState.threadKey] of the chat on screen: which PC conversation the next `@pc` carries on. */
  @Volatile var visibleThread: Long? = null

  /** (session, topic) of the chat on screen: which section the next `@pc` belongs to. Null on a page-pinned sheet. */
  @Volatile var visibleChat: Pair<Long, Long>? = null

  private val _draftFiles = MutableStateFlow<List<PcDraftFile>>(emptyList())
  /** Picked in the chat, not sent yet. RAM only. */
  val draftFiles = _draftFiles.asStateFlow()

  /** Files on cards, by id. Two open cards may share one, so nothing is removed on send; the oldest go past [OUTBOX_BYTES]. */
  private val outbox = LinkedHashMap<String, PcFilePayload>()
  /** Moves on when everything here is dropped (unpaired, forget everything): a sync under way must not write after that. */
  private val epoch = AtomicInteger()
  private val syncing = Mutex()

  /** Which PC task each topic (or chat without topics) can carry on. */
  val threads = PcChatThreads(graph.app)

  private val _topics = MutableStateFlow<Map<String, Long>>(emptyMap())
  /** Running tasks sent from the main chat: task id to its topic. */
  val topics = _topics.asStateFlow()

  private class Followed(val sessionId: Long, val topicId: Long, val job: Job) {
    val thread get() = if (topicId != 0L) topicId else sessionId
    /** True once the user deleted the chat or topic: the result must not turn up in a new one with the same id. */
    @Volatile var dropped = false
  }

  private val jobs = ConcurrentHashMap<String, Followed>()

  /** The chat of a task being followed now, null for any other task. */
  fun sessionOf(taskId: String): Long? = jobs[taskId]?.sessionId

  /** The user deleted this chat ([topicId] null) or one topic of it. */
  fun forgetDeleted(sessionId: Long, topicId: Long? = null) {
    jobs.values.filter { it.sessionId == sessionId && (topicId == null || it.topicId == topicId) }.forEach { it.dropped = true; threads.forgetChat(it.thread) }
    threads.forgetChat(topicId?.takeIf { it != 0L } ?: sessionId)
    if (topicId == null) PcTaskNotifier.cancelAll(graph.app, sessionId) else PcTaskNotifier.cancel(graph.app, sessionId, topicId)
    syncSoon()
  }

  /** After chats were deleted: the PC deletes its copy too; if it is away, the next sync tells it. */
  fun syncSoon() {
    graph.scope.launch { sync() }
  }

  /** Null = added, else the Thai reason. */
  fun addDraftFile(file: PcDraftFile): String? {
    val now = _draftFiles.value
    if (now.any { it.payloads.map { p -> p.fileId } == file.payloads.map { p -> p.fileId } }) return "แนบไฟล์นี้ไว้แล้ว"
    if (now.sumOf { it.payloads.size } + file.payloads.size > A2aTaskLimits.MAX_FILES) return "แนบได้ไม่เกิน ${A2aTaskLimits.MAX_FILES} ไฟล์ (หรือหน้าสแกน) ต่อครั้ง"
    _draftFiles.value = now + file
    return null
  }

  fun removeDraftFile(index: Int) = _draftFiles.update { it.filterIndexed { i, _ -> i != index } }

  /** The card for `@pc`: takes the picked files along and pairs this topic with a section. */
  suspend fun request(prompt: String, desktop: String): ActionRequestInput {
    val chat = visibleChat
    val section = chat?.let { (session, topic) -> graph.safeIo { chatHistory.ensurePcSection(session, topic, UUID.randomUUID().toString().replace("-", "")) } }
    val files = if (section == null) emptyList() else _draftFiles.value
    val payloads = files.flatMap { it.payloads }.distinctBy { it.fileId }
    synchronized(outbox) {
      payloads.forEach { outbox.remove(it.fileId); outbox[it.fileId] = it }
      while (outbox.values.sumOf { it.bytes.size } > OUTBOX_BYTES && outbox.size > payloads.size) outbox.remove(outbox.keys.first())
    }
    if (files.isNotEmpty()) _draftFiles.value = emptyList()
    return PcTaskArgs.toRequest(
      prompt, desktop, UUID.randomUUID().toString(),
      continueTaskId = visibleThread?.let(threads::taskIdFor),
      sectionId = section?.sectionId,
      files = payloads.map { A2aFileRef(it.fileId, it.name) },
      fileLines = files.map { "ไฟล์: ${it.name} · ${it.note}" },
    )
  }

  /** Null once the PC has every file, else the Thai reason. */
  private suspend fun sendFiles(input: A2aTaskStartInput): String? {
    val section = input.sectionId ?: return null
    val sender = PcFileSender(graph.a2aTasks::call)
    for (ref in input.files) {
      val file = synchronized(outbox) { outbox[ref.fileId] } ?: return "ไฟล์ที่เลือกไว้หายไปแล้ว แนบใหม่แล้วสั่งอีกครั้ง"
      sender.send(section, file)?.let { return it }
    }
    return null
  }

  fun handler() = PcTaskActionHandler { asked ->
    // an older Haku Desktop knows neither sections nor files: a plain task still works there
    val old = asked.sectionId != null && sync() == false
    if (old && asked.files.isNotEmpty()) return@PcTaskActionHandler "Haku Desktop รุ่นนี้ยังรับไฟล์ไม่ได้ อัปเดตบนคอมก่อน"
    val input = if (old) asked.copy(sectionId = null) else asked
    val unsent = sendFiles(input)
    val started = unsent == null && graph.a2aTasks.startTask(input) != null
    // deleted while this was on its way: the PC was told to forget the topic before it got this, so tell it again
    val section = input.sectionId
    if (section != null && graph.safeIo { chatHistory.hasPcSection(section) } == false) {
      // a tombstone again, so it is resent until the PC confirms; under the lock, so a sync under way cannot drop it
      if (graph.pcConnect.state.value.pairedDesktopName != null) {
        syncing.withLock { graph.safeIo { chatHistory.reforgetPcSection(section) } }
        sync()
      }
      return@PcTaskActionHandler "เรื่องนี้ถูกลบไปแล้ว"
    }
    if (unsent != null) return@PcTaskActionHandler unsent
    if (started) return@PcTaskActionHandler null
    val error = graph.a2aTasks.state.value.error
    // the PC forgot it (restarted): the next @pc in that chat starts fresh
    if (error == A2aTaskController.MSG_CONTINUE_NOT_FOUND) input.continueTaskId?.let(threads::forgetTask)
    error ?: "กำลังส่งงานอื่นอยู่ ลองอีกครั้ง"
  }

  /** Call once the card [record] is DONE; [sessionId] and [topicId] = where the card is. */
  fun follow(record: ActionProposalRecord, sessionId: Long, topicId: Long) {
    val clientTaskId = record.request.arguments[PcTaskArgs.KEY_CLIENT_TASK_ID] ?: return
    val task = graph.a2aTasks.state.value.tasks.firstOrNull { it.clientTaskId == clientTaskId } ?: return
    graph.needNotifications.value = true
    follow(task, sessionId, topicId)
  }

  private fun follow(task: A2aTaskSummaryRecord, sessionId: Long, topicId: Long) {
    val taskId = task.taskId
    val title = task.title
    val job = graph.scope.launch(start = CoroutineStart.LAZY) {
      val tasks = graph.a2aTasks
      var end: A2aTaskState? = null
      val refresh: suspend (String) -> A2aTaskSummaryRecord? = { id -> tasks.refreshTask(id)?.let { it.copy(title = it.title.ifBlank { title }) }?.also { end = it.state } }
      if (task.sectionId != null) {
        val last = PcTaskFollow.awaitEnd(taskId, refresh)
        // no answer for long: nothing is lost, the result waits on the PC for the next sync
        if (last == null || last.errorCode != PcTaskFollow.UNKNOWN_CODE) {
          repeat(SYNC_TRIES) {
            if (sync() != null) return@launch
            delay(SYNC_MS)
          }
          return@launch
        }
      }
      val text = PcTaskFollow.await(
        taskId,
        refresh = refresh,
        resultText = { id -> if (tasks.fetchResult(id) == null) null else tasks.state.value.results[id] },
      )
      deliver(sessionId, topicId, taskId, text, end)
    }
    val followed = Followed(sessionId, topicId, job)
    if (jobs.putIfAbsent(taskId, followed) != null) return
    if (sessionId == ChatHistoryStore.MAIN_SESSION_ID) _topics.update { it + (taskId to topicId) }
    job.invokeOnCompletion { jobs.remove(taskId, followed); _topics.update { it - taskId } }
    job.start()
  }

  /** Tells the user about a saved result, unless it is on screen. */
  fun notifyResult(sessionId: Long, topicId: Long, title: String? = null) {
    if (pcResultSeen(visibleSessionId, visibleChat, sessionId, topicId)) return
    if (title == null) PcTaskNotifier.show(graph.app, sessionId, topicId) else PcTaskNotifier.show(graph.app, sessionId, topicId, title)
  }

  private suspend fun deliver(sessionId: Long, topicId: Long, taskId: String, text: String, end: A2aTaskState?) {
    // an unpair from the service thread can slip in before [follow] has registered its job, so [cancelAll] alone is not enough
    if (graph.pcConnect.state.value.pairedDesktopName == null) return
    val followed = jobs[taskId]
    if (followed?.dropped == true) return
    val saved = graph.safeIo {
      // the user deleted that chat meanwhile: do not bring it back, the result is still on the A2A page
      if (chatHistory.answers(sessionId, topicId = topicId).isEmpty()) return@safeIo null
      chatHistory.append(sessionId, System.currentTimeMillis(), ChatAnswerOutput("", text, emptyList(), ChatAnswerSource.PC), topicId = topicId)
      chatHistory.answers(sessionId, topicId = topicId).lastOrNull() // read back for its turnId
    } ?: return
    // a failed, stopped or lost task keeps the earlier thread
    if (end == A2aTaskState.DONE) threads.remember(if (topicId != 0L) topicId else sessionId, taskId)
    finished.emit(PcTaskFinished(sessionId, topicId, saved))
    if (sessionId == ChatHistoryStore.MAIN_SESSION_ID) graph.mainChatVersion.update { it + 1 }
    if (pcResultNotifiable(end)) notifyResult(sessionId, topicId)
  }

  /**
   * Brings both sides level: tells the PC which topics are gone, then takes every result this phone does not have yet,
   * also of what the user asked on the PC itself. Null = the PC did not answer, false = it is too old for this.
   */
  suspend fun sync(): Boolean? = syncing.withLock {
    if (graph.pcConnect.state.value.pairedDesktopName == null) return null
    val mine = epoch.get()
    val forgotten = graph.safeIo { chatHistory.forgottenPcSections() }.orEmpty()
    if (forgotten.isNotEmpty()) {
      val reply = graph.a2aTasks.call(A2aTaskJson.encodeSectionForgetRequest(forgotten))
      if (reply is A2aTaskRpcOutput.Forgotten) graph.safeIo { chatHistory.pcSectionsForgotten(reply.sectionIds) }
    }
    // an empty list still asks: the answer tells whether this Haku Desktop knows sections at all
    val batches = (graph.safeIo { chatHistory.pcSections() } ?: return null).map { it.sectionId }.chunked(A2aTaskLimits.MAX_SECTIONS).ifEmpty { listOf(emptyList()) }
    pcNoticeRound(
      alive = { epoch.get() == mine && graph.pcConnect.state.value.pairedDesktopName != null },
      show = { session, topic -> notifyResult(session, topic) },
    ) { due ->
      for (ids in batches) syncBatch(ids.toSet(), mine, due)?.let { if (!it) return false } ?: return null
      true
    }
  }

  private suspend fun syncBatch(ids: Set<String>, mine: Int, due: MutableSet<Pair<Long, Long>>): Boolean? {
    repeat(MAX_SYNC_ROUNDS) {
      val sections = graph.safeIo { chatHistory.pcSections() }?.filter { it.sectionId in ids } ?: return null // read again: last_seq moved
      val reply = graph.a2aTasks.call(A2aTaskJson.encodeSectionSyncRequest(sections.map { PcSectionCursor(it.sectionId, it.lastSeq) })) ?: return null
      if (reply !is A2aTaskRpcOutput.Sections) return pcSyncSupport(reply)
      reply.updates.forEach { update ->
        val section = sections.firstOrNull { it.sectionId == update.sectionId } ?: return@forEach
        update.turns.forEach { if (epoch.get() == mine) take(section.sectionId, it, due) }
        // sent before this app was closed, or typed on the PC: show it running, and fetch it when it ends
        update.active.forEach { if (epoch.get() == mine && !jobs.containsKey(it.taskId)) follow(it, section.sessionId, section.topicId) }
      }
      if (!reply.more) return true
    }
    return true
  }

  private suspend fun take(sectionId: String, turn: PcSectionTurn, due: MutableSet<Pair<Long, Long>>) {
    val saved = graph.safeIo {
      chatHistory.applyPcTurn(sectionId, turn, System.currentTimeMillis())
        // noted here: a cancel right after the save must not lose the notice
        ?.also { if (pcResultNotifiable(turn.state)) due += it.sessionId to it.topicId }
    } ?: return
    if (turn.state == A2aTaskState.DONE) threads.remember(if (saved.topicId != 0L) saved.topicId else saved.sessionId, turn.taskId)
    finished.emit(PcTaskFinished(saved.sessionId, saved.topicId, saved.answer))
    if (saved.sessionId == ChatHistoryStore.MAIN_SESSION_ID) graph.mainChatVersion.update { it + 1 }
  }

  /** While the app is open: once when the PC comes online, then every [SYNC_MS] as long as a chat is on screen. */
  suspend fun keepLevel() = graph.pcConnect.state.map { it.status == PcLinkConnStatus.CONNECTED }.distinctUntilChanged().collectLatest { online ->
    if (!online) return@collectLatest
    sync()
    while (true) {
      delay(SYNC_MS)
      // no section yet = nothing the PC could have for this phone; a forget not confirmed yet is always retried
      val due = graph.safeIo { chatHistory.forgottenPcSections().isNotEmpty() || (visibleSessionId != null && chatHistory.pcSections().isNotEmpty()) }
      if (due == true) sync()
    }
  }

  /** Forget everything / unpaired: a late result must not write a chat again. */
  fun cancelAll() {
    jobs.values.forEach { it.job.cancel() }
    threads.clear()
    epoch.incrementAndGet()
    synchronized(outbox) { outbox.clear() }
    _draftFiles.value = emptyList()
    graph.scope.launch { graph.safeIo { chatHistory.clearPcSections() } }
    PcTaskNotifier.cancelAll(graph.app)
  }

  private companion object {
    const val MAX_SYNC_ROUNDS = 20
    const val SYNC_MS = 20_000L
    /** About 20 minutes for a result that is ready while the link is down; after that the next connection fetches it. */
    const val SYNC_TRIES = 60
    const val OUTBOX_BYTES = 32 * 1024 * 1024
  }
}
