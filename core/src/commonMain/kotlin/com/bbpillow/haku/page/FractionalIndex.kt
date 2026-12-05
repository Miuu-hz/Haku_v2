package com.bbpillow.haku.page

/**
 * Generates finite Double sort keys between two neighbours so block/category insertions
 * do not need to rewrite the whole list unless IEEE-754 precision is exhausted.
 */
object FractionalIndex {
  const val STEP: Double = 1024.0

  fun after(prev: Double?): Double =
    if (prev == null) {
      STEP
    } else {
      require(prev.isFinite()) { "prev sort key must be finite" }
      val next = prev + STEP
      require(next.isFinite() && next > prev) { "cannot step after $prev" }
      next
    }

  fun before(next: Double?): Double =
    if (next == null) {
      STEP
    } else {
      require(next.isFinite()) { "next sort key must be finite" }
      val prev = next - STEP
      require(prev.isFinite() && prev < next) { "cannot step before $next" }
      prev
    }

  /**
   * Returns a sort key strictly between [before] and [after], or null if IEEE-754 precision
   * cannot represent a distinct midpoint.
   */
  fun betweenOrNull(before: Double?, after: Double?): Double? = when {
    before == null && after == null -> STEP
    before == null -> {
      require(after!!.isFinite()) { "after sort key must be finite" }
      (after - STEP).takeIf { it.isFinite() && it < after }
    }
    after == null -> {
      require(before.isFinite()) { "before sort key must be finite" }
      (before + STEP).takeIf { it.isFinite() && it > before }
    }
    else -> {
      require(before.isFinite() && after.isFinite()) { "sort keys must be finite" }
      require(before < after) { "before ($before) must be < after ($after)" }
      val diff = after - before
      val mid = if (diff.isFinite()) before + diff / 2.0 else (before / 2.0) + (after / 2.0)
      mid.takeIf { it.isFinite() && it > before && it < after }
    }
  }

  /** Returns a sort key strictly between [before] and [after], throwing if precision is exhausted. */
  fun between(before: Double?, after: Double?): Double =
    betweenOrNull(before, after)
      ?: error("FractionalIndex precision exhausted between $before and $after; rebalance required")

  /** Evenly spaced keys `[STEP, 2*STEP, ...]` for rebalancing a list of [count] items. */
  fun rebalance(count: Int): List<Double> {
    require(count >= 0) { "count must be >= 0" }
    return List(count) { (it + 1) * STEP }
  }
}
