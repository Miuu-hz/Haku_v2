package com.bbpillow.haku.security.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.Buffer
import okio.BufferedSource
import okio.buffer

class BackupArchiveTest {
  private val fastParams = BackupKdfParams(memoryKiB = 1024, iterations = 1, parallelism = 1)
  private val passphrase = "abandon ability able about above absent"

  @Test
  fun archiveRoundTripStreamsManifestDbFilesAndAllPrefTypes() {
    val dbBytes = Random(123).nextBytes(3 * BackupContainer.MIN_CHUNK_SIZE + 50)
    val files = linkedMapOf(
      "memory/daily/2026-12-07.md" to "## เช้า\nไปทำงาน\n".encodeToByteArray(),
      "profile.txt" to "nickname=ฮากุ\nonboarded=true\n".encodeToByteArray(),
      "mcp/abc.mcp" to "url=https://example.com/mcp\n".encodeToByteArray(),
    )
    val prefs = linkedMapOf(
      "llm_settings" to linkedMapOf(
        "context_tokens" to BackupPrefValue.IntVal(4096),
        "speculative" to BackupPrefValue.Bool(true),
        "temperature" to BackupPrefValue.FloatVal(0.75f),
        "last_ts" to BackupPrefValue.LongVal(1_765_000_000_123L),
        "backend" to BackupPrefValue.Str("gpu\nline2=val|pipe|ไทย"),
      ),
      "notification_apps" to linkedMapOf(
        "enabled" to BackupPrefValue.StrSet(setOf("com.line", "com.slack")),
        "empty_set" to BackupPrefValue.StrSet(emptySet()),
      ),
    )
    val manifest = BackupManifestRecord(
      manifestVersion = 1,
      createdUtcMs = 1_765_123_456_789L,
      appVersionCode = 42,
      hasDb = true,
      dbKeyHex = "0123456789abcdef".repeat(4),
      prefs = prefs,
    )

    val encrypted = ByteArrayOutputStream()
    BackupContainer.encrypt(passphrase, encrypted, params = fastParams, chunkSize = BackupContainer.MIN_CHUNK_SIZE) { sink ->
      val writer = BackupArchiveWriter(sink)
      writer.writeManifest(manifest)
      writer.writeDb(dbBytes.size.toLong(), Buffer().write(dbBytes))
      for ((path, content) in files) {
        writer.writeFile(path, content.size.toLong(), Buffer().write(content))
      }
      writer.finish()
    }

    var readManifest: BackupManifestRecord? = null
    var readDb: ByteArray? = null
    val readFiles = LinkedHashMap<String, ByteArray>()

    BackupContainer.decrypt(passphrase, ByteArrayInputStream(encrypted.toByteArray())) { source ->
      BackupArchiveReader.read(
        source,
        object : BackupArchiveSink {
          override fun onManifest(manifest: BackupManifestRecord) {
            readManifest = manifest
          }

          override fun onDb(sizeBytes: Long, source: BufferedSource) {
            readDb = source.readByteArray()
          }

          override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) {
            readFiles[relPath] = source.readByteArray()
          }
        },
      )
    }

    assertEquals(manifest, readManifest)
    assertContentEquals(dbBytes, readDb)
    assertEquals(files.keys, readFiles.keys)
    for ((path, expected) in files) {
      assertContentEquals(expected, readFiles[path])
    }

    val decodedPrefs = BackupArchive.decodePrefs(BackupArchive.encodePrefs(prefs))
    assertEquals(prefs, decodedPrefs)
  }

  @Test
  fun pathAllowlistAndTraversalRejected() {
    val badPaths = listOf(
      "../haku.db",
      "/abs",
      "a\\b",
      "mcp-keys/x.key",
      "external-ai/key",
      "entitlement.txt",
      "profileInstalled",
      "memory/a.tmp",
    )

    for (path in badPaths) {
      assertFalse(BackupPaths.isAllowedRestoreFile(path), "Should reject path: $path")
      assertFailsWith<BackupFormatException> {
        val writer = BackupArchiveWriter(Buffer())
        writer.writeManifest(BackupManifestRecord(1, 100L, 1, false, "", emptyMap()))
        writer.writeFile(path, 1L, Buffer().writeByte(1))
      }
      assertFailsWith<BackupFormatException> {
        val raw = buildRawArchiveWithFile(path)
        BackupArchiveReader.read(raw, NoopSink)
      }
    }

    assertTrue(BackupPaths.isAllowedRestoreFile("memory/daily/2026-12-07.md"))
    assertTrue(BackupPaths.isAllowedRestoreFile("skills/my-skill.md"))
    assertTrue(BackupPaths.isAllowedRestoreFile("external-ai/config"))

    // Duplicate file path rejected by writer and reader
    assertFailsWith<BackupFormatException> {
      val writer = BackupArchiveWriter(Buffer())
      writer.writeManifest(BackupManifestRecord(1, 100L, 1, false, "", emptyMap()))
      writer.writeFile("profile.txt", 1L, Buffer().writeByte(1))
      writer.writeFile("profile.txt", 1L, Buffer().writeByte(2))
    }
    assertFailsWith<BackupFormatException> {
      val buf = Buffer().apply {
        val manifestBytes = BackupArchive.encodeManifest(BackupManifestRecord(1, 100L, 1, false, "", emptyMap()))
        writeEntry(BackupArchive.ENTRY_MANIFEST, "", manifestBytes)
        writeEntry(BackupArchive.ENTRY_FILE, "profile.txt", byteArrayOf(1))
        writeEntry(BackupArchive.ENTRY_FILE, "profile.txt", byteArrayOf(2))
        writeByte(BackupArchive.ENTRY_END.toInt())
      }
      BackupArchiveReader.read(buf, NoopSink)
    }

    // Missing manifest rejected
    assertFailsWith<BackupFormatException> {
      val buf = Buffer().apply {
        writeEntry(BackupArchive.ENTRY_FILE, "profile.txt", byteArrayOf(1))
        writeByte(BackupArchive.ENTRY_END.toInt())
      }
      BackupArchiveReader.read(buf, NoopSink)
    }
    assertFailsWith<BackupFormatException> {
      val buf = Buffer().apply { writeByte(BackupArchive.ENTRY_END.toInt()) }
      BackupArchiveReader.read(buf, NoopSink)
    }

    // Future manifestVersion = 99 rejected
    val futureManifestBytes = "manifestVersion=99\ncreatedUtcMs=1\nappVersionCode=1\nhasDb=false\ndbKeyHex=\n".encodeToByteArray()
    assertFailsWith<BackupFormatException> {
      BackupArchive.decodeManifest(futureManifestBytes)
    }
    assertFailsWith<BackupFormatException> {
      val buf = Buffer().apply {
        writeEntry(BackupArchive.ENTRY_MANIFEST, "", futureManifestBytes)
        writeByte(BackupArchive.ENTRY_END.toInt())
      }
      BackupArchiveReader.read(buf, NoopSink)
    }
  }

  private fun buildRawArchiveWithFile(relPath: String): Buffer = Buffer().apply {
    val manifestBytes = BackupArchive.encodeManifest(BackupManifestRecord(1, 100L, 1, false, "", emptyMap()))
    writeEntry(BackupArchive.ENTRY_MANIFEST, "", manifestBytes)
    writeEntry(BackupArchive.ENTRY_FILE, relPath, byteArrayOf(0x41))
    writeByte(BackupArchive.ENTRY_END.toInt())
  }

  private fun Buffer.writeEntry(entryType: Byte, path: String, payload: ByteArray) {
    val pathBytes = path.encodeToByteArray()
    writeByte(entryType.toInt())
    writeShort(pathBytes.size)
    write(pathBytes)
    writeLong(payload.size.toLong())
    write(payload)
  }

  private object NoopSink : BackupArchiveSink {
    override fun onManifest(manifest: BackupManifestRecord) = Unit
    override fun onDb(sizeBytes: Long, source: BufferedSource) {
      source.readByteArray()
    }
    override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) {
      source.readByteArray()
    }
  }
}
