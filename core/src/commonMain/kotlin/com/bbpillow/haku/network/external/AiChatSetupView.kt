package com.bbpillow.haku.network.external

/** One AI chat the server lists for this phone (`ai.clients`). */
data class AiChatClient(val id: String, val label: String, val createdMs: Long, val lastUsedMs: Long?)

/** A one-time connect code. Lives in memory only. [expiresAtMs] is on the phone clock (now + ttl), not the server's. */
data class AiConnectCode(val code: String, val url: String, val expiresAtMs: Long)

/** The services the "เพิ่มแชท AI" sheet offers. */
enum class AiChatService(val defaultLabel: String?) {
  CLAUDE("Claude"),
  GEMINI("Gemini"),
  OTHER(null),
  ;

  /** The label sent to the server, or null when [OTHER] has no usable name. */
  fun label(typedName: String): String? = defaultLabel ?: cleanAiChatLabel(typedName)
}

const val AI_CHAT_LABEL_MAX = 40

/** Trim, collapse spaces, drop control characters, cap at [AI_CHAT_LABEL_MAX]; null when nothing is left. */
fun cleanAiChatLabel(raw: String): String? =
  raw.filter { !it.isISOControl() || it.isWhitespace() }
    .split(' ', '\n', '\t', '\r').filter { it.isNotEmpty() }.joinToString(" ")
    .take(AI_CHAT_LABEL_MAX).trim().ifEmpty { null }

/** Countdown, expiry and "a new chat appeared" for the result view. No Android, no clock of its own. */
data class ConnectCodeView(val code: AiConnectCode, val knownClientIds: Set<String>) {
  fun remainingSec(nowMs: Long): Long = ((code.expiresAtMs - nowMs + 999L) / 1000L).coerceAtLeast(0L)

  fun isExpired(nowMs: Long): Boolean = nowMs >= code.expiresAtMs

  /** "m:ss" */
  fun countdownText(nowMs: Long): String {
    val s = remainingSec(nowMs)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
  }

  /** The first listed chat that was not there when the code was issued. */
  fun newClient(clients: List<AiChatClient>): AiChatClient? = clients.firstOrNull { it.id !in knownClientIds }
}

/** What the "เพิ่มแชท AI" sheet shows. Held by the controller (memory only) so a rotation or fold keeps the code. */
sealed interface AiChatSetupStage {
  data object Closed : AiChatSetupStage

  data object Choosing : AiChatSetupStage

  /** Turning the link on, unlocking, or asking the server. */
  data object Working : AiChatSetupStage

  data class Showing(val view: ConnectCodeView, val service: AiChatService, val label: String) : AiChatSetupStage

  data class Joined(val label: String) : AiChatSetupStage

  data class Failed(val message: String) : AiChatSetupStage
}
