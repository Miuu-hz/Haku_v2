package com.bbpillow.haku.surface.note

import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.Provenance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class QuickNoteTest {
  private val memory = MemoryStore(FakeFileSystem(), "/mem".toPath())
  private val note = QuickNote(memory, tzOffsetMinutes = 420)
  private val at = requireNotNull(MemoryFormat.parseUtc("2026-10-29T02:05:00.000Z")) // 09:05 in Bangkok

  @Test
  fun savesOneLineAsTodaysUserNoteWithLocalTime() {
    val saved = note.save(QuickNoteInput("  ซื้อนม\nก่อนกลับบ้าน  ", at))!!
    assertEquals("09:05 ซื้อนม ก่อนกลับบ้าน", saved.text)
    assertEquals(Provenance.USER_TYPED, saved.provenance)
    assertEquals(listOf(saved), memory.readDay("2026-10-29"))
  }

  @Test
  fun blankSavesNothing() {
    assertNull(note.save(QuickNoteInput(" \n\t ", at)))
    assertEquals(emptyList(), memory.listDays())
  }

  @Test
  fun capsLengthWithoutSplittingAnEmoji() {
    assertEquals(QuickNote.MAX_CHARS, QuickNote.clean("ก".repeat(900))!!.length)
    assertEquals("ก".repeat(QuickNote.MAX_CHARS - 1), QuickNote.clean("ก".repeat(QuickNote.MAX_CHARS - 1) + "😀"))
  }
}
