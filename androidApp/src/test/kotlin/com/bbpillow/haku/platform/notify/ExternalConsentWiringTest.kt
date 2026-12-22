package com.bbpillow.haku.platform.notify

import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConnectionRecord
import com.bbpillow.haku.network.external.ExternalConsentPromptOutput
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalConsentText
import com.bbpillow.haku.network.external.ExternalGrantRecord
import com.bbpillow.haku.network.external.ExternalItemOutput
import com.bbpillow.haku.network.external.ExternalMemoryGateway
import com.bbpillow.haku.network.external.ExternalMemoryRepository
import com.bbpillow.haku.network.external.ExternalMemorySource
import com.bbpillow.haku.network.external.ExternalNoteRecord
import com.bbpillow.haku.network.external.ExternalProjectRecord
import com.bbpillow.haku.network.external.ExternalTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExternalConsentWiringTest {
  @Test
  fun unlockPromptShowsOnlyAllow30MinAndLockScreenHidesTitleAndReason() {
    val secretTitle = "บันทึกรหัสผ่านลับมาก"
    val secretReason = "อยากดูรหัสผ่านทั้งหมด"
    val prompt = ExternalConsentText.unlockPrompt(
      requestId = "req-unlock-1",
      connectionLabel = "Claude",
      projectName = "ทั้งหมด",
      pageId = "page-1",
      pageTitle = secretTitle,
      reason = secretReason,
      cloud = true,
    )

    assertEquals(
      listOf("อนุญาต 30 นาที" to ExternalConsentNotifier.ACTION_ALLOW_UNLOCK),
      ExternalConsentNotifier.allowActions(prompt),
    )

    val lockTitle = ExternalConsentNotifier.lockScreenTitle(prompt)
    assertEquals("Claude ขอเข้าถึงข้อมูลของคุณ", lockTitle)
    assertFalse(lockTitle.contains(secretTitle))
    assertFalse(lockTitle.contains(secretReason))
    assertFalse(prompt.publicBody.contains(secretTitle))
    assertFalse(prompt.publicBody.contains(secretReason))
  }

  @Test
  fun nonUnlockPromptsKeepExistingActionsAndLockScreenTitle() {
    val chatReadPrompt = ExternalConsentText.prompt(
      requestId = "req-chat-1",
      connectionLabel = "Claude",
      projectName = "ทั้งหมด",
      tool = ExternalTool.SEARCH,
      query = "กาแฟ",
      cloud = true,
    )
    assertEquals(
      listOf(
        "อนุญาต 1 ชม." to ExternalConsentNotifier.ACTION_ALLOW_HOUR,
        "อนุญาตวันนี้" to ExternalConsentNotifier.ACTION_ALLOW_TODAY,
      ),
      ExternalConsentNotifier.allowActions(chatReadPrompt),
    )
    assertEquals(chatReadPrompt.title, ExternalConsentNotifier.lockScreenTitle(chatReadPrompt))

    val desktopPrompt = ExternalConsentPromptOutput(
      requestId = "req-desk-1",
      connectionLabel = "Haku Desktop",
      projectName = "ทั้งหมด",
      tool = ExternalTool.SEARCH.toolName,
      title = "Haku Desktop ขอเข้าถึงข้อมูลของคุณ",
      body = "body",
      publicBody = ExternalConsentText.PUBLIC_BODY,
      cloud = false,
      pageId = null,
    )
    assertEquals(
      listOf(
        "อนุญาตครั้งเดียว" to ExternalConsentNotifier.ACTION_ALLOW_ONCE,
        "อนุญาต 1 ชม." to ExternalConsentNotifier.ACTION_ALLOW_HOUR,
      ),
      ExternalConsentNotifier.allowActions(desktopPrompt),
    )
  }

  @Test
  fun receiverMapsAllowUnlockToAllowUnlockGrantAndRejectsOtherAllowActions() {
    val repo = FakeConsentRepo()
    val now = 10_000L
    val gateway = ExternalMemoryGateway(
      repo = repo,
      source = EmptySource,
      clock = { now },
    )
    val unlockReq = ExternalConsentRequestRecord(
      id = "req-unlock",
      connectionId = "ai-chat:11111111-1111-4111-8111-111111111111",
      projectId = "all",
      tool = ExternalTool.REQUEST_UNLOCK.toolName,
      summary = "summary",
      atEpochMs = now,
      pageId = "page-secret",
    )
    repo.addConsentRequest(unlockReq)

    assertTrue(ExternalConsentReceiver.isSupportedAction(ExternalConsentNotifier.ACTION_ALLOW_UNLOCK))
    assertFalse(ExternalConsentReceiver.isSupportedAction("com.bbpillow.haku.external.UNKNOWN"))

    // Non-unlock actions must not approve an unlock request.
    assertFalse(ExternalConsentReceiver.dispatchAction(ExternalConsentNotifier.ACTION_ALLOW_ONCE, unlockReq.id, gateway))
    assertFalse(ExternalConsentReceiver.dispatchAction(ExternalConsentNotifier.ACTION_ALLOW_HOUR, unlockReq.id, gateway))
    assertFalse(ExternalConsentReceiver.dispatchAction(ExternalConsentNotifier.ACTION_ALLOW_TODAY, unlockReq.id, gateway))
    assertEquals(1, repo.consentRequests().size)

    // ACTION_ALLOW_UNLOCK grants 30-minute unlock:<pageId> and clears the request.
    assertTrue(ExternalConsentReceiver.dispatchAction(ExternalConsentNotifier.ACTION_ALLOW_UNLOCK, unlockReq.id, gateway))
    assertTrue(repo.consentRequests().isEmpty())
    val grant = repo.activeGrant(
      connectionId = unlockReq.connectionId,
      projectId = unlockReq.projectId,
      nowMs = now,
      scope = ExternalGrantRecord.SCOPE_UNLOCK_PREFIX + "page-secret",
    )
    assertEquals(now + ExternalMemoryGateway.UNLOCK_DURATION_MS, grant?.untilEpochMs)

    // ACTION_DENY removes a pending request.
    repo.addConsentRequest(unlockReq.copy(id = "req-deny"))
    assertTrue(ExternalConsentReceiver.dispatchAction(ExternalConsentNotifier.ACTION_DENY, "req-deny", gateway))
    assertTrue(repo.consentRequests().isEmpty())
  }

  private object EmptySource : ExternalMemorySource {
    override fun search(categories: Set<String>, query: String, limit: Int): List<ExternalItemOutput> = emptyList()
    override fun read(categories: Set<String>, itemId: String): ExternalItemOutput? = null
  }

  private class FakeConsentRepo : ExternalMemoryRepository {
    private val requests = mutableListOf<ExternalConsentRequestRecord>()
    private val grants = mutableListOf<ExternalGrantRecord>()

    override fun putProject(record: ExternalProjectRecord) = Unit
    override fun project(id: String): ExternalProjectRecord? = null
    override fun projects(): List<ExternalProjectRecord> = emptyList()
    override fun deleteProject(id: String) = Unit
    override fun putConnection(record: ExternalConnectionRecord) = Unit
    override fun connection(id: String): ExternalConnectionRecord? = null
    override fun connections(): List<ExternalConnectionRecord> = emptyList()
    override fun revokeConnection(id: String) = Unit

    override fun putGrant(record: ExternalGrantRecord) {
      grants.removeAll {
        it.connectionId == record.connectionId && it.projectId == record.projectId && it.scope == record.scope
      }
      grants += record
    }

    override fun activeGrant(connectionId: String, projectId: String, nowMs: Long, scope: String): ExternalGrantRecord? =
      grants.firstOrNull {
        it.connectionId == connectionId && it.projectId == projectId && it.scope == scope && it.untilEpochMs > nowMs
      }

    override fun consumeOnceGrant(connectionId: String, projectId: String, scope: String) = Unit

    override fun addConsentRequest(record: ExternalConsentRequestRecord) {
      requests.removeAll { it.id == record.id }
      requests += record
    }

    override fun consentRequests(): List<ExternalConsentRequestRecord> = requests.toList()
    override fun removeConsentRequest(id: String) {
      requests.removeAll { it.id == id }
    }

    override fun appendLog(record: ExternalAccessLogRecord) = Unit
    override fun log(limit: Int): List<ExternalAccessLogRecord> = emptyList()
    override fun addNote(record: ExternalNoteRecord) = Unit
    override fun notes(): List<ExternalNoteRecord> = emptyList()
    override fun deleteNote(id: String) = Unit
    override fun clear() {
      requests.clear()
      grants.clear()
    }
  }
}
