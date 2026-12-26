package com.bbpillow.haku

import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.platform.network.onEachReconnect
import com.bbpillow.haku.surface.settings.PcLinkConnStatus.CONNECTED
import com.bbpillow.haku.surface.settings.PcLinkConnStatus.WAITING_NETWORK
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

class PcResultNoticeTest {
  private fun reconnects(vararg status: com.bbpillow.haku.surface.settings.PcLinkConnStatus): Int {
    var n = 0
    runBlocking { onEachReconnect(flowOf(*status)) { n++ } }
    return n
  }

  @Test fun repeatedConnectedCountsOnce() {
    assertEquals(1, reconnects(CONNECTED, CONNECTED, CONNECTED))
    assertEquals(2, reconnects(CONNECTED, WAITING_NETWORK, CONNECTED, CONNECTED))
  }

  private fun round(alive: Boolean = true, block: (MutableSet<Pair<Long, Long>>) -> Unit): List<Pair<Long, Long>> {
    val shown = mutableListOf<Pair<Long, Long>>()
    runCatching { pcNoticeRound({ alive }, { s, t -> shown += s to t }, block) }
    return shown
  }

  @Test fun fiveResultsOfOneTopicGiveOneNotice() {
    assertEquals(listOf(1L to 10L), round { due -> repeat(5) { due += 1L to 10L } })
  }

  @Test fun aFailureHalfWayStillTellsWhatWasSaved() {
    assertEquals(listOf(1L to 10L), round { due -> due += 1L to 10L; error("link lost") })
    assertTrue(round(alive = false) { due -> due += 1L to 10L }.isEmpty())
  }

  @Test fun aTaskTheOwnerStoppedIsNotTold() {
    assertFalse(pcResultNotifiable(A2aTaskState.STOPPED))
    assertTrue(pcResultNotifiable(A2aTaskState.DONE))
    assertTrue(pcResultNotifiable(A2aTaskState.FAILED))
  }

  @Test fun onlyTheTopicOnScreenIsSeen() {
    assertTrue(pcResultSeen(1L, 1L to 10L, 1L, 10L))
    assertFalse(pcResultSeen(1L, 1L to 10L, 1L, 20L)) // A open, B ends
    assertFalse(pcResultSeen(null, 1L to 10L, 1L, 10L)) // folded on A, A ends
    assertTrue(pcResultSeen(5L, null, 5L, 0L)) // page-pinned sheet
  }
}
