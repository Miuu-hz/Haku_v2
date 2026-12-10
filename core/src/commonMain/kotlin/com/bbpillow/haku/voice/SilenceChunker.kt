package com.bbpillow.haku.voice

import kotlin.math.sqrt

/** A sample range [start, end) of a recording; [silent] means its RMS is below [SilenceChunker.SILENCE_RMS]. */
data class AudioSpan(val start: Int, val end: Int, val silent: Boolean)

/**
 * Splits a long recording into clips of at most [split]'s `maxSec`, cutting at the quietest
 * 50 ms window in the last 40% of each clip so words are not cut in half.
 *
 * Why: measured on Fold5 (2026-12-10), Gemma transcribes clips <= 12 s cut at silence with
 * CER 22.5%, versus 32.2% for fixed 28 s clips. Port of asr-eval/cut_segments.py.
 */
object SilenceChunker {
  const val SILENCE_RMS = 200.0 // on the 16-bit scale
  private const val WINDOW_SEC = 0.05
  private const val SEARCH_FROM = 0.6 // fraction of maxSec where the cut search begins

  fun split(
    samples: ShortArray,
    sampleRate: Int,
    maxSec: Double = 12.0,
    minSec: Double = 2.0,
    hardMaxSec: Double = 28.0,
  ): List<AudioSpan> {
    val n = samples.size
    if (n == 0) return emptyList()
    val maxLen = (maxSec * sampleRate).toInt()
    val minLen = (minSec * sampleRate).toInt()
    val hardMax = (hardMaxSec * sampleRate).toInt()
    val w = (WINDOW_SEC * sampleRate).toInt().coerceAtLeast(1)
    require(maxLen > w) { "maxSec too small" }

    val prefix = LongArray(n + 1) // prefix sum of x^2, O(n) windowed energy
    for (i in 0 until n) prefix[i + 1] = prefix[i] + samples[i].toLong() * samples[i]

    val cuts = ArrayList<Int>() // span boundaries (excluding 0 and n)
    var start = 0
    while (n - start > maxLen) {
      val lo = start + (SEARCH_FROM * maxLen).toInt()
      val hi = start + maxLen
      var bestCut = hi
      var bestEnergy = Long.MAX_VALUE
      // window [s, s+w) centred on cut c = s + w/2, with c in [lo, hi]
      for (c in lo..hi) {
        val s = c - w / 2
        val e = s + w
        if (s < start || e > n) continue
        val energy = prefix[e] - prefix[s]
        if (energy < bestEnergy) { bestEnergy = energy; bestCut = c }
      }
      cuts.add(bestCut)
      start = bestCut
    }

    val bounds = listOf(0) + cuts + n
    val spans = ArrayList<IntArray>()
    for (i in 0 until bounds.size - 1) spans.add(intArrayOf(bounds[i], bounds[i + 1]))
    if (spans.size >= 2) {
      val last = spans.last()
      val prev = spans[spans.size - 2]
      if (last[1] - last[0] < minLen && last[1] - prev[0] <= hardMax) {
        prev[1] = last[1]
        spans.removeAt(spans.size - 1)
      }
    }
    return spans.map { (a, b) -> AudioSpan(a, b, rms(prefix, a, b) < SILENCE_RMS) }
  }

  private fun rms(prefix: LongArray, a: Int, b: Int): Double =
    if (b <= a) 0.0 else sqrt((prefix[b] - prefix[a]).toDouble() / (b - a))
}
