package com.bbpillow.haku.surface.settings

import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.health.ReadinessScoreOutput
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.surface.home.AppointmentRow
import com.bbpillow.haku.surface.home.BriefPeriod
import com.bbpillow.haku.surface.home.HomeBriefUiState
import com.bbpillow.haku.surface.home.TodayAppointments
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.ProfileStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class DailyBriefTest {
  private val bangkok = 7 * 60
  private fun utc(s: String) = requireNotNull(MemoryFormat.parseUtc(s))
  private val morning = DailyBrief.MORNING_DEFAULT_MINUTE
  private val evening = DailyBrief.EVENING_DEFAULT_MINUTE

  @Test fun nextFireIsTodayWhenTheTimeIsStillAhead() {
    // 07:00 Bangkok → 07:30 the same local day
    assertEquals(utc("2026-10-29T00:30:00.000Z"), DailyBrief.nextFireUtc(utc("2026-10-29T00:00:00.000Z"), bangkok, morning))
    // 01:00 Bangkok (still 28th in UTC) → 07:30 on the 29th
    assertEquals(utc("2026-10-29T00:30:00.000Z"), DailyBrief.nextFireUtc(utc("2026-10-28T18:00:00.000Z"), bangkok, morning))
  }

  @Test fun pastOrExactlyNowGoesToTomorrow() {
    assertEquals(utc("2026-10-30T00:30:00.000Z"), DailyBrief.nextFireUtc(utc("2026-10-29T01:00:00.000Z"), bangkok, morning))
    assertEquals(utc("2026-10-30T00:30:00.000Z"), DailyBrief.nextFireUtc(utc("2026-10-29T00:30:00.000Z"), bangkok, morning))
    // 23:00 Bangkok → 21:00 tomorrow
    assertEquals(utc("2026-10-30T14:00:00.000Z"), DailyBrief.nextFireUtc(utc("2026-10-29T16:00:00.000Z"), bangkok, evening))
  }

  @Test fun noDstSoEveryFireIsExactly24HoursApart() {
    var t = utc("2026-01-01T00:00:00.000Z")
    repeat(366) {
      val next = DailyBrief.nextFireUtc(t, bangkok, morning)
      if (it > 0) assertEquals(86_400_000L, next - t)
      t = next
    }
  }

  @Test fun lateRunIsDroppedOnTimeRunIsKept() {
    assertTrue(DailyBrief.isOnTime(utc("2026-10-29T00:40:00.000Z"), bangkok, morning))
    assertFalse(DailyBrief.isOnTime(utc("2026-10-29T06:00:00.000Z"), bangkok, morning)) // 13:00, phone was off
  }

  @Test fun aLateRunPastMidnightBelongsToTheDayItWasDue() {
    val lateEvening = 23 * 60 + 30
    // 00:10 on the 30th in Bangkok, due 23:30 on the 29th
    assertEquals(utc("2026-10-29T16:30:00.000Z"), DailyBrief.lastFireUtc(utc("2026-10-29T17:10:00.000Z"), bangkok, lateEvening))
    assertEquals(utc("2026-10-29T16:30:00.000Z"), DailyBrief.lastFireUtc(utc("2026-10-29T16:30:00.000Z"), bangkok, lateEvening))
  }

  private fun home(lines: List<String>, summary: String? = null, appointments: TodayAppointments? = null) = HomeBriefUiState(
    period = BriefPeriod.MORNING, greeting = "อรุณสวัสดิ์", headline = "", storyTitle = "เมื่อวาน", storyDay = "2026-10-28",
    storyHeader = "", storyLines = lines, storyLineCount = lines.size, stats = null, storySummary = summary, appointments = appointments,
  )

  @Test fun nothingToSayMeansNoNotification() {
    assertNull(DailyBrief.compose(BriefKind.MORNING, home(emptyList()), DiaryStyle()))
    assertNull(DailyBrief.compose(BriefKind.EVENING, home(emptyList()), DiaryStyle()))
    // appointments are a morning thing; an evening with no diary line still says nothing
    val appts = TodayAppointments(listOf(AppointmentRow("ประชุม", "09:00", isPast = false, isNext = true)), 0)
    assertNull(DailyBrief.compose(BriefKind.EVENING, home(emptyList(), appointments = appts), DiaryStyle()))
  }

  @Test fun morningTellsTodaysAppointmentsAndYesterdaysSummary() {
    val appts = TodayAppointments(listOf(AppointmentRow("ประชุม", "09:00", isPast = false, isNext = true)), 2)
    val out = assertNotNull(DailyBrief.compose(BriefKind.MORNING, home(listOf("08:30 ออกจากบ้าน"), "เมื่อวานไปทำงาน", appts), DiaryStyle()))
    assertEquals("อรุณสวัสดิ์", out.title)
    assertEquals("วันนี้มีนัด 3 นัด ถัดไป 09:00 ประชุม\nเมื่อวาน: เมื่อวานไปทำงาน", out.text)
  }

  @Test fun readinessIsOneMorningLineAndALowDayNamesATaskThatCanWait() {
    val now = utc("2026-10-29T00:30:00.000Z")
    fun task(id: String, days: Int, important: Boolean = false) = TaskRecord(id, id, now + days * 86_400_000L, important, now)
    val tasks = listOf(task("ล้างรถ", 9), task("จัดตู้", 5), task("ส่งงาน", 1), task("ภาษี", 4, important = true))
    fun score(n: Int) = ReadinessScoreOutput("2026-10-29", n, listOf("นอน 5 ชม. น้อยกว่าปกติ"), emptySet())
    assertEquals("ความพร้อมวันนี้ 45/100: นอน 5 ชม. น้อยกว่าปกติ · “จัดตู้” ไม่ด่วน เลื่อนได้", DailyBrief.readinessLine(score(45), tasks, now))
    assertEquals("ความพร้อมวันนี้ 80/100: นอน 5 ชม. น้อยกว่าปกติ", DailyBrief.readinessLine(score(80), tasks, now))
    assertNull(DailyBrief.readinessLine(null, tasks, now))
    assertEquals("x", assertNotNull(DailyBrief.compose(BriefKind.MORNING, home(emptyList()), DiaryStyle(), "x")).text)
    assertNull(DailyBrief.compose(BriefKind.EVENING, home(emptyList()), DiaryStyle(), "x"))
  }

  @Test fun eveningFallsBackToTheTemplateAndInvites() {
    val out = assertNotNull(DailyBrief.compose(BriefKind.EVENING, home(listOf("08:30 ออกจากบ้าน")), DiaryStyle()))
    assertTrue(out.text.contains("08:30 ออกจากบ้าน"))
    assertTrue(out.text.endsWith(DailyBrief.EVENING_INVITE))
  }

  @Test fun chatCopyIsNamedAndDoesNotAskForATap() {
    val evening = BriefNoticeOutput("สวัสดีตอนเย็น", "ไปทำงาน\n${DailyBrief.EVENING_INVITE}")
    assertEquals("## สรุปเย็น\nไปทำงาน", DailyBrief.chatText(BriefKind.EVENING, evening))
    assertEquals("## สรุปเช้า\nวันนี้มีนัด 1 นัด", DailyBrief.chatText(BriefKind.MORNING, BriefNoticeOutput("อรุณสวัสดิ์", "วันนี้มีนัด 1 นัด")))
  }

  @Test fun profileWithoutBriefKeysParsesAsOffAtDefaultTimes() {
    val fs = FakeFileSystem()
    val file = "/p/profile.txt".toPath()
    fs.createDirectories(file.parent!!)
    fs.write(file) { writeUtf8("particle=KA\naddress=KHUN\nnickname=\nmodel=E2B\nlock=true\nonboarded=true\n") }
    val loaded = ProfileStore(fs, file).load()
    assertTrue(loaded.onboarded && loaded.lockEnabled)
    assertFalse(loaded.morningBriefOn || loaded.eveningBriefOn)
    assertEquals(morning, loaded.morningBriefMinute)
    assertEquals(evening, loaded.eveningBriefMinute)
  }

  @Test fun briefFieldsRoundTripAndBadTimeFallsBack() {
    val fs = FakeFileSystem()
    val store = ProfileStore(fs, "/p/profile.txt".toPath())
    val saved = ProfileRecord(onboarded = true, morningBriefOn = true, morningBriefMinute = 6 * 60 + 5, eveningBriefMinute = 22 * 60)
    store.save(saved)
    assertEquals(saved, store.load())
    fs.write("/p/profile.txt".toPath()) { writeUtf8("brief_morning=true\nbrief_morning_at=25:99\nbrief_evening_at=7:3\n") }
    val bad = store.load()
    assertTrue(bad.morningBriefOn)
    assertEquals(morning, bad.morningBriefMinute)
    assertEquals(evening, bad.eveningBriefMinute)
  }

  @Test fun settingsPresenterSavesToggleAndTime() {
    val store = ProfileStore(FakeFileSystem(), "/p/profile.txt".toPath())
    val presenter = ModelManagerPresenter(store)
    assertFalse(presenter.loadSettings(emptyList()).morningBriefOn) // never pre-ticked
    presenter.setBrief(BriefKind.EVENING, true, emptyList())
    val ui = presenter.setBriefTime(BriefKind.EVENING, 20 * 60 + 15, emptyList())
    assertTrue(ui.eveningBriefOn)
    assertEquals("20:15", ui.eveningBriefTime)
    assertFalse(ui.morningBriefOn)
    assertFalse(ui.afternoonBriefOn)
  }

  @Test fun afternoonBriefDefaultsProfileRoundTripPresenterAndHomeFlag() {
    assertEquals(14 * 60, DailyBrief.AFTERNOON_DEFAULT_MINUTE)
    assertEquals("Haku เตรียมงานพรุ่งนี้ให้แล้ว", DailyBrief.AFTERNOON_PUBLIC_TEXT)
    assertNull(DailyBrief.compose(BriefKind.AFTERNOON, home(listOf("08:30 ออกจากบ้าน")), DiaryStyle()))

    val fs = FakeFileSystem()
    val path = "/p/profile.txt".toPath()
    fs.createDirectories(path.parent!!)
    fs.write(path) { writeUtf8("onboarded=true\n") }
    val store = ProfileStore(fs, path)
    val legacy = store.load()
    assertFalse(legacy.afternoonBriefOn)
    assertEquals(DailyBrief.AFTERNOON_DEFAULT_MINUTE, legacy.afternoonBriefMinute)
    assertFalse(legacy.afternoonInviteDismissed)
    assertFalse(DailyBrief.isOn(legacy, BriefKind.AFTERNOON))
    assertEquals(DailyBrief.AFTERNOON_DEFAULT_MINUTE, DailyBrief.minuteOf(legacy, BriefKind.AFTERNOON))

    val saved = ProfileRecord(
      onboarded = true,
      afternoonBriefOn = true,
      afternoonBriefMinute = 15 * 60 + 30,
      afternoonInviteDismissed = true,
    )
    store.save(saved)
    val reloaded = store.load()
    assertEquals(saved, reloaded)
    assertTrue(DailyBrief.isOn(reloaded, BriefKind.AFTERNOON))
    assertEquals(15 * 60 + 30, DailyBrief.minuteOf(reloaded, BriefKind.AFTERNOON))

    fs.write(path) { writeUtf8("brief_afternoon=true\nbrief_afternoon_at=99:99\n") }
    val bad = store.load()
    assertTrue(bad.afternoonBriefOn)
    assertEquals(DailyBrief.AFTERNOON_DEFAULT_MINUTE, bad.afternoonBriefMinute)

    val presenter = ModelManagerPresenter(store)
    assertFalse(store.load().afternoonInviteDismissed)
    presenter.setBrief(BriefKind.AFTERNOON, false, emptyList())
    assertFalse(store.load().afternoonInviteDismissed)
    presenter.setBrief(BriefKind.AFTERNOON, true, emptyList())
    assertTrue(store.load().afternoonInviteDismissed)
    val updated = presenter.setBriefTime(BriefKind.AFTERNOON, 16 * 60 + 5, emptyList())
    assertTrue(updated.afternoonBriefOn)
    assertEquals("16:05", updated.afternoonBriefTime)
    presenter.setBrief(BriefKind.AFTERNOON, false, emptyList())
    assertTrue(store.load().afternoonInviteDismissed)

    store.save(store.load().copy(afternoonInviteDismissed = false))
    presenter.dismissAfternoonInvite(emptyList())
    assertTrue(store.load().afternoonInviteDismissed)

    assertFalse(home(emptyList()).showAfternoonInvite)
    assertTrue(home(emptyList()).copy(showAfternoonInvite = true).showAfternoonInvite)
  }

  @Test fun mailLineAppearsOnlyInMorningAfterAppointmentsAndAloneCanPostBrief() {
    val appts = TodayAppointments(listOf(AppointmentRow("ประชุม", "09:00", isPast = false, isNext = true)), 0)
    val alone = assertNotNull(
      DailyBrief.compose(BriefKind.MORNING, home(emptyList()), DiaryStyle(), mailLine = "เมลวันนี้ 3 ฉบับ · ต้องตอบ 1"),
    )
    assertEquals("เมลวันนี้ 3 ฉบับ · ต้องตอบ 1", alone.text)

    val full = assertNotNull(
      DailyBrief.compose(
        BriefKind.MORNING,
        home(listOf("08:30 ออกจากบ้าน"), "เมื่อวานทำงาน", appts),
        DiaryStyle(),
        readiness = "ความพร้อมวันนี้ 80/100",
        mailLine = "เมลวันนี้ 3 ฉบับ · ต้องตอบ 1",
      ),
    )
    assertEquals(
      "วันนี้มีนัด 1 นัด ถัดไป 09:00 ประชุม\nเมลวันนี้ 3 ฉบับ · ต้องตอบ 1\nความพร้อมวันนี้ 80/100\nเมื่อวาน: เมื่อวานทำงาน",
      full.text,
    )

    assertNull(DailyBrief.compose(BriefKind.EVENING, home(emptyList()), DiaryStyle(), mailLine = "เมลวันนี้ 3 ฉบับ"))
    val eveningWithStory = assertNotNull(
      DailyBrief.compose(BriefKind.EVENING, home(listOf("08:30 ออกจากบ้าน")), DiaryStyle(), mailLine = "เมลวันนี้ 3 ฉบับ"),
    )
    assertFalse(eveningWithStory.text.contains("เมลวันนี้"))
    assertNull(DailyBrief.compose(BriefKind.AFTERNOON, home(emptyList()), DiaryStyle(), mailLine = "เมลวันนี้ 3 ฉบับ"))
  }
}
