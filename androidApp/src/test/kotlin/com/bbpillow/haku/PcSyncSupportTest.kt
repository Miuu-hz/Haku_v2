package com.bbpillow.haku

import com.bbpillow.haku.network.external.A2aTaskErrorOutput
import com.bbpillow.haku.network.external.A2aTaskRpcOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PcSyncSupportTest {
  private fun error(code: String) = A2aTaskRpcOutput.Error(A2aTaskErrorOutput(code = code, message = "x"))

  @Test fun onlyARefusedRequestMeansAnOldDesktop() {
    assertEquals(true, pcSyncSupport(A2aTaskRpcOutput.Sections(emptyList(), more = false)))
    assertEquals(false, pcSyncSupport(error("bad_request")))
    assertNull(pcSyncSupport(error("offline")))
    assertNull(pcSyncSupport(null))
  }
}
