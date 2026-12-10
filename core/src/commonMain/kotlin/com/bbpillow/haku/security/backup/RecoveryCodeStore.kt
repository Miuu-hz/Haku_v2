package com.bbpillow.haku.security.backup

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

enum class RecoveryCodeKind {
  GENERATED_WORDS,
  CUSTOM_PASSPHRASE,
}

data class RecoveryCodeRecord(
  val code: String,
  val kind: RecoveryCodeKind,
  val createdUtcMs: Long,
)

interface RecoveryCodeRepository {
  fun load(): RecoveryCodeRecord?
  fun save(record: RecoveryCodeRecord)
  fun clear()
}

/**
 * Persists the device's backup recovery code using atomic temp-file replacement.
 * In production, [fs] is [com.bbpillow.haku.security.SealedFileSystem] so the file is sealed at rest.
 */
class RecoveryCodeStore(
  private val fs: FileSystem,
  private val file: Path,
) : RecoveryCodeRepository {
  override fun load(): RecoveryCodeRecord? {
    if (!fs.exists(file)) return null
    val kv = runCatching {
      fs.read(file) { readUtf8() }
        .lines()
        .mapNotNull { line ->
          line.indexOf('=').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1) }
        }
        .toMap()
    }.getOrNull() ?: return null

    if (kv["version"] != CURRENT_VERSION) return null
    val kind = RecoveryCodeKind.entries.firstOrNull { it.name == kv["kind"] } ?: return null
    val createdUtcMs = kv["created_utc_ms"]?.toLongOrNull() ?: return null
    val code = kv["code_b64"]?.decodeBase64()?.utf8()?.takeIf { it.isNotEmpty() } ?: return null
    return RecoveryCodeRecord(code = code, kind = kind, createdUtcMs = createdUtcMs)
  }

  override fun save(record: RecoveryCodeRecord) {
    val content = listOf(
      "version" to CURRENT_VERSION,
      "kind" to record.kind.name,
      "created_utc_ms" to record.createdUtcMs.toString(),
      "code_b64" to record.code.encodeUtf8().base64(),
    ).joinToString("\n", postfix = "\n") { (k, v) -> "$k=$v" }

    file.parent?.let { fs.createDirectories(it) }
    val tmp = tempPath()
    fs.write(tmp) { writeUtf8(content) }
    fs.atomicMove(tmp, file)
  }

  override fun clear() {
    fs.delete(tempPath(), mustExist = false)
    fs.delete(file, mustExist = false)
  }

  private fun tempPath(): Path = file.parent?.let { it / "${file.name}.tmp" } ?: "${file.name}.tmp".toPath()

  private companion object {
    const val CURRENT_VERSION = "1"
  }
}
