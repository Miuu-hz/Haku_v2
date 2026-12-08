package com.bbpillow.haku.thinking

import com.bbpillow.haku.surface.onboarding.ActiveModel

/** Availability state of built-in Gemini Nano (Android AICore) for this process. */
enum class GeminiNanoStatus {
  UNAVAILABLE,
  DOWNLOADABLE,
  DOWNLOADING,
  AVAILABLE,
}

/** Live AICore download status and optional error passed from Android into [ModelManagerPresenter]. */
data class GeminiNanoDownloadInput(
  val status: GeminiNanoStatus,
  val fraction: Float = 0f,
  val error: String? = null,
)

enum class ChatBackendKind {
  GEMINI_NANO,
  LITERT,
  NONE,
}

data class ChatBackendInput(
  val activeModel: ActiveModel,
  val nanoStatus: GeminiNanoStatus,
  val hasInstalledGemma: Boolean,
)

data class ChatBackendOutput(
  val kind: ChatBackendKind,
  val notice: String? = null,
  val errorMessage: String? = null,
)

enum class NanoFailureKind {
  BUSY,
  BACKGROUND_USE_BLOCKED,
  QUOTA_EXCEEDED,
  UNAVAILABLE,
  REQUEST_TOO_LARGE,
  OTHER,
}

data class NanoFailureInput(
  val kind: NanoFailureKind,
  val retriesDone: Int,
  val hasFallbackGemma: Boolean,
  val retryDelayMs: Long? = null,
)

sealed interface NanoFailureAction {
  data class Retry(val delayMillis: Long) : NanoFailureAction
  data class FallbackToGemma(val notice: String) : NanoFailureAction
  data class ShowError(val message: String) : NanoFailureAction
}

/** Pure chat backend selection and Gemini Nano runtime fallback/retry rules. */
object ChatBackendPolicy {
  const val MAX_BUSY_RETRIES = 3
  val BUSY_BACKOFF_MS = listOf(500L, 1_000L, 2_000L)
  const val MAX_RETRY_DELAY_MS = 5_000L

  const val NANO_FALLBACK_NOTICE = "Gemini Nano ใช้ไม่ได้ตอนนี้ ใช้ Gemma แทน"
  const val NANO_QUOTA_ERROR =
    "Gemini Nano ใช้งานครบโควตาตอนนี้ ลองใหม่ภายหลังหรือดาวน์โหลดโมเดล Gemma ในตั้งค่า AI ในเครื่อง"
  const val NANO_BACKGROUND_ERROR =
    "Gemini Nano ใช้ได้เฉพาะตอนเปิดแอปอยู่ ลองใหม่อีกครั้ง"
  const val NANO_BUSY_ERROR =
    "Gemini Nano ไม่ว่างตอนนี้ ลองใหม่อีกครั้งหรือดาวน์โหลดโมเดล Gemma ในตั้งค่า AI ในเครื่อง"
  const val NANO_UNAVAILABLE_ERROR =
    "Gemini Nano ใช้ไม่ได้ตอนนี้ ลองตรวจสอบในตั้งค่า AI ในเครื่องหรือดาวน์โหลดโมเดล Gemma"
  const val NANO_TOO_LARGE_ERROR =
    "ข้อความยาวเกินที่ Gemini Nano รับได้ ลองถามสั้นลงหรือใช้โมเดล Gemma"
  const val NANO_GENERIC_ERROR =
    "Gemini Nano ตอบไม่ได้ตอนนี้ ลองใหม่อีกครั้งหรือดาวน์โหลดโมเดล Gemma ในตั้งค่า AI ในเครื่อง"

  /** Chooses which backend answers an interactive chat turn. */
  fun select(input: ChatBackendInput): ChatBackendOutput = when (input.activeModel) {
    ActiveModel.GeminiNano -> when {
      input.nanoStatus == GeminiNanoStatus.AVAILABLE -> ChatBackendOutput(ChatBackendKind.GEMINI_NANO)
      input.hasInstalledGemma -> ChatBackendOutput(ChatBackendKind.LITERT, notice = NANO_FALLBACK_NOTICE)
      else -> ChatBackendOutput(ChatBackendKind.NONE, errorMessage = NANO_UNAVAILABLE_ERROR)
    }
    is ActiveModel.Catalog, is ActiveModel.Imported ->
      if (input.hasInstalledGemma) ChatBackendOutput(ChatBackendKind.LITERT)
      else ChatBackendOutput(ChatBackendKind.NONE)
    ActiveModel.None -> ChatBackendOutput(ChatBackendKind.NONE)
  }

  /** Decides whether a failed Gemini Nano turn retries with backoff, falls back to Gemma, or shows a Thai error. */
  fun onNanoFailure(input: NanoFailureInput): NanoFailureAction {
    if (input.kind == NanoFailureKind.BUSY && input.retriesDone < MAX_BUSY_RETRIES) {
      val base = BUSY_BACKOFF_MS[input.retriesDone.coerceIn(0, BUSY_BACKOFF_MS.lastIndex)]
      val delayMs = input.retryDelayMs?.coerceIn(base, MAX_RETRY_DELAY_MS) ?: base
      return NanoFailureAction.Retry(delayMs)
    }
    if (input.hasFallbackGemma) {
      return NanoFailureAction.FallbackToGemma(NANO_FALLBACK_NOTICE)
    }
    val message = when (input.kind) {
      NanoFailureKind.QUOTA_EXCEEDED -> NANO_QUOTA_ERROR
      NanoFailureKind.BACKGROUND_USE_BLOCKED -> NANO_BACKGROUND_ERROR
      NanoFailureKind.BUSY -> NANO_BUSY_ERROR
      NanoFailureKind.UNAVAILABLE -> NANO_UNAVAILABLE_ERROR
      NanoFailureKind.REQUEST_TOO_LARGE -> NANO_TOO_LARGE_ERROR
      NanoFailureKind.OTHER -> NANO_GENERIC_ERROR
    }
    return NanoFailureAction.ShowError(message)
  }
}
