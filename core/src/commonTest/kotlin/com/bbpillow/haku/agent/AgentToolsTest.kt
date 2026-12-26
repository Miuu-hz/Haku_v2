package com.bbpillow.haku.agent

import com.bbpillow.haku.action.NotesSearchActionHandler
import com.bbpillow.haku.skill.HakuBuiltInSkills
import com.bbpillow.haku.skill.ScriptSkills
import com.bbpillow.haku.skill.SkillRecord
import com.bbpillow.haku.skill.SkillSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentToolsTest {
  private val addAppointment = SkillRecord(
    name = "add-appointment",
    title = "เพิ่มนัด",
    description = "Add an appointment to the calendar",
    instructions = "Fill title and time",
    slots = emptyList(),
    action = "calendar.add",
    source = SkillSource.BUILT_IN,
  )

  private val weatherToday = mcpSkill("weather.example", "weather-today")
  private val weatherForecast = mcpSkill("weather.example", "weather-forecast")
  private val salesByCustomer = mcpSkill("erp.example", "sales-by-customer")
  private val erpInvoices = mcpSkill("erp.example", "erp-invoices")

  private val allSkills = listOf(
    addAppointment,
    HakuBuiltInSkills.SEARCH_NOTES,
    HakuBuiltInSkills.RECORD_EXPENSE,
    ScriptSkills.LOAN_PAYMENT,
    ScriptSkills.SPLIT_BILL,
    weatherToday,
    weatherForecast,
    salesByCustomer,
    erpInvoices,
  )

  private fun mcpSkill(server: String, name: String) = SkillRecord(
    name = name,
    title = name,
    description = "Tool $name on $server",
    instructions = "Call $name",
    slots = emptyList(),
    action = "mcp.call",
    source = SkillSource.MCP,
    server = server,
  )

  private fun userFolder(
    tools: List<String> = emptyList(),
    memory: List<AgentMemory> = listOf(AgentMemory.Own),
  ) = AgentFolder(
    id = "u1",
    agent = AgentRecord(name = "ผู้ช่วย", description = "d", tools = tools, memory = memory),
    builtIn = false,
  )

  @Test
  fun userFolderWithEmptyToolsAllowsNothing() {
    assertEquals(emptyList(), AgentTools.filter(userFolder(tools = emptyList()), allSkills))
  }

  @Test
  fun userFolderMatchesLocalSkillsByNameOrActionCaseInsensitive() {
    val byName = AgentTools.filter(userFolder(tools = listOf("ADD-APPOINTMENT")), allSkills)
    assertEquals(listOf("add-appointment"), byName.map { it.name })

    val byAction = AgentTools.filter(userFolder(tools = listOf("Calendar.Add")), allSkills)
    assertEquals(listOf("add-appointment"), byAction.map { it.name })
  }

  @Test
  fun scriptSkillMatchesBySpecificNameVsSharedAction() {
    val byName = AgentTools.filter(userFolder(tools = listOf("loan-payment")), allSkills)
    assertEquals(listOf("loan-payment"), byName.map { it.name })

    val bySharedAction = AgentTools.filter(userFolder(tools = listOf("script.run")), allSkills)
    assertEquals(listOf("loan-payment", "split-bill"), bySharedAction.map { it.name })
  }

  @Test
  fun userFolderMatchesMcpToolsByExactUnderscoreServerAndWildcard() {
    val exactAndUnderscore = AgentTools.filter(
      userFolder(tools = listOf("mcp:weather.example.weather-today", "MCP:erp.example.sales_by_customer")),
      allSkills,
    )
    assertEquals(listOf("weather-today", "sales-by-customer"), exactAndUnderscore.map { it.name })

    val wholeServer = AgentTools.filter(userFolder(tools = listOf("mcp:weather.example")), allSkills)
    assertEquals(listOf("weather-today", "weather-forecast"), wholeServer.map { it.name })

    val wildcardServer = AgentTools.filter(userFolder(tools = listOf("mcp:weather.example.*")), allSkills)
    assertEquals(listOf("weather-today", "weather-forecast"), wildcardServer.map { it.name })
  }

  @Test
  fun builtInFoldersRespectEmptyDefaultAndDiaryPermission() {
    val diary = AgentStore.DEFAULTS.first { it.id == AgentStore.DIARY }
    assertTrue(AgentTools.allowsDiary(diary))
    assertEquals(allSkills, AgentTools.filter(diary, allSkills))

    val work = AgentFolder(
      AgentStore.WORK,
      AgentRecord(name = "งานของคุณ", description = "เลขางาน สรุปเอกสาร ประชุม และข้อมูลจากบริการที่ต่อไว้", icon = "briefcase"),
      builtIn = true,
    )
    assertFalse(AgentTools.allowsDiary(work))
    val workFiltered = AgentTools.filter(work, allSkills)
    assertTrue(workFiltered.none { it.action == NotesSearchActionHandler.ACTION })
    assertEquals(allSkills.filter { it.name != "search-notes" }, workFiltered)

    val builtInRestricted = diary.copy(agent = diary.agent.copy(tools = listOf("record-expense")))
    assertEquals(listOf("record-expense"), AgentTools.filter(builtInRestricted, allSkills).map { it.name })
  }

  @Test
  fun defenseInDepthBlocksNotesSearchWhenDiaryReadIsAbsent() {
    val folder = userFolder(
      tools = listOf(NotesSearchActionHandler.ACTION, "search-notes", "calendar.add"),
      memory = listOf(AgentMemory.Own),
    )
    assertFalse(AgentTools.allowsDiary(folder))
    assertEquals(listOf("add-appointment"), AgentTools.filter(folder, allSkills).map { it.name })
  }
}
