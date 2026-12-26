package com.bbpillow.haku.surface.plan

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.CaptureTypes
import com.bbpillow.haku.capture.appointmentTitle
import com.bbpillow.haku.goal.GoalRepository
import com.bbpillow.haku.job.AiJobRepository
import com.bbpillow.haku.job.AiJobRules
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.goal.StreakUnit
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.chat.AppointmentCommand
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.thinking.prep.FreeSlotFinder
import com.bbpillow.haku.thinking.prep.FreeTimeSuggestion
import com.bbpillow.haku.thinking.prep.FreeTimeSuggester
import com.bbpillow.haku.thinking.prep.SuggestionSnoozeRepository
import com.bbpillow.haku.thinking.prep.SuggestionSnoozeStore

enum class PlanItemKind { APPOINTMENT, TASK, OFFER, SUGGESTION, HABIT }

enum class PlanItemTone { URGENT, IMPORTANT, NORMAL, OFFERED }

data class PlanCalendarItem(
  val id: String,
  val kind: PlanItemKind,
  val title: String,
  val timeText: String?,
  val tone: PlanItemTone,
  val isOverdue: Boolean = false,
  val isImportant: Boolean = false,
  val startMinuteOfDay: Int? = null,
  val endMinuteOfDay: Int? = null,
  /** Appointments only: the device calendar's colour (ARGB); null = neutral grey. */
  val colorArgb: Int? = null,
  val eventId: Long? = null,
  val beginUtcMs: Long? = null,
  val endUtcMs: Long? = null,
  val location: String? = null,
  val allDay: Boolean = false,
  val suggestionKey: String? = null,
  val reason: String? = null,
  val habitId: String? = null,
  val habitDone: Boolean = false,
  val habitSub: String? = null,
  val habitStreakText: String? = null,
)

data class PlanDayUi(
  val day: String,
  val weekday: String,
  val dayOfMonth: Int,
  val isToday: Boolean,
  val items: List<PlanCalendarItem>,
)

data class PlanWeekCounts(
  val urgent: Int = 0,
  val important: Int = 0,
  val normal: Int = 0,
  val offered: Int = 0,
)

data class PlanWeekUiState(
  val rangeLabel: String,
  val weekOffset: Int,
  val days: List<PlanDayUi>,
  val counts: PlanWeekCounts,
  val tzOffsetMinutes: Int = 0,
)

data class PlanMonthCellUi(
  val day: String,
  val dayOfMonth: Int,
  val isCurrentMonth: Boolean,
  val isToday: Boolean,
  val items: List<PlanCalendarItem>,
)

data class PlanMonthUiState(
  val monthLabel: String,
  val year: Int,
  val month: Int,
  val monthOffset: Int,
  val cells: List<PlanMonthCellUi>,
  val counts: PlanWeekCounts,
)

private data class TimedEntry(
  val id: String,
  val startUtcMs: Long,
  val endUtcMs: Long?,
  val title: String,
  val colorArgb: Int? = null,
  val eventId: Long? = null,
  val location: String? = null,
)

/**
 * Aggregates local weeks and months of appointments, open due tasks, and active offers. Capture stores appointments
 * only up to tomorrow, so from today on the shown range also reads [calendar] live; those rows are drawn and never stored.
 */
class PlanWeekPresenter(
  private val events: CaptureEventRepository,
  private val tasks: TaskRepository,
  private val offers: PendingOfferRepository,
  private val tzOffsetMinutes: Int,
  private val snoozes: SuggestionSnoozeRepository? = null,
  private val goals: GoalRepository? = null,
  private val importance: AppointmentImportanceRepository? = null,
  private val aiJobs: AiJobRepository? = null,
  /** The phone calendar between two UTC times; empty when the user has not allowed it or turned capture off. */
  private val calendar: (fromUtcMs: Long, toUtcMs: Long) -> List<CalendarRowInput> = { _, _ -> emptyList() },
) {
  fun load(nowUtcMs: Long, weekOffset: Int = 0): PlanWeekUiState {
    val today = MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
    val todayMonday = mondayEpochDay(epochDayOf(today))
    val mondayEpoch = todayMonday + weekOffset.toLong() * DAYS_IN_WEEK
    val weekDays = (0 until DAYS_IN_WEEK).map { i ->
      MemoryFormat.dayOf((mondayEpoch + i) * DAY_MS)
    }

    val itemsByDay = loadItemsByDay(nowUtcMs, today, weekDays, includeSuggestions = true, includeHabits = true)
    val days = weekDays.map { day ->
      PlanDayUi(
        day = day,
        weekday = ThaiDateFormat.shortWeekday(day),
        dayOfMonth = day.takeLast(2).toInt(),
        isToday = day == today,
        items = itemsByDay[day].orEmpty(),
      )
    }

    val monDay = weekDays.first()
    val sunDay = weekDays.last()
    val rangeLabel = if (monDay.substring(0, 7) == sunDay.substring(0, 7)) {
      "${monDay.takeLast(2).toInt()}–${sunDay.takeLast(2).toInt()} ${ThaiDateFormat.shortDate(sunDay).substringAfter(' ')}"
    } else {
      "${ThaiDateFormat.shortDate(monDay)} – ${ThaiDateFormat.shortDate(sunDay)}"
    }

    val counts = countsOf(days.flatMap { it.items })

    return PlanWeekUiState(
      rangeLabel = rangeLabel,
      weekOffset = weekOffset,
      days = days,
      counts = counts,
      tzOffsetMinutes = tzOffsetMinutes,
    )
  }

  fun loadMonth(nowUtcMs: Long, monthOffset: Int = 0): PlanMonthUiState {
    val today = MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
    val todayYear = today.substring(0, 4).toInt()
    val todayMonth = today.substring(5, 7).toInt()
    val totalMonths = todayYear * 12 + (todayMonth - 1) + monthOffset
    val year = totalMonths.floorDiv(12)
    val month = totalMonths.mod(12) + 1

    val firstDay = formatDay(year, month, 1)
    val nextTotal = totalMonths + 1
    val nextFirstDay = formatDay(nextTotal.floorDiv(12), nextTotal.mod(12) + 1, 1)

    val firstEpochDay = epochDayOf(firstDay)
    val daysInMonth = (epochDayOf(nextFirstDay) - firstEpochDay).toInt()
    val leadingDays = (firstEpochDay + 3).mod(7L).toInt()
    val totalCells = ((leadingDays + daysInMonth + 6) / 7) * 7
    val gridDays = (0 until totalCells).map { i ->
      MemoryFormat.dayOf((firstEpochDay - leadingDays + i) * DAY_MS)
    }

    val itemsByDay = loadItemsByDay(nowUtcMs, today, gridDays, includeSuggestions = false, includeHabits = false)
    val monthPrefix = firstDay.substring(0, 8)
    val cells = gridDays.map { day ->
      PlanMonthCellUi(
        day = day,
        dayOfMonth = day.takeLast(2).toInt(),
        isCurrentMonth = day.startsWith(monthPrefix),
        isToday = day == today,
        items = itemsByDay[day].orEmpty(),
      )
    }
    val counts = countsOf(cells.filter { it.isCurrentMonth }.flatMap { it.items })

    return PlanMonthUiState(
      monthLabel = "${THAI_MONTHS[month - 1]} $year",
      year = year,
      month = month,
      monthOffset = monthOffset,
      cells = cells,
      counts = counts,
    )
  }

  fun weekOffsetForDay(nowUtcMs: Long, day: String): Int =
    Companion.weekOffsetForDay(nowUtcMs, tzOffsetMinutes, day)

  fun monthOffsetForDay(nowUtcMs: Long, day: String): Int =
    Companion.monthOffsetForDay(nowUtcMs, tzOffsetMinutes, day)

  fun snoozeSuggestion(item: PlanCalendarItem, nowUtcMs: Long): Boolean {
    val key = item.suggestionKey ?: return false
    val store = snoozes ?: return false
    store.snooze(key, nowUtcMs + SuggestionSnoozeStore.DEFAULT_SNOOZE_MS)
    return true
  }

  fun setAppointmentImportance(eventId: Long, value: AppointmentImportance): Boolean {
    val store = importance ?: return false
    store.set(eventId.toString(), value)
    return true
  }

  fun scheduleSuggestion(item: PlanCalendarItem, nowUtcMs: Long, id: String): PendingOfferRecord? {
    if (item.kind != PlanItemKind.SUGGESTION) return null
    val start = item.beginUtcMs ?: return null
    val end = item.endUtcMs?.takeIf { it > start } ?: return null
    val (dayLabel, timeLabel) = AppointmentCommand.formatLabels(
      startLocalMs = start + tzOffsetMinutes * MIN_MS,
      endLocalMs = end + tzOffsetMinutes * MIN_MS,
      allDay = false,
    )
    val record = PendingOfferRecord(
      id = id,
      dedupeKey = "${SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX}${item.suggestionKey ?: item.id}",
      title = item.title,
      detail = "$dayLabel · $timeLabel",
      startUtcMs = start,
      endUtcMs = end,
      allDay = false,
      origin = ActionOrigin.CHAT_RULE,
      appName = "Haku",
      warning = null,
      createdUtcMs = nowUtcMs,
      expiresUtcMs = end,
    )
    offers.put(record)
    return record
  }

  private fun loadItemsByDay(
    nowUtcMs: Long,
    today: String,
    rangeDays: List<String>,
    includeSuggestions: Boolean,
    includeHabits: Boolean,
  ): Map<String, List<PlanCalendarItem>> {
    if (rangeDays.isEmpty()) return emptyMap()

    val openTasks = tasks.all().filter { it.doneUtcMs == null }
    val openDueTasksByDay = openTasks
      .filter { it.dueUtcMs != null }
      .sortedWith(compareBy<TaskRecord>({ it.dueUtcMs!! }, { it.createdUtcMs }))
      .groupBy { TaskRules.dayOf(it.dueUtcMs!!, tzOffsetMinutes) }

    val activeOffers = offers.active(nowUtcMs)
    val activeOffersByDay = activeOffers
      .groupBy { MemoryFormat.dayOf(it.startUtcMs + tzOffsetMinutes * MIN_MS) }

    val rangeStartUtc = dayStartUtc(rangeDays.first())
    val rangeEndUtc = dayStartUtc(rangeDays.last()) + DAY_MS

    val storedEvents = events.query(CaptureQueryInput(rangeStartUtc, rangeEndUtc, setOf(CaptureTypes.CALENDAR)))
      .filter { it.source is CaptureSource.CalendarEntry }
    val storedByDay = storedEvents
      .groupBy { MemoryFormat.dayOf(it.timeUtcMs + tzOffsetMinutes * MIN_MS) }

    val rawCalendarRows = calendar(rangeStartUtc, rangeEndUtc)
    val importanceByKey = importance?.all().orEmpty()
    val rowsByDay = rawCalendarRows
      .filter { !it.canceled && !it.declined && !it.title.isNullOrBlank() }
      .flatMap { row -> daysOf(row).map { it to row } }
      .groupBy({ it.first }, { it.second })

    val suggestionsByDay = if (includeSuggestions) {
      buildSuggestionsByDay(nowUtcMs, today, rangeDays, openTasks, activeOffers, rawCalendarRows, storedEvents)
    } else {
      emptyMap()
    }

    return rangeDays.associateWith { day ->
      // past days are what the diary kept: a line the user deleted there does not come back from the calendar
      val live = if (day < today) emptyList() else rowsByDay[day].orEmpty()
      val liveTimed = live.filter { !it.allDay }.map {
        TimedEntry(
          id = "cal-${it.eventId}-${it.beginUtcMs}",
          startUtcMs = it.beginUtcMs,
          endUtcMs = it.endUtcMs,
          title = it.title!!.trim(),
          colorArgb = it.colorArgb,
          eventId = it.eventId,
          location = cleanLocation(it.location),
        )
      }
      // past days still match the device calendar for colour and for the event id the detail view reads;
      // the diary decides which lines exist, the calendar only adds what it knows about them
      val deviceByKey = rowsByDay[day].orEmpty().filter { !it.allDay }
        .associateBy { it.beginUtcMs to it.title!!.trim() }
      val storedTimed = storedByDay[day].orEmpty().map { event ->
        val title = event.appointmentTitle()
        val match = deviceByKey[event.timeUtcMs to title]
        TimedEntry(
          id = event.id,
          startUtcMs = event.timeUtcMs,
          endUtcMs = event.endUtcMs ?: match?.endUtcMs,
          title = title,
          colorArgb = match?.colorArgb,
          eventId = match?.eventId,
          location = match?.location?.let(::cleanLocation),
        )
      }
      val timed = (storedTimed + liveTimed)
        .distinctBy { it.startUtcMs to it.title }
        .sortedBy { it.startUtcMs }

      // the same holiday often comes from two subscribed calendars
      val appointmentItems = live.filter { it.allDay }.distinctBy { it.title!!.trim() }.map {
        appointment(
          id = "cal-${it.eventId}-$day",
          title = it.title!!.trim(),
          timeText = ALL_DAY,
          tone = appointmentTone(it.eventId, importanceByKey),
          colorArgb = it.colorArgb,
          eventId = it.eventId,
          beginUtcMs = it.beginUtcMs,
          endUtcMs = it.endUtcMs,
          location = cleanLocation(it.location),
          allDay = true,
        )
      } + timed.map { entry ->
        val (startMin, endMin) = minuteBounds(entry.startUtcMs, entry.endUtcMs)
        appointment(
          id = entry.id,
          title = entry.title,
          timeText = hhmm(entry.startUtcMs),
          tone = appointmentTone(entry.eventId, importanceByKey),
          startMinuteOfDay = startMin,
          endMinuteOfDay = endMin,
          colorArgb = entry.colorArgb,
          eventId = entry.eventId,
          beginUtcMs = entry.startUtcMs,
          endUtcMs = entry.endUtcMs,
          location = entry.location,
        )
      }

      val taskItems = openDueTasksByDay[day].orEmpty().map { task ->
        val tone = when (TaskRules.quadrantOf(task, nowUtcMs)) {
          TaskQuadrant.IMPORTANT_URGENT, TaskQuadrant.URGENT -> PlanItemTone.URGENT
          TaskQuadrant.IMPORTANT -> PlanItemTone.IMPORTANT
          TaskQuadrant.SOMEDAY -> PlanItemTone.NORMAL
        }
        PlanCalendarItem(
          id = task.id,
          kind = PlanItemKind.TASK,
          title = task.title,
          timeText = null,
          tone = tone,
          isOverdue = task.dueUtcMs!! < nowUtcMs,
          isImportant = task.important,
        )
      }

      val offerItems = activeOffersByDay[day].orEmpty().map { offer ->
        if (offer.allDay) {
          PlanCalendarItem(
            id = offer.id,
            kind = PlanItemKind.OFFER,
            title = offer.title,
            timeText = ALL_DAY,
            tone = PlanItemTone.OFFERED,
            beginUtcMs = offer.startUtcMs,
            endUtcMs = offer.endUtcMs,
            allDay = true,
          )
        } else {
          val (startMin, endMin) = minuteBounds(offer.startUtcMs, offer.endUtcMs)
          PlanCalendarItem(
            id = offer.id,
            kind = PlanItemKind.OFFER,
            title = offer.title,
            timeText = hhmm(offer.startUtcMs),
            tone = PlanItemTone.OFFERED,
            startMinuteOfDay = startMin,
            endMinuteOfDay = endMin,
            beginUtcMs = offer.startUtcMs,
            endUtcMs = offer.endUtcMs,
            allDay = false,
          )
        }
      }

      val habitItems = if (includeHabits && goals != null) {
        val lastApptEndMin = appointmentItems
          .filter { !it.allDay }
          .mapNotNull { it.endMinuteOfDay }
          .maxOrNull()
        habitItemsForDay(goals, day, today, lastApptEndMin)
      } else {
        emptyList()
      }

      appointmentItems + taskItems + offerItems + suggestionsByDay[day].orEmpty() + habitItems
    }
  }

  private fun buildSuggestionsByDay(
    nowUtcMs: Long,
    today: String,
    rangeDays: List<String>,
    openTasks: List<TaskRecord>,
    activeOffers: List<PendingOfferRecord>,
    rawCalendarRows: List<CalendarRowInput>,
    storedEvents: List<CaptureEvent>,
  ): Map<String, List<PlanCalendarItem>> {
    val userTasks = AiJobRules.userTasks(openTasks, aiJobs?.all().orEmpty())
    if (userTasks.isEmpty()) return emptyMap()
    val liveKeys = rawCalendarRows
      .filter { !it.canceled && !it.declined && !it.allDay && !it.title.isNullOrBlank() }
      .map { it.beginUtcMs to it.title!!.trim() }
      .toSet()
    val extraStoredBusy = storedEvents
      .filter { (it.timeUtcMs to it.appointmentTitle()) !in liveKeys }
      .map { e -> e.timeUtcMs to (e.endUtcMs?.takeIf { it > e.timeUtcMs } ?: (e.timeUtcMs + 60 * MIN_MS)) }
    val busy = FreeSlotFinder.busyFromCalendar(rawCalendarRows, activeOffers) + extraStoredBusy

    val offeredSuggestionKeys = activeOffers
      .mapNotNull { offer ->
        offer.dedupeKey.takeIf { it.startsWith(SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX) }
          ?.removePrefix(SuggestionSnoozeStore.OFFER_DEDUPE_PREFIX)
      }
    val usedKeys = (snoozes?.activeKeys(nowUtcMs).orEmpty() + offeredSuggestionKeys).toMutableSet()

    return buildMap {
      for (day in rangeDays) {
        if (day < today) continue
        val freeDay = FreeSlotFinder.find(
          day = day,
          busy = busy,
          tzOffsetMinutes = tzOffsetMinutes,
          nowUtcMs = nowUtcMs,
        )
        val picked = FreeTimeSuggester.suggest(
          freeDay = freeDay,
          tasks = userTasks,
          nowUtcMs = nowUtcMs,
          tzOffsetMinutes = tzOffsetMinutes,
          snoozedKeys = usedKeys,
          max = FreeTimeSuggester.DEFAULT_MAX_SUGGESTIONS,
        )
        if (picked.isEmpty()) continue
        picked.forEach { usedKeys.add(it.key) }
        put(day, picked.map { toSuggestionItem(day, it) })
      }
    }
  }

  private fun toSuggestionItem(day: String, s: FreeTimeSuggestion) = PlanCalendarItem(
    id = "sug-${s.key}-$day-${s.slot.startMinute}",
    kind = PlanItemKind.SUGGESTION,
    title = s.title,
    timeText = hhmm(s.startUtcMs),
    tone = PlanItemTone.OFFERED,
    startMinuteOfDay = s.slot.startMinute,
    endMinuteOfDay = s.slot.endMinute,
    beginUtcMs = s.startUtcMs,
    endUtcMs = s.endUtcMs,
    allDay = false,
    suggestionKey = s.key,
    reason = s.reason,
  )

  private fun habitItemsForDay(
    repo: GoalRepository,
    day: String,
    today: String,
    lastApptEndMin: Int?,
  ): List<PlanCalendarItem> =
    HabitDay.habitsOf(repo, day)
      // Yesterday stays tickable in the first 21 days: a forgotten tick must not cost the whole run.
      .filter { it.show && (day >= today || it.doneToday || (it.training && day == HabitDay.dayBefore(today))) }
      .map { toHabitItem(day, it, lastApptEndMin, isFuture = day > today) }

  private fun toHabitItem(
    day: String,
    habit: HabitOfDay,
    lastApptEndMin: Int?,
    isFuture: Boolean,
  ): PlanCalendarItem {
    val startMin: Int?
    val endMin: Int?
    val allDay: Boolean
    val timeText: String
    when {
      habit.cue == HabitCue.TIME && habit.startMinuteOfDay != null -> {
        startMin = habit.startMinuteOfDay
        endMin = (startMin + HABIT_DURATION_MIN).coerceAtMost(1440)
        allDay = false
        timeText = formatMinuteOfDay(startMin)
      }
      habit.cue == HabitCue.AFTER_APPOINTMENT && lastApptEndMin != null && lastApptEndMin < 1440 -> {
        startMin = lastApptEndMin
        endMin = (startMin + HABIT_DURATION_MIN).coerceAtMost(1440)
        allDay = false
        timeText = AFTER_APPOINTMENT_LABEL
      }
      else -> {
        startMin = null
        endMin = null
        allDay = true
        timeText = ALL_DAY
      }
    }
    return PlanCalendarItem(
      id = "habit-${habit.minimumId}-$day",
      kind = PlanItemKind.HABIT,
      title = habit.title,
      timeText = timeText,
      tone = PlanItemTone.NORMAL,
      startMinuteOfDay = startMin,
      endMinuteOfDay = endMin,
      allDay = allDay,
      habitId = habit.minimumId,
      habitDone = habit.doneToday,
      habitSub = habitSubLine(habit, isFuture),
      habitStreakText = habitStreakLine(habit),
    )
  }

  private fun habitSubLine(habit: HabitOfDay, isFuture: Boolean): String {
    val parts = buildList {
      if (habit.resting) add("พัก")
      habit.areaName.trim().takeIf { it.isNotEmpty() }?.let(::add)
      habit.anchor?.trim()?.takeIf { it.isNotEmpty() }?.let { anchor ->
        add(if (anchor.startsWith("หลัง")) anchor else "หลัง$anchor")
      }
      // which of the 21 a coming day will be depends on the days before it
      add(if (habit.training && isFuture) "ช่วง ${HabitDay.TRAINING_DAYS} วันแรก" else habit.progressText)
    }
    return parts.joinToString(" · ")
  }

  private fun habitStreakLine(habit: HabitOfDay): String? = when {
    habit.streak <= 0 -> null
    habit.streakUnit == StreakUnit.DAYS -> "ติดกัน ${habit.streak} วัน"
    else -> "ครบ ${habit.streak} สัปดาห์"
  }

  private fun formatMinuteOfDay(minute: Int): String =
    "${(minute / 60).toString().padStart(2, '0')}:${(minute % 60).toString().padStart(2, '0')}"

  private fun countsOf(items: List<PlanCalendarItem>): PlanWeekCounts {
    val counted = items.filter { it.kind != PlanItemKind.HABIT }
    return PlanWeekCounts(
      urgent = counted.count { it.tone == PlanItemTone.URGENT },
      important = counted.count { it.tone == PlanItemTone.IMPORTANT },
      normal = counted.count { it.tone == PlanItemTone.NORMAL },
      offered = counted.count { it.tone == PlanItemTone.OFFERED },
    )
  }

  private fun appointmentTone(
    eventId: Long?,
    importanceByKey: Map<String, AppointmentImportance>,
  ): PlanItemTone = when (eventId?.let { importanceByKey[it.toString()] }) {
    AppointmentImportance.URGENT -> PlanItemTone.URGENT
    AppointmentImportance.IMPORTANT -> PlanItemTone.IMPORTANT
    AppointmentImportance.NORMAL, null -> PlanItemTone.NORMAL
  }

  private fun appointment(
    id: String,
    title: String,
    timeText: String,
    tone: PlanItemTone = PlanItemTone.NORMAL,
    startMinuteOfDay: Int? = null,
    endMinuteOfDay: Int? = null,
    colorArgb: Int? = null,
    eventId: Long? = null,
    beginUtcMs: Long? = null,
    endUtcMs: Long? = null,
    location: String? = null,
    allDay: Boolean = false,
  ) = PlanCalendarItem(
    id = id,
    kind = PlanItemKind.APPOINTMENT,
    title = title,
    timeText = timeText,
    tone = tone,
    startMinuteOfDay = startMinuteOfDay,
    endMinuteOfDay = endMinuteOfDay,
    colorArgb = colorArgb,
    eventId = eventId,
    beginUtcMs = beginUtcMs,
    endUtcMs = endUtcMs,
    location = location,
    allDay = allDay,
  )

  private fun cleanLocation(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

  private fun minuteBounds(startUtcMs: Long, endUtcMs: Long?): Pair<Int, Int> {
    val startMin = ((startUtcMs + tzOffsetMinutes * MIN_MS).mod(DAY_MS) / MIN_MS).toInt()
    val durationMs = if (endUtcMs != null && endUtcMs > startUtcMs) endUtcMs - startUtcMs else -1L
    val durationMin = if (durationMs in 1L..DAY_MS) (durationMs / MIN_MS).toInt().coerceAtLeast(15) else 60
    val endMin = (startMin + durationMin).coerceAtMost(1440)
    return startMin to endMin
  }

  /** The local days a row is drawn on. All-day rows are stored as UTC midnights, end exclusive, and cover each of their days. */
  private fun daysOf(row: CalendarRowInput): List<String> {
    if (!row.allDay) return listOf(MemoryFormat.dayOf(row.beginUtcMs + tzOffsetMinutes * MIN_MS))
    val count = ((row.endUtcMs - row.beginUtcMs) / DAY_MS).coerceIn(1, MAX_ALL_DAY_DAYS)
    return (0 until count).map { MemoryFormat.dayOf(row.beginUtcMs + it * DAY_MS) }
  }

  private fun dayStartUtc(day: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } - tzOffsetMinutes * MIN_MS

  private fun hhmm(utcMs: Long): String =
    MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)

  companion object {
    private const val DAYS_IN_WEEK = 7
    private const val MAX_ALL_DAY_DAYS = 366L
    private const val ALL_DAY = "ทั้งวัน"
    private const val AFTER_APPOINTMENT_LABEL = "หลังนัดสุดท้าย"
    private const val HABIT_DURATION_MIN = 30
    private const val MIN_MS = 60_000L
    private const val DAY_MS = 86_400_000L

    private val THAI_MONTHS = listOf(
      "มกราคม", "กุมภาพันธ์", "มีนาคม", "เมษายน", "พฤษภาคม", "มิถุนายน",
      "กรกฎาคม", "สิงหาคม", "กันยายน", "ตุลาคม", "พฤศจิกายน", "ธันวาคม",
    )

    private fun formatDay(year: Int, month: Int, day: Int): String =
      "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"

    private fun epochDayOf(day: String): Long =
      requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" }.floorDiv(DAY_MS)

    // 1970-01-01 (epochDay 0) was Thursday: (epochDay + 3) mod 7 gives 0 for Monday..6 for Sunday.
    private fun mondayEpochDay(epochDay: Long): Long =
      epochDay - (epochDay + 3).mod(7L)

    fun weekOffsetForDay(nowUtcMs: Long, tzOffsetMinutes: Int, day: String): Int {
      val today = MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
      val todayMonday = mondayEpochDay(epochDayOf(today))
      val targetMonday = mondayEpochDay(epochDayOf(day))
      return ((targetMonday - todayMonday) / DAYS_IN_WEEK).toInt()
    }

    fun monthOffsetForDay(nowUtcMs: Long, tzOffsetMinutes: Int, day: String): Int {
      val today = MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
      val todayYear = today.substring(0, 4).toInt()
      val todayMonth = today.substring(5, 7).toInt()
      val dayYear = day.substring(0, 4).toInt()
      val dayMonth = day.substring(5, 7).toInt()
      return (dayYear * 12 + (dayMonth - 1)) - (todayYear * 12 + (todayMonth - 1))
    }
  }
}
