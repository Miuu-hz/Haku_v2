package com.bbpillow.haku.surface.timeline

import com.bbpillow.haku.capture.ActivityKind
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.OpenStay
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceRecognizer
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.PlaceThresholds
import com.bbpillow.haku.capture.PlaceVisitRecord
import com.bbpillow.haku.capture.TripAnalyzer
import com.bbpillow.haku.capture.diary.DiaryTemplates
import com.bbpillow.haku.capture.diary.DiaryThresholds
import com.bbpillow.haku.memory.MemoryFormat
import kotlin.math.roundToLong

/** One ordered piece of a local day's movement summary. */
sealed interface DaySegment {
  val durationMs: Long

  data class Stay(
    val placeLabel: String,
    val category: PlaceCategory,
    val from: String,
    val to: String,
    override val durationMs: Long,
    val mapNumber: Int? = null,
    val isCurrent: Boolean = false,
  ) : DaySegment

  data class Move(
    override val durationMs: Long,
    val distanceMeters: Double,
    val mode: ActivityKind?,
    val isRoundTrip: Boolean = false,
  ) : DaySegment

  data class Gap(
    override val durationMs: Long,
    val label: String = DayMovement.NO_DATA,
  ) : DaySegment
}

/** Day-level totals derived from the rendered segments and [DailyStepStore]. */
data class DayMovementTotals(
  val placesVisited: Int,
  val movingMs: Long,
  val distanceMeters: Double,
  val steps: Long = 0L,
)

/** Everything [DayMovementCard] renders for one local day. */
data class DayMovement(
  val segments: List<DaySegment>,
  val totals: DayMovementTotals,
) {
  private data class ResolvedStop(
    val visit: PlaceVisitRecord,
    val place: PlaceRecord,
    val mapNumber: Int,
    val isCurrent: Boolean,
  )

  companion object {
    const val UNTIL_NOW = "ถึงตอนนี้"
    const val NO_DATA = "ไม่มีข้อมูล"
    private const val MIN_MS = 60_000L
    private const val OPEN_PLACE_ID = "__open_stay__"

    /**
     * Builds the ordered stay/move/gap list for [dayStartUtcMs] until [dayEndUtcMs].
     * Uses the same live-row filter as [TimelineMap.build] so stops whose diary lines were deleted stay hidden.
     * Returns null when there are no stays to show.
     */
    fun build(
      visits: List<PlaceVisitRecord>,
      places: List<PlaceRecord>,
      activities: List<CaptureEvent>,
      lineTimesUtcMs: Collection<Long>,
      dayStartUtcMs: Long,
      dayEndUtcMs: Long,
      tzOffsetMinutes: Int,
      nowUtcMs: Long = dayEndUtcMs,
      openStay: OpenStay? = null,
      steps: Long = 0L,
    ): DayMovement? {
      val times = lineTimesUtcMs.toSet()
      val byId = places.associateBy { it.id }
      val matchedStops = visits.sortedBy { it.startUtcMs }
        .filter { it.startUtcMs in times || it.endUtcMs in times }
        .mapNotNull { v -> byId[v.placeId]?.let { v to it } }

      val closedStops = matchedStops.mapIndexedNotNull { i, (v, place) ->
        val clippedStart = maxOf(v.startUtcMs, dayStartUtcMs)
        val clippedEnd = minOf(v.endUtcMs, dayEndUtcMs)
        if (clippedEnd <= clippedStart) null else ResolvedStop(v, place, mapNumber = i + 1, isCurrent = false)
      }

      val openStop = openStay
        ?.takeIf { it.startUtcMs < dayEndUtcMs && nowUtcMs >= dayStartUtcMs && nowUtcMs >= it.startUtcMs }
        ?.let { stay ->
          val nearest = places
            .map { p -> p to PlaceRecognizer.distanceMeters(p.lat, p.lon, stay.lat, stay.lon) }
            .filter { (_, d) -> d <= PlaceThresholds.PLACE_RADIUS_M }
            .minByOrNull { (_, d) -> d }?.first
          val place = nearest ?: PlaceRecord(OPEN_PLACE_ID, stay.lat, stay.lon)
          val visit = PlaceVisitRecord(place.id, stay.startUtcMs, minOf(nowUtcMs, dayEndUtcMs))
          ResolvedStop(visit, place, mapNumber = matchedStops.size + 1, isCurrent = true)
        }

      val resolved = (closedStops + listOfNotNull(openStop)).sortedBy { it.visit.startUtcMs }
      if (resolved.isEmpty()) return null

      val allPlaces = if (openStop != null && byId[openStop.place.id] == null) places + openStop.place else places
      val tripsBySpan = TripAnalyzer.trips(resolved.map { it.visit }, allPlaces, activities)
        .associateBy { it.startUtcMs to it.endUtcMs }

      val segments = buildList {
        resolved.forEachIndexed { i, stop ->
          if (i > 0) {
            val prev = resolved[i - 1].visit
            val curr = stop.visit
            val gapMs = curr.startUtcMs - prev.endUtcMs
            if (gapMs > DiaryThresholds.MAX_TRAVEL_MS) {
              add(DaySegment.Gap(durationMs = gapMs))
            } else if (gapMs in DiaryThresholds.MIN_TRAVEL_MS..DiaryThresholds.MAX_TRAVEL_MS && prev.placeId == curr.placeId) {
              add(
                DaySegment.Move(
                  durationMs = gapMs,
                  distanceMeters = 0.0,
                  mode = TripAnalyzer.dominantMode(activities, prev.endUtcMs, curr.startUtcMs),
                  isRoundTrip = true,
                ),
              )
            } else {
              tripsBySpan[prev.endUtcMs to curr.startUtcMs]?.let { trip ->
                add(DaySegment.Move(trip.durationMs, trip.distanceMeters, trip.mode))
              }
            }
          }
          val clippedStart = maxOf(stop.visit.startUtcMs, dayStartUtcMs)
          val clippedEnd = minOf(stop.visit.endUtcMs, dayEndUtcMs)
          val from = hhmm(clippedStart, tzOffsetMinutes)
          val to = when {
            stop.isCurrent -> UNTIL_NOW
            stop.visit.endUtcMs >= dayEndUtcMs -> "24:00"
            else -> hhmm(clippedEnd, tzOffsetMinutes)
          }
          add(
            DaySegment.Stay(
              placeLabel = labelOf(stop.place),
              category = categoryOf(stop.place),
              from = from,
              to = to,
              durationMs = (clippedEnd - clippedStart).coerceAtLeast(0L),
              mapNumber = stop.mapNumber,
              isCurrent = stop.isCurrent,
            ),
          )
        }
      }

      val moves = segments.filterIsInstance<DaySegment.Move>()
      val totals = DayMovementTotals(
        placesVisited = resolved.map { it.place.id }.distinct().size,
        movingMs = moves.sumOf { it.durationMs },
        distanceMeters = moves.sumOf { it.distanceMeters },
        steps = steps.coerceAtLeast(0L),
      )
      return DayMovement(segments, totals)
    }

    /** Same rule as [TimelineMap]: unconfirmed places never show a home/work label or category. */
    fun labelOf(p: PlaceRecord): String = when {
      !p.confirmed -> p.autoName ?: DiaryTemplates.UNKNOWN_PLACE
      !p.label.isNullOrBlank() -> p.label
      p.category == PlaceCategory.HOME -> DiaryTemplates.HOME
      p.category == PlaceCategory.WORK -> DiaryTemplates.WORK
      else -> DiaryTemplates.UNKNOWN_PLACE
    }

    fun categoryOf(p: PlaceRecord): PlaceCategory =
      if (p.confirmed) p.category else PlaceCategory.OTHER

    fun modeLabel(mode: ActivityKind?): String = when (mode) {
      ActivityKind.WALKING -> "เดิน"
      ActivityKind.RUNNING -> "วิ่ง"
      ActivityKind.CYCLING -> "จักรยาน"
      ActivityKind.IN_VEHICLE -> "รถ"
      ActivityKind.STILL, null -> "เดินทาง"
    }

    fun formatDuration(ms: Long, zeroText: String = "ไม่ถึง 1 นาที"): String {
      val totalMinutes = ms.coerceAtLeast(0L) / MIN_MS
      if (totalMinutes == 0L) return zeroText
      val hours = totalMinutes / 60L
      val minutes = totalMinutes % 60L
      return when {
        hours == 0L -> "$minutes นาที"
        minutes == 0L -> "$hours ชั่วโมง"
        else -> "$hours ชั่วโมง $minutes นาที"
      }
    }

    fun formatDistance(meters: Double): String {
      val m = meters.coerceAtLeast(0.0).roundToLong()
      if (m < 1_000L) return "$m ม."
      val tenths = (m / 100.0).roundToLong()
      return "${tenths / 10}.${tenths % 10} กม."
    }

    fun formatSteps(steps: Long): String {
      val raw = steps.coerceAtLeast(0L).toString()
      if (raw.length <= 3) return raw
      return buildString {
        raw.forEachIndexed { i, ch ->
          if (i > 0 && (raw.length - i) % 3 == 0) append(',')
          append(ch)
        }
      }
    }

    private fun hhmm(utcMs: Long, tzOffsetMinutes: Int): String =
      MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)
  }
}
