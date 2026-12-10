package com.bbpillow.haku.agent

import com.bbpillow.haku.action.NotesSearchActionHandler
import com.bbpillow.haku.skill.SkillRecord

/**
 * Pure allow-list filtering of local skills and MCP tools for an [AgentFolder] (P3.9).
 * Enforces both the folder's `tools:` allow-list and its `memory:` diary-read permission.
 */
object AgentTools {
  private const val MCP_PREFIX = "mcp:"

  fun allowsDiary(folder: AgentFolder): Boolean = AgentMemory.DiaryRead in folder.agent.memory

  fun filter(folder: AgentFolder, skills: List<SkillRecord>): List<SkillRecord> {
    val allowAll = folder.builtIn && folder.agent.tools.isEmpty()
    if (!allowAll && folder.agent.tools.isEmpty()) return emptyList()

    val entries = folder.agent.tools.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
    if (!allowAll && entries.isEmpty()) return emptyList()

    val diaryAllowed = allowsDiary(folder)
    return skills.filter { skill ->
      skill.enabled &&
        (diaryAllowed || !isDiarySkill(skill)) &&
        (allowAll || entries.any { entry -> matches(entry, skill) })
    }
  }

  // Defense-in-depth: a folder without DiaryRead cannot read diary entries even if tools lists notes.search.
  private fun isDiarySkill(skill: SkillRecord): Boolean =
    skill.server == null && skill.action.equals(NotesSearchActionHandler.ACTION, ignoreCase = true)

  private fun matches(entry: String, skill: SkillRecord): Boolean {
    val server = skill.server
    if (server == null) {
      return entry.equals(skill.name, ignoreCase = true) || entry.equals(skill.action, ignoreCase = true)
    }
    if (!entry.startsWith(MCP_PREFIX, ignoreCase = true)) return false
    val spec = entry.substring(MCP_PREFIX.length)
    if (spec.equals(server, ignoreCase = true)) return true
    if (!spec.startsWith("$server.", ignoreCase = true)) return false
    val tool = spec.substring(server.length + 1)
    return tool == "*" ||
      tool.equals(skill.name, ignoreCase = true) ||
      tool.replace('_', '-').equals(skill.name, ignoreCase = true)
  }
}
