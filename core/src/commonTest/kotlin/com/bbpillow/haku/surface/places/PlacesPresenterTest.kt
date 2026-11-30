package com.bbpillow.haku.surface.places

import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceLifeArea
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.PlaceRepository
import com.bbpillow.haku.capture.SyntheticWeek
import com.bbpillow.haku.capture.diary.DiaryComposeInput
import com.bbpillow.haku.capture.diary.DiaryComposer
import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.FakeEvents
import com.bbpillow.haku.capture.diary.FakeLedger
import com.bbpillow.haku.memory.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class NamedPlaces : PlaceRepository {
  private val rows = linkedMapOf<String, PlaceRecord>()
  override fun list() = rows.values.toList()
  override fun addNew(places: List<PlaceRecord>) = places.count { rows.putIfAbsent(it.id, it) == null }
  override fun confirm(id: String, label: String, category: PlaceCategory): Boolean {
    rows[id] = rows[id]?.copy(label = label, category = category, confirmed = true) ?: return false
    return true
  }
  override fun setLifeArea(id: String, area: PlaceLifeArea?): Boolean {
    rows[id] = rows[id]?.copy(lifeArea = area) ?: return false
    return true
  }
  override fun deleteAll() = rows.clear()
}

class PlacesPresenterTest {
  private val tz = SyntheticWeek.TZ_OFFSET_MIN
  private var n = 0
  private val events = FakeEvents(SyntheticWeek.events())
  private val places = NamedPlaces()
  private val memory = MemoryStore(FakeFileSystem(), "/mem".toPath()) { "r${++n}" }
  private val diary = DiaryComposer(events, places, memory, FakeLedger())
  private val presenter = PlacesPresenter(places, events, diary, tz)
  private val day = "2026-09-08"
  private val now = events.query(CaptureQueryInput(0, Long.MAX_VALUE)).last().timeUtcMs

  @Test fun mostVisitedFirstWithHakusGuess() {
    diary.compose(DiaryComposeInput(day, tz))
    val rows = presenter.load(now).rows
    assertTrue(rows.size >= 2)
    assertEquals(rows.map { it.visits }.sortedDescending(), rows.map { it.visits })
    assertTrue(rows.none { it.confirmed })
    assertTrue(PlaceCategory.HOME in rows.map { it.guess })
  }

  @Test fun namingAPlaceConfirmsItAndRewordsTheDiary() {
    diary.compose(DiaryComposeInput(day, tz))
    val home = presenter.load(now).rows.first { it.guess == PlaceCategory.HOME }
    assertTrue(presenter.rename(home.id, "  บ้าน\nอารีย์ ", PlaceCategory.HOME, DiaryStyle()))
    val row = presenter.load(now).rows.first { it.id == home.id }
    assertEquals("บ้าน อารีย์", row.name)
    assertTrue(row.confirmed)
    assertNull(row.guess)
    assertTrue(diary.readDay(day, tz).any { "บ้าน อารีย์" in it.text })
  }

  @Test fun lifeAreaIsSavedAndShownOnTheRow() {
    diary.compose(DiaryComposeInput(day, tz))
    val id = presenter.load(now).rows.first().id
    assertNull(presenter.load(now).rows.first { it.id == id }.lifeArea)
    assertTrue(presenter.setLifeArea(id, PlaceLifeArea.FAMILY))
    assertEquals(PlaceLifeArea.FAMILY, presenter.load(now).rows.first { it.id == id }.lifeArea)
    assertFalse(presenter.setLifeArea("nope", PlaceLifeArea.NONE))
  }

  @Test fun blankNameOrUnknownPlaceChangesNothing() {
    diary.compose(DiaryComposeInput(day, tz))
    val id = presenter.load(now).rows.first().id
    assertFalse(presenter.rename(id, "  ", PlaceCategory.OTHER, DiaryStyle()))
    assertFalse(presenter.rename("nope", "บ้าน", PlaceCategory.HOME, DiaryStyle()))
    assertTrue(presenter.load(now).rows.none { it.confirmed })
  }
}
