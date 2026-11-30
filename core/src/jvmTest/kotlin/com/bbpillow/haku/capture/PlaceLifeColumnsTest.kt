package com.bbpillow.haku.capture

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceLifeColumnsTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun db() = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun newPlaceHasNoLifeAreaAndNudgeOff() {
    val s = PlaceStore(db())
    s.addNew(listOf(PlaceRecord("p1", 13.75, 100.5)))
    val saved = s.list().single()
    assertNull(saved.lifeArea)
    assertEquals(ArrivalNudge.OFF, saved.arrivalNudge)
  }

  @Test fun lifeAreaAndNudgeRoundTripThroughSettersAndAddNew() {
    val s = PlaceStore(db())
    s.addNew(listOf(PlaceRecord("p1", 13.75, 100.5, lifeArea = PlaceLifeArea.FAMILY, arrivalNudge = ArrivalNudge.URGENT_TODAY)))
    assertEquals(PlaceLifeArea.FAMILY, s.list().single().lifeArea)
    assertEquals(ArrivalNudge.URGENT_TODAY, s.list().single().arrivalNudge)

    assertTrue(s.setLifeArea("p1", PlaceLifeArea.NONE))
    assertTrue(s.setArrivalNudge("p1", ArrivalNudge.OFF))
    assertEquals(PlaceRecord("p1", 13.75, 100.5, lifeArea = PlaceLifeArea.NONE, arrivalNudge = ArrivalNudge.OFF), s.list().single())

    assertTrue(s.setLifeArea("p1", null))
    assertNull(s.list().single().lifeArea)
  }

  @Test fun settersReturnFalseForUnknownPlace() {
    val s = PlaceStore(db())
    assertFalse(s.setLifeArea("nope", PlaceLifeArea.HEALTH))
    assertFalse(s.setArrivalNudge("nope", ArrivalNudge.URGENT_TODAY))
  }

  @Test fun oldPlacesTableGainsColumnsAndKeepsRows() {
    val db = db()
    db.prepare(
      "CREATE TABLE places(id TEXT PRIMARY KEY, lat REAL NOT NULL, lon REAL NOT NULL, " +
        "label TEXT, category TEXT NOT NULL, confirmed INTEGER NOT NULL, auto_name TEXT)",
    ).use { it.step() }
    db.prepare("INSERT INTO places VALUES('p1', 1.0, 2.0, 'บ้าน', 'HOME', 1, NULL)").use { it.step() }

    val s = PlaceStore(db)

    val old = s.list().single()
    assertEquals(PlaceRecord("p1", 1.0, 2.0, "บ้าน", PlaceCategory.HOME, true, null), old)
    assertNull(old.lifeArea)
    assertEquals(ArrivalNudge.OFF, old.arrivalNudge)
    assertTrue(s.setArrivalNudge("p1", ArrivalNudge.URGENT_TODAY))
    assertEquals(ArrivalNudge.URGENT_TODAY, s.list().single().arrivalNudge)
  }

  @Test fun reopeningTheStoreIsIdempotent() {
    val db = db()
    PlaceStore(db).addNew(listOf(PlaceRecord("p1", 1.0, 2.0, lifeArea = PlaceLifeArea.WORK)))
    assertEquals(PlaceLifeArea.WORK, PlaceStore(db).list().single().lifeArea)
  }
}
