package com.bbpillow.haku.thinking.prep

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.bbpillow.haku.action.PendingOfferStore
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.memory.ForgetEverything
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.surface.settings.BriefKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class NotificationCueAndMetricsStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun cueStoreDeletesSurfacedIdsPurgesExpiredAndCapsAtFifty() {
    val db = openDb()
    val store = NotificationCueStore(db)

    // Add 55 cues -> only 50 newest remain
    for (i in 1..55) {
      store.put(
        NotificationCueRecord(
          id = "cue-$i",
          packageName = "jp.naver.line.android",
          appName = "LINE",
          senderLabel = "Sender $i",
          actionSummary = "ส่งงาน $i",
          dueDay = null,
          capturedUtcMs = 2_000L + i,
          expiresUtcMs = if (i <= 10) 2_500L else 10_000L,
        ),
      )
    }
    assertNull(store.find("cue-5")) // evicted by MAX_KEPT = 50
    assertNotNull(store.find("cue-6"))
    assertEquals(50, store.recent(nowUtcMs = 2_200L).size)

    // purgeExpired deletes all cues with expires_ms <= now
    val purged = store.purgeExpired(2_500L)
    assertEquals(5, purged) // cue-6..cue-10
    assertNull(store.find("cue-10"))
    assertEquals(45, store.recent(nowUtcMs = 2_500L).size)

    // deleteByIds removes surfaced cues immediately
    store.deleteByIds(listOf("cue-54", "cue-55"))
    assertNull(store.find("cue-54"))
    assertNull(store.find("cue-55"))
    assertEquals(43, store.recent(nowUtcMs = 2_500L).size)

    store.clear()
    assertNull(store.find("cue-11"))
    assertTrue(store.recent(0L).isEmpty())
  }

  @Test fun legacyTableWithSurfacedColumnWorksCleanly() {
    val db = openDb()
    db.execSQL(
      "CREATE TABLE notification_cues(" +
        "id TEXT PRIMARY KEY, package_name TEXT NOT NULL, app_name TEXT NOT NULL, " +
        "sender_label TEXT NOT NULL, action_summary TEXT NOT NULL, due_day TEXT, " +
        "captured_ms INTEGER NOT NULL, expires_ms INTEGER NOT NULL, surfaced INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL(
      "INSERT INTO notification_cues(id, package_name, app_name, sender_label, action_summary, due_day, captured_ms, expires_ms, surfaced) " +
        "VALUES('old', 'jp.naver.line.android', 'LINE', 'A', 'ส่งเอกสาร', NULL, 1000, 2000, 1)",
    )

    val store = NotificationCueStore(db)
    assertNotNull(store.find("old"))
    store.put(NotificationCueRecord("new", "com.google.android.gm", "Gmail", "B", "Review", null, 3000L, 9000L))
    assertEquals(1, store.purgeExpired(2000L))
    assertNull(store.find("old"))
    assertNotNull(store.find("new"))
  }

  @Test fun metricsStoreCountsPerKindAndMetricAndClears() {
    val store = BriefMetricsStore(openDb())
    assertEquals(0L, store.count(BriefKind.AFTERNOON, BriefMetric.POSTED))

    store.increment(BriefKind.AFTERNOON, BriefMetric.GENERATED)
    store.increment(BriefKind.AFTERNOON, BriefMetric.POSTED)
    store.increment(BriefKind.AFTERNOON, BriefMetric.POSTED)
    store.increment(BriefKind.MORNING, BriefMetric.SUPPRESSED)

    assertEquals(1L, store.count(BriefKind.AFTERNOON, BriefMetric.GENERATED))
    assertEquals(2L, store.count(BriefKind.AFTERNOON, BriefMetric.POSTED))
    assertEquals(0L, store.count(BriefKind.AFTERNOON, BriefMetric.OPENED))
    assertEquals(
      mapOf(
        BriefMetric.GENERATED to 1L,
        BriefMetric.POSTED to 2L,
        BriefMetric.SUPPRESSED to 0L,
        BriefMetric.OPENED to 0L,
        BriefMetric.DISMISSED to 0L,
      ),
      store.counts(BriefKind.AFTERNOON),
    )
    assertEquals(1L, store.count(BriefKind.MORNING, BriefMetric.SUPPRESSED))

    store.clear()
    assertEquals(0L, store.count(BriefKind.AFTERNOON, BriefMetric.POSTED))
    assertEquals(0L, store.count(BriefKind.MORNING, BriefMetric.SUPPRESSED))
  }

  @Test fun forgetEverythingClearsCuesMetricsAndAfternoonInviteDismissed() {
    val db = openDb()
    val fs = FakeFileSystem()
    val cues = NotificationCueStore(db)
    val metrics = BriefMetricsStore(db)
    val profileStore = ProfileStore(fs, "/profile.txt".toPath())
    profileStore.save(ProfileRecord(onboarded = true, afternoonInviteDismissed = true))

    cues.put(
      NotificationCueRecord("c1", "jp.naver.line.android", "LINE", "A", "ส่งเอกสาร", null, 1000L, 9000L),
    )
    metrics.increment(BriefKind.AFTERNOON, BriefMetric.POSTED)

    val forget = ForgetEverything(
      events = CaptureEventStore(db),
      places = PlaceStore(db),
      ledger = DiaryLedgerStore(db),
      summaries = com.bbpillow.haku.thinking.summary.EveningSummaryStore(fs, "/sum".toPath()),
      memory = MemoryStore(fs, "/mem".toPath()),
      profile = profileStore,
      connections = ConnectionStore(db),
      offers = PendingOfferStore(db),
      chats = ChatHistoryStore(db),
      notificationCues = cues,
      briefMetrics = metrics,
    )
    forget.run()

    assertNull(cues.find("c1"))
    assertEquals(0L, metrics.count(BriefKind.AFTERNOON, BriefMetric.POSTED))
    assertFalse(profileStore.load().afternoonInviteDismissed)
  }
}
