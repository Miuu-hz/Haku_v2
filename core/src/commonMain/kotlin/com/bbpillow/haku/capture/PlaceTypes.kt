package com.bbpillow.haku.capture

enum class PlaceCategory { HOME, WORK, OTHER }

/** Which part of life a place counts toward. Null = not asked yet; NONE = the user chose not to count it. */
enum class PlaceLifeArea { HEALTH, FAMILY, WORK, FRIENDS, NONE }

/** Whether arriving here may nudge the user (only when a task is urgent today). Off unless the user turns it on. */
enum class ArrivalNudge { OFF, URGENT_TODAY }

/** One completed stay at a coordinate: a dwell-start paired with its dwell-end (see [PlaceRecognizer.pairDwells]). */
data class DwellRecord(val startUtcMs: Long, val endUtcMs: Long, val lat: Double, val lon: Double) {
  val durationMs: Long get() = endUtcMs - startUtcMs
}

/**
 * A place in the user's library. [confirmed] flips once, when the user accepts or renames it; guesses skip confirmed places.
 * [autoName] is Haku's own name for an unconfirmed place (reverse geocode or "สถานที่ A", see [PlaceNames]); a confirmed
 * [label] always wins over it.
 */
data class PlaceRecord(
  val id: String,
  val lat: Double,
  val lon: Double,
  val label: String? = null,
  val category: PlaceCategory = PlaceCategory.OTHER,
  val confirmed: Boolean = false,
  val autoName: String? = null,
  val lifeArea: PlaceLifeArea? = null,
  val arrivalNudge: ArrivalNudge = ArrivalNudge.OFF,
)

/** A stay (after merging jitter and dropping short stops) attached to a place. */
data class PlaceVisitRecord(val placeId: String, val startUtcMs: Long, val endUtcMs: Long)

/** A home/work guess the UI shows once for the user to confirm. */
/** [lat]/[lon] let a confirmation store the place even when the recognition run never persisted it. */
data class PlaceGuessOutput(
  val placeId: String,
  val category: PlaceCategory,
  val evidenceDays: Int,
  val lat: Double? = null,
  val lon: Double? = null,
)

data class PlaceRecognitionInput(
  val dwells: List<DwellRecord>,
  val knownPlaces: List<PlaceRecord> = emptyList(),
  /** Local offset from UTC (Thailand = 420). Needed only to read time-of-day patterns; storage stays UTC (D17). */
  val tzOffsetMinutes: Int = 0,
)

data class PlaceRecognitionOutput(
  val places: List<PlaceRecord>,
  val visits: List<PlaceVisitRecord>,
  val guesses: List<PlaceGuessOutput>,
)
