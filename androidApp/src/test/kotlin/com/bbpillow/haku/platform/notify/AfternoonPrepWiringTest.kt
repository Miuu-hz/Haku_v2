package com.bbpillow.haku.platform.notify

import com.bbpillow.haku.BriefDebugReceiver
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.capture.CalendarRowInput
import com.bbpillow.haku.capture.CaptureIds
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.settings.BriefKind
import com.bbpillow.haku.surface.settings.DailyBrief
import com.bbpillow.haku.thinking.prep.BriefMetric
import com.bbpillow.haku.thinking.prep.BriefMetricsRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AfternoonPrepWiringTest {
  @Test
  fun validChatSessionIdRejectsInvalidAndAcceptsPositiveIds() {
    assertEquals(ChatHistoryStore.PROACTIVE_PREP_SESSION_ID, MainActivity.validChatSessionId(ChatHistoryStore.PROACTIVE_PREP_SESSION_ID))
    assertEquals(42L, MainActivity.validChatSessionId(42L))
    assertNull(MainActivity.validChatSessionId(0L))
    assertNull(MainActivity.validChatSessionId(-1L))
    assertNull(MainActivity.validChatSessionId(-999L))
  }

  @Test
  fun briefDebugReceiverParsesAfternoonEveningAndDefaultsToMorning() {
    assertEquals(BriefKind.AFTERNOON, BriefDebugReceiver.parseKind("afternoon"))
    assertEquals(BriefKind.AFTERNOON, BriefDebugReceiver.parseKind("AFTERNOON"))
    assertEquals(BriefKind.EVENING, BriefDebugReceiver.parseKind("evening"))
    assertEquals(BriefKind.EVENING, BriefDebugReceiver.parseKind("EVENING"))
    assertEquals(BriefKind.MORNING, BriefDebugReceiver.parseKind("morning"))
    assertEquals(BriefKind.MORNING, BriefDebugReceiver.parseKind(null))
    assertEquals(BriefKind.MORNING, BriefDebugReceiver.parseKind("other"))
  }

  @Test
  fun briefNotifierUsesExactIdsAndPrivateAfternoonLockScreenText() {
    assertEquals(7300, BriefNotifier.notificationId(BriefKind.MORNING))
    assertEquals(7301, BriefNotifier.notificationId(BriefKind.EVENING))
    assertEquals(7302, BriefNotifier.notificationId(BriefKind.AFTERNOON))
    assertEquals(DailyBrief.AFTERNOON_PUBLIC_TEXT, BriefNotifier.publicText(BriefKind.AFTERNOON))
    assertEquals(DailyBrief.PUBLIC_TEXT, BriefNotifier.publicText(BriefKind.MORNING))
    assertEquals(DailyBrief.PUBLIC_TEXT, BriefNotifier.publicText(BriefKind.EVENING))
  }

  @Test
  fun briefWorkerLookaheadWindowAndCalendarMappingKeepAllDayAndDropCanceledDeclinedAndBlank() {
    val todayStart = 1_700_000_000_000L
    val (from, to) = BriefWorker.lookaheadWindowUtc(todayStart)
    assertEquals(todayStart + 86_400_000L, from)
    assertEquals(todayStart + 15L * 86_400_000L, to)

    val rows = listOf(
      CalendarRowInput(1L, from + 3_600_000L, from + 7_200_000L, "  ประชุมวางแผน  "),
      CalendarRowInput(2L, from, from + 86_400_000L, "วันหยุด", allDay = true),
      CalendarRowInput(3L, from + 3_600_000L, from + 7_200_000L, "ยกเลิก", canceled = true),
      CalendarRowInput(4L, from + 3_600_000L, from + 7_200_000L, "ไม่เข้า", declined = true),
      CalendarRowInput(5L, from + 3_600_000L, from + 7_200_000L, "   "),
      CalendarRowInput(6L, from + 3_600_000L, from + 7_200_000L, null),
    )

    val mapped = BriefWorker.mapLookaheadCalendar(rows)
    assertEquals(2, mapped.size)

    assertEquals(CaptureIds.calendar(1L, from + 3_600_000L), mapped[0].id)
    assertEquals("ประชุมวางแผน", mapped[0].title)
    assertEquals(from + 3_600_000L, mapped[0].startUtcMs)
    assertEquals(from + 7_200_000L, mapped[0].endUtcMs)
    assertFalse(mapped[0].allDay)

    assertEquals(CaptureIds.calendar(2L, from), mapped[1].id)
    assertEquals("วันหยุด", mapped[1].title)
    assertEquals(from, mapped[1].startUtcMs)
    assertEquals(from + 86_400_000L, mapped[1].endUtcMs)
    assertTrue(mapped[1].allDay)
  }

  @Test
  fun briefWorkerShouldSkipAfternoonRespectsPrefsDbGuardAndForce() {
    assertFalse(BriefWorker.shouldSkipAfternoon(postedDayInPrefs = null, dueDay = "2026-12-19", hasTurnToday = false, force = false))
    assertFalse(BriefWorker.shouldSkipAfternoon(postedDayInPrefs = "2026-12-18", dueDay = "2026-12-19", hasTurnToday = false, force = false))
    assertTrue(BriefWorker.shouldSkipAfternoon(postedDayInPrefs = "2026-12-19", dueDay = "2026-12-19", hasTurnToday = false, force = false))
    assertTrue(BriefWorker.shouldSkipAfternoon(postedDayInPrefs = null, dueDay = "2026-12-19", hasTurnToday = true, force = false))
    assertFalse(BriefWorker.shouldSkipAfternoon(postedDayInPrefs = "2026-12-19", dueDay = "2026-12-19", hasTurnToday = true, force = true))
  }

  @Test
  fun briefDismissReceiverParsesKindAndIncrementsDismissedMetric() {
    assertEquals(BriefKind.AFTERNOON, BriefDismissReceiver.parseKind("AFTERNOON"))
    assertEquals(BriefKind.MORNING, BriefDismissReceiver.parseKind("morning"))
    assertEquals(BriefKind.EVENING, BriefDismissReceiver.parseKind("Evening"))
    assertNull(BriefDismissReceiver.parseKind(null))
    assertNull(BriefDismissReceiver.parseKind("unknown"))

    // in-memory fake: bundled SQLite has no native lib in Android unit tests (the real store is tested in core jvmTest)
    val metrics = object : BriefMetricsRepository {
      val m = mutableMapOf<Pair<BriefKind, BriefMetric>, Long>()
      override fun increment(kind: BriefKind, metric: BriefMetric) { m[kind to metric] = (m[kind to metric] ?: 0L) + 1 }
      override fun count(kind: BriefKind, metric: BriefMetric) = m[kind to metric] ?: 0L
      override fun counts(kind: BriefKind) = BriefMetric.entries.associateWith { count(kind, it) }
      override fun clear() = m.clear()
    }
    BriefDismissReceiver.recordDismissed(metrics, BriefDismissReceiver.parseKind("AFTERNOON"))
    BriefDismissReceiver.recordDismissed(metrics, BriefDismissReceiver.parseKind("AFTERNOON"))
    BriefDismissReceiver.recordDismissed(metrics, BriefDismissReceiver.parseKind("unknown"))

    assertEquals(2L, metrics.count(BriefKind.AFTERNOON, BriefMetric.DISMISSED))
    assertEquals(0L, metrics.count(BriefKind.AFTERNOON, BriefMetric.OPENED))
    assertEquals(0L, metrics.count(BriefKind.MORNING, BriefMetric.DISMISSED))
  }
}
