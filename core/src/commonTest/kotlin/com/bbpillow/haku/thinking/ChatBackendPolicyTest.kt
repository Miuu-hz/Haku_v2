package com.bbpillow.haku.thinking

import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.surface.onboarding.ActiveModel
import com.bbpillow.haku.surface.onboarding.ModelChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatBackendPolicyTest {
  @Test fun selectsNanoOnlyWhenActiveAndAvailable() {
    val activeAvailable = ChatBackendPolicy.select(
      ChatBackendInput(ActiveModel.GeminiNano, GeminiNanoStatus.AVAILABLE, hasInstalledGemma = true),
    )
    assertEquals(ChatBackendKind.GEMINI_NANO, activeAvailable.kind)
    assertNull(activeAvailable.notice)
    assertNull(activeAvailable.errorMessage)

    val unavailableWithGemma = ChatBackendPolicy.select(
      ChatBackendInput(ActiveModel.GeminiNano, GeminiNanoStatus.UNAVAILABLE, hasInstalledGemma = true),
    )
    assertEquals(ChatBackendKind.LITERT, unavailableWithGemma.kind)
    assertEquals(ChatBackendPolicy.NANO_FALLBACK_NOTICE, unavailableWithGemma.notice)

    val unavailableNoGemma = ChatBackendPolicy.select(
      ChatBackendInput(ActiveModel.GeminiNano, GeminiNanoStatus.UNAVAILABLE, hasInstalledGemma = false),
    )
    assertEquals(ChatBackendKind.NONE, unavailableNoGemma.kind)
    assertEquals(ChatBackendPolicy.NANO_UNAVAILABLE_ERROR, unavailableNoGemma.errorMessage)
  }

  @Test fun selectsLiteRtOrNoneForCatalogImportedAndNone() {
    assertEquals(
      ChatBackendKind.LITERT,
      ChatBackendPolicy.select(ChatBackendInput(ActiveModel.Catalog(ModelChoice.E2B), GeminiNanoStatus.AVAILABLE, true)).kind,
    )
    assertEquals(
      ChatBackendKind.NONE,
      ChatBackendPolicy.select(ChatBackendInput(ActiveModel.Catalog(ModelChoice.E2B), GeminiNanoStatus.AVAILABLE, false)).kind,
    )
    assertEquals(
      ChatBackendKind.LITERT,
      ChatBackendPolicy.select(ChatBackendInput(ActiveModel.Imported("m.litertlm"), GeminiNanoStatus.UNAVAILABLE, true)).kind,
    )
    assertEquals(
      ChatBackendKind.NONE,
      ChatBackendPolicy.select(ChatBackendInput(ActiveModel.None, GeminiNanoStatus.AVAILABLE, true)).kind,
    )
  }

  @Test fun busyRetriesUpToThreeTimesWithBackoffThenFallsBackOrErrors() {
    assertEquals(
      NanoFailureAction.Retry(500L),
      ChatBackendPolicy.onNanoFailure(NanoFailureInput(NanoFailureKind.BUSY, retriesDone = 0, hasFallbackGemma = true)),
    )
    assertEquals(
      NanoFailureAction.Retry(1_000L),
      ChatBackendPolicy.onNanoFailure(NanoFailureInput(NanoFailureKind.BUSY, retriesDone = 1, hasFallbackGemma = false)),
    )
    assertEquals(
      NanoFailureAction.Retry(2_000L),
      ChatBackendPolicy.onNanoFailure(NanoFailureInput(NanoFailureKind.BUSY, retriesDone = 2, hasFallbackGemma = true)),
    )
    assertEquals(
      NanoFailureAction.Retry(3_500L),
      ChatBackendPolicy.onNanoFailure(NanoFailureInput(NanoFailureKind.BUSY, retriesDone = 0, hasFallbackGemma = true, retryDelayMs = 3_500L)),
    )
    assertEquals(
      NanoFailureAction.FallbackToGemma(ChatBackendPolicy.NANO_FALLBACK_NOTICE),
      ChatBackendPolicy.onNanoFailure(NanoFailureInput(NanoFailureKind.BUSY, retriesDone = 3, hasFallbackGemma = true)),
    )
    assertEquals(
      NanoFailureAction.ShowError(ChatBackendPolicy.NANO_BUSY_ERROR),
      ChatBackendPolicy.onNanoFailure(NanoFailureInput(NanoFailureKind.BUSY, retriesDone = 3, hasFallbackGemma = false)),
    )
  }

  @Test fun quotaBackgroundAndUnavailableDoNotRetry() {
    val nonRetryable = listOf(
      NanoFailureKind.QUOTA_EXCEEDED to ChatBackendPolicy.NANO_QUOTA_ERROR,
      NanoFailureKind.BACKGROUND_USE_BLOCKED to ChatBackendPolicy.NANO_BACKGROUND_ERROR,
      NanoFailureKind.UNAVAILABLE to ChatBackendPolicy.NANO_UNAVAILABLE_ERROR,
      NanoFailureKind.REQUEST_TOO_LARGE to ChatBackendPolicy.NANO_TOO_LARGE_ERROR,
      NanoFailureKind.OTHER to ChatBackendPolicy.NANO_GENERIC_ERROR,
    )
    for ((kind, expectedError) in nonRetryable) {
      assertEquals(
        NanoFailureAction.FallbackToGemma(ChatBackendPolicy.NANO_FALLBACK_NOTICE),
        ChatBackendPolicy.onNanoFailure(NanoFailureInput(kind, retriesDone = 0, hasFallbackGemma = true)),
      )
      assertEquals(
        NanoFailureAction.ShowError(expectedError),
        ChatBackendPolicy.onNanoFailure(NanoFailureInput(kind, retriesDone = 0, hasFallbackGemma = false)),
      )
    }
  }

  @Test fun promptBuilderHandlesStatelessAndTrimsOldestHistoryFirst() {
    assertEquals("สวัสดี", GeminiNanoPrompt.build(GenerateInput("สวัสดี")))

    val thread = ChatThread(
      id = 1L,
      system = "คุณคือ Haku",
      history = listOf(
        ChatExchange("คำถามเก่าสุด " + "ก".repeat(80), "คำตอบเก่าสุด " + "ข".repeat(80)),
        ChatExchange("คำถามล่าสุด", "คำตอบล่าสุด"),
      ),
      turnsBefore = 2,
    )
    val full = GeminiNanoPrompt.build(GenerateInput("ถามต่อ", thread = thread), maxPromptTokens = 2048)
    assertTrue("คุณคือ Haku" in full)
    assertTrue("คำถามเก่าสุด" in full)
    assertTrue("คำถามล่าสุด" in full)
    assertTrue("ถามต่อ" in full)

    // Budget big enough for system + latest exchange + current prompt, too small for oldest exchange
    val newestOnly = GeminiNanoPrompt.build(
      GenerateInput("ถามต่อ", thread = thread.copy(history = thread.history.drop(1))),
      maxPromptTokens = 2048,
    )
    val budget = TokenEstimator.estimate(newestOnly) + 2
    val trimmed = GeminiNanoPrompt.build(GenerateInput("ถามต่อ", thread = thread), maxPromptTokens = budget)
    assertFalse("คำถามเก่าสุด" in trimmed)
    assertTrue("คำถามล่าสุด" in trimmed)
    assertTrue("ถามต่อ" in trimmed)
    assertTrue("คุณคือ Haku" in trimmed)
  }
}
