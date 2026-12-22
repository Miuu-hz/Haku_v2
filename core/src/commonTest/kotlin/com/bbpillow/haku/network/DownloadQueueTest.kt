package com.bbpillow.haku.network

import com.bbpillow.haku.surface.onboarding.ModelChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadQueueTest {
  @Test fun preservesFifoOrderAndReturnsNextImmutably() {
    val q0 = DownloadQueue()
    assertTrue(q0.isEmpty)
    assertEquals(null to q0, q0.next())

    val q1 = q0
      .enqueue(ModelChoice.E2B)
      .enqueue(ModelChoice.E4B)
      .enqueue(ModelChoice.QWEN2_5_1_5B)

    assertTrue(q0.isEmpty, "original queue remains immutable")
    assertEquals(listOf(ModelChoice.E2B, ModelChoice.E4B, ModelChoice.QWEN2_5_1_5B), q1.choices)

    val (first, q2) = q1.next()
    assertEquals(QueuedDownload(ModelChoice.E2B, allowMetered = false), first)
    assertEquals(listOf(ModelChoice.E4B, ModelChoice.QWEN2_5_1_5B), q2.choices)

    val (second, q3) = q2.next()
    assertEquals(QueuedDownload(ModelChoice.E4B, allowMetered = false), second)

    val (third, q4) = q3.next()
    assertEquals(QueuedDownload(ModelChoice.QWEN2_5_1_5B, allowMetered = false), third)
    assertTrue(q4.isEmpty)

    val (empty, q5) = q4.next()
    assertNull(empty)
    assertTrue(q5.isEmpty)
  }

  @Test fun ignoresDuplicateChoiceWhilePreservingOrder() {
    val q = DownloadQueue()
      .enqueue(ModelChoice.E2B, allowMetered = false)
      .enqueue(ModelChoice.E4B, allowMetered = true)
      .enqueue(ModelChoice.E2B, allowMetered = true)

    assertEquals(listOf(ModelChoice.E2B, ModelChoice.E4B), q.choices)
    assertEquals(QueuedDownload(ModelChoice.E2B, allowMetered = false), q.entries.first())
  }

  @Test fun removeDeletesTargetAndIsNoOpWhenAbsent() {
    val q = DownloadQueue()
      .enqueue(ModelChoice.E2B)
      .enqueue(ModelChoice.E4B)
      .enqueue(ModelChoice.EMBEDDING_GEMMA_2)

    val removed = q.remove(ModelChoice.E4B)
    assertEquals(listOf(ModelChoice.E2B, ModelChoice.EMBEDDING_GEMMA_2), removed.choices)
    assertFalse(ModelChoice.E4B in removed)
    assertEquals(removed, removed.remove(ModelChoice.QWEN2_5_1_5B))
  }

  @Test fun keepsAllowMeteredFlagPerEntry() {
    val q = DownloadQueue()
      .enqueue(ModelChoice.E2B, allowMetered = true)
      .enqueue(ModelChoice.E4B, allowMetered = false)
      .enqueue(ModelChoice.EMBEDDING_GEMMA_2, allowMetered = true)

    val (first, afterFirst) = q.next()
    assertEquals(QueuedDownload(ModelChoice.E2B, allowMetered = true), first)

    val (second, afterSecond) = afterFirst.next()
    assertEquals(QueuedDownload(ModelChoice.E4B, allowMetered = false), second)

    val (third, _) = afterSecond.next()
    assertEquals(QueuedDownload(ModelChoice.EMBEDDING_GEMMA_2, allowMetered = true), third)
  }
}
