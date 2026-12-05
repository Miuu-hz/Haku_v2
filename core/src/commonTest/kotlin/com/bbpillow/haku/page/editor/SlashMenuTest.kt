package com.bbpillow.haku.page.editor

import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlashMenuTest {
  private fun keys(q: String) = SlashMenu.filter(q).map { it.key }

  @Test fun emptyQueryListsAllElevenItemsInOrder() {
    assertEquals(11, SlashMenu.filter("").size)
    assertEquals(SlashMenu.items, SlashMenu.filter("  "))
  }

  @Test fun englishAndThaiQueriesFindTheRightItems() {
    assertEquals(listOf("h1"), keys("h1"))
    assertEquals(listOf("h1", "h2"), keys("หัว"))
    assertEquals(listOf("h1", "h2"), keys("HEADING"))
    assertEquals(listOf("todo"), keys("เช็ก"))
    assertEquals(listOf("toggle"), keys("ซ่อน"))
    assertEquals(listOf("meeting"), keys("ประชุม"))
    assertEquals(emptyList(), keys("zzz"))
  }

  @Test fun comingSoonItemsAreFlaggedAndHaveNoBlockType() {
    val soon = SlashMenu.items.filter { it.comingSoon }.map { it.label }
    assertEquals(
      listOf("มอบงานแล้วตามให้", "ถามเกี่ยวกับหน้านี้", "สรุปประชุมจากเสียง", "ใส่ลงตารางเวลา", "ฐานข้อมูลแบบตาราง"),
      soon,
    )
    assertTrue(SlashMenu.items.filter { !it.comingSoon }.all { it.blockType != null || it.isAction })
    assertEquals(6, SlashMenu.items.count { !it.comingSoon })
  }

  @Test fun queryOfStripsOnlyTheLeadingSlash() {
    assertEquals("", SlashMenu.queryOf("/"))
    assertEquals("h1", SlashMenu.queryOf("/h1"))
    assertNull(SlashMenu.queryOf("a/b"))
  }

  @Test fun opensOnlyWhenBlockWasEmptyBeforeSlash() {
    assertTrue(SlashMenu.opensOnTyping("", "/"))
    assertTrue(SlashMenu.opensOnTyping("", "/ห"))
    assertFalse(SlashMenu.opensOnTyping("a", "a/"))
    assertFalse(SlashMenu.opensOnTyping("/", "/h"))
  }

  @Test fun spaceWithNoMatchClosesButSpaceWithMatchDoesNot() {
    assertTrue(SlashMenu.shouldCloseOnTyping("/zzz "))
    assertFalse(SlashMenu.shouldCloseOnTyping("/หัวข้อ "))
    assertFalse(SlashMenu.shouldCloseOnTyping("/zzz"))
    assertFalse(SlashMenu.shouldCloseOnTyping("hello world"))
  }

  @Test fun textAfterPickClearsSlashTextOnly() {
    assertEquals("", SlashMenu.textAfterPick("/h1"))
    assertEquals("hello", SlashMenu.textAfterPick("hello"))
  }

  private fun block(type: BlockType = BlockType.TEXT, text: String) =
    BlockRecord(id = "b1", pageId = "p", sort = 1.0, type = type, text = text, updatedUtcMs = 1L)

  @Test fun pickChangesTypeAndClearsTextInOneUndoStep() {
    val s = PageEditorState(pageId = "p", blocks = listOf(block(text = "/h1")), focusedBlockId = "b1", cursorOffset = 3)
    val picked = s.applySlashPick("b1", BlockType.H1, "", nowUtcMs = 5_000L)
    assertEquals(BlockType.H1, picked.blocks.single().type)
    assertEquals("", picked.blocks.single().text)
    assertEquals(1, picked.undoStack.size)

    val undone = picked.undo()
    assertEquals(BlockType.TEXT, undone.blocks.single().type)
    assertEquals("/h1", undone.blocks.single().text)

    val redone = undone.redo()
    assertEquals(BlockType.H1, redone.blocks.single().type)
    assertEquals("", redone.blocks.single().text)
  }

  @Test fun pickWithNothingToChangeIsANoOp() {
    val s = PageEditorState(pageId = "p", blocks = listOf(block(text = "hi")), focusedBlockId = "b1")
    assertEquals(s, s.applySlashPick("b1", BlockType.TEXT, "hi", 5_000L))
  }
}
