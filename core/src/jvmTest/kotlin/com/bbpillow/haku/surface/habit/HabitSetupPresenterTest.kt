package com.bbpillow.haku.surface.habit

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.goal.AreaSource
import com.bbpillow.haku.goal.GoalStore
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.LifeAreaRecord
import com.bbpillow.haku.goal.MinimumRecord
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HabitSetupPresenterTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun setup(): Pair<GoalStore, HabitSetupPresenter> {
    val conn = BundledSQLiteDriver().open(":memory:").also(opened::add)
    val store = GoalStore(conn)
    var seq = 0
    val presenter = HabitSetupPresenter(store) { "id-${++seq}" }
    return store to presenter
  }

  private fun seedFourMinimums(store: GoalStore) {
    store.putArea(LifeAreaRecord("a1", "สุขภาพ"))
    store.putArea(LifeAreaRecord("a2", "ครอบครัว"))
    store.putMinimum(MinimumRecord("m1", "a1", "ดื่มน้ำตอนเช้า", perWeek = 7))
    store.putMinimum(MinimumRecord("m2", "a1", "เดินออกกำลัง", perWeek = 3))
    store.putMinimum(MinimumRecord("m3", "a2", "กินข้าวเย็นด้วยกัน", perWeek = 4))
    store.putMinimum(MinimumRecord("m4", "a2", "โทรหาแม่", perWeek = 1))
  }

  @Test fun maxThreeCuedHabitsEnforcedAndEditingOrClearingFreesSlot() {
    val (store, presenter) = setup()
    seedFourMinimums(store)
    var state = presenter.load()

    listOf("m1" to HabitCue.UNLOCK, "m2" to HabitCue.PLACE, "m3" to HabitCue.AFTER_APPOINTMENT).forEach { (id, cue) ->
      state = HabitSetupPresenter.toggleExpand(state, id)
      state = HabitSetupPresenter.selectCue(state, cue)
      if (cue == HabitCue.PLACE) state = HabitSetupPresenter.updatePlaceValue(state, "สวน")
      state = presenter.saveEditor(state, "2026-12-21")
    }
    assertEquals(3, state.cuedCount)

    // 4th non-habit minimum: cue tap shows inline error and keeps cue null
    state = HabitSetupPresenter.toggleExpand(state, "m4")
    val rejected = HabitSetupPresenter.selectCue(state, HabitCue.TIME)
    assertNull(rejected.editor?.cue)
    assertEquals(HabitSetupPresenter.MAX_CUED_LIMIT_MESSAGE, rejected.editor?.errorMessage)
    val afterSaveAttempt = presenter.saveEditor(
      rejected.copy(editor = rejected.editor?.copy(cue = HabitCue.TIME, timeValue = "20:00")),
      "2026-12-21",
    )
    assertEquals(HabitSetupPresenter.MAX_CUED_LIMIT_MESSAGE, afterSaveAttempt.editor?.errorMessage)
    assertFalse(store.allMinimums().first { it.id == "m4" }.isHabit)

    // Editing an already-cued habit still works when at 3/3
    state = HabitSetupPresenter.toggleExpand(state, "m1")
    state = HabitSetupPresenter.selectCue(state, HabitCue.TIME)
    state = HabitSetupPresenter.updateTimeValue(state, "07:30")
    state = presenter.saveEditor(state, "2026-12-21")
    assertEquals(3, state.cuedCount)
    assertEquals(HabitCue.TIME, store.allMinimums().first { it.id == "m1" }.cue)
    assertEquals("07:30", store.allMinimums().first { it.id == "m1" }.cueValue)

    // Clearing one frees a slot for m4
    state = presenter.clearHabit(state, "m2")
    assertEquals(2, state.cuedCount)
    state = HabitSetupPresenter.toggleExpand(state, "m4")
    state = HabitSetupPresenter.selectCue(state, HabitCue.UNLOCK)
    assertNull(state.editor?.errorMessage)
    state = presenter.saveEditor(state, "2026-12-21")
    assertEquals(3, state.cuedCount)
    assertTrue(store.allMinimums().first { it.id == "m4" }.isHabit)
  }

  @Test fun timeValidationRejectsBadValuesAndAcceptsHhMm() {
    listOf("00:00", "07:05", "18:30", "23:59").forEach {
      assertTrue(HabitSetupPresenter.isValidTime(it), "expected valid: $it")
    }
    listOf("", "9:30", "24:00", "25:10", "18:60", "1830", "ab:cd").forEach {
      assertFalse(HabitSetupPresenter.isValidTime(it), "expected invalid: $it")
    }

    val (store, presenter) = setup()
    store.putArea(LifeAreaRecord("a1", "สุขภาพ"))
    store.putMinimum(MinimumRecord("m1", "a1", "ยืดเส้น", perWeek = 5))
    var state = HabitSetupPresenter.toggleExpand(presenter.load(), "m1")
    state = HabitSetupPresenter.selectCue(state, HabitCue.TIME)
    state = HabitSetupPresenter.updateTimeValue(state, "25:00")
    val invalid = presenter.saveEditor(state, "2026-12-21")
    assertEquals(HabitSetupPresenter.INVALID_TIME_MESSAGE, invalid.editor?.errorMessage)
    assertFalse(store.allMinimums().single().isHabit)

    state = HabitSetupPresenter.updateTimeValue(invalid, "07:30")
    state = presenter.saveEditor(state, "2026-12-21")
    assertNull(state.expandedId)
    assertEquals("07:30", store.allMinimums().single().cueValue)
  }

  @Test fun clearHabitKeepsMinimumRecordIntact() {
    val (store, presenter) = setup()
    store.putArea(LifeAreaRecord("a1", "สุขภาพ"))
    store.putMinimum(
      MinimumRecord(
        id = "m1",
        areaId = "a1",
        rule = "วิ่ง 30 นาที",
        perWeek = 3,
        anchor = "ปิดร้าน",
        tiny = "ใส่รองเท้าเดิน 2 นาที",
        cue = HabitCue.TIME,
        cueValue = "18:30",
        startedDay = "2026-12-01",
      ),
    )

    val cleared = presenter.clearHabit(presenter.load(), "m1")
    val saved = store.allMinimums().single()
    assertEquals("m1", saved.id)
    assertEquals("a1", saved.areaId)
    assertEquals("วิ่ง 30 นาที", saved.rule)
    assertEquals(3, saved.perWeek)
    assertNull(saved.anchor)
    assertNull(saved.tiny)
    assertNull(saved.cue)
    assertNull(saved.cueValue)
    assertNull(saved.startedDay)
    assertFalse(saved.isHabit)
    assertEquals(0, cleared.cuedCount)
  }

  @Test fun startedDayIsSetOnceAndPreservedAcrossEdits() {
    val (store, presenter) = setup()
    store.putArea(LifeAreaRecord("a1", "สุขภาพ"))
    store.putMinimum(MinimumRecord("m1", "a1", "อ่านหนังสือ", perWeek = 4))

    var state = HabitSetupPresenter.toggleExpand(presenter.load(), "m1")
    state = HabitSetupPresenter.updateAnchor(state, "อาบน้ำเสร็จ")
    state = HabitSetupPresenter.updateTiny(state, "อ่าน 1 หน้า")
    state = HabitSetupPresenter.selectCue(state, HabitCue.TIME)
    state = HabitSetupPresenter.updateTimeValue(state, "21:00")
    state = presenter.saveEditor(state, "2026-12-01")
    assertEquals("2026-12-01", store.allMinimums().single().startedDay)

    state = HabitSetupPresenter.toggleExpand(state, "m1")
    state = HabitSetupPresenter.updateAnchor(state, "ปิดไฟห้องนั่งเล่น")
    state = HabitSetupPresenter.selectCue(state, HabitCue.UNLOCK)
    presenter.saveEditor(state, "2026-12-10")
    val updated = store.allMinimums().single()
    assertEquals("2026-12-01", updated.startedDay)
    assertEquals("ปิดไฟห้องนั่งเล่น", updated.anchor)
    assertEquals(HabitCue.UNLOCK, updated.cue)
    assertNull(updated.cueValue)
  }

  @Test fun togglingOneRowOpenClosesTheOther() {
    val (store, presenter) = setup()
    seedFourMinimums(store)
    var state = presenter.load()

    state = HabitSetupPresenter.toggleExpand(state, "m1")
    assertEquals("m1", state.expandedId)
    assertEquals("m1", state.editor?.minimumId)

    state = HabitSetupPresenter.toggleExpand(state, "m2")
    assertEquals("m2", state.expandedId)
    assertEquals("m2", state.editor?.minimumId)

    state = HabitSetupPresenter.toggleExpand(state, "m2")
    assertNull(state.expandedId)
    assertNull(state.editor)
  }

  @Test fun perWeekClampsBetweenZeroAndSeven() {
    val (store, presenter) = setup()
    store.putArea(LifeAreaRecord("a1", "งาน"))
    store.putMinimum(MinimumRecord("m1", "a1", "ทบทวนแผน", perWeek = 0))
    store.putMinimum(MinimumRecord("m2", "a1", "เก็บโต๊ะ", perWeek = 7))
    var state = presenter.load()

    state = presenter.updatePerWeek(state, "m1", -1)
    assertEquals(0, store.allMinimums().first { it.id == "m1" }.perWeek)
    state = presenter.updatePerWeek(state, "m1", 2)
    assertEquals(2, store.allMinimums().first { it.id == "m1" }.perWeek)

    state = presenter.updatePerWeek(state, "m2", 1)
    assertEquals(7, store.allMinimums().first { it.id == "m2" }.perWeek)
    state = presenter.updatePerWeek(state, "m2", -3)
    assertEquals(4, store.allMinimums().first { it.id == "m2" }.perWeek)
  }

  @Test fun addMinimumCreatesUserAreaReusesExistingAndDefaultsPerWeek() {
    val (store, presenter) = setup()
    var state = presenter.load()

    state = presenter.addMinimum(state, AddMinimumInput("สุขภาพ", "เดิน 10 นาที"))
    assertEquals(1, store.areas().size)
    assertEquals(AreaSource.USER, store.areas().single().source)
    assertEquals("สุขภาพ", store.areas().single().name)
    assertEquals(HabitSetupPresenter.DEFAULT_PER_WEEK, store.allMinimums().single().perWeek)

    state = presenter.addMinimum(state, AddMinimumInput("สุขภาพ", "ดื่มน้ำ"))
    assertEquals(1, store.areas().size)
    assertEquals(2, store.allMinimums().size)
  }

  @Test fun placeValidationAndTinyCleanupAndPreviewHelpers() {
    val (store, presenter) = setup()
    store.putArea(LifeAreaRecord("a1", "สุขภาพ"))
    store.putMinimum(MinimumRecord("m1", "a1", "เดินเล่น", perWeek = 7))
    var state = HabitSetupPresenter.toggleExpand(presenter.load(), "m1")
    state = HabitSetupPresenter.selectCue(state, HabitCue.PLACE)
    state = HabitSetupPresenter.updatePlaceValue(state, "   ")
    val invalid = presenter.saveEditor(state, "2026-12-21")
    assertEquals(HabitSetupPresenter.EMPTY_PLACE_MESSAGE, invalid.editor?.errorMessage)

    state = HabitSetupPresenter.updatePlaceValue(invalid, "  สวนสาธารณะ  ")
    presenter.saveEditor(state, "2026-12-21")
    assertEquals("สวนสาธารณะ", store.allMinimums().single().cueValue)

    val cleaned = HabitSetupPresenter.cleanShortenedTiny("1. \"${"ก".repeat(80)}\"\nอธิบายเพิ่ม")
    assertNotNull(cleaned)
    assertEquals(HabitSetupPresenter.MAX_TINY_CHARS, cleaned.length)
    assertTrue(cleaned.all { it == 'ก' })
    assertNull(HabitSetupPresenter.cleanShortenedTiny("   "))
    assertEquals("ขึ้นในแผนและงานวันนี้ · สัปดาห์ละ 7 ครั้ง (ทุกวัน)", HabitSetupPresenter.previewFrequency(7))
    assertEquals("ขึ้นในแผนและงานวันนี้ · สัปดาห์ละ 3 ครั้ง", HabitSetupPresenter.previewFrequency(3))
    assertEquals(
      "ทำทุกวัน รุ่น 2 นาทีก็นับ พลาดแล้วแถบหายหมด เริ่มวันที่ 1 ใหม่ · ครบ 21 วันแล้วยังเตือนทุกวัน แต่พักได้โดยแถบไม่หาย",
      HabitSetupPresenter.previewFrequency(3, HabitCue.TIME),
    )
  }
}
