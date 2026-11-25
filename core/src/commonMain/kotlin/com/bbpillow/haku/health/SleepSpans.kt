package com.bbpillow.haku.health

data class SleepSpan(val startMs: Long, val endMs: Long)

object SleepSpans {
  /** Minutes covered by at least one span. */
  fun minutes(spans: List<SleepSpan>): Int {
    var total = 0L
    var reached = Long.MIN_VALUE
    for (s in spans.sortedBy { it.startMs }) {
      val from = maxOf(s.startMs, reached)
      if (s.endMs > from) total += s.endMs - from
      reached = maxOf(reached, s.endMs)
    }
    return (total / 60_000L).toInt()
  }
}
