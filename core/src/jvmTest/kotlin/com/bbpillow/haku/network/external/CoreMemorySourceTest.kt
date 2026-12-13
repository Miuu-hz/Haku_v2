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
import com.bbpillow.haku.page.summary.SummaryMeta
import com.bbpillow.haku.page.summary.SummarySource
import com.bbpillow.haku.page.summary.SummaryStatus
import com.bbpillow.haku.page.summary.SummaryWriter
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

  @Test fun listCategoriesReturnsPageTreeCoreAndDailyWithLockedCountsAndNoLockedTitles() {
    fact("you", "ชอบดื่มกาแฟ", Provenance.USER_TYPED)
    fact("topics", "กาแฟดริป", Provenance.INFERRED_FROM_USER_DATA)
    fact("coffee-notes", "คั่วอ่อน", Provenance.USER_TYPED)
    rig.memory.appendDaily(DailyEventInput("แวะร้านกาแฟ", Provenance.USER_TYPED, 1_790_035_200_000L)) // 2026-09-22
    rig.memory.appendDaily(DailyEventInput("บันทึกที่ต้องกรอง", Provenance.EXTERNAL, 1_790_035_201_000L))
    rig.memory.appendDaily(DailyEventInput("บันทึกระบบ", Provenance.SYSTEM, 1_790_035_202_000L))
    rig.memory.appendDaily(DailyEventInput("เดินเล่น", Provenance.INFERRED_FROM_USER_DATA, 1_790_121_600_000L)) // 2026-09-23
    rig.memory.appendDaily(DailyEventInput("วันที่มีแค่ระบบ", Provenance.SYSTEM, 1_790_208_000_000L)) // 2026-09-24

    rig.pages.putCategory(CategoryRecord("cat-work", name = "งาน", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putCategory(CategoryRecord("cat-meet", parentId = "cat-work", name = "ประชุม", sort = 2.0, createdUtcMs = 1_000L))
    rig.pages.putCategory(CategoryRecord("cat-locked", name = "สุขภาพ", sort = 3.0, createdUtcMs = 1_000L))

    rig.pages.putPage(PageRecord("p-note", PageKind.NOTE, "cat-work", "แผนงานเปิดร้าน", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 10L))
    rig.pages.putPage(PageRecord("p-meet-open", PageKind.MEETING, "cat-meet", "ประชุมร้านกาแฟ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 20L))
    rig.pages.putPage(PageRecord("p-meet-lock", PageKind.MEETING, "cat-meet", "ชื่อประชุมลับสุดยอด", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 30L))
    rig.pages.putPage(PageRecord("p-health-lock", PageKind.NOTE, "cat-locked", "ผลตรวจลับเฉพาะ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 40L))
    rig.pages.putPage(PageRecord("p-uncat", PageKind.NOTE, null, "โน้ตไม่มีหมวด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 50L))
    rig.pages.putPage(PageRecord("p-journal", PageKind.JOURNAL, null, "บันทึกวันนี้", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 60L))
    rig.pages.putPage(PageRecord("p-task-lock", PageKind.TASK, null, "งานลับ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 70L))

    val out = rig.source.listCategories(setOf(ExternalProjectRecord.ALL_UNLOCKED), limit = 100)
    assertNull(out.nextCursor)
    assertEquals(3, out.totalLockedCount)

    val byKey = out.categories.associateBy { it.key }
    assertEquals(ExternalCategoryOutput("page:cat-work", "page", "งาน", null, count = 1, lockedCount = 0), byKey["page:cat-work"])
    assertEquals(ExternalCategoryOutput("page:cat-meet", "page", "ประชุม", "page:cat-work", count = 1, lockedCount = 1), byKey["page:cat-meet"])
    assertEquals(ExternalCategoryOutput("page:cat-locked", "page", "สุขภาพ", null, count = 0, lockedCount = 1), byKey["page:cat-locked"])
    assertEquals(ExternalCategoryOutput("page:uncategorized", "page", "ไม่มีหมวด", null, count = 1, lockedCount = 0), byKey["page:uncategorized"])
    assertEquals(ExternalCategoryOutput("page:journal", "page", "หน้าบันทึกประจำวัน", null, count = 1, lockedCount = 0), byKey["page:journal"])
    assertEquals(ExternalCategoryOutput("page:task", "page", "หน้างาน", null, count = 0, lockedCount = 1), byKey["page:task"])

    assertEquals("ตัวคุณ", byKey["core:you"]!!.name)
    assertEquals(1, byKey["core:you"]!!.count)
    assertEquals("เรื่องที่สนใจ", byKey["core:topics"]!!.name)
    assertEquals("ด้านของชีวิต", byKey["core:areas"]!!.name)
    assertEquals("โครงการ", byKey["core:projects"]!!.name)
    assertEquals("coffee-notes", byKey["core:coffee-notes"]!!.name)

    assertEquals(ExternalCategoryOutput("daily", "daily", "บันทึกรายวัน", null, count = 2, lockedCount = 0), byKey["daily"])
    val dailyKids = out.categories.filter { it.parentKey == "daily" }
    assertEquals(listOf("daily:2026-09-23", "daily:2026-09-22"), dailyKids.map { it.key })
    assertEquals(listOf(1, 1), dailyKids.map { it.count })

    val dump = out.toString()
    assertFalse(dump.contains("ชื่อประชุมลับสุดยอด"))
    assertFalse(dump.contains("ผลตรวจลับเฉพาะ"))
    assertFalse(dump.contains("งานลับ"))
  }

  @Test fun listCategoriesHonoursLegacyCoreOnlyScope() {
    fact("you", "ชอบกาแฟ")
    fact("topics", "เรื่องอื่น")
    rig.memory.appendDaily(DailyEventInput("ไดอารี", Provenance.USER_TYPED, 1_790_121_600_000L))
    rig.pages.putPage(PageRecord("p-lock", PageKind.NOTE, null, "ลับ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 1L))
    rig.pages.putPage(PageRecord("p-open", PageKind.NOTE, null, "เปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 2L))

    val scope = setOf("you")
    val cats = rig.source.listCategories(scope, limit = 50)
    assertEquals(0, cats.totalLockedCount)
    assertEquals(listOf("core:you"), cats.categories.map { it.key })
    assertEquals("ตัวคุณ", cats.categories.single().name)
    assertEquals(1, cats.categories.single().count)

    assertNull(rig.source.listItems(scope, "core:topics"))
    assertNull(rig.source.listItems(scope, "daily"))
    assertNull(rig.source.listItems(scope, "page:uncategorized"))
    assertEquals(1, rig.source.listItems(scope, "core:you")!!.items.size)
  }

  @Test fun listItemsFiltersProvenanceExcludesLockedPagesAndPaginates() {
    val longThai = "\n  \n" + "ก่ำ".repeat(45) + "\nบรรทัดที่สอง"
    val f1 = rig.memory.writeCoreFact(CoreFactInput("you", longThai, Provenance.USER_TYPED, 2_000L))
    val f2 = rig.memory.writeCoreFact(CoreFactInput("you", "ชอบชาเขียว", Provenance.INFERRED_FROM_USER_DATA, 3_000L))
    rig.memory.writeCoreFact(CoreFactInput("you", "ข้อมูลเก่า", Provenance.USER_TYPED, 1_000L))

    val corePage1 = rig.source.listItems(setOf("you"), "core:you", cursor = null, limit = 2)!!
    assertEquals(listOf("CORE|you|${f2.id}", "CORE|you|${f1.id}"), corePage1.items.map { it.id })
    assertEquals("CORE", corePage1.items[0].kind)
    assertEquals("i:2", corePage1.nextCursor)
    val truncatedTitle = corePage1.items[1].title
    assertTrue(truncatedTitle.endsWith("…"))
    assertTrue(truncatedTitle.length <= 81)
    assertFalse(truncatedTitle.contains('\n'))

    val corePage2 = rig.source.listItems(setOf("you"), "core:you", cursor = corePage1.nextCursor, limit = 2)!!
    assertEquals(1, corePage2.items.size)
    assertNull(corePage2.nextCursor)

    val dayMs = 1_790_121_600_000L // 2026-09-23
    val dOk = rig.memory.appendDaily(DailyEventInput("บันทึกผู้ใช้", Provenance.USER_TYPED, dayMs))
    rig.memory.appendDaily(DailyEventInput("บันทึกภายนอก", Provenance.EXTERNAL, dayMs + 1))
    rig.memory.appendDaily(DailyEventInput("บันทึกระบบ", Provenance.SYSTEM, dayMs + 2))

    val allScope = setOf(ExternalProjectRecord.ALL_UNLOCKED)
    val dailyItems = rig.source.listItems(allScope, "daily:2026-09-23")!!
    assertEquals(listOf("DAILY|2026-09-23|${dOk.id}"), dailyItems.items.map { it.id })
    assertEquals("DAILY", dailyItems.items.single().kind)
    assertEquals("diary", dailyItems.items.single().category)

    rig.pages.putCategory(CategoryRecord("cat-m", name = "ประชุม", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(PageRecord("m1", PageKind.MEETING, "cat-m", "ประชุม 1", aiExternal = true, day = "2026-09-23", createdUtcMs = 1L, updatedUtcMs = 100L))
    rig.pages.putPage(PageRecord("m2", PageKind.MEETING, "cat-m", "", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 200L))
    rig.pages.putPage(PageRecord("m-lock", PageKind.MEETING, "cat-m", "ประชุมลับห้ามรั่ว", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 300L))

    val meetPage1 = rig.source.listItems(allScope, "page:cat-m", limit = 1)!!
    assertEquals(1, meetPage1.lockedCount)
    assertEquals(listOf("PAGE|m2|page"), meetPage1.items.map { it.id })
    assertEquals("ไม่มีชื่อ", meetPage1.items.single().title)
    assertEquals("MEETING", meetPage1.items.single().kind)
    assertEquals("i:1", meetPage1.nextCursor)

    val meetPage2 = rig.source.listItems(allScope, "page:cat-m", cursor = meetPage1.nextCursor, limit = 1)!!
    assertEquals(1, meetPage2.lockedCount)
    assertEquals(listOf("PAGE|m1|page"), meetPage2.items.map { it.id })
    assertNull(meetPage2.nextCursor)
    assertFalse((meetPage1.items + meetPage2.items).toString().contains("ประชุมลับห้ามรั่ว"))

    for (bad in listOf("", "unknown", "page:missing", "daily:bad", "core:BAD_SLUG", "core:missing")) {
      assertNull(rig.source.listItems(allScope, bad), bad)
    }
  }

  @Test fun readReturnsKindAndTitleForUnlockedPageAndNullForLocked() {
    val c = fact("you", "บรรทัดแรกของความจำ\nบรรทัดสอง")
    val d = rig.memory.appendDaily(DailyEventInput("บันทึกประจำวัน", Provenance.USER_TYPED, 1_790_121_600_000L))
    rig.pages.putCategory(CategoryRecord("cat-m", name = "ประชุม", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(PageRecord("p-note", PageKind.NOTE, "cat-m", "โน้ตเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 10L))
    rig.pages.putPage(PageRecord("p-meet", PageKind.MEETING, "cat-m", "", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 20L))
    rig.pages.putPage(PageRecord("p-lock", PageKind.MEETING, "cat-m", "ประชุมลับ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 30L))

    val scope = setOf(ExternalProjectRecord.ALL_UNLOCKED)
    val coreOut = rig.source.read(scope, "CORE|you|${c.id}")!!
    assertEquals("CORE", coreOut.kind)
    assertEquals("บรรทัดแรกของความจำ", coreOut.title)

    val dailyOut = rig.source.read(scope, "DAILY|2026-09-23|${d.id}")!!
    assertEquals("DAILY", dailyOut.kind)
    assertEquals("บันทึกประจำวัน", dailyOut.title)

    val noteOut = rig.source.read(scope, "PAGE|p-note|page")!!
    assertEquals("NOTE", noteOut.kind)
    assertEquals("โน้ตเปิด", noteOut.title)

    val meetOut = rig.source.read(scope, "PAGE|p-meet|page")!!
    assertEquals("MEETING", meetOut.kind)
    assertEquals("ไม่มีชื่อ", meetOut.title)

    assertNull(rig.source.read(scope, "PAGE|p-lock|page"))
  }

  @Test fun listItemsUsesLocalTzOffsetMinutesForDates() {
    val utcEveningMs = 1_790_100_000_000L // 2026-09-22T18:00:00Z = 2026-09-23 01:00 ICT (UTC+7)
    rig.memory.writeCoreFact(CoreFactInput("you", "ดื่มกาแฟดึก", Provenance.USER_TYPED, utcEveningMs))
    rig.pages.putCategory(CategoryRecord("cat-tz", name = "ทั่วไป", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(
      PageRecord("p-tz", PageKind.NOTE, "cat-tz", "โน้ตดึก", aiExternal = true, createdUtcMs = 1_000L, updatedUtcMs = utcEveningMs),
    )

    val allScope = setOf(ExternalProjectRecord.ALL_UNLOCKED)
    assertEquals("2026-09-22", rig.source.listItems(allScope, "core:you")!!.items.single().day)
    assertEquals("2026-09-22", rig.source.listItems(allScope, "page:cat-tz")!!.items.single().day)

    val bangkokSource = CoreMemorySource(rig.memory, rig.index, rig.pages, tzOffsetMinutes = 7 * 60)
    assertEquals("2026-09-23", bangkokSource.listItems(allScope, "core:you")!!.items.single().day)
    assertEquals("2026-09-23", bangkokSource.listItems(allScope, "page:cat-tz")!!.items.single().day)
  }

  @Test fun summaryPagesAreExcludedFromCountsAndGateOnSourceLocks() {
    rig.pages.putCategory(CategoryRecord("cat-s", name = "งานกาแฟ", sort = 1.0, createdUtcMs = 1_000L))
    rig.pages.putPage(PageRecord("p-open-1", PageKind.NOTE, "cat-s", "โน้ตเปิดกาแฟ 1", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 10L))
    rig.pages.putPage(PageRecord("p-open-2", PageKind.MEETING, "cat-s", "ประชุมเปิดกาแฟ 2", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 20L))
    rig.pages.putPage(PageRecord("p-lock-src", PageKind.NOTE, "cat-s", "โน้ตลับกาแฟ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 30L))
    rig.pages.putPage(PageRecord("p-journal", PageKind.JOURNAL, null, "ไดอารีเปิด", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 40L))
    rig.pages.putPage(PageRecord("p-task", PageKind.TASK, null, "งานลับ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 50L))

    // SUMMARY page 1: directly locked
    rig.pages.putPage(PageRecord("sum-locked", PageKind.SUMMARY, "cat-s", "สรุปหมวดลับกาแฟ", aiExternal = false, createdUtcMs = 1L, updatedUtcMs = 60L))
    rig.pages.putBlocks(
      "sum-locked",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs1",
            pageId = "sum-locked",
            sort = 1024.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุปกาแฟที่ล็อกไว้",
            props = SummaryMeta("cat-s", SummaryWriter.EXTERNAL, SummaryStatus.FRESH, "สรุปกาแฟที่ล็อกไว้", listOf(SummarySource("p-open-1", "fp1"))).encode(),
            updatedUtcMs = 60L,
          ),
        ),
      ),
    )

    // SUMMARY page 2: page unlocked, but references a locked source page
    rig.pages.putPage(PageRecord("sum-mixed", PageKind.SUMMARY, "cat-s", "สรุปหมวดผสมกาแฟ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 70L))
    rig.pages.putBlocks(
      "sum-mixed",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs2",
            pageId = "sum-mixed",
            sort = 1024.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุปกาแฟที่มีหน้าลับปน",
            props = SummaryMeta(
              "cat-s",
              SummaryWriter.EXTERNAL,
              SummaryStatus.FRESH,
              "สรุปกาแฟที่มีหน้าลับปน",
              listOf(SummarySource("p-open-1", "fp1"), SummarySource("p-lock-src", "fp2")),
            ).encode(),
            updatedUtcMs = 70L,
          ),
        ),
      ),
    )

    // SUMMARY page 3: unlocked and ALL sources are unlocked and present
    rig.pages.putPage(PageRecord("sum-open", PageKind.SUMMARY, "cat-s", "สรุปหมวดเปิดกาแฟ", aiExternal = true, createdUtcMs = 1L, updatedUtcMs = 80L))
    rig.pages.putBlocks(
      "sum-open",
      listOf(
        BlockWriteOp.Upsert(
          BlockRecord(
            id = "bs3",
            pageId = "sum-open",
            sort = 1024.0,
            type = BlockType.HAKU_SUMMARY,
            text = "สรุปกาแฟที่เปิดทั้งหมด",
            props = SummaryMeta(
              "cat-s",
              SummaryWriter.EXTERNAL,
              SummaryStatus.FRESH,
              "สรุปกาแฟที่เปิดทั้งหมด",
              listOf(SummarySource("p-open-1", "fp1"), SummarySource("p-open-2", "fp2")),
            ).encode(),
            updatedUtcMs = 80L,
          ),
        ),
      ),
    )

    rig.pageIndexer.reindexAll()
    // Defense-in-depth: stale index hit claiming aiExternal=true on sum-mixed
    val staleSumRef = MemoryRef(MemoryLevel.PAGE, "sum-mixed", "stale")
    rig.index.index(IndexRecordInput(staleSumRef.key, "กาแฟ สรุปลับ", memory = IndexedMemory(staleSumRef, Provenance.USER_TYPED, 70L, aiExternal = true)))

    val allScope = setOf(ExternalProjectRecord.ALL_UNLOCKED)
    val cats = rig.source.listCategories(allScope, limit = 100)
    assertEquals(cats.categories.sumOf { it.lockedCount }, cats.totalLockedCount)
    assertEquals(2, cats.totalLockedCount) // p-lock-src + p-task; SUMMARY pages excluded

    val catRow = cats.categories.single { it.key == "page:cat-s" }
    assertEquals(2, catRow.count) // p-open-1 + p-open-2 only
    assertEquals(1, catRow.lockedCount) // p-lock-src only

    val catItems = rig.source.listItems(allScope, "page:cat-s")!!
    assertEquals(1, catItems.lockedCount)
    assertEquals(setOf("PAGE|p-open-2|page", "PAGE|p-open-1|page"), catItems.items.map { it.id }.toSet())
    assertFalse(catItems.items.any { it.kind == PageKind.SUMMARY.name })

    // Locked or source-locked SUMMARY pages are rejected by search & read
    val searchHits = rig.source.search(allScope, "กาแฟ", 20)
    assertFalse(searchHits.any { it.id == "PAGE|sum-locked|page" || it.id == "PAGE|sum-mixed|page" || it.id == "PAGE|p-lock-src|page" })
    assertNull(rig.source.read(allScope, "PAGE|sum-locked|page"))
    assertNull(rig.source.read(allScope, "PAGE|sum-mixed|page"))

    // Unlocked SUMMARY page with all unlocked sources passes read
    val openSummary = rig.source.read(allScope, "PAGE|sum-open|page")!!
    assertEquals(PageKind.SUMMARY.name, openSummary.kind)
    assertTrue("สรุปกาแฟที่เปิดทั้งหมด" in openSummary.text)
  }
}
