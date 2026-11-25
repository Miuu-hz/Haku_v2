package com.bbpillow.haku.thinking.routing

/** Which tier of the chat router answered a user turn. */
enum class RoutingLayer {
  RULE,
  EMBEDDING,
  MODEL,
}

/**
 * Aggregate per-layer answer counts (no message text, skill names, or timestamps).
 * Percentages use largest-remainder rounding so non-empty totals always sum to 100.
 */
data class RoutingCountsOutput(
  val rule: Long = 0L,
  val embedding: Long = 0L,
  val model: Long = 0L,
) {
  val total: Long
    get() = rule + embedding + model

  fun percent(layer: RoutingLayer): Int {
    val sum = total
    if (sum <= 0L) return 0
    val counts = listOf(rule, embedding, model)
    val exact = counts.map { it.toDouble() * 100.0 / sum.toDouble() }
    val floors = exact.map { it.toInt() }.toMutableList()
    var remainder = 100 - floors.sum()
    if (remainder > 0) {
      val order = exact.indices
        .filter { counts[it] > 0L }
        .sortedByDescending { exact[it] - floors[it] }
      for (idx in order) {
        if (remainder == 0) break
        floors[idx] += 1
        remainder -= 1
      }
    }
    return floors[layer.ordinal]
  }
}

/** Persistent counter boundary for routing-layer statistics. */
interface RoutingStatsRepository {
  fun increment(layer: RoutingLayer)
  fun counts(): RoutingCountsOutput
  fun clear()
}
