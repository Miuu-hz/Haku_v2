package com.bbpillow.haku.network.external

/** Which AI chat client made a call: a canonical lowercase [id] (uuid) and the label the client gave itself (outside text). */
data class ExternalClientIdentity(val id: String, val label: String) {
  companion object {
    const val MAX_LABEL_CHARS = 40
    const val FALLBACK_LABEL = "ไม่ระบุชื่อ"
    const val MAX_CLIENTS_PER_PAIRING = 20
    private val UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    fun isCanonicalUuid(s: String): Boolean = UUID_REGEX.matches(s)

    /** The connection label shown to the user: a fixed prefix, so no client can pose as Haku Desktop. */
    fun connectionLabel(rawLabel: String?): String = "${PcLinkSlot.AI_CHAT.connectionLabel} · ${sanitizeLabel(rawLabel)}"

    /** Outside text: drops control, line-break and bidi/format characters, trims, cuts at 40 chars (never inside a surrogate pair). */
    fun sanitizeLabel(raw: String?): String {
      val kept = buildString {
        for (c in raw.orEmpty()) {
          when (c.category) {
            CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR -> Unit
            else -> append(c)
          }
        }
      }.trim()
      var end = minOf(kept.length, MAX_LABEL_CHARS)
      if (end in 1 until kept.length && kept[end - 1].isHighSurrogate() && kept[end].isLowSurrogate()) end--
      return kept.substring(0, end).trim().ifEmpty { FALLBACK_LABEL }
    }
  }
}

/** Shows a 32-hex phone id as a UUID (8-4-4-4-12), or null when it is not 32 lowercase/uppercase hex digits. */
fun hex32AsUuid(hex: String): String? {
  if (hex.length != 32 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
  val h = hex.lowercase()
  return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}"
}

/** The connection ids that belong to [slot]: its own, plus every stored AI chat client for the cloud slot. */
fun ExternalMemoryRepository.slotConnectionIds(slot: PcLinkSlot): List<String> =
  (listOf(slot.connectionId) + connections().map { it.id }.filter { PcLinkSlot.byConnectionId(it) == slot }).distinct()

const val UNKNOWN_SOURCE_LABEL = "ไม่ทราบที่มา"

/** Which connection a log row or proposal came from: the desktop, else the stored label, else "ไม่ทราบที่มา" (never assumed to be the desktop). */
fun externalSourceLabel(connectionId: String, storedLabels: Map<String, String>): String =
  if (connectionId == PcLinkSlot.DESKTOP.connectionId) PcLinkSlot.DESKTOP.connectionLabel else storedLabels[connectionId] ?: UNKNOWN_SOURCE_LABEL
