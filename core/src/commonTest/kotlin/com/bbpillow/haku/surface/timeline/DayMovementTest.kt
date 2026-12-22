package com.bbpillow.haku.surface.timeline

import com.bbpillow.haku.capture.ActivityKind
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureIds
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.OpenStay
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceRecognitionInput
import com.bbpillow.haku.capture.PlaceRecognizer
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.PlaceVisitRecord
import com.bbpillow.haku.capture.SyntheticWeek
import com.bbpillow.haku.capture.TripAnalyzer
import com.bbpillow.haku.capture.diary.DiaryComposeInput
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryTemplates
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.capture.diary.FakePlaces
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.thinking.summary.FakeSummaries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class DayMovementTest {
  private val tz = 420
  private val minMs = 60_000L
  private val hourMs = 3_600_000L
  private val dayMs = 86_400_000L
  private val day = "2026-09-08"
  private val dayStart = requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) - tz * minMs
  private val dayEnd = dayStart + dayMs

  private val home = PlaceRecord("h", 13.7563, 100.5018, label = null, category = PlaceCategory.HOME, confirmed = true)
  private val office = PlaceRecord("o", 13.8013, 100.5018, label = "ออฟฟิศสีลม", category = PlaceCategory.WORK, confirmed = true)
  // Unconfirmed place with a guessed category and autoName: must keep OTHER category and autoName
  private val cafe = PlaceRecord("c", 13.7563, 100.5108, label = "ชื่อเดา", category = PlaceCategory.WORK, confirmed = false, autoName = "คาเฟ่")
  private val places = listOf(home, office, cafe)

  private fun localAt(hour: Int, minute: Int = 0): Long = dayStart + hour * hourMs + minute * minMs

  private fun act(t: Long, kind: ActivityKind, entering: Boolean = true) =
    CaptureEvent(CaptureIds.activity(kind, entering, t), t, CaptureSource.ActivityTransition(kind, entering))

  @Test fun normalDayWithTwoMoves() {
    val v1Start = localAt(7, 0)
    val v1End = localAt(8, 0)
    val v2Start = localAt(8, 15)
    val v2End = localAt(12, 0)
    val v3Start = localAt(12, 30)
    val v3End = localAt(13, 30)
    val visits = listOf(
      PlaceVisitRecord(home.id, v1Start, v1End),
      PlaceVisitRecord(office.id, v2Start, v2End),
      PlaceVisitRecord(cafe.id, v3Start, v3End),
    )
    val activities = listOf(
      act(localAt(8, 5), ActivityKind.WALKING),
      act(localAt(12, 10), ActivityKind.IN_VEHICLE),
    )
    val movement = assertNotNull(
      DayMovement.build(
        visits = visits,
        places = places,
        activities = activities,
        lineTimesUtcMs = listOf(v1Start, v1End, v2Start, v2End, v3Start, v3End),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
        steps = 4_210L,
      ),
    )

    assertEquals(5, movement.segments.size)
    val s1 = assertIs<DaySegment.Stay>(movement.segments[0])
    assertEquals("บ้าน", s1.placeLabel)
    assertEquals(PlaceCategory.HOME, s1.category)
    assertEquals("07:00", s1.from)
    assertEquals("08:00", s1.to)
    assertEquals(60 * minMs, s1.durationMs)
    assertEquals(1, s1.mapNumber)

    val m1 = assertIs<DaySegment.Move>(movement.segments[1])
    assertEquals(15 * minMs, m1.durationMs)
    assertEquals(ActivityKind.WALKING, m1.mode)
    assertEquals(PlaceRecognizer.distanceMeters(home.lat, home.lon, office.lat, office.lon), m1.distanceMeters)

    val s2 = assertIs<DaySegment.Stay>(movement.segments[2])
    assertEquals("ออฟฟิศสีลม", s2.placeLabel)
    assertEquals(PlaceCategory.WORK, s2.category)
    assertEquals(2, s2.mapNumber)

    val m2 = assertIs<DaySegment.Move>(movement.segments[3])
    assertEquals(30 * minMs, m2.durationMs)
    assertEquals(ActivityKind.IN_VEHICLE, m2.mode)
    assertEquals(PlaceRecognizer.distanceMeters(office.lat, office.lon, cafe.lat, cafe.lon), m2.distanceMeters)

    val s3 = assertIs<DaySegment.Stay>(movement.segments[4])
    assertEquals("คาเฟ่", s3.placeLabel)
    assertEquals(PlaceCategory.OTHER, s3.category)
    assertEquals(3, s3.mapNumber)

    assertEquals(3, movement.totals.placesVisited)
    assertEquals(45 * minMs, movement.totals.movingMs)
    assertEquals(m1.distanceMeters + m2.distanceMeters, movement.totals.distanceMeters)
    assertEquals(4_210L, movement.totals.steps)
    assertEquals("4,210", DayMovement.formatSteps(movement.totals.steps))
  }

  @Test fun overnightStayClippedToLocalDay() {
    val yest20 = dayStart - 4 * hourMs
    val today0815 = localAt(8, 15)
    val today0845 = localAt(8, 45)
    val today1800 = localAt(18, 0)
    val today2000 = localAt(20, 0)
    val tomorrow0730 = dayEnd + 7 * hourMs + 30 * minMs

    val visits = listOf(
      PlaceVisitRecord(home.id, yest20, today0815),
      PlaceVisitRecord(office.id, today0845, today1800),
      PlaceVisitRecord(home.id, today2000, tomorrow0730),
    )
    val movement = assertNotNull(
      DayMovement.build(
        visits = visits,
        places = places,
        activities = emptyList(),
        lineTimesUtcMs = listOf(today0815, today0845, today1800, today2000),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
      ),
    )

    assertEquals(5, movement.segments.size)
    val morningHome = assertIs<DaySegment.Stay>(movement.segments[0])
    assertEquals("00:00", morningHome.from)
    assertEquals("08:15", morningHome.to)
    assertEquals(8 * hourMs + 15 * minMs, morningHome.durationMs)
    assertEquals(1, morningHome.mapNumber)

    assertIs<DaySegment.Move>(movement.segments[1])
    assertIs<DaySegment.Stay>(movement.segments[2])

    val eveningGap = assertIs<DaySegment.Gap>(movement.segments[3])
    assertEquals(120 * minMs, eveningGap.durationMs)
    assertEquals("ไม่มีข้อมูล", eveningGap.label)

    val nightHome = assertIs<DaySegment.Stay>(movement.segments[4])
    assertEquals("20:00", nightHome.from)
    assertEquals("24:00", nightHome.to)
    assertEquals(4 * hourMs, nightHome.durationMs)
    assertEquals(3, nightHome.mapNumber)
    assertEquals(2, movement.totals.placesVisited) // Home + Office
  }

  @Test fun stayInProgressShowsUntilNowAndClipsOvernightOpenStay() {
    val yest20 = dayStart - 4 * hourMs
    val today0815 = localAt(8, 15)
    val today0845 = localAt(8, 45)
    val now1130 = localAt(11, 30)

    val movement = assertNotNull(
      DayMovement.build(
        visits = listOf(PlaceVisitRecord(home.id, yest20, today0815)),
        places = places,
        activities = listOf(act(localAt(8, 25), ActivityKind.IN_VEHICLE)),
        lineTimesUtcMs = listOf(today0815),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
        nowUtcMs = now1130,
        openStay = OpenStay(today0845, office.lat, office.lon),
      ),
    )

    assertEquals(3, movement.segments.size)
    val move = assertIs<DaySegment.Move>(movement.segments[1])
    assertEquals(30 * minMs, move.durationMs)
    assertEquals(ActivityKind.IN_VEHICLE, move.mode)

    val open = assertIs<DaySegment.Stay>(movement.segments[2])
    assertEquals("ออฟฟิศสีลม", open.placeLabel)
    assertEquals("08:45", open.from)
    assertEquals("ถึงตอนนี้", open.to)
    assertEquals(2 * hourMs + 45 * minMs, open.durationMs)
    assertEquals(2, open.mapNumber)
    assertTrue(open.isCurrent)

    // Overnight open stay alone (day at one place) still builds a single clipped Stay
    val overnightOpenOnly = assertNotNull(
      DayMovement.build(
        visits = emptyList(),
        places = places,
        activities = emptyList(),
        lineTimesUtcMs = emptyList(),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
        nowUtcMs = localAt(9, 30),
        openStay = OpenStay(yest20, home.lat, home.lon),
      ),
    )
    assertEquals(1, overnightOpenOnly.segments.size)
    val onlyStay = assertIs<DaySegment.Stay>(overnightOpenOnly.segments.single())
    assertEquals("00:00", onlyStay.from)
    assertEquals("ถึงตอนนี้", onlyStay.to)
    assertEquals(9 * hourMs + 30 * minMs, onlyStay.durationMs)
    assertEquals(1, onlyStay.mapNumber)
    assertTrue(onlyStay.isCurrent)
    assertEquals(1, overnightOpenOnly.totals.placesVisited)
  }

  @Test fun longGapBecomesGapAndNeverATrip() {
    val s1Start = localAt(7, 0)
    val s1End = localAt(8, 0)
    val s2Start = localAt(10, 0) // 120 min > DiaryThresholds.MAX_TRAVEL_MS (90 min)
    val s2End = localAt(12, 0)
    val movement = assertNotNull(
      DayMovement.build(
        visits = listOf(
          PlaceVisitRecord(home.id, s1Start, s1End),
          PlaceVisitRecord(office.id, s2Start, s2End),
        ),
        places = places,
        activities = listOf(act(localAt(8, 30), ActivityKind.IN_VEHICLE)),
        lineTimesUtcMs = listOf(s1Start, s1End, s2Start, s2End),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
      ),
    )

    assertEquals(3, movement.segments.size)
    val gap = assertIs<DaySegment.Gap>(movement.segments[1])
    assertEquals("ไม่มีข้อมูล", gap.label)
    assertEquals(120 * minMs, gap.durationMs)
    assertEquals(0L, movement.totals.movingMs)
    assertEquals(0.0, movement.totals.distanceMeters)
  }

  @Test fun deletedStopIsHiddenInMovementAndPresenter() {
    val s1Start = localAt(7, 0)
    val s1End = localAt(8, 15)
    val deletedStart = localAt(8, 35)
    val deletedEnd = localAt(9, 35)
    val s3Start = localAt(9, 50)
    val s3End = localAt(17, 0)
    val movement = assertNotNull(
      DayMovement.build(
        visits = listOf(
          PlaceVisitRecord(home.id, s1Start, s1End),
          PlaceVisitRecord(cafe.id, deletedStart, deletedEnd),
          PlaceVisitRecord(office.id, s3Start, s3End),
        ),
        places = places,
        activities = emptyList(),
        lineTimesUtcMs = listOf(s1Start, s1End, s3Start, s3End),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
      ),
    )

    val stays = movement.segments.filterIsInstance<DaySegment.Stay>()
    assertEquals(2, stays.size)
    assertEquals(listOf("บ้าน", "ออฟฟิศสีลม"), stays.map { it.placeLabel })
    assertEquals(listOf(1, 2), stays.map { it.mapNumber })
    assertEquals(2, movement.totals.placesVisited)
    // Gap between 08:15 and 09:50 is 95 min (> 90 min) -> Gap, not a fake Move through the deleted cafe
    assertIs<DaySegment.Gap>(movement.segments[1])

    // Full presenter integration: delete both diary lines for stop 2 (cafe lunch) and keep steps across delete
    val events = FakeEvents(SyntheticWeek.events())
    val recognizedPlaces = PlaceRecognizer.recognize(
      PlaceRecognitionInput(PlaceRecognizer.pairDwells(SyntheticWeek.events()), emptyList(), SyntheticWeek.TZ_OFFSET_MIN),
    ).places
    val memory = MemoryStore(FakeFileSystem(), "/mem".toPath())
    val composer = DiaryComposer(events, FakePlaces(recognizedPlaces), memory, FakeLedger())
    composer.compose(DiaryComposeInput(day, SyntheticWeek.TZ_OFFSET_MIN))
    val presenter = TimelinePresenter(composer, memory, FakeSummaries(), SyntheticWeek.TZ_OFFSET_MIN)

    val before = presenter.load(day, "2026-09-10", nowUtcMs = dayEnd, steps = 3_100L)
    val initialMovement = assertNotNull(before.movement)
    assertEquals(3_100L, initialMovement.totals.steps)
    val stop2Lines = before.lines.filter { it.mapNumber == 3 || (it.time == "12:40" || it.time == "13:20") }
    assertEquals(2, stop2Lines.size)

    var after = before
    stop2Lines.forEach { line ->
      val currentLine = after.lines.first { it.recordId == line.recordId }
      after = presenter.delete(after, currentLine)
    }
    val afterMovement = assertNotNull(after.movement)
    val afterMapNumbers = afterMovement.segments.filterIsInstance<DaySegment.Stay>().mapNotNull { it.mapNumber }
    assertEquals(after.map?.points?.map { it.number }, afterMapNumbers)
    assertFalse(afterMovement.segments.filterIsInstance<DaySegment.Stay>().any { it.from == "12:40" })
    assertEquals(3_100L, afterMovement.totals.steps)
  }

  @Test fun noDataReturnsNull() {
    assertNull(
      DayMovement.build(
        visits = emptyList(),
        places = places,
        activities = emptyList(),
        lineTimesUtcMs = emptyList(),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
      ),
    )

    val memory = MemoryStore(FakeFileSystem(), "/empty".toPath())
    val composer = DiaryComposer(FakeEvents(emptyList()), FakePlaces(emptyList()), memory, FakeLedger())
    val presenter = TimelinePresenter(composer, memory, FakeSummaries(), tz)
    val state = presenter.load(day, "2026-09-10")
    assertNull(state.movement)
    assertNull(state.map)
  }

  @Test fun modeUnknownAndThaiModeWords() {
    val s1Start = localAt(8, 0)
    val s1End = localAt(9, 0)
    val s2Start = localAt(9, 25)
    val s2End = localAt(11, 0)

    val movement = assertNotNull(
      DayMovement.build(
        visits = listOf(
          PlaceVisitRecord(home.id, s1Start, s1End),
          PlaceVisitRecord(office.id, s2Start, s2End),
        ),
        places = places,
        activities = listOf(act(localAt(9, 10), ActivityKind.STILL)),
        lineTimesUtcMs = listOf(s1Start, s1End, s2Start, s2End),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
      ),
    )

    val move = assertIs<DaySegment.Move>(movement.segments[1])
    assertNull(move.mode)
    assertEquals("เดินทาง", DayMovement.modeLabel(move.mode))
    assertEquals("เดิน", DayMovement.modeLabel(ActivityKind.WALKING))
    assertEquals("วิ่ง", DayMovement.modeLabel(ActivityKind.RUNNING))
    assertEquals("จักรยาน", DayMovement.modeLabel(ActivityKind.CYCLING))
    assertEquals("รถ", DayMovement.modeLabel(ActivityKind.IN_VEHICLE))
    assertEquals(DiaryTemplates.UNKNOWN_PLACE, DayMovement.labelOf(PlaceRecord("u", 13.7, 100.5, label = "ที่ลับ", category = PlaceCategory.HOME, confirmed = false)))
    assertEquals("450 ม.", DayMovement.formatDistance(450.2))
    assertEquals("5.0 กม.", DayMovement.formatDistance(5_003.0))
    assertEquals("2 ชั่วโมง 15 นาที", DayMovement.formatDuration(135 * minMs))
  }

  @Test fun roundTripAtSamePlaceShownWithModeAndZeroDistanceWhileTripAnalyzerIgnoresIt() {
    val s1Start = localAt(5, 30)
    val s1End = localAt(6, 15)
    val s2Start = localAt(6, 50) // 35 min gap back at home
    val s2End = localAt(8, 15)
    val visits = listOf(
      PlaceVisitRecord(home.id, s1Start, s1End),
      PlaceVisitRecord(home.id, s2Start, s2End),
    )
    val activities = listOf(
      act(localAt(6, 20), ActivityKind.RUNNING),
      act(localAt(6, 35), ActivityKind.RUNNING),
    )

    // Statistics still sees no route between a place and itself
    assertTrue(TripAnalyzer.trips(visits, places, activities).isEmpty())

    val movement = assertNotNull(
      DayMovement.build(
        visits = visits,
        places = places,
        activities = activities,
        lineTimesUtcMs = listOf(s1Start, s1End, s2Start, s2End),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
      ),
    )
    assertEquals(3, movement.segments.size)
    val move = assertIs<DaySegment.Move>(movement.segments[1])
    assertTrue(move.isRoundTrip)
    assertEquals(ActivityKind.RUNNING, move.mode)
    assertEquals(35 * minMs, move.durationMs)
    assertEquals(0.0, move.distanceMeters)
    assertEquals(1, movement.totals.placesVisited)
    assertEquals(35 * minMs, movement.totals.movingMs)
    assertEquals(0.0, movement.totals.distanceMeters)

    // Unknown mode round trip stays isRoundTrip = true with mode = null
    val noModeMovement = assertNotNull(
      DayMovement.build(
        visits = visits,
        places = places,
        activities = emptyList(),
        lineTimesUtcMs = listOf(s1Start, s1End, s2Start, s2End),
        dayStartUtcMs = dayStart,
        dayEndUtcMs = dayEnd,
        tzOffsetMinutes = tz,
      ),
    )
    val unknownMove = assertIs<DaySegment.Move>(noModeMovement.segments[1])
    assertTrue(unknownMove.isRoundTrip)
    assertNull(unknownMove.mode)
    assertEquals(35 * minMs, unknownMove.durationMs)
    assertEquals(0.0, unknownMove.distanceMeters)
    assertEquals(35 * minMs, noModeMovement.totals.movingMs)
    assertEquals(0.0, noModeMovement.totals.distanceMeters)
  }
}
