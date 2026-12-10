package com.bbpillow.haku.voice

/** Mono 16-bit PCM samples. Array-aware equality so tests/callers can compare values. */
class Pcm16(val samples: ShortArray, val sampleRate: Int) {
  override fun equals(other: Any?) =
    other is Pcm16 && sampleRate == other.sampleRate && samples.contentEquals(other.samples)

  override fun hashCode() = 31 * sampleRate + samples.contentHashCode()
  override fun toString() = "Pcm16(${samples.size} samples @ $sampleRate Hz)"
}

/** Minimal RIFF/WAV reader and writer for 16 kHz 16-bit PCM (the format the ASR path uses). */
object Wav {
  const val SAMPLE_RATE = 16000

  /** Walks RIFF chunks (no fixed 44-byte header assumption). Stereo is averaged to mono. */
  fun decode(bytes: ByteArray): Pcm16 {
    require(bytes.size >= 12 && tag(bytes, 0) == "RIFF" && tag(bytes, 8) == "WAVE") { "Not a RIFF/WAVE file" }
    var pos = 12
    var format = -1
    var channels = 0
    var rate = 0
    var bits = 0
    while (pos + 8 <= bytes.size) {
      val id = tag(bytes, pos)
      val size = le32(bytes, pos + 4)
      val body = pos + 8
      if (id == "fmt ") {
        require(size >= 16 && body + 16 <= bytes.size) { "Truncated fmt chunk" }
        format = le16(bytes, body)
        channels = le16(bytes, body + 2)
        rate = le32(bytes, body + 4)
        bits = le16(bytes, body + 14)
        // WAVE_FORMAT_EXTENSIBLE (0xFFFE): real format is the first 2 bytes of the sub-format GUID.
        if (format == 0xFFFE && size >= 26 && body + 26 <= bytes.size) format = le16(bytes, body + 24)
      } else if (id == "data") {
        require(format != -1) { "data chunk before fmt chunk" }
        require(format == 1 && bits == 16) { "Unsupported WAV: format=$format bits=$bits (need PCM 16-bit)" }
        require(rate == SAMPLE_RATE) { "Unsupported sample rate $rate Hz (need $SAMPLE_RATE)" }
        require(channels in 1..2) { "Unsupported channel count $channels" }
        // Streams written with unknown length may declare a bogus/oversized data size: clamp.
        val len = if (size < 0 || body + size > bytes.size) bytes.size - body else size
        val frames = len / (2 * channels)
        val out = ShortArray(frames) { i ->
          val p = body + i * 2 * channels
          if (channels == 1) s16(bytes, p).toShort()
          else ((s16(bytes, p) + s16(bytes, p + 2)) / 2).toShort()
        }
        return Pcm16(out, rate)
      }
      pos = body + size + (size and 1) // chunks are word-aligned
      if (size < 0) break
    }
    throw IllegalArgumentException("WAV has no data chunk")
  }

  /** Mono 16-bit little-endian WAV with a 44-byte header, for samples[from, to). */
  fun encode(samples: ShortArray, sampleRate: Int, from: Int = 0, to: Int = samples.size): ByteArray {
    require(from in 0..to && to <= samples.size) { "Bad range $from..$to for ${samples.size} samples" }
    val dataLen = (to - from) * 2
    val out = ByteArray(44 + dataLen)
    fun put(p: Int, s: String) = s.forEachIndexed { i, c -> out[p + i] = c.code.toByte() }
    fun p32(p: Int, v: Int) = repeat(4) { out[p + it] = (v ushr (8 * it)).toByte() }
    fun p16(p: Int, v: Int) = repeat(2) { out[p + it] = (v ushr (8 * it)).toByte() }
    put(0, "RIFF"); p32(4, 36 + dataLen); put(8, "WAVE")
    put(12, "fmt "); p32(16, 16); p16(20, 1); p16(22, 1)
    p32(24, sampleRate); p32(28, sampleRate * 2); p16(32, 2); p16(34, 16)
    put(36, "data"); p32(40, dataLen)
    for (i in from until to) p16(44 + (i - from) * 2, samples[i].toInt())
    return out
  }

  private fun tag(b: ByteArray, p: Int) = String(CharArray(4) { (b[p + it].toInt() and 0xFF).toChar() })
  private fun le16(b: ByteArray, p: Int) = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)
  private fun le32(b: ByteArray, p: Int) = le16(b, p) or (le16(b, p + 2) shl 16)
  private fun s16(b: ByteArray, p: Int) = ((b[p].toInt() and 0xFF) or (b[p + 1].toInt() shl 8))
}
