package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.thinking.LlmDefaults

/**
 * Whether Haku may choose a skill or MCP tool without an `@name`. A switch in settings, not in the chat: [GENERAL] never does,
 * [AGENT] may. An explicit `@name` and the appointment card work in both, and the gate still confirms.
 */
enum class ChatMode { GENERAL, AGENT }

object ChatModes {
  const val AGENT_NEEDS_CONTEXT = "ต้องตั้งบริบทเป็น 8K ขึ้นไปก่อน ปรับได้ในตั้งค่า AI ในเครื่อง"

  fun canPickTools(contextTokens: Int): Boolean = contextTokens >= LlmDefaults.AGENT_MIN_CONTEXT

  /** A context too small for tools keeps [ChatMode.GENERAL] whatever the switch says. */
  fun of(picksTools: Boolean, contextTokens: Int): ChatMode =
    if (picksTools && canPickTools(contextTokens)) ChatMode.AGENT else ChatMode.GENERAL

  fun picksToolsByItself(mode: ChatMode): Boolean = mode == ChatMode.AGENT
}
