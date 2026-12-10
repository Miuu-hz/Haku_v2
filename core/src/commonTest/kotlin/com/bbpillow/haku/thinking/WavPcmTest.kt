package com.bbpillow.haku.thinking

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class WavPcmTest {
  @Test fun parsesCanonical44Byte16kHzMono16BitWav() {
    val pcm = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x7F, 0x00)
    val wav = buildWav(fmtChunk(audioFormat = 1, channels = 1, sampleRate = 16_000, bitsPerSample = 16), chunk("data", pcm))
    assertEquals(44 + pcm.size, wav.size)

    val out = WavPcm.parse(wav)
    assertContentEquals(pcm, out.pcm)
    assertEquals(16_000, out.sampleRateHz)
    assertEquals(1, out.channelCount)
    assertEquals(16, out.bitsPerSample)
  }

  @Test fun skipsListAndOddSizedJunkChunksBeforeData() {
    val pcm = byteArrayOf(0x10, 0x20, 0x30, 0x40)
    val listBody = "INFO".encodeToByteArray() + chunk("ISFT", "Lavf".encodeToByteArray())
    val wav = buildWav(
      fmtChunk(audioFormat = 1, channels = 2, sampleRate = 48_000, bitsPerSample = 16),
      chunk("JUNK", byteArrayOf(0x55, 0x66, 0x77)), // odd size: must advance past 1 padding byte
      chunk("LIST", listBody),
      chunk("data", pcm),
    )

    val out = WavPcm.parse(wav)
    assertContentEquals(pcm, out.pcm)
    assertEquals(48_000, out.sampleRateHz)
    assertEquals(2, out.channelCount)
    assertEquals(16, out.bitsPerSample)
  }

  @Test fun parsesEmptyDataChunk() {
    val wav = buildWav(fmtChunk(audioFormat = 1, channels = 1, sampleRate = 16_000, bitsPerSample = 16), chunk("data", byteArrayOf()))
    val out = WavPcm.parse(wav)
    assertEquals(0, out.pcm.size)
  }

  @Test fun rejectsInvalidWavInputs() {
    assertFailsWith<IllegalArgumentException> { WavPcm.parse(ByteArray(10)) }

    val badRiff = buildWav(fmtChunk(), chunk("data", byteArrayOf(1, 2))).also { it[0] = 'X'.code.toByte() }
    assertFailsWith<IllegalArgumentException> { WavPcm.parse(badRiff) }

    val badWave = buildWav(fmtChunk(), chunk("data", byteArrayOf(1, 2))).also { it[8] = 'X'.code.toByte() }
    assertFailsWith<IllegalArgumentException> { WavPcm.parse(badWave) }

    val nonPcm = buildWav(fmtChunk(audioFormat = 3), chunk("data", byteArrayOf(1, 2)))
    assertFailsWith<IllegalArgumentException> { WavPcm.parse(nonPcm) }

    val missingData = buildWav(fmtChunk(), chunk("JUNK", byteArrayOf(1, 2, 3, 4)))
    assertFailsWith<IllegalArgumentException> { WavPcm.parse(missingData) }

    val missingFmt = buildWav(chunk("JUNK", ByteArray(16)), chunk("data", byteArrayOf(1, 2, 3, 4)))
    assertFailsWith<IllegalArgumentException> { WavPcm.parse(missingFmt) }
  }

  @Test fun modelConfigAndGenerateInputDefaultAudioFields() {
    val config = ModelConfig(modelPath = "/m.litertlm", backend = ModelBackend.Gpu)
    assertFalse(config.audio)
    val input = GenerateInput("สวัสดี")
    assertNull(input.audio)
  }

  private fun buildWav(vararg chunks: ByteArray): ByteArray {
    val bodySize = chunks.sumOf { it.size }
    val riffSize = 4 + bodySize
    val out = ByteArray(12 + bodySize)
    "RIFF".encodeToByteArray().copyInto(out, 0)
    writeU32Le(out, 4, riffSize.toLong())
    "WAVE".encodeToByteArray().copyInto(out, 8)
    var pos = 12
    for (c in chunks) {
      c.copyInto(out, pos)
      pos += c.size
    }
    return out
  }

  private fun chunk(id: String, body: ByteArray): ByteArray {
    val pad = body.size and 1
    val out = ByteArray(8 + body.size + pad)
    id.encodeToByteArray().copyInto(out, 0)
    writeU32Le(out, 4, body.size.toLong())
    body.copyInto(out, 8)
    return out
  }

  private fun fmtChunk(
    audioFormat: Int = 1,
    channels: Int = 1,
    sampleRate: Int = 16_000,
    bitsPerSample: Int = 16,
  ): ByteArray {
    val body = ByteArray(16)
    val byteRate = sampleRate * channels * (bitsPerSample / 8)
    val blockAlign = channels * (bitsPerSample / 8)
    writeU16Le(body, 0, audioFormat)
    writeU16Le(body, 2, channels)
    writeU32Le(body, 4, sampleRate.toLong())
    writeU32Le(body, 8, byteRate.toLong())
    writeU16Le(body, 12, blockAlign)
    writeU16Le(body, 14, bitsPerSample)
    return chunk("fmt ", body)
  }

  private fun writeU16Le(dst: ByteArray, offset: Int, v: Int) {
    dst[offset] = (v and 0xFF).toByte()
    dst[offset + 1] = ((v ushr 8) and 0xFF).toByte()
  }

  private fun writeU32Le(dst: ByteArray, offset: Int, v: Long) {
    dst[offset] = (v and 0xFFL).toByte()
    dst[offset + 1] = ((v ushr 8) and 0xFFL).toByte()
    dst[offset + 2] = ((v ushr 16) and 0xFFL).toByte()
    dst[offset + 3] = ((v ushr 24) and 0xFFL).toByte()
  }
}
