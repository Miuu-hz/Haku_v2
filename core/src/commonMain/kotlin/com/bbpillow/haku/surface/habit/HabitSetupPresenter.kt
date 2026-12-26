package com.bbpillow.haku.surface.habit

import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.goal.AreaSource
import com.bbpillow.haku.goal.GoalRepository
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.goal.LifeAreaRecord
import com.bbpillow.haku.goal.MinimumRecord
import com.bbpillow.haku.thinking.prep.HabitNudgePlanner
import kotlin.random.Random

/** One minimum row rendered in the small-habits setup screen. */
data class HabitRowUi(
  val id: String,
  val areaId: String,
  val areaName: String,
  val rule: String,
  val perWeek: Int,
  val anchor: String?,
  val tiny: String?,
  val cue: HabitCue?,
  val cueValue: String?,
  val startedDay: String?,
  val isHabit: Boolean,
)

/** Editable draft for the single currently expanded minimum row. */
data class HabitEditorDraft(
  val minimumId: String,
  val anchor: String,
  val tiny: String,
  val tinyDraftedByHaku: Boolean = false,
  val cue: HabitCue?,
  val timeValue: String = HabitSetupPresenter.DEFAULT_TIME,
  val placeValue: String = "",
  val errorMessage: String? = null,
)

/** Complete UI state for the small-habits setup screen. */
data class HabitSetupUiState(
  val rows: List<HabitRowUi> = emptyList(),
  val areas: List<LifeAreaRecord> = emptyList(),
  val expandedId: String? = null,
  val editor: HabitEditorDraft? = null,
  val cuedCount: Int = 0,
  val maxCued: Int = HabitSetupPresenter.MAX_CUED_HABITS,
)

/** Input for creating a new weekly minimum (and its life area if absent). */
data class AddMinimumInput(
  val areaName: String,
  val rule: String,
  val perWeek: Int = HabitSetupPresenter.DEFAULT_PER_WEEK,
)

/**
 * Pure presenter for P5.15 small habits ("นิสัยเล็ก").
 * DB-backed methods touch [GoalRepository] only; UI field edits live in the companion object.
 */
class HabitSetupPresenter(
  private val goals: GoalRepository,
  private val newId: () -> String = { Random.nextLong().toULong().toString(16) },
) {
  fun load(expandedId: String? = null): HabitSetupUiState {
    val areas = goals.areas()
    val areaNames = areas.associate { it.id to it.name }
    val minimums = goals.allMinimums()
    val rows = minimums.map { it.toRowUi(areaNames[it.areaId].orEmpty()) }
    val cuedCount = minimums.count { it.isHabit }
    val expandedRow = expandedId?.let { id -> rows.firstOrNull { it.id == id } }
    return HabitSetupUiState(
      rows = rows,
      areas = areas,
      expandedId = expandedRow?.id,
      editor = expandedRow?.let(::draftFor),
      cuedCount = cuedCount,
      maxCued = MAX_CUED_HABITS,
    )
  }

  fun updatePerWeek(state: HabitSetupUiState, minimumId: String, delta: Int): HabitSetupUiState {
    val existing = goals.allMinimums().firstOrNull { it.id == minimumId } ?: return state
    val nextPerWeek = (existing.perWeek + delta).coerceIn(MIN_PER_WEEK, MAX_PER_WEEK)
    if (nextPerWeek != existing.perWeek) {
      goals.putMinimum(existing.copy(perWeek = nextPerWeek))
    }
    return reloadPreservingEditor(state)
  }

  fun saveEditor(state: HabitSetupUiState, todayDay: String): HabitSetupUiState {
    val editor = state.editor ?: return state
    val all = goals.allMinimums()
    val existing = all.firstOrNull { it.id == editor.minimumId } ?: return state
    val cue = editor.cue
    var cueValue: String? = null
    if (cue != null) {
      val otherCued = all.count { it.id != existing.id && it.isHabit }
      if (otherCued >= MAX_CUED_HABITS) {
        return state.copy(editor = editor.copy(errorMessage = MAX_CUED_LIMIT_MESSAGE))
      }
      val resolved = resolveCueValue(cue, editor)
      if (resolved.error != null) {
        return state.copy(editor = editor.copy(errorMessage = resolved.error))
      }
      cueValue = resolved.value
    }
    val updated = existing.copy(
      anchor = editor.anchor.trim().take(MAX_ANCHOR_CHARS).ifEmpty { null },
      tiny = editor.tiny.trim().take(MAX_TINY_CHARS).ifEmpty { null },
      cue = cue,
      cueValue = cueValue,
      startedDay = if (cue != null) existing.startedDay ?: todayDay else existing.startedDay,
    )
    goals.putMinimum(updated)
    return load(expandedId = null)
  }

  fun clearHabit(state: HabitSetupUiState, minimumId: String): HabitSetupUiState {
    val existing = goals.allMinimums().firstOrNull { it.id == minimumId } ?: return state
    goals.putMinimum(
      existing.copy(
        anchor = null,
        tiny = null,
        cue = null,
        cueValue = null,
        startedDay = null,
      ),
    )
    return load(expandedId = null)
  }

  fun addMinimum(state: HabitSetupUiState, input: AddMinimumInput): HabitSetupUiState {
    val areaName = input.areaName.trim().take(MAX_AREA_NAME_CHARS)
    val rule = input.rule.trim().take(MAX_RULE_CHARS)
    if (areaName.isEmpty() || rule.isEmpty()) return state
    val area = goals.areas().firstOrNull { it.name.trim() == areaName }
      ?: LifeAreaRecord(
        id = newId(),
        name = areaName,
        enabled = true,
        source = AreaSource.USER,
      ).also(goals::putArea)
    val record = MinimumRecord(
      id = newId(),
      areaId = area.id,
      rule = rule,
      perWeek = input.perWeek.coerceIn(MIN_PER_WEEK, MAX_PER_WEEK),
    )
    goals.putMinimum(record)
    return load(expandedId = null)
  }

  private fun reloadPreservingEditor(state: HabitSetupUiState): HabitSetupUiState {
    val reloaded = load(expandedId = null)
    val openId = state.expandedId?.takeIf { id -> reloaded.rows.any { it.id == id } }
    val editor = if (openId != null && state.editor?.minimumId == openId) state.editor else null
    return reloaded.copy(expandedId = openId, editor = editor)
  }

  private data class CueValueResult(val value: String?, val error: String?)

  private fun resolveCueValue(cue: HabitCue, editor: HabitEditorDraft): CueValueResult = when (cue) {
    HabitCue.TIME -> {
      val trimmed = editor.timeValue.trim()
      if (!isValidTime(trimmed)) CueValueResult(null, INVALID_TIME_MESSAGE)
      else CueValueResult(trimmed, null)
    }
    HabitCue.PLACE -> {
      val trimmed = editor.placeValue.trim().take(MAX_PLACE_CHARS)
      if (trimmed.isEmpty()) CueValueResult(null, EMPTY_PLACE_MESSAGE)
      else CueValueResult(trimmed, null)
    }
    HabitCue.AFTER_APPOINTMENT, HabitCue.UNLOCK -> CueValueResult(null, null)
  }

  private fun MinimumRecord.toRowUi(areaName: String) = HabitRowUi(
    id = id,
    areaId = areaId,
    areaName = areaName,
    rule = rule,
    perWeek = perWeek,
    anchor = anchor,
    tiny = tiny,
    cue = cue,
    cueValue = cueValue,
    startedDay = startedDay,
    isHabit = isHabit,
  )

  companion object {
    const val MAX_CUED_HABITS = 3
    const val DEFAULT_TIME = "18:30"
    const val DEFAULT_PER_WEEK = 3
    const val MIN_PER_WEEK = 0
    const val MAX_PER_WEEK = 7
    const val MAX_TINY_CHARS = 60
    const val MAX_RULE_CHARS = 120
    const val MAX_ANCHOR_CHARS = 80
    const val MAX_PLACE_CHARS = 60
    const val MAX_AREA_NAME_CHARS = 40

    val DEFAULT_AREAS = listOf("ครอบครัว", "การเงิน", "เพื่อน", "สุขภาพ", "งาน")
    const val HEALTH_AREA_NAME = "สุขภาพ"
    const val HEALTH_AREA_NOTE = "ด้านสุขภาพ: Haku จะขออนุญาตแยกก่อนนับจากสถานที่หรือก้าวเดิน"

    const val MAX_CUED_LIMIT_MESSAGE = "ตั้งตัวเตือนได้สูงสุด 3 ข้อ เริ่มน้อยไว้ก่อน"
    const val INVALID_TIME_MESSAGE = "ใส่เวลาเป็น HH:mm เช่น 18:30 (00:00–23:59)"
    const val EMPTY_PLACE_MESSAGE = "ใส่ชื่อสถานที่สั้นๆ เช่น บ้าน หรือ สวน"

    private val TIME_REGEX = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private val LEADING_BULLET_REGEX = Regex("^(?:[-*•]+|\\d+[.)])\\s*")

    fun draftFor(row: HabitRowUi): HabitEditorDraft = HabitEditorDraft(
      minimumId = row.id,
      anchor = row.anchor.orEmpty(),
      tiny = row.tiny.orEmpty(),
      tinyDraftedByHaku = false,
      cue = row.cue,
      timeValue = if (row.cue == HabitCue.TIME) row.cueValue?.takeIf(String::isNotBlank) ?: DEFAULT_TIME else DEFAULT_TIME,
      placeValue = if (row.cue == HabitCue.PLACE) row.cueValue.orEmpty() else "",
      errorMessage = null,
    )

    fun toggleExpand(state: HabitSetupUiState, minimumId: String): HabitSetupUiState {
      if (state.expandedId == minimumId) {
        return state.copy(expandedId = null, editor = null)
      }
      val row = state.rows.firstOrNull { it.id == minimumId } ?: return state
      return state.copy(expandedId = row.id, editor = draftFor(row))
    }

    fun updateAnchor(state: HabitSetupUiState, anchor: String): HabitSetupUiState {
      val editor = state.editor ?: return state
      return state.copy(editor = editor.copy(anchor = anchor.take(MAX_ANCHOR_CHARS), errorMessage = null))
    }

    fun updateTiny(state: HabitSetupUiState, tiny: String, fromHaku: Boolean = false): HabitSetupUiState {
      val editor = state.editor ?: return state
      return state.copy(
        editor = editor.copy(
          tiny = tiny.take(MAX_TINY_CHARS),
          tinyDraftedByHaku = fromHaku,
          errorMessage = null,
        ),
      )
    }

    fun updateTimeValue(state: HabitSetupUiState, value: String): HabitSetupUiState {
      val editor = state.editor ?: return state
      return state.copy(editor = editor.copy(timeValue = value.take(5), errorMessage = null))
    }

    fun updatePlaceValue(state: HabitSetupUiState, value: String): HabitSetupUiState {
      val editor = state.editor ?: return state
      return state.copy(editor = editor.copy(placeValue = value.take(MAX_PLACE_CHARS), errorMessage = null))
    }

    fun selectCue(state: HabitSetupUiState, cue: HabitCue): HabitSetupUiState {
      val editor = state.editor ?: return state
      val currentRow = state.rows.firstOrNull { it.id == editor.minimumId } ?: return state
      val otherCued = state.rows.count { it.id != editor.minimumId && it.isHabit }
      if (!currentRow.isHabit && otherCued >= MAX_CUED_HABITS) {
        return state.copy(editor = editor.copy(errorMessage = MAX_CUED_LIMIT_MESSAGE))
      }
      val nextTime = editor.timeValue.ifBlank { DEFAULT_TIME }
      return state.copy(editor = editor.copy(cue = cue, timeValue = nextTime, errorMessage = null))
    }

    fun isValidTime(raw: String): Boolean = TIME_REGEX.matches(raw.trim())

    fun cueExplanation(
      cue: HabitCue,
      timeValue: String,
      placeValue: String,
      places: List<PlaceRecord> = emptyList(),
    ): String = when (cue) {
      HabitCue.TIME -> "เตือน ${timeValue.trim().ifEmpty { DEFAULT_TIME }} ทุกวันในช่วง ${HabitDay.TRAINING_DAYS} วันแรก จากนั้นเฉพาะวันที่สัปดาห์นี้ยังไม่ครบ"
      HabitCue.PLACE -> placeExplanation(placeValue.trim(), places)
      HabitCue.AFTER_APPOINTMENT -> "เตือนหลังนัดสุดท้ายของวัน · ขึ้นต่อท้ายนัดในปฏิทิน"
      HabitCue.UNLOCK -> "เตือนตอนปลดล็อกเครื่องครั้งแรกหลัง 05:00 · ได้เฉพาะตอนเปิดการบันทึกและ Haku ยังทำงานอยู่เบื้องหลัง บางวันอาจไม่เตือน"
    }

    private fun placeExplanation(place: String, places: List<PlaceRecord>): String {
      val confirmed = places.filter { it.confirmed }
      if (place.isNotEmpty() && confirmed.none { HabitNudgePlanner.matchesPlace(place, it) }) {
        val names = confirmed.mapNotNull { it.label }.distinct().joinToString(", ")
        return "ยังไม่มีสถานที่ที่ยืนยันแล้วชื่อ \"$place\" จึงยังไม่เตือน · " +
          if (names.isEmpty()) "ยืนยันสถานที่ก่อน แล้วใส่ชื่อให้ตรง" else "ใส่ให้ตรงกับชื่อที่มี: $names"
      }
      return "เตือนเมื่อถึง${place.ifEmpty { "สถานที่ที่ตั้งไว้" }} · รู้หลังหยุดอยู่กับที่สักพัก อาจช้าหลายนาที " +
        "ต้องเปิดการบันทึกและให้สิทธิ์ตำแหน่ง \"ตลอดเวลา\""
    }

    fun previewSentence(anchor: String, tiny: String, rule: String): String {
      val a = anchor.trim().ifEmpty { "…" }
      val t = tiny.trim().ifEmpty { rule.trim().ifEmpty { "…" } }
      return "หลังจาก$a ฉันจะ$t"
    }

    fun previewFrequency(perWeek: Int, cue: HabitCue? = null): String {
      val clamped = perWeek.coerceIn(MIN_PER_WEEK, MAX_PER_WEEK)
      val suffix = if (clamped == MAX_PER_WEEK) " (ทุกวัน)" else ""
      val weekly = "สัปดาห์ละ $clamped ครั้ง$suffix"
      if (!HabitDay.hasTraining(cue, clamped)) return "ขึ้นในแผนและงานวันนี้ · $weekly"
      return "${HabitDay.TRAINING_DAYS} วันแรกทำทุกวันติดกัน รุ่น 2 นาทีก็นับ พลาดแล้วเริ่มนับใหม่ · ครบแล้วเหลือ$weekly และพักได้"
    }

    fun rowChipText(row: HabitRowUi): String {
      if (!row.isHabit) return "ยังไม่ผูก · แตะเพื่อทำเป็นนิสัยเล็ก"
      val anchor = row.anchor?.trim().orEmpty()
      return if (anchor.isEmpty()) "นิสัยเล็ก" else "นิสัยเล็ก · หลัง$anchor"
    }

    fun availableAreaOptions(existing: List<LifeAreaRecord>): List<String> =
      (existing.map { it.name.trim() }.filter { it.isNotEmpty() } + DEFAULT_AREAS).distinct()

    fun tinyPrompt(rule: String, anchor: String?): String {
      val base = rule.trim()
      val after = anchor?.trim().orEmpty()
      val context = if (after.isNotEmpty()) " (ทำหลังจาก$after)" else ""
      return "ย่อกิจวัตรนี้ให้เป็นรุ่นเริ่มต้น 2 นาทีที่ทำได้ง่ายมาก$context\n" +
        "ต้นฉบับ: $base\n" +
        "ตอบเป็นภาษาไทยเพียงหนึ่งประโยคสั้นๆ ไม่เกิน $MAX_TINY_CHARS ตัวอักษร ไม่ต้องใส่เครื่องหมายคำพูด หัวข้อ หรือคำอธิบายเพิ่ม"
    }

    fun cleanShortenedTiny(raw: String?): String? {
      val firstLine = raw?.lineSequence()?.map(String::trim)?.firstOrNull { it.isNotEmpty() } ?: return null
      val stripped = firstLine
        .replace(LEADING_BULLET_REGEX, "")
        .trim()
        .trim('"', '\'', '“', '”', '‘', '’', '「', '」')
        .trim()
      if (stripped.isEmpty()) return null
      val capped = stripped.take(MAX_TINY_CHARS)
      val safe = if (capped.lastOrNull()?.isHighSurrogate() == true) capped.dropLast(1) else capped
      return safe.trim().ifEmpty { null }
    }
  }
}
