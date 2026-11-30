package com.bbpillow.haku.surface.memory

import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.capture.diary.FakePlaces
import com.bbpillow.haku.thinking.summary.FakeSummaries
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.network.ConnectionRepository
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.task.TaskProposalRecord
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class TransparencyPresenterTest {
  private var n = 0
  private val memory = MemoryStore(FakeFileSystem(), "/mem".toPath()) { "f${++n}" }
  private val sep23 = 1_790_121_600_000L // 2026-09-23 00:00 UTC
  private val connections = FakeConnections()
  private val tasks = FakeTasksRepo()
  private val forget = ForgetEverything(FakeEvents(emptyList()), FakePlaces(emptyList()), FakeLedger(), FakeSummaries(), memory, ProfileStore(FakeFileSystem(), "/p.txt".toPath()), connections, tasks = tasks)
  private val places = FakePlaces(listOf(PlaceRecord("p1", 1.0, 2.0, label = "ร้านกาแฟ", confirmed = true)))
  private val ledger = FakeLedger()
  private val diary = DiaryComposer(FakeEvents(emptyList()), places, memory, ledger)
  private val presenter = TransparencyPresenter(memory, forget, connections, 420, diary, places, tasks) { sep23 }

  @Test fun categoriesAreThaiWithCountsAndProvenance() {
    memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, "ชอบกาแฟไม่หวาน", Provenance.USER_TYPED, sep23))
    memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, "เข้างานราว 08:45", Provenance.INFERRED_FROM_USER_DATA, sep23))
    val state = presenter.load()
    assertEquals(listOf("ตัวคุณ", "เรื่องที่สนใจ", "ด้านของชีวิต", "โครงการ"), state.categories.map { it.title })
    val you = state.categories.first()
    assertEquals(2, you.count)
    assertEquals(MemoryFact(CoreCategories.YOU, "f1", "ชอบกาแฟไม่หวาน", "23 ก.ย.", Provenance.USER_TYPED), you.facts[0])
    assertEquals(0, state.egressToday)
  }

  @Test fun forgetRemovesTheFactForGood() {
    memory.writeCoreFact(CoreFactInput(CoreCategories.TOPICS, "สุขภาพ", Provenance.USER_TYPED, sep23))
    val fact = presenter.load().categories[1].facts.single()
    val after = presenter.forget(fact)
    assertEquals(0, after.categories[1].count)
    assertTrue(TransparencyPresenter(memory, forget, connections, 420, diary, places, tasks) { sep23 }.load().categories.all { it.facts.isEmpty() })
  }

  @Test fun standingInstructionsAreListedAddedAndDeleted() {
    assertEquals(null, presenter.addStanding("  \n "))
    val added = presenter.addStanding("ตอบสั้นๆ\nไม่ต้องทวนคำถาม")!!
    assertEquals(listOf("ตอบสั้นๆ ไม่ต้องทวนคำถาม"), added.standing.map { it.text })
    assertEquals(Provenance.USER_TYPED, memory.readStanding().single().provenance)
    assertTrue(presenter.deleteStanding(added.standing.single().id).standing.isEmpty())
  }

  @Test fun lineTypesTheDiaryStoppedWritingCanBeResumed() {
    listOf("ARRIVE:p1", "DEPART:gone", "CALENDAR:standup").forEach { type ->
      repeat(3) { i ->
        ledger.recordWritten("$type-$i", "2026-09-2$i", "r$type$i", type)
        ledger.markDeleted("$type-$i", countsAsStrike = true)
      }
    }
    assertEquals(setOf("ถึง ร้านกาแฟ", "ออกจาก สถานที่ที่ยังไม่มีชื่อ", "นัด “standup”"), presenter.load().stoppedLines.map { it.text }.toSet())
    val left = presenter.resumeLine("ARRIVE:p1").stoppedLines.map { it.typeKey }
    assertEquals(setOf("DEPART:gone", "CALENDAR:standup"), left.toSet())
  }

  @Test fun unknownCategoryFallsBackToItsSlugAndDescription() {
    memory.writeCoreFact(CoreFactInput("move-condo", "ย้ายคอนโดเดือนหน้า", Provenance.USER_TYPED, sep23))
    val c = presenter.load().categories.last()
    assertEquals("move-condo", c.title)
    assertEquals(1, c.count)
  }

  @Test fun forgetCategoryRemovesItsFileAndLeavesOthers() {
    memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, "ชอบกาแฟ", Provenance.USER_TYPED, sep23))
    memory.writeCoreFact(CoreFactInput(CoreCategories.TOPICS, "สุขภาพ", Provenance.USER_TYPED, sep23))
    val after = presenter.forgetCategory(CoreCategories.YOU)
    assertEquals(0, after.categories.first().count)
    assertEquals(1, after.categories[1].count)
    assertTrue(memory.readCategory(CoreCategories.YOU).isEmpty())
  }

  @Test fun exportHasEveryRecordTextExactly() {
    val texts = listOf("ชอบกาแฟไม่หวาน", "บรรทัดแรก\nบรรทัดสอง # ไม่ใช่หัวข้อ", "emoji \uD83D\uDE00 \"quoted\" `code`")
    memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, texts[0], Provenance.USER_TYPED, sep23))
    memory.writeCoreFact(CoreFactInput("move-condo", texts[1], Provenance.USER_TYPED, sep23))
    memory.addStanding(NoteInput(texts[2], Provenance.USER_TYPED, sep23))
    memory.appendDaily(DailyEventInput("08:00 ออกจากบ้าน", Provenance.INFERRED_FROM_USER_DATA, sep23))
    memory.addIntention(NoteInput("โทรหาหมอ", Provenance.USER_TYPED, sep23))
    memory.writeDreamReport("2026-09-23", "รายงานความฝัน")
    val md = presenter.exportMarkdown()
    (texts + listOf("08:00 ออกจากบ้าน", "โทรหาหมอ", "รายงานความฝัน")).forEach { assertTrue(md.contains(it), it) }
    assertTrue(md.contains(Provenance.USER_TYPED.key))
  }

  @Test fun exportOfEmptyMemoryIsJustTheTitle() {
    assertEquals("# Haku: ความจำทั้งหมดของคุณ", presenter.exportMarkdown().trim())
  }

  @Test fun dreamReportsListLatestNightsFirstAndCapped() {
    for (d in 1..9) memory.writeDreamReport("2026-09-0$d", "รายงานคืน $d")
    val reports = presenter.load().dreamReports
    assertEquals(7, reports.size)
    assertEquals("2026-09-09", reports.first().day)
    assertEquals("รายงานคืน 9", reports.first().text)
    assertEquals("2026-09-03", reports.last().day)
  }

  @Test fun dreamLedgerIsNeverShownAsAReport() {
    memory.writeDreamReport(com.bbpillow.haku.memory.DREAM_LEDGER_DAY, "P	key	you	f1")
    assertTrue(presenter.load().dreamReports.isEmpty())
    memory.writeDreamReport("2026-09-23", "รายงานจริง")
    assertEquals(listOf("รายงานจริง"), presenter.load().dreamReports.map { it.text })
  }

  @Test fun connectionsShowLastThirtyDaysWithTotals() {
    val url = "https://huggingface.co/google/m/resolve/c/m.litertlm?download=true"
    connections.add(ConnectionRecord.of(sep23 - 31 * 86_400_000L, url, ConnectionPurpose.MODEL_DOWNLOAD, 9, null, "สำเร็จ"))
    connections.add(ConnectionRecord.of(sep23 - 3_600_000L, url, ConnectionPurpose.MODEL_DOWNLOAD, 2_600_000_000, null, "สำเร็จ"))
    connections.add(ConnectionRecord.of(sep23 - 60_000L, url, ConnectionPurpose.MODEL_DOWNLOAD, null, null, "หยุดไว้"))
    val state = presenter.load()
    assertEquals(
      listOf(
        ConnectionItem("23 ก.ย. 06:59", "huggingface.co", "ดาวน์โหลดโมเดล AI ลงเครื่อง", null, "หยุดไว้"),
        ConnectionItem("23 ก.ย. 06:00", "huggingface.co", "ดาวน์โหลดโมเดล AI ลงเครื่อง", "2.6 GB", "สำเร็จ"),
      ),
      state.connections,
    )
    assertEquals("30 วันล่าสุด 2 ครั้ง · รับเข้า 2.6 GB · ข้อมูลส่วนตัวที่ส่งออก 0 ไบต์", state.connectionsTotal)
    assertEquals(0, state.egressToday, "a model download sends no personal data")
  }

  @Test fun noConnectionsMeansZeroEverything() {
    assertEquals("30 วันล่าสุด 0 ครั้ง · รับเข้า 0 ไบต์ · ข้อมูลส่วนตัวที่ส่งออก 0 ไบต์", presenter.load().connectionsTotal)
  }

  @Test fun forgetEverythingClearsTheConnectionLog() {
    connections.add(ConnectionRecord.of(sep23, "https://huggingface.co/x", ConnectionPurpose.MODEL_DOWNLOAD, 1, null, "สำเร็จ"))
    assertTrue(presenter.forgetEverything().connections.isEmpty())
  }

  @Test fun exportAndForgetEverythingIncludeDelegatedTasksRepliesAndProposals() {
    val taskRepo = FakeTasksRepo()
    taskRepo.put(
      TaskRecord(
        id = "t-1",
        title = "ส่งใบเสนอราคา",
        dueUtcMs = null,
        important = true,
        createdUtcMs = sep23,
        status = TaskStatus.ACCEPTED,
        assigneeName = "น้องซี",
        assigneePhone = "+66812345678",
        code = "H7K2",
        replyText = "รับทราบ เดี๋ยวส่งพรุ่งนี้ค่ะ",
        replyUtcMs = sep23 + 60_000L,
        replyApp = "Google Messages",
      ),
    )
    taskRepo.putProposal(
      TaskProposalRecord(
        id = "p-1",
        tag = "กาแฟ",
        title = "เช็กสต็อกกาแฟ",
        sender = "พี่เอก",
        appName = "Google Messages",
        createdUtcMs = sep23,
      ),
    )

    val forgetWithTasks = ForgetEverything(
      FakeEvents(emptyList()),
      FakePlaces(emptyList()),
      FakeLedger(),
      FakeSummaries(),
      memory,
      ProfileStore(FakeFileSystem(), "/p2.txt".toPath()),
      connections,
      tasks = taskRepo,
    )
    val presenterWithTasks = TransparencyPresenter(memory, forgetWithTasks, connections, 420, diary, places, taskRepo) { sep23 }

    val exportedBefore = presenterWithTasks.exportMarkdown()
    assertTrue("## งานและการติดตาม" in exportedBefore)
    assertTrue("ส่งใบเสนอราคา" in exportedBefore)
    assertTrue("#H7K2" in exportedBefore)
    assertTrue("น้องซี" in exportedBefore)
    assertTrue("+66812345678" in exportedBefore)
    assertTrue("รับทราบ เดี๋ยวส่งพรุ่งนี้ค่ะ" in exportedBefore)
    assertTrue("Google Messages" in exportedBefore)
    assertTrue("รับแล้ว" in exportedBefore)
    assertTrue("## ข้อเสนองานจากข้อความ" in exportedBefore)
    assertTrue("#กาแฟ" in exportedBefore)
    assertTrue("เช็กสต็อกกาแฟ" in exportedBefore)
    assertTrue("พี่เอก" in exportedBefore)

    presenterWithTasks.forgetEverything()
    assertTrue(taskRepo.all().isEmpty())
    assertTrue(taskRepo.proposals().isEmpty())

    val exportedAfter = presenterWithTasks.exportMarkdown()
    assertFalse("ส่งใบเสนอราคา" in exportedAfter)
    assertFalse("รับทราบ เดี๋ยวส่งพรุ่งนี้ค่ะ" in exportedAfter)
    assertFalse("H7K2" in exportedAfter)
    assertFalse("+66812345678" in exportedAfter)
    assertFalse("เช็กสต็อกกาแฟ" in exportedAfter)
  }
}

private class FakeTasksRepo : TaskRepository {
  private val rows = linkedMapOf<String, TaskRecord>()
  private val proposalRows = linkedMapOf<String, TaskProposalRecord>()
  override fun all(): List<TaskRecord> = rows.values.toList()
  override fun find(id: String): TaskRecord? = rows[id]
  override fun put(record: TaskRecord) { rows[record.id] = record }
  override fun delete(id: String) { rows.remove(id) }
  override fun deleteDoneBefore(cutoffUtcMs: Long): Int = 0
  override fun clear() {
    rows.clear()
    proposalRows.clear()
  }
  override fun proposals(): List<TaskProposalRecord> = proposalRows.values.toList()
  override fun findProposal(id: String): TaskProposalRecord? = proposalRows[id]
  override fun putProposal(record: TaskProposalRecord) { proposalRows[record.id] = record }
  override fun deleteProposal(id: String) { proposalRows.remove(id) }
}

internal class FakeConnections : ConnectionRepository {
  private val rows = mutableListOf<ConnectionRecord>()
  override fun add(record: ConnectionRecord) { rows += record }
  override fun since(fromEpochMs: Long) = rows.filter { it.atEpochMs >= fromEpochMs }.sortedByDescending { it.atEpochMs }
  override fun clear() = rows.clear()

  @Test fun filterCategoriesKeepsOnlyMatchingFacts() {
    val fact = { id: String, text: String -> MemoryFact("people", id, text, "", Provenance.USER_TYPED) }
    val people = MemoryCategoryItem("people", "คน", "d", 2, listOf(fact("1", "น้องมะลิ ชอบกาแฟ"), fact("2", "พี่ต้น")))
    val places = MemoryCategoryItem("places", "สถานที่", "d", 1, listOf(fact("3", "ร้านกาแฟหน้าปาก ซอย")))
    val out = filterCategories(listOf(people, places), "กาแฟ")
    assertEquals(listOf("people", "places"), out.map { it.slug })
    assertEquals(listOf(1, 1), out.map { it.count })
    assertEquals(listOf("คน"), filterCategories(listOf(people, places), "คน").map { it.title })
    assertTrue(filterCategories(listOf(people, places), "ไม่มี").isEmpty())
    assertEquals(listOf(people, places), filterCategories(listOf(people, places), "  "))
  }
}
