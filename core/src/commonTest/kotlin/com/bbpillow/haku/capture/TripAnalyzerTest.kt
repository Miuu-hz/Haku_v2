package com.bbpillow.haku.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TripAnalyzerTest {
  private val min = 60_000L
  private val home = PlaceRecord("home", 13.7563, 100.5018, "บ้าน", PlaceCategory.HOME, confirmed = true)
  private val work = PlaceRecord("work", 13.8013, 100.5018, "ที่ทำงาน", PlaceCategory.WORK, confirmed = true)
  private val cafe = PlaceRecord("cafe", 13.7563, 100.5108, "คาเฟ่", PlaceCategory.OTHER, confirmed = true)
  private val places = listOf(home, work, cafe)

  private fun act(t: Long, kind: ActivityKind, entering: Boolean = true) =
    CaptureEvent(CaptureIds.activity(kind, entering, t), t, CaptureSource.ActivityTransition(kind, entering))

  @Test fun tripDistanceDurationAndModeFromActivities() {
    val visits = listOf(
      PlaceVisitRecord("home", 0L, 60 * min),
      PlaceVisitRecord("work", 90 * min, 180 * min), // 30 min trip (in 10..90 min)
      PlaceVisitRecord("cafe", 185 * min, 215 * min), // 5 min walk (< 10 min, not a trip)
    )
    val activities = listOf(
      act(61 * min, ActivityKind.STILL, entering = false),
      act(62 * min, ActivityKind.WALKING),
      act(65 * min, ActivityKind.IN_VEHICLE),
      act(75 * min, ActivityKind.IN_VEHICLE),
      act(89 * min, ActivityKind.STILL, entering = true),
    )

    val trips = TripAnalyzer.trips(visits, places, activities)
    assertEquals(1, trips.size)
    val trip = trips.single()
    assertEquals("home", trip.fromPlaceId)
    assertEquals("work", trip.toPlaceId)
    assertEquals(60 * min, trip.startUtcMs)
    assertEquals(90 * min, trip.endUtcMs)
    assertEquals(30 * min, trip.durationMs)
    assertEquals(ActivityKind.IN_VEHICLE, trip.mode)
    assertEquals(PlaceRecognizer.distanceMeters(home.lat, home.lon, work.lat, work.lon), trip.distanceMeters)
  }

  @Test fun repeatedRouteNeedsAtLeastThreeTrips() {
    val expectedDist = PlaceRecognizer.distanceMeters(home.lat, home.lon, work.lat, work.lon)
    val twoTrips = listOf(
      TripRecord("home", "work", 0L, 30 * min, expectedDist, 30 * min, ActivityKind.IN_VEHICLE),
      TripRecord("home", "work", 100 * min, 140 * min, expectedDist, 40 * min, ActivityKind.IN_VEHICLE),
      TripRecord("work", "home", 200 * min, 235 * min, expectedDist, 35 * min, ActivityKind.IN_VEHICLE),
    )
    assertTrue(TripAnalyzer.repeatedRoutes(twoTrips).isEmpty())

    val threeTrips = twoTrips + TripRecord("home", "work", 300 * min, 350 * min, expectedDist, 50 * min, ActivityKind.IN_VEHICLE)
    val routes = TripAnalyzer.repeatedRoutes(threeTrips)
    assertEquals(1, routes.size)
    val route = routes.single()
    assertEquals("home", route.fromPlaceId)
    assertEquals("work", route.toPlaceId)
    assertEquals(3, route.count)
    assertEquals(40 * min, route.medianDurationMs)
    assertEquals(expectedDist, route.distanceMeters)
  }

  @Test fun gapsOutsideTravelWindowAreIgnoredAndMissingActivityGivesNullMode() {
    val visits = listOf(
      PlaceVisitRecord("home", 0L, 60 * min),
      PlaceVisitRecord("work", 160 * min, 240 * min), // 100 min (> 90 min)
      PlaceVisitRecord("cafe", 250 * min, 280 * min), // 10 min (boundary included)
    )
    val trips = TripAnalyzer.trips(visits, places, listOf(act(252 * min, ActivityKind.STILL)))
    assertEquals(1, trips.size)
    assertEquals("work", trips.single().fromPlaceId)
    assertEquals("cafe", trips.single().toPlaceId)
    assertNull(trips.single().mode)
  }

  @Test fun leavingAndReturningToTheSamePlaceIsNotARoute() {
    val visits = (0L..3L).map { PlaceVisitRecord("home", it * 80 * min, (it * 80 + 60) * min) }
    assertTrue(TripAnalyzer.trips(visits, places, emptyList()).isEmpty())
  }
}
