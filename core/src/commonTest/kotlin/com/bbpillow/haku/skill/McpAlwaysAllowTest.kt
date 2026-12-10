package com.bbpillow.haku.skill

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class McpAlwaysAllowTest {
  private fun tool(name: String, readOnly: Boolean, description: String = "Tool $name") = SkillRecord(
    name = name,
    title = name,
    description = description,
    instructions = description,
    slots = listOf(SkillSlot("q", "query")),
    action = SkillActions.MCP_ACTION,
    source = SkillSource.MCP,
    enabled = false,
    server = "weather.example",
    readOnly = readOnly,
  )

  private fun server(tools: List<SkillRecord>) = McpServerRecord(
    url = "https://weather.example/mcp",
    host = "weather.example",
    name = "Weather",
    description = "Weather tools",
    tools = tools,
    addedUtcMs = 1_700_000_000_000L,
  )

  @Test
  fun nonReadOnlyMcpToolRefusesAlwaysAllow() {
    val store = McpServerStore(FakeFileSystem(), "/mcp".toPath())
    val readTool = tool("forecast", readOnly = true)
    val writeTool = tool("book", readOnly = false)
    val tooManyTool = tool("huge", readOnly = true, description = "${McpServerStore.TOO_MANY_SLOTS_PREFIX}needs 5")
    val unfillableTool = tool("lists", readOnly = true, description = "${McpServerStore.UNFILLABLE_PREFIX}needs a list")
    store.upsert(server(listOf(readTool, writeTool, tooManyTool, unfillableTool)))

    // Disabled readOnly tool refuses always-allow.
    store.setToolAlwaysAllow("https://weather.example/mcp", "forecast", true)
    assertFalse(store.isToolAlwaysAllowed("weather.example", "forecast"))

    // Enable all tools; non-readOnly and tooManySlots still refuse always-allow.
    store.setToolEnabled("https://weather.example/mcp", "forecast", true)
    store.setToolEnabled("https://weather.example/mcp", "book", true)
    store.setToolEnabled("https://weather.example/mcp", "huge", true)
    store.setToolEnabled("https://weather.example/mcp", "lists", true)
    store.setToolAlwaysAllow("https://weather.example/mcp", "lists", true)
    assertFalse(store.isToolAlwaysAllowed("weather.example", "lists"))

    store.setToolAlwaysAllow("https://weather.example/mcp", "book", true)
    assertFalse(store.isToolAlwaysAllowed("weather.example", "book"))

    store.setToolAlwaysAllow("https://weather.example/mcp", "huge", true)
    assertFalse(store.isToolAlwaysAllowed("weather.example", "huge"))

    // Enabled readOnly tool succeeds and persists across reload.
    store.setToolAlwaysAllow("https://weather.example/mcp", "forecast", true)
    assertTrue(store.isToolAlwaysAllowed("weather.example", "forecast"))
    assertEquals(setOf("forecast"), store.all().single().alwaysAllowedTools)

    // Disabling the tool clears its always-allow state.
    store.setToolEnabled("https://weather.example/mcp", "forecast", false)
    assertFalse(store.isToolAlwaysAllowed("weather.example", "forecast"))
  }

  @Test
  fun upsertClearsAlwaysAllow() {
    val store = McpServerStore(FakeFileSystem(), "/mcp".toPath())
    val s = server(listOf(tool("forecast", readOnly = true)))
    store.upsert(s)
    store.setToolEnabled("https://weather.example/mcp", "forecast", true)
    store.setToolAlwaysAllow("https://weather.example/mcp", "forecast", true)
    assertTrue(store.isToolAlwaysAllowed("weather.example", "forecast"))

    // Re-upserting (refreshing) the server clears alwaysAllowedTools.
    store.upsert(s.copy(alwaysAllowedTools = setOf("forecast")))
    assertTrue(store.all().single().alwaysAllowedTools.isEmpty())
    assertFalse(store.isToolAlwaysAllowed("weather.example", "forecast"))
  }
}
