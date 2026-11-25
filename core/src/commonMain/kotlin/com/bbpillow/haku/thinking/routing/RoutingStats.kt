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

  /** Rounded to the nearest whole percent, so the three may add up to 99 or 101. */
  fun percent(layer: RoutingLayer): Int {
    val count = when (layer) {
      RoutingLayer.RULE -> rule
      RoutingLayer.EMBEDDING -> embedding
      RoutingLayer.MODEL -> model
    }
    return if (total <= 0L) 0 else ((count * 100 + total / 2) / total).toInt()
  }
}

/** Persistent counter boundary for routing-layer statistics. */
interface RoutingStatsRepository {
  fun increment(layer: RoutingLayer)
  fun counts(): RoutingCountsOutput
  fun clear()
}
