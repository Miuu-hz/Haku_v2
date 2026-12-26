package com.bbpillow.haku.action

import com.bbpillow.haku.network.external.A2aFileRef
import com.bbpillow.haku.network.external.A2aTaskMode
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import com.bbpillow.haku.network.external.PcSectionTurn
import kotlinx.coroutines.delay

/** `@pc` in chat: one card that shows the exact text before it goes to Claude on the user's own PC. */
object PcTaskArgs {
  const val ACTION = "pc.task"
  const val KEY_PROMPT = "prompt"
  /** Made once per card: "ลองอีกครั้ง" after a lost reply finds the task the PC already has instead of starting a second one. */
  const val KEY_CLIENT_TASK_ID = "clientTaskId"

  /** The finished PC task this one carries on from; absent = a fresh task. */
  const val KEY_CONTINUE_TASK_ID = "continueTaskId"
  const val KEY_SECTION_ID = "sectionId"
  const val KEY_FILES = "files"

  private const val SECTION_RETENTION_NOTE =
    "คอมเก็บบทสนทนาและไฟล์ของเรื่องนี้ไว้แบบเข้ารหัสไม่เกิน 30 วันเพื่อให้คุยต่อได้ ลบเรื่องนี้แล้วคอมจะลบด้วย"

  fun toRequest(
    prompt: String,
    desktopName: String,
    clientTaskId: String,
    continueTaskId: String? = null,
    sectionId: String? = null,
    files: List<A2aFileRef> = emptyList(),
    fileLines: List<String> = emptyList(),
  ): ActionRequestInput {
    val subject = if (files.isNotEmpty()) "ข้อความและไฟล์ด้านบน" else "ข้อความด้านบน"
    val baseWarning = if (continueTaskId == null) {
      "${subject}จะส่งไปให้ Claude ที่ $desktopName ไม่แนบบันทึกหรือความจำ"
    } else {
      // Claude carries the earlier turns along, so the card must say so
      "${subject}จะส่งไปให้ Claude ที่ $desktopName และ Claude ยังเห็นข้อความที่เคยส่งกับผลจากงานบนคอมก่อนหน้าในแชทนี้ " +
        "ไม่แนบบันทึกหรือความจำ กด “เรื่องใหม่” ถ้าต้องการเริ่มใหม่"
    }
    val warning = if (sectionId != null) "$baseWarning $SECTION_RETENTION_NOTE" else baseWarning
    val baseKey = if (continueTaskId == null) "$ACTION:$prompt" else "$ACTION:continue:$continueTaskId:$prompt"
    val dedupeKey = if (files.isEmpty()) baseKey else "$baseKey:files:${files.joinToString(",") { it.fileId }}"
    val detail = if (fileLines.isEmpty()) prompt else "$prompt\n\n${fileLines.joinToString("\n")}"
    return ActionRequestInput(
      action = ACTION,
      arguments = listOfNotNull(
        KEY_PROMPT to prompt,
        KEY_CLIENT_TASK_ID to clientTaskId,
        continueTaskId?.let { KEY_CONTINUE_TASK_ID to it },
        sectionId?.let { KEY_SECTION_ID to it },
        if (files.isNotEmpty()) KEY_FILES to encodeFiles(files) else null,
      ).toMap(),
      title = if (continueTaskId == null) "สั่งคอม · $desktopName" else "คุยต่อกับคอม · $desktopName",
      detail = detail,
      origin = ActionOrigin.CHAT_RULE,
      warning = warning,
      dedupeKey = dedupeKey,
    )
  }

  private fun encodeFiles(files: List<A2aFileRef>): String =
    files.joinToString("\n") { file ->
      val safeName = file.name.replace("\r\n", " ").replace('|', ' ').replace('\n', ' ').replace('\r', ' ')
      "${file.fileId}|$safeName"
    }

  internal fun decodeFiles(raw: String?): List<A2aFileRef> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.lineSequence()
      .filter { it.isNotEmpty() }
      .map { line ->
        val sep = line.indexOf('|')
        if (sep < 0) A2aFileRef("", line) else A2aFileRef(line.substring(0, sep), line.substring(sep + 1))
      }
      .toList()
  }
}

/** Always CONFIRM. [start] returns null once the PC has the task, else the Thai reason it does not. */
class PcTaskActionHandler(
  private val start: suspend (A2aTaskStartInput) -> String?,
) : ActionHandler {
  override val action = PcTaskArgs.ACTION
  override val level = PermissionLevel.CONFIRM

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val prompt = arguments[PcTaskArgs.KEY_PROMPT]?.takeIf { it.isNotBlank() }
    val clientTaskId = arguments[PcTaskArgs.KEY_CLIENT_TASK_ID]
    if (prompt == null || clientTaskId == null) return ActionResultOutput(ok = false, message = "ไม่มีข้อความสำหรับสั่งคอม")
    val input = A2aTaskStartInput(
      clientTaskId = clientTaskId,
      prompt = prompt,
      mode = A2aTaskMode.THINK,
      continueTaskId = arguments[PcTaskArgs.KEY_CONTINUE_TASK_ID],
      sectionId = arguments[PcTaskArgs.KEY_SECTION_ID]?.takeIf { it.isNotBlank() },
      files = PcTaskArgs.decodeFiles(arguments[PcTaskArgs.KEY_FILES]),
    )
    val error = start(input)
    return if (error == null) ActionResultOutput(ok = true, message = SENT_MESSAGE) else ActionResultOutput(ok = false, message = error)
  }

  companion object {
    const val SENT_MESSAGE = "ส่งให้คอมแล้ว ผลจะกลับมาในเรื่องนี้ กดหยุดได้ที่แถบด้านล่าง"
  }
}

/** Waits for a PC task and turns its end into one chat message. */
object PcTaskFollow {
  const val POLL_MS = 3_000L
  /** About 10 minutes without any answer from the PC. */
  const val MAX_MISSES = 200
  const val LOST_MESSAGE = "ติดต่อคอมไม่ได้ จึงยังไม่รู้ผลของงานนี้ เปิดหน้างานบนคอม เพื่อดูอีกครั้งเมื่อคอมกลับมาออนไลน์"

  /** What the PC answers about a task it does not have, after a restart of Haku Desktop. */
  const val UNKNOWN_CODE = "not_found"

  fun unknownToPc(taskId: String) = A2aTaskSummaryRecord(
    taskId = taskId, state = A2aTaskState.FAILED, title = "", createdAtMs = 0, errorCode = UNKNOWN_CODE,
    errorMessage = "Haku Desktop ปิดหรือเปิดใหม่ระหว่างทำ งานนี้จึงหายไป สั่งใหม่ได้เลย",
  )

  /** [refresh] null = no answer this time. [resultText] = the full text, null when it cannot be read. */
  suspend fun await(
    taskId: String,
    refresh: suspend (String) -> A2aTaskSummaryRecord?,
    resultText: suspend (String) -> String?,
  ): String {
    val task = awaitEnd(taskId, refresh) ?: return LOST_MESSAGE
    return message(task, if (task.errorCode == UNKNOWN_CODE) null else resultText(taskId))
  }

  /** The task once it has ended, or null after [MAX_MISSES] tries without an answer. */
  suspend fun awaitEnd(taskId: String, refresh: suspend (String) -> A2aTaskSummaryRecord?): A2aTaskSummaryRecord? {
    var misses = 0
    while (misses < MAX_MISSES) {
      val task = refresh(taskId)
      if (task?.state?.isTerminal == true) return task
      misses = if (task == null) misses + 1 else 0
      delay(POLL_MS)
    }
    return null
  }

  fun message(task: A2aTaskSummaryRecord, fullText: String?): String = formatMessage(
    state = task.state,
    title = task.title,
    body = (fullText ?: task.preview).trim(),
    errorMessage = task.errorMessage,
    cut = "ข้อความเต็มอยู่ที่หน้างานบนคอม".takeIf { fullText == null && task.outputChars > task.preview.length },
  )

  fun message(turn: PcSectionTurn): String = formatMessage(
    state = turn.state,
    title = turn.title,
    body = (turn.resultText ?: "").trim(),
    errorMessage = turn.errorMessage,
    cut = null,
  )

  private fun formatMessage(
    state: A2aTaskState,
    title: String,
    body: String,
    errorMessage: String?,
    cut: String?,
  ): String {
    val head = when (state) {
      A2aTaskState.DONE -> "ผลจากคอม · $title"
      A2aTaskState.STOPPED -> "งานบนคอมถูกหยุด · $title"
      else -> "งานบนคอมไม่สำเร็จ · $title"
    }
    val reason = errorMessage?.takeIf { it.isNotBlank() && state != A2aTaskState.DONE }
    return listOfNotNull("**$head**", reason, body.ifEmpty { null }, cut).joinToString("\n\n")
  }
}
