package com.bbpillow.haku.surface.memory

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.ActionStatus
import com.bbpillow.haku.action.AuditRecord
import com.bbpillow.haku.action.AuditRepository
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.action.PermissionLevel
import com.bbpillow.haku.capture.DailyStepRecord
import com.bbpillow.haku.capture.DailyStepRepository
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.ScreenTimeCategory
import com.bbpillow.haku.capture.ScreenTimeRepository
import com.bbpillow.haku.capture.ScreenTimeTotalRecord
import com.bbpillow.haku.capture.diary.AddressForm
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.capture.diary.FakePlaces
import com.bbpillow.haku.health.DailyHealthRecord
import com.bbpillow.haku.health.HealthDataType
import com.bbpillow.haku.health.HealthRepository
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.ExportPageRecord
import com.bbpillow.haku.memory.MemoryExport
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.network.ConnectionRepository
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalGrantRecord
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.network.external.ExternalNoteRecord
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.surface.onboarding.ActiveModel
import com.bbpillow.haku.surface.onboarding.ModelChoice
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.surface.plan.AppointmentInviteRecord
import com.bbpillow.haku.surface.plan.AppointmentInviteRepository
import com.bbpillow.haku.surface.plan.AppointmentNoteRecord
import com.bbpillow.haku.surface.plan.AppointmentNoteRepository
import com.bbpillow.haku.task.TaskProposalRecord
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.thinking.summary.EveningSummaryRecord
import com.bbpillow.haku.thinking.summary.FakeSummaries
import com.bbpillow.haku.thinking.summary.SummarySource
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
    val emptyPresenter = TransparencyPresenter(
      memory, forget, connections, 420,
      DiaryComposer(FakeEvents(emptyList()), FakePlaces(emptyList()), memory, ledger),
      FakePlaces(emptyList()), tasks,
    ) { sep23 }
    assertEquals("# Haku: ความจำทั้งหมดของคุณ", emptyPresenter.exportMarkdown().trim())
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

  @Test fun forgetEverythingTurnsOffAllDailyBriefSwitchesWhileKeepingStyleModelAndLock() {
    val fs = FakeFileSystem()
    val profileStore = ProfileStore(fs, "/brief-profile.txt".toPath())
    profileStore.save(
      ProfileRecord(
        style = com.bbpillow.haku.capture.diary.DiaryStyle(EndingParticle.KA, AddressForm.NICKNAME, "มิน"),
        model = ActiveModel.Catalog(ModelChoice.E4B),
        lockEnabled = true,
        onboarded = true,
        morningBriefOn = true,
        afternoonBriefOn = true,
        eveningBriefOn = true,
        briefMaxPerDay = 8,
        quietFromMinute = 22 * 60,
        quietToMinute = 7 * 60,
        mutedKinds = listOf("HABIT"),
        afternoonInviteDismissed = true,
      ),
    )
    val forgetBriefs = ForgetEverything(
      FakeEvents(emptyList()),
      FakePlaces(emptyList()),
      FakeLedger(),
      FakeSummaries(),
      memory,
      profileStore,
      connections,
    )

    forgetBriefs.run()

    val cleared = profileStore.load()
    assertFalse(cleared.morningBriefOn)
    assertFalse(cleared.afternoonBriefOn)
    assertFalse(cleared.eveningBriefOn)
    assertEquals("", cleared.style.nickname)
    assertEquals(ProfileRecord.DEFAULT_BRIEF_MAX_PER_DAY, cleared.briefMaxPerDay)
    assertEquals(null, cleared.quietFromMinute)
    assertEquals(null, cleared.quietToMinute)
    assertTrue(cleared.mutedKinds.isEmpty())
    assertFalse(cleared.afternoonInviteDismissed)
    assertEquals(EndingParticle.KA, cleared.style.particle)
    assertEquals(AddressForm.NICKNAME, cleared.style.address)
    assertEquals(ActiveModel.Catalog(ModelChoice.E4B), cleared.model)
    assertTrue(cleared.lockEnabled)
    assertTrue(cleared.onboarded)
  }

  @Test fun exportIncludesAllPersonalSectionsEveryPlacePhoneOnlyAssigneeAndExternalAiWording() {
    val allPlaces = FakePlaces(
      listOf(
        PlaceRecord("p1", 1.0, 2.0, label = "ร้านกาแฟ", confirmed = true),
        PlaceRecord("p2", 3.0, 4.0, autoName = "ถนนสุขุมวิท"),
        PlaceRecord("p3", 5.0, 6.0),
      ),
    )
    val taskRepo = FakeTasksRepo().apply {
      put(TaskRecord("t-phone", "โทรยืนยันนัด", null, false, sep23, assigneeName = null, assigneePhone = "0812345678"))
      put(TaskRecord("t-self", "จัดโต๊ะ", null, false, sep23))
    }
    val summariesRepo = FakeSummaries(
      EveningSummaryRecord("2026-09-22", "ช่วงเช้าไปทำงาน ช่วงเย็นกลับบ้าน", SummarySource.MODEL),
    )
    val stepsRepo = FakeStepsRepo(listOf(DailyStepRecord("2026-09-22", 6420L)))
    val screenRepo = FakeScreenTimeRepo(
      listOf(ScreenTimeTotalRecord("2026-09-22", ScreenTimeCategory.WORK, 45 * 60_000L)),
    )
    val healthRepo = FakeHealthRepo(
      listOf(DailyHealthRecord("2026-09-22", sleepMinutes = 435, steps = 6420L, restingHrBpm = 61.0)),
    )
    val offersRepo = FakeOffersRepo(
      listOf(
        PendingOfferRecord(
          id = "off-1",
          dedupeKey = "k-1",
          title = "ประชุมทีม",
          detail = "พ 23 ก.ย. · 10:00–11:00",
          startUtcMs = sep23 + 3_600_000L,
          endUtcMs = sep23 + 7_200_000L,
          allDay = false,
          origin = ActionOrigin.NOTIFICATION_RULE,
          appName = "LINE",
          warning = null,
          createdUtcMs = sep23 - 60_000L,
          expiresUtcMs = sep23 + 7_200_000L,
        ),
      ),
    )
    val invitesRepo = FakeInvitesRepo(listOf(AppointmentInviteRecord("ev-1", "t-phone", "guest@example.com")))
    val notesRepo = FakeNotesRepo(listOf(AppointmentNoteRecord("ev-1", "page-meeting-1")))
    val auditRepo = FakeAuditRepo(
      listOf(AuditRecord("prop-1", "calendar.add", ActionOrigin.CHAT_RULE, PermissionLevel.CONFIRM, ActionStatus.DONE, "นัดคุยงาน", sep23)),
    )
    connections.add(ConnectionRecord.of(sep23 - 10_000L, "https://api.example.com/v1", ConnectionPurpose.MCP, 512L, 128L, "สำเร็จ"))

    val fullPresenter = TransparencyPresenter(
      memory = memory,
      forgetAll = forget,
      connections = connections,
      tzOffsetMinutes = 420,
      diary = diary,
      places = allPlaces,
      tasks = taskRepo,
      nowMs = { sep23 },
      summaries = summariesRepo,
      steps = stepsRepo,
      screenTime = screenRepo,
      health = healthRepo,
      offers = offersRepo,
      appointmentInvites = invitesRepo,
      appointmentNotes = notesRepo,
      audit = auditRepo,
    )

    val md = fullPresenter.exportMarkdown()
    assertTrue("## สรุปตอนเย็น" in md && "ช่วงเช้าไปทำงาน ช่วงเย็นกลับบ้าน" in md)
    assertTrue("## จำนวนก้าวรายวัน" in md && "2026-09-22: 6420 ก้าว" in md)
    assertTrue("## เวลาหน้าจอรายวัน" in md && "งาน 45 นาที" in md)
    assertTrue("## ข้อมูลสุขภาพรายวัน" in md && "นอน 7 ชม. 15 นาที" in md && "61.0 ครั้ง/นาที" in md)
    assertTrue("## ข้อเสนอนัดหมายที่รอการตัดสินใจ" in md && "ประชุมทีม" in md && "LINE" in md)
    assertTrue("## การเชิญเข้าร่วมนัดหมาย" in md && "ev-1" in md && "t-phone" in md && "guest@example.com" in md)
    assertTrue("## บันทึกที่เชื่อมกับนัดหมาย" in md && "ev-1" in md && "page-meeting-1" in md)
    assertTrue("## ประวัติการทำงาน" in md && "นัดคุยงาน" in md && "calendar.add" in md)
    assertTrue("## ประวัติการเชื่อมต่อเครือข่าย" in md && "api.example.com/v1" in md)

    // Every place listed regardless of lifeArea/arrivalNudge
    assertTrue("- ร้านกาแฟ:" in md)
    assertTrue("- ถนนสุขุมวิท:" in md)
    assertTrue("- สถานที่ที่ยังไม่มีชื่อ:" in md)

    // Phone-only task assignee is written as the phone number, never "ฉัน (number)"
    assertTrue("ผู้รับผิดชอบ: 0812345678" in md)
    assertFalse("ฉัน (0812345678)" in md)
    assertTrue("ผู้รับผิดชอบ: ฉัน" in md)

    // Page external AI wording says "เปิดให้ AI ภายนอก", never "เปิดให้ Claude"
    val pageExport = MemoryExport.markdown(memory, pages = listOf(ExportPageRecord("แผนงาน", aiExternal = true)))
    assertTrue("เปิดให้ AI ภายนอก" in pageExport)
    assertFalse("เปิดให้ Claude" in pageExport)
  }

  @Test fun loadIncludesExternalReadsInEgressTodayConnectionsAndTotalWithoutCuttingAtSmallLimit() {
    val ext = FakeExternalRepo()
    ext.putConnection(ExternalConnectionRecord("pc-wifi", "Haku Desktop", setOf("all"), sep23 - 10_000_000L))
    ext.putConnection(ExternalConnectionRecord("ai-chat:c1", "Claude Web", setOf("all"), sep23 - 10_000_000L))

    // Add an outbound connection log row today and an external read 2 days ago, plus > 150 denied/0-char rows today
    // so a small limit on external.log(...) would miss today's reads.
    connections.add(ConnectionRecord.of(sep23 - 3_600_000L, "https://mcp.example.com/call", ConnectionPurpose.MCP, 128L, 256L, "สำเร็จ"))
    ext.appendLog(ExternalAccessLogRecord(sep23 - 2 * 86_400_000L, "pc-wifi", "all", "search", ExternalOutcome.OK, 120))
    ext.appendLog(ExternalAccessLogRecord(sep23 - 35 * 86_400_000L, "pc-wifi", "all", "search", ExternalOutcome.OK, 999)) // outside 30 days
    ext.appendLog(ExternalAccessLogRecord(sep23 - 1_800_000L, "ai-chat:c1", "all", "read_item", ExternalOutcome.OK, 450))
    repeat(150) { i ->
      ext.appendLog(ExternalAccessLogRecord(sep23 - 1_000_000L + i, "ai-chat:c1", "all", "search", ExternalOutcome.DENIED, 0))
    }

    val extPresenter = TransparencyPresenter(
      memory = memory,
      forgetAll = forget,
      connections = connections,
      tzOffsetMinutes = 420,
      diary = diary,
      places = places,
      tasks = tasks,
      external = ext,
      nowMs = { sep23 },
    )

    val state = extPresenter.load()
    // Today: 1 personal outbound connection + 1 external read with charsSent > 0 (the 150 charsSent=0 rows don't count)
    assertEquals(2, state.egressToday)
    // Connections list (30 days): merged newest first -> 06:30 Claude Web, 06:00 mcp.example.com, 21 ก.ย. Haku Desktop
    assertEquals(3, state.connections.size)
    assertEquals("Claude Web", state.connections[0].host)
    assertEquals("อ่านโดยคอมหรือแชท AI", state.connections[0].purpose)
    assertEquals("mcp.example.com", state.connections[1].host)
    assertEquals("Haku Desktop", state.connections[2].host)
    assertEquals("อ่านโดยคอมหรือแชท AI", state.connections[2].purpose)

    assertEquals(
      "30 วันล่าสุด 1 ครั้ง · รับเข้า 128 ไบต์ · ข้อมูลส่วนตัวที่ส่งออก 256 ไบต์ · คอมและแชท AI อ่าน 2 ครั้ง",
      state.connectionsTotal,
    )
  }
}

private class FakeStepsRepo(private val rows: List<DailyStepRecord>) : DailyStepRepository {
  override fun recordReading(day: String, dayStartUtcMs: Long, atUtcMs: Long, cumulativeSensorSteps: Long, bootCount: Long) = 0L
  override fun forDay(day: String) = rows.firstOrNull { it.day == day }?.steps ?: 0L
  override fun all() = rows
  override fun prune(day: String) = Unit
  override fun clear() = Unit
}

private class FakeScreenTimeRepo(private val rows: List<ScreenTimeTotalRecord>) : ScreenTimeRepository {
  override fun replaceDay(day: String, totals: List<ScreenTimeTotalRecord>) = Unit
  override fun forDay(day: String) = rows.filter { it.day == day }
  override fun all() = rows
  override fun clear() = Unit
}

private class FakeHealthRepo(private val rows: List<DailyHealthRecord>) : HealthRepository {
  override fun consent(): Set<HealthDataType> = emptySet()
  override fun setConsent(type: HealthDataType, granted: Boolean) = Unit
  override fun upsert(record: DailyHealthRecord) = Unit
  override fun range(fromDay: String, toDay: String) = rows.filter { it.day in fromDay..toDay }
  override fun prune(day: String) = Unit
  override fun clear() = Unit
}

private class FakeOffersRepo(private val rows: List<PendingOfferRecord>) : PendingOfferRepository {
  override fun active(nowUtcMs: Long) = rows.filter { it.expiresUtcMs > nowUtcMs }
  override fun find(id: String) = rows.firstOrNull { it.id == id }
  override fun put(record: PendingOfferRecord) = Unit
  override fun delete(id: String) = Unit
  override fun deleteExpired(nowUtcMs: Long) = 0
  override fun clear() = Unit
}

private class FakeInvitesRepo(private val rows: List<AppointmentInviteRecord>) : AppointmentInviteRepository {
  override fun add(eventKey: String, taskId: String, email: String?) = Unit
  override fun taskIdsFor(eventKey: String) = rows.filter { it.eventKey == eventKey }.map { it.taskId }
  override fun emailFor(taskId: String) = rows.firstOrNull { it.taskId == taskId }?.email
  override fun all() = rows
  override fun clear() = Unit
}

private class FakeNotesRepo(private val rows: List<AppointmentNoteRecord>) : AppointmentNoteRepository {
  override fun pageIdFor(eventKey: String) = rows.firstOrNull { it.eventKey == eventKey }?.pageId
  override fun all() = rows
  override fun link(eventKey: String, pageId: String) = Unit
  override fun unlink(eventKey: String) = Unit
  override fun clear() = Unit
}

private class FakeAuditRepo(private val rows: List<AuditRecord>) : AuditRepository {
  override fun append(record: AuditRecord) = Unit
  override fun recent(limit: Int) = rows.take(limit)
  override fun clear() = Unit
}

private class FakeExternalRepo : ExternalMemoryRepository {
  private val conns = linkedMapOf<String, ExternalConnectionRecord>()
  private val logs = mutableListOf<ExternalAccessLogRecord>()
  override fun putProject(record: ExternalProjectRecord) = Unit
  override fun project(id: String): ExternalProjectRecord? = null
  override fun projects(): List<ExternalProjectRecord> = emptyList()
  override fun deleteProject(id: String) = Unit
  override fun putConnection(record: ExternalConnectionRecord) { conns[record.id] = record }
  override fun connection(id: String) = conns[id]
  override fun connections() = conns.values.toList()
  override fun revokeConnection(id: String) = Unit
  override fun putGrant(record: ExternalGrantRecord) = Unit
  override fun activeGrant(connectionId: String, projectId: String, nowMs: Long, scope: String): ExternalGrantRecord? = null
  override fun consumeOnceGrant(connectionId: String, projectId: String, scope: String) = Unit
  override fun addConsentRequest(record: ExternalConsentRequestRecord) = Unit
  override fun consentRequests(): List<ExternalConsentRequestRecord> = emptyList()
  override fun removeConsentRequest(id: String) = Unit
  override fun appendLog(record: ExternalAccessLogRecord) { logs += record }
  override fun log(limit: Int) = logs.asReversed().take(limit)
  override fun addNote(record: ExternalNoteRecord) = Unit
  override fun notes(): List<ExternalNoteRecord> = emptyList()
  override fun deleteNote(id: String) = Unit
  override fun clear() { conns.clear(); logs.clear() }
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
