package com.bbpillow.haku.health

import kotlin.test.Test
import kotlin.test.assertEquals

class SleepSpansTest {
  @Test fun overlapCountsOnceAndGapsDoNotCount() {
    fun h(n: Int) = n * 3_600_000L
    assertEquals(480, SleepSpans.minutes(listOf(SleepSpan(h(0), h(8)), SleepSpan(h(0), h(8)))))
    assertEquals(420, SleepSpans.minutes(listOf(SleepSpan(h(5), h(8)), SleepSpan(h(0), h(4)), SleepSpan(h(1), h(2)))))
    assertEquals(0, SleepSpans.minutes(emptyList()))
  }
}
