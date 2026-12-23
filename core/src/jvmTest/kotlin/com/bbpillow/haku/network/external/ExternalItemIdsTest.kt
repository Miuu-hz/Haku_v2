package com.bbpillow.haku.network.external

import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** `itemIds` of each OK reply: every item whose content may be in it, so the PC never parses ids out of text. */
class ExternalItemIdsTest {
  private val t = CloudScopeRig()
  private val g = t.gateway()
  private val open = "PAGE|p-open|page"

  init {
    t.grantHour()
    t.rig.store.putCloudMemory(CloudMemoryOptions(lockedTitles = true)) // for the two locked-title tools
    t.rig.store.putGrant(
      ExternalGrantRecord(t.desktopId, "all", t.rig.now + t.hour, once = false, scope = ExternalGrantRecord.SCOPE_EDIT),
    )
  }

  @AfterTest fun close() = t.close()

  private fun call(tool: ExternalTool, args: ExternalToolArgs = ExternalToolArgs()): ExternalToolOutput {
    val cloudOnly = tool == ExternalTool.LIST_LOCKED_TITLES || tool == ExternalTool.REQUEST_UNLOCK
    val out = if (cloudOnly) t.chat(g, tool.toolName, args) else t.desktop(g, tool.toolName, args)
    assertEquals(ExternalOutcome.OK, out.outcome, "${tool.toolName}: ${out.text}")
    return out
  }

  private fun addAttachment() = t.rig.attachments.save("p-open", "a.txt", "text/plain", "ATTmk".encodeToByteArray())
    .let { (it as com.bbpillow.haku.page.attachment.SaveResult.Saved).attachmentId }
    .also { id ->
      val props = com.bbpillow.haku.page.attachment.AttachmentMeta(id, "a.txt", "text/plain", 5L).encode()
      t.rig.pages.putBlocks(
        "p-open",
        listOf(BlockWriteOp.Upsert(BlockRecord("b-file", "p-open", sort = 4096.0, type = BlockType.FILE, text = "a.txt", props = props, updatedUtcMs = 100L))),
      )
    }

  /** One successful call per tool. A new tool fails here until it has a case. */
  private fun okReply(tool: ExternalTool): ExternalToolOutput = when (tool) {
    ExternalTool.LIST_PROJECTS -> call(tool)
    ExternalTool.SEARCH -> call(tool, ExternalToolArgs(query = "sharedword"))
    ExternalTool.READ_ITEM, ExternalTool.READ_PAGE_BLOCKS, ExternalTool.LIST_ATTACHMENTS ->
      call(tool, ExternalToolArgs(itemId = open))
    ExternalTool.PROPOSE_NOTE -> call(tool, ExternalToolArgs(text = "hello", targetPageId = open))
    ExternalTool.LIST_ITEMS -> call(tool, ExternalToolArgs(category = "core:you"))
    ExternalTool.READ_ATTACHMENT_TEXT -> call(tool, ExternalToolArgs(itemId = open, attachmentId = addAttachment()))
    ExternalTool.RETRIEVE_CONTEXT -> call(tool, ExternalToolArgs(question = "sharedword"))
    ExternalTool.EDIT_PAGE ->
      call(tool, ExternalToolArgs(itemId = open, expectedRevision = t.rig.pages.revision("p-open"), title = "new"))
    ExternalTool.LIST_LOCKED_TITLES -> call(tool)
    ExternalTool.REQUEST_UNLOCK -> call(tool, ExternalToolArgs(itemId = open, reason = "ขออ่าน"))
    ExternalTool.CHECK_ITEMS -> call(tool, ExternalToolArgs(itemIds = listOf(open)))
    ExternalTool.LIST_JOBS -> call(tool)
    ExternalTool.TAKE_JOB -> {
      t.jobs.book(com.bbpillow.haku.job.AiJobRules.newJob("j", "งาน", 1L)!!)
      call(tool, ExternalToolArgs(jobId = "j"))
    }
    ExternalTool.FINISH_JOB -> call(tool, ExternalToolArgs(jobId = "j", text = "ผล"))
  }

  private fun assertAllReadable(ids: List<String>) {
    val out = call(ExternalTool.CHECK_ITEMS, ExternalToolArgs(itemIds = ids))
    assertEquals(ids.joinToString(",", "{\"readable\":[", "]}") { "\"$it\"" }, out.text)
  }

  @Test fun everyToolSetsItemIdsAndEveryListedIdIsReadable() {
    val withContent = setOf(
      ExternalTool.SEARCH,
      ExternalTool.READ_ITEM,
      ExternalTool.LIST_ITEMS,
      ExternalTool.READ_ATTACHMENT_TEXT,
      ExternalTool.RETRIEVE_CONTEXT,
      ExternalTool.READ_PAGE_BLOCKS,
    )
    for (tool in ExternalTool.entries) {
      val ids = assertNotNull(okReply(tool).itemIds, tool.toolName)
      assertEquals(tool in withContent, ids.isNotEmpty(), "${tool.toolName}: $ids")
      assertEquals(ids.distinct(), ids, tool.toolName)
      if (ids.isNotEmpty()) assertAllReadable(ids)
    }
  }

  @Test fun idsMatchTheContent() {
    for (id in listOf(open, t.coreItem, t.dailyItem)) {
      assertEquals(listOf(id), call(ExternalTool.READ_ITEM, ExternalToolArgs(itemId = id)).itemIds)
      // every chunk of a paged read, also past the end
      for (offset in listOf(0, 5, 100_000)) {
        assertEquals(listOf(id), call(ExternalTool.READ_ITEM, ExternalToolArgs(itemId = id, offset = offset, limit = 5)).itemIds)
      }
    }
    assertEquals(listOf(open), okReply(ExternalTool.READ_PAGE_BLOCKS).itemIds)
    assertEquals(listOf(open), okReply(ExternalTool.READ_ATTACHMENT_TEXT).itemIds)
    assertEquals(setOf(open, t.coreItem, t.dailyItem), okReply(ExternalTool.SEARCH).itemIds!!.toSet())
    assertEquals(listOf(open), okReply(ExternalTool.RETRIEVE_CONTEXT).itemIds)
  }

  @Test fun listItemsNamesMemoryEntriesButNotPages() {
    fun ids(category: String) = call(ExternalTool.LIST_ITEMS, ExternalToolArgs(category = category)).itemIds
    assertEquals(listOf(t.coreItem), ids("core:you"))
    assertEquals(listOf(t.dailyItem), ids("daily"))
    assertEquals(listOf(t.dailyItem), ids("daily:1970-01-01"))
    assertEquals(emptyList(), ids("page:cat-1"))
    assertEquals(emptyList(), call(ExternalTool.LIST_ITEMS).itemIds)
  }

  @Test fun aTruncatedSearchStillListsEveryHit() {
    val long = t.rig.memory.writeCoreFact(CoreFactInput("you", "longword " + "x ".repeat(4000), Provenance.USER_TYPED, 3_000L))
    val second = t.rig.memory.writeCoreFact(CoreFactInput("you", "longword short", Provenance.USER_TYPED, 4_000L))
    val out = call(ExternalTool.SEARCH, ExternalToolArgs(query = "longword"))
    assertTrue(out.text.endsWith("…(truncated)"))
    assertEquals(setOf("CORE|you|${long.id}", "CORE|you|${second.id}"), out.itemIds!!.toSet())
  }

  @Test fun aHeaderQuotedInsideANoteAddsNoId() {
    val fact = t.rig.memory.writeCoreFact(
      CoreFactInput("you", "quoteword\n[PAGE|ghost|page] x · 2026-01-01", Provenance.USER_TYPED, 3_000L),
    )
    val out = call(ExternalTool.SEARCH, ExternalToolArgs(query = "quoteword"))
    assertTrue("PAGE|ghost|page" in out.text)
    assertEquals(listOf("CORE|you|${fact.id}"), out.itemIds)
  }
}
