package com.bbpillow.haku.surface.memory

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.SyntheticWeek
import com.bbpillow.haku.capture.diary.DiaryComposeInput
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.mail.ImportantMailRecord
import com.bbpillow.haku.mail.ImportantMailStore
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DREAM_LEDGER_DAY
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.surface.onboarding.ActiveModel
import com.bbpillow.haku.surface.onboarding.ModelChoice
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.surface.plan.AppointmentImportance
import com.bbpillow.haku.surface.plan.AppointmentImportanceStore
import com.bbpillow.haku.surface.plan.AppointmentInviteStore
import com.bbpillow.haku.surface.plan.AppointmentNoteStore
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.thinking.summary.EveningSummaryRecord
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import com.bbpillow.haku.thinking.summary.SummarySource
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class MemOffers(records: List<PendingOfferRecord> = emptyList()) : PendingOfferRepository {
  val rows = records.toMutableList()
  override fun active(nowUtcMs: Long): List<PendingOfferRecord> = rows.filter { it.expiresUtcMs > nowUtcMs }
  override fun find(id: String): PendingOfferRecord? = rows.firstOrNull { it.id == id }
  override fun put(record: PendingOfferRecord) {
    rows.removeAll { it.dedupeKey == record.dedupeKey }
    rows.add(record)
  }
  override fun delete(id: String) { rows.removeAll { it.id == id } }
  override fun deleteExpired(nowUtcMs: Long): Int {
    val before = rows.size
    rows.removeAll { it.expiresUtcMs <= nowUtcMs }
    return before - rows.size
  }
  override fun clear() { rows.clear() }
}

private class MemTasks(records: List<TaskRecord> = emptyList()) : TaskRepository {
  val rows = records.toMutableList()
  override fun all(): List<TaskRecord> = rows.toList()
  override fun find(id: String): TaskRecord? = rows.firstOrNull { it.id == id }
  override fun put(record: TaskRecord) {
    rows.removeAll { it.id == record.id }
    rows.add(record)
  }
  override fun delete(id: String) { rows.removeAll { it.id == id } }
  override fun deleteDoneBefore(cutoffUtcMs: Long): Int {
    val before = rows.size
    rows.removeAll { it.doneUtcMs != null && it.doneUtcMs < cutoffUtcMs }
    return before - rows.size
  }
  override fun clear() { rows.clear() }
}

/** P3.4 against the real stores (SQLite + files): forget a category, forget everything, nothing comes back. */
class ForgetTest {
  private val tz = SyntheticWeek.TZ_OFFSET_MIN
  private val fs = FakeFileSystem()
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private var n = 0
  private val files = MemoryStore(fs, "/mem".toPath()) { "r${++n}" }
  private val index = SearchIndexStore(db, TextPipeline(DictionarySegmenter(setOf("coffee", "office"))))
  private val memory = IndexedMemoryRepository(files, index)
  private val events = CaptureEventStore(db)
  private val places = PlaceStore(db)
  private val ledger = DiaryLedgerStore(db)
  private val summaries = EveningSummaryStore(fs, "/summaries".toPath())
  private val profile = ProfileStore(fs, "/profile.txt".toPath())
  private val diary = DiaryComposer(events, places, memory, ledger)
  private val connections = ConnectionStore(db)
  private val at = 1_790_121_600_000L
  private val audit = com.bbpillow.haku.action.AuditStore(db)
  private val chats = com.bbpillow.haku.surface.chat.ChatHistoryStore(db)
  private val toolMemory = com.bbpillow.haku.skill.ToolMemoryStore(db)
  private val tasks = com.bbpillow.haku.task.TaskStore(db)
  private val appointmentImportance = AppointmentImportanceStore(db)
  private val appointmentInvites = AppointmentInviteStore(db)
  private val appointmentNotes = AppointmentNoteStore(db)
  private val importantMails = ImportantMailStore(db)
  private val forgetAll = ForgetEverything(events, places, ledger, summaries, memory, profile, connections, audit, chats, toolMemory, tasks = tasks, appointmentImportance = appointmentImportance, appointmentInvites = appointmentInvites, appointmentNotes = appointmentNotes, importantMails = importantMails)
  private val presenter = TransparencyPresenter(memory, forgetAll, connections, tz, diary, places, tasks) { at }

  @AfterTest fun close() = db.close()

  private fun hits(q: String) = index.search(SearchQueryInput(q, languageCode = "en")).size

  @Test fun forgetCategoryRemovesFileAndIndexRows() {
    memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, "likes coffee", Provenance.USER_TYPED, at))
    memory.writeCoreFact(CoreFactInput(CoreCategories.TOPICS, "office politics", Provenance.USER_TYPED, at))
    assertEquals(1, hits("coffee"))

    presenter.forgetCategory(CoreCategories.YOU)

    assertFalse(fs.exists("/mem/core/you.md".toPath()))
    assertEquals(0, hits("coffee"))
    assertEquals(0, index.removeGroup(MemoryLevel.CORE, CoreCategories.YOU), "no rows left for the category")
    assertEquals(1, hits("office"), "other categories stay indexed")
  }

  private fun fillEverything() {
    events.appendAll(SyntheticWeek.events())
    events.append(CaptureEvent("cal-1", at, CaptureSource.CalendarEntry("dentist")))
    places.addNew(listOf(PlaceRecord("p1", 13.75, 100.5)))
    connections.add(ConnectionRecord.of(at, "https://huggingface.co/m.litertlm", ConnectionPurpose.MODEL_DOWNLOAD, 10, null, "สำเร็จ"))
    audit.append(com.bbpillow.haku.action.AuditRecord("p1", "calendar.add", com.bbpillow.haku.action.ActionOrigin.CHAT_RULE, com.bbpillow.haku.action.PermissionLevel.CONFIRM, com.bbpillow.haku.action.ActionStatus.DONE, "dentist", at))
    diary.compose(DiaryComposeInput("2026-09-08", tz))
    summaries.save(EveningSummaryRecord("2026-09-08", "coffee day", SummarySource.MODEL))
    memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, "likes coffee", Provenance.USER_TYPED, at))
    memory.addStanding(NoteInput("always coffee", Provenance.USER_TYPED, at))
    memory.addIntention(NoteInput("buy coffee", Provenance.USER_TYPED, at))
    memory.appendDaily(DailyEventInput("10:00 coffee", Provenance.USER_TYPED, at))
    memory.writeDreamReport("2026-09-23", "coffee dream")
    memory.writeDreamReport(DREAM_LEDGER_DAY, "P	key	you	f1")
    appointmentImportance.set("42", AppointmentImportance.URGENT)
    appointmentInvites.add("42", "task-invite-1", "invitee@example.com")
    appointmentNotes.link("42", "page-note-1")
    importantMails.put(
      ImportantMailRecord(
        id = "mail-1",
        packageName = "com.google.android.gm",
        appName = "Gmail",
        sender = "Alice",
        subject = "Invoice #1",
        preview = "Please approve",
        dueDay = null,
        urgent = false,
        capturedUtcMs = at,
        expiresUtcMs = at + 86_400_000L,
      ),
    )
  }

  private fun assertNothingLeft() {
    assertEquals(0, events.count())
    assertTrue(places.list().isEmpty())
    assertTrue(connections.since(0).isEmpty())
    assertTrue(audit.recent(10).isEmpty())
    assertTrue(presenter.load().connections.isEmpty())
    assertTrue(memory.listDays().isEmpty())
    assertTrue(memory.listCategories().all { it.factCount == 0 })
    assertTrue(memory.readStanding().isEmpty() && memory.readIntentions().isEmpty())
    assertTrue(memory.listDreamDays().isEmpty())
    assertNull(memory.readDreamReport(DREAM_LEDGER_DAY), "dream ledger must go too")
    assertEquals(0, index.count())
    assertNull(summaries.find("2026-09-08"))
    assertTrue(appointmentImportance.all().isEmpty())
    assertTrue(appointmentInvites.taskIdsFor("42").isEmpty())
    assertNull(appointmentInvites.emailFor("task-invite-1"))
    assertNull(appointmentNotes.pageIdFor("42"))
    assertTrue(importantMails.active(0L).isEmpty())
    assertNull(importantMails.find("mail-1"))
  }

  @Test fun theDatabaseIsCompactedAfterEveryStoreIsEmptied() {
    fillEverything()
    repeat(200) { i ->
      audit.append(com.bbpillow.haku.action.AuditRecord("p$i", "calendar.add", com.bbpillow.haku.action.ActionOrigin.CHAT_RULE, com.bbpillow.haku.action.PermissionLevel.CONFIRM, com.bbpillow.haku.action.ActionStatus.DONE, "dentist ".repeat(40), at + i))
    }
    forgetAll.run()
    val freePages = db.prepare("PRAGMA freelist_count").use { it.step(); it.getLong(0) }
    assertEquals(0L, freePages, "rows deleted after the compaction stay readable in free pages")
  }

  @Test fun forgetEverythingLeavesNoDataAndNothingRegenerates() {
    fillEverything()
    assertTrue(events.count() > 0 && memory.listDays().isNotEmpty())

    presenter.forgetEverything()
    assertNothingLeft()

    // the nightly job and a calendar re-read run again: nothing comes back
    val replay = SyntheticWeek.events() + CaptureEvent("cal-1", at, CaptureSource.CalendarEntry("dentist"))
    assertEquals(0, events.appendAll(replay), "replayed events were tombstoned")
    events.replaceCalendar(0, Long.MAX_VALUE, replay.filter { it.source is CaptureSource.CalendarEntry })
    assertTrue(events.query(CaptureQueryInput(0, Long.MAX_VALUE)).isEmpty())
    for (day in listOf("2026-09-07", "2026-09-08", "2026-09-09")) {
      assertTrue(diary.compose(DiaryComposeInput(day, tz)).written.isEmpty())
    }
    assertNothingLeft()
  }

  @Test fun forgetEverythingErasesSavedChatsEvenPinnedOnes() {
    val answer = com.bbpillow.haku.surface.chat.ChatAnswerOutput("q", "a", emptyList(), com.bbpillow.haku.surface.chat.ChatAnswerSource.GENERAL)
    chats.append(1L, at, answer)
    chats.setPinned(1L, true)
    forgetAll.run()
    assertEquals(emptyList(), chats.sessions())
    assertEquals(emptyList(), chats.answers(1L))
  }

  @Test fun forgetEverythingErasesResultsKeptFromTools() {
    toolMemory.put(com.bbpillow.haku.skill.ToolResultRecord("k", "erp.example", "sales", emptyMap(), "ยอด 100", at, at + 1))
    forgetAll.run()
    assertNull(toolMemory.find("k"))
  }

  @Test fun forgetEverythingClearsOffersAndTasks() {
    val testOffers = MemOffers(listOf(
      PendingOfferRecord(
        id = "off-1",
        dedupeKey = "k-1",
        title = "Sync",
        detail = "10:00",
        startUtcMs = at,
        endUtcMs = at + 3600_000L,
        allDay = false,
        origin = ActionOrigin.CHAT_RULE,
        appName = "ChatApp",
        warning = null,
        createdUtcMs = at,
        expiresUtcMs = at + 3600_000L,
      ),
    ))
    val testTasks = MemTasks(listOf(
      TaskRecord(id = "t-1", title = "Task item", dueUtcMs = null, important = false, createdUtcMs = at),
    ))
    val forget = ForgetEverything(
      events = events,
      places = places,
      ledger = ledger,
      summaries = summaries,
      memory = memory,
      profile = profile,
      connections = connections,
      offers = testOffers,
      tasks = testTasks,
    )
    forget.run()
    assertTrue(testOffers.rows.isEmpty())
    assertTrue(testTasks.rows.isEmpty())
  }

  @Test fun forgetEverythingOnAnEmptyAppIsHarmless() {
    presenter.forgetEverything()
    assertNothingLeft()
  }

  @Test fun forgetEverythingErasesNicknameButKeepsSettings() {
    val kept = ProfileRecord(DiaryStyle(particle = EndingParticle.KA, nickname = "น้องแบงค์"), ActiveModel.Catalog(ModelChoice.E4B), lockEnabled = true, onboarded = true)
    profile.save(kept)
    presenter.forgetEverything()
    assertEquals(kept.copy(style = kept.style.copy(nickname = "")), profile.load())
    assertEquals("", profile.load().style.nickname)
  }

  @Test fun forgetEverythingClearsImportantMails() {
    importantMails.put(
      ImportantMailRecord(
        id = "mail-active",
        packageName = "com.google.android.gm",
        appName = "Gmail",
        sender = "Alice",
        subject = "Approve Q4 budget",
        preview = "Due tomorrow",
        dueDay = "2026-09-23",
        urgent = true,
        capturedUtcMs = at,
        expiresUtcMs = at + 86_400_000L,
      ),
    )
    importantMails.put(
      ImportantMailRecord(
        id = "mail-dismissed",
        packageName = "com.microsoft.office.outlook",
        appName = "Outlook",
        sender = "Bob",
        subject = "Review contract",
        preview = "",
        dueDay = null,
        urgent = false,
        capturedUtcMs = at,
        expiresUtcMs = at + 86_400_000L,
      ),
    )
    importantMails.dismiss("mail-dismissed")

    forgetAll.run()

    assertTrue(importantMails.active(0L).isEmpty())
    assertNull(importantMails.find("mail-active"))
    val remainingRows = db.prepare("SELECT count(*) FROM important_mails").use { it.step(); it.getLong(0) }
    assertEquals(0L, remainingRows)
  }

  @Test fun dreamLedgerIsNotListedOrExported() {
    memory.writeDreamReport(DREAM_LEDGER_DAY, "P	secret-key	you	f1")
    memory.writeDreamReport("2026-09-23", "real report")
    assertEquals(listOf("2026-09-23"), memory.listDreamDays())
    assertFalse(presenter.exportMarkdown().contains("secret-key"))
    assertEquals(listOf("real report"), presenter.load().dreamReports.map { it.text })
  }
}
