package com.bbpillow.haku.security.backup

import kotlinx.coroutines.CancellationException
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import okio.EOFException
import okio.Path
import okio.Source
import okio.Timeout
import okio.buffer

sealed interface BackupPrefValue {
  data class Bool(val value: Boolean) : BackupPrefValue
  data class IntVal(val value: Int) : BackupPrefValue
  data class LongVal(val value: Long) : BackupPrefValue
  data class FloatVal(val value: Float) : BackupPrefValue
  data class Str(val value: String) : BackupPrefValue
  data class StrSet(val value: Set<String>) : BackupPrefValue
}

data class BackupManifestRecord(
  val manifestVersion: Int = CURRENT_VERSION,
  val createdUtcMs: Long,
  val appVersionCode: Int,
  val hasDb: Boolean,
  val dbKeyHex: String,
  val prefs: Map<String, Map<String, BackupPrefValue>>,
  val includesAttachments: Boolean = false,
) {
  companion object {
    const val CURRENT_VERSION = 1
  }
}

/** Counts of files written and unreadable attachment files skipped during [BackupArchive.writeFilesBestEffort]. */
data class BackupFilesWriteOutput(
  val writtenFiles: Int,
  val writtenAttachments: Int,
  val skippedFiles: Int,
  val skippedAttachments: Int,
)

object BackupPaths {
  const val ATTACHMENTS_ROOT = "attachments"

  val INCLUDED_FILE_ROOTS: Set<String> = setOf(
    "profile.txt",
    "memory",
    "summaries",
    "agents",
    "skills",
    "mcp",
    "external-ai/config",
    ATTACHMENTS_ROOT,
  )

  val EXCLUDED_PREFIXES: Set<String> = setOf(
    "mcp-keys",
    "external-ai/key",
    "entitlement.txt",
    "profileInstalled",
  )

  const val PC_CONNECT_STORE = "pc_connect"
  const val PC_CONNECT_PHONE_ID_KEY = "phone_id"

  val ALLOWED_PREF_STORES: List<String> = listOf(
    "llm_settings",
    "capture",
    "haku-brief",
    "notification_apps",
    "actions",
    "haku-habit-nudges",
  )

  /**
   * Explicit per-store key allowlist for stores that must never be backed up or wiped wholesale (e.g. `pc_connect`,
   * where pairing secrets and enabled flags live alongside the Haku ID).
   */
  val ALLOWED_PREF_KEYS: Map<String, Set<String>> = mapOf(
    PC_CONNECT_STORE to setOf(PC_CONNECT_PHONE_ID_KEY),
  )

  val ALL_BACKUP_PREF_STORES: List<String> = ALLOWED_PREF_STORES + ALLOWED_PREF_KEYS.keys

  fun isAllowedPrefEntry(storeName: String, key: String): Boolean {
    val keyAllowlist = ALLOWED_PREF_KEYS[storeName]
    if (keyAllowlist != null) return key in keyAllowlist
    return storeName in ALLOWED_PREF_STORES
  }

  /** Keep the existing local Haku ID if this phone already has a pairing in `pc_connect`. */
  fun shouldKeepLocalPhoneId(localPhoneId: String?, enabled: Boolean?, allKeys: Set<String>): Boolean {
    if (localPhoneId.isNullOrBlank()) return false
    if (enabled == true) return true
    return allKeys.any { it != PC_CONNECT_PHONE_ID_KEY && it != "enabled" }
  }

  private val EXACT_FILE_ROOTS = setOf("profile.txt", "external-ai/config")
  private val DIR_ROOTS = setOf("memory", "summaries", "agents", "skills", "mcp", ATTACHMENTS_ROOT)

  fun isAttachmentPath(relPath: String): Boolean = relPath.startsWith("$ATTACHMENTS_ROOT/")

  fun isAllowedRestoreFile(relPath: String): Boolean {
    if (relPath.isEmpty() || relPath.startsWith('/') || relPath.contains('\\')) return false
    if (relPath.any { it.isISOControl() }) return false
    if (relPath.endsWith(".tmp") || relPath.endsWith(".sealtmp")) return false
    val segments = relPath.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
    if (EXCLUDED_PREFIXES.any { relPath == it || relPath.startsWith("$it/") }) return false
    if (relPath in EXACT_FILE_ROOTS) return true
    return DIR_ROOTS.any { relPath.startsWith("$it/") }
  }
}

object BackupArchive {
  const val ENTRY_END: Byte = 0x00
  const val ENTRY_MANIFEST: Byte = 0x01
  const val ENTRY_DB: Byte = 0x02
  const val ENTRY_FILE: Byte = 0x03
  const val MAX_MANIFEST_BYTES = 1 * 1024 * 1024L
  const val MAX_FILE_BYTES = 64L * 1024 * 1024
  const val MAX_DB_BYTES = 4L * 1024 * 1024 * 1024
  const val MAX_FILE_COUNT = 50_000
  internal const val DB_ENTRY_PATH = "haku.db"

  fun encodeManifest(manifest: BackupManifestRecord): ByteArray {
    validateManifestFields(manifest)
    val lines = ArrayList<String>()
    lines += "manifestVersion=${manifest.manifestVersion}"
    lines += "createdUtcMs=${manifest.createdUtcMs}"
    lines += "appVersionCode=${manifest.appVersionCode}"
    lines += "hasDb=${manifest.hasDb}"
    lines += "dbKeyHex=${manifest.dbKeyHex}"
    if (manifest.includesAttachments) {
      lines += "includesAttachments=true"
    }
    appendPrefLines(manifest.prefs, lines)
    return lines.joinToString("\n", postfix = "\n").encodeToByteArray()
  }

  fun decodeManifest(bytes: ByteArray): BackupManifestRecord {
    val text = bytes.decodeToString()
    var version: Int? = null
    var createdUtcMs: Long? = null
    var appVersionCode: Int? = null
    var hasDb: Boolean? = null
    var dbKeyHex: String? = null
    var includesAttachments = false
    val prefs = LinkedHashMap<String, MutableMap<String, BackupPrefValue>>()

    for (line in text.lineSequence()) {
      if (line.isEmpty()) continue
      val eq = line.indexOf('=')
      if (eq <= 0) throw BackupFormatException("Malformed manifest line")
      val key = line.substring(0, eq)
      val value = line.substring(eq + 1)
      when (key) {
        "manifestVersion" -> version = value.toIntOrNull() ?: throw BackupFormatException("Invalid manifestVersion")
        "createdUtcMs" -> createdUtcMs = value.toLongOrNull() ?: throw BackupFormatException("Invalid createdUtcMs")
        "appVersionCode" -> appVersionCode = value.toIntOrNull() ?: throw BackupFormatException("Invalid appVersionCode")
        "hasDb" -> hasDb = when (value) {
          "true" -> true
          "false" -> false
          else -> throw BackupFormatException("Invalid hasDb")
        }
        "dbKeyHex" -> dbKeyHex = value
        "includesAttachments" -> includesAttachments = when (value) {
          "true" -> true
          "false" -> false
          else -> throw BackupFormatException("Invalid includesAttachments")
        }
        "pref" -> decodePrefLine(value, prefs)
      }
    }

    val record = BackupManifestRecord(
      manifestVersion = version ?: throw BackupFormatException("Missing manifestVersion"),
      createdUtcMs = createdUtcMs ?: throw BackupFormatException("Missing createdUtcMs"),
      appVersionCode = appVersionCode ?: throw BackupFormatException("Missing appVersionCode"),
      hasDb = hasDb ?: throw BackupFormatException("Missing hasDb"),
      dbKeyHex = dbKeyHex ?: throw BackupFormatException("Missing dbKeyHex"),
      prefs = prefs,
      includesAttachments = includesAttachments,
    )
    validateManifestFields(record)
    return record
  }

  fun encodePrefs(prefs: Map<String, Map<String, BackupPrefValue>>): ByteArray {
    val lines = ArrayList<String>()
    appendPrefLines(prefs, lines)
    return if (lines.isEmpty()) ByteArray(0) else lines.joinToString("\n", postfix = "\n").encodeToByteArray()
  }

  fun decodePrefs(bytes: ByteArray): Map<String, Map<String, BackupPrefValue>> {
    if (bytes.isEmpty()) return emptyMap()
    val prefs = LinkedHashMap<String, MutableMap<String, BackupPrefValue>>()
    for (line in bytes.decodeToString().lineSequence()) {
      if (line.isEmpty()) continue
      if (!line.startsWith("pref=")) throw BackupFormatException("Malformed pref line")
      decodePrefLine(line.removePrefix("pref="), prefs)
    }
    return prefs
  }

  private fun validateManifestFields(manifest: BackupManifestRecord) {
    if (manifest.manifestVersion != BackupManifestRecord.CURRENT_VERSION) {
      throw BackupFormatException("Unsupported manifestVersion: ${manifest.manifestVersion}")
    }
    if (manifest.hasDb) {
      val hex = manifest.dbKeyHex
      if (hex.length != 64 || !hex.all { it in '0'..'9' || it in 'a'..'f' }) {
        throw BackupFormatException("Invalid dbKeyHex")
      }
    } else if (manifest.dbKeyHex.isNotEmpty()) {
      throw BackupFormatException("Unexpected dbKeyHex when hasDb=false")
    }
  }

  private fun appendPrefLines(prefs: Map<String, Map<String, BackupPrefValue>>, out: MutableList<String>) {
    for ((storeName, entries) in prefs) {
      if (storeName.isEmpty() || storeName.any { it == '|' || it == '\n' || it == '\r' }) {
        throw BackupFormatException("Invalid pref store name")
      }
      for ((prefKey, prefVal) in entries) {
        if (!BackupPaths.isAllowedPrefEntry(storeName, prefKey)) continue
        val keyB64 = prefKey.encodeUtf8().base64()
        val (typeTag, encoded) = when (prefVal) {
          is BackupPrefValue.Bool -> "B" to prefVal.value.toString()
          is BackupPrefValue.IntVal -> "I" to prefVal.value.toString()
          is BackupPrefValue.LongVal -> "L" to prefVal.value.toString()
          is BackupPrefValue.FloatVal -> "F" to prefVal.value.toRawBits().toString()
          is BackupPrefValue.Str -> "S" to prefVal.value.encodeUtf8().base64()
          is BackupPrefValue.StrSet -> "T" to prefVal.value.joinToString(",") { it.encodeUtf8().base64() }
        }
        out += "pref=$storeName|$keyB64|$typeTag|$encoded"
      }
    }
  }

  private fun decodePrefLine(raw: String, out: MutableMap<String, MutableMap<String, BackupPrefValue>>) {
    val parts = raw.split('|', limit = 4)
    if (parts.size != 4) throw BackupFormatException("Malformed pref entry")
    val (storeName, keyB64, typeTag, encoded) = parts
    val prefKey = keyB64.decodeBase64()?.utf8() ?: throw BackupFormatException("Invalid pref key base64")
    if (!BackupPaths.isAllowedPrefEntry(storeName, prefKey)) return
    val value: BackupPrefValue = when (typeTag) {
      "B" -> when (encoded) {
        "true" -> BackupPrefValue.Bool(true)
        "false" -> BackupPrefValue.Bool(false)
        else -> throw BackupFormatException("Invalid bool pref")
      }
      "I" -> BackupPrefValue.IntVal(encoded.toIntOrNull() ?: throw BackupFormatException("Invalid int pref"))
      "L" -> BackupPrefValue.LongVal(encoded.toLongOrNull() ?: throw BackupFormatException("Invalid long pref"))
      "F" -> BackupPrefValue.FloatVal(
        Float.fromBits(encoded.toIntOrNull() ?: throw BackupFormatException("Invalid float pref")),
      )
      "S" -> BackupPrefValue.Str(
        encoded.decodeBase64()?.utf8() ?: throw BackupFormatException("Invalid string pref base64"),
      )
      "T" -> {
        val set = if (encoded.isEmpty()) {
          emptySet()
        } else {
          encoded.split(',').mapTo(LinkedHashSet()) { elem ->
            elem.decodeBase64()?.utf8() ?: throw BackupFormatException("Invalid string-set pref base64")
          }
        }
        BackupPrefValue.StrSet(set)
      }
      else -> throw BackupFormatException("Unknown pref type: $typeTag")
    }
    out.getOrPut(storeName) { LinkedHashMap() }[prefKey] = value
  }

  /**
   * Streams [entries] into [writer]. Only attachment paths (`attachments/...`) are best-effort on read/size errors
   * (non-attachment read errors still abort); `.bin` originals are counted separately from extracted `.txt` files.
   */
  fun writeFilesBestEffort(
    writer: BackupArchiveWriter,
    entries: List<Pair<String, Path>>,
    readPlainBytes: (Path) -> ByteArray,
    sourceOf: (ByteArray) -> Source = { Buffer().write(it) },
    onReadError: (relPath: String, error: Throwable) -> Unit = { _, _ -> },
  ): BackupFilesWriteOutput {
    var writtenFiles = 0
    var writtenAttachments = 0
    var skippedFiles = 0
    var skippedAttachments = 0

    for ((relPath, path) in entries) {
      if (!BackupPaths.isAllowedRestoreFile(relPath)) continue
      val isAttachment = BackupPaths.isAttachmentPath(relPath)
      val isAttachmentOriginal = isAttachment && relPath.endsWith(".bin")
      val plain = try {
        readPlainBytes(path)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (!isAttachment) throw e
        onReadError(relPath, e)
        skippedFiles++
        if (isAttachmentOriginal) skippedAttachments++
        continue
      }
      if (plain.size.toLong() > MAX_FILE_BYTES) {
        val err = BackupFormatException("File size out of bounds: ${plain.size}")
        if (!isAttachment) throw err
        onReadError(relPath, err)
        skippedFiles++
        if (isAttachmentOriginal) skippedAttachments++
        continue
      }
      sourceOf(plain).use { src ->
        writer.writeFile(relPath, plain.size.toLong(), src)
      }
      writtenFiles++
      if (isAttachmentOriginal) writtenAttachments++
    }

    return BackupFilesWriteOutput(
      writtenFiles = writtenFiles,
      writtenAttachments = writtenAttachments,
      skippedFiles = skippedFiles,
      skippedAttachments = skippedAttachments,
    )
  }
}

class BackupArchiveWriter(private val sink: BufferedSink) {
  private var manifestWritten = false
  private var expectsDb = false
  private var dbWritten = false
  private var fileCount = 0
  private var finished = false
  private val seenPaths = HashSet<String>()

  fun writeManifest(manifest: BackupManifestRecord) {
    check(!finished && !manifestWritten) { "Manifest must be written first and once" }
    val bytes = BackupArchive.encodeManifest(manifest)
    if (bytes.size > BackupArchive.MAX_MANIFEST_BYTES) {
      throw BackupFormatException("Manifest exceeds max size")
    }
    writeEntryHeader(BackupArchive.ENTRY_MANIFEST, "", bytes.size.toLong())
    sink.write(bytes)
    manifestWritten = true
    expectsDb = manifest.hasDb
  }

  fun writeDb(sizeBytes: Long, source: Source) {
    check(!finished && manifestWritten && expectsDb && !dbWritten) { "Invalid state for writeDb" }
    if (sizeBytes !in 0L..BackupArchive.MAX_DB_BYTES) {
      throw BackupFormatException("DB size out of bounds: $sizeBytes")
    }
    writeEntryHeader(BackupArchive.ENTRY_DB, BackupArchive.DB_ENTRY_PATH, sizeBytes)
    sink.write(source, sizeBytes)
    dbWritten = true
  }

  fun writeFile(relPath: String, sizeBytes: Long, source: Source) {
    check(!finished && manifestWritten) { "Manifest must be written before files" }
    if (!BackupPaths.isAllowedRestoreFile(relPath)) {
      throw BackupFormatException("Disallowed backup file path: $relPath")
    }
    if (!seenPaths.add(relPath)) {
      throw BackupFormatException("Duplicate backup file path: $relPath")
    }
    if (fileCount >= BackupArchive.MAX_FILE_COUNT) {
      throw BackupFormatException("Too many files in archive")
    }
    if (sizeBytes !in 0L..BackupArchive.MAX_FILE_BYTES) {
      throw BackupFormatException("File size out of bounds: $sizeBytes")
    }
    writeEntryHeader(BackupArchive.ENTRY_FILE, relPath, sizeBytes)
    sink.write(source, sizeBytes)
    fileCount++
  }

  fun finish() {
    check(!finished && manifestWritten) { "Manifest must be written before finish" }
    check(!expectsDb || dbWritten) { "Manifest declared hasDb=true but writeDb was not called" }
    sink.writeByte(BackupArchive.ENTRY_END.toInt())
    sink.flush()
    finished = true
  }

  private fun writeEntryHeader(entryType: Byte, path: String, payloadLen: Long) {
    val pathBytes = path.encodeToByteArray()
    if (pathBytes.size > 0xFFFF) throw BackupFormatException("Path too long")
    sink.writeByte(entryType.toInt())
    sink.writeShort(pathBytes.size)
    sink.write(pathBytes)
    sink.writeLong(payloadLen)
  }
}

interface BackupArchiveSink {
  fun onManifest(manifest: BackupManifestRecord)
  fun onDb(sizeBytes: Long, source: BufferedSource)
  fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource)
}

object BackupArchiveReader {
  fun read(source: BufferedSource, sink: BackupArchiveSink) {
    var manifest: BackupManifestRecord? = null
    var dbSeen = false
    var fileCount = 0
    val seenPaths = HashSet<String>()

    try {
      while (true) {
        if (source.exhausted()) throw BackupFormatException("Unexpected EOF before ENTRY_END")
        val entryType = source.readByte()
        if (entryType == BackupArchive.ENTRY_END) {
          val m = manifest ?: throw BackupFormatException("Archive missing manifest")
          if (m.hasDb && !dbSeen) throw BackupFormatException("Archive missing DB declared by manifest")
          return
        }

        val pathLen = source.readShort().toInt() and 0xFFFF
        val path = source.readUtf8(pathLen.toLong())
        val payloadLen = source.readLong()

        when (entryType) {
          BackupArchive.ENTRY_MANIFEST -> {
            if (manifest != null || dbSeen || fileCount > 0) {
              throw BackupFormatException("Manifest must appear first and once")
            }
            if (pathLen != 0 || payloadLen !in 1L..BackupArchive.MAX_MANIFEST_BYTES) {
              throw BackupFormatException("Invalid manifest entry header")
            }
            val decoded = BackupArchive.decodeManifest(source.readByteArray(payloadLen))
            manifest = decoded
            sink.onManifest(decoded)
          }

          BackupArchive.ENTRY_DB -> {
            val m = manifest ?: throw BackupFormatException("DB before manifest")
            if (!m.hasDb || dbSeen || path != BackupArchive.DB_ENTRY_PATH) {
              throw BackupFormatException("Unexpected DB entry")
            }
            if (payloadLen !in 0L..BackupArchive.MAX_DB_BYTES) {
              throw BackupFormatException("DB size out of bounds")
            }
            val limited = LimitedSource(source, payloadLen)
            val bounded = limited.buffer()
            sink.onDb(payloadLen, bounded)
            if (limited.remaining != 0L || !bounded.exhausted()) {
              throw BackupFormatException("DB sink did not consume exact payloadLen")
            }
            dbSeen = true
          }

          BackupArchive.ENTRY_FILE -> {
            if (manifest == null) throw BackupFormatException("File before manifest")
            if (fileCount >= BackupArchive.MAX_FILE_COUNT) throw BackupFormatException("Too many files")
            if (!BackupPaths.isAllowedRestoreFile(path)) {
              throw BackupFormatException("Disallowed restore path: $path")
            }
            if (!seenPaths.add(path)) {
              throw BackupFormatException("Duplicate file path: $path")
            }
            if (payloadLen !in 0L..BackupArchive.MAX_FILE_BYTES) {
              throw BackupFormatException("File size out of bounds")
            }
            val limited = LimitedSource(source, payloadLen)
            val bounded = limited.buffer()
            sink.onFile(path, payloadLen, bounded)
            if (limited.remaining != 0L || !bounded.exhausted()) {
              throw BackupFormatException("File sink did not consume exact payloadLen")
            }
            fileCount++
          }

          else -> throw BackupFormatException("Unknown entry type: $entryType")
        }
      }
    } catch (e: EOFException) {
      throw BackupFormatException("Truncated archive entry", e)
    }
  }

  private class LimitedSource(
    private val delegate: BufferedSource,
    var remaining: Long,
  ) : Source {
    override fun read(sink: Buffer, byteCount: Long): Long {
      require(byteCount >= 0L) { "byteCount < 0: $byteCount" }
      if (remaining == 0L) return -1L
      val read = delegate.read(sink, minOf(byteCount, remaining))
      if (read == -1L) throw BackupFormatException("Truncated archive payload")
      remaining -= read
      return read
    }

    override fun timeout(): Timeout = delegate.timeout()
    override fun close() = Unit
  }
}
