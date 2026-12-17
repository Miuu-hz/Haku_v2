package com.bbpillow.haku.network.external

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageStore
import com.bbpillow.haku.page.attachment.AttachmentStore
import com.bbpillow.haku.page.attachment.PlainTextExtractor
import com.bbpillow.haku.page.chunk.PageChunkStore
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/** Real memory files (fake fs) + FTS index + pages + chunks + attachments + external store, wired like the app. */
class ExternalRig : AutoCloseable {
  private var n = 0
  private var attSeq = 0
  private var blockSeq = 0
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  val fs = FakeFileSystem()
  val files = MemoryStore(fs, "/mem".toPath()) { "r${++n}" }
  val pipeline = TextPipeline(DictionarySegmenter(setOf("กาแฟ", "ชอบ", "ดื่ม")))
  val index = SearchIndexStore(db, pipeline)
  val memory = IndexedMemoryRepository(files, index)
  val attachments = AttachmentStore(fs, "/att".toPath(), { "att${++attSeq}" }, PlainTextExtractor)
  val pages = PageStore(db, attachments)
  val chunks = PageChunkStore(db, pipeline)
  val pageIndexer = PageIndexer(pages, index, chunks = chunks)
  val source = CoreMemorySource(memory, index, pages)
  val rag = ExternalRagSource(pages, index, pipeline, chunks)
  val pageEditor = ExternalPageEditor(pages, pageIndexer) { "blk-${++blockSeq}" }
  val store = ExternalMemoryStore(db)
  var now = 1_790_121_600_000L
  val gateway get() = ExternalMemoryGateway(store, source, { now }, rag = rag, pageEditor = pageEditor)

  override fun close() = db.close()
}
