package com.bbpillow.haku.agent

import com.bbpillow.haku.language.TokenEstimator
import com.bbpillow.haku.page.CategoryRecord

/** One entry of `memory:` in AGENT.md (P3.9). */
sealed interface AgentMemory {
  /** The folder's own memory (its chats, tool results, documents). */
  data object Own : AgentMemory

  /** `diary:read`: may read the diary; nothing writes to it from a folder. */
  data object DiaryRead : AgentMemory

  /** `category:ธุรกิจ/บริหาร`: the pages of that category and every category under it (plan M4). */
  data class Category(val path: List<String>) : AgentMemory
}

/** An agent folder, as AGENT.md holds it. [instructions] is the body under the frontmatter: the folder's standing prompt. */
data class AgentRecord(
  val name: String,
  val description: String,
  val tools: List<String> = emptyList(),
  val model: String = DEFAULT_MODEL,
  val icon: String? = null,
  val memory: List<AgentMemory> = listOf(AgentMemory.Own),
  val minContext: Int? = null,
  val instructions: String = "",
) {
  val instructionTokens: Int get() = TokenEstimator.estimate(instructions)

  companion object {
    const val DEFAULT_MODEL = "default"
  }
}

/** What an import kept and what it left out, so the user is told (P3.9: CLI tools such as Read/Bash do not exist in Haku). */
data class AgentImport(val agent: AgentRecord, val droppedTools: List<String>, val skipped: List<String>)

/**
 * AGENT.md: Claude Code subagent format (`name`, `description`, `tools`, `model` + body = system prompt) plus Haku keys
 * `icon`, `memory`, `min_context`. A CLI agent file imports as is; keys Haku does not know are skipped and listed.
 */
object AgentFormat {
  private val KNOWN_KEYS = setOf("name", "description", "tools", "model", "icon", "memory", "min_context")

  // Claude Code model names mean nothing on the phone: the folder uses the phone's model
  private val CLI_MODELS = setOf("inherit", "sonnet", "opus", "haiku", "fable")

  /**
   * [hakuTools] = the actions this phone has (skill actions such as `calendar.add`); `mcp:` tools are kept, the gate
   * checks them when called. Null keeps every tool (used when reading Haku's own files back).
   */
  fun parse(md: String, hakuTools: Set<String>? = null): AgentImport {
    val text = md.replace("\r\n", "\n").trimStart('﻿')
    require(text.startsWith("---\n")) { "AGENT.md ต้องขึ้นต้นด้วย --- (frontmatter)" }
    val end = text.indexOf("\n---", 4)
    require(end > 0) { "AGENT.md ไม่มี --- ปิดท้าย frontmatter" }
    val meta = linkedMapOf<String, String>()
    for (line in text.substring(4, end).lines()) {
      if (':' !in line || line.trimStart().startsWith("#")) continue
      meta[line.substringBefore(':').trim()] = stripComment(line.substringAfter(':')).trim()
    }
    fun key(k: String) = requireNotNull(meta[k]?.takeIf { it.isNotBlank() }) { "AGENT.md ต้องมีช่อง '$k'" }
    val skipped = meta.keys.filter { it !in KNOWN_KEYS }.toMutableList()

    val allTools = list(meta["tools"])
    val (tools, dropped) = if (hakuTools == null) allTools to emptyList() else allTools.partition { it.startsWith("mcp:") || it in hakuTools }
    val memory = list(meta["memory"]).mapNotNull { raw -> memoryEntry(raw) ?: null.also { skipped += "memory: $raw" } }
    val model = meta["model"]?.takeIf { it.isNotBlank() }?.let { if (it.lowercase() in CLI_MODELS) AgentRecord.DEFAULT_MODEL else it }
      ?: AgentRecord.DEFAULT_MODEL
    return AgentImport(
      AgentRecord(
        name = key("name"),
        description = key("description"),
        tools = tools,
        model = model,
        icon = meta["icon"]?.takeIf { it.isNotBlank() },
        memory = memory.ifEmpty { listOf(AgentMemory.Own) },
        minContext = meta["min_context"]?.toIntOrNull(),
        instructions = text.substring(end + 4).trim(),
      ),
      droppedTools = dropped,
      skipped = skipped,
    )
  }

  /** Up to this many tokens of standing prompt: it rides on every general answer within E2B's context. */
  const val MAX_INSTRUCTION_TOKENS = 1000

  /** An AGENT.md the user picked: [parse] plus the limits a folder must meet. Throws with a Thai message. */
  fun import(md: String, hakuTools: Set<String>): AgentImport {
    val imported = parse(md, hakuTools)
    val tokens = imported.agent.instructionTokens
    require(tokens <= MAX_INSTRUCTION_TOKENS) { "คำสั่งประจำยาว $tokens โทเค็น เกิน $MAX_INSTRUCTION_TOKENS ตัดให้สั้นลงก่อน" }
    require(imported.agent.name.length <= MAX_NAME) { "ชื่อแฟ้มยาวเกิน $MAX_NAME ตัวอักษร" }
    return imported
  }

  private const val MAX_NAME = 40
  private const val EXPORT_EXT = ".md"
  private const val MAX_EXPORT_STEM = 50
  private val UNSAFE_FILE_CHARS = Regex("""[\u0000-\u001F\u007F-\u009F/\\:*?"<>|]""")
  private val MULTI_SPACE = Regex("""\s+""")
  private val MULTI_HYPHEN = Regex("""-+""")

  /** Safe `.md` filename for exporting [folderName] via a document picker; keeps Thai and Unicode letters. */
  fun exportFileName(folderName: String): String {
    var stem = folderName.trim()
    while (stem.endsWith(EXPORT_EXT, ignoreCase = true)) {
      stem = stem.dropLast(EXPORT_EXT.length).trimEnd()
    }
    stem = stem
      .replace(UNSAFE_FILE_CHARS, "-")
      .replace(MULTI_SPACE, " ")
      .replace(MULTI_HYPHEN, "-")
      .trim { it == '.' || it == '-' || it.isWhitespace() }
    if (stem.length > MAX_EXPORT_STEM) {
      stem = stem.take(MAX_EXPORT_STEM)
      // Do not split a UTF-16 surrogate pair when truncating supplementary characters.
      if (stem.isNotEmpty() && stem.last().isHighSurrogate()) stem = stem.dropLast(1)
      stem = stem.trimEnd { it == '.' || it == '-' || it.isWhitespace() }
    }
    return stem.ifEmpty { "agent" } + EXPORT_EXT
  }

  /** What the user is told after an import: what was left out, so a CLI agent's missing tools are not a surprise. */
  fun importNote(imported: AgentImport, missingCategories: List<String>): String = buildString {
    append("เพิ่มแฟ้ม \"${imported.agent.name}\" แล้ว")
    if (imported.droppedTools.isNotEmpty()) append(" · ตัดเครื่องมือที่ Haku ไม่มี: ${imported.droppedTools.joinToString()}")
    if (imported.skipped.isNotEmpty()) append(" · ข้าม: ${imported.skipped.joinToString()}")
    if (missingCategories.isNotEmpty()) append(" · ยังไม่มีหมวด: ${missingCategories.joinToString()}")
  }

  fun write(a: AgentRecord): String = buildString {
    appendLine("---")
    appendLine("name: ${oneLine(a.name)}")
    appendLine("description: ${oneLine(a.description)}")
    appendLine("tools: [${a.tools.joinToString(", ") { oneLine(it) }}]")
    appendLine("model: ${oneLine(a.model)}")
    a.icon?.let { appendLine("icon: ${oneLine(it)}") }
    appendLine("memory: [${a.memory.joinToString(", ") { memoryText(it) }}]")
    a.minContext?.let { appendLine("min_context: $it") }
    appendLine("---")
    append(a.instructions)
  }

  /** The category ids [memory] points at, each path walked from the top level by name, plus the paths no category matches. */
  fun resolveCategories(memory: List<AgentMemory>, categories: List<CategoryRecord>): Pair<Set<String>, List<String>> {
    val ids = mutableSetOf<String>()
    val missing = mutableListOf<String>()
    for (m in memory.filterIsInstance<AgentMemory.Category>()) {
      var at: String? = null
      val found = m.path.all { name -> categories.firstOrNull { it.parentId == at && key(it.name) == key(name) }?.also { at = it.id } != null }
      if (found) ids += at!! else missing += m.path.joinToString("/")
    }
    return ids to missing
  }

  /** Case- and space-tolerant: "การ ตลาด" and "การตลาด" are the same category. */
  private fun key(name: String) = name.filterNot { it.isWhitespace() }.lowercase()

  /** One short line for the paths [resolveCategories] could not find; null when none. */
  fun missingNotice(missing: List<String>): String? =
    if (missing.isEmpty()) null else "ไม่พบหมวด " + missing.joinToString(", ")

  private fun memoryEntry(raw: String): AgentMemory? = when {
    raw == "own" -> AgentMemory.Own
    raw == "diary:read" -> AgentMemory.DiaryRead
    raw.startsWith("category:") -> raw.removePrefix("category:").split('/').map { it.trim() }.filter { it.isNotEmpty() }
      .takeIf { it.isNotEmpty() }?.let { AgentMemory.Category(it) }
    else -> null
  }

  private fun memoryText(m: AgentMemory): String = when (m) {
    AgentMemory.Own -> "own"
    AgentMemory.DiaryRead -> "diary:read"
    is AgentMemory.Category -> "category:" + m.path.joinToString("/") { oneLine(it).replace(",", " ") }
  }

  /** `[a, b]` (Haku) or `a, b` (Claude Code). */
  private fun list(raw: String?): List<String> =
    raw.orEmpty().trim().removePrefix("[").removeSuffix("]").split(',').map { it.trim().trim('"', '\'') }.filter { it.isNotEmpty() }

  // "memory: [own] # comment": a # after a space starts a comment, as in YAML
  private fun stripComment(v: String): String = v.indexOf(" #").let { if (it >= 0) v.substring(0, it) else v }

  private fun oneLine(s: String): String = s.replace('\r', ' ').replace('\n', ' ')
}
