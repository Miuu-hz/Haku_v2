package com.bbpillow.haku.page

import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef

sealed interface PageCitationTarget {
  val pageId: String

  data class Page(
    override val pageId: String,
    val charStart: Int? = null,
    val charEnd: Int? = null,
    val chunkOrdinal: Int? = null,
  ) : PageCitationTarget

  data class Attachment(
    override val pageId: String,
    val attachmentId: String,
    val charStart: Int,
    val charEnd: Int,
    val chunkOrdinal: Int,
  ) : PageCitationTarget {
    /** Opened from its page to read, not from a citation: no passage to point at. */
    val isWholeFile: Boolean get() = chunkOrdinal < 0

    companion object {
      fun wholeFile(pageId: String, attachmentId: String) = Attachment(pageId, attachmentId, 0, 0, -1)
    }
  }
}

object PageCitationRef {
  /** Encodes [target] into a `MemoryRef(MemoryLevel.PAGE, target.pageId, encodedId)` (no '|' chars). */
  fun encode(target: PageCitationTarget): MemoryRef {
    val encodedId = when (target) {
      is PageCitationTarget.Attachment -> {
        if (validAttachment(target.attachmentId, target.charStart, target.charEnd, target.chunkOrdinal)) {
          "att:${target.attachmentId}:${target.charStart}:${target.charEnd}:${target.chunkOrdinal}"
        } else {
          ""
        }
      }
      is PageCitationTarget.Page -> {
        val start = target.charStart
        val end = target.charEnd
        val ord = target.chunkOrdinal
        if (start != null && end != null && ord != null && start >= 0 && end >= start && ord >= 0) {
          "body:$start:$end:$ord"
        } else {
          ""
        }
      }
    }
    return MemoryRef(MemoryLevel.PAGE, target.pageId, encodedId)
  }

  /** Decodes a `MemoryLevel.PAGE` ref; returns null for non-PAGE levels. Legacy/blank/malformed `id` -> `Page(ref.group)`. */
  fun decode(ref: MemoryRef): PageCitationTarget? {
    if (ref.level != MemoryLevel.PAGE) return null
    val id = ref.id
    if (id.isEmpty()) return PageCitationTarget.Page(ref.group)
    val parts = id.split(':')
    if (parts.size == 5 && parts[0] == "att") {
      val attachmentId = parts[1]
      val charStart = parts[2].toIntOrNull()
      val charEnd = parts[3].toIntOrNull()
      val chunkOrdinal = parts[4].toIntOrNull()
      if (charStart != null && charEnd != null && chunkOrdinal != null &&
        validAttachment(attachmentId, charStart, charEnd, chunkOrdinal)
      ) {
        return PageCitationTarget.Attachment(ref.group, attachmentId, charStart, charEnd, chunkOrdinal)
      }
    } else if (parts.size == 4 && parts[0] == "body") {
      val charStart = parts[1].toIntOrNull()
      val charEnd = parts[2].toIntOrNull()
      val chunkOrdinal = parts[3].toIntOrNull()
      if (charStart != null && charEnd != null && chunkOrdinal != null &&
        charStart >= 0 && charEnd >= charStart && chunkOrdinal >= 0
      ) {
        return PageCitationTarget.Page(ref.group, charStart, charEnd, chunkOrdinal)
      }
    }
    return PageCitationTarget.Page(ref.group)
  }

  private fun validAttachment(attachmentId: String, charStart: Int, charEnd: Int, chunkOrdinal: Int): Boolean =
    attachmentId.isNotBlank() && ':' !in attachmentId && '|' !in attachmentId &&
      charStart >= 0 && charEnd >= charStart && chunkOrdinal >= 0
}
