package com.bbpillow.haku.page.attachment

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.DeletedPageHolder
import com.bbpillow.haku.page.DeletedPageSnapshot
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageStore
import com.bbpillow.haku.security.JvmGcmCipher
import com.bbpillow.haku.security.SealedFileSystem
import com.bbpillow.haku.surface.memory.ForgetEverything
import com.bbpillow.haku.surface.memory.TransparencyPresenter
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.task.TaskStore
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class AttachmentTest {
  private val raw = FakeFileSystem()
  private val sealed = SealedFileSystem(raw, JvmGcmCipher())
  private val root = "/att".toPath()
  private var n = 0
  private val store = AttachmentStore(sealed, root, { "a${++n}" }, OfficeTextExtractors.defaults())
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val pages = PageStore(db, store)
  private val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(emptySet())))
  private val indexer = PageIndexer(pages, index)
  private val at = 1_790_121_600_000L

  @AfterTest fun close() = db.close()

  private fun zip(vararg entries: Pair<String, String>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { z -> for ((name, body) in entries) { z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray()); z.closeEntry() } }
    return out.toByteArray()
  }

  private val docxBytes = zip(
    "word/document.xml" to """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
      <w:p><w:r><w:t>Hello</w:t></w:r><w:r><w:t xml:space="preserve"> zebrafish</w:t></w:r></w:p><w:p><w:r><w:t>second line</w:t></w:r></w:p></w:body></w:document>""",
  )

  private fun files() = if (!raw.exists(root)) emptyList() else raw.listRecursively(root).filter { raw.metadata(it).isRegularFile }.toList()

  private fun pageWithFile(id: String, aiExternal: Boolean, name: String = "doc.docx", bytes: ByteArray = docxBytes): String {
    pages.putPage(PageRecord(id = id, title = "page $id", aiExternal = aiExternal, createdUtcMs = at, updatedUtcMs = at))
    val saved = assertIs<SaveResult.Saved>(store.save(id, name, "application/octet-stream", bytes))
    val meta = AttachmentMeta(saved.attachmentId, name, "application/octet-stream", bytes.size.toLong())
    pages.putBlocks(id, listOf(BlockWriteOp.Upsert(BlockRecord("blk-$id", id, sort = 1024.0, type = BlockType.FILE, text = name, props = meta.encode(), updatedUtcMs = at))))
    return saved.attachmentId
  }

  @Test fun sealedFileOnDiskIsNotThePlaintext() {
    val plain = "secret zebrafish text".encodeToByteArray()
    val saved = assertIs<SaveResult.Saved>(store.save("p-1", "n.txt", "text/plain", plain))

    val onDisk = files().map { raw.read(it) { readByteArray() } }
    assertEquals(2, onDisk.size) // .bin and .txt
    for (bytes in onDisk) {
      assertTrue(SealedFileSystem.isSealed(bytes))
      assertFalse(bytes.decodeToString().contains("zebrafish"))
    }
    assertTrue(store.read("p-1", saved.attachmentId)!!.contentEquals(plain))
    assertEquals("secret zebrafish text", store.text("p-1", saved.attachmentId))
  }

  @Test fun rejectsFilesOver20MbWithATypedResult() {
    val result = store.save("p-1", "big.bin", "application/octet-stream", ByteArray(20 * 1024 * 1024 + 1))

    assertIs<SaveResult.TooLarge>(result)
    assertTrue(files().isEmpty())
    assertIs<SaveResult.Saved>(store.save("p-1", "ok.bin", "application/octet-stream", ByteArray(20 * 1024 * 1024)))
  }

  @Test fun rejectsPathTraversalIds() {
    assertIs<SaveResult.Failed>(store.save("../x", "n.txt", "text/plain", byteArrayOf(1)))
    assertNull(store.read("p-1", "../../etc"))
  }

  @Test fun extractsDocxParagraphsAndRuns() {
    val r = OfficeTextExtractors.docx.extract("a.docx", "", docxBytes)

    assertEquals("Hello zebrafish\nsecond line", assertIs<ExtractResult.Text>(r).text)
  }

  @Test fun extractsXlsxRowsWithTabSeparatedCellsAndSharedStrings() {
    val xlsx = zip(
      "xl/worksheets/sheet1.xml" to """<worksheet xmlns="x"><sheetData>
        <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
        <row r="2"><c r="A2"><v>42</v></c><c r="B2" t="inlineStr"><is><t>inline</t></is></c></row></sheetData></worksheet>""",
      "xl/sharedStrings.xml" to """<sst xmlns="x"><si><t>name</t></si><si><r><t>to</t></r><r><t>tal</t></r></si></sst>""",
    )

    val r = OfficeTextExtractors.xlsx.extract("a.xlsx", "", xlsx)

    assertEquals("name\ttotal\n42\tinline", assertIs<ExtractResult.Text>(r).text)
  }

  @Test fun malformedFilesReturnFailedWithoutThrowing() {
    val garbage = "not a zip at all".encodeToByteArray()
    val badXml = zip("word/document.xml" to "<w:document><unclosed")
    val xxe = zip("word/document.xml" to """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY e SYSTEM "file:///etc/passwd">]><d>&e;</d>""")

    assertIs<ExtractResult.Failed>(OfficeTextExtractors.docx.extract("a.docx", "", garbage))
    assertIs<ExtractResult.Failed>(OfficeTextExtractors.docx.extract("a.docx", "", badXml))
    assertIs<ExtractResult.Failed>(OfficeTextExtractors.docx.extract("a.docx", "", xxe))
    assertIs<ExtractResult.Failed>(OfficeTextExtractors.xlsx.extract("a.xlsx", "", garbage))
    assertIs<SaveResult.Saved>(store.save("p-1", "bad.docx", "", garbage)) // file still stored
  }

  @Test fun extractedTextIsCappedAndUnknownTypesAreUnsupported() {
    val big = "x".repeat(AttachmentLimits.MAX_EXTRACTED_CHARS + 50).encodeToByteArray()

    val r = assertIs<ExtractResult.Text>(PlainTextExtractor.extract("a.txt", "text/plain", big))

    assertEquals(AttachmentLimits.MAX_EXTRACTED_CHARS, r.text.length)
    assertTrue(r.truncated)
    assertIs<ExtractResult.Unsupported>(OfficeTextExtractors.defaults().extract("a.bin", "application/x-foo", big))
  }

  @Test fun searchFindsAPageByAWordOnlyInsideItsAttachment() {
    pageWithFile("p-1", aiExternal = false)

    indexer.reindex("p-1")

    val hits = index.search(SearchQueryInput("zebrafish", levels = setOf(MemoryLevel.PAGE)))
    assertEquals(listOf("p-1"), hits.map { it.memory?.ref?.group })
  }

  @Test fun imageCaptionIsIndexed() {
    pages.putPage(PageRecord(id = "p-2", createdUtcMs = at, updatedUtcMs = at))
    val meta = AttachmentMeta("img1", "x.jpg", "image/jpeg", 10, caption = "pangolin sketch")
    pages.putBlocks("p-2", listOf(BlockWriteOp.Upsert(BlockRecord("i1", "p-2", sort = 1024.0, type = BlockType.IMAGE, props = meta.encode(), updatedUtcMs = at))))

    indexer.reindex("p-2")

    assertEquals(1, index.search(SearchQueryInput("pangolin", levels = setOf(MemoryLevel.PAGE))).size)
  }

  @Test fun lockedPageAttachmentTextNeverReachesExternalAi() {
    pageWithFile("p-locked", aiExternal = false)
    pageWithFile("p-open", aiExternal = true)

    val out = PageContextSource(pages).forExternal(listOf("p-locked", "p-open"))

    assertEquals(listOf("p-open"), out.pages.map { it.pageId })
    assertEquals(1, out.lockedExcludedCount)
    assertTrue("zebrafish" in out.pages.single().content)
    assertFalse(out.pages.any { "p-locked" == it.pageId || "zebrafish" in it.content && it.pageId == "p-locked" })
  }

  @Test fun deletedPageThenUndoKeepsAttachmentReadableAndSearchable() {
    val id = pageWithFile("p-1", aiExternal = false)
    val holder = DeletedPageHolder()
    holder.hold(DeletedPageSnapshot(pages.page("p-1")!!, pages.blocks("p-1"), at))
    pages.deletePage("p-1")

    holder.restore(holder.take(at + 1)!!, pages)
    indexer.reindex("p-1")

    assertNotNull(store.read("p-1", id))
    assertEquals("Hello zebrafish\nsecond line", store.text("p-1", id))
    assertEquals(1, index.search(SearchQueryInput("zebrafish", levels = setOf(MemoryLevel.PAGE))).size)
    assertEquals(0, pages.purgeOrphanAttachments())
  }

  @Test fun purgeAfterDeleteWithoutUndoRemovesThatPagesFilesOnly() {
    pageWithFile("p-1", aiExternal = false)
    pageWithFile("p-2", aiExternal = false)
    assertEquals(4, files().size)

    pages.deletePage("p-1")
    assertEquals(4, files().size) // still there for undo
    val removed = pages.purgeOrphanAttachments()

    assertEquals(2, removed)
    assertEquals(2, files().size)
    assertTrue(files().all { "p-2" in it.toString() })
  }

  @Test fun purgeKeepsReferencedFilesAndDropsUnreferencedOnesOfLivePages() {
    val keep = pageWithFile("p-1", aiExternal = false)
    val stray = assertIs<SaveResult.Saved>(store.save("p-1", "x.txt", "text/plain", "x".encodeToByteArray())).attachmentId

    val removed = pages.purgeOrphanAttachments()

    assertEquals(2, removed) // stray .bin + .txt
    assertNotNull(store.read("p-1", keep))
    assertNull(store.read("p-1", stray))
  }

  @Test fun retainOnlyDropsFilesOfRemovedBlocks() {
    val keep = pageWithFile("p-1", aiExternal = false)
    val gone = assertIs<SaveResult.Saved>(store.save("p-1", "x.txt", "text/plain", "x".encodeToByteArray())).attachmentId

    store.retainOnly("p-1", setOf(keep))

    assertNull(store.read("p-1", gone))
    assertNotNull(store.read("p-1", keep))
  }

  private fun forgetAndExportRig(): Pair<ForgetEverything, TransparencyPresenter> {
    val mem = MemoryStore(raw, "/mem".toPath()) { "r${++n}" }
    val memory = IndexedMemoryRepository(mem, index)
    val events = CaptureEventStore(db)
    val places = PlaceStore(db)
    val ledger = DiaryLedgerStore(db)
    val summaries = EveningSummaryStore(raw, "/summaries".toPath())
    val profile = ProfileStore(raw, "/profile.txt".toPath())
    val connections = ConnectionStore(db)
    val forget = ForgetEverything(events, places, ledger, summaries, memory, profile, connections, pages = pages)
    val diary = DiaryComposer(events, places, memory, ledger)
    return forget to TransparencyPresenter(memory, forget, connections, 420, diary, places, TaskStore(db), pages = pages) { at }
  }

  @Test fun forgetEverythingLeavesNoAttachmentFiles() {
    pageWithFile("p-1", aiExternal = false)
    pageWithFile("p-2", aiExternal = true)
    val (forget, _) = forgetAndExportRig()

    forget.run()

    assertTrue(files().isEmpty())
    assertTrue(pages.pages(null).isEmpty())
  }

  @Test fun pdpaExportContainsAttachmentNameAndExtractedText() {
    pageWithFile("p-1", aiExternal = false)
    val (_, presenter) = forgetAndExportRig()

    val md = presenter.exportMarkdown()

    assertTrue("ไฟล์แนบ: doc.docx" in md, md)
    assertTrue("Hello zebrafish" in md, md)
  }

  @Test fun attachmentMetaRoundTripsAwkwardCharacters() {
    val meta = AttachmentMeta("id1", "a \"quoted\" \\ name.txt", "text/plain", 12, caption = "line1\nline2")

    assertEquals(meta, AttachmentMeta.decode(meta.encode()))
    assertNull(AttachmentMeta.decode("{}"))
  }
}
