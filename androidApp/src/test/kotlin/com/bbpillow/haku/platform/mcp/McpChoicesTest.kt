package com.bbpillow.haku.platform.mcp

import com.bbpillow.haku.action.PermissionLevel
import com.bbpillow.haku.skill.McpClient
import com.bbpillow.haku.skill.McpServerRecord
import com.bbpillow.haku.skill.SkillActions
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** An ERP tool that takes only listed topics got "purchase order" and the user saw just "failed" (Fold5 26 Dec). */
class McpChoicesTest {
  private val guide = Tool(
    name = "get_guide",
    inputSchema = ToolSchema(
      properties = Json.parseToJsonElement(
        """{"topic":{"type":"string","enum":["overview","purchase","stock"]},"note":{"type":"string"}}""",
      ).jsonObject,
      required = listOf("topic"),
    ),
  )
  private val choices = KtorMcpClient.argChoicesOf(guide)

  @Test fun onlyListedInputsHaveChoices() =
    assertEquals(mapOf("topic" to listOf("overview", "purchase", "stock")), choices)

  @Test fun listedMissingAndFreeValuesPass() {
    assertNull(KtorMcpClient.badChoice(mapOf("topic" to "purchase", "note" to "anything"), choices))
    assertNull(KtorMcpClient.badChoice(emptyMap(), choices))
  }

  @Test fun anUnlistedValueNamesTheAllowedOnes() {
    val message = KtorMcpClient.badChoice(mapOf("topic" to "purchase order"), choices).orEmpty()
    assertTrue("purchase order" in message && "overview, purchase, stock" in message, message)
  }

  @Test fun aRefusedKeySaysWhetherOneWasSent() {
    assertTrue("ไม่รับกุญแจ" in KtorMcpClient.refused(401, hasKey = true).orEmpty())
    assertTrue("ไม่มีกุญแจ" in KtorMcpClient.refused(401, hasKey = false).orEmpty())
    assertNull(KtorMcpClient.refused(500, hasKey = true))
    assertNull(KtorMcpClient.refused(null, hasKey = true))
  }

  /** Over a real socket: connect wraps the HTTP error, so this is where the code could get lost. */
  @Test fun aKeyRefusedWhileConnectingSaysWhatToDo() {
    for (status in listOf("401 Unauthorized", "403 Forbidden")) {
      assertEquals("บริการนี้ไม่รับกุญแจนี้ ตรวจแล้วลองใหม่", describeAgainst(status, "test-key"))
      assertEquals("บริการนี้ต้องใช้กุญแจ ใส่กุญแจแล้วลองใหม่", describeAgainst(status, null))
    }
  }

  private fun describeAgainst(status: String, key: String?): String? {
    val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    thread(isDaemon = true) {
      runCatching {
        while (true) {
          socket.accept().use { s ->
            val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            var length = 0
            while (true) {
              val line = input.readLine() ?: break
              if (line.isEmpty()) break
              if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
            }
            repeat(length) { input.read() }
            s.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
          }
        }
      }
    }
    return socket.use {
      val url = "http://127.0.0.1:${it.localPort}/mcp"
      runCatching { runBlocking { KtorMcpClient(allowLoopbackHttp = true).describe(url, 0L, key) } }.exceptionOrNull()?.message
    }
  }

  @Test fun theCardShowsThatMessageInsteadOfAPlainFailure() = runBlocking {
    val client = object : McpClient {
      override suspend fun describe(url: String, nowUtcMs: Long, apiKey: String?): McpServerRecord = error("unused")
      override suspend fun call(url: String, tool: String, arguments: Map<String, String>, apiKey: String?): String =
        throw McpUserException("ใช้คำอื่น")
    }
    val handler = McpActionHandler({ "https://example.test/mcp" }, client)
    assertEquals(PermissionLevel.CONFIRM, handler.level)
    val result = handler.run(mapOf(SkillActions.KEY_SERVER to "example.test", SkillActions.KEY_TOOL to "get_guide"))
    assertEquals(false, result.ok)
    assertEquals("ใช้คำอื่น", result.message)
  }
}
