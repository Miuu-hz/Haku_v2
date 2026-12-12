package com.bbpillow.haku.network.external

/**
 * Pure-Kotlin JSON serialization for `list_items` responses.
 * Builds payloads iteratively against a character budget so returned JSON is always valid and
 * `<= maxChars` (when the empty envelope itself fits), adjusting `nextCursor`/`hasMore` to match
 * the exact entry count serialized.
 */
internal object ExternalJson {
  fun quote(s: String): String = buildString(s.length + 2) {
    append('"')
    for (ch in s) {
      when (ch) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\b' -> append("\\b")
        '\u000C' -> append("\\f")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (ch.code < 0x20) {
          append("\\u")
          append(ch.code.toString(16).padStart(4, '0'))
        } else {
          append(ch)
        }
      }
    }
    append('"')
  }

  fun quoteOrNull(s: String?): String = if (s == null) "null" else quote(s)

  fun serializeCategory(c: ExternalCategoryOutput): String = buildString {
    append("{\"key\":").append(quote(c.key))
    append(",\"group\":").append(quote(c.group))
    append(",\"name\":").append(quote(c.name))
    append(",\"parentKey\":").append(quoteOrNull(c.parentKey))
    append(",\"count\":").append(c.count)
    append(",\"lockedCount\":").append(c.lockedCount)
    append('}')
  }

  fun serializeItemHeader(item: ExternalItemHeaderOutput): String = buildString {
    append("{\"id\":").append(quote(item.id))
    append(",\"category\":").append(quote(item.category))
    append(",\"day\":").append(quote(item.day))
    append(",\"title\":").append(quote(item.title))
    append(",\"kind\":").append(quote(item.kind))
    append(",\"updatedMs\":").append(item.updatedEpochMs)
    append('}')
  }

  fun buildCategoriesResponse(
    projectId: String,
    list: ExternalCategoryListOutput,
    startOffset: Int,
    maxChars: Int,
  ): String {
    val prefix = buildString {
      append("{\"mode\":\"categories\",\"project\":").append(quote(projectId))
      append(",\"totalLockedCount\":").append(list.totalLockedCount)
      append(",\"categories\":[")
    }
    return packArray(
      prefix = prefix,
      entries = list.categories,
      sourceNextCursor = list.nextCursor,
      cursorPrefix = 'c',
      startOffset = startOffset,
      maxChars = maxChars,
      serialize = ::serializeCategory,
    )
  }

  fun buildItemsResponse(
    projectId: String,
    category: String,
    list: ExternalItemListOutput,
    startOffset: Int,
    maxChars: Int,
  ): String {
    val prefix = buildString {
      append("{\"mode\":\"items\",\"project\":").append(quote(projectId))
      append(",\"category\":").append(quote(category))
      append(",\"lockedCount\":").append(list.lockedCount)
      append(",\"items\":[")
    }
    return packArray(
      prefix = prefix,
      entries = list.items,
      sourceNextCursor = list.nextCursor,
      cursorPrefix = 'i',
      startOffset = startOffset,
      maxChars = maxChars,
      serialize = ::serializeItemHeader,
    )
  }

  private fun <T> packArray(
    prefix: String,
    entries: List<T>,
    sourceNextCursor: String?,
    cursorPrefix: Char,
    startOffset: Int,
    maxChars: Int,
    serialize: (T) -> String,
  ): String {
    val body = StringBuilder(prefix)
    var packed = 0
    for (i in entries.indices) {
      val itemJson = serialize(entries[i])
      val hasMoreAfterThis = (i + 1 < entries.size) || (sourceNextCursor != null)
      val nextCursorAfterThis = when {
        i + 1 < entries.size -> "$cursorPrefix:${startOffset + i + 1}"
        else -> sourceNextCursor
      }
      val suffix = suffixFor(nextCursorAfterThis, hasMoreAfterThis)
      val sep = if (packed > 0) 1 else 0
      // Always emit at least one entry when non-empty so pagination cursor advances.
      if (packed > 0 && body.length + sep + itemJson.length + suffix.length > maxChars) {
        break
      }
      if (sep > 0) body.append(',')
      body.append(itemJson)
      packed++
    }
    val finalNextCursor = when {
      packed < entries.size -> "$cursorPrefix:${startOffset + packed}"
      else -> sourceNextCursor
    }
    val finalHasMore = finalNextCursor != null
    body.append(suffixFor(finalNextCursor, finalHasMore))
    return body.toString()
  }

  private fun suffixFor(nextCursor: String?, hasMore: Boolean): String =
    "],\"nextCursor\":${quoteOrNull(nextCursor)},\"hasMore\":$hasMore}"
}
