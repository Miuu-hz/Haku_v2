package com.bbpillow.haku.surface.memory

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.ArrivalNudge
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceLifeArea
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.goal.GoalKind
import com.bbpillow.haku.goal.GoalRecord
import com.bbpillow.haku.goal.GoalStepRecord
import com.bbpillow.haku.goal.GoalStore
import com.bbpillow.haku.goal.HabitDayRecord
import com.bbpillow.haku.goal.HabitPlan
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
import com.bbpillow.haku.task.TaskStore
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/** PDPA right-of-access export includes goals, life areas, minimums with hit days, and place life fields. */
class PdpaGoalExportTest {
  private val tz = 420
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
  private val goals = GoalStore(db)
  private val at = 1_790_121_600_000L
  private val forget = ForgetEverything(events, places, ledger, summaries, memory, profile, connections, goals = goals)
  private val presenter = TransparencyPresenter(memory, forget, connections, tz, diary, places, TaskStore(db), goals = goals) { at }

  @AfterTest fun close() = db.close()

  @Test fun exportIncludesSeededGoalAreasMinimumsAndPlaceFields() {
    goals.putGoal(GoalRecord("g1", GoalKind.WORK, "เปิดสาขาใหม่", "2026-Q4", "2026-10-05", "2027-01-02", at, at, reason = "อยากขยายร้านไปย่านใหม่"))
    goals.putStep(GoalStepRecord("s1", "g1", "หาทำเล", doneUtcMs = at, sort = 1))
    goals.putStep(GoalStepRecord("s2", "g1", "จ้างคนแรก", dueDay = "2026-12-15", delegateName = "พี่ต้น", sort = 2))
    goals.putReview(WeeklyReviewRecord("2026-11-30", reviewedUtcMs = at, note = "ต้องโฟกัสเรื่องทำเลก่อน"))
    goals.putArea(LifeAreaRecord("a1", "สุขภาพ", rate = LifeRate.GOOD))
    goals.putMinimum(MinimumRecord("m1", "a1", "เดินทุกเช้า", perWeek = 3))
    goals.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.USER))
    places.addNew(listOf(PlaceRecord("p1", 13.75, 100.5, label = "ฟิตเนส")))
    places.setLifeArea("p1", PlaceLifeArea.HEALTH)
    places.setArrivalNudge("p1", ArrivalNudge.URGENT_TODAY)
    places.addNew(listOf(PlaceRecord("p2", 1.0, 2.0, label = "ตลาดเช้า")))

    val md = presenter.exportMarkdown()

    assertTrue(md.contains("ตลาดเช้า"), "every remembered place is exported by name")
    assertFalse(md.contains("100.5"), "coordinates stay out")
    assertTrue(md.contains("## เป้าหมาย"), md)
    assertTrue(md.contains("### เปิดสาขาใหม่"))
    assertTrue(md.contains("- [x] หาทำเล"))
    assertTrue(md.contains("- [ ] จ้างคนแรก · กำหนด 2026-12-15 · มอบให้ พี่ต้น"), md)
    assertTrue(md.contains("เหตุผล: อยากขยายร้านไปย่านใหม่"), md)
    assertTrue(md.contains("## ทบทวนรายสัปดาห์"), md)
    assertTrue(md.contains("### 2026-11-30"), md)
    assertTrue(md.contains("ข้ามสัปดาห์นี้: ไม่"), md)
    assertTrue(md.contains("โน้ต: ต้องโฟกัสเรื่องทำเลก่อน"), md)
    assertTrue(md.contains("### สุขภาพ (ระดับ: ไปได้ดี)"))
    assertTrue(md.lines().contains("- เดินทุกเช้า (ต่อสัปดาห์ 3 ครั้ง) ทำแล้ว: 2026-12-01"))
    assertTrue(md.contains("- ฟิตเนส: ด้าน สุขภาพ · ทักเมื่อถึงถ้ามีงานด่วนวันนี้"))
  }

  @Test fun exportShowsLightRestAndDayPlans() {
    goals.putArea(LifeAreaRecord("a1", "สุขภาพ"))
    goals.putMinimum(MinimumRecord("m1", "a1", "เดิน", perWeek = 3))
    goals.putHit(MinimumHitRecord("m1", "2026-12-01", HitSource.USER, light = true))
    goals.putHit(MinimumHitRecord("m1", "2026-12-04", HitSource.USER))
    goals.putHabitDay(HabitDayRecord("m1", "2026-12-02", plan = HabitPlan.REST))
    goals.putHabitDay(HabitDayRecord("m1", "2026-12-03", minute = 420, plan = HabitPlan.LIGHT))
    goals.putHabitDay(HabitDayRecord("m1", "2026-12-04", minute = 1200))
    goals.putHabitDay(HabitDayRecord("m1", "2026-12-05"))

    val md = presenter.exportMarkdown()

    val line = "- เดิน (ต่อสัปดาห์ 3 ครั้ง) ทำแล้ว: 2026-12-01 (แบบเบา), 2026-12-04 พัก: 2026-12-02" +
      " แผนรายวัน: 2026-12-03 แบบเบา 07:00, 2026-12-04 20:00"
    assertTrue(md.lines().contains(line), md)
  }
}
