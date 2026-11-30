package com.bbpillow.haku.surface.places

import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceLifeArea
import com.bbpillow.haku.capture.PlaceRecognitionInput
import com.bbpillow.haku.capture.PlaceRecognizer
import com.bbpillow.haku.capture.PlaceRepository
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.surface.note.QuickNote

/** [name] = the user's own name, else Haku's; null = neither. [guess] = what Haku thinks it is, until the user names it. */
data class PlaceRow(
  val id: String,
  val name: String?,
  val category: PlaceCategory,
  val confirmed: Boolean,
  val visits: Int,
  val guess: PlaceCategory? = null,
  /** Which part of life this place counts toward; null = not chosen yet. */
  val lifeArea: PlaceLifeArea? = null,
)

data class PlacesUiState(val rows: List<PlaceRow>)

/** The place library: what Haku recognized, most visited first, and the user's names for it. Stateless; DB thread. */
class PlacesPresenter(
  private val places: PlaceRepository,
  private val events: CaptureEventRepository,
  private val diary: DiaryComposer,
  private val tzOffsetMinutes: Int,
) {
  fun load(nowUtcMs: Long): PlacesUiState {
    val known = places.list()
    val captured = events.query(CaptureQueryInput(nowUtcMs - WINDOW_MS, nowUtcMs + 1))
    val recognized = PlaceRecognizer.recognize(PlaceRecognitionInput(PlaceRecognizer.pairDwells(captured), known, tzOffsetMinutes))
    val visits = recognized.visits.groupingBy { it.placeId }.eachCount()
    val guesses = recognized.guesses.associate { it.placeId to it.category }
    return PlacesUiState(
      known.map { p ->
        PlaceRow(
          id = p.id,
          name = p.label.takeIf { p.confirmed } ?: p.autoName,
          category = p.category,
          confirmed = p.confirmed,
          visits = visits[p.id] ?: 0,
          guess = if (p.confirmed) null else guesses[p.id],
          lifeArea = p.lifeArea,
        )
      }.sortedWith(compareByDescending<PlaceRow> { it.visits }.thenByDescending { it.confirmed }.thenBy { it.id }),
    )
  }

  /** Names a place and re-words the diary lines written under its old name. False = blank name or unknown place. */
  fun rename(id: String, name: String, category: PlaceCategory, style: DiaryStyle): Boolean {
    val label = QuickNote.clean(name)?.take(MAX_NAME_CHARS) ?: return false
    val before = places.list()
    if (!places.confirm(id, label, category)) return false
    diary.relabel(before, tzOffsetMinutes, style)
    return true
  }

  /** Saves which life area this place counts toward. False = unknown place. */
  fun setLifeArea(id: String, area: PlaceLifeArea): Boolean = places.setLifeArea(id, area)

  companion object {
    const val WINDOW_DAYS = 30
    const val MAX_NAME_CHARS = 40
    private const val WINDOW_MS = WINDOW_DAYS * 86_400_000L
  }
}
