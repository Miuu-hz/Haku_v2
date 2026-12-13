package com.bbpillow.haku.platform.network

import com.bbpillow.haku.network.external.ExternalAccess
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalGrantRecord
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.network.external.ExternalNoteRecord
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.network.external.PcConnectConfig
import com.bbpillow.haku.network.external.PcLinkRecord
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class PcConnectControllerTest {
  private val sampleLink = PcLinkRecord(
    pairId = "0102030405060708090a0b0c0d0e0f10",
    desktopId = "desktop-test-01",
    desktopName = "Test Desktop",
    mailbox = "AAAAAAAAAAAAAAAAAAAAAA",
    rootKeyBase64Url = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
    createdEpochMs = 1_000L,
  )

  @Test
  fun ensureExternalRecordsCreatesMissingReenablesRevokedAndPreservesActiveCreatedEpoch() {
    val repo = FakeRepo()

    // 1) Creates missing project + connection
    PcConnectController.ensureExternalRecords(repo, nowMs = 10_000L)
    val createdProj = repo.project(PcConnectConfig.PROJECT_ID)
    val createdConn = repo.connection(PcConnectConfig.CONNECTION_ID)
    assertNotNull(createdProj)
    assertEquals(ExternalAccess.READ_PROPOSE, createdProj.access)
    assertEquals(setOf(ExternalProjectRecord.ALL_UNLOCKED), createdProj.categories)
    assertNotNull(createdConn)
    assertFalse(createdConn.revoked)
    assertEquals(10_000L, createdConn.createdEpochMs)
    assertEquals(setOf(PcConnectConfig.PROJECT_ID), createdConn.projectIds)

    // 2) Preserves existing createdEpochMs when active and non-revoked
    PcConnectController.ensureExternalRecords(repo, nowMs = 20_000L)
    val preservedConn = repo.connection(PcConnectConfig.CONNECTION_ID)
    assertNotNull(preservedConn)
    assertFalse(preservedConn.revoked)
    assertEquals(10_000L, preservedConn.createdEpochMs)

    // 3) Re-enables revoked connection with updated createdEpochMs
    repo.revokeConnection(PcConnectConfig.CONNECTION_ID)
    assertTrue(repo.connection(PcConnectConfig.CONNECTION_ID)!!.revoked)
    PcConnectController.ensureExternalRecords(repo, nowMs = 30_000L)
    val reenabledConn = repo.connection(PcConnectConfig.CONNECTION_ID)
    assertNotNull(reenabledConn)
    assertFalse(reenabledConn.revoked)
    assertEquals(30_000L, reenabledConn.createdEpochMs)
  }

  @Test
  fun readFailurePreservesEnabledPrefAndSetsRetryableErrorWhileUnpairedNullClearsEnabledPref() = runBlocking {
    // Failed read on autoConnectIfEnabled(), refreshState(), and start() must NOT clear enabled pref
    var nextRead: LinkReadResult = LinkReadResult.Failed
    val h1 = TestHarness(
      initialEnabled = true,
      initialState = PcConnectServerState(
        enabled = true,
        status = PcLinkConnStatus.CONNECTING,
        pairedDesktopName = sampleLink.desktopName,
      ),
      readLink = { nextRead },
    )

    h1.coordinator.autoConnectIfEnabled()
    assertTrue(h1.enabledPref, "Failed read on autoConnect must keep enabled pref")
    assertFalse(h1.acceptingCalls)
    assertEquals(PcLinkConnStatus.OFF, h1.state.value.status)
    assertEquals(PcConnectController.READ_FAILED_ERROR, h1.state.value.error)
    assertEquals(0, h1.startServiceCalls)

    h1.coordinator.refreshState()
    assertTrue(h1.enabledPref, "Failed read on refreshState must keep enabled pref")
    assertEquals(PcConnectController.READ_FAILED_ERROR, h1.state.value.error)

    h1.coordinator.start()
    assertTrue(h1.enabledPref, "Failed read on start must keep enabled pref")
    assertFalse(h1.acceptingCalls)
    assertEquals(PcConnectController.READ_FAILED_ERROR, h1.state.value.error)
    assertEquals(0, h1.startServiceCalls)

    // True unpaired state LinkReadResult.Ok(null) MUST clear enabled pref and paired fields
    nextRead = LinkReadResult.Ok(null)
    h1.coordinator.autoConnectIfEnabled()
    assertFalse(h1.enabledPref, "Ok(null) must clear enabled pref")
    assertFalse(h1.acceptingCalls)
    assertFalse(h1.state.value.enabled)
    assertNull(h1.state.value.pairedDesktopName)
  }

  @Test
  fun startSuspendedInReadLinkAbortsCleanlyWhenStopOrUnpairOccurs() = runBlocking {
    // Case 1: stop() called while start() is suspended inside readLink()
    val readEntered1 = CompletableDeferred<Unit>()
    val releaseRead1 = CompletableDeferred<Unit>()
    val hStop = TestHarness(
      initialEnabled = false,
      readLink = {
        readEntered1.complete(Unit)
        releaseRead1.await()
        LinkReadResult.Ok(sampleLink)
      },
    )

    val startJob1 = launch(Dispatchers.Default) {
      hStop.coordinator.start()
    }
    readEntered1.await()

    hStop.coordinator.beginStop(stopServiceNow = true)
    val stopCleanupJob = launch(Dispatchers.Default) {
      hStop.coordinator.finishStop()
    }
    releaseRead1.complete(Unit)

    startJob1.join()
    stopCleanupJob.join()

    assertFalse(hStop.enabledPref, "stopped start() must not re-enable enabled pref")
    assertFalse(hStop.acceptingCalls, "stopped start() must not set acceptingCalls = true")
    assertEquals(0, hStop.startServiceCalls, "stopped start() must not call startService")
    assertEquals(1, hStop.stopServiceCalls)
    assertEquals(1, hStop.clearGrantsCalls)
    assertFalse(hStop.state.value.enabled)
    assertEquals(PcLinkConnStatus.OFF, hStop.state.value.status)

    // Case 2: unpair() called while start() is suspended inside readLink()
    val readEntered2 = CompletableDeferred<Unit>()
    val releaseRead2 = CompletableDeferred<Unit>()
    val hUnpair = TestHarness(
      initialEnabled = false,
      readLink = {
        readEntered2.complete(Unit)
        releaseRead2.await()
        LinkReadResult.Ok(sampleLink)
      },
    )

    val startJob2 = launch(Dispatchers.Default) {
      hUnpair.coordinator.start()
    }
    readEntered2.await()

    hUnpair.coordinator.beginUnpair()
    val unpairCleanupJob = launch(Dispatchers.Default) {
      hUnpair.coordinator.finishUnpair()
    }
    releaseRead2.complete(Unit)

    startJob2.join()
    unpairCleanupJob.join()

    assertFalse(hUnpair.enabledPref, "unpaired start() must not re-enable enabled pref")
    assertFalse(hUnpair.acceptingCalls, "unpaired start() must not set acceptingCalls = true")
    assertEquals(0, hUnpair.startServiceCalls, "unpaired start() must not call startService")
    assertEquals(1, hUnpair.stopServiceCalls)
    assertEquals(1, hUnpair.deletePairingCalls)
    assertNull(hUnpair.state.value.pairedDesktopName)
    assertFalse(hUnpair.state.value.enabled)

    // Case 3: unpair() mid-confirmPairing aborts activation
    val hConfirm = TestHarness(initialEnabled = false, readLink = { LinkReadResult.Ok(sampleLink) })
    val genBeforeConfirm = hConfirm.coordinator.currentGen()
    hConfirm.coordinator.beginUnpair()
    val activated = hConfirm.coordinator.activateConfirmedPairing(genBeforeConfirm, sampleLink)
    assertFalse(activated)
    assertEquals(0, hConfirm.savePairingCalls)
    assertFalse(hConfirm.enabledPref)
    assertFalse(hConfirm.acceptingCalls)
    assertEquals(0, hConfirm.startServiceCalls)
  }

  @Test
  fun unpairCallsStopServiceUnconditionallyEvenWhenServiceRunningIsFalse() = runBlocking {
    val harness = TestHarness(
      initialEnabled = true,
      serviceRunning = false,
      initialState = PcConnectServerState(
        enabled = true,
        status = PcLinkConnStatus.CONNECTING,
        pairedDesktopName = sampleLink.desktopName,
      ),
      readLink = { LinkReadResult.Ok(sampleLink) },
    )

    harness.coordinator.beginUnpair()
    harness.coordinator.finishUnpair()

    assertEquals(1, harness.stopServiceCalls, "unpair() must stopService unconditionally")
    assertEquals(1, harness.deletePairingCalls)
    assertEquals(1, harness.notifyDataCalls)
    assertFalse(harness.enabledPref)
    assertFalse(harness.acceptingCalls)
    assertFalse(harness.state.value.enabled)
    assertEquals(PcLinkConnStatus.OFF, harness.state.value.status)
    assertNull(harness.state.value.pairedDesktopName)
  }

  private class TestHarness(
    initialEnabled: Boolean,
    var serviceRunning: Boolean = false,
    var networkReady: Boolean = true,
    initialState: PcConnectServerState = PcConnectServerState(enabled = initialEnabled),
    readLink: suspend () -> LinkReadResult,
  ) {
    var enabledPref = initialEnabled
    var acceptingCalls = false
    var startServiceCalls = 0
    var stopServiceCalls = 0
    var ensureRecordsCalls = 0
    var savePairingCalls = 0
    var deletePairingCalls = 0
    var clearGrantsCalls = 0
    var notifyDataCalls = 0
    val state = MutableStateFlow(initialState)

    val coordinator = PcConnectTransitionCoordinator(
      readLink = readLink,
      getEnabledPref = { enabledPref },
      setEnabledPref = { enabledPref = it },
      setAcceptingCalls = { acceptingCalls = it },
      isServiceRunning = { serviceRunning },
      isNetworkReady = { networkReady },
      ensureRecords = { ensureRecordsCalls++ },
      saveAndEnsurePairing = { _, _ ->
        savePairingCalls++
        true
      },
      deletePairingAndRevoke = { deletePairingCalls++ },
      clearGrantsAndContinuations = { clearGrantsCalls++ },
      startService = { startServiceCalls++ },
      stopService = { stopServiceCalls++ },
      notifyExternalDataChanged = { notifyDataCalls++ },
      updateState = { transform -> state.update(transform) },
      nowMs = { 5_000L },
    )
  }

  private class FakeRepo : ExternalMemoryRepository {
    private val projectsMap = LinkedHashMap<String, ExternalProjectRecord>()
    private val connectionsMap = LinkedHashMap<String, ExternalConnectionRecord>()
    private var linkRecord: PcLinkRecord? = null

    override fun putProject(record: ExternalProjectRecord) {
      projectsMap[record.id] = record
    }

    override fun project(id: String): ExternalProjectRecord? = projectsMap[id]
    override fun projects(): List<ExternalProjectRecord> = projectsMap.values.toList()
    override fun deleteProject(id: String) {
      projectsMap.remove(id)
    }

    override fun putConnection(record: ExternalConnectionRecord) {
      connectionsMap[record.id] = record
    }

    override fun connection(id: String): ExternalConnectionRecord? = connectionsMap[id]
    override fun connections(): List<ExternalConnectionRecord> = connectionsMap.values.toList()
    override fun revokeConnection(id: String) {
      connectionsMap[id]?.let { connectionsMap[id] = it.copy(revoked = true) }
    }

    override fun putGrant(record: ExternalGrantRecord) = Unit
    override fun activeGrant(connectionId: String, projectId: String, nowMs: Long, scope: String): ExternalGrantRecord? = null
    override fun consumeOnceGrant(connectionId: String, projectId: String, scope: String) = Unit
    override fun pcLink(): PcLinkRecord? = linkRecord
    override fun putPcLink(record: PcLinkRecord) {
      linkRecord = record
    }

    override fun deletePcLink() {
      linkRecord = null
    }

    override fun addConsentRequest(record: ExternalConsentRequestRecord) = Unit
    override fun consentRequests(): List<ExternalConsentRequestRecord> = emptyList()
    override fun removeConsentRequest(id: String) = Unit
    override fun appendLog(record: ExternalAccessLogRecord) = Unit
    override fun log(limit: Int): List<ExternalAccessLogRecord> = emptyList()
    override fun addNote(record: ExternalNoteRecord) = Unit
    override fun notes(): List<ExternalNoteRecord> = emptyList()
    override fun deleteNote(id: String) = Unit
    override fun clear() {
      projectsMap.clear()
      connectionsMap.clear()
      linkRecord = null
    }
  }
}
