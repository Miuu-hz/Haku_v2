package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.thinking.TextEmbedder
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

private class MapEmbedder(
  private val vectors: Map<String, FloatArray>,
  override val dims: Int = 2,
  private val onEmbed: (List<String>) -> Unit = {},
) : TextEmbedder {
  val calls = mutableListOf<List<String>>()

  override suspend fun embed(texts: List<String>): List<FloatArray> {
    calls += texts
    onEmbed(texts)
    return texts.map { vectors[it] ?: floatArrayOf(1f, 0f) }
  }
}

private fun unitVecForCosine(cos: Float): FloatArray {
  val y = sqrt((1f - cos * cos).coerceAtLeast(0f))
  return floatArrayOf(cos, y)
}

class EmbeddingRouteClassifierTest {
  @Test fun builtInHas30LifeAnd35GeneralExemplars() {
    assertEquals(65, RouteExemplars.BUILT_IN.size)
    assertEquals(30, RouteExemplars.BUILT_IN.count { it.route == ChatRoute.DIARY })
    assertEquals(35, RouteExemplars.BUILT_IN.count { it.route == ChatRoute.GENERAL })
  }

  @Test fun prependsClassificationPrefixAndComputesExactTop3CosineMeanMargin() = runTest {
    val p = EmbeddingRouteClassifier.PROMPT_PREFIX
    val builtIn = listOf(
      RouteExampleRecord("l1", ChatRoute.DIARY),
      RouteExampleRecord("l2", ChatRoute.DIARY),
      RouteExampleRecord("l3", ChatRoute.DIARY),
      RouteExampleRecord("l4", ChatRoute.DIARY),
      RouteExampleRecord("g1", ChatRoute.GENERAL),
      RouteExampleRecord("g2", ChatRoute.GENERAL),
      RouteExampleRecord("g3", ChatRoute.GENERAL),
      RouteExampleRecord("g4", ChatRoute.GENERAL),
    )
    // Query vector is (1, 0), so cosine(q, unitVecForCosine(c)) == c.
    // LIFE cosines: 1.0, 0.8, 0.6, 0.0 -> top-3 mean = 0.8 (top-1 = 1.0, full mean = 0.6).
    // GENERAL cosines: 0.9, 0.6, 0.3, 0.0 -> top-3 mean = 0.6 (top-1 = 0.9, full mean = 0.45).
    val embedder = MapEmbedder(
      mapOf(
        "${p}query-x" to floatArrayOf(1f, 0f),
        "${p}l1" to unitVecForCosine(1.0f),
        "${p}l2" to unitVecForCosine(0.8f),
        "${p}l3" to unitVecForCosine(0.6f),
        "${p}l4" to unitVecForCosine(0.0f),
        "${p}g1" to unitVecForCosine(0.9f),
        "${p}g2" to unitVecForCosine(0.6f),
        "${p}g3" to unitVecForCosine(0.3f),
        "${p}g4" to unitVecForCosine(0.0f),
      ),
    )
    val classifier = EmbeddingRouteClassifier(embedder, builtIn)
    val out = classifier.classify("  query-x  ", emptyList())
    assertNotNull(out)
    assertEquals(0.8f, out.lifeScore, 1e-5f)
    assertEquals(0.6f, out.generalScore, 1e-5f)
    assertEquals(0.2f, out.margin, 1e-5f)

    val allEmbedded = embedder.calls.flatten()
    assertTrue(allEmbedded.all { it.startsWith(p) })
    assertTrue("${p}query-x" in allEmbedded)
    assertTrue("${p}l1" in allEmbedded)
    assertTrue("${p}g4" in allEmbedded)
  }

  @Test fun negativeMarginWhenGeneralScoresHigherThanLife() = runTest {
    val p = EmbeddingRouteClassifier.PROMPT_PREFIX
    val builtIn = listOf(
      RouteExampleRecord("l1", ChatRoute.DIARY),
      RouteExampleRecord("g1", ChatRoute.GENERAL),
    )
    val embedder = MapEmbedder(
      mapOf(
        "${p}q" to floatArrayOf(1f, 0f),
        "${p}l1" to unitVecForCosine(0.2f),
        "${p}g1" to unitVecForCosine(0.7f),
      ),
    )
    val out = EmbeddingRouteClassifier(embedder, builtIn).classify("q", emptyList())
    assertNotNull(out)
    assertEquals(-0.5f, out.margin, 1e-5f)
  }

  @Test fun builtInVectorsAreCachedAcrossCallsAndBatchedInChunksOf32() = runTest {
    val p = EmbeddingRouteClassifier.PROMPT_PREFIX
    val embedder = MapEmbedder(
      mapOf(
        "${p}q1" to floatArrayOf(1f, 0f),
        "${p}q2" to floatArrayOf(0f, 1f),
      ),
    )
    val classifier = EmbeddingRouteClassifier(embedder) // 65 built-in exemplars

    assertNotNull(classifier.classify("q1", emptyList()))
    // 65 exemplars in chunks of 32 (3 calls: 32 + 32 + 1) + 1 query call = 4 calls
    assertEquals(4, embedder.calls.size)
    assertEquals(32, embedder.calls[0].size)
    assertEquals(32, embedder.calls[1].size)
    assertEquals(1, embedder.calls[2].size)
    assertEquals(listOf("${p}q1"), embedder.calls[3])

    assertNotNull(classifier.classify("q2", emptyList()))
    // Only the new query is embedded on the second call
    assertEquals(5, embedder.calls.size)
    assertEquals(listOf("${p}q2"), embedder.calls[4])
  }

  @Test fun userExamplesWarmCacheOverrideBuiltInAndClearUserCache() = runTest {
    val p = EmbeddingRouteClassifier.PROMPT_PREFIX
    val builtIn = listOf(
      RouteExampleRecord("shared", ChatRoute.DIARY),
      RouteExampleRecord("other-life", ChatRoute.DIARY),
      RouteExampleRecord("other-gen", ChatRoute.GENERAL),
    )
    val embedder = MapEmbedder(
      mapOf(
        "${p}q" to floatArrayOf(1f, 0f),
        "${p}shared" to unitVecForCosine(0.9f),
        "${p}other-life" to unitVecForCosine(0.1f),
        "${p}other-gen" to unitVecForCosine(0.5f),
        "${p}user-gen" to unitVecForCosine(0.95f),
      ),
    )
    val classifier = EmbeddingRouteClassifier(embedder, builtIn)

    // Initially "shared" is LIFE (0.9, 0.1 -> mean 0.5) vs GENERAL (0.5) => margin 0.0
    val baseline = classifier.classify("q", emptyList())!!
    assertEquals(0.0f, baseline.margin, 1e-5f)

    // Warm a user example first; classify should not re-embed it
    val callsBeforeWarm = embedder.calls.size
    classifier.warmExample("  user-gen  ")
    assertEquals(callsBeforeWarm + 1, embedder.calls.size)
    assertEquals(listOf("${p}user-gen"), embedder.calls.last())

    val withUser = classifier.classify("q", listOf(RouteExampleRecord("user-gen", ChatRoute.GENERAL)))!!
    assertTrue(withUser.margin < -0.2f, "user GENERAL example should pull margin negative: ${withUser.margin}")
    assertEquals(listOf("${p}q"), embedder.calls.last(), "warmed user example must not be embedded again")

    // User example with identical trimmed text overrides built-in label
    val overridden = classifier.classify("q", listOf(RouteExampleRecord("  shared  ", ChatRoute.GENERAL)))!!
    assertEquals(0.1f, overridden.lifeScore, 1e-5f)
    assertEquals(0.7f, overridden.generalScore, 1e-5f)

    // clearUserCache drops user vectors while keeping built-in cache intact
    classifier.clearUserCache()
    embedder.calls.clear()
    classifier.classify("q", listOf(RouteExampleRecord("user-gen", ChatRoute.GENERAL)))
    val reembedded = embedder.calls.flatten()
    assertTrue("${p}user-gen" in reembedded)
    assertTrue("${p}other-life" !in reembedded)
    assertTrue("${p}other-gen" !in reembedded)
  }

  @Test fun examplesReadBeforeAClearDoNotComeBackIntoMemory() = runTest {
    val p = EmbeddingRouteClassifier.PROMPT_PREFIX
    val builtIn = listOf(RouteExampleRecord("life", ChatRoute.DIARY), RouteExampleRecord("gen", ChatRoute.GENERAL))
    val embedder = MapEmbedder(
      mapOf("${p}q" to unitVecForCosine(1f), "${p}life" to unitVecForCosine(0.5f), "${p}gen" to unitVecForCosine(0.5f), "${p}user" to unitVecForCosine(0.95f)),
    )
    val classifier = EmbeddingRouteClassifier(embedder, builtIn)
    val readAt = classifier.epoch()
    classifier.clearUserCache() // forget-everything lands between the store read and the classify call

    val stale = classifier.classify("q", listOf(RouteExampleRecord("user", ChatRoute.GENERAL)), readAt)!!
    assertEquals(0f, stale.margin, 1e-5f, "user examples read before the clear are ignored")
    classifier.warmExample("user", readAt)
    assertTrue(embedder.calls.flatten().none { it == "${p}user" }, "no stale example is embedded or cached")

    val fresh = classifier.classify("q", listOf(RouteExampleRecord("user", ChatRoute.GENERAL)), classifier.epoch())!!
    assertTrue(fresh.margin < 0f, "examples read after the clear count again")
  }

  @Test fun blankInputOrMissingRouteSetReturnsNull() = runTest {
    val embedder = MapEmbedder(emptyMap())
    val emptyLife = EmbeddingRouteClassifier(embedder, listOf(RouteExampleRecord("g1", ChatRoute.GENERAL)))
    assertNull(emptyLife.classify("q", emptyList()))
    assertNull(EmbeddingRouteClassifier(embedder).classify("   ", emptyList()))
  }

  @Test fun embedderRuntimeExceptionReturnsNullAndCancellationIsRethrown() = runTest {
    val failing = MapEmbedder(emptyMap()) { throw RuntimeException("boom") }
    val classifier = EmbeddingRouteClassifier(failing, listOf(RouteExampleRecord("l", ChatRoute.DIARY), RouteExampleRecord("g", ChatRoute.GENERAL)))
    assertNull(classifier.classify("q", emptyList()))
    classifier.warmExample("q") // does not throw

    val cancelling = MapEmbedder(emptyMap()) { throw CancellationException("cancelled") }
    val cancelClassifier = EmbeddingRouteClassifier(cancelling, listOf(RouteExampleRecord("l", ChatRoute.DIARY), RouteExampleRecord("g", ChatRoute.GENERAL)))
    assertFailsWith<CancellationException> { cancelClassifier.classify("q", emptyList()) }
    assertFailsWith<CancellationException> { cancelClassifier.warmExample("q") }
  }
}
