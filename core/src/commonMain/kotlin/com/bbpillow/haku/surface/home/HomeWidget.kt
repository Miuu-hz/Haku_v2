package com.bbpillow.haku.surface.home

/** What capture is doing right now, for the widget's status line (P3.5). */
enum class CaptureStatus { OFF, MOVING, STAYING }

/** The home-screen widget's text (P3.5). [body]/[status] null = that row is hidden. */
data class HomeWidgetOutput(val title: String, val body: String?, val status: String?)

object HomeWidget {
  const val BARE_TITLE = "Haku"
  const val LOCKED_LINE = "ล็อกแอปอยู่ เนื้อหาซ่อนไว้"
  const val CAPTURING = "กำลังบันทึกการเดินทาง"
  const val NO_APPOINTMENT_TITLE = "วันนี้ยังไม่มีนัด"

  /**
   * The widget sits outside the app lock (D11): with the lock on (and "show when locked" off) it shows no diary text and
   * no status, only "Haku", [LOCKED_LINE] and the quick-note button. [brief] null (not onboarded, or the load failed)
   * gives the bare widget. [hour] is the local hour, for "เช้านี้ / บ่ายนี้ / เย็นนี้".
   */
  fun content(
    brief: HomeBriefUiState?,
    lockEnabled: Boolean,
    status: CaptureStatus,
    hour: Int = 12,
    showWhenLocked: Boolean = false,
  ): HomeWidgetOutput {
    if (lockEnabled && !showWhenLocked) return HomeWidgetOutput(BARE_TITLE, LOCKED_LINE, null)
    if (brief == null) return HomeWidgetOutput(BARE_TITLE, null, null)
    val rows = brief.appointments
    val count = rows?.let { it.rows.size + it.moreCount } ?: 0
    val title = if (count == 0) NO_APPOINTMENT_TITLE else "${partOfDay(hour)}มี $count นัด"
    val next = rows?.rows?.firstOrNull { it.isNext }?.let { "นัดถัดไป ${it.timeText} ${it.title}" }
    // the stats are of the story day: only "yesterday" when the brief looks back (morning, or before dawn)
    val lookedBack = brief.period == BriefPeriod.MORNING || hour < HomeBriefPresenter.MORNING_START_HOUR
    val away = brief.stats?.takeIf { lookedBack && it.placeCount > 0 }?.let { "เมื่อวานออกนอกบ้าน ${it.placeCount} แห่ง" }
    val body = listOfNotNull(next, away).joinToString(" · ").ifEmpty { null }
    return HomeWidgetOutput(title, body, statusText(status))
  }

  /** null = capture is off, nothing to say. */
  fun statusText(status: CaptureStatus): String? = if (status == CaptureStatus.OFF) null else CAPTURING

  fun partOfDay(hour: Int): String = when (hour) {
    in HomeBriefPresenter.MORNING_START_HOUR until HomeBriefPresenter.MIDDAY_START_HOUR -> "เช้านี้"
    in HomeBriefPresenter.MIDDAY_START_HOUR until HomeBriefPresenter.EVENING_START_HOUR -> "บ่ายนี้"
    in HomeBriefPresenter.EVENING_START_HOUR until NIGHT_START_HOUR -> "เย็นนี้"
    else -> "วันนี้"
  }

  private const val NIGHT_START_HOUR = 22
}
