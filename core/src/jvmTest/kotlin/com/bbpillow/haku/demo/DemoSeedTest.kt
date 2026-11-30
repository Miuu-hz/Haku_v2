package com.bbpillow.haku.demo

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.diary.DiaryComposeInput
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.capture.stats.Entitlements
import com.bbpillow.haku.capture.stats.Plan
import com.bbpillow.haku.capture.stats.StatsSummarizer
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.dream.DreamEngine
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.surface.home.BriefPeriod
import com.bbpillow.haku.surface.home.HomeBriefPresenter
import com.bbpillow.haku.surface.memory.ForgetEverything
import com.bbpillow.haku.surface.memory.TransparencyPresenter
import com.bbpillow.haku.surface.onboarding.AppStart
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.surface.onboarding.StartScreen
import com.bbpillow.haku.surface.timeline.TimelinePresenter
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import com.bbpillow.haku.thinking.summary.SummarySource
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/** The demo seeder against the real stores (SQLite + memory files + index): screens fill, re-seed is a no-op, forget empties it. */
class DemoSeedTest {
  private val tz = 420
  private val fs = FakeFileSystem()
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val pipeline = TextPipeline(DictionarySegmenter(setOf("ที่ทำงาน", "ร้านกาแฟ", "ฟิตเนส", "กาแฟ")))
  private val index = SearchIndexStore(db, pipeline)
  private val memory = IndexedMemoryRepository(MemoryStore(fs, "/mem".toPath()), index)
  private val events = CaptureEventStore(db)
  private val places = PlaceStore(db)
  private val ledger = DiaryLedgerStore(db)
  private val summaries = EveningSummaryStore(fs, "/summaries".toPath())
  private val profile = ProfileStore(fs, "/profile.txt".toPath())
  private val diary = DiaryComposer(events, places, memory, ledger)
  private val connections = com.bbpillow.haku.network.ConnectionStore(db)
  private val tasks = com.bbpillow.haku.task.TaskStore(db)
  private val forget = ForgetEverything(events, places, ledger, summaries, memory, profile, connections, tasks = tasks)
  private val free = object : Entitlements { override val plan = Plan.FREE }
  private val home = HomeBriefPresenter(diary, events, places, tz, summaries, StatsSummarizer(free))
  private val timeline = TimelinePresenter(diary, memory, summaries, tz)
  private val transparency = TransparencyPresenter(memory, forget, connections, tz, diary, places, tasks) { now }

  // Thursday 2026-10-01 20:00 Bangkok, the mockup's evening
  private val now = MemoryFormat.parseUtc("2026-10-01T13:00:00.000Z")!!
  private val today = "2026-10-01"
  private val lastWeek = "2026-09-24"

  private fun seeder() = DemoSeed(events, places, memory, diary, summaries, profile, DreamEngine(memory, pipeline))

  @AfterTest fun close() = db.close()

  @Test fun seedFillsEveryScreen() = runTest {
    val out = seeder().seed(now, tz)
    assertFalse(out.alreadySeeded)
    assertEquals(DemoSeed.DAYS - 1, out.summaries, "every past day gets a checked summary")
    assertTrue(out.events > 100 && out.diaryLines > 80 && out.promotions > 0, out.toString())

    val p = profile.load()
    assertEquals(StartScreen.MAIN, AppStart.screen(p, unlocked = false))
    assertEquals("มิ้นท์", p.style.nickname)

    val brief = home.load(now, p.style)
    assertEquals(BriefPeriod.EVENING, brief.period)
    assertEquals("สวัสดีตอนเย็น มิ้นท์", brief.greeting)
    assertTrue(brief.storyLines.first().startsWith("08:12 ออกจากบ้าน"), brief.storyLines.toString())
    assertTrue(brief.stats!!.placeCount >= 4)
    assertTrue(brief.weekly!!.lines.isNotEmpty(), "weekly card has numbers")

    val morning = home.load(MemoryFormat.parseUtc("2026-09-25T01:00:00.000Z")!!, p.style) // Fri 08:00 looks at Thursday
    assertEquals(lastWeek, morning.storyDay)
    assertNotNull(morning.storySummary)
    assertEquals(SummarySource.DEMO, summaries.find(lastWeek)!!.source)

    val todayLines = timeline.load(today, today).lines
    assertTrue(todayLines.any { it.text.startsWith("ถึงร้านข้าวมันไก่") } && todayLines.any { it.text.contains("“ประชุมทีมขาย”") })
    assertTrue(timeline.load(lastWeek, today).lines.size >= 8)

    val t = transparency.load()
    assertTrue(t.categories.sumOf { it.count } > 6, "user facts plus Dream promotions")
    assertTrue(t.categories.flatMap { it.facts }.any { it.provenance == Provenance.INFERRED_FROM_USER_DATA })
    assertTrue(t.dreamReports.isNotEmpty())
    assertTrue(index.count() > 100, "search index filled")

    println("TODAY:\n" + diary.readDay(today, tz).joinToString("\n") { it.text })
    println("SUMMARY $lastWeek: ${summaries.find(lastWeek)!!.text}")
    println("FACTS: " + t.categories.joinToString { c -> c.slug + "=" + c.facts.map { it.text } })
    println("OUT: $out")
  }

  @Test fun seedingTwiceIsANoOp() = runTest {
    seeder().seed(now, tz)
    val before = listOf(events.count(), index.count(), places.list().size, memory.listDays().sumOf { memory.readDay(it).size })
    assertTrue(seeder().seed(now + 60_000, tz).alreadySeeded)
    assertEquals(before, listOf(events.count(), index.count(), places.list().size, memory.listDays().sumOf { memory.readDay(it).size }))
  }

  @Test fun forgetEverythingLeavesNothingAndReseedWorks() = runTest {
    seeder().seed(now, tz)
    transparency.forgetEverything()

    assertEquals(0, events.count())
    assertTrue(places.list().isEmpty())
    assertTrue(memory.listDays().isEmpty() && memory.listDreamDays().isEmpty())
    assertTrue(memory.listCategories().all { it.factCount == 0 })
    assertTrue(memory.readStanding().isEmpty() && memory.readIntentions().isEmpty())
    assertEquals(0, index.count())
    assertTrue((0 until DemoSeed.DAYS).none { summaries.find(MemoryFormat.dayOf(now - it * 86_400_000L)) != null })
    assertEquals("", profile.load().style.nickname)

    // tombstones hold the old ids only: a later demo run still loads
    val again = seeder().seed(now + 5_000, tz)
    assertFalse(again.alreadySeeded)
    assertTrue(again.events > 100)
  }

  @Test fun cleanTakesBackTheSeedAndLeavesRealData() = runTest {
    seeder().seed(now, tz)
    val realAt = now - 3 * 86_400_000L
    val real = CaptureEvent("real-1", realAt, CaptureSource.CalendarEntry("นัดจริงของฉัน"), endUtcMs = realAt + 3_600_000L)
    events.append(real)
    places.addNew(listOf(PlaceRecord("p-real", 18.79, 98.98)))
    places.confirm(DemoPlace.MALL.id, "ห้างที่ฉันตั้งชื่อเอง", PlaceCategory.OTHER)
    memory.writeCoreFact(CoreFactInput(CoreCategories.YOU, "ของจริง", Provenance.USER_TYPED, now))
    memory.appendDaily(DailyEventInput("จดเองจริง", Provenance.USER_TYPED, realAt))
    diary.compose(DiaryComposeInput(MemoryFormat.dayOf(realAt + tz * 60_000L), tz, profile.load().style))

    val clean = DemoClean(events, places, memory, diary, summaries, profile)
    val plan = clean.run(now, tz, dryRun = true)
    assertTrue(events.count() > 100, "a dry run deletes nothing")
    val out = clean.run(now, tz, dryRun = false)

    assertEquals(plan.copy(inferredFactsLeft = 0), out.copy(inferredFactsLeft = 0))
    assertTrue(out.diaryLines > 80 && out.notes > 0, out.toString())
    assertEquals(listOf(real.id), events.query(CaptureQueryInput(0, now + 86_400_000L)).map { it.id })
    assertEquals(setOf("p-real", DemoPlace.MALL.id), places.list().map { it.id }.filter { it == "p-real" || it.startsWith("demo-") }.toSet())
    assertEquals(listOf("ของจริง"), memory.readCategory(CoreCategories.YOU).filter { it.provenance == Provenance.USER_TYPED }.map { it.text })
    assertTrue(memory.readStanding().isEmpty() && memory.readIntentions().isEmpty())
    val left = memory.listDays().flatMap(memory::readDay).map { it.text }
    assertEquals(2, left.size, left.toString())
    assertTrue(left.any { it.contains("นัดจริงของฉัน") } && "จดเองจริง" in left)
    assertEquals("", profile.load().style.nickname)
    assertEquals(0, clean.run(now, tz, dryRun = false).events, "running again finds nothing")
  }
}
