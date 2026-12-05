package com.bbpillow.haku.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FractionalIndexTest {
  @Test fun openEndsAndMidpoints() {
    assertEquals(FractionalIndex.STEP, FractionalIndex.between(null, null))
    assertEquals(FractionalIndex.STEP * 2, FractionalIndex.after(FractionalIndex.STEP))
    assertEquals(0.0, FractionalIndex.before(FractionalIndex.STEP))
    assertEquals(1536.0, FractionalIndex.between(1024.0, 2048.0))
  }

  @Test fun fiftySequentialInsertionsBetweenNeighboursStayStrictlyOrdered() {
    val left = 1024.0
    var right = 2048.0
    val generated = mutableListOf<Double>()
    repeat(50) {
      val mid = FractionalIndex.between(left, right)
      assertTrue(mid > left && mid < right, "expected $mid strictly between $left and $right")
      generated += mid
      right = mid
    }
    assertEquals(generated.sortedDescending(), generated)
    assertEquals(50, generated.toSet().size)
  }

  @Test fun precisionExhaustionReturnsNullAndThrowsFromBetween() {
    val a = 1.0
    val b = 1.0 + 2.220446049250313e-16 // next representable Double above 1.0
    assertNull(FractionalIndex.betweenOrNull(a, b))
    assertFailsWith<IllegalStateException> {
      FractionalIndex.between(a, b)
    }
  }

  @Test fun rebalanceProducesEvenlySpacedKeys() {
    assertEquals(emptyList(), FractionalIndex.rebalance(0))
    assertEquals(
      listOf(1024.0, 2048.0, 3072.0),
      FractionalIndex.rebalance(3),
    )
  }

  @Test fun invalidBoundsRejected() {
    assertFailsWith<IllegalArgumentException> { FractionalIndex.between(10.0, 10.0) }
    assertFailsWith<IllegalArgumentException> { FractionalIndex.between(20.0, 10.0) }
    assertFailsWith<IllegalArgumentException> { FractionalIndex.between(Double.NaN, 10.0) }
    assertFailsWith<IllegalArgumentException> { FractionalIndex.after(Double.POSITIVE_INFINITY) }
    assertFailsWith<IllegalArgumentException> { FractionalIndex.rebalance(-1) }
  }
}
