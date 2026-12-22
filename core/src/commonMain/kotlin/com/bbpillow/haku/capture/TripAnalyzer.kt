package com.bbpillow.haku.capture

import com.bbpillow.haku.capture.diary.DiaryThresholds

/** One trip inferred between two consecutive stays whose gap falls in the travel window. */
data class TripRecord(
  val fromPlaceId: String,
  val toPlaceId: String,
  val startUtcMs: Long,
  val endUtcMs: Long,
  val distanceMeters: Double,
  val durationMs: Long,
  val mode: ActivityKind?,
)

/** A route travelled repeatedly between the same two places. */
data class RepeatedRouteRecord(
  val fromPlaceId: String,
  val toPlaceId: String,
  val count: Int,
  val medianDurationMs: Long,
  val distanceMeters: Double,
)

/** Pure rules turning consecutive stays and activity transitions into trips and repeated routes. */
object TripAnalyzer {
  /** Pairs consecutive stays with a gap in 10..90 min and picks the dominant non-STILL activity as mode. */
  fun trips(
    visits: List<PlaceVisitRecord>,
    places: List<PlaceRecord>,
    activities: List<CaptureEvent>,
  ): List<TripRecord> {
    val byId = places.associateBy { it.id }
    return visits.sortedBy { it.startUtcMs }.zipWithNext().mapNotNull { (a, b) ->
      if (a.placeId == b.placeId) return@mapNotNull null // out and back with no stop: no route to show
      val duration = b.startUtcMs - a.endUtcMs
      if (duration !in DiaryThresholds.MIN_TRAVEL_MS..DiaryThresholds.MAX_TRAVEL_MS) return@mapNotNull null
      val from = byId[a.placeId] ?: return@mapNotNull null
      val to = byId[b.placeId] ?: return@mapNotNull null
      TripRecord(
        fromPlaceId = a.placeId,
        toPlaceId = b.placeId,
        startUtcMs = a.endUtcMs,
        endUtcMs = b.startUtcMs,
        distanceMeters = PlaceRecognizer.distanceMeters(from.lat, from.lon, to.lat, to.lon),
        durationMs = duration,
        mode = dominantMode(activities, a.endUtcMs, b.startUtcMs),
      )
    }
  }

  /** Picks the dominant non-STILL activity transition within [fromUtcMs]..[toUtcMs], or null when none exists. */
  internal fun dominantMode(
    activities: List<CaptureEvent>,
    fromUtcMs: Long,
    toUtcMs: Long,
  ): ActivityKind? = activities
    .asSequence()
    .filter { it.timeUtcMs in fromUtcMs..toUtcMs }
    .mapNotNull { (it.source as? CaptureSource.ActivityTransition)?.activity?.takeIf { a -> a != ActivityKind.STILL } }
    .groupingBy { it }
    .eachCount()
    .entries
    .maxWithOrNull(compareBy<Map.Entry<ActivityKind, Int>> { it.value }.thenBy { it.key.ordinal })
    ?.key

  /** Groups trips by `(fromPlaceId, toPlaceId)` and keeps routes seen at least [minCount] times. */
  fun repeatedRoutes(trips: List<TripRecord>, minCount: Int = 3): List<RepeatedRouteRecord> =
    trips.groupBy { it.fromPlaceId to it.toPlaceId }
      .filterValues { it.size >= minCount }
      .map { (route, group) ->
        val durations = group.map { it.durationMs }.sorted()
        val mid = durations.size / 2
        val median = if (durations.size % 2 == 1) durations[mid] else (durations[mid - 1] + durations[mid]) / 2
        RepeatedRouteRecord(
          fromPlaceId = route.first,
          toPlaceId = route.second,
          count = group.size,
          medianDurationMs = median,
          distanceMeters = group.sumOf { it.distanceMeters } / group.size,
        )
      }
      .sortedWith(compareByDescending<RepeatedRouteRecord> { it.count }.thenBy { it.fromPlaceId }.thenBy { it.toPlaceId })
}
