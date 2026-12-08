package com.bbpillow.haku.thinking

/** Stripped raw PCM payload and format metadata extracted from a RIFF/WAVE container. */
class WavPcmOutput(
  val pcm: ByteArray,
  val sampleRateHz: Int,
  val channelCount: Int,
  val bitsPerSample: Int,
)

/** Pure RIFF/WAVE parser that strips headers/non-data chunks and returns raw PCM bytes. */
object WavPcm {
  private const val MIN_WAV_BYTES = 44
  private const val PCM_FORMAT = 1

  fun parse(wav: ByteArray): WavPcmOutput {
    require(wav.size >= MIN_WAV_BYTES) { "WAV too short: ${wav.size} bytes" }
    require(ascii(wav, 0, 4) == "RIFF") { "Not a RIFF container" }
    require(ascii(wav, 8, 4) == "WAVE") { "Not a WAVE stream" }

    var hasFmt = false
    var audioFormat = 0
    var channelCount = 0
    var sampleRateHz = 0
    var bitsPerSample = 0
    var pcm: ByteArray? = null

    var offset = 12
    while (offset + 8 <= wav.size) {
      val id = ascii(wav, offset, 4)
      val size = u32Le(wav, offset + 4)
      val bodyStart = offset + 8
      if (id == "fmt " && size >= 16L && bodyStart + 16 <= wav.size) {
        audioFormat = u16Le(wav, bodyStart)
        channelCount = u16Le(wav, bodyStart + 2)
        val rate = u32Le(wav, bodyStart + 4)
        require(rate in 1L..Int.MAX_VALUE.toLong()) { "Invalid WAV sample rate: $rate" }
        sampleRateHz = rate.toInt()
        bitsPerSample = u16Le(wav, bodyStart + 14)
        hasFmt = true
      } else if (id == "data") {
        val end = minOf(wav.size.toLong(), bodyStart.toLong() + size).toInt()
        pcm = wav.copyOfRange(bodyStart, end)
        if (hasFmt) break
      }
      val next = bodyStart.toLong() + size + (size and 1L)
      if (next <= offset || next > wav.size) break
      offset = next.toInt()
    }

    require(hasFmt) { "Missing WAV fmt chunk" }
    require(audioFormat == PCM_FORMAT) { "Unsupported WAV format $audioFormat (expected PCM=1)" }
    require(channelCount > 0) { "Invalid WAV channel count: $channelCount" }
    require(sampleRateHz > 0) { "Invalid WAV sample rate: $sampleRateHz" }
    require(bitsPerSample > 0) { "Invalid WAV bits per sample: $bitsPerSample" }
    val rawPcm = requireNotNull(pcm) { "Missing WAV data chunk" }
    return WavPcmOutput(rawPcm, sampleRateHz, channelCount, bitsPerSample)
  }

  private fun ascii(bytes: ByteArray, offset: Int, len: Int): String =
    buildString(len) { for (i in 0 until len) append((bytes[offset + i].toInt() and 0xFF).toChar()) }

  private fun u16Le(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

  private fun u32Le(bytes: ByteArray, offset: Int): Long =
    (bytes[offset].toLong() and 0xFFL) or
      ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
      ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
      ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
}
