package com.bbpillow.haku.network.external

import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.index.IndexRecordInput
import com.bbpillow.haku.memory.index.IndexedMemory
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreMemorySourceTest {
  private val rig = ExternalRig()

  @AfterTest fun close() = rig.close()

  private fun fact(cat: String, text: String, p: Provenance = Provenance.USER_TYPED) =
    rig.memory.writeCoreFact(CoreFactInput(cat, text, p, 1_000L))

  @Test fun onlyCoreInScopeUserWrittenRecordsAreReachable() {
    val mine = fact("you", "ชอบดื่มกาแฟ")
    fact("topics", "ชอบดื่มกาแฟ ที่อื่น")
    // memory refuses EXTERNAL/SYSTEM in core, so plant them in the index directly (defense in depth)
    for ((i, p) in listOf(Provenance.EXTERNAL, Provenance.SYSTEM).withIndex()) {
      val ref = MemoryRef(MemoryLevel.CORE, "you", "x$i")
      rig.index.index(IndexRecordInput(ref.key, "ชอบดื่มกาแฟ ปลอม $i", memory = IndexedMemory(ref, p, 1L)))
    }
    rig.memory.appendDaily(DailyEventInput("ชอบดื่มกาแฟ ในไดอารี", Provenance.USER_TYPED, 2_000L))
    rig.memory.addStanding(NoteInput("ชอบดื่มกาแฟ คำสั่งถาวร", Provenance.USER_TYPED, 3_000L))
    rig.memory.addIntention(NoteInput("ชอบดื่มกาแฟ ตั้งใจ", Provenance.USER_TYPED, 4_000L))

    val hits = rig.source.search(setOf("you"), "กาแฟ", 10)
    assertEquals(1, hits.size)
    assertEquals("you", hits[0].category)
    assertEquals("ชอบดื่มกาแฟ", hits[0].text)
    assertEquals("CORE|you|${mine.id}", hits[0].id)
    assertTrue(rig.source.search(emptySet(), "กาแฟ", 10).isEmpty())
    assertEquals(1, rig.source.search(setOf("you", "topics"), "กาแฟ", 1).size)
  }

  @Test fun readHonoursScopeAndRejectsMalformedIds() {
    val mine = fact("you", "ชอบดื่มกาแฟ")
    val other = fact("topics", "เรื่องอื่น")
    val day = rig.memory.appendDaily(DailyEventInput("ไดอารี", Provenance.USER_TYPED, 2_000L))
    val scope = setOf("you")

    assertEquals("ชอบดื่มกาแฟ", rig.source.read(scope, "CORE|you|${mine.id}")!!.text)
    assertNull(rig.source.read(scope, "CORE|topics|${other.id}"))
    assertNull(rig.source.read(scope, "DAILY|1970-01-01|${day.id}"))
    assertNull(rig.source.read(scope, "STANDING||x"))
    for (bad in listOf("", "garbage", "CORE|you", "CORE|you|nope", "core|you|${mine.id}")) assertNull(rig.source.read(scope, bad), bad)
  }

  @Test fun allUnlockedScopeIncludesCoreDiaryAndUnlockedPagesOnly() {
    val coreYou = fact("you", "ชอบดื่มกาแฟ")
    val coreCustom = fact("coffee-notes", "ชอบดื่มกาแฟ ดริป")
    val daily = rig.memory.appendDaily(DailyEventInput("ชอบดื่มกาแฟ ตอนเช้า", Provenance.USER_TYPED, 2_000L))
    val standing = rig.memory.addStanding(NoteInput("ชอบดื่มกาแฟ คำสั่งถาวร", Provenance.USER_TYPED, 3_000L))
    val intention = rig.memory.addIntention(NoteInput("ชอบดื่มกาแฟ ตั้งใจ", Provenance.USER_TYPED, 4_000L))
    for ((i, level) in listOf(MemoryLevel.CORE to "you", MemoryLevel.DAILY to "1970-01-01").withIndex()) {
      val ref = MemoryRef(level.first, level.second, "ext$i")
      rig.index.index(IndexRecordInput(ref.key, "ชอบดื่มกาแฟ ปลอม $i", memory = IndexedMemory(ref, Provenance.EXTERNAL, 1L)))
    }
    val sysRef = MemoryRef(MemoryLevel.DAILY, "1970-01-01", "sys0")
    rig.index.index(IndexRecordInput(sysRef.key, "ชอบดื่มกาแฟ ระบบ", memory = IndexedMemory(sysRef, Provenance.SYSTEM, 1L)))

    rig.pages.putCategory(CategoryRecord("cat-1", name = "งาน\nลับ · 1", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(
      PageRecord(
        id = "p-open",
        kind = PageKind.NOTE,
        categoryId = "cat-1",
        title = "สูตรกาแฟ",
        aiExternal = true,
        createdUtcMs = 1_000L,
        updatedUtcMs = 5_000L,
      ),
    )
    rig.pages.putBlocks(
      "p-open",
      listOf(
        BlockWriteOp.Upsert(BlockRecord("b1", "p-open", sort = 1024.0, type = BlockType.H1, text = "กาแฟดริป", updatedUtcMs = 5_000L)),
        BlockWriteOp.Upsert(BlockRecord("b2", "p-open", sort = 2048.0, type = BlockType.H1, text = "กาแฟเอสเพรสโซ", updatedUtcMs = 5_000L)),
      ),
    )
    rig.pages.putPage(
      PageRecord(
        id = "p-uncat",
        kind = PageKind.JOURNAL,
        categoryId = null,
        title = "กาแฟยามเช้า",
        aiExternal = true,
        createdUtcMs = 1_000L,
        updatedUtcMs = 6_000L,
      ),
    )
    rig.pages.putBlocks(
      "p-uncat",
      listOf(BlockWriteOp.Upsert(BlockRecord("b3", "p-uncat", sort = 1024.0, text = "บันทึกกาแฟ", updatedUtcMs = 6_000L))),
    )
    rig.pageIndexer.reindexAll()

    val allScope = setOf(ExternalProjectRecord.ALL_UNLOCKED)
    val hits = rig.source.search(allScope, "กาแฟ", 20)
    assertEquals(5, hits.size)
    assertEquals(
      setOf(
        "CORE|you|${coreYou.id}",
        "CORE|coffee-notes|${coreCustom.id}",
        "DAILY|1970-01-01|${daily.id}",
        "PAGE|p-open|page",
        "PAGE|p-uncat|page",
      ),
      hits.map { it.id }.toSet(),
    )
    assertEquals("you", hits.first { it.id == "CORE|you|${coreYou.id}" }.category)
    assertEquals("coffee-notes", hits.first { it.id == "CORE|coffee-notes|${coreCustom.id}" }.category)
    assertEquals("diary", hits.first { it.id == "DAILY|1970-01-01|${daily.id}" }.category)
    assertEquals("งาน ลับ - 1", hits.first { it.id == "PAGE|p-open|page" }.category)
    assertEquals("page", hits.first { it.id == "PAGE|p-uncat|page" }.category)

    assertEquals("ชอบดื่มกาแฟ ดริป", rig.source.read(allScope, "CORE|coffee-notes|${coreCustom.id}")!!.text)
    val readDaily = rig.source.read(allScope, "DAILY|1970-01-01|${daily.id}")!!
    assertEquals("diary", readDaily.category)
    assertEquals("ชอบดื่มกาแฟ ตอนเช้า", readDaily.text)

    val readPage = rig.source.read(allScope, "PAGE|p-open|page")!!
    assertEquals("งาน ลับ - 1", readPage.category)
    assertEquals(5_000L, readPage.atEpochMs)
    assertTrue("กาแฟดริป" in readPage.text && "กาแฟเอสเพรสโซ" in readPage.text)
    assertEquals("page", rig.source.read(allScope, "PAGE|p-uncat|page")!!.category)

    assertNull(rig.source.read(allScope, "STANDING||${standing.id}"))
    assertNull(rig.source.read(allScope, "INTENTION||${intention.id}"))
    for (bad in listOf("DAILY|bad-day|x", "CORE|BAD_SLUG|x", "PAGE||page", "PAGE|p-open|", "DAILY|1970-01-01|ext1")) {
      assertNull(rig.source.read(allScope, bad), bad)
    }
  }

  @Test fun allUnlockedScopeExcludesLockedPagesAndMeetingPages() {
    rig.pages.putPage(
      PageRecord(
        id = "p-locked",
        kind = PageKind.NOTE,
        title = "โน้ตลับกาแฟ",
        aiExternal = false,
        createdUtcMs = 1_000L,
        updatedUtcMs = 2_000L,
      ),
    )
    rig.pages.putBlocks(
      "p-locked",
      listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-locked", sort = 1024.0, text = "รหัสกาแฟลับ", updatedUtcMs = 2_000L))),
    )
    val meeting = PageRecord(
      id = "p-meeting",
      kind = PageKind.MEETING,
      title = "ประชุมกาแฟ",
      createdUtcMs = 1_000L,
      updatedUtcMs = 3_000L,
    )
    assertFalse(meeting.aiExternal)
    rig.pages.putPage(meeting)
    rig.pages.putBlocks(
      "p-meeting",
      listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-meeting", sort = 1024.0, text = "บทสนทนากาแฟ", updatedUtcMs = 3_000L))),
    )
    rig.pages.putPage(
      PageRecord(
        id = "p-open",
        kind = PageKind.NOTE,
        title = "โน้ตเปิดกาแฟ",
        aiExternal = true,
        createdUtcMs = 1_000L,
        updatedUtcMs = 4_000L,
      ),
    )
    rig.pages.putBlocks(
      "p-open",
      listOf(BlockWriteOp.Upsert(BlockRecord("b3", "p-open", sort = 1024.0, text = "เมนูกาแฟ", updatedUtcMs = 4_000L))),
    )
    rig.pageIndexer.reindexAll()

    // Defense in depth: stale index hit claiming aiExternal=true for a locked or missing page
    val staleLockedRef = MemoryRef(MemoryLevel.PAGE, "p-locked", "stale")
    rig.index.index(IndexRecordInput(staleLockedRef.key, "กาแฟ ค้าง", memory = IndexedMemory(staleLockedRef, Provenance.USER_TYPED, 2_000L, aiExternal = true)))
    val missingPageRef = MemoryRef(MemoryLevel.PAGE, "p-missing", "stale")
    rig.index.index(IndexRecordInput(missingPageRef.key, "กาแฟ หาย", memory = IndexedMemory(missingPageRef, Provenance.USER_TYPED, 2_000L, aiExternal = true)))

    val hits = rig.source.search(setOf(ExternalProjectRecord.ALL_UNLOCKED), "กาแฟ", 20)
    assertEquals(listOf("PAGE|p-open|page"), hits.map { it.id })
  }

  @Test fun allUnlockedReadHonoursPageLock() {
    val page = PageRecord(
      id = "p-toggle",
      kind = PageKind.NOTE,
      title = "บันทึกกาแฟ",
      aiExternal = true,
      createdUtcMs = 1_000L,
      updatedUtcMs = 2_000L,
    )
    rig.pages.putPage(page)
    rig.pages.putBlocks(
      "p-toggle",
      listOf(BlockWriteOp.Upsert(BlockRecord("b1", "p-toggle", sort = 1024.0, text = "ดื่มกาแฟตอนเช้า", updatedUtcMs = 2_000L))),
    )
    rig.pages.putPage(
      PageRecord(
        id = "p-meeting",
        kind = PageKind.MEETING,
        title = "ประชุมลับ",
        createdUtcMs = 1_000L,
        updatedUtcMs = 2_000L,
      ),
    )
    rig.pages.putBlocks(
      "p-meeting",
      listOf(BlockWriteOp.Upsert(BlockRecord("b2", "p-meeting", sort = 1024.0, text = "ความลับ", updatedUtcMs = 2_000L))),
    )
    rig.pageIndexer.reindexAll()

    val allScope = setOf(ExternalProjectRecord.ALL_UNLOCKED)
    assertTrue("ดื่มกาแฟตอนเช้า" in rig.source.read(allScope, "PAGE|p-toggle|page")!!.text)
    assertNull(rig.source.read(allScope, "PAGE|p-meeting|page"))

    // Lock the page in PageStore without reindexing yet (debounce / race window)
    rig.pages.putPage(page.copy(aiExternal = false, updatedUtcMs = 3_000L))
    assertNull(rig.source.read(allScope, "PAGE|p-toggle|page"))
    assertTrue(rig.source.search(allScope, "กาแฟ", 10).isEmpty())

    // Even when unlocked, legacy per-category scopes cannot read PAGE items
    rig.pages.putPage(page.copy(aiExternal = true, updatedUtcMs = 4_000L))
    assertNull(rig.source.read(setOf("you"), "PAGE|p-toggle|page"))
  }
}
