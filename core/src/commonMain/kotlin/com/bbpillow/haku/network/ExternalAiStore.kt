package com.bbpillow.haku.network

import com.bbpillow.haku.skill.McpKeys
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * URL validation for the external AI connector (commonMain, pure Kotlin).
 * Requires `https://` only and rejects embedded credentials or secret query params via [McpKeys].
 */
object ExternalAiUrls {
  /** Validates and trims [raw], throwing [IllegalArgumentException] with a Thai message if unsafe. */
  fun validateBaseUrl(raw: String): String {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "กรุณาใส่ URL ของบริการ AI ภายนอก" }
    require(trimmed.none { it.isISOControl() || it.isWhitespace() }) { "URL มีอักขระที่ใช้ไม่ได้" }
    require(trimmed.lowercase().startsWith("https://")) { "ต้องใช้ https:// เท่านั้น" }
    require(!McpKeys.urlHoldsSecret(trimmed)) { "อย่าใส่กุญแจใน URL ให้ใส่ในช่องกุญแจแทน" }
    val authority = trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    val host = if (authority.startsWith("[")) {
      authority.substringAfter('[').substringBefore(']', "")
    } else {
      authority.substringBefore(':')
    }
    require(host.isNotBlank()) { "ไม่พบชื่อโฮสต์ใน URL" }
    return trimmed
  }

  /** Lowercase host (with non-default port if present) from a validated URL. */
  fun hostOf(url: String): String = ConnectionRecord.hostAndPath(url).first
}

/**
 * File-backed [ExternalAiConfigRepository] over [fs] (in production, `DataKeys.files` for D11 sealed storage).
 * Written via temp file + atomic move; not thread-safe (callers serialize on the capture/DB dispatcher).
 */
class ExternalAiConfigStore(
  private val fs: FileSystem,
  private val path: Path,
) : ExternalAiConfigRepository {

  override fun load(): ExternalAiConfig? = runCatching {
    if (!fs.exists(path)) return null
    val kv = fs.read(path) { readUtf8() }.lines().mapNotNull { line ->
      line.indexOf('=').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1) }
    }.toMap()
    val rawUrl = kv[KEY_BASE_URL] ?: return null
    val baseUrl = ExternalAiUrls.validateBaseUrl(rawUrl)
    val model = kv[KEY_MODEL]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val enabled = kv[KEY_ENABLED] == "true"
    ExternalAiConfig(baseUrl = baseUrl, model = model, enabled = enabled)
  }.getOrNull()

  override fun save(config: ExternalAiConfig) {
    val baseUrl = ExternalAiUrls.validateBaseUrl(config.baseUrl)
    val model = config.model.trim()
    require(model.isNotEmpty() && model.none { it == '\r' || it == '\n' || it.isISOControl() }) {
      "กรุณาระบุชื่อโมเดลให้ถูกต้อง"
    }
    val content = listOf(
      KEY_BASE_URL to baseUrl,
      KEY_MODEL to model,
      KEY_ENABLED to config.enabled.toString(),
    ).joinToString("\n", postfix = "\n") { (k, v) -> "$k=$v" }
    atomicWrite(fs, path, content)
  }

  override fun clear() {
    fs.delete(path, mustExist = false)
  }

  private companion object {
    const val KEY_BASE_URL = "baseUrl"
    const val KEY_MODEL = "model"
    const val KEY_ENABLED = "enabled"
  }
}

/**
 * File-backed [ExternalAiKeyRepository] over [fs] (in production, `DataKeys.files` for D11 sealed storage).
 * Stored separately from config; keys are never logged or included in exception messages.
 */
class ExternalAiKeyStore(
  private val fs: FileSystem,
  private val path: Path,
) : ExternalAiKeyRepository {

  override fun load(): String? = runCatching {
    if (!fs.exists(path)) return null
    McpKeys.clean(fs.read(path) { readUtf8() })?.takeIf(McpKeys::isUsable)
  }.getOrNull()

  override fun save(key: String) {
    val cleaned = McpKeys.clean(key)
    require(cleaned != null && McpKeys.isUsable(cleaned)) { "กุญแจ API มีอักขระที่ใช้ไม่ได้" }
    atomicWrite(fs, path, cleaned)
  }

  override fun clear() {
    fs.delete(path, mustExist = false)
  }
}

private fun atomicWrite(fs: FileSystem, path: Path, content: String) {
  val parent = path.parent
  if (parent != null) fs.createDirectories(parent)
  val tmp = if (parent != null) parent / "${path.name}.tmp" else "${path.name}.tmp".toPath()
  fs.write(tmp) { writeUtf8(content) }
  fs.atomicMove(tmp, path)
}
