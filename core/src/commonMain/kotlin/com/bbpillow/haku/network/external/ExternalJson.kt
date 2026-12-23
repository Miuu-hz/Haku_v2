package com.bbpillow.haku.network.external

import com.bbpillow.haku.language.TokenEstimator

/**
 * Pure-Kotlin JSON serialization for `list_items` responses.
 * Builds payloads iteratively against a character budget so returned JSON is always valid and
 * `<= maxChars` (when the empty envelope itself fits), adjusting `nextCursor`/`hasMore` to match
 * the exact entry count serialized.
 */
internal object ExternalJson {
  const val MAX_PAGE_BLOCKS_RESULT_CHARS = 48_000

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
    if (item.summary != null) append(",\"summary\":").append(quote(item.summary))
    append('}')
  }

  fun serializeAttachment(a: ExternalAttachmentMetaOutput): String = buildString {
    append("{\"attachmentId\":").append(quote(a.attachmentId))
    append(",\"name\":").append(quote(a.name))
    append(",\"mime\":").append(quote(a.mime))
    append(",\"sizeBytes\":").append(a.sizeBytes)
    append(",\"hasText\":").append(a.hasText)
    append(",\"textChars\":").append(a.textChars)
    append('}')
  }

  fun serializeRagManifestEntry(e: ExternalRagManifestEntry): String = buildString {
    append("{\"itemId\":").append(quote(e.itemId))
    append(",\"title\":").append(quote(e.title))
    append(",\"kind\":").append(quote(e.kind))
    append(",\"category\":").append(quote(e.category))
    append(",\"attachmentNames\":[")
    e.attachmentNames.forEachIndexed { idx, name ->
      if (idx > 0) append(',')
      append(quote(name))
    }
    append("]}")
  }

  fun serializeRagSourceEntry(s: ExternalRagSourceEntry): String = buildString {
    append("{\"n\":").append(s.n)
    append(",\"itemId\":").append(quote(s.itemId))
    append(",\"title\":").append(quote(s.title))
    append(",\"kind\":").append(quote(s.kind))
    append(",\"attachmentId\":").append(quoteOrNull(s.attachmentId))
    append(",\"attachmentName\":").append(quoteOrNull(s.attachmentName))
    append(",\"chunkOrdinal\":").append(s.chunkOrdinal?.toString() ?: "null")
    append(",\"totalChunks\":").append(s.totalChunks?.toString() ?: "null")
    append(",\"charStart\":").append(s.charStart?.toString() ?: "null")
    append(",\"charEnd\":").append(s.charEnd?.toString() ?: "null")
    append(",\"text\":").append(quote(s.text))
    append('}')
  }

  fun serializePageBlock(b: ExternalPageBlockOutput): String = buildString {
    append("{\"id\":").append(quote(b.id))
    append(",\"parentId\":").append(quoteOrNull(b.parentId))
    append(",\"sort\":").append(b.sort)
    append(",\"type\":").append(quote(b.type))
    append(",\"text\":").append(quote(b.text))
    append(",\"checked\":").append(b.checked)
    append(",\"editable\":").append(b.editable)
    append(",\"readOnlyReason\":").append(quoteOrNull(b.readOnlyReason))
    append('}')
  }

  fun buildPageBlocksResponse(
    projectId: String,
    page: ExternalPageBlocksOutput,
    startOffset: Int,
    maxChars: Int = MAX_PAGE_BLOCKS_RESULT_CHARS,
  ): String {
    val prefix = buildString {
      append("{\"project\":").append(quote(projectId))
      append(",\"itemId\":").append(quote(page.itemId))
      append(",\"title\":").append(quote(page.title))
      append(",\"kind\":").append(quote(page.kind))
      append(",\"revision\":").append(page.revision)
      append(",\"updatedMs\":").append(page.updatedEpochMs)
      append(",\"blocks\":[")
    }
    return packArray(
      prefix = prefix,
      entries = page.blocks,
      sourceNextCursor = page.nextCursor,
      cursorPrefix = 'b',
      startOffset = startOffset,
      maxChars = maxChars,
      serialize = ::serializePageBlock,
    )
  }

  fun buildEditPageOkResponse(out: ExternalPageEditOutput.Ok): String = buildString {
    append("{\"itemId\":").append(quote(out.itemId))
    append(",\"revision\":").append(out.revision)
    append(",\"updatedMs\":").append(out.updatedEpochMs)
    append(",\"ids\":{")
    out.ids.entries.forEachIndexed { idx, (clientId, realId) ->
      if (idx > 0) append(',')
      append(quote(clientId)).append(':').append(quote(realId))
    }
    append("}}")
  }

  fun buildConflictResponse(currentRevision: Long, updatedEpochMs: Long): String =
    "{\"currentRevision\":$currentRevision,\"updatedMs\":$updatedEpochMs}"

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

  fun buildAttachmentsResponse(
    projectId: String,
    itemId: String,
    attachments: List<ExternalAttachmentMetaOutput>,
    maxChars: Int,
  ): String {
    val prefix = "{\"project\":${quote(projectId)},\"itemId\":${quote(itemId)},\"attachments\":["
    val suffix = "]}"
    val body = StringBuilder(prefix)
    var packed = 0
    for (a in attachments) {
      val itemJson = serializeAttachment(a)
      val sep = if (packed > 0) 1 else 0
      if (packed > 0 && body.length + sep + itemJson.length + suffix.length > maxChars) break
      if (sep > 0) body.append(',')
      body.append(itemJson)
      packed++
    }
    body.append(suffix)
    return body.toString()
  }

  fun buildLockedTitlesResponse(
    projectId: String,
    out: ExternalLockedTitlesOutput,
    maxChars: Int,
  ): String {
    if (!out.enabled) {
      return buildString {
        append("{\"project\":").append(quote(projectId))
        append(",\"enabled\":false")
        append(",\"explanation\":").append(quoteOrNull(out.explanation))
        append(",\"items\":[]}")
      }
    }
    val prefix = "{\"project\":${quote(projectId)},\"enabled\":true,\"items\":["
    val body = StringBuilder(prefix)
    var packed = 0
    for (item in out.items) {
      val itemJson = serializeItemHeader(item)
      val truncatedAfter = packed + 1 < out.items.size
      val suffix = "],\"truncated\":$truncatedAfter}"
      val sep = if (packed > 0) 1 else 0
      if (packed > 0 && body.length + sep + itemJson.length + suffix.length > maxChars) break
      if (sep > 0) body.append(',')
      body.append(itemJson)
      packed++
    }
    val truncated = packed < out.items.size
    body.append("],\"truncated\":").append(truncated).append('}')
    return body.toString()
  }

  fun buildRagContextResponse(
    projectId: String,
    ctx: ExternalRagContextOutput,
    maxChars: Int,
  ): String {
    val head = buildString {
      append("{\"project\":").append(quote(projectId))
      append(",\"scopeLabel\":").append(quote(ctx.scopeLabel))
      append(",\"level\":").append(quote(ctx.level))
      append(",\"budgetTokens\":").append(ctx.budgetTokens)
      append(",\"usedTokens\":")
    }
    val afterUsedTokens = buildString {
      append(",\"pageCount\":").append(ctx.pageCount)
      append(",\"lockedExcludedCount\":").append(ctx.lockedExcludedCount)
      append(",\"manifest\":[")
    }
    val mid = "],\"sources\":["
    val end = "]}"
    val reservedUsedTokensChars = maxOf(ctx.usedTokens.toString().length, 1)
    val baseEnvelopeLen = head.length + afterUsedTokens.length + mid.length + end.length
    val manifestEnvelopeLen = baseEnvelopeLen + reservedUsedTokensChars

    val manifestBody = StringBuilder()
    var packedManifest = 0
    for (entry in ctx.manifest) {
      val entryJson = serializeRagManifestEntry(entry)
      val sep = if (packedManifest > 0) 1 else 0
      if (manifestEnvelopeLen + manifestBody.length + sep + entryJson.length > maxChars) break
      if (sep > 0) manifestBody.append(',')
      manifestBody.append(entryJson)
      packedManifest++
    }

    val sourcesBody = StringBuilder()
    var packedSources = 0
    var packedUsedTokens = 0
    for (entry in ctx.sources) {
      val entryJson = serializeRagSourceEntry(entry)
      val sep = if (packedSources > 0) 1 else 0
      val entryTokens = TokenEstimator.estimate(entry.text)
      val nextUsedTokensDigits = maxOf((packedUsedTokens + entryTokens).toString().length, reservedUsedTokensChars)
      val totalEnvelopeLen = baseEnvelopeLen + nextUsedTokensDigits
      if (totalEnvelopeLen + manifestBody.length + sourcesBody.length + sep + entryJson.length > maxChars) break
      if (sep > 0) sourcesBody.append(',')
      sourcesBody.append(entryJson)
      packedSources++
      packedUsedTokens += entryTokens
    }

    return buildString(baseEnvelopeLen + packedUsedTokens.toString().length + manifestBody.length + sourcesBody.length) {
      append(head)
      append(packedUsedTokens)
      append(afterUsedTokens)
      append(manifestBody)
      append(mid)
      append(sourcesBody)
      append(end)
    }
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
