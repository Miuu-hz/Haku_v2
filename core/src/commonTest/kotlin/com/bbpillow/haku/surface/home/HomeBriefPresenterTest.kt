package com.bbpillow.haku.surface.home

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.EventPlace
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceRecognitionInput
import com.bbpillow.haku.capture.PlaceRecognizer
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.SyntheticWeek
import com.bbpillow.haku.capture.SyntheticWeek.at
import com.bbpillow.haku.capture.diary.AddressForm
import com.bbpillow.haku.capture.diary.DiaryComposeInput
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.capture.diary.FakePlaces
import com.bbpillow.haku.capture.stats.Entitlements
import com.bbpillow.haku.capture.stats.Plan
import com.bbpillow.haku.capture.stats.StatsSummarizer
import com.bbpillow.haku.goal.GoalKind
import com.bbpillow.haku.goal.GoalRecord
import com.bbpillow.haku.goal.GoalRepository
import com.bbpillow.haku.goal.HabitDayRecord
import com.bbpillow.haku.goal.GoalStatus
import com.bbpillow.haku.goal.GoalStepRecord
import com.bbpillow.haku.goal.LifeAreaRecord
import com.bbpillow.haku.goal.MinimumHitRecord
import com.bbpillow.haku.goal.MinimumRecord
import com.bbpillow.haku.goal.WeeklyReviewRecord
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.thinking.summary.EveningSummaryRecord
import com.bbpillow.haku.thinking.summary.EveningSummaryRepository
import com.bbpillow.haku.thinking.summary.SummarySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class MemSummaries(vararg records: EveningSummaryRecord) : EveningSummaryRepository {
  private val byDay = records.associateBy { it.day }.toMutableMap()
  override fun find(day: String) = byDay[day]
  override fun all(): List<EveningSummaryRecord> = byDay.values.sortedBy { it.day }
  override fun save(record: EveningSummaryRecord) { byDay[record.day] = record }
  override fun delete(day: String) = byDay.remove(day) != null
  override fun clear() = byDay.clear()
}

private class FakePendingOffers(records: List<PendingOfferRecord> = emptyList()) : PendingOfferRepository {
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

private class FakeTasks(records: List<TaskRecord> = emptyList()) : TaskRepository {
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

private class FakeGoals(private val items: List<GoalRecord> = emptyList()) : GoalRepository {
  override fun goals(): List<GoalRecord> = items
  override fun putGoal(record: GoalRecord) {}
  override fun deleteGoal(id: String) {}
  override fun steps(goalId: String): List<GoalStepRecord> = emptyList()
  override fun putStep(record: GoalStepRecord) {}
  override fun deleteStep(id: String) {}
  override fun areas(): List<LifeAreaRecord> = emptyList()
  override fun putArea(record: LifeAreaRecord) {}
  override fun deleteArea(id: String) {}
  override fun minimums(areaId: String): List<MinimumRecord> = emptyList()
  override fun allMinimums(): List<MinimumRecord> = emptyList()
  override fun putMinimum(record: MinimumRecord) {}
  override fun deleteMinimum(id: String) {}
  override fun hits(minimumId: String): List<MinimumHitRecord> = emptyList()
  override fun putHit(record: MinimumHitRecord) {}
  override fun deleteHit(minimumId: String, day: String) {}
  override fun habitDays(minimumId: String): List<HabitDayRecord> = emptyList()
  override fun putHabitDay(record: HabitDayRecord) {}
  override fun weekHitCount(minimumId: String, dayInWeek: String): Int = 0
  override fun reviews(): List<WeeklyReviewRecord> = emptyList()
  override fun putReview(record: WeeklyReviewRecord) {}
  override fun deleteReview(weekKey: String) {}
  override fun clear() {}
}

private fun offer(
  id: String,
  title: String,
  detail: String = "detail",
  appName: String? = null,
  warning: String? = null,
  expiresUtcMs: Long = Long.MAX_VALUE,
) = PendingOfferRecord(
  id = id,
  dedupeKey = id,
  title = title,
  detail = detail,
  startUtcMs = 0L,
  endUtcMs = expiresUtcMs,
  allDay = false,
  origin = ActionOrigin.CHAT_RULE,
  appName = appName,
  warning = warning,
  createdUtcMs = 0L,
  expiresUtcMs = expiresUtcMs,
)

private fun task(
  id: String,
  title: String = "task",
  dueUtcMs: Long? = null,
  important: Boolean = false,
  doneUtcMs: Long? = null,
) = TaskRecord(
  id = id,
  title = title,
  dueUtcMs = dueUtcMs,
  important = important,
  createdUtcMs = 0L,
  doneUtcMs = doneUtcMs,
)

class HomeBriefPresenterTest {
  private val tz = SyntheticWeek.TZ_OFFSET_MIN
  private val tuesday = "2026-09-08"
  private var n = 0
  private val memory = MemoryStore(FakeFileSystem(), "/mem".toPath()) { "r${++n}" }
  private val recognized = PlaceRecognizer.recognize(
    PlaceRecognitionInput(PlaceRecognizer.pairDwells(SyntheticWeek.events()), emptyList(), tz),
  )

  private fun presenter(
    places: List<PlaceRecord> = recognized.places,
    events: FakeEvents = FakeEvents(SyntheticWeek.events()),
    compose: Boolean = true,
    summaries: EveningSummaryRepository = MemSummaries(),
    plan: Plan = Plan.FREE,
    offers: PendingOfferRepository? = null,
    tasks: TaskRepository? = null,
    goals: GoalRepository? = null,
  ): HomeBriefPresenter {
    val composer = DiaryComposer(events, FakePlaces(places), memory, FakeLedger())
    if (compose) composer.compose(DiaryComposeInput(tuesday, tz))
    val entitlements = object : Entitlements { override val plan = plan }
    return HomeBriefPresenter(composer, events, FakePlaces(places), tz, summaries, StatsSummarizer(entitlements), offers, tasks, goals)
  }

  private fun withConfirmedHome(): List<PlaceRecord> {
    val homeId = recognized.guesses.first { it.category == PlaceCategory.HOME }.placeId
    return recognized.places.map {
      if (it.id == homeId) it.copy(label = "บ้าน", category = PlaceCategory.HOME, confirmed = true) else it
    }
  }

  @Test fun eveningTellsTodaysStory() {
    val s = presenter().load(at(1, 20))
    assertEquals(BriefPeriod.EVENING, s.period)
    assertEquals("วันนี้เป็นยังไงบ้าง", s.headline)
    assertEquals("เรื่องของวันนี้", s.storyTitle)
    assertEquals(tuesday, s.storyDay)
    assertEquals(HomeBriefPresenter.STORY_LINES, s.storyLines.size)
    assertTrue(s.storyLines.first().startsWith("08:15"), s.storyLines.first())
    assertEquals(8, s.storyLineCount)
    assertFalse(s.isDayOne)
  }

  @Test fun morningLooksBackAtYesterday() {
    val s = presenter().load(at(2, 8))
    assertEquals(BriefPeriod.MORNING, s.period)
    assertEquals("เมื่อวานของคุณ", s.storyTitle)
    assertEquals(tuesday, s.storyDay)
    assertTrue(s.greeting.startsWith("สวัสดีตอนเช้า"))
    assertEquals(8, s.storyLineCount)
  }

  @Test fun threePartsOfTheDayGiveThreeDifferentBriefs() {
    val p = presenter()
    val briefs = listOf(at(2, 8), at(2, 13), at(2, 19)).map { p.load(it) }
    assertEquals(listOf(BriefPeriod.MORNING, BriefPeriod.MIDDAY, BriefPeriod.EVENING), briefs.map { it.period })
    assertEquals(3, briefs.map { it.headline }.toSet().size)
    assertEquals(3, briefs.map { it.storyTitle }.toSet().size)
  }

  @Test fun beforeDawnStillShowsTheDayThatEnded() {
    val s = presenter().load(at(2, 1))
    assertEquals(BriefPeriod.EVENING, s.period)
    assertEquals(tuesday, s.storyDay)
    assertEquals("เมื่อวานของคุณ", s.storyTitle)
  }

  @Test fun greetingUsesTheChosenAddress() {
    val p = presenter()
    val nick = DiaryStyle(address = AddressForm.NICKNAME, nickname = "มิ้นท์")
    assertEquals("สวัสดีตอนเย็น มิ้นท์", p.load(at(1, 20), nick).greeting)
    assertEquals("สวัสดีตอนเย็น", p.load(at(1, 20), DiaryStyle()).greeting)
    assertEquals("สวัสดีตอนเย็น", p.load(at(1, 20), nick.copy(nickname = " ")).greeting)
  }

  @Test fun dayOneShowsTheEmptyStateWithoutNumbers() {
    val s = presenter(emptyList(), FakeEvents(emptyList())).load(at(1, 20))
    assertTrue(s.isDayOne)
    assertEquals("Haku กำลังเรียนรู้วันของคุณ", s.headline)
    assertTrue(s.storyLines.isEmpty())
    assertEquals(0, s.storyLineCount)
    assertNull(s.stats)
  }

  @Test fun withoutAConfirmedHomeThereIsNoOutOfHomeNumber() {
    val stats = assertNotNull(presenter().load(at(1, 20)).stats)
    assertEquals(3, stats.placeCount) // home, office, cafe; the 7 min store stop is not a stay
    assertNull(stats.outOfHomeMinutes)
  }

  @Test fun outOfHomeIsMeasuredAgainstTheConfirmedHome() {
    val stats = assertNotNull(presenter(withConfirmedHome()).load(at(1, 20)).stats)
    // covered 00:00-18:00, home until 08:15 -> 9 h 45 min away
    assertEquals(585, stats.outOfHomeMinutes)
  }

  @Test fun staysWithoutADiaryAreNotDayOne() {
    val s = presenter(compose = false).load(at(1, 20))
    assertTrue(s.storyLines.isEmpty())
    assertFalse(s.isDayOne)
    assertNotNull(s.stats)
  }

  @Test fun storedSummaryReplacesTheDiaryLines() {
    val text = "วันนี้ออกจากบ้านตอนเช้า แล้วไปทำงานครับ"
    val s = presenter(summaries = MemSummaries(EveningSummaryRecord(tuesday, text, SummarySource.MODEL))).load(at(1, 20))
    assertEquals(text, s.storySummary)
    assertEquals(8, s.storyLineCount) // the source lines stay one tap away
  }

  @Test fun withoutASummaryTheDiaryLinesStay() {
    val s = presenter().load(at(1, 20))
    assertNull(s.storySummary)
    assertEquals(HomeBriefPresenter.STORY_LINES, s.storyLines.size)
  }

  @Test fun summaryWithoutAnyDiaryLineIsNotShown() {
    val stored = MemSummaries(EveningSummaryRecord(tuesday, "เรื่องที่ถูกลบไปแล้ว", SummarySource.TEMPLATE))
    assertNull(presenter(compose = false, summaries = stored).load(at(1, 20)).storySummary)
  }

  @Test fun freePlanIsNotLockedWhilePlusIsNotForSale() {
    val card = assertNotNull(presenter().load(at(1, 20)).weekly)
    assertFalse(card.comparisonLocked)
    assertTrue(card.lines.first().startsWith("สัปดาห์นี้ มีข้อมูล 2 จาก 7 วัน"), card.lines.first())
  }

  @Test fun plusPlanUnlocksTheComparison() {
    assertFalse(assertNotNull(presenter(plan = Plan.PLUS).load(at(1, 20)).weekly).comparisonLocked)
  }

  @Test fun noWeeklyCardWithoutData() {
    assertNull(presenter(emptyList(), FakeEvents(emptyList())).load(at(1, 20)).weekly)
  }

  private fun appt(id: String, start: Long, end: Long?, title: String = id) =
    CaptureEvent(id, start, CaptureSource.CalendarEntry(title), endUtcMs = end)

  private fun withAppointments(vararg appts: CaptureEvent) = FakeEvents(SyntheticWeek.events() + appts)

  @Test fun appointmentsAreInStartOrderWithTheNextOneMarked() {
    val events = withAppointments(
      appt("dentist", at(1, 14), at(1, 15), "  ทำฟัน "),
      appt("standup", at(1, 9), at(1, 10)),
      appt("dinner", at(1, 18), null, ""),
    )
    val today = assertNotNull(presenter(events = events, compose = false).load(at(1, 12)).appointments)
    assertEquals(listOf("standup", "ทำฟัน", "นัดไม่มีชื่อ"), today.rows.map { it.title })
    assertEquals(listOf("09:00", "14:00", "18:00"), today.rows.map { it.timeText })
    assertEquals(listOf(true, false, false), today.rows.map { it.isPast })
    assertEquals(listOf(false, true, false), today.rows.map { it.isNext })
    assertEquals(0, today.moreCount)
  }

  @Test fun anOngoingAppointmentIsTheNextOne() {
    val events = withAppointments(appt("a", at(1, 9), at(1, 10)), appt("b", at(1, 14), at(1, 15)))
    val rows = assertNotNull(presenter(events = events, compose = false).load(at(1, 14, 30)).appointments).rows
    assertEquals(listOf(true, false), rows.map { it.isPast })
    assertEquals(listOf(false, true), rows.map { it.isNext })
  }

  @Test fun eveningShowsTodaysPastAppointmentsWithNoNext() {
    val events = withAppointments(appt("a", at(1, 9), at(1, 10)), appt("b", at(1, 14), null))
    val rows = assertNotNull(presenter(events = events, compose = false).load(at(1, 20)).appointments).rows
    assertTrue(rows.all { it.isPast })
    assertTrue(rows.none { it.isNext })
  }

  @Test fun moreThanFourDropsPastOnesFirstAndCountsTheRest() {
    val events = withAppointments(*(8..13).map { h -> appt("h$h", at(1, h), at(1, h, 30)) }.toTypedArray())
    val today = assertNotNull(presenter(events = events, compose = false).load(at(1, 9, 45)).appointments)
    assertEquals(listOf("h10", "h11", "h12", "h13"), today.rows.map { it.title })
    assertTrue(today.rows.first().isNext)
    assertEquals(2, today.moreCount)
  }

  @Test fun noAppointmentsHidesTheCard() {
    assertNull(presenter().load(at(1, 12)).appointments)
  }

  @Test fun deletedAppointmentsDoNotShow() {
    val events = withAppointments(appt("a", at(1, 9), at(1, 10)), appt("b", at(1, 14), at(1, 15)))
    events.delete("a")
    assertEquals(listOf("b"), assertNotNull(presenter(events = events, compose = false).load(at(1, 8)).appointments).rows.map { it.title })
    events.delete("b")
    assertNull(presenter(events = events, compose = false).load(at(1, 8)).appointments)
  }

  @Test fun todayIsTheLocalDayNotTheUtcDay() {
    // tz +7: local 00:00 today is 17:00 UTC the day before
    val events = withAppointments(
      appt("yesterdayLate", at(0, 23, 59), null),
      appt("midnight", at(1, 0), at(1, 0, 30)),
      appt("lastMinute", at(1, 23, 59), null),
      appt("tomorrow", at(2, 0), null),
    )
    val rows = assertNotNull(presenter(events = events, compose = false).load(at(1, 12)).appointments).rows
    assertEquals(listOf("midnight", "lastMinute"), rows.map { it.title })
    assertEquals(listOf("00:00", "23:59"), rows.map { it.timeText })
  }

  @Test fun decisionsUseAppNameOrSelectedTextWording() {
    val o1 = offer("o1", "Meeting", "10:00", appName = "ChatApp")
    val o2 = offer("o2", "Lunch", "12:00", appName = null, warning = "conflict")
    val state = presenter(offers = FakePendingOffers(listOf(o1, o2))).load(at(1, 12))
    assertEquals(2, state.decisions.size)
    assertEquals("o1", state.decisions[0].id)
    assertEquals("เจอนัดจาก ChatApp", state.decisions[0].heading)
    assertEquals("Meeting · 10:00", state.decisions[0].detail)
    assertNull(state.decisions[0].warning)
    assertEquals("o2", state.decisions[1].id)
    assertEquals("เจอนัดจากข้อความที่เลือก", state.decisions[1].heading)
    assertEquals("Lunch · 12:00", state.decisions[1].detail)
    assertEquals("conflict", state.decisions[1].warning)
  }

  @Test fun expiredOfferIsDeletedAndNotShown() {
    val now = at(1, 12)
    val expired = offer("o1", "Old", expiresUtcMs = now - 1000L)
    val active = offer("o2", "Active", expiresUtcMs = now + 10_000L)
    val store = FakePendingOffers(listOf(expired, active))
    val state = presenter(offers = store).load(now)
    assertEquals(listOf("o2"), state.decisions.map { it.id })
    assertEquals(listOf("o2"), store.rows.map { it.id })
  }

  @Test fun waitingReplyCountsOnlyOpenDelegatedTasksWaitingForReply() {
    fun delegated(id: String, status: TaskStatus, doneUtcMs: Long? = null) =
      task(id, doneUtcMs = doneUtcMs).copy(status = status, assigneeName = "พี่เอ", sentUtcMs = 1L)
    val tasks = FakeTasks(
      listOf(
        delegated("w1", TaskStatus.WAITING_REPLY),
        delegated("w2", TaskStatus.WAITING_REPLY),
        delegated("acc", TaskStatus.ACCEPTED),
        delegated("done", TaskStatus.WAITING_REPLY, doneUtcMs = 5L),
        task("mine").copy(status = TaskStatus.WAITING_REPLY),
      ),
    )
    val state = presenter(events = FakeEvents(emptyList()), compose = false, tasks = tasks).load(at(1, 12))
    assertEquals(2, state.waitingReplyCount)
  }

  @Test fun taskCountsIgnoresDoneTasks() {
    val now = at(1, 12)
    val openUrgent = task("t1", dueUtcMs = now + 1000L, important = true)
    val openImportant = task("t2", dueUtcMs = null, important = true)
    val doneUrgent = task("t3", dueUtcMs = now + 1000L, important = true, doneUtcMs = now - 1000L)
    val doneSomeday = task("t4", dueUtcMs = null, important = false, doneUtcMs = now - 1000L)
    val state = presenter(tasks = FakeTasks(listOf(openUrgent, openImportant, doneUrgent, doneSomeday))).load(now)
    assertEquals(1, state.taskCounts.importantUrgent)
    assertEquals(1, state.taskCounts.important)
    assertEquals(0, state.taskCounts.urgent)
    assertEquals(0, state.taskCounts.someday)
    assertEquals(2, state.taskCounts.total)
  }

  @Test fun isDayOneIsFalseWithOneOpenTaskOrOneOffer() {
    val withTask = presenter(emptyList(), FakeEvents(emptyList()), compose = false, tasks = FakeTasks(listOf(task("t1")))).load(at(1, 20))
    assertFalse(withTask.isDayOne)

    val withOffer = presenter(emptyList(), FakeEvents(emptyList()), compose = false, offers = FakePendingOffers(listOf(offer("o1", "Sync")))).load(at(1, 20))
    assertFalse(withOffer.isDayOne)
  }

  @Test fun greetingFollowsTheClockIncludingBeforeDawn() {
    val p = presenter()
    assertEquals("สวัสดีตอนเช้า", p.load(at(2, 3)).greeting)
    assertEquals("สวัสดีตอนเช้า", p.load(at(2, 10, 59)).greeting)
    assertEquals("สวัสดีตอนกลางวัน", p.load(at(2, 11)).greeting)
    assertEquals("สวัสดีตอนกลางวัน", p.load(at(2, 16, 59)).greeting)
    assertEquals("สวัสดีตอนเย็น", p.load(at(2, 17)).greeting)
    assertEquals("สวัสดีตอนเย็น", p.load(at(2, 23, 59)).greeting)
  }

  private val home = PlaceRecord("home", 16.0, 102.0, "บ้าน", PlaceCategory.HOME, confirmed = true)
  private fun stillAt(place: PlaceRecord, since: Long) =
    FakeEvents(listOf(CaptureEvent("start", since, CaptureSource.DwellStart, place = EventPlace(place.lat, place.lon))))

  @Test fun aDayInOnePlaceHasNumbersAndALineThoughTheStayIsStillOpen() {
    val s = presenter(listOf(home), stillAt(home, at(0, 19)), compose = false).load(at(2, 8))
    val stats = assertNotNull(s.stats)
    assertEquals(1, stats.placeCount)
    assertEquals(0, stats.outOfHomeMinutes)
    assertEquals(listOf("อยู่ที่บ้านทั้งวัน"), s.storyLines)
    assertEquals(0, s.storyLineCount) // not a diary line
    assertFalse(s.isDayOne)
  }

  @Test fun todayInOnePlaceIsWordedAsStillGoingAndAnUnconfirmedPlaceIsNotNamed() {
    val atHome = presenter(listOf(home), stillAt(home, at(0, 19)), compose = false).load(at(1, 20))
    assertEquals(listOf("อยู่ที่บ้านมาตลอดวัน"), atHome.storyLines)
    val guess = home.copy(label = "ร้านลับ", confirmed = false)
    assertEquals(listOf("อยู่ที่เดิมทั้งวัน"), presenter(listOf(guess), stillAt(guess, at(0, 19)), compose = false).load(at(2, 8)).storyLines)
  }

  @Test fun aStayThatBeganMidDayIsNotCalledAllDay() {
    val s = presenter(listOf(home), stillAt(home, at(1, 12)), compose = false).load(at(2, 8))
    assertEquals(1, assertNotNull(s.stats).placeCount)
    assertTrue(s.storyLines.isEmpty())
  }

  @Test fun appointmentsDoNotCountAsOpenTasks() {
    val events = FakeEvents(
      listOf(
        appt("over", at(1, 9), at(1, 10)),
        appt("now", at(1, 11), at(1, 13)),
        appt("later", at(1, 15), null),
        appt("tomorrow", at(2, 9), null),
      ),
    )
    val state = presenter(places = emptyList(), events = events, compose = false, tasks = FakeTasks()).load(at(1, 12))
    assertNotNull(state.appointments)
    assertEquals(0, state.taskCounts.urgent)
    assertEquals(0, state.taskCounts.total)
    assertTrue(state.topTasks.isEmpty())
    assertFalse(state.isDayOne)
  }

  @Test fun taskCountsAndTopTasksUseSameOpenTasksSource() {
    val now = at(1, 12)
    val events = withAppointments(
      appt("now", at(1, 11), at(1, 13)),
      appt("later", at(1, 15), null),
    )
    val smallTasks = FakeTasks(
      listOf(
        task("iu", "Important urgent", dueUtcMs = now + 1000L, important = true),
        task("u", "Urgent only", dueUtcMs = now + 2000L, important = false),
        task("i", "Important only", dueUtcMs = null, important = true),
        task("s", "Someday", dueUtcMs = null, important = false),
        task("done", "Done task", dueUtcMs = now + 1000L, important = true, doneUtcMs = now - 1000L),
      ),
    )
    val state = presenter(events = events, compose = false, tasks = smallTasks).load(now)
    assertEquals(1, state.taskCounts.importantUrgent)
    assertEquals(1, state.taskCounts.urgent)
    assertEquals(1, state.taskCounts.important)
    assertEquals(1, state.taskCounts.someday)
    assertEquals(4, state.taskCounts.total)
    assertEquals(state.taskCounts.total, state.topTasks.size)
    assertEquals(state.taskCounts.importantUrgent + state.taskCounts.urgent, state.topTasks.count { it.isUrgent })
    assertEquals(state.taskCounts.important, state.topTasks.count { !it.isUrgent && it.important })
    assertEquals(state.taskCounts.someday, state.topTasks.count { !it.isUrgent && !it.important })

    val moreThanCap = FakeTasks((1..7).map { idx -> task("t$idx", "Task $idx", dueUtcMs = now + idx * 1000L) })
    val cappedState = presenter(events = events, compose = false, tasks = moreThanCap).load(now)
    assertEquals(7, cappedState.taskCounts.total)
    assertEquals(HomeBriefPresenter.TOP_TASKS, cappedState.topTasks.size)
  }

  @Test fun yesterdayLinesAlwaysReadYesterdayEvenInEvening() {
    val state = presenter().load(at(2, 19))
    assertEquals(BriefPeriod.EVENING, state.period)
    assertEquals(tuesday, state.yesterdayDay)
    assertEquals(HomeBriefPresenter.STORY_LINES, state.yesterdayLines.size)
    assertEquals(8, state.yesterdayLineCount)
    assertTrue(state.yesterdayLines.first().startsWith("08:15"), state.yesterdayLines.first())
  }

  @Test fun activeGoalsIncludesOnlyActiveGoals() {
    val goals = FakeGoals(
      listOf(
        GoalRecord("g1", GoalKind.WORK, "เปิดสาขาใหม่", "2026Q3", "2026-07-01", "2026-09-30", 1L, 1L, status = GoalStatus.ACTIVE),
        GoalRecord("g2", GoalKind.LIFE, "ออกกำลังกาย", "2026Q3", "2026-07-01", "2026-09-30", 2L, 2L, status = GoalStatus.ACTIVE),
        GoalRecord("g3", GoalKind.WORK, "พักไว้ก่อน", "2026Q3", "2026-07-01", "2026-09-30", 3L, 3L, status = GoalStatus.PARKED),
        GoalRecord("g4", GoalKind.LIFE, "ทำเสร็จแล้ว", "2026Q3", "2026-07-01", "2026-09-30", 4L, 4L, status = GoalStatus.DONE),
      ),
    )
    val state = presenter(compose = false, goals = goals).load(at(1, 12))
    assertEquals(listOf("เปิดสาขาใหม่", "ออกกำลังกาย"), state.activeGoals)
  }

  @Test fun headlineShowsRemainingAppointmentsOrPeriodHeadline() {
    val events = withAppointments(appt("a", at(1, 9), at(1, 10)), appt("b", at(1, 14), at(1, 15)))
    val p = presenter(events = events, compose = false)
    assertEquals("วันนี้มี 2 นัด", p.load(at(1, 8)).headline)
    assertEquals("วันนี้เหลืออีก 1 นัด", p.load(at(1, 12)).headline)
    assertEquals("บ่ายนี้มีอะไรบ้าง", p.load(at(1, 16)).headline)
    assertEquals("บ่ายนี้มีอะไรบ้าง", presenter(compose = false).load(at(1, 12)).headline)
  }

  @Test fun todayLabelUsesWeekdayShortDate() {
    val s = presenter(compose = false).load(at(1, 20))
    assertEquals("วันนี้ · อังคาร 8 ก.ย.", s.todayLabel)
  }

  @Test fun topTasksSortedByDueNullLastCappedAtFiveAndExcludesDone() {
    val now = at(1, 12) // Tuesday 2026-09-08 12:00 +07:00
    val overdueDue = now - 3_600_000L
    val todayDue = TaskRules.dueOfDay("2026-09-08", tz)
    val tomorrowDue = TaskRules.dueOfDay("2026-09-09", tz)
    val laterDue = TaskRules.dueOfDay("2026-09-10", tz)
    val tasks = FakeTasks(
      listOf(
        task("done", "Done task", dueUtcMs = overdueDue, important = true, doneUtcMs = now - 1000L),
        task("nodue-late", "No due late", dueUtcMs = null, important = false).copy(createdUtcMs = 200L),
        task("nodue-early", "No due early", dueUtcMs = null, important = true).copy(createdUtcMs = 100L),
        task("later", "Later", dueUtcMs = laterDue, important = true).copy(createdUtcMs = 10L),
        task("tomorrow", "Tomorrow", dueUtcMs = tomorrowDue, important = false).copy(createdUtcMs = 20L),
        task("today", "Today", dueUtcMs = todayDue, important = true).copy(createdUtcMs = 30L),
        task("overdue", "Overdue", dueUtcMs = overdueDue, important = false).copy(createdUtcMs = 40L),
      ),
    )

    val top = presenter(compose = false, tasks = tasks).load(now).topTasks
    assertEquals(HomeBriefPresenter.TOP_TASKS, top.size)
    assertEquals(listOf("overdue", "today", "tomorrow", "later", "nodue-early"), top.map { it.id })
    assertTrue(top[0].isOverdue)
    assertEquals("วันนี้", top[0].dueText)
    assertEquals(TaskQuadrant.URGENT, top[0].quadrant)
    assertFalse(top[1].isOverdue)
    assertEquals("วันนี้", top[1].dueText)
    assertEquals(TaskQuadrant.IMPORTANT_URGENT, top[1].quadrant)
    assertEquals("พรุ่งนี้", top[2].dueText)
    assertEquals("10 ก.ย.", top[3].dueText)
    assertNull(top[4].dueText)
    assertEquals(TaskQuadrant.IMPORTANT, top[4].quadrant)
  }

  @Test fun aLongStoredConflictIsCutButKeepsItsTimes() {
    val store = FakePendingOffers(listOf(offer("o1", "ประชุม", warning = "ชนกับ “${"ขอเชิญร่วมประชุมประจำปี ".repeat(20)}” 09:00–10:00")))
    val warning = presenter(compose = false, offers = store).loadDecisions(0L).single().warning.orEmpty()
    assertTrue(warning.length < 90, warning)
    assertTrue(warning.startsWith("ชนกับ “ขอเชิญ") && warning.endsWith("” 09:00–10:00"), warning)
  }

  @Test fun loadDecisionsDeletesExpiredAndReturnsActive() {
    val now = at(1, 12)
    val store = FakePendingOffers(
      listOf(
        offer("exp", "Expired", expiresUtcMs = now - 1000L),
        offer("act", "Active", "14:00", appName = "LINE", expiresUtcMs = now + 60_000L),
      ),
    )
    val decisions = presenter(compose = false, offers = store).loadDecisions(now)
    assertEquals(listOf("act"), decisions.map { it.id })
    assertEquals("เจอนัดจาก LINE", decisions.single().heading)
    assertEquals(listOf("act"), store.rows.map { it.id })
  }
}
