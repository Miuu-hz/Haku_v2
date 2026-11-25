package com.bbpillow.haku.thinking.routing

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RoutingStatsStoreTest {
  private val db = BundledSQLiteDriver().open(":memory:")
  private val store = RoutingStatsStore(db)

  @AfterTest
  fun close() = db.close()

  @Test
  fun startsAtZeroAndPercentIsZero() {
    val initial = store.counts()
    assertEquals(RoutingCountsOutput(0L, 0L, 0L), initial)
    assertEquals(0L, initial.total)
    assertEquals(0, initial.percent(RoutingLayer.RULE))
    assertEquals(0, initial.percent(RoutingLayer.EMBEDDING))
    assertEquals(0, initial.percent(RoutingLayer.MODEL))
  }

  @Test
  fun incrementsEachLayerIndependently() {
    store.increment(RoutingLayer.RULE)
    store.increment(RoutingLayer.RULE)
    store.increment(RoutingLayer.EMBEDDING)
    store.increment(RoutingLayer.MODEL)
    store.increment(RoutingLayer.MODEL)
    store.increment(RoutingLayer.MODEL)

    val counts = store.counts()
    assertEquals(RoutingCountsOutput(rule = 2L, embedding = 1L, model = 3L), counts)
    assertEquals(6L, counts.total)
  }

  @Test
  fun persistsAcrossReopen() {
    val file = File.createTempFile("routing-stats-", ".db")
    try {
      val first = BundledSQLiteDriver().open(file.absolutePath)
      try {
        val firstStore = RoutingStatsStore(first)
        firstStore.increment(RoutingLayer.RULE)
        firstStore.increment(RoutingLayer.EMBEDDING)
        firstStore.increment(RoutingLayer.EMBEDDING)
      } finally {
        first.close()
      }

      val second = BundledSQLiteDriver().open(file.absolutePath)
      try {
        val secondStore = RoutingStatsStore(second)
        assertEquals(RoutingCountsOutput(rule = 1L, embedding = 2L, model = 0L), secondStore.counts())
      } finally {
        second.close()
      }
    } finally {
      file.delete()
    }
  }

  @Test
  fun clearResetsAllLayersToZero() {
    store.increment(RoutingLayer.RULE)
    store.increment(RoutingLayer.EMBEDDING)
    store.increment(RoutingLayer.MODEL)

    store.clear()

    assertEquals(RoutingCountsOutput(0L, 0L, 0L), store.counts())
    assertEquals(0L, store.counts().total)
  }

  @Test
  fun percentagesRoundConsistently() {
    val empty = RoutingCountsOutput(0L, 0L, 0L)
    assertEquals(0, empty.percent(RoutingLayer.RULE))

    val single = RoutingCountsOutput(5L, 0L, 0L)
    assertEquals(100, single.percent(RoutingLayer.RULE))
    assertEquals(0, single.percent(RoutingLayer.EMBEDDING))
    assertEquals(0, single.percent(RoutingLayer.MODEL))

    val evenThree = RoutingCountsOutput(1L, 1L, 1L)
    assertEquals(
      100,
      evenThree.percent(RoutingLayer.RULE) +
        evenThree.percent(RoutingLayer.EMBEDDING) +
        evenThree.percent(RoutingLayer.MODEL),
    )

    val skewed = RoutingCountsOutput(1L, 1L, 4L)
    assertEquals(17, skewed.percent(RoutingLayer.RULE))
    assertEquals(17, skewed.percent(RoutingLayer.EMBEDDING))
    assertEquals(66, skewed.percent(RoutingLayer.MODEL))

    val oneTwoThree = RoutingCountsOutput(1L, 2L, 3L)
    assertEquals(17, oneTwoThree.percent(RoutingLayer.RULE))
    assertEquals(33, oneTwoThree.percent(RoutingLayer.EMBEDDING))
    assertEquals(50, oneTwoThree.percent(RoutingLayer.MODEL))
  }
}
