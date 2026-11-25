package com.bbpillow.haku.demo

import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.PlaceRepository
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryRecord
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.surface.onboarding.ProfileRepository
import com.bbpillow.haku.thinking.summary.EveningSummaryRepository
import com.bbpillow.haku.thinking.summary.SummarySource

/** Counts only, safe to log. A dry run and the real run return the same numbers. */
data class DemoCleanOutput(
  val events: Int,
  val places: Int,
  /** Demo places the user renamed: theirs now, kept. */
  val keptPlaces: Int,
  val diaryLines: Int,
  val notes: Int,
  val coreFacts: Int,
  val standing: Int,
  val intentions: Int,
  val summaries: Int,
  val nickname: Boolean,
  /** Inferred facts still there: Dream may have promoted demo themes, the user decides those. */
  val inferredFactsLeft: Int,
)

/**
 * DEBUG ONLY. Takes back what [DemoSeed] wrote and nothing else, for a phone that also holds real data: rows match by the
 * demo id prefix or by the exact seeded text. A diary line goes only when it is gone from its day once the demo events
 * are, or when it quotes a demo appointment.
 */
class DemoClean(
  private val events: CaptureEventRepository,
  private val places: PlaceRepository,
  private val memory: MemoryRepository,
  private val diary: DiaryComposer,
  private val summaries: EveningSummaryRepository,
  private val profile: ProfileRepository,
) {
  fun run(nowUtcMs: Long, tzOffsetMinutes: Int, dryRun: Boolean): DemoCleanOutput {
    val demoEvents = events.query(CaptureQueryInput(0, nowUtcMs + 60 * DAY_MS)).filter { it.id.startsWith(DemoSeed.PREFIX) }
    val demoIds = demoEvents.mapTo(mutableSetOf()) { it.id }
    val days = localDays(demoEvents.map { it.timeUtcMs + tzOffsetMinutes * 60_000L })
    val (mine, renamed) = places.list().filter { it.id.startsWith("${DemoSeed.PREFIX}place-") }.partition(::isUntouched)
    val lines = days.flatMap { demoLines(it, tzOffsetMinutes, demoIds) }
    val notes = days.flatMap { diary.readDay(it, tzOffsetMinutes) }.filter { it.provenance == Provenance.USER_TYPED && it.text in NOTE_LINES }
    val facts = DemoSeed.CORE_FACTS.flatMap { (cat, text) -> typed(memory.readCategory(cat), setOf(text)).map { cat to it } }
    val standing = typed(memory.readStanding(), setOf(DemoSeed.STANDING))
    val intentions = typed(memory.readIntentions(), DemoSeed.INTENTIONS.toSet())
    val demoSummaries = days.filter { summaries.find(it)?.source == SummarySource.DEMO }
    val p = profile.load()
    val nickname = p.style.nickname == DemoSeed.NICKNAME

    if (!dryRun) {
      demoEvents.forEach { events.delete(it.id) }
      mine.forEach { places.delete(it.id) }
      (lines + notes).forEach { memory.deleteDaily(MemoryFormat.dayOf(it.atEpochMs), it.id) }
      facts.forEach { (cat, r) -> memory.deleteCoreFact(cat, r.id) }
      standing.forEach { memory.deleteStanding(it.id) }
      intentions.forEach { memory.deleteIntention(it.id) }
      demoSummaries.forEach { summaries.delete(it) }
      if (nickname) profile.save(p.copy(style = p.style.copy(nickname = "")))
    }
    val inferred = CoreCategories.defaults.keys.sumOf { c -> memory.readCategory(c).count { it.provenance == Provenance.INFERRED_FROM_USER_DATA } }
    return DemoCleanOutput(
      demoEvents.size, mine.size, renamed.size, lines.size, notes.size, facts.size, standing.size, intentions.size,
      demoSummaries.size, nickname, inferred,
    )
  }

  private fun localDays(localMs: List<Long>): List<String> {
    if (localMs.isEmpty()) return emptyList()
    return (localMs.min() / DAY_MS..localMs.max() / DAY_MS).map { MemoryFormat.dayOf(it * DAY_MS) }
  }

  private fun isUntouched(p: PlaceRecord) = DemoPlace.entries.any { it.id == p.id && it.label == p.label }

  private fun typed(records: List<MemoryRecord>, texts: Set<String>) =
    records.filter { it.provenance == Provenance.USER_TYPED && it.text in texts }

  /** Records of the day whose line only exists because of demo events. Read-only. */
  private fun demoLines(day: String, tz: Int, demoIds: Set<String>): List<MemoryRecord> {
    val gone = diary.lineIdsOfDay(day, tz) - diary.lineIdsOfDay(day, tz, without = demoIds)
    return diary.readDay(day, tz).filter { r ->
      r.provenance == Provenance.INFERRED_FROM_USER_DATA &&
        (diary.lineIdOf(MemoryFormat.dayOf(r.atEpochMs), r.id) in gone || APPOINTMENTS.any { r.text.contains("“$it”") })
    }
  }

  private companion object {
    const val DAY_MS = 86_400_000L
    val PLANS = (0..6).flatMap { d -> (0..1).flatMap { week -> (-4..4).map { DemoDays.plan(d, week, jitter = it) } } } // every jitter the seeder uses
    val NOTE_LINES = PLANS.flatMap { it.notes }.map { "${DemoSeed.hhmm(it.minute)} ${it.text}" }.toSet()
    val APPOINTMENTS = PLANS.flatMap { it.appts }.map { it.title }.toSet()
  }
}
