package com.bbpillow.haku.agent

import kotlin.random.Random
import okio.FileSystem
import okio.Path

/** An agent folder (P3.9): [id] names its file, [agent] is its AGENT.md. A [builtIn] folder can be renamed, not deleted. */
data class AgentFolder(val id: String, val agent: AgentRecord, val builtIn: Boolean = false)

/**
 * Agent folders as AGENT.md files under [root] (in production on `DataKeys.files`, D11 encrypted), one per folder,
 * named by id: names are Thai and change on rename. The two starting folders exist without a file until edited.
 * Settings like skills: "ลืมทุกอย่าง" leaves them (the folders' memories go with the rest of memory).
 */
class AgentStore(
  private val fs: FileSystem,
  private val root: Path,
  private val newId: () -> String = { Random.nextLong().toULong().toString(16) },
) {
  /** Built-in folders first, then the user's by name. */
  fun all(): List<AgentFolder> {
    val stored = if (fs.exists(root)) fs.list(root).filter { it.name.endsWith(EXT) }.mapNotNull { read(it.name.removeSuffix(EXT)) } else emptyList()
    val byId = stored.associateBy { it.id }
    return DEFAULTS.map { d -> byId[d.id]?.copy(builtIn = true) ?: d } +
      stored.filter { s -> DEFAULTS.none { it.id == s.id } }.sortedBy { it.agent.name }
  }

  fun get(id: String): AgentFolder? = all().firstOrNull { it.id == id }

  /** A name already in use gets " (2)", " (3)"…, so importing the same file twice gives folders the menu can tell apart. */
  fun create(agent: AgentRecord): AgentFolder {
    val taken = all().map { it.agent.name }.toSet()
    val name = (sequenceOf(agent.name) + generateSequence(2) { it + 1 }.map { "${agent.name} ($it)" }).first { it !in taken }
    val folder = AgentFolder(newId(), agent.copy(name = name))
    write(folder.id, folder.agent)
    return folder
  }

  /** Saves an edit (rename, new instructions…) of an existing folder; an unknown id is ignored. */
  fun put(id: String, agent: AgentRecord) {
    if (get(id) != null) write(id, agent)
  }

  /** Deletes a user folder; on a built-in one it puts the starting name and settings back. Falls back to the diary when it was selected. */
  fun remove(id: String) {
    if (!ID_RULE.matches(id)) return
    fs.delete(root / "$id$EXT", mustExist = false)
    if (selectedId() == id && DEFAULTS.none { it.id == id }) select(DIARY)
  }

  /** The folder the chat is in; the diary when none was picked or the picked one is gone. */
  fun selectedId(): String {
    val path = root / SELECTED
    val id = if (fs.exists(path)) runCatching { fs.read(path) { readUtf8() }.trim() }.getOrNull() else null
    return id?.takeIf { get(it) != null } ?: DIARY
  }

  fun select(id: String) {
    if (get(id) == null) return
    atomicWrite(root / SELECTED, id)
  }

  private fun write(id: String, agent: AgentRecord) {
    require(ID_RULE.matches(id)) { "bad agent id" }
    atomicWrite(root / "$id$EXT", AgentFormat.write(agent))
  }

  private fun atomicWrite(path: Path, content: String) {
    fs.createDirectories(root)
    val tmp = root / "${path.name}.tmp"
    fs.write(tmp) { writeUtf8(content) }
    fs.atomicMove(tmp, path)
  }

  // a file that no longer parses is left out rather than failing the whole list
  private fun read(id: String): AgentFolder? = runCatching {
    AgentFolder(id, AgentFormat.parse(fs.read(root / "$id$EXT") { readUtf8() }).agent)
  }.getOrNull()

  companion object {
    const val DIARY = "diary"
    const val WORK = "work"
    private const val EXT = ".md"
    private const val SELECTED = "selected"
    private val ID_RULE = Regex("[a-z0-9]{1,32}")

    val DEFAULTS = listOf(
      AgentFolder(
        DIARY,
        AgentRecord(
          name = "ไดอารี่ส่วนตัว",
          description = "ถามเรื่องที่บันทึกไว้ในไดอารี",
          icon = "book",
          memory = listOf(AgentMemory.Own, AgentMemory.DiaryRead),
        ),
        builtIn = true,
      ),
      AgentFolder(
        WORK,
        AgentRecord(name = "งานของคุณ", description = "เลขางาน สรุปเอกสาร ประชุม และข้อมูลจากบริการที่ต่อไว้", icon = "briefcase"),
        builtIn = true,
      ),
    )
  }
}
