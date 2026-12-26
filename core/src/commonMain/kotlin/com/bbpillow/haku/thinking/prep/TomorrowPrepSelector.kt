package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.task.normalized
import com.bbpillow.haku.thinking.intent.Intention
import com.bbpillow.haku.thinking.intent.IntentionText

enum class PrepSourceKind { CALENDAR, TASK, OFFER, INTENTION, CUE }

enum class PrepCadence { FRIDAY_FULL, SUNDAY_SHORT, WEEKDAY_HIGHLIGHTS }

data class CalendarRowInput(
  val id: String,
  val title: String,
  val startUtcMs: Long,
  val endUtcMs: Long? = null,
  val allDay: Boolean = false,
)

data class PrepSourceRef(
  val kind: PrepSourceKind,
  val refId: String,
  val label: String,
  val summary: String,
  val day: String?,
)

data class PrepItem(
  val title: String,
  val detail: String,
  val day: String?,
  val ref: PrepSourceRef,
)

data class PrepFreeSuggestion(
  val day: String,
  val freeStartMinute: Int,
  val freeEndMinute: Int,
  val suggestion: FreeTimeSuggestion,
)

data class PrepHabitLine(
  val minimumId: String,
  val title: String,
  val whenText: String,
)

data class PrepHabitWeeklyLine(
  val minimumId: String,
  val title: String,
  val weekHits: Int,
  val perWeek: Int,
)

data class TomorrowPrepInput(
  val nowUtcMs: Long,
  val tzOffsetMinutes: Int,
  val calendar: List<CalendarRowInput> = emptyList(),
  val tasks: List<TaskRecord> = emptyList(),
  val offers: List<PendingOfferRecord> = emptyList(),
  val intentions: List<Intention> = emptyList(),
  val cues: List<NotificationCueRecord> = emptyList(),
  val calendarReadable: Boolean = true,
  val snoozedSuggestionKeys: Set<String> = emptySet(),
  val todayHabits: List<HabitOfDay> = emptyList(),
  val tomorrowHabits: List<HabitOfDay> = emptyList(),
)

data class TomorrowPrepPlan(
  val today: String,
  val tomorrow: String,
  val cadence: PrepCadence,
  val scheduleItems: List<PrepItem>,
  val priorityItems: List<PrepItem>,
  val upcomingItems: List<PrepItem> = emptyList(),
  val nextWeekItems: List<PrepItem>,
  val surfacedCueIds: List<String>,
  val calendarReadable: Boolean = true,
  val freeSuggestions: List<PrepFreeSuggestion> = emptyList(),
  val tomorrowHabit: PrepHabitLine? = null,
  val fridayHabitLines: List<PrepHabitWeeklyLine> = emptyList(),
) {
  val allRefs: List<PrepSourceRef>
    get() = (scheduleItems + priorityItems + upcomingItems + nextWeekItems).map { it.ref }

  val isEmpty: Boolean
    get() = scheduleItems.isEmpty() && priorityItems.isEmpty() && upcomingItems.isEmpty() &&
      nextWeekItems.isEmpty() && freeSuggestions.isEmpty() && tomorrowHabit == null && fridayHabitLines.isEmpty()
}

/**
 * Pure deterministic selector and ranker for the afternoon prep brief.
 * - Schedule: tomorrow appointments (including UTC all-day & overlapping multi-day) & tomorrow offers (max 5).
 * - Priorities: overdue tasks (<= 14d, cap 1) / stale delegated follow-ups > tomorrow tasks & matching intentions > work cues (deduped) > rest-of-week urgent/important tasks (max 3).
 * - Upcoming ("กำลังมา"): always scans the 7 days after tomorrow for appointments (max 2 nearest distinct days, max 3 items).
 * - Weekly cadence by local weekday of `today`: Friday full next-week (max 5), Sunday short next-week (max 3), other days important highlights (max 2).
 */
object TomorrowPrepSelector {
  const val MAX_SCHEDULE_ITEMS = 5
  const val MAX_PRIORITY_ITEMS = 3
  const val MAX_UPCOMING_DAYS = 2
  const val MAX_UPCOMING_ITEMS = 3
  const val MAX_NEXT_WEEK_FRIDAY = 5
  const val MAX_NEXT_WEEK_SUNDAY = 3
  const val MAX_NEXT_WEEK_OTHER = 2
  const val MAX_OVERDUE_ITEMS = 1
  const val MAX_FREE_SUGGESTIONS = 2
  const val MAX_OVERDUE_MS = 14L * 86_400_000L
  const val MAX_ALL_DAY_DAYS = 366
  const val STALE_DELEGATED_MS = 24L * 3_600_000L

  private const val MIN_MS = 60_000L
  private const val DAY_MS = 86_400_000L
  private val INTENTION_FILLER = setOf(
    "ที่", "กับ", "ของ", "เรื่อง", "คำ", "ว่า", "ไป", "มา", "ถึง", "ให้", "และ", "หรือ", "ด้วย", "นะ", "ครับ", "ค่ะ", "คะ",
  )

  fun select(input: TomorrowPrepInput): TomorrowPrepPlan {
    val offMs = input.tzOffsetMinutes * MIN_MS
    val today = MemoryFormat.dayOf(input.nowUtcMs + offMs)
    val tomorrow = plusDays(today, 1)
    val weekday = weekdayOf(today) // 0=Sun..6=Sat
    val cadence = when (weekday) {
      5 -> PrepCadence.FRIDAY_FULL
      0 -> PrepCadence.SUNDAY_SHORT
      else -> PrepCadence.WEEKDAY_HIGHLIGHTS
    }

    val openTasks = input.tasks.map { it.normalized() }.filter { it.doneUtcMs == null }
    val activeOffers = input.offers
    val calendarWithDays = input.calendar.map { it to calendarDaysOf(it, input.tzOffsetMinutes) }

    // 1. Schedule items: tomorrow appointments (including all-day / multi-day overlapping tomorrow) & offers (cap <= 5)
    val tomorrowCalendar = calendarWithDays
      .filter { (_, days) -> tomorrow in days }
      .map { (row, _) ->
        val sortTier = if (row.allDay) 0 else 1
        val item = toCalendarItem(row, tomorrow, input.tzOffsetMinutes)
        Triple(sortTier, row.startUtcMs, item)
      }
    val tomorrowOffers = activeOffers
      .filter { localDay(it.startUtcMs, input.tzOffsetMinutes) == tomorrow }
      .map { offer ->
        val sortTier = if (offer.allDay) 0 else 1
        val item = toOfferItem(offer, input.tzOffsetMinutes)
        Triple(sortTier, offer.startUtcMs, item)
      }
    val scheduleItems = (tomorrowCalendar + tomorrowOffers)
      .sortedWith(
        compareBy<Triple<Int, Long, PrepItem>>({ it.first }, { it.second }, { it.third.ref.kind.ordinal }, { it.third.ref.refId }),
      )
      .take(MAX_SCHEDULE_ITEMS)
      .map { it.third }

    // 2. Priority items (cap <= 3)
    val tomorrowAnchorMs = TaskRules.dueOfDay(tomorrow, input.tzOffsetMinutes)
    val candidates = mutableListOf<RankedCandidate>()

    val allOverdueTasks = openTasks.filter { it.dueUtcMs != null && it.dueUtcMs < input.nowUtcMs }
    val overdueTasks = allOverdueTasks
      .filter { (input.nowUtcMs - it.dueUtcMs!!) <= MAX_OVERDUE_MS }
      .sortedWith(
        compareByDescending<TaskRecord> { it.important }
          .thenByDescending { it.dueUtcMs!! }
          .thenBy { it.createdUtcMs }
          .thenBy { it.id },
      )
      .take(MAX_OVERDUE_ITEMS)
    overdueTasks.forEachIndexed { idx, t ->
      candidates += RankedCandidate(rankGroup = 0, subRank = idx, tieId = t.id, item = toTaskItem(t, input.tzOffsetMinutes, overdue = true, stale = false))
    }

    val allOverdueIds = allOverdueTasks.map { it.id }.toSet()
    val staleDelegated = openTasks.filter {
      it.id !in allOverdueIds &&
        it.isDelegated &&
        it.status == TaskStatus.WAITING_REPLY &&
        it.sentUtcMs != null &&
        input.nowUtcMs - it.sentUtcMs >= STALE_DELEGATED_MS
    }.sortedWith(compareBy<TaskRecord> { it.sentUtcMs!! }.thenBy { it.id })
    staleDelegated.forEachIndexed { idx, t ->
      candidates += RankedCandidate(rankGroup = 1, subRank = idx, tieId = t.id, item = toTaskItem(t, input.tzOffsetMinutes, overdue = false, stale = true))
    }

    val takenTaskIds = allOverdueIds + staleDelegated.map { it.id }
    val tomorrowTasks = openTasks.filter {
      it.id !in takenTaskIds &&
        it.dueUtcMs != null &&
        localDay(it.dueUtcMs, input.tzOffsetMinutes) in listOf(today, tomorrow)
    }.sortedWith(
      compareBy<TaskRecord> { quadrantOrder(TaskRules.quadrantOf(it, tomorrowAnchorMs)) }
        .thenBy { it.dueUtcMs!! }
        .thenBy { it.createdUtcMs }
        .thenBy { it.id },
    )
    tomorrowTasks.forEachIndexed { idx, t ->
      val q = quadrantOrder(TaskRules.quadrantOf(t, tomorrowAnchorMs))
      candidates += RankedCandidate(rankGroup = 2, subRank = q * 1000 + idx, tieId = t.id, item = toTaskItem(t, input.tzOffsetMinutes, overdue = false, stale = false))
    }

    val matchingContextTexts = buildList {
      tomorrowCalendar.forEach { add(it.third.title) }
      tomorrowTasks.forEach { add(it.title) }
    }
    val matchingIntentions = input.intentions
      .filter { it.isLive(input.nowUtcMs) && matchesAny(it, matchingContextTexts) }
      .sortedWith(compareBy<Intention> { it.expiresAtMs }.thenBy { it.id })
    matchingIntentions.forEachIndexed { idx, intention ->
      candidates += RankedCandidate(rankGroup = 3, subRank = idx, tieId = intention.id, item = toIntentionItem(intention, tomorrow))
    }

    val existingNormalized = buildSet {
      scheduleItems.forEach { add(normKey(it.title)) }
      candidates.forEach { add(normKey(it.item.title)) }
    }
    val seenCueKeys = mutableSetOf<String>()
    val dedupedCues = input.cues
      .filter { it.expiresUtcMs > input.nowUtcMs }
      .sortedWith(
        compareBy<NotificationCueRecord> { cueDayRank(it.dueDay, today, tomorrow) }
          .thenByDescending { it.capturedUtcMs }
          .thenBy { it.id },
      )
      .filter { cue ->
        val k = normKey(cue.actionSummary)
        k.isNotEmpty() && k !in existingNormalized && seenCueKeys.add(k)
      }
    dedupedCues.forEachIndexed { idx, cue ->
      candidates += RankedCandidate(rankGroup = 4, subRank = idx, tieId = cue.id, item = toCueItem(cue))
    }

    val takenByTodayTomorrow = takenTaskIds + tomorrowTasks.map { it.id }
    val restOfWeekDays = restOfCurrentWeekDays(today, tomorrow, weekday)
    if (restOfWeekDays.isNotEmpty()) {
      val restWeekItems = openTasks.filter {
        it.id !in takenByTodayTomorrow &&
          it.dueUtcMs != null &&
          localDay(it.dueUtcMs, input.tzOffsetMinutes) in restOfWeekDays &&
          (it.important || TaskRules.isUrgent(it, tomorrowAnchorMs))
      }.map { t ->
        Triple(t.dueUtcMs!!, if (t.important) 0 else 1, toTaskItem(t, input.tzOffsetMinutes, overdue = false, stale = false))
      }.sortedWith(compareBy<Triple<Long, Int, PrepItem>>({ it.first }, { it.second }, { it.third.ref.refId }))

      restWeekItems.forEachIndexed { idx, (_, _, item) ->
        candidates += RankedCandidate(rankGroup = 5, subRank = idx, tieId = item.ref.refId, item = item)
      }
    }

    val priorityItems = candidates
      .sortedWith(compareBy<RankedCandidate>({ it.rankGroup }, { it.subRank }, { it.tieId }))
      .take(MAX_PRIORITY_ITEMS)
      .map { it.item }

    // 3. Upcoming ("กำลังมา"): nearest 2 distinct days across the 7 days after tomorrow, max 3 items
    val scheduleCalendarIds = scheduleItems
      .filter { it.ref.kind == PrepSourceKind.CALENDAR }
      .map { it.ref.refId }
      .toSet()
    val upcomingItems = selectUpcoming(
      today = today,
      calendarWithDays = calendarWithDays,
      scheduleCalendarIds = scheduleCalendarIds,
      tzOffsetMinutes = input.tzOffsetMinutes,
    )

    // 4. Weekly cadence next-week section
    val alreadySelected = (scheduleItems + priorityItems + upcomingItems)
      .map { Triple(it.ref.kind, it.ref.refId, it.day) }
      .toSet()
    val nextWeekItems = selectNextWeek(
      cadence = cadence,
      today = today,
      weekday = weekday,
      calendarWithDays = calendarWithDays,
      openTasks = openTasks,
      activeOffers = activeOffers,
      alreadySelected = alreadySelected,
      tzOffsetMinutes = input.tzOffsetMinutes,
    )

    val surfacedCueIds = (scheduleItems + priorityItems + upcomingItems + nextWeekItems)
      .filter { it.ref.kind == PrepSourceKind.CUE }
      .map { it.ref.refId }
      .distinct()

    val freeSuggestions = selectFreeSuggestions(
      input = input,
      today = today,
      openTasks = openTasks,
      activeOffers = activeOffers,
    )
    val tomorrowHabit = selectTomorrowHabit(input.tomorrowHabits)
    val fridayHabitLines = if (cadence == PrepCadence.FRIDAY_FULL) selectFridayHabits(input.todayHabits) else emptyList()

    return TomorrowPrepPlan(
      today = today,
      tomorrow = tomorrow,
      cadence = cadence,
      scheduleItems = scheduleItems,
      priorityItems = priorityItems,
      upcomingItems = upcomingItems,
      nextWeekItems = nextWeekItems,
      surfacedCueIds = surfacedCueIds,
      calendarReadable = input.calendarReadable,
      freeSuggestions = freeSuggestions,
      tomorrowHabit = tomorrowHabit,
      fridayHabitLines = fridayHabitLines,
    )
  }

  private val habitComparator = compareBy<HabitOfDay>(
    { if (it.cue == HabitCue.TIME) 0 else 1 },
    { it.startMinuteOfDay ?: Int.MAX_VALUE },
    { it.cue.ordinal },
    { it.title },
    { it.minimumId },
  )

  private fun selectTomorrowHabit(habits: List<HabitOfDay>): PrepHabitLine? =
    habits.filter { !it.weekComplete && !it.resting }
      .sortedWith(habitComparator)
      .firstOrNull()
      ?.let { PrepHabitLine(it.minimumId, it.title, formatHabitWhen(it)) }

  private fun selectFridayHabits(habits: List<HabitOfDay>): List<PrepHabitWeeklyLine> =
    habits.filter { it.perWeek > 0 }
      .sortedWith(habitComparator)
      .map { PrepHabitWeeklyLine(it.minimumId, it.title, it.weekHits, it.perWeek) }

  private fun formatHabitWhen(h: HabitOfDay): String = when (h.cue) {
    HabitCue.TIME -> h.startMinuteOfDay?.let { min ->
      "${(min / 60).toString().padStart(2, '0')}:${(min % 60).toString().padStart(2, '0')}"
    } ?: h.cueValue?.trim()?.takeIf { it.isNotEmpty() } ?: "ตามเวลา"
    HabitCue.AFTER_APPOINTMENT -> h.cueValue?.trim()?.takeIf { it.isNotEmpty() }?.let { "หลังนัด$it" } ?: "หลังนัดสุดท้าย"
    HabitCue.PLACE -> h.cueValue?.trim()?.takeIf { it.isNotEmpty() }?.let { "เมื่อถึง$it" }
      ?: h.anchor?.trim()?.takeIf { it.isNotEmpty() } ?: "เมื่อถึงสถานที่"
    HabitCue.UNLOCK -> h.anchor?.trim()?.takeIf { it.isNotEmpty() } ?: "ตอนปลดล็อกเช้า"
  }

  private fun selectFreeSuggestions(
    input: TomorrowPrepInput,
    today: String,
    openTasks: List<TaskRecord>,
    activeOffers: List<PendingOfferRecord>,
  ): List<PrepFreeSuggestion> {
    if (!input.calendarReadable || openTasks.isEmpty()) return emptyList()
    val calBusy = input.calendar
      .filter { !it.allDay }
      .map { row -> row.startUtcMs to (row.endUtcMs?.takeIf { it > row.startUtcMs } ?: (row.startUtcMs + 60 * MIN_MS)) }
    val busy = calBusy + FreeSlotFinder.busyFromCalendar(emptyList(), activeOffers)
    val offeredKeys = activeOffers.mapNotNull { offer ->
      offer.dedupeKey.takeIf { it.startsWith(SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX) }
        ?.removePrefix(SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX)
    }
    val usedKeys = (input.snoozedSuggestionKeys + offeredKeys).toMutableSet()
    val out = mutableListOf<PrepFreeSuggestion>()
    for (day in (1..8).map { plusDays(today, it) }) {
      if (out.size >= MAX_FREE_SUGGESTIONS) break
      val freeDay = FreeSlotFinder.find(day = day, busy = busy, tzOffsetMinutes = input.tzOffsetMinutes)
      if (freeDay.slots.isEmpty()) continue
      val picked = FreeTimeSuggester.suggest(
        freeDay = freeDay,
        tasks = openTasks,
        nowUtcMs = input.nowUtcMs,
        tzOffsetMinutes = input.tzOffsetMinutes,
        snoozedKeys = usedKeys,
        max = MAX_FREE_SUGGESTIONS - out.size,
      )
      for (suggestion in picked) {
        val parent = freeDay.slots.firstOrNull {
          it.startMinute <= suggestion.slot.startMinute && suggestion.slot.endMinute <= it.endMinute
        } ?: suggestion.slot
        out += PrepFreeSuggestion(day, parent.startMinute, parent.endMinute, suggestion)
        usedKeys.add(suggestion.key)
      }
    }
    return out
  }

  fun calendarDaysOf(row: CalendarRowInput, tzOffsetMinutes: Int): List<String> {
    if (row.allDay) {
      val startDay = MemoryFormat.dayOf(row.startUtcMs)
      val effectiveEnd = (row.endUtcMs ?: (row.startUtcMs + DAY_MS)).coerceAtLeast(row.startUtcMs + 1L)
      val endDay = MemoryFormat.dayOf(effectiveEnd - 1L)
      val startEpochDay = parseEpochDay(startDay)
      val endEpochDay = parseEpochDay(endDay).coerceAtLeast(startEpochDay)
      val count = (endEpochDay - startEpochDay + 1L).coerceAtMost(MAX_ALL_DAY_DAYS.toLong()).toInt()
      return (0 until count).map { MemoryFormat.dayOf((startEpochDay + it) * DAY_MS) }
    }
    val effectiveEnd = (row.endUtcMs ?: (row.startUtcMs + 1L)).coerceAtLeast(row.startUtcMs + 1L)
    val startEpochDay = parseEpochDay(localDay(row.startUtcMs, tzOffsetMinutes))
    val endEpochDay = parseEpochDay(localDay(effectiveEnd - 1L, tzOffsetMinutes)).coerceAtLeast(startEpochDay)
    val count = (endEpochDay - startEpochDay + 1L).coerceAtMost(MAX_ALL_DAY_DAYS.toLong()).toInt()
    return (0 until count).map { MemoryFormat.dayOf((startEpochDay + it) * DAY_MS) }
  }

  private fun selectUpcoming(
    today: String,
    calendarWithDays: List<Pair<CalendarRowInput, List<String>>>,
    scheduleCalendarIds: Set<String>,
    tzOffsetMinutes: Int,
  ): List<PrepItem> {
    val scanDays = (2..8).map { plusDays(today, it) }
    val out = mutableListOf<PrepItem>()
    var daysWithItems = 0

    for (targetDay in scanDays) {
      if (daysWithItems >= MAX_UPCOMING_DAYS || out.size >= MAX_UPCOMING_ITEMS) break
      val dayRows = calendarWithDays
        .filter { (row, days) ->
          targetDay in days && !(days.size == 1 && row.id in scheduleCalendarIds)
        }
        .sortedWith(
          compareBy<Pair<CalendarRowInput, List<String>>>({ if (it.first.allDay) 0 else 1 }, { it.first.startUtcMs }, { it.first.id }),
        )
      if (dayRows.isEmpty()) continue
      daysWithItems++
      for ((row, _) in dayRows) {
        if (out.size >= MAX_UPCOMING_ITEMS) break
        out += toCalendarItem(row, targetDay, tzOffsetMinutes)
      }
    }
    return out
  }

  private fun selectNextWeek(
    cadence: PrepCadence,
    today: String,
    weekday: Int,
    calendarWithDays: List<Pair<CalendarRowInput, List<String>>>,
    openTasks: List<TaskRecord>,
    activeOffers: List<PendingOfferRecord>,
    alreadySelected: Set<Triple<PrepSourceKind, String, String?>>,
    tzOffsetMinutes: Int,
  ): List<PrepItem> {
    val nextMonOffset = when (weekday) {
      0 -> 1 // Sunday: upcoming week starts tomorrow (Mon)
      else -> 8 - weekday // Mon(1)->7, ..., Fri(5)->3, Sat(6)->2
    }
    val nextWeekStart = plusDays(today, nextMonOffset)
    val nextWeekDays = (0..6).map { plusDays(nextWeekStart, it) }.toSet()

    return when (cadence) {
      PrepCadence.FRIDAY_FULL -> {
        collectWindowItems(nextWeekDays, calendarWithDays, openTasks, activeOffers, alreadySelected, tzOffsetMinutes, importantOnly = false)
          .take(MAX_NEXT_WEEK_FRIDAY)
      }
      PrepCadence.SUNDAY_SHORT -> {
        collectWindowItems(nextWeekDays, calendarWithDays, openTasks, activeOffers, alreadySelected, tzOffsetMinutes, importantOnly = false)
          .take(MAX_NEXT_WEEK_SUNDAY)
      }
      PrepCadence.WEEKDAY_HIGHLIGHTS -> {
        val highlightDays = ((2..7).map { plusDays(today, it) } + nextWeekDays).toSet()
        collectWindowItems(highlightDays, calendarWithDays, openTasks, activeOffers, alreadySelected, tzOffsetMinutes, importantOnly = true)
          .take(MAX_NEXT_WEEK_OTHER)
      }
    }
  }

  private fun collectWindowItems(
    days: Set<String>,
    calendarWithDays: List<Pair<CalendarRowInput, List<String>>>,
    openTasks: List<TaskRecord>,
    activeOffers: List<PendingOfferRecord>,
    alreadySelected: Set<Triple<PrepSourceKind, String, String?>>,
    tzOffsetMinutes: Int,
    importantOnly: Boolean,
  ): List<PrepItem> {
    val entries = mutableListOf<Triple<Int, Long, PrepItem>>()

    openTasks.filter { t ->
      t.dueUtcMs != null &&
        (!importantOnly || t.important)
    }.forEach { t ->
      val taskDay = localDay(t.dueUtcMs!!, tzOffsetMinutes)
      if (taskDay in days && Triple(PrepSourceKind.TASK, t.id, taskDay) !in alreadySelected) {
        val priority = if (t.important) 0 else 2
        entries += Triple(priority, t.dueUtcMs, toTaskItem(t, tzOffsetMinutes, overdue = false, stale = false))
      }
    }

    if (!importantOnly) {
      for ((row, rowDays) in calendarWithDays) {
        for (targetDay in rowDays) {
          if (targetDay in days && Triple(PrepSourceKind.CALENDAR, row.id, targetDay) !in alreadySelected) {
            val sortMs = if (row.allDay) dayStartUtc(targetDay, tzOffsetMinutes) else maxOf(row.startUtcMs, dayStartUtc(targetDay, tzOffsetMinutes))
            entries += Triple(1, sortMs, toCalendarItem(row, targetDay, tzOffsetMinutes))
          }
        }
      }

      activeOffers.forEach { o ->
        val offerDay = localDay(o.startUtcMs, tzOffsetMinutes)
        if (offerDay in days && Triple(PrepSourceKind.OFFER, o.id, offerDay) !in alreadySelected) {
          entries += Triple(1, o.startUtcMs, toOfferItem(o, tzOffsetMinutes))
        }
      }
    }

    return entries
      .sortedWith(compareBy<Triple<Int, Long, PrepItem>>({ it.first }, { it.second }, { it.third.day.orEmpty() }, { it.third.ref.refId }))
      .map { it.third }
  }

  private fun restOfCurrentWeekDays(today: String, tomorrow: String, weekday: Int): Set<String> {
    if (weekday == 0 || weekday == 6) return emptySet() // Sunday or Saturday: tomorrow is Monday or Sunday
    val daysToSunday = 7 - weekday
    return (2..daysToSunday).map { plusDays(today, it) }.filter { it != tomorrow }.toSet()
  }

  private fun matchesAny(intention: Intention, texts: List<String>): Boolean {
    if (texts.isEmpty()) return false
    val triggerWords = intention.trigger.trim().lowercase()
      .split(Regex("[\\s,.;:!?()\"“”]+"))
      .filter { it.length >= 2 && it !in INTENTION_FILLER }
    if (triggerWords.isEmpty()) return false
    return texts.any { text ->
      val lower = text.lowercase()
      triggerWords.all { it in lower }
    }
  }

  private fun toCalendarItem(row: CalendarRowInput, targetDay: String, tzOffsetMinutes: Int): PrepItem {
    val startDay = localDay(row.startUtcMs, tzOffsetMinutes)
    val startHhmm = hhmm(row.startUtcMs, tzOffsetMinutes)
    val effectiveEnd = row.endUtcMs?.takeIf { it > row.startUtcMs }
    val endDay = effectiveEnd?.let { localDay(it - 1L, tzOffsetMinutes) }
    val timeText = when {
      row.allDay -> "ทั้งวัน"
      startDay == targetDay -> effectiveEnd?.let { "$startHhmm–${hhmm(it, tzOffsetMinutes)}" } ?: startHhmm
      endDay != null && endDay > targetDay -> "ทั้งวัน (ต่อเนื่อง)"
      effectiveEnd != null -> "ถึง ${hhmm(effectiveEnd, tzOffsetMinutes)}"
      else -> "ทั้งวัน (ต่อเนื่อง)"
    }
    val title = row.title.trim().ifEmpty { "นัดไม่มีชื่อ" }
    val summary = "${ThaiDateFormat.shortWeekday(targetDay)} ${ThaiDateFormat.shortDate(targetDay)} $timeText “$title”"
    return PrepItem(
      title = title,
      detail = timeText,
      day = targetDay,
      ref = PrepSourceRef(PrepSourceKind.CALENDAR, row.id, "ปฏิทิน", summary, targetDay),
    )
  }

  private fun toOfferItem(offer: PendingOfferRecord, tzOffsetMinutes: Int): PrepItem {
    val day = localDay(offer.startUtcMs, tzOffsetMinutes)
    val timeText = if (offer.allDay) "ทั้งวัน" else "${hhmm(offer.startUtcMs, tzOffsetMinutes)}–${hhmm(offer.endUtcMs, tzOffsetMinutes)}"
    val label = offer.appName?.let { "นัดรอตัดสิน ($it)" } ?: "นัดรอตัดสิน"
    val summary = "${offer.detail} “${offer.title}”"
    return PrepItem(
      title = offer.title,
      detail = timeText,
      day = day,
      ref = PrepSourceRef(PrepSourceKind.OFFER, offer.id, label, summary, day),
    )
  }

  private fun toTaskItem(
    task: TaskRecord,
    tzOffsetMinutes: Int,
    overdue: Boolean,
    stale: Boolean,
  ): PrepItem {
    val day = task.dueUtcMs?.let { TaskRules.dayOf(it, tzOffsetMinutes) }
    val label = when {
      overdue -> "งานค้าง"
      stale -> "งานรอตอบ"
      else -> "งาน"
    }
    val detail = buildList {
      if (overdue) add("เลยกำหนด")
      if (stale) add("รอ ${task.assigneeName ?: "ผู้รับ"} ตอบ")
      if (day != null) {
        val dateText = "${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}"
        add(if (task.hasDueTime && task.dueUtcMs != null) "$dateText ${hhmm(task.dueUtcMs, tzOffsetMinutes)}" else dateText)
      }
      if (!overdue && !stale && task.important) add("สำคัญ")
    }.joinToString(" · ")
    val summary = "“${task.title}”" + (if (detail.isNotEmpty()) " ($detail)" else "")
    return PrepItem(
      title = task.title,
      detail = detail,
      day = day,
      ref = PrepSourceRef(PrepSourceKind.TASK, task.id, label, summary, day),
    )
  }

  private fun toIntentionItem(intention: Intention, day: String): PrepItem {
    val whenText = IntentionText.whenText(intention)
    val summary = "$whenText: “${intention.reminder}”"
    return PrepItem(
      title = intention.reminder,
      detail = whenText,
      day = day,
      ref = PrepSourceRef(PrepSourceKind.INTENTION, intention.id, "สิ่งที่ตั้งใจไว้", summary, day),
    )
  }

  private fun toCueItem(cue: NotificationCueRecord): PrepItem {
    val dayLabel = cue.dueDay?.let { " · ${ThaiDateFormat.shortWeekday(it)} ${ThaiDateFormat.shortDate(it)}" }.orEmpty()
    val detail = "จาก ${cue.senderLabel}$dayLabel"
    val summary = "จาก ${cue.appName} (${cue.senderLabel}): ${cue.actionSummary}$dayLabel"
    return PrepItem(
      title = cue.actionSummary,
      detail = detail,
      day = cue.dueDay,
      ref = PrepSourceRef(PrepSourceKind.CUE, cue.id, cue.appName, summary, cue.dueDay),
    )
  }

  private fun quadrantOrder(q: TaskQuadrant): Int = when (q) {
    TaskQuadrant.IMPORTANT_URGENT -> 0
    TaskQuadrant.URGENT -> 1
    TaskQuadrant.IMPORTANT -> 2
    TaskQuadrant.SOMEDAY -> 3
  }

  private fun cueDayRank(dueDay: String?, today: String, tomorrow: String): Int = when (dueDay) {
    tomorrow -> 0
    today -> 1
    null -> 3
    else -> 2
  }

  private fun normKey(s: String): String = s.lowercase().replace(Regex("\\s+"), " ").trim()

  private fun localDay(utcMs: Long, tzOffsetMinutes: Int): String =
    MemoryFormat.dayOf(utcMs + tzOffsetMinutes * MIN_MS)

  private fun hhmm(utcMs: Long, tzOffsetMinutes: Int): String =
    MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)

  private fun parseEpochDay(day: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" }.floorDiv(DAY_MS)

  private fun dayStartUtc(day: String, tzOffsetMinutes: Int): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } - tzOffsetMinutes * MIN_MS

  private fun plusDays(day: String, n: Int): String =
    MemoryFormat.dayOf(requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } + n * DAY_MS)

  private fun weekdayOf(day: String): Int = (parseEpochDay(day) + 4).mod(7L).toInt()

  private data class RankedCandidate(
    val rankGroup: Int,
    val subRank: Int,
    val tieId: String,
    val item: PrepItem,
  )
}
