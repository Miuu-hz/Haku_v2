package com.bbpillow.haku.network.external

/** Shared defaults for the Phone Link connection and external gateway project. */
object PcConnectConfig {
  const val PROJECT_ID = "all"
  const val PROJECT_NAME = "ความจำทั้งหมด"
  const val CONNECTION_ID = "pc-wifi"
  const val CONNECTION_LABEL = "Haku Desktop"
}

/**
 * One Phone Link pairing. [DESKTOP] is Haku Desktop; [AI_CHAT] is the cloud MCP gateway (same protocol, but its calls
 * cross the internet, so the gateway only lets it use [ExternalTool.CLOUD_ALLOWED]).
 */
enum class PcLinkSlot(val connectionId: String, val connectionLabel: String, val cloud: Boolean) {
  DESKTOP(PcConnectConfig.CONNECTION_ID, PcConnectConfig.CONNECTION_LABEL, false),
  AI_CHAT("ai-chat", "แชท AI", true),
  ;

  /** Server of this slot: Haku Desktop goes through the relay, AI chats straight to the gateway. */
  val baseUrl: String get() = if (cloud) PcLinkConstants.AI_CHAT_BASE_URL else PcLinkConstants.DEFAULT_RELAY_BASE_URL

  companion object {
    /** Per-client AI-chat connections are `ai-chat:<uuid>`. */
    const val AI_CHAT_CLIENT_PREFIX = "ai-chat:"

    /**
     * The slot a connection id belongs to: exact id, or an `ai-chat:<client>` id. Fail-closed: anything that starts with
     * "ai-chat" counts as the cloud slot, so a malformed id can never be treated as a desktop.
     */
    fun byConnectionId(id: String): PcLinkSlot? = when {
      id == DESKTOP.connectionId -> DESKTOP
      id.startsWith(AI_CHAT.connectionId) -> AI_CHAT
      else -> null
    }

    fun clientConnectionId(uuid: String): String = AI_CHAT_CLIENT_PREFIX + uuid
  }
}
