package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.language.ThaiDateFormat

data class TomorrowPrepOutput(
  val title: String,
  val body: String,
  val refs: List<PrepSourceRef>,
  val surfacedCueIds: List<String>,
)

/**
 * Deterministic template formatter for a [TomorrowPrepPlan] using Thai Buddhist Era headers and `[source]` citations.
 */
object TomorrowPrepComposer {
  const val EMPTY_BODY_TEXT = "ยังไม่มีนัดหรืองานค้างที่ต้องเตรียม"
  const val UNREADABLE_CALENDAR_NOTE = "(ยังไม่ได้อ่านปฏิทิน)"
  const val TOMORROW_CLEAR_NOTE = "พรุ่งนี้ยังไม่มีนัดหรืองานค้าง"

  fun compose(plan: TomorrowPrepPlan, style: DiaryStyle = DiaryStyle()): TomorrowPrepOutput {
    val header = ThaiDateFormat.dayHeader(plan.tomorrow)
    val title = "เตรียมงานพรุ่งนี้ · ${ThaiDateFormat.weekdayShortDate(plan.tomorrow)}"
    if (plan.isEmpty && plan.calendarReadable) {
      return TomorrowPrepOutput(
        title = title,
        body = style.particle.appendTo("$header $EMPTY_BODY_TEXT"),
        refs = emptyList(),
        surfacedCueIds = emptyList(),
      )
    }

    val hasOtherItems = plan.scheduleItems.isNotEmpty() || plan.priorityItems.isNotEmpty() ||
      plan.upcomingItems.isNotEmpty() || plan.nextWeekItems.isNotEmpty() || plan.freeSuggestions.isNotEmpty()
    val opener = style.particle.appendTo("เตรียมงานสำหรับ$header")
    val body = buildString {
      append(opener)
      if (!plan.calendarReadable) {
        append("\n\n").append(UNREADABLE_CALENDAR_NOTE)
      } else if (hasOtherItems && plan.scheduleItems.isEmpty() && plan.priorityItems.isEmpty() && plan.freeSuggestions.isEmpty()) {
        append("\n\n").append(TOMORROW_CLEAR_NOTE)
      }

      if (plan.scheduleItems.isNotEmpty()) {
        append("\n\nตารางพรุ่งนี้:")
        for (item in plan.scheduleItems) {
          val line = if (item.detail.isNotBlank()) "${item.detail} ${item.title}" else item.title
          append("\n- ").append(line).append(" [").append(item.ref.label).append(']')
        }
      }

      if (plan.priorityItems.isNotEmpty()) {
        append("\n\nเรื่องสำคัญที่ต้องดู:")
        for (item in plan.priorityItems) {
          val detail = if (item.detail.isNotBlank()) " (${item.detail})" else ""
          append("\n- ").append(item.title).append(detail).append(" [").append(item.ref.label).append(']')
        }
      }

      if (plan.upcomingItems.isNotEmpty()) {
        append("\n\nกำลังมา:")
        for (item in plan.upcomingItems) {
          val dayPrefix = item.day?.let { "${ThaiDateFormat.shortWeekday(it)} ${ThaiDateFormat.shortDate(it)} · " }.orEmpty()
          val detailAndTitle = if (item.detail.isNotBlank()) "${item.detail} ${item.title}" else item.title
          append("\n- ").append(dayPrefix).append(detailAndTitle).append(" [").append(item.ref.label).append(']')
        }
      }

      if (plan.nextWeekItems.isNotEmpty()) {
        val sectionHeader = when (plan.cadence) {
          PrepCadence.FRIDAY_FULL -> "สัปดาห์หน้า (วางแผนล่วงหน้า):"
          PrepCadence.SUNDAY_SHORT -> "สัปดาห์หน้าที่กำลังจะถึง:"
          PrepCadence.WEEKDAY_HIGHLIGHTS -> "งานสำคัญล่วงหน้า:"
        }
        append("\n\n").append(sectionHeader)
        for (item in plan.nextWeekItems) {
          val dayPrefix = item.day?.let { "${ThaiDateFormat.shortWeekday(it)} ${ThaiDateFormat.shortDate(it)} · " }.orEmpty()
          append("\n- ").append(dayPrefix).append(item.title).append(" [").append(item.ref.label).append(']')
        }
      }

      if (plan.freeSuggestions.isNotEmpty()) {
        append("\n\nช่วงว่าง:")
        for (item in plan.freeSuggestions) {
          append("\n- ").append(formatFreeSuggestionLine(item, plan.tomorrow))
        }
      }

      plan.tomorrowHabit?.let { habit ->
        append("\n\nนิสัยพรุ่งนี้: ").append(habit.title).append(" · ").append(habit.whenText)
      }

      if (plan.fridayHabitLines.isNotEmpty()) {
        append(if (plan.tomorrowHabit != null) "\n" else "\n\n")
        plan.fridayHabitLines.forEachIndexed { idx, h ->
          if (idx > 0) append('\n')
          append("${h.title} สัปดาห์นี้ ${h.weekHits} จาก ${h.perWeek}")
        }
      }
    }

    return TomorrowPrepOutput(
      title = title,
      body = body,
      refs = plan.allRefs,
      surfacedCueIds = plan.surfacedCueIds,
    )
  }

  private fun formatFreeSuggestionLine(item: PrepFreeSuggestion, tomorrow: String): String {
    val dayPrefix = if (item.day == tomorrow) {
      "พรุ่งนี้"
    } else {
      "${ThaiDateFormat.shortWeekday(item.day)} ${ThaiDateFormat.shortDate(item.day)} "
    }
    val freeSpan = "${formatMinute(item.freeStartMinute)}–${formatMinute(item.freeEndMinute)}"
    val blockSpan = "${formatMinute(item.suggestion.slot.startMinute)}–${formatMinute(item.suggestion.slot.endMinute)}"
    return "${dayPrefix}ว่าง $freeSpan · เสนอ ${item.suggestion.title} $blockSpan"
  }

  private fun formatMinute(minute: Int): String {
    val h = (minute / 60).toString().padStart(2, '0')
    val m = (minute % 60).toString().padStart(2, '0')
    return "$h:$m"
  }
}
