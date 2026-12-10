package com.bbpillow.haku.thinking

import com.bbpillow.haku.language.TokenEstimator

/** Builds a single stateless prompt for Gemini Nano, trimming oldest history exchanges first when over budget. */
object GeminiNanoPrompt {
  const val DEFAULT_MAX_PROMPT_TOKENS = 2048

  fun build(input: GenerateInput, maxPromptTokens: Int = DEFAULT_MAX_PROMPT_TOKENS): String {
    val thread = input.thread ?: return input.prompt
    var history = thread.history
    var prompt = format(thread.system, history, input.prompt)
    while (history.isNotEmpty() && TokenEstimator.estimate(prompt) > maxPromptTokens) {
      history = history.drop(1)
      prompt = format(thread.system, history, input.prompt)
    }
    return prompt
  }

  private fun format(system: String, history: List<ChatExchange>, prompt: String): String = buildString {
    val sys = system.trim()
    if (sys.isNotEmpty()) {
      appendLine(sys)
      appendLine()
    }
    for (exchange in history) {
      appendLine("ผู้ใช้: ${exchange.user.trim()}")
      appendLine("ผู้ช่วย: ${exchange.model.trim()}")
    }
    appendLine("ผู้ใช้: ${prompt.trim()}")
    append("ผู้ช่วย:")
  }
}
