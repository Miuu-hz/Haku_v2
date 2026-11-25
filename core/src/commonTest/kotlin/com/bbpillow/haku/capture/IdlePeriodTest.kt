package com.bbpillow.haku.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class InMemoryCaptureEvents : CaptureEventRepository {
  private val rows = linkedMapOf<String, CaptureEvent>()

  override fun append(event: CaptureEvent): Boolean =
    if (event.id in rows) false else { rows[event.id] = event; true }

  override fun appendAll(events: List<CaptureEvent>): Int = events.count(::append)

  override fun query(input: CaptureQueryInput): List<CaptureEvent> =
    rows.values
      .filter { it.timeUtcMs >= input.fromUtcMs && it.timeUtcMs < input.toUtcMs }
      .sortedWith(compareBy({ it.timeUtcMs }, { it.id }))

  override fun count(): Int = rows.size

  override fun delete(id: String): Boolean = rows.remove(id) != null

  override fun replaceCalendar(fromUtcMs: Long, toUtcMs: Long, events: List<CaptureEvent>): Int = 0

  override fun forgetAll(): Int = rows.size.also { rows.clear() }
}

class IdlePeriodTest {
  private val min = 60_000L

  @Test fun idleEmittedOnlyWhenUntouchedExceedsThreshold() {
    val events = InMemoryCaptureEvents()
    val recorder = CaptureRecorder(events)

    // 29 min untouched: unlock only, no idle span.
    recorder.recordScreenOff(0L)
    assertFalse(recorder.recordUnlock(29 * min))
    val shortSignals = events.query(CaptureQueryInput(0L, 100 * min))
      .map { (it.source as CaptureSource.DeviceSignal).signal }
    assertEquals(listOf(DeviceSignalKind.UNLOCK), shortSignals)

    // 30 min untouched: emits IDLE_START at screen-off and IDLE_END at unlock.
    val offAt = 40 * min
    val unlockAt = 70 * min
    recorder.recordScreenOff(offAt)
    assertTrue(recorder.recordUnlock(unlockAt))
    val stored = events.query(CaptureQueryInput(0L, 100 * min))
    val idleEvents = stored.filter {
      val s = (it.source as CaptureSource.DeviceSignal).signal
      s == DeviceSignalKind.IDLE_START || s == DeviceSignalKind.IDLE_END
    }
    assertEquals(
      listOf(
        offAt to DeviceSignalKind.IDLE_START,
        unlockAt to DeviceSignalKind.IDLE_END,
      ),
      idleEvents.map { it.timeUtcMs to (it.source as CaptureSource.DeviceSignal).signal },
    )
  }

  @Test fun unlockWithoutScreenOffDoesNotEmitIdle() {
    val events = InMemoryCaptureEvents()
    val recorder = CaptureRecorder(events)
    assertFalse(recorder.recordUnlock(60 * min))
    assertEquals(
      listOf(DeviceSignalKind.UNLOCK),
      events.query(CaptureQueryInput(0L, 120 * min)).map { (it.source as CaptureSource.DeviceSignal).signal },
    )
  }

  @Test fun unlockInBetweenResetsPreviousScreenOff() {
    val events = InMemoryCaptureEvents()
    val recorder = CaptureRecorder(events)
    recorder.recordScreenOff(0L)
    assertFalse(recorder.recordUnlock(10 * min))
    assertFalse(recorder.recordUnlock(50 * min))
    val idles = events.query(CaptureQueryInput(0L, 100 * min)).filter {
      val s = (it.source as CaptureSource.DeviceSignal).signal
      s == DeviceSignalKind.IDLE_START || s == DeviceSignalKind.IDLE_END
    }
    assertTrue(idles.isEmpty())
  }

  @Test fun notificationOnTheLockScreenKeepsTheNightAsOneSpanAndUseWithoutALockEndsIt() {
    val events = InMemoryCaptureEvents()
    val recorder = CaptureRecorder(events)
    recorder.recordScreenOff(0L)
    recorder.recordScreenOff(470 * min) // a notification lit the lock screen for a moment
    assertTrue(recorder.recordUnlock(480 * min))

    recorder.recordScreenOff(500 * min)
    assertFalse(recorder.recordScreenInUse(501 * min)) // woke without a lock screen
    recorder.recordScreenOff(560 * min)
    assertFalse(recorder.recordUnlock(565 * min))

    // fingerprint: the keyguard is gone before the screen-on broadcast, the night still counts, once
    recorder.recordScreenOff(600 * min)
    assertTrue(recorder.recordScreenInUse(1080 * min))
    assertFalse(recorder.recordUnlock(1080 * min))
  }
}
