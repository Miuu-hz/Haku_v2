package com.bbpillow.haku.voice

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SilenceChunkerTest {
  private val rate = 16000

  private fun tone(sec: Double) = ShortArray((sec * rate).toInt()) { (8000 * sin(2 * PI * 440 * it / rate)).toInt().toShort() }
  private fun gap(sec: Double) = ShortArray((sec * rate).toInt())

  /** 30 s of tone with 0.3 s silences starting at 10 s and 21 s. */
  private fun speechWithGaps() = tone(10.0) + gap(0.3) + tone(10.7) + gap(0.3) + tone(8.7)

  @Test
  fun cutsLandInSilenceAndSpansAreShort() {
    val s = speechWithGaps()
    val spans = SilenceChunker.split(s, rate)
    for (sp in spans.dropLast(1)) {
      assertTrue(s.copyOfRange(sp.end - 40, sp.end + 40).all { it.toInt() == 0 }, "cut at ${sp.end} not in silence")
    }
    assertTrue(spans.all { it.end - it.start <= 12 * rate })
    assertTrue(spans.size >= 3)
  }

  @Test
  fun spansAreContiguousAndCoverFile() {
    val s = speechWithGaps()
    val spans = SilenceChunker.split(s, rate)
    assertEquals(0, spans.first().start)
    assertEquals(s.size, spans.last().end)
    spans.zipWithNext().forEach { (a, b) -> assertEquals(a.end, b.start) }
  }

  @Test
  fun shortTailMergesIntoPrevious() {
    val s = tone(11.0) + gap(0.5) + tone(1.0)
    val spans = SilenceChunker.split(s, rate, maxSec = 12.0)
    assertEquals(1, spans.size) // 12.5 s total: the cut in the gap leaves a ~1 s tail, merged (<= 28 s)
    assertEquals(s.size, spans[0].end)
  }

  @Test
  fun silentFileIsFlaggedSilent() {
    val spans = SilenceChunker.split(gap(30.0), rate)
    assertTrue(spans.isNotEmpty() && spans.all { it.silent })
  }

  @Test
  fun toneIsNotSilentAndEmptyGivesNothing() {
    assertTrue(SilenceChunker.split(tone(5.0), rate).none { it.silent })
    assertTrue(SilenceChunker.split(ShortArray(0), rate).isEmpty())
  }

  @Test
  fun wavRoundTrip() {
    val s = tone(0.1)
    val back = Wav.decode(Wav.encode(s, rate))
    assertEquals(rate, back.sampleRate)
    assertContentEquals(s, back.samples)
    assertContentEquals(s.copyOfRange(10, 50), Wav.decode(Wav.encode(s, rate, 10, 50)).samples)
  }

  @Test
  fun wavStereoIsAveraged() {
    val mono = Wav.encode(shortArrayOf(100, 200, -50, 10), rate) // pretend L/R pairs
    val b = mono.copyOf()
    b[22] = 2 // channels = 2
    val d = Wav.decode(b)
    assertContentEquals(shortArrayOf(150, -20), d.samples)
  }

  @Test
  fun wavWrongRateThrows() {
    val b = Wav.encode(tone(0.01), 44100)
    val e = assertFailsWith<IllegalArgumentException> { Wav.decode(b) }
    assertTrue(e.message!!.contains("44100"))
  }

  @Test
  fun wavSkipsExtraChunks() {
    val plain = Wav.encode(shortArrayOf(1, 2, 3), rate)
    val list = "LIST".encodeToByteArray() + byteArrayOf(4, 0, 0, 0) + "abcd".encodeToByteArray()
    val b = plain.copyOfRange(0, 36) + list + plain.copyOfRange(36, plain.size)
    assertContentEquals(shortArrayOf(1, 2, 3), Wav.decode(b).samples)
  }
}
