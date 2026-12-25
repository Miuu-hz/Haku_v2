package com.bbpillow.haku.surface.chat

/** Who the next message goes to. All of them talk in the one main chat; the prefix is the same command the user can type. */
enum class ChatTarget(val label: String, val placeholder: String, val prefix: String) {
  HAKU("Haku", "ถาม Haku…", ""),
  PC("คอมของฉัน", "สั่งงานให้คอมทำ…", "@pc "),
  JOB("จองให้ AI", "งานที่อยากจองให้ AI ทำ…", "@job "),
}

object ChatTargets {
  private val PC = Regex("""[@/](?:pc|คอม)\s+""", RegexOption.IGNORE_CASE)
  private val JOB = Regex("""[@/](?:จองงาน|จอง|job)\s+""", RegexOption.IGNORE_CASE)

  /** What to send for [text] typed with [target] picked. A command the user typed wins over the picked target. */
  fun message(target: ChatTarget, text: String): String =
    if (text.startsWith('@') || text.startsWith('/')) text else target.prefix + text

  /** The target a sent [question] went to, and its text without the command. */
  fun read(question: String): Pair<ChatTarget, String> {
    PC.matchAt(question, 0)?.let { return ChatTarget.PC to question.substring(it.range.last + 1) }
    JOB.matchAt(question, 0)?.let { return ChatTarget.JOB to question.substring(it.range.last + 1) }
    return ChatTarget.HAKU to question
  }

  /** The name over an answer: in one chat every message says who it is from. */
  fun speaker(answer: ChatAnswerOutput?): String = when {
    answer == null -> "Haku"
    answer.source == ChatAnswerSource.PC -> "คอมของคุณ"
    answer.source == ChatAnswerSource.CHAT_AI -> "แชท AI ของคุณ"
    answer.question.isBlank() -> "Haku ทักมา"
    else -> "Haku"
  }

  /** Not Haku's own words: drawn apart from Haku's violet callout. */
  fun isOutside(answer: ChatAnswerOutput?): Boolean = answer?.source == ChatAnswerSource.PC || answer?.source == ChatAnswerSource.CHAT_AI
}
