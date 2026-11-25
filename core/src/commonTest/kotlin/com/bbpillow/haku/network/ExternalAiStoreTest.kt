package com.bbpillow.haku.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class ExternalAiStoreTest {
  private val fs = FakeFileSystem()
  private val configPath = "/settings/external-ai.cfg".toPath()
  private val keyPath = "/settings/external-ai.key".toPath()

  @Test
  fun configAndKeyStoreRoundTripAndClear() {
    val configStore = ExternalAiConfigStore(fs, configPath)
    val keyStore = ExternalAiKeyStore(fs, keyPath)

    assertNull(configStore.load())
    assertNull(keyStore.load())

    val cfg = ExternalAiConfig(baseUrl = "https://api.openai.com/v1", model = "gpt-4o-mini", enabled = true)
    configStore.save(cfg)
    keyStore.save("  sk-user-secret-key-123  ")

    assertEquals(cfg, ExternalAiConfigStore(fs, configPath).load())
    assertEquals("sk-user-secret-key-123", ExternalAiKeyStore(fs, keyPath).load())
    // Key must live strictly in its own file, never in the config file.
    assertFalse("sk-user-secret-key-123" in fs.read(configPath) { readUtf8() })

    configStore.clear()
    assertNull(configStore.load())
    assertEquals("sk-user-secret-key-123", keyStore.load())

    keyStore.clear()
    assertNull(keyStore.load())

    // Clearing again when absent is a clean no-op.
    configStore.clear()
    keyStore.clear()
  }

  @Test
  fun rejectsHttpUrlAndSecretInQuery() {
    val configStore = ExternalAiConfigStore(fs, configPath)
    val keyStore = ExternalAiKeyStore(fs, keyPath)

    val rejectedUrls = listOf(
      "http://api.openai.com/v1",
      "http://127.0.0.1:8080/v1",
      "ftp://api.openai.com/v1",
      "api.openai.com/v1",
      "https:///v1",
      "https://user:pass@api.openai.com/v1",
      "https://sk-abc@api.openai.com/v1",
      "https://api.openai.com/v1?api_key=sk-123",
      "https://api.openai.com/v1?key=sk-123",
      "https://api.openai.com/v1?APIKEY=sk-123",
      "https://api.openai.com/v1?token=sk-123",
      "https://api.openai.com/v1?access_token=sk-123",
      "https://api.openai.com/v1?secret=sk-123",
      "https://api.openai.com/v1?password=pw",
    )
    for (bad in rejectedUrls) {
      assertFailsWith<IllegalArgumentException>("expected rejection for $bad") {
        configStore.save(ExternalAiConfig(baseUrl = bad, model = "gpt-4o-mini", enabled = true))
      }
    }
    assertNull(configStore.load())

    val headerInjectKey = "sk-bad\r\nX-Injected: yes"
    val err = assertFailsWith<IllegalArgumentException> { keyStore.save(headerInjectKey) }
    assertFalse("sk-bad" in err.message.orEmpty())
    assertFailsWith<IllegalArgumentException> { keyStore.save("   ") }
    assertNull(keyStore.load())
  }
}
