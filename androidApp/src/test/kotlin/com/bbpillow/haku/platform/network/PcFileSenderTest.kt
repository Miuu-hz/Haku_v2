package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.A2aTaskErrorOutput
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskRpcOutput
import com.bbpillow.haku.network.external.PcFileKind
import com.bbpillow.haku.network.external.PcFilePayload
import com.bbpillow.haku.network.external.PcFileState
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PcFileSenderTest {
  private val bytes = ByteArray(300_000) { (it * 31).toByte() }
  private val file = PcFilePayload(bytes.toByteString().sha256().hex(), "a.jpg", PcFileKind.IMAGE, gzip = false, bytes = bytes)
  private val section = "a".repeat(32)

  /** A PC that keeps what it got; [lose] = requests (by number) whose answer never arrives. */
  private inner class FakePc(private val lose: Set<Int> = emptySet(), private val loseBeforeWrite: Boolean = false) {
    var got = ByteArray(0)
    var requests = 0
    fun answer(json: String): A2aTaskRpcOutput? {
      requests++
      val lost = requests in lose
      if (lost && loseBeforeWrite) return null
      if ("file.chunk" in json) {
        val offset = Regex("\"offset\":(\\d+)").find(json)!!.groupValues[1].toInt()
        val data = Regex("\"data\":\"([^\"]+)\"").find(json)!!.groupValues[1].decodeBase64()!!.toByteArray()
        if (offset == got.size) got += data
      }
      return if (lost) null else A2aTaskRpcOutput.File(PcFileState(file.fileId, got.size, got.size == bytes.size))
    }
  }

  private fun send(pc: FakePc) = runBlocking { PcFileSender({ pc.answer(it) }, pauseMs = 0).send(section, file) }

  @Test
  fun sendsInPiecesOneAtATime() {
    val pc = FakePc()
    assertNull(send(pc))
    assertArrayEquals(bytes, pc.got)
    assertEquals(4, pc.requests) // begin + 3 pieces of at most 128 KiB
  }

  @Test
  fun aFileThePcAlreadyHasCostsOneRequest() {
    val pc = FakePc().also { it.got = bytes }
    assertNull(send(pc))
    assertEquals(1, pc.requests)
  }

  @Test
  fun aLostAnswerDoesNotRepeatOrSkipAPiece() {
    for (before in listOf(true, false)) {
      val pc = FakePc(lose = setOf(1, 3), loseBeforeWrite = before)
      assertNull(send(pc))
      assertArrayEquals(bytes, pc.got)
    }
  }

  @Test
  fun givesUpWhenThePcStaysAwayAndGoesOnLater() {
    val pc = FakePc(lose = (3..100).toSet(), loseBeforeWrite = true)
    assertEquals(PcFileSender.MSG_LOST, send(pc))
    val back = FakePc().also { it.got = pc.got }
    assertNull(send(back))
    assertArrayEquals(bytes, back.got)
    assertEquals(3, back.requests) // begin + the 2 pieces still missing
  }

  @Test
  fun aPcThatNeverMovesOnEnds() {
    val stuck = runBlocking { PcFileSender({ A2aTaskRpcOutput.File(PcFileState(file.fileId, 0, false)) }, pauseMs = 0).send(section, file) }
    assertEquals(PcFileSender.MSG_LOST, stuck)
  }

  @Test
  fun anErrorIsToldInThai() {
    val reply = A2aTaskRpcOutput.Error(A2aTaskErrorOutput(A2aTaskLimits.ERROR_FILE_REJECTED, "x"))
    val text = runBlocking { PcFileSender({ reply }, pauseMs = 0).send(section, file) }
    assertEquals("คอมอ่านไฟล์ “a.jpg” ไม่ได้ ลองเลือกไฟล์ใหม่", text)
  }
}
