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
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/** Real memory files (fake fs) + FTS index + pages + external store, wired like the app. */
class ExternalRig : AutoCloseable {
  private var n = 0
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  val files = MemoryStore(FakeFileSystem(), "/mem".toPath()) { "r${++n}" }
  val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(setOf("กาแฟ", "ชอบ", "ดื่ม"))))
  val memory = IndexedMemoryRepository(files, index)
  val pages = PageStore(db)
  val pageIndexer = PageIndexer(pages, index)
  val source = CoreMemorySource(memory, index, pages)
  val store = ExternalMemoryStore(db)
  var now = 1_790_121_600_000L
  val gateway get() = ExternalMemoryGateway(store, source, { now })

  override fun close() = db.close()
}
