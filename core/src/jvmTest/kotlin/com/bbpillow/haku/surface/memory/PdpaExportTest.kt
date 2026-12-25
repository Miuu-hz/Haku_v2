package com.bbpillow.haku.surface.memory

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.SyntheticWeek
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.expense.ExpenseKind
import com.bbpillow.haku.expense.ExpenseRecord
import com.bbpillow.haku.expense.ExpenseStore
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.mail.ImportantMailRecord
import com.bbpillow.haku.mail.ImportantMailStore
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.network.external.ExternalAccess
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalMemoryStore
import com.bbpillow.haku.network.external.ExternalNoteRecord
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.skill.ToolMemoryStore
import com.bbpillow.haku.skill.ToolResultRecord
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.chat.ChatRoute
import com.bbpillow.haku.surface.chat.RouteExampleRecord
import com.bbpillow.haku.surface.chat.RouteExampleStore
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.task.TaskStore
import com.bbpillow.haku.thinking.prep.NotificationCueRecord
import com.bbpillow.haku.thinking.prep.NotificationCueStore
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class PdpaExportTest {
  private val tz = SyntheticWeek.TZ_OFFSET_MIN
  private val fs = FakeFileSystem()
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private var n = 0
  private val files = MemoryStore(fs, "/mem".toPath()) { "r${++n}" }
  private val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(setOf("กาแฟ"))))
  private val memory = IndexedMemoryRepository(files, index)
  private val events = CaptureEventStore(db)
  private val places = PlaceStore(db)
  private val ledger = DiaryLedgerStore(db)
  private val summaries = EveningSummaryStore(fs, "/summaries".toPath())
  private val profile = ProfileStore(fs, "/profile.txt".toPath())
  private val diary = DiaryComposer(events, places, memory, ledger)
  private val connections = ConnectionStore(db)
  private val chats = ChatHistoryStore(db)
  private val routeExamples = RouteExampleStore(db)
  private val external = ExternalMemoryStore(db)
  private val expenses = ExpenseStore(db)
  private val mails = ImportantMailStore(db)
  private val cues = NotificationCueStore(db)
  private val toolMemory = ToolMemoryStore(db)
  private val at = 1_790_121_600_000L
  private val forgetAll = ForgetEverything(
    events = events,
    places = places,
    ledger = ledger,
    summaries = summaries,
    memory = memory,
    profile = profile,
    connections = connections,
    chats = chats,
    routeExamples = routeExamples,
  )
  private val presenter = TransparencyPresenter(
    memory = memory,
    forgetAll = forgetAll,
    connections = connections,
    tzOffsetMinutes = tz,
    diary = diary,
    places = places,
    tasks = TaskStore(db),
    chats = chats,
    routeExamples = routeExamples,
    external = external,
    expenses = expenses,
    importantMails = mails,
    notificationCues = cues,
    toolMemory = toolMemory,
    profile = profile,
  ) { at }

  @AfterTest fun close() = db.close()

  @Test fun exportIncludesSeededChatConversationsAndRouteExamples() {
    val msg1At = at + 60_000L
    val msg2At = at + 120_000L
    val exampleDiaryAt = at + 180_000L
    val exampleGeneralAt = at + 240_000L

    memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, "ชอบดื่มกาแฟดำ", Provenance.USER_TYPED, at))
    chats.append(
      sessionId = 10L,
      atMs = msg1At,
      answer = ChatAnswerOutput("เมื่อวานไปไหนมา", "ไปร้านกาแฟหน้าออฟฟิศค่ะ", emptyList(), ChatAnswerSource.MODEL),
    )
    chats.append(
      sessionId = 10L,
      atMs = msg2At,
      answer = ChatAnswerOutput("กินอะไรไปบ้าง", "ดื่มอเมริกาโน่เย็นค่ะ", emptyList(), ChatAnswerSource.RETRIEVAL),
    )
    chats.setPinned(10L, true)
    routeExamples.save(RouteExampleRecord("กาแฟร้านประจำชื่ออะไร", ChatRoute.DIARY, exampleDiaryAt))
    routeExamples.save(RouteExampleRecord("ภาษาอังกฤษของคำว่าเกรงใจ", ChatRoute.GENERAL, exampleGeneralAt))

    val md = presenter.exportMarkdown()

    assertTrue(md.contains("## หมวด you"), md)
    assertTrue(md.contains("ชอบดื่มกาแฟดำ"), md)

    assertTrue(md.contains("## ประวัติการสนทนา: เมื่อวานไปไหนมา (ปักหมุด)"), md)
    assertTrue(md.contains("### ${MemoryFormat.formatUtc(msg1At)} (ผู้ใช้)\n\nเมื่อวานไปไหนมา"), md)
    assertTrue(md.contains("### ${MemoryFormat.formatUtc(msg1At)} (Haku)\n\nไปร้านกาแฟหน้าออฟฟิศค่ะ"), md)
    assertTrue(md.contains("### ${MemoryFormat.formatUtc(msg2At)} (ผู้ใช้)\n\nกินอะไรไปบ้าง"), md)
    assertTrue(md.contains("### ${MemoryFormat.formatUtc(msg2At)} (Haku)\n\nดื่มอเมริกาโน่เย็นค่ะ"), md)

    assertTrue(md.contains("## ตัวอย่างการเลือกเส้นทางคำถาม"), md)
    assertTrue(md.contains("### ${MemoryFormat.formatUtc(exampleDiaryAt)} (บันทึกส่วนตัว (DIARY))\n\nกาแฟร้านประจำชื่ออะไร"), md)
    assertTrue(md.contains("### ${MemoryFormat.formatUtc(exampleGeneralAt)} (ความรู้ทั่วไป (GENERAL))\n\nภาษาอังกฤษของคำว่าเกรงใจ"), md)
  }

  @Test fun exportWithEmptyChatsAndRouteExamplesOmitsThoseHeadings() {
    val md = presenter.exportMarkdown()
    assertEquals("# Haku: ความจำทั้งหมดของคุณ", md.trim())
    assertFalse(md.contains("ประวัติการสนทนา"))
    assertFalse(md.contains("ตัวอย่างการเลือกเส้นทางคำถาม"))
    assertFalse(md.contains("AI ภายนอก"))
  }

  @Test fun exportIncludesStoredMailAndMoneyRecords() {
    expenses.add(ExpenseRecord("e1", ExpenseKind.EXPENSE, 8550L, "ค่ากาแฟ", at))
    expenses.add(ExpenseRecord("e2", ExpenseKind.INCOME, 100_000L, "ค่าจ้าง", at + 1_000L))
    mails.put(ImportantMailRecord("m1", "pkg", "Gmail", "คุณเอ", "ใบแจ้งหนี้", "กรุณาชำระ", "2026-12-25", false, at, at + 1_000L))
    mails.put(ImportantMailRecord("m2", "pkg", "Gmail", "คุณบี", "นัดส่งงาน", "พรุ่งนี้", null, false, at + 5L, at + 1_000L))
    mails.dismiss("m2") // hidden: its content is erased, so there is nothing left to export

    val md = presenter.exportMarkdown()

    assertTrue(md.contains("## รายรับรายจ่าย\n- ${MemoryFormat.formatUtc(at)} · รายจ่าย 85.50 บาท · ค่ากาแฟ"), md)
    assertTrue(md.contains("· รายรับ 1000 บาท · ค่าจ้าง"), md)
    assertTrue(md.contains("### ใบแจ้งหนี้\n- ผู้ส่ง: คุณเอ (Gmail) · ${MemoryFormat.formatUtc(at)} · กำหนด 2026-12-25\n\nกรุณาชำระ"), md)
    assertFalse(md.contains("นัดส่งงาน") || md.contains("พรุ่งนี้"), md)
  }

  @Test fun exportIncludesNicknameNotificationCuesAndKeptToolResults() {
    profile.save(profile.load().let { it.copy(style = it.style.copy(nickname = "เอ")) })
    cues.put(NotificationCueRecord("q1", "pkg", "LINE", "คุณบี", "ส่งใบเสนอราคา", "2026-12-25", at - 1_000L, at + 1_000L))
    toolMemory.put(ToolResultRecord("k1", "erp.example.com", "stock", mapOf("sku" to "A1"), "เหลือ 12 ชิ้น", at, at + 1_000L))

    val md = presenter.exportMarkdown()

    assertTrue(md.contains("ชื่อที่ให้ Haku เรียก: เอ"), md)
    assertTrue(md.contains("LINE · คุณบี: ส่งใบเสนอราคา · กำหนด 2026-12-25"), md)
    assertTrue(md.contains("### erp.example.com · stock"), md)
    assertTrue(md.contains("- คำขอ: sku=A1\nเหลือ 12 ชิ้น"), md)
  }

  @Test fun exportListsOutsideAiSharingWithoutQueryText() {
    external.putProject(ExternalProjectRecord("p1", "งานกาแฟ", setOf("topics", "you"), ExternalAccess.READ_PROPOSE, at))
    external.putConnection(ExternalConnectionRecord("c1", "Claude", setOf("p1"), at))
    external.addNote(ExternalNoteRecord("n1", "c1", "p1", "ลองร้านใหม่ซอย 5", at + 1_000L))
    external.appendLog(ExternalAccessLogRecord(at + 2_000L, "c1", "p1", "search", ExternalOutcome.OK, 321))

    val md = presenter.exportMarkdown()

    assertTrue(md.contains("## โปรเจกต์ที่แชร์ให้ AI ภายนอก\n- งานกาแฟ: หมวด topics, you · สิทธิ์ READ_PROPOSE"), md)
    assertTrue(md.contains("## การเชื่อมต่อ AI ภายนอก\n- Claude (${MemoryFormat.formatUtc(at)}) · ใช้งานอยู่ · โปรเจกต์: งานกาแฟ"), md)
    assertTrue(md.contains("(Claude · งานกาแฟ)\n\nลองร้านใหม่ซอย 5"), md)
    assertTrue(md.contains("· Claude · งานกาแฟ · search · OK · 321 ตัวอักษร"), md)
  }
}
