package com.bbpillow.haku.network.external

/** Persisted Phone Link v1 pairing record stored on the phone. */
data class PcLinkRecord(
  val pairId: String,
  val desktopId: String,
  val desktopName: String,
  val mailbox: String,
  val rootKeyBase64Url: String,
  val createdEpochMs: Long,
)

/** Sealed Phone Link v1 envelope sent over `/phone/poll` (`p2m`) or `/phone/reply` (`m2p`). */
data class PcLinkEnvelope(
  val v: Int = 1,
  val pairId: String,
  val sessionId: String,
  val dir: String,
  val seq: Long,
  val reqId: String,
  val ct: String,
)

/**
 * 64-message sliding replay window per direction per session.
 * Callers must check [isAcceptable] BEFORE decrypting and call [commit] ONLY AFTER AES-GCM verification succeeds.
 */
class PcLinkReplayWindow(private val windowSize: Int = 64) {
  init {
    require(windowSize in 1..64) { "windowSize must be in 1..64" }
  }

  private var highSeq: Long = 0L
  private var seenMask: ULong = 0uL

  fun isAcceptable(seq: Long): Boolean {
    if (seq < 1L) return false
    if (seq > highSeq) return true
    val diff = highSeq - seq
    if (diff >= windowSize) return false
    val bit = 1uL shl diff.toInt()
    return (seenMask and bit) == 0uL
  }

  fun commit(seq: Long) {
    require(isAcceptable(seq)) { "Sequence $seq is not acceptable" }
    if (seq > highSeq) {
      val shift = seq - highSeq
      seenMask = if (shift >= 64L) 1uL else (seenMask shl shift.toInt()) or 1uL
      highSeq = seq
    } else {
      val diff = (highSeq - seq).toInt()
      seenMask = seenMask or (1uL shl diff)
    }
  }
}

/** Shared Phone Link v1 protocol constants. */
object PcLinkConstants {
  const val DIR_P2M = "p2m"
  const val DIR_M2P = "m2p"
  const val MAX_SEQ = 2_000_000_000L
  const val DEFAULT_RELAY_BASE_URL = "https://relay.phopy.net"

  /** The AI-chat MCP gateway: phones talk to it directly, the relay is not used for AI chats. */
  const val AI_CHAT_BASE_URL = "https://hakurelay.phopy.net"
  const val AI_CHAT_MCP_URL = "$AI_CHAT_BASE_URL/mcp"
}
