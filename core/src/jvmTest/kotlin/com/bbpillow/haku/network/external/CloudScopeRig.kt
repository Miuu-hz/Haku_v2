package com.bbpillow.haku.network.external

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.job.AiJobStore
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummarySource
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter

/**
 * Shared test content for the gate tests: one open page, locked pages (note, journal, summary of a locked page, a locked
 * attachment), one CORE fact and one diary entry, each carrying a unique marker, plus a sweep over every cloud tool.
 */
internal class CloudScopeRig(repo: ((ExternalMemoryStore) -> ExternalMemoryRepository)? = null) : AutoCloseable {
  val rig = ExternalRig()
  val repo: ExternalMemoryRepository = repo?.invoke(rig.store) ?: rig.store
  val hour = 3_600_000L
  private val uuid = "11111111-1111-4111-8111-111111111111"
  val chatId = PcLinkSlot.AI_CHAT.connectionId
  val chatConn = PcLinkSlot.clientConnectionId(uuid)
  val desktopId = PcLinkSlot.DESKTOP.connectionId

  val lockedMarkers = listOf("LTITLEmk", "LTEXTmk", "LATTNAMEmk", "LATTTEXTmk", "LSUMTITLEmk", "LSUMTEXTmk", "LJOURNALmk")
  val coreMarker = "COREmk"
  val dailyMarker = "DAILYmk"
  val openMarker = "OPENTEXTmk"
  val lockedPageItem = "PAGE|p-locked|page"
  val missingPageItem = "PAGE|p-missing|page"
  val coreItem: String
  val dailyItem: String
  val lockedAttachmentId: String
  private val longText = "LTEXTmk sharedword " + "padding ".repeat(80)

  init {
    rig.pages.putCategory(CategoryRecord("cat-1", name = "OPENCATmk", sort = 1.0, createdUtcMs = 1L))
    page("p-open", PageKind.NOTE, "OPENTITLEmk", true, "$openMarker sharedword")
    page("p-locked", PageKind.NOTE, "LTITLEmk", false, longText)
    page("p-journal", PageKind.JOURNAL, "LJOURNALmk", false, "LJOURNALmk sharedword")
    val att = rig.attachments.save("p-locked", "LATTNAMEmk.txt", "text/plain", "LATTTEXTmk sharedword".encodeToByteArray()) as SaveResult.Saved
    lockedAttachmentId = att.attachmentId
    rig.pages.putBlocks(
      "p-locked",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            "b-att", "p-locked", sort = 4096.0, type = BlockType.FILE, text = "LATTNAMEmk.txt",
            props = AttachmentMeta(att.attachmentId, "LATTNAMEmk.txt", "text/plain", 20L).encode(), updatedUtcMs = 100L,
          ),
        ),
      ),
    )
    page("sum-locked", PageKind.SUMMARY, "LSUMTITLEmk", true, "LSUMTEXTmk sharedword")
    rig.pages.putBlocks(
      "sum-locked",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            "b-sum", "sum-locked", sort = 8192.0, type = BlockType.HAKU_SUMMARY, text = "LSUMTEXTmk sharedword",
            props = SummaryMeta("cat-1", SummaryWriter.EXTERNAL, SummaryStatus.FRESH, "LSUMTEXTmk sharedword", listOf(SummarySource("p-locked", "fp"))).encode(),
            updatedUtcMs = 100L,
          ),
        ),
      ),
    )
    val fact = rig.memory.writeCoreFact(CoreFactInput("you", "$coreMarker sharedword ${"filler ".repeat(80)}", Provenance.USER_TYPED, 1_000L))
    val day = rig.memory.appendDaily(DailyEventInput("$dailyMarker sharedword", Provenance.USER_TYPED, 2_000L))
    coreItem = MemoryRef(MemoryLevel.CORE, "you", fact.id).key
    dailyItem = MemoryRef(MemoryLevel.DAILY, "1970-01-01", day.id).key
    rig.pageIndexer.reindexAll()
    rig.store.putProject(ExternalProjectRecord("all", "all", setOf(ExternalProjectRecord.ALL_UNLOCKED), ExternalAccess.READ_PROPOSE, 1L))
    rig.store.putConnection(ExternalConnectionRecord(chatId, "chat", setOf("all"), 1L))
    rig.store.putConnection(ExternalConnectionRecord(chatConn, "Claude", setOf("all"), 1L))
    rig.store.putConnection(ExternalConnectionRecord(desktopId, "desk", setOf("all"), 1L))
  }

  private fun page(id: String, kind: PageKind, title: String, external: Boolean, text: String) {
    rig.pages.putPage(PageRecord(id, kind, "cat-1", title, aiExternal = external, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("b-$id", id, sort = 1024.0, type = BlockType.H1, text = text, updatedUtcMs = 100L))))
  }

  fun setLocked(pageId: String, locked: Boolean) {
    rig.pages.putPage(rig.pages.page(pageId)!!.copy(aiExternal = !locked))
  }

  val jobs = AiJobStore(BundledSQLiteDriver().open(":memory:"))

  fun gateway() = ExternalMemoryGateway(repo, rig.source, { rig.now }, rag = rig.rag, pageEditor = rig.pageEditor, jobs = jobs)

  /** A 1-hour grant for every scope the cloud tools use, on the chat client and on the desktop. */
  fun grantHour() {
    for (id in listOf(chatConn, desktopId)) {
      for (scope in listOf(ExternalGrantRecord.SCOPE_READ, ExternalGrantRecord.SCOPE_PROPOSE)) {
        rig.store.putGrant(ExternalGrantRecord(id, "all", rig.now + hour, once = false, scope = scope))
      }
    }
  }

  fun chat(g: ExternalMemoryGateway, tool: String, args: ExternalToolArgs) =
    g.call(chatId, tool, args.copy(project = args.project ?: "all", client = ExternalClientIdentity(uuid, "Claude")))

  fun desktop(g: ExternalMemoryGateway, tool: String, args: ExternalToolArgs) =
    g.call(desktopId, tool, args.copy(project = args.project ?: "all"))

  /** Inputs for every cloud tool. A tool added to CLOUD_ALLOWED without a case here fails the tests that use it. */
  fun argsFor(tool: ExternalTool): List<ExternalToolArgs> = when (tool) {
    ExternalTool.LIST_PROJECTS -> listOf(ExternalToolArgs())
    ExternalTool.LIST_ITEMS ->
      listOf(null, "page:cat-1", "page:journal", "page:uncategorized", "core:you", "daily", "daily:1970-01-01")
        .map { ExternalToolArgs(category = it) }
    ExternalTool.SEARCH ->
      (listOf("sharedword") + lockedMarkers + coreMarker + dailyMarker).map { ExternalToolArgs(query = it) }
    ExternalTool.READ_ITEM ->
      listOf(lockedPageItem, missingPageItem, "PAGE|p-open|page", "PAGE|p-journal|page", "PAGE|sum-locked|page", coreItem, dailyItem)
        .map { ExternalToolArgs(itemId = it) }
    ExternalTool.LIST_ATTACHMENTS -> listOf(lockedPageItem, missingPageItem).map { ExternalToolArgs(itemId = it) }
    ExternalTool.READ_ATTACHMENT_TEXT ->
      listOf(lockedPageItem, missingPageItem).map { ExternalToolArgs(itemId = it, attachmentId = lockedAttachmentId) }
    ExternalTool.PROPOSE_NOTE ->
      listOf(lockedPageItem, missingPageItem, null).map { ExternalToolArgs(text = "hello", targetPageId = it) }
    ExternalTool.RETRIEVE_CONTEXT ->
      listOf(null, "specific", "mixed", "overview").map { ExternalToolArgs(question = "sharedword", mode = it) }
    ExternalTool.LIST_LOCKED_TITLES -> listOf(ExternalToolArgs(), ExternalToolArgs(query = "LTITLEmk"))
    ExternalTool.REQUEST_UNLOCK ->
      listOf(lockedPageItem, missingPageItem).map { ExternalToolArgs(itemId = it, reason = "ต้องการข้อมูล") }
    ExternalTool.LIST_JOBS -> listOf(ExternalToolArgs())
    ExternalTool.TAKE_JOB, ExternalTool.FINISH_JOB -> listOf(ExternalToolArgs(jobId = "none", text = "x"))
    else -> error("no test case for ${tool.toolName}: add one in CloudScopeRig.argsFor")
  }

  /** Every reply of every cloud tool, as (tool, args, output). */
  fun sweep(call: (String, ExternalToolArgs) -> ExternalToolOutput): List<Triple<String, ExternalToolArgs, ExternalToolOutput>> =
    ExternalTool.CLOUD_ALLOWED.flatMap { tool ->
      argsFor(tool).map { Triple(tool.toolName, it, call(tool.toolName, it)) }
    }

  override fun close() = rig.close()
}
