package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.A2aTaskJson
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskRpcOutput
import com.bbpillow.haku.network.external.PcFilePayload
import com.bbpillow.haku.network.external.PcFileState
import kotlinx.coroutines.delay

/**
 * Sends one file to the PC piece by piece. The next piece leaves only after the PC has the one before, so the relay never
 * holds more than one, and the PC says where to go on from: a dropped connection or a second try repeats nothing.
 */
class PcFileSender(
  private val call: suspend (String) -> A2aTaskRpcOutput?,
  private val pauseMs: Long = 1_000L,
) {
  /** Null once the PC has the whole file, else the Thai reason. */
  suspend fun send(sectionId: String, file: PcFilePayload): String? {
    var at: PcFileState? = null // null = ask the PC how much it has
    var misses = 0
    while (misses < MAX_MISSES) {
      val from = at?.receivedBytes
      val request = if (from == null) {
        A2aTaskJson.encodeFileBeginRequest(sectionId, file)
      } else {
        A2aTaskJson.encodeFileChunkRequest(file.fileId, from, file.bytes, from, minOf(A2aTaskLimits.FILE_CHUNK_BYTES, file.bytes.size - from))
      }
      when (val reply = call(request)) {
        is A2aTaskRpcOutput.File -> {
          if (reply.file.complete) return null
          val moved = from == null || reply.file.receivedBytes > from
          misses = if (moved) (if (from == null) misses else 0) else misses + 1
          at = reply.file.takeIf { it.receivedBytes in 0 until file.bytes.size } ?: return MSG_BAD
        }
        null -> {
          misses++
          at = null
          delay(pauseMs * misses)
        }
        is A2aTaskRpcOutput.Error -> return when (reply.error.code) {
          A2aTaskLimits.ERROR_FILE_TOO_LARGE -> "ไฟล์ “${file.name}” ใหญ่เกินที่คอมรับได้"
          A2aTaskLimits.ERROR_FILE_REJECTED -> "คอมอ่านไฟล์ “${file.name}” ไม่ได้ ลองเลือกไฟล์ใหม่"
          else -> MSG_BAD
        }
        else -> return MSG_BAD
      }
    }
    return MSG_LOST
  }

  companion object {
    private const val MAX_MISSES = 5
    const val MSG_LOST = "ส่งไฟล์ยังไม่จบเพราะติดต่อคอมไม่ได้ กดลองอีกครั้ง จะส่งต่อจากที่ค้างไว้"
    const val MSG_BAD = "ส่งไฟล์ให้คอมไม่สำเร็จ ลองอัปเดต Haku Desktop แล้วส่งใหม่"
  }
}
