package com.bbpillow.haku.action

import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.PromotionTarget
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.ProvenanceNotAllowedException
import com.bbpillow.haku.network.ExternalAiClient
import com.bbpillow.haku.network.ExternalAiConfig
import com.bbpillow.haku.network.ExternalAiConfigStore
import com.bbpillow.haku.network.ExternalAiKeyStore
import com.bbpillow.haku.network.ExternalAiRequestInput
import com.bbpillow.haku.network.ExternalAiResponseOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class FakeExternalAiClient(
  private val handler: suspend (ExternalAiConfig, String, ExternalAiRequestInput, Long) -> ExternalAiResponseOutput = { cfg, _, _, _ ->
    ExternalAiResponseOutput(
      text = "คำตอบจาก AI ภายนอก",
      host = "api.openai.com",
      model = cfg.model,
      provenance = Provenance.EXTERNAL,
    )
  },
) : ExternalAiClient {
  data class Call(
    val config: ExternalAiConfig,
    val apiKey: String,
    val request: ExternalAiRequestInput,
    val nowUtcMs: Long,
  )

  val calls = mutableListOf<Call>()

  override suspend fun complete(
    config: ExternalAiConfig,
    apiKey: String,
    request: ExternalAiRequestInput,
    nowUtcMs: Long,
  ): ExternalAiResponseOutput {
    calls += Call(config, apiKey, request, nowUtcMs)
    return handler(config, apiKey, request, nowUtcMs)
  }
}

class ExternalAiActionHandlerTest {
  private val fs = FakeFileSystem()
  private val configRepo = ExternalAiConfigStore(fs, "/ext/config".toPath())
  private val keyRepo = ExternalAiKeyStore(fs, "/ext/key".toPath())
  private var now = 1_790_000_000_000L
  private var nextId = 1
  private val auditLog = mutableListOf<AuditRecord>()

  private fun setupValidConfigAndKey() {
    configRepo.save(ExternalAiConfig("https://api.openai.com/v1", "gpt-4o-mini", enabled = true))
    keyRepo.save("sk-secret-key-999")
  }

  private fun gate(client: ExternalAiClient): DefaultActionGate {
    val handler = ExternalAiActionHandler(configRepo, keyRepo, client) { now }
    return DefaultActionGate(listOf(handler), auditLog::add, clock = { now }, newId = { "ext-${nextId++}" })
  }

  @Test
  fun actionHandlerAlwaysConfirmAndShowsExactPromptInCard() = runTest {
    setupValidConfigAndKey()
    val client = FakeExternalAiClient()
    val handler = ExternalAiActionHandler(configRepo, keyRepo, client) { now }
    assertEquals(ExternalAiArgs.ACTION, handler.action)
    assertEquals(PermissionLevel.CONFIRM, handler.level)

    val g = DefaultActionGate(listOf(handler), auditLog::add, clock = { now }, newId = { "ext-${nextId++}" })
    val exactPrompt = "สรุปแผนประชุมพรุ่งนี้\n1) 10:00 คุยทีมออกแบบ\n2) ค่าใช้จ่าย 1,250 บาท"
    val req = ExternalAiArgs.toRequest("api.openai.com", "gpt-4o-mini", exactPrompt, ActionOrigin.CHAT_RULE)

    val awaiting = assertIs<ActionDecision.AwaitingUser>(g.submit(req))
    assertEquals(PermissionLevel.CONFIRM, awaiting.proposal.level)
    assertEquals(ActionStatus.PENDING, awaiting.proposal.status)
    assertEquals("ส่งให้ AI ภายนอก · api.openai.com (gpt-4o-mini)", awaiting.proposal.request.title)
    assertEquals(exactPrompt, awaiting.proposal.request.detail)
    assertEquals(
      "ข้อความด้านบนจะถูกส่งออกนอกเครื่องไปที่ api.openai.com (อาจอยู่นอกประเทศไทย)",
      awaiting.proposal.request.warning,
    )
    assertTrue(client.calls.isEmpty())

    val confirmed = g.confirm(awaiting.proposal.id)
    assertNotNull(confirmed)
    assertEquals(ActionStatus.DONE, confirmed.status)
    assertEquals("คำตอบจาก AI ภายนอก", confirmed.message)
    assertEquals(1, client.calls.size)
    assertEquals(exactPrompt, client.calls.single().request.prompt)
    assertEquals("sk-secret-key-999", client.calls.single().apiKey)
  }

  @Test
  fun failsCleanlyWhenKeyOrConfigMissing() = runTest {
    val client = FakeExternalAiClient()
    val handler = ExternalAiActionHandler(configRepo, keyRepo, client) { now }
    val args = mapOf(
      ExternalAiArgs.KEY_HOST to "api.openai.com",
      ExternalAiArgs.KEY_MODEL to "gpt-4o-mini",
      ExternalAiArgs.KEY_PROMPT to "สวัสดี",
    )

    // Missing config
    val noConfig = handler.run(args)
    assertFalse(noConfig.ok)
    assertTrue(client.calls.isEmpty())

    // Config present but disabled
    configRepo.save(ExternalAiConfig("https://api.openai.com/v1", "gpt-4o-mini", enabled = false))
    val disabled = handler.run(args)
    assertFalse(disabled.ok)
    assertTrue(client.calls.isEmpty())

    // Config enabled but key missing
    configRepo.save(ExternalAiConfig("https://api.openai.com/v1", "gpt-4o-mini", enabled = true))
    val noKey = handler.run(args)
    assertFalse(noKey.ok)
    assertTrue(client.calls.isEmpty())

    // Client failure never leaks raw response body or key in the returned error message
    keyRepo.save("sk-secret-key-999")
    val failingClient = FakeExternalAiClient { _, _, _, _ ->
      throw IllegalStateException("body={secret_payload} key=sk-secret-key-999")
    }
    val failingHandler = ExternalAiActionHandler(configRepo, keyRepo, failingClient) { now }
    val failed = failingHandler.run(args)
    assertFalse(failed.ok)
    assertFalse("sk-secret-key-999" in failed.message)
    assertFalse("secret_payload" in failed.message)
  }

  @Test
  fun responseCarriesExternalProvenance() = runTest {
    setupValidConfigAndKey()
    val client = FakeExternalAiClient { cfg, _, _, _ ->
      ExternalAiResponseOutput(
        text = "สรุปจากภายนอก",
        host = "api.openai.com",
        model = cfg.model,
      )
    }
    val response = client.complete(
      configRepo.load()!!,
      keyRepo.load()!!,
      ExternalAiRequestInput("สรุปให้หน่อย"),
      now,
    )
    assertEquals(Provenance.EXTERNAL, response.provenance)
    assertFalse(response.provenance.canBePermanent)

    val memory = MemoryStore(fs, "/memory".toPath())
    val dayRecord = memory.appendDaily(DailyEventInput(response.text, response.provenance, now))
    val dayRef = MemoryRef(MemoryLevel.DAILY, MemoryFormat.dayOf(now), dayRecord.id)

    assertFailsWith<ProvenanceNotAllowedException> {
      memory.promote(dayRef, PromotionTarget.Core(CoreCategories.YOU))
    }
    assertFailsWith<ProvenanceNotAllowedException> {
      memory.promote(dayRef, PromotionTarget.Standing)
    }
    assertFailsWith<ProvenanceNotAllowedException> {
      memory.addStanding(NoteInput(response.text, response.provenance, now))
    }
  }

  @Test
  fun neverAllowsBypassOfConfirm() = runTest {
    setupValidConfigAndKey()
    val client = FakeExternalAiClient()
    val g = gate(client)

    ActionOrigin.entries.forEachIndexed { idx, origin ->
      val base = ExternalAiArgs.toRequest("api.openai.com", "gpt-4o-mini", "คำถาม $idx", origin)
      val withBypassHints = base.copy(
        arguments = base.arguments + mapOf(
          "alwaysAllow" to "true",
          "auto" to "true",
          "skipConfirm" to "true",
        ),
      )
      val decision = g.submit(withBypassHints)
      val awaiting = assertIs<ActionDecision.AwaitingUser>(decision, "origin $origin must still await user")
      assertEquals(PermissionLevel.CONFIRM, awaiting.proposal.level)
      assertEquals(ActionStatus.PENDING, awaiting.proposal.status)
      now += 65_000L // advance past rate-limit window across origins
    }

    assertEquals(0, client.calls.size)
  }
}
