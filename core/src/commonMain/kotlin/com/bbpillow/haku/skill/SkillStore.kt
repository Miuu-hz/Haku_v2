package com.bbpillow.haku.skill

import okio.FileSystem
import okio.Path

/** Persisted user-imported skills (D11 sealed storage). */
interface SkillRepository {
  fun all(): List<SkillRecord>
  fun put(skill: SkillRecord)
  fun setEnabled(name: String, enabled: Boolean)
  fun remove(name: String)
  fun clear()
}

/**
 * Validates untrusted `SKILL.md` imports and `https://` skill URLs before they reach [SkillStore].
 */
object SkillImportValidator {
  fun parseAndValidate(
    md: String,
    reservedNames: Set<String>,
    allowedActions: Set<String>,
  ): SkillRecord {
    val skill = SkillFormat.parse(md, SkillSource.IMPORTED)
    // a mention matches name, title and aliases, and the model sees '-' as '_': none of them may pass for a built-in
    val reserved = reservedNames.map(::mentionKey).toSet()
    (listOf(skill.name, skill.title) + skill.aliases).firstOrNull { mentionKey(it) in reserved }?.let {
      throw IllegalArgumentException("ชื่อทักษะ '$it' ซ้ำกับทักษะที่มีอยู่แล้ว")
    }
    require(skill.action in allowedActions) { "ไม่รองรับคำสั่ง '${skill.action}'" }
    return skill.copy(source = SkillSource.IMPORTED, server = null, readOnly = false)
  }

  private fun mentionKey(s: String): String = s.trim().lowercase().replace('-', '_')

  /** Accepts only `https://` URLs with a non-blank host and no userinfo (`user@host`). */
  fun validateUrl(raw: String): String {
    val trimmed = raw.trim()
    require(trimmed.startsWith("https://", ignoreCase = true)) { "ต้องใช้ลิงก์ https:// เท่านั้น" }
    val afterScheme = trimmed.substring(8)
    val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    require('@' !in authority) { "ลิงก์ต้องไม่มีข้อมูลผู้ใช้ (userinfo)" }
    val host = authority.substringBefore(':').trim()
    require(host.isNotBlank()) { "ไม่พบชื่อโฮสต์ในลิงก์" }
    return "https://$afterScheme"
  }

  /** Extracts the destination host for the pre-fetch confirmation dialog, or null if invalid. */
  fun extractHost(raw: String): String? = runCatching {
    val validated = validateUrl(raw)
    validated.substring(8).substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
  }.getOrNull()

  fun isRedirectStatus(statusCode: Int): Boolean = statusCode in 300..399
}

/**
 * File-backed [SkillRepository] over [fs] (in production, `DataKeys.files` for D11 encryption).
 *
 * One file per imported skill under [root], written via temp file + atomic move.
 */
class SkillStore(
  private val fs: FileSystem,
  private val root: Path,
) : SkillRepository {

  override fun all(): List<SkillRecord> {
    if (!fs.exists(root)) return emptyList()
    return fs.list(root)
      .filter { it.name.endsWith(EXT) }
      .mapNotNull { read(it) }
      .sortedBy { it.name }
  }

  override fun put(skill: SkillRecord) {
    val normalized = skill.copy(source = SkillSource.IMPORTED, server = null)
    write(pathOf(normalized.name), normalized)
  }

  override fun setEnabled(name: String, enabled: Boolean) {
    if (!SkillRecord.NAME_RULE.matches(name)) return
    val path = pathOf(name)
    val existing = read(path) ?: return
    if (existing.enabled == enabled) return
    write(path, existing.copy(enabled = enabled))
  }

  override fun remove(name: String) {
    if (!SkillRecord.NAME_RULE.matches(name)) return
    fs.delete(pathOf(name), mustExist = false)
  }

  override fun clear() {
    if (!fs.exists(root)) return
    fs.list(root)
      .filter { it.name.endsWith(EXT) }
      .forEach { fs.delete(it, mustExist = false) }
  }

  private fun pathOf(name: String): Path = root / "$name$EXT"

  private fun write(path: Path, skill: SkillRecord) {
    fs.createDirectories(root)
    val content = "enabled: ${skill.enabled}\n${SkillFormat.write(skill)}"
    val tmp = root / "${path.name}.tmp"
    fs.write(tmp) { writeUtf8(content) }
    fs.atomicMove(tmp, path)
  }

  private fun read(path: Path): SkillRecord? = runCatching {
    if (!fs.exists(path)) return null
    val raw = fs.read(path) { readUtf8() }.replace("\r\n", "\n")
    val hasEnabled = raw.startsWith("enabled:")
    val enabled = if (hasEnabled) raw.substringBefore('\n').substringAfter(':').trim() == "true" else true
    val md = if (hasEnabled) raw.substringAfter('\n') else raw
    SkillFormat.parse(md, SkillSource.IMPORTED).copy(enabled = enabled, server = null)
  }.getOrNull()

  companion object {
    private const val EXT = ".md"
  }
}
