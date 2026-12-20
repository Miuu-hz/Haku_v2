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
import com.bbpillow.haku.network.external.PcLinkSlot
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import com.bbpillow.haku.surface.settings.PendingPairingUi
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

  private val sampleGrant = ExternalGrantRecord(
    connectionId = PcConnectConfig.CONNECTION_ID,
    projectId = PcConnectConfig.PROJECT_ID,
    untilEpochMs = 3_605_000L,
    once = false,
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

    val stopGen = hStop.coordinator.beginStop(stopServiceNow = true)
    val stopCleanupJob = launch(Dispatchers.Default) {
      hStop.coordinator.finishStop(stopGen)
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

    val unpairGen = hUnpair.coordinator.beginUnpair()
    val unpairCleanupJob = launch(Dispatchers.Default) {
      hUnpair.coordinator.finishUnpair(unpairGen)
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

    val unpairGen = harness.coordinator.beginUnpair()
    harness.coordinator.finishUnpair(unpairGen)

    assertEquals(1, harness.stopServiceCalls, "unpair() must stopService unconditionally")
    assertEquals(1, harness.deletePairingCalls)
    assertEquals(1, harness.notifyDataCalls)
    assertFalse(harness.enabledPref)
    assertFalse(harness.acceptingCalls)
    assertFalse(harness.state.value.enabled)
    assertEquals(PcLinkConnStatus.OFF, harness.state.value.status)
    assertNull(harness.state.value.pairedDesktopName)
  }

  @Test
  fun shouldServiceRunRejectsStaleGenerationsAcrossStopAndRestart() = runBlocking {
    val harness = TestHarness(initialEnabled = false, readLink = { LinkReadResult.Ok(sampleLink) })
    assertFalse(harness.coordinator.shouldServiceRun(-1L))
    assertFalse(harness.coordinator.shouldServiceRun(0L))

    val gen1 = harness.coordinator.bumpGen()
    harness.coordinator.start(gen1)
    assertEquals(gen1, harness.lastStartGen)
    assertTrue(harness.coordinator.shouldServiceRun(gen1))
    assertTrue(harness.coordinator.shouldServiceRun(-1L))
    assertEquals(
      ServiceStartDecision.PROCEED,
      decideServiceStart(
        stopped = false,
        anyShouldRun = harness.coordinator.shouldServiceRun(-1L),
        genShouldRun = harness.coordinator.shouldServiceRun(gen1),
      ),
    )

    val stopGen = harness.coordinator.beginStop(stopServiceNow = true)
    assertEquals(stopGen, harness.lastStopGen)
    assertFalse(harness.coordinator.shouldServiceRun(gen1))
    assertFalse(harness.coordinator.shouldServiceRun(stopGen))
    assertFalse(harness.coordinator.shouldServiceRun(-1L))
    assertEquals(
      ServiceStartDecision.SHUTDOWN_AND_STOP,
      decideServiceStart(
        stopped = false,
        anyShouldRun = harness.coordinator.shouldServiceRun(-1L),
        genShouldRun = harness.coordinator.shouldServiceRun(gen1),
      ),
    )

    val gen3 = harness.coordinator.bumpGen()
    harness.coordinator.start(gen3)
    assertEquals(gen3, harness.lastStartGen)
    assertFalse(harness.coordinator.shouldServiceRun(gen1), "stale ACTION_START gen must be rejected")
    assertFalse(harness.coordinator.shouldServiceRun(stopGen), "stop gen must be rejected")
    assertTrue(harness.coordinator.shouldServiceRun(gen3), "active gen must run")
    assertTrue(harness.coordinator.shouldServiceRun(-1L), "untyped check stays true while active")
    assertEquals(
      ServiceStartDecision.SKIP_QUIETLY,
      decideServiceStart(
        stopped = false,
        anyShouldRun = harness.coordinator.shouldServiceRun(-1L),
        genShouldRun = harness.coordinator.shouldServiceRun(gen1),
      ),
      "stale start while newer gen is active must skip quietly without shutdownAndStop",
    )
    assertEquals(
      ServiceStartDecision.PROCEED,
      decideServiceStart(
        stopped = false,
        anyShouldRun = harness.coordinator.shouldServiceRun(-1L),
        genShouldRun = harness.coordinator.shouldServiceRun(gen3),
      ),
    )
    assertEquals(
      ServiceStartDecision.SKIP_QUIETLY,
      decideServiceStart(stopped = true, anyShouldRun = true, genShouldRun = true),
    )
    assertEquals(
      ServiceStartDecision.SHUTDOWN_AND_STOP,
      decideServiceStart(stopped = true, anyShouldRun = false, genShouldRun = false),
    )
  }

  @Test
  fun finishStopAfterNewerStartStillClearsGrants() = runBlocking {
    val harness = TestHarness(initialEnabled = true, readLink = { LinkReadResult.Ok(sampleLink) })
    harness.repo.putGrant(sampleGrant)
    assertEquals(1, harness.repo.grants().size)

    val stopGen = harness.coordinator.beginStop(stopServiceNow = true)
    harness.coordinator.start()
    harness.coordinator.finishStop(stopGen)

    assertTrue(harness.repo.grants().isEmpty(), "delayed finishStop must still clear grants after newer start")
    assertNull(
      harness.repo.activeGrant(
        PcConnectConfig.CONNECTION_ID,
        PcConnectConfig.PROJECT_ID,
        1_000L,
        ExternalGrantRecord.SCOPE_READ,
      ),
    )
    assertEquals(1, harness.clearGrantsCalls)
    assertEquals(1, harness.notifyDataCalls)
    assertTrue(harness.enabledPref)
    assertTrue(harness.acceptingCalls)
    assertTrue(harness.state.value.enabled)
  }

  @Test
  fun activateConfirmedPairingClearsGrantsBeforeSavingAndDelayedUnpairPreservesNewPairingWhileClearingGrants() =
    runBlocking {
      // 1) activateConfirmedPairing clears existing grants BEFORE saving the new pairing record
      val newRecord = sampleLink.copy(pairId = "1112131415161718191a1b1c1d1e1f20", desktopName = "New Desktop")
      var grantsAtSaveTime = -1
      lateinit var hActivate: TestHarness
      hActivate = TestHarness(
        initialEnabled = false,
        readLink = { LinkReadResult.Ok(hActivate.repo.pcLink()) },
        onBeforeSave = { grantsAtSaveTime = hActivate.repo.grants().size },
      )
      hActivate.repo.putGrant(sampleGrant)
      assertEquals(1, hActivate.repo.grants().size)

      val gen = hActivate.coordinator.currentGen()
      assertTrue(hActivate.coordinator.activateConfirmedPairing(gen, newRecord))
      assertEquals(0, grantsAtSaveTime, "existing grants must be cleared before saving new pairing")
      assertTrue(hActivate.repo.grants().isEmpty())
      assertEquals(newRecord, hActivate.repo.pcLink())

      // 2) Delayed finishUnpair(oldGen) after a new pairing keeps the new pairing row but clears grants
      lateinit var hUnpair: TestHarness
      hUnpair = TestHarness(
        initialEnabled = true,
        readLink = { LinkReadResult.Ok(hUnpair.repo.pcLink()) },
      )
      hUnpair.repo.putPcLink(sampleLink)
      hUnpair.repo.putGrant(sampleGrant)

      val oldGen = hUnpair.coordinator.beginUnpair()
      var cleanupCalled = false
      val activated = hUnpair.coordinator.activateConfirmedPairing(oldGen, newRecord)
      assertTrue(activated)
      val activeGen = hUnpair.lastStartGen
      assertNotNull(activeGen)
      assertTrue(activeGen > oldGen, "activateConfirmedPairing must bump generation")

      // Simulate a grant arriving before delayed finishUnpair(oldGen) executes
      hUnpair.repo.putGrant(sampleGrant)
      hUnpair.coordinator.finishUnpair(oldGen) { cleanupCalled = true }

      assertEquals(newRecord, hUnpair.repo.pcLink(), "delayed finishUnpair must keep the new pairing row")
      assertEquals(0, hUnpair.deletePairingCalls, "stale finishUnpair must not delete new pairing")
      assertFalse(cleanupCalled, "stale finishUnpair must not run afterDbCleanup")
      assertTrue(hUnpair.repo.grants().isEmpty(), "delayed finishUnpair must still clear grants")
      assertTrue(hUnpair.enabledPref)
      assertTrue(hUnpair.acceptingCalls)
      assertTrue(hUnpair.coordinator.shouldServiceRun(activeGen))
    }

  @Test
  fun staleActivateConfirmedPairingClearsPairingInProgressAndPendingPairing() = runBlocking {
    // Case 1: gen becomes stale before activateConfirmedPairing enters transitionMutex while pairingInProgress == true
    val hStaleBefore = TestHarness(
      initialEnabled = false,
      initialState = PcConnectServerState(
        enabled = false,
        status = PcLinkConnStatus.OFF,
        pendingPairing = PendingPairingUi("PC", "123456"),
        pairingInProgress = true,
      ),
      readLink = { LinkReadResult.Ok(sampleLink) },
    )
    val staleGen1 = hStaleBefore.coordinator.currentGen()
    hStaleBefore.coordinator.bumpGen()
    assertTrue(hStaleBefore.state.value.pairingInProgress)
    assertNotNull(hStaleBefore.state.value.pendingPairing)

    val activated1 = hStaleBefore.coordinator.activateConfirmedPairing(staleGen1, sampleLink)
    assertFalse(activated1)
    assertEquals(0, hStaleBefore.savePairingCalls)
    assertFalse(hStaleBefore.state.value.pairingInProgress, "stale exit must clear pairingInProgress")
    assertNull(hStaleBefore.state.value.pendingPairing, "stale exit must clear pendingPairing")

    // Case 2: gen becomes stale mid-save while pairingInProgress == true
    lateinit var hStaleMid: TestHarness
    hStaleMid = TestHarness(
      initialEnabled = false,
      initialState = PcConnectServerState(
        enabled = false,
        status = PcLinkConnStatus.OFF,
        pendingPairing = PendingPairingUi("PC", "123456"),
        pairingInProgress = true,
      ),
      readLink = { LinkReadResult.Ok(sampleLink) },
      onBeforeSave = { hStaleMid.coordinator.bumpGen() },
    )
    val staleGen2 = hStaleMid.coordinator.currentGen()
    assertTrue(hStaleMid.state.value.pairingInProgress)

    val activated2 = hStaleMid.coordinator.activateConfirmedPairing(staleGen2, sampleLink)
    assertFalse(activated2)
    assertFalse(hStaleMid.state.value.pairingInProgress, "mid-save stale exit must clear pairingInProgress")
    assertNull(hStaleMid.state.value.pendingPairing, "mid-save stale exit must clear pendingPairing")

    // Case 3: beginStop clears pendingPairing, pairingInProgress, and cancels pending pairing
    val hStop = TestHarness(
      initialEnabled = true,
      initialState = PcConnectServerState(
        enabled = true,
        status = PcLinkConnStatus.CONNECTED,
        pendingPairing = PendingPairingUi("PC", "123456"),
        pairingInProgress = true,
      ),
      readLink = { LinkReadResult.Ok(sampleLink) },
    )
    hStop.coordinator.beginStop(stopServiceNow = true)
    assertFalse(hStop.state.value.pairingInProgress)
    assertNull(hStop.state.value.pendingPairing)
    assertEquals(1, hStop.cancelPendingOnStopCalls)
  }

  @Test
  fun forgetAllClearsStatePrefsPhoneIdGrantsAndPairing() = runBlocking {
    lateinit var harness: TestHarness
    harness = TestHarness(
      initialEnabled = true,
      initialState = PcConnectServerState(
        enabled = true,
        status = PcLinkConnStatus.CONNECTED,
        pairedDesktopName = sampleLink.desktopName,
        pendingPairing = PendingPairingUi("Other PC", "654321"),
        pairingInProgress = true,
        error = "previous error",
      ),
      readLink = { LinkReadResult.Ok(harness.repo.pcLink()) },
    )
    harness.prefsMap["phone_id"] = "0123456789abcdef0123456789abcdef"
    harness.repo.putPcLink(sampleLink)
    harness.repo.putGrant(sampleGrant)

    var notifiedOldLink: PcLinkRecord? = null
    harness.coordinator.forgetAll { oldLink ->
      notifiedOldLink = oldLink
    }

    assertNull(harness.state.value.pairedDesktopName)
    assertNull(harness.state.value.pendingPairing)
    assertFalse(harness.state.value.pairingInProgress)
    assertFalse(harness.state.value.enabled)
    assertFalse(harness.enabledPref)
    assertEquals(PcLinkConnStatus.OFF, harness.state.value.status)
    assertNull(harness.state.value.error)
    assertFalse("phone_id" in harness.prefsMap, "forgetAll must remove phone_id from prefs")
    assertFalse("enabled" in harness.prefsMap, "forgetAll must remove enabled from prefs")
    assertNull(harness.repo.pcLink())
    assertTrue(harness.repo.grants().isEmpty())
    assertEquals(1, harness.deletePairingCalls)
    assertEquals(sampleLink, notifiedOldLink)
  }

  @Test
  fun finishUnpairSnapshotsOldLinkBeforeDeletingAndSkipsStaleGen() = runBlocking {
    val events = mutableListOf<String>()
    lateinit var harness: TestHarness
    harness = TestHarness(
      initialEnabled = true,
      readLink = {
        events += "read"
        LinkReadResult.Ok(harness.repo.pcLink())
      },
      onDeletePairing = {
        events += "delete"
      },
    )
    harness.repo.putPcLink(sampleLink)

    val gen = harness.coordinator.beginUnpair()
    harness.coordinator.finishUnpair(gen) { oldLink ->
      events += "cleanup:${oldLink?.pairId}"
    }

    assertNull(harness.repo.pcLink())
    assertEquals(
      listOf("read", "delete", "cleanup:${sampleLink.pairId}"),
      events,
    )
    assertEquals(1, harness.notifyDataCalls)

    // Stale-gen finishUnpair must neither read/delete nor run afterDbCleanup (while still clearing grants)
    harness.repo.putPcLink(sampleLink)
    harness.repo.putGrant(sampleGrant)
    events.clear()
    val staleGen = harness.coordinator.beginUnpair()
    harness.coordinator.bumpGen()
    harness.coordinator.finishUnpair(staleGen) { oldLink ->
      events += "cleanup:${oldLink?.pairId}"
    }

    assertTrue(events.isEmpty(), "stale finishUnpair must not read, delete, or invoke afterDbCleanup")
    assertEquals(sampleLink, harness.repo.pcLink())
    assertTrue(harness.repo.grants().isEmpty())
    assertEquals(2, harness.notifyDataCalls)
  }

  @Test
  fun twoSlotsAreIndependentOnUnpairStopAndForget() = runBlocking {
    val repo = FakeRepo()
    val desktop = twoSlotHarness(PcLinkSlot.DESKTOP, repo)
    val chat = twoSlotHarness(PcLinkSlot.AI_CHAT, repo)
    val chatLink = sampleLink.copy(pairId = "ffffffffffffffffffffffffffffffff", desktopName = "AI Chat")
    assertTrue(desktop.coordinator.activateConfirmedPairing(desktop.coordinator.currentGen(), sampleLink))
    assertTrue(chat.coordinator.activateConfirmedPairing(chat.coordinator.currentGen(), chatLink))
    assertEquals(sampleLink, repo.pcLink(PcLinkSlot.DESKTOP))
    assertEquals(chatLink, repo.pcLink(PcLinkSlot.AI_CHAT))
    repo.putGrant(sampleGrant)
    repo.putGrant(sampleGrant.copy(connectionId = PcLinkSlot.AI_CHAT.connectionId))

    // stop of the AI chat: its grants go, desktop keeps pairing, grants and enabled flag
    chat.coordinator.finishStop(chat.coordinator.beginStop(stopServiceNow = true))
    assertEquals(listOf(PcConnectConfig.CONNECTION_ID), repo.grants().map { it.connectionId })
    assertTrue(desktop.enabledPref)
    assertEquals(0, desktop.stopServiceCalls)
    assertEquals(chatLink, repo.pcLink(PcLinkSlot.AI_CHAT), "stop keeps the pairing")

    // unpair of the AI chat: only its link is deleted and its connection revoked
    chat.coordinator.finishUnpair(chat.coordinator.beginUnpair())
    assertNull(repo.pcLink(PcLinkSlot.AI_CHAT))
    assertTrue(repo.connection(PcLinkSlot.AI_CHAT.connectionId)!!.revoked)
    assertEquals(sampleLink, repo.pcLink(PcLinkSlot.DESKTOP))
    assertFalse(repo.connection(PcConnectConfig.CONNECTION_ID)!!.revoked)
    assertEquals(1, repo.grants().size)
    assertTrue(desktop.enabledPref)
    assertEquals(0, desktop.deletePairingCalls)

    // forget on the desktop leaves a re-paired AI chat alone
    assertTrue(chat.coordinator.activateConfirmedPairing(chat.coordinator.currentGen(), chatLink))
    desktop.coordinator.forgetAll()
    assertNull(repo.pcLink(PcLinkSlot.DESKTOP))
    assertEquals(chatLink, repo.pcLink(PcLinkSlot.AI_CHAT))
    assertFalse(repo.connection(PcLinkSlot.AI_CHAT.connectionId)!!.revoked)
    assertTrue(chat.enabledPref)
  }

  @Test
  fun aiChatSlotUsesItsOwnConnectionPrefsAndAsksForItsOwnPairing() {
    assertEquals("ai-chat", PcLinkSlot.AI_CHAT.connectionId)
    assertEquals("pc_connect", PcConnectController.prefsNameFor(PcLinkSlot.DESKTOP))
    assertEquals("pc_connect_ai_chat", PcConnectController.prefsNameFor(PcLinkSlot.AI_CHAT))
    val repo = FakeRepo()
    PcConnectController.ensureExternalRecords(repo, 1L, PcLinkSlot.AI_CHAT)
    assertEquals("แชท AI", repo.connection("ai-chat")!!.label)
    assertNull(repo.connection(PcConnectConfig.CONNECTION_ID), "desktop connection is not created for the AI chat slot")
    assertFalse(PcConnectController.NOT_PAIRED_ERROR_AI_CHAT.contains("คอม"))
  }

  private fun enrollHarness(enroll: suspend () -> PcLinkRecord): TestHarness {
    lateinit var h: TestHarness
    h = TestHarness(
      initialEnabled = false,
      readLink = { LinkReadResult.Ok(h.repo.pcLink(PcLinkSlot.AI_CHAT)) },
      slot = PcLinkSlot.AI_CHAT,
      enroll = enroll,
    )
    return h
  }

  @Test
  fun turningOnWithoutAPairingEnrollsByItselfThenStartsTheService() = runBlocking {
    val h = enrollHarness { sampleLink }
    h.coordinator.start()
    assertEquals(sampleLink, h.repo.pcLink(PcLinkSlot.AI_CHAT))
    assertTrue(h.enabledPref)
    assertTrue(h.acceptingCalls)
    assertEquals(1, h.startServiceCalls)
    assertFalse(h.state.value.pairingInProgress)
    assertNull(h.state.value.error)
  }

  @Test
  fun aFailedEnrollmentIsRetryableAndLeavesNothingBehind() = runBlocking {
    var fail = true
    val h = enrollHarness { if (fail) throw java.io.IOException("offline") else sampleLink }
    h.coordinator.start()
    assertEquals("enroll failed", h.state.value.error)
    assertFalse(h.state.value.enabled)
    assertFalse(h.state.value.pairingInProgress)
    assertFalse(h.enabledPref)
    assertNull(h.repo.pcLink(PcLinkSlot.AI_CHAT))
    assertEquals(0, h.startServiceCalls)
    fail = false
    h.coordinator.start()
    assertNull(h.state.value.error)
    assertEquals(1, h.startServiceCalls)
  }

  @Test
  fun stopOrUnpairWhileEnrollingNeverRevivesTheLink() = runBlocking {
    for (unpair in listOf(false, true)) {
      val entered = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      val h = enrollHarness {
        entered.complete(Unit)
        release.await()
        sampleLink
      }
      val job = launch(Dispatchers.Default) { h.coordinator.start() }
      entered.await()
      // the screen refreshing meanwhile must not flip the switch off
      h.coordinator.refreshState()
      assertTrue(h.state.value.enabled)
      assertTrue(h.state.value.pairingInProgress)
      if (unpair) h.coordinator.beginUnpair() else h.coordinator.beginStop()
      release.complete(Unit)
      job.join()
      assertNull(h.repo.pcLink(PcLinkSlot.AI_CHAT), "unpair=$unpair")
      assertEquals(listOf(sampleLink), h.abandoned, "the server is told to forget it")
      assertEquals(0, h.startServiceCalls, "unpair=$unpair")
      assertFalse(h.enabledPref)
      assertFalse(h.state.value.enabled)
      assertFalse(h.state.value.pairingInProgress)
    }
  }

  @Test
  fun offThenOnWhileEnrollingKeepsTheSwitchOnAndOnlyTheSecondPairing() = runBlocking {
    val second = sampleLink.copy(mailbox = "BBBBBBBBBBBBBBBBBBBBBB")
    val entered = List(2) { CompletableDeferred<Unit>() }
    val release = List(2) { CompletableDeferred<Unit>() }
    val calls = java.util.concurrent.atomic.AtomicInteger()
    val h = enrollHarness {
      val i = calls.getAndIncrement()
      entered[i].complete(Unit)
      release[i].await()
      if (i == 0) sampleLink else second
    }
    val a = launch(Dispatchers.Default) { h.coordinator.start() }
    entered[0].await()
    h.coordinator.beginStop()
    val b = launch(Dispatchers.Default) { h.coordinator.start() }
    entered[1].await()
    release[0].complete(Unit)
    a.join()
    h.coordinator.refreshState() // the first one ending must not let a refresh flip the switch off
    assertTrue(h.state.value.enabled)
    assertEquals(listOf(sampleLink), h.abandoned)
    release[1].complete(Unit)
    b.join()
    assertEquals(second, h.repo.pcLink(PcLinkSlot.AI_CHAT))
    assertEquals(1, h.abandoned.size)
    assertTrue(h.state.value.enabled)
  }

  @Test
  fun anUnpairedRecordIsCleanedAndTheSwitchEnrollsAgain() = runBlocking {
    var n = 0
    val h = enrollHarness { n++; sampleLink }
    h.coordinator.start()
    val gen = h.coordinator.beginUnpair()
    h.coordinator.finishUnpair(gen)
    assertNull(h.repo.pcLink(PcLinkSlot.AI_CHAT))
    assertEquals(1, h.deletePairingCalls)
    h.coordinator.start()
    assertEquals(2, n)
    assertEquals(sampleLink, h.repo.pcLink(PcLinkSlot.AI_CHAT))
  }

  @Test
  fun theDesktopSlotNeverEnrollsAndStillWantsAManualPairing() = runBlocking {
    val h = TestHarness(initialEnabled = false, readLink = { LinkReadResult.Ok(null) })
    h.coordinator.start()
    assertEquals(PcConnectController.NOT_PAIRED_ERROR, h.state.value.error)
    assertEquals(0, h.startServiceCalls)
  }

  private fun twoSlotHarness(slot: PcLinkSlot, repo: FakeRepo): TestHarness {
    lateinit var h: TestHarness
    h = TestHarness(
      initialEnabled = false,
      readLink = { LinkReadResult.Ok(h.repo.pcLink(slot)) },
      slot = slot,
      sharedRepo = repo,
    )
    return h
  }

  private class TestHarness(
    initialEnabled: Boolean,
    var serviceRunning: Boolean = false,
    var networkReady: Boolean = true,
    initialState: PcConnectServerState = PcConnectServerState(enabled = initialEnabled),
    readLink: suspend () -> LinkReadResult,
    var saveResult: Boolean = true,
    private val onBeforeSave: (PcLinkRecord) -> Unit = {},
    private val onDeletePairing: () -> Unit = {},
    val slot: PcLinkSlot = PcLinkSlot.DESKTOP,
    sharedRepo: FakeRepo? = null,
    enroll: (suspend () -> PcLinkRecord)? = null,
  ) {
    val abandoned = mutableListOf<PcLinkRecord>()
    val repo = sharedRepo ?: FakeRepo()
    val prefsMap = mutableMapOf<String, Any?>("enabled" to initialEnabled)
    var enabledPref: Boolean
      get() = prefsMap["enabled"] as? Boolean ?: false
      set(value) {
        prefsMap["enabled"] = value
      }
    var acceptingCalls = false
    var startServiceCalls = 0
    var stopServiceCalls = 0
    var lastStartGen: Long? = null
    var lastStopGen: Long? = null
    var ensureRecordsCalls = 0
    var savePairingCalls = 0
    var deletePairingCalls = 0
    var clearGrantsCalls = 0
    var cancelPendingOnStopCalls = 0
    var notifyDataCalls = 0
    val state = MutableStateFlow(initialState)

    val coordinator = PcConnectTransitionCoordinator(
      abandonEnrolled = { abandoned += it },
      readLink = readLink,
      getEnabledPref = { enabledPref },
      setEnabledPref = { enabledPref = it },
      getAcceptingCalls = { acceptingCalls },
      setAcceptingCalls = { acceptingCalls = it },
      isServiceRunning = { serviceRunning },
      isNetworkReady = { networkReady },
      ensureRecords = { ensureRecordsCalls++ },
      saveAndEnsurePairing = { record, now ->
        savePairingCalls++
        onBeforeSave(record)
        if (saveResult) {
          repo.putPcLink(record, slot)
          PcConnectController.ensureExternalRecords(repo, now, slot)
        }
        saveResult
      },
      deletePairingAndRevoke = {
        deletePairingCalls++
        repo.deletePcLink(slot)
        repo.revokeConnection(slot.connectionId)
        onDeletePairing()
      },
      clearGrantsAndContinuations = {
        clearGrantsCalls++
        repo.dropGrants(slot.connectionId)
      },
      cancelPendingOnStop = { cancelPendingOnStopCalls++ },
      removeAllPrefs = {
        prefsMap.remove("phone_id")
        prefsMap.remove("enabled")
      },
      startService = { _, gen ->
        startServiceCalls++
        lastStartGen = gen
      },
      stopService = { gen ->
        stopServiceCalls++
        lastStopGen = gen
      },
      notifyExternalDataChanged = { notifyDataCalls++ },
      updateState = { transform -> state.update(transform) },
      nowMs = { 5_000L },
      enroll = enroll,
      enrollError = { "enroll failed" },
    )
  }

  private class FakeRepo : ExternalMemoryRepository {
    private val links = HashMap<PcLinkSlot, PcLinkRecord>()
    private val projectsMap = LinkedHashMap<String, ExternalProjectRecord>()
    private val connectionsMap = LinkedHashMap<String, ExternalConnectionRecord>()
    private val grantsList = mutableListOf<ExternalGrantRecord>()

    fun grants(): List<ExternalGrantRecord> = grantsList.toList()
    fun dropGrants(connectionId: String? = null) {
      grantsList.removeAll { connectionId == null || it.connectionId == connectionId }
    }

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

    override fun putGrant(record: ExternalGrantRecord) {
      grantsList.removeAll {
        it.connectionId == record.connectionId && it.projectId == record.projectId && it.scope == record.scope
      }
      grantsList.add(record)
    }

    override fun activeGrant(connectionId: String, projectId: String, nowMs: Long, scope: String): ExternalGrantRecord? =
      grantsList.firstOrNull {
        it.connectionId == connectionId && it.projectId == projectId && it.scope == scope && it.untilEpochMs > nowMs
      }

    override fun consumeOnceGrant(connectionId: String, projectId: String, scope: String) {
      grantsList.removeAll {
        it.connectionId == connectionId && it.projectId == projectId && it.scope == scope && it.once
      }
    }

    override fun pcLink(slot: PcLinkSlot): PcLinkRecord? = links[slot]
    override fun putPcLink(record: PcLinkRecord, slot: PcLinkSlot) {
      links[slot] = record
    }

    override fun deletePcLink(slot: PcLinkSlot) {
      links.remove(slot)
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
      grantsList.clear()
      links.clear()
    }
  }
}
