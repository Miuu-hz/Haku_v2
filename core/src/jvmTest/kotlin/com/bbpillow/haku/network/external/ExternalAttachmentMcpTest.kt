package com.bbpillow.haku.network.external

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.editor.GraphemeBoundary
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummarySource
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalAttachmentMcpTest {
  private val rig = ExternalRig()
  private val allScope = setOf(ExternalProjectRecord.ALL_UNLOCKED)
  private val hour = 3_600_000L

  @AfterTest fun close() = rig.close()

  private fun setupProject(id: String = "all") {
    rig.store.putProject(ExternalProjectRecord(id, "ทั้งหมด", setOf(ExternalProjectRecord.ALL_UNLOCKED), ExternalAccess.READ, 1L))
    rig.store.putConnection(ExternalConnectionRecord("c1", "Claude", setOf(id), createdEpochMs = 1L))
  }

  @Test fun listAndReadAttachmentsEnforcePageLocksSummaryLocksAndTextOnlyRules() {
    rig.pages.putCategory(CategoryRecord("cat-a", name = "เอกสาร", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(PageRecord("p-open", PageKind.NOTE, "cat-a", "หน้าเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putPage(PageRecord("p-locked", PageKind.NOTE, "cat-a", "หน้าลับ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 100L))

    val txtContent = "รายงานยอดขายกาแฟ\nบรรทัดที่สอง"
    val txtSaved = rig.attachments.save("p-open", "report·v1\nfinal.txt", "text/plain", txtContent.encodeToByteArray()) as SaveResult.Saved
    val binSaved = rig.attachments.save("p-open", "photo.png", "image/png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)) as SaveResult.Saved
    val lockTxt = rig.attachments.save("p-locked", "secret.txt", "text/plain", "ความลับ".encodeToByteArray()) as SaveResult.Saved

    val txtMeta = AttachmentMeta(txtSaved.attachmentId, "report·v1\nfinal.txt", "text/plain", txtContent.encodeToByteArray().size.toLong())
    val binMeta = AttachmentMeta(binSaved.attachmentId, "photo.png", "image/png", 4L)
    rig.pages.putBlocks(
      "p-open",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "p-open", sort = 1024.0, type = BlockType.FILE, text = txtMeta.name, props = txtMeta.encode(), updatedUtcMs = 100L)),
        // Duplicate block pointing to same attachmentId -> must deduplicate
        BlockWriteOp.Upsert(BlockRecord("b1-dup", "p-open", sort = 1500.0, type = BlockType.FILE, text = txtMeta.name, props = txtMeta.encode(), updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("b2", "p-open", sort = 2048.0, type = BlockType.IMAGE, text = binMeta.name, props = binMeta.encode(), updatedUtcMs = 100L)),
      ),
    )
    rig.pages.putBlocks(
      "p-locked",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "b3",
            pageId = "p-locked",
            sort = 1024.0,
            type = BlockType.FILE,
            text = "secret.txt",
            props = AttachmentMeta(lockTxt.attachmentId, "secret.txt", "text/plain", 18L).encode(),
            updatedUtcMs = 100L,
          ),
        ),
      ),
    )

    // SUMMARY page referencing locked page -> must also block attachments
    rig.pages.putPage(PageRecord("sum-bad", PageKind.SUMMARY, "cat-a", "สรุปผสม", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 200L))
    val sumAtt = rig.attachments.save("sum-bad", "sum.txt", "text/plain", "สรุปลับ".encodeToByteArray()) as SaveResult.Saved
    rig.pages.putBlocks(
      "sum-bad",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs",
            pageId = "sum-bad",
            sort = 1024.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุป",
            props = SummaryMeta("cat-a", SummaryWriter.EXTERNAL, SummaryStatus.FRESH, "สรุป", listOf(SummarySource("p-locked", "fp"))).encode(),
            updatedUtcMs = 200L,
          ),
        ),
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "ba",
            pageId = "sum-bad",
            sort = 2048.0,
            type = BlockType.FILE,
            text = "sum.txt",
            props = AttachmentMeta(sumAtt.attachmentId, "sum.txt", "text/plain", 12L).encode(),
            updatedUtcMs = 200L,
          ),
        ),
      ),
    )

    // Source-level checks
    assertNull(rig.source.listAttachments(allScope, "PAGE|p-locked|page"))
    assertNull(rig.source.readAttachmentText(allScope, "PAGE|p-locked|page", lockTxt.attachmentId))
    assertNull(rig.source.listAttachments(allScope, "PAGE|sum-bad|page"))
    assertNull(rig.source.readAttachmentText(allScope, "PAGE|sum-bad|page", sumAtt.attachmentId))
    assertNull(rig.source.listAttachments(setOf("you"), "PAGE|p-open|page"))
    assertNull(rig.source.listAttachments(allScope, "CORE|you|r1"))
    assertNull(rig.source.listAttachments(allScope, "PAGE|p-open|other"))

    val listed = rig.source.listAttachments(allScope, "PAGE|p-open|page")!!
    assertEquals(2, listed.size)
    assertEquals(txtSaved.attachmentId, listed[0].attachmentId)
    assertTrue(listed[0].hasText)
    assertEquals(txtContent.length, listed[0].textChars)
    assertEquals(binSaved.attachmentId, listed[1].attachmentId)
    assertFalse(listed[1].hasText)
    assertEquals(0, listed[1].textChars)

    val readTxt = rig.source.readAttachmentText(allScope, "PAGE|p-open|page", txtSaved.attachmentId)!!
    assertEquals(txtContent, readTxt.text)
    assertNull(rig.source.readAttachmentText(allScope, "PAGE|p-open|page", binSaved.attachmentId))

    // Gateway-level checks
    setupProject()
    assertEquals(ExternalOutcome.NEEDS_CONSENT, rig.gateway.call("c1", "list_attachments", ExternalToolArgs(project = "all", itemId = "PAGE|p-open|page")).outcome)
    assertTrue(rig.gateway.allowFor(rig.store.consentRequests().single().id, hour))

    val gwList = rig.gateway.call("c1", "list_attachments", ExternalToolArgs(project = "all", itemId = "PAGE|p-open|page"))
    assertEquals(ExternalOutcome.OK, gwList.outcome)
    assertTrue(gwList.text.contains("\"hasText\":true"))
    assertTrue(gwList.text.contains("\"hasText\":false"))
    assertEquals(ExternalOutcome.NOT_FOUND, rig.gateway.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-open|page", attachmentId = binSaved.attachmentId)).outcome)
    assertEquals(ExternalOutcome.NOT_FOUND, rig.gateway.call("c1", "list_attachments", ExternalToolArgs(project = "all", itemId = "PAGE|p-locked|page")).outcome)
  }

  @Test fun allowOnceCompletesMultiChunkThaiAttachmentReadAndSanitizesHeader() {
    setupProject()
    val page = PageRecord("p-doc", PageKind.NOTE, null, "เอกสารยาว", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L)
    rig.pages.putPage(page)
    val longThai = buildString {
      repeat(85) { append("ก่ำน้ำ😀 ") }
      append("\nจบบรรทัด")
    }
    val fileName = "บันทึก·สำคัญ\r\nฉบับที่ 1.txt"
    val saved = rig.attachments.save("p-doc", fileName, "text/plain", longThai.encodeToByteArray()) as SaveResult.Saved
    rig.pages.putBlocks(
      "p-doc",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "b1",
            pageId = "p-doc",
            sort = 1024.0,
            type = BlockType.FILE,
            text = fileName,
            props = AttachmentMeta(saved.attachmentId, fileName, "text/plain", longThai.encodeToByteArray().size.toLong()).encode(),
            updatedUtcMs = 100L,
          ),
        ),
      ),
    )

    val prompts = mutableListOf<ExternalConsentPromptOutput>()
    val g = ExternalMemoryGateway(rig.store, rig.source, { rig.now }, maxCharsPerResult = 320, onConsentRequested = { prompts += it })
    assertEquals(
      ExternalOutcome.NEEDS_CONSENT,
      g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-doc|page", attachmentId = saved.attachmentId)).outcome,
    )
    assertTrue(g.allowOnce("c1:all:read_attachment_text"))
    assertEquals(1, prompts.size)

    val rebuilt = StringBuilder()
    var offset: Int? = null
    var chunks = 0
    val headerRegex = Regex("""^\[PAGE\|p-doc\|page] ${Regex.escape(saved.attachmentId)} · บันทึก-สำคัญ ฉบับที่ 1\.txt · chars=(\d+)-(\d+)/(\d+) · next=(end|\d+)$""")
    while (chunks++ < 50) {
      val out = g.call(
        "c1",
        "read_attachment_text",
        ExternalToolArgs(project = "all", itemId = "PAGE|p-doc|page", attachmentId = saved.attachmentId, offset = offset, limit = 100),
      )
      assertEquals(ExternalOutcome.OK, out.outcome)
      assertTrue(out.text.length <= 320, "chunk exceeded maxCharsPerResult: ${out.text.length}")
      val lines = out.text.split('\n', limit = 3)
      assertEquals(3, lines.size)
      val m = headerRegex.matchEntire(lines[1])
      assertNotNull(m, "unexpected header: ${lines[1]}")
      val start = m.groupValues[1].toInt()
      val end = m.groupValues[2].toInt()
      val total = m.groupValues[3].toInt()
      val next = m.groupValues[4]
      assertEquals(longThai.length, total)
      assertEquals(offset ?: 0, start)
      assertEquals(end, GraphemeBoundary.snapForward(longThai, end), "split mid-grapheme")
      rebuilt.append(lines[2])
      if (next == "end") {
        assertEquals(total, end)
        break
      }
      rig.now += 60_000L // within 2-minute rolling window
      offset = next.toInt()
    }
    assertTrue(chunks >= 3)
    assertEquals(longThai, rebuilt.toString())
    assertEquals(1, prompts.size, "single allowOnce approval completed all attachment chunks")

    // Re-reading from offset=0 after completion requires fresh consent
    assertEquals(
      ExternalOutcome.NEEDS_CONSENT,
      g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-doc|page", attachmentId = saved.attachmentId, offset = 0, limit = 100)).outcome,
    )
  }

  @Test fun allowOnceAttachmentContinuationIsolationExpiryLockRevokeAndHardCeiling() {
    setupProject()
    val page1 = PageRecord("p-1", PageKind.NOTE, null, "หน้า 1", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L)
    val page2 = PageRecord("p-2", PageKind.NOTE, null, "หน้า 2", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 100L)
    rig.pages.putPage(page1)
    rig.pages.putPage(page2)

    val longText = "ก่ำน้ำ ".repeat(200)
    val att1 = rig.attachments.save("p-1", "a1.txt", "text/plain", longText.encodeToByteArray()) as SaveResult.Saved
    val att2 = rig.attachments.save("p-1", "a2.txt", "text/plain", longText.encodeToByteArray()) as SaveResult.Saved
    val attP2 = rig.attachments.save("p-2", "b1.txt", "text/plain", longText.encodeToByteArray()) as SaveResult.Saved
    rig.pages.putBlocks(
      "p-1",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("blk1", "p-1", sort = 1024.0, text = "เนื้อหาหน้า 1", updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("blk2", "p-1", sort = 2048.0, type = BlockType.FILE, text = "a1.txt", props = AttachmentMeta(att1.attachmentId, "a1.txt", "text/plain", 100L).encode(), updatedUtcMs = 100L)),
        BlockWriteOp.Upsert(BlockRecord("blk3", "p-1", sort = 3072.0, type = BlockType.FILE, text = "a2.txt", props = AttachmentMeta(att2.attachmentId, "a2.txt", "text/plain", 100L).encode(), updatedUtcMs = 100L)),
      ),
    )
    rig.pages.putBlocks(
      "p-2",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("blk4", "p-2", sort = 1024.0, type = BlockType.FILE, text = "b1.txt", props = AttachmentMeta(attP2.attachmentId, "b1.txt", "text/plain", 100L).encode(), updatedUtcMs = 100L)),
      ),
    )

    val g = ExternalMemoryGateway(rig.store, rig.source, { rig.now }, maxCharsPerResult = 260)

    // 1. Cross-tool, cross-attachment, cross-item isolation
    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = 0, limit = 60)).outcome)
    assertTrue(g.allowOnce("c1:all:read_attachment_text"))
    val c1 = g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = 0, limit = 60))
    assertEquals(ExternalOutcome.OK, c1.outcome)
    val next1 = Regex("""next=(\d+)""").find(c1.text)!!.groupValues[1].toInt()

    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att2.attachmentId, offset = next1, limit = 60)).outcome)
    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-2|page", attachmentId = attP2.attachmentId, offset = next1, limit = 60)).outcome)
    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call("c1", "read_item", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", offset = next1, limit = 60)).outcome)
    // Original continuation still intact
    assertEquals(ExternalOutcome.OK, g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = next1, limit = 60)).outcome)

    // 2. 2-minute idle expiry
    rig.now += ExternalMemoryGateway.READ_CONTINUATION_WINDOW_MS
    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = next1, limit = 60)).outcome)

    // 3. Mid-read page lock returns NOT_FOUND and drops continuation
    assertTrue(g.allowOnce("c1:all:read_attachment_text"))
    val c2 = g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = 0, limit = 60))
    val next2 = Regex("""next=(\d+)""").find(c2.text)!!.groupValues[1].toInt()
    rig.pages.putPage(page1.copy(aiExternal = false, updatedUtcMs = 200L))
    assertEquals(ExternalOutcome.NOT_FOUND, g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = next2, limit = 60)).outcome)
    rig.pages.putPage(page1.copy(aiExternal = true, updatedUtcMs = 300L))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = next2, limit = 60)).outcome)

    // 4. Revoke + immediate re-add drops continuation
    assertTrue(g.allowOnce("c1:all:read_attachment_text"))
    val c3 = g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = 0, limit = 60))
    val next3 = Regex("""next=(\d+)""").find(c3.text)!!.groupValues[1].toInt()
    rig.store.revokeConnection("c1")
    rig.store.putConnection(ExternalConnectionRecord("c1", "Claude", setOf("all"), createdEpochMs = 2L, revoked = false))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = next3, limit = 60)).outcome)

    // 5. 10-minute hard ceiling stops active rolling chunks
    assertTrue(g.allowOnce("c1:all:read_attachment_text"))
    val t0 = rig.now
    var offset = 0
    var okChunks = 0
    while (true) {
      val out = g.call("c1", "read_attachment_text", ExternalToolArgs(project = "all", itemId = "PAGE|p-1|page", attachmentId = att1.attachmentId, offset = offset, limit = 60))
      if (rig.now < t0 + ExternalMemoryGateway.ONCE_WINDOW_MS) {
        assertEquals(ExternalOutcome.OK, out.outcome)
        okChunks++
        val next = Regex("""next=(\d+|end)""").find(out.text)!!.groupValues[1]
        assertTrue(next != "end")
        offset = next.toInt()
        rig.now += 90_000L
      } else {
        assertEquals(ExternalOutcome.NEEDS_CONSENT, out.outcome)
        break
      }
    }
    assertTrue(okChunks >= 7)
  }
}
