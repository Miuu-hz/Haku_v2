package com.bbpillow.haku.surface.memory

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.EventMarkKey
import com.bbpillow.haku.capture.EventMarkStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.goal.GoalKind
import com.bbpillow.haku.goal.GoalRecord
import com.bbpillow.haku.goal.GoalStepRecord
import com.bbpillow.haku.goal.GoalStore
import com.bbpillow.haku.goal.HabitDayRecord
import com.bbpillow.haku.goal.HitSource
import com.bbpillow.haku.goal.LifeAreaRecord
import com.bbpillow.haku.goal.LifeRate
import com.bbpillow.haku.goal.MinimumHitRecord
import com.bbpillow.haku.goal.MinimumRecord
import com.bbpillow.haku.goal.WeeklyReviewRecord
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalMemoryStore
import com.bbpillow.haku.network.external.ExternalNoteRecord
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalAccess
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.network.external.ExternalGrantRecord
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.surface.widget.WidgetBackground
import com.bbpillow.haku.surface.widget.WidgetConfigRecord
import com.bbpillow.haku.surface.widget.WidgetConfigStore
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/** Forget-everything clears the goal tables, calendar marks and widget settings, and resets the new brief settings. */
class ForgetGoalsTest {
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
  private val connections = ConnectionStore(db)
  private val goals = GoalStore(db)
  private val eventMarks = EventMarkStore(db)
  private val widgets = WidgetConfigStore(db)
  private val at = 1_790_121_600_000L
  private val markKey = EventMarkKey.of("cal-1", at)

  @AfterTest fun close() = db.close()

  @Test fun forgetEverythingClearsGoalsMarksAndWidgetsAndResetsBriefSettings() {
    goals.putGoal(GoalRecord("g1", GoalKind.LIFE, "ครอบครัว", "2026-Q4", "2026-10-05", "2027-01-02", at, at))
    goals.putStep(GoalStepRecord("s1", "g1", "กินข้าวเย็น"))
    goals.putArea(LifeAreaRecord("a1", "ครอบครัว", rate = LifeRate.GOOD))
    goals.putMinimum(MinimumRecord("m1", "a1", "กินข้าวเย็นด้วยกัน", perWeek = 2))
    goals.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.USER))
    goals.putHabitDay(HabitDayRecord("m1", "2026-12-02"))
    goals.putReview(WeeklyReviewRecord("2026-W49", at))
    eventMarks.mark(markKey, at)
    widgets.put(WidgetConfigRecord(7, background = WidgetBackground.DARK, showWhenLocked = true))
    profile.save(ProfileRecord(onboarded = true, briefMaxPerDay = 1, quietFromMinute = 60, quietToMinute = 120, mutedKinds = listOf("X")))

    ForgetEverything(
      events, places, ledger, summaries, memory, profile, connections,
      goals = goals, eventMarks = eventMarks, widgets = widgets,
    ).run()

    assertTrue(goals.goals().isEmpty())
    assertTrue(goals.steps("g1").isEmpty())
    assertTrue(goals.areas().isEmpty())
    assertTrue(goals.minimums("a1").isEmpty())
    assertTrue(goals.hits("m1").isEmpty())
    assertTrue(goals.habitDays("m1").isEmpty())
    assertTrue(goals.reviews().isEmpty())
    assertFalse(eventMarks.isDone(markKey))
    assertEquals(WidgetConfigRecord(7), widgets.get(7))

    val after = profile.load()
    assertTrue(after.onboarded, "onboarding choices are kept")
    assertEquals(ProfileRecord.DEFAULT_BRIEF_MAX_PER_DAY, after.briefMaxPerDay)
    assertNull(after.quietFromMinute)
    assertNull(after.quietToMinute)
    assertEquals(emptyList(), after.mutedKinds)
  }

  @Test fun forgetEverythingClearsExternalAiTables() {
    val external = ExternalMemoryStore(db)
    external.putProject(ExternalProjectRecord("p1", "n", setOf("you"), ExternalAccess.READ, at))
    external.putConnection(ExternalConnectionRecord("c1", "Claude", setOf("p1"), at))
    external.putGrant(ExternalGrantRecord("c1", "p1", at + 1, once = false))
    external.addNote(ExternalNoteRecord("n1", "c1", "p1", "t", at))
    external.appendLog(ExternalAccessLogRecord(at, "c1", "p1", "search", ExternalOutcome.OK, 5))

    ForgetEverything(events, places, ledger, summaries, memory, profile, connections, external = external).run()

    assertTrue(external.projects().isEmpty() && external.connections().isEmpty())
    assertTrue(external.notes().isEmpty() && external.log(10).isEmpty())
    assertNull(external.activeGrant("c1", "p1", at))
  }
}
