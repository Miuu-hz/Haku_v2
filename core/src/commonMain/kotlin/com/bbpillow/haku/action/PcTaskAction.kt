package com.bbpillow.haku.action

import com.bbpillow.haku.network.external.A2aTaskMode
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import kotlinx.coroutines.delay

/** `@pc` in chat: one card that shows the exact text before it goes to Claude on the user's own PC. */
object PcTaskArgs {
  const val ACTION = "pc.task"
  const val KEY_PROMPT = "prompt"
  /** Made once per card: "ลองอีกครั้ง" after a lost reply finds the task the PC already has instead of starting a second one. */
  const val KEY_CLIENT_TASK_ID = "clientTaskId"

  /** The finished PC task this one carries on from; absent = a fresh task. */
  const val KEY_CONTINUE_TASK_ID = "continueTaskId"

  fun toRequest(prompt: String, desktopName: String, clientTaskId: String, continueTaskId: String? = null) = ActionRequestInput(
    action = ACTION,
    arguments = listOfNotNull(
      KEY_PROMPT to prompt,
      KEY_CLIENT_TASK_ID to clientTaskId,
      continueTaskId?.let { KEY_CONTINUE_TASK_ID to it },
    ).toMap(),
    title = if (continueTaskId == null) "สั่งคอม · $desktopName" else "คุยต่อกับคอม · $desktopName",
    detail = prompt,
    origin = ActionOrigin.CHAT_RULE,
    warning = if (continueTaskId == null) {
      "ข้อความด้านบนจะส่งไปให้ Claude ที่ $desktopName ไม่แนบบันทึกหรือความจำ"
    } else {
      // Claude carries the earlier turns along, so the card must say so
      "ข้อความด้านบนจะส่งไปให้ Claude ที่ $desktopName และ Claude ยังเห็นข้อความที่เคยส่งกับผลจากงานบนคอมก่อนหน้าในแชทนี้ " +
        "ไม่แนบบันทึกหรือความจำ กด “เรื่องใหม่” ถ้าต้องการเริ่มใหม่"
    },
    dedupeKey = if (continueTaskId == null) "$ACTION:$prompt" else "$ACTION:continue:$continueTaskId:$prompt",
  )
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
    )
    val error = start(input)
    return if (error == null) ActionResultOutput(ok = true, message = SENT_MESSAGE) else ActionResultOutput(ok = false, message = error)
  }

  companion object {
    const val SENT_MESSAGE = "ส่งให้คอมแล้ว ผลจะกลับมาในแชทนี้ ดูความคืบหน้าหรือหยุดได้ที่หน้างานบนคอม"
  }
}

/** Waits for a PC task and turns its end into one chat message. */
object PcTaskFollow {
  const val POLL_MS = 3_000L
  /** About 10 minutes without any answer from the PC. */
  const val MAX_MISSES = 200
  const val LOST_MESSAGE = "ติดต่อคอมไม่ได้ จึงยังไม่รู้ผลของงานนี้ เปิดหน้างานบนคอม เพื่อดูอีกครั้งเมื่อคอมกลับมาออนไลน์"

  /** [refresh] null = no answer this time. [resultText] = the full text, null when it cannot be read. */
  suspend fun await(
    taskId: String,
    refresh: suspend (String) -> A2aTaskSummaryRecord?,
    resultText: suspend (String) -> String?,
  ): String {
    val task = awaitEnd(taskId, refresh) ?: return LOST_MESSAGE
    return message(task, resultText(taskId))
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

  internal fun message(task: A2aTaskSummaryRecord, fullText: String?): String {
    val text = (fullText ?: task.preview).trim()
    val head = when (task.state) {
      A2aTaskState.DONE -> "ผลจากคอม · ${task.title}"
      A2aTaskState.STOPPED -> "งานบนคอมถูกหยุด · ${task.title}"
      else -> "งานบนคอมไม่สำเร็จ · ${task.title}"
    }
    val reason = task.errorMessage?.takeIf { it.isNotBlank() && task.state != A2aTaskState.DONE }
    val cut = "ข้อความเต็มอยู่ที่หน้างานบนคอม".takeIf { fullText == null && task.outputChars > task.preview.length }
    return listOfNotNull("**$head**", reason, text.ifEmpty { null }, cut).joinToString("\n\n")
  }
}
