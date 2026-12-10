package com.bbpillow.haku.network.external

/** Shared defaults for the Wi-Fi PC-pairing MCP server and gateway project. */
object PcConnectConfig {
  const val PROJECT_ID = "all"
  const val PROJECT_NAME = "ความจำทั้งหมด"
  const val CONNECTION_ID = "pc-wifi"
  const val CONNECTION_LABEL = "Haku Desktop"
  const val DEFAULT_PORT = 8765
  const val IDLE_TIMEOUT_MS = 2 * 60 * 60 * 1000L
}

/**
 * Pure-Kotlin IPv4 validation for binding and peer filtering on local Wi-Fi networks.
 * Allows RFC1918 private ranges and IPv4 link-local (169.254.0.0/16), plus 127.0.0.0/8 only when explicitly enabled.
 */
object LanIpPolicy {
  /** Strictly parses a dotted-decimal IPv4 address (no whitespace, ports, masks, or leading zeros). */
  fun parseIpv4(host: String): ByteArray? {
    if (host.isEmpty()) return null
    val parts = host.split('.')
    if (parts.size != 4) return null
    val out = ByteArray(4)
    for (i in 0 until 4) {
      val part = parts[i]
      if (part.isEmpty() || part.length > 3) return null
      if (part.length > 1 && part[0] == '0') return null
      var value = 0
      for (ch in part) {
        if (ch !in '0'..'9') return null
        value = value * 10 + (ch - '0')
      }
      if (value > 255) return null
      out[i] = value.toByte()
    }
    return out
  }

  /** True for 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, and 169.254.0.0/16. */
  fun isPrivateLanIpv4(bytes: ByteArray): Boolean {
    if (bytes.size != 4) return false
    val b0 = bytes[0].toInt() and 0xFF
    val b1 = bytes[1].toInt() and 0xFF
    return when {
      b0 == 10 -> true
      b0 == 172 && b1 in 16..31 -> true
      b0 == 192 && b1 == 168 -> true
      b0 == 169 && b1 == 254 -> true
      else -> false
    }
  }

  /** True for 127.0.0.0/8. */
  fun isLoopbackIpv4(bytes: ByteArray): Boolean =
    bytes.size == 4 && (bytes[0].toInt() and 0xFF) == 127

  fun isValidBindIpv4(bytes: ByteArray, allowLoopback: Boolean): Boolean =
    isPrivateLanIpv4(bytes) || (allowLoopback && isLoopbackIpv4(bytes))

  fun isAllowedPeerIpv4(bytes: ByteArray, allowLoopback: Boolean): Boolean =
    isPrivateLanIpv4(bytes) || (allowLoopback && isLoopbackIpv4(bytes))
}
