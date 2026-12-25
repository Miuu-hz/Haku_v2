package com.bbpillow.haku.security.backup

import com.bbpillow.haku.security.JvmGcmCipher
import com.bbpillow.haku.security.SealedFileSystem
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import okio.Buffer
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import okio.Path.Companion.toPath
import okio.Sink
import okio.Timeout
import okio.buffer
import okio.fakefilesystem.FakeFileSystem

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

  @Test
  fun roundTripWithLargeBinaryAndTextAttachments() {
    val bigBin = Random(77).nextBytes(1_572_864) // 1.5 MiB
    val extractedText = "เอกสารแนบภาษาไทย: บันทึกประจำวัน 2569".encodeToByteArray()
    val memoryDay = "## เช้า\nอ่านเอกสารแนบ\n".encodeToByteArray()
    val files = linkedMapOf(
      "attachments/page-1/att-bin.bin" to bigBin,
      "attachments/page-1/att-bin.txt" to extractedText,
      "memory/daily/2026-12-07.md" to memoryDay,
    )
    val manifest = BackupManifestRecord(
      manifestVersion = 1,
      createdUtcMs = 1_765_123_456_789L,
      appVersionCode = 9,
      hasDb = false,
      dbKeyHex = "",
      prefs = emptyMap(),
      includesAttachments = true,
    )

    val encrypted = ByteArrayOutputStream()
    BackupContainer.encrypt(passphrase, encrypted, params = fastParams) { sink ->
      val writer = BackupArchiveWriter(sink)
      writer.writeManifest(manifest)
      for ((path, content) in files) {
        writer.writeFile(path, content.size.toLong(), Buffer().write(content))
      }
      writer.finish()
    }

    var readManifest: BackupManifestRecord? = null
    val readFiles = LinkedHashMap<String, ByteArray>()
    BackupContainer.decrypt(passphrase, ByteArrayInputStream(encrypted.toByteArray())) { source ->
      BackupArchiveReader.read(
        source,
        object : BackupArchiveSink {
          override fun onManifest(manifest: BackupManifestRecord) { readManifest = manifest }
          override fun onDb(sizeBytes: Long, source: BufferedSource) { source.readByteArray() }
          override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) {
            readFiles[relPath] = source.readByteArray()
          }
        },
      )
    }

    assertEquals(true, readManifest?.includesAttachments)
    assertEquals(manifest, readManifest)
    assertEquals(files.keys, readFiles.keys)
    for ((path, expected) in files) {
      assertContentEquals(expected, readFiles[path])
    }
  }

  @Test
  fun legacyV8ManifestWithoutIncludesAttachmentsDecodesCleanly() {
    val legacyManifestStr = "manifestVersion=1\ncreatedUtcMs=1000\nappVersionCode=8\nhasDb=false\ndbKeyHex=\n"
    val decoded = BackupArchive.decodeManifest(legacyManifestStr.encodeToByteArray())
    assertFalse(decoded.includesAttachments)

    val encrypted = ByteArrayOutputStream()
    BackupContainer.encrypt(passphrase, encrypted, params = fastParams) { sink ->
      val manifestBytes = legacyManifestStr.encodeToByteArray()
      sink.writeByte(BackupArchive.ENTRY_MANIFEST.toInt())
      sink.writeShort(0)
      sink.writeLong(manifestBytes.size.toLong())
      sink.write(manifestBytes)

      val memBytes = "legacy memory".encodeToByteArray()
      val pathBytes = "memory/daily/2026-12-01.md".encodeToByteArray()
      sink.writeByte(BackupArchive.ENTRY_FILE.toInt())
      sink.writeShort(pathBytes.size)
      sink.write(pathBytes)
      sink.writeLong(memBytes.size.toLong())
      sink.write(memBytes)

      sink.writeByte(BackupArchive.ENTRY_END.toInt())
      sink.flush()
    }

    var readManifest: BackupManifestRecord? = null
    val readFiles = LinkedHashMap<String, ByteArray>()
    BackupContainer.decrypt(passphrase, ByteArrayInputStream(encrypted.toByteArray())) { source ->
      BackupArchiveReader.read(
        source,
        object : BackupArchiveSink {
          override fun onManifest(manifest: BackupManifestRecord) { readManifest = manifest }
          override fun onDb(sizeBytes: Long, source: BufferedSource) { source.readByteArray() }
          override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) {
            readFiles[relPath] = source.readByteArray()
          }
        },
      )
    }

    assertFalse(readManifest!!.includesAttachments)
    assertContentEquals("legacy memory".encodeToByteArray(), readFiles["memory/daily/2026-12-01.md"])
  }

  @Test
  fun attachmentPathsAndTraversalRejected() {
    val badAttachmentPaths = listOf(
      "attachments/../x",
      "attachments/p1/../../haku.db",
      "attachments",
      "attachments/",
      "attachments/p1/a.tmp",
      "attachments/p1/a.sealtmp",
      "attachments\\p1\\a.bin",
    )
    for (path in badAttachmentPaths) {
      assertFalse(BackupPaths.isAllowedRestoreFile(path), "Should reject path: $path")
      assertFailsWith<BackupFormatException> {
        val writer = BackupArchiveWriter(Buffer())
        writer.writeManifest(BackupManifestRecord(1, 100L, 1, false, "", emptyMap()))
        writer.writeFile(path, 1L, Buffer().writeByte(1))
      }
      assertFailsWith<BackupFormatException> {
        BackupArchiveReader.read(buildRawArchiveWithFile(path), NoopSink)
      }
    }

    for (goodPath in listOf("attachments/p1/att1.bin", "attachments/p1/att1.txt")) {
      assertTrue(BackupPaths.isAllowedRestoreFile(goodPath), "Should accept path: $goodPath")
      val outBuf = Buffer()
      val writer = BackupArchiveWriter(outBuf)
      writer.writeManifest(BackupManifestRecord(1, 100L, 1, false, "", emptyMap(), includesAttachments = true))
      writer.writeFile(goodPath, 3L, Buffer().writeUtf8("abc"))
      writer.finish()
      val readPaths = mutableListOf<String>()
      BackupArchiveReader.read(
        outBuf,
        object : BackupArchiveSink {
          override fun onManifest(manifest: BackupManifestRecord) = Unit
          override fun onDb(sizeBytes: Long, source: BufferedSource) { source.readByteArray() }
          override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) {
            readPaths += relPath
            source.readByteArray()
          }
        },
      )
      assertEquals(listOf(goodPath), readPaths)
    }
  }

  @Test
  fun missingOrCorruptAttachmentSkippedWhileSmallFileFailureAborts() {
    val fs = FakeFileSystem()
    val cipherA = JvmGcmCipher()
    val sealedA = SealedFileSystem(fs, cipherA)
    val sealedWrongKey = SealedFileSystem(fs, JvmGcmCipher())
    val root = "/files".toPath()
    fs.createDirectories(root / "attachments/p1")
    fs.createDirectories(root / "memory/daily")

    val att1Path = root / "attachments/p1/att1.bin"
    val att2Path = root / "attachments/p1/att2.bin"
    val memPath = root / "memory/daily/2026-12-07.md"
    sealedA.writePlainBytes(att1Path, byteArrayOf(1, 2, 3, 4))
    sealedA.writePlainBytes(att2Path, byteArrayOf(5, 6, 7, 8))
    sealedA.writePlainBytes(memPath, "memory ok".encodeToByteArray())

    val enumerated = listOf(
      "attachments/p1/att1.bin" to att1Path,
      "attachments/p1/att2.bin" to att2Path,
      "memory/daily/2026-12-07.md" to memPath,
    )
    fs.delete(att2Path)

    val encrypted = ByteArrayOutputStream()
    lateinit var writeOut: BackupFilesWriteOutput
    BackupContainer.encrypt(passphrase, encrypted, params = fastParams) { sink ->
      val writer = BackupArchiveWriter(sink)
      writer.writeManifest(BackupManifestRecord(1, 100L, 9, false, "", emptyMap(), includesAttachments = true))
      writeOut = BackupArchive.writeFilesBestEffort(
        writer = writer,
        entries = enumerated,
        readPlainBytes = { sealedA.readPlainBytes(it) },
      )
      writer.finish()
    }

    assertEquals(BackupFilesWriteOutput(writtenFiles = 2, writtenAttachments = 1, skippedFiles = 1, skippedAttachments = 1), writeOut)

    val readFiles = LinkedHashMap<String, ByteArray>()
    BackupContainer.decrypt(passphrase, ByteArrayInputStream(encrypted.toByteArray())) { source ->
      BackupArchiveReader.read(
        source,
        object : BackupArchiveSink {
          override fun onManifest(manifest: BackupManifestRecord) = Unit
          override fun onDb(sizeBytes: Long, source: BufferedSource) { source.readByteArray() }
          override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) {
            readFiles[relPath] = source.readByteArray()
          }
        },
      )
    }
    assertEquals(setOf("attachments/p1/att1.bin", "memory/daily/2026-12-07.md"), readFiles.keys)
    assertContentEquals(byteArrayOf(1, 2, 3, 4), readFiles["attachments/p1/att1.bin"])
    assertContentEquals("memory ok".encodeToByteArray(), readFiles["memory/daily/2026-12-07.md"])

    // Wrong-key .bin and corrupt .txt are skipped; .txt counts in skippedFiles/writtenFiles only, not *Attachments.
    val att1TxtPath = root / "attachments/p1/att1.txt"
    val badBinPath = root / "attachments/p1/att-bad.bin"
    val badTxtPath = root / "attachments/p1/att-bad.txt"
    sealedA.writePlainBytes(att1TxtPath, "extracted".encodeToByteArray())
    sealedWrongKey.writePlainBytes(badBinPath, byteArrayOf(9, 9, 9))
    sealedA.writePlainBytes(badTxtPath, "corrupt me".encodeToByteArray())
    val badTxtRaw = fs.read(badTxtPath) { readByteArray() }.also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
    fs.write(badTxtPath) { write(badTxtRaw) }

    val errors = mutableListOf<String>()
    val buf2 = Buffer()
    val writer2 = BackupArchiveWriter(buf2)
    writer2.writeManifest(BackupManifestRecord(1, 100L, 9, false, "", emptyMap(), includesAttachments = true))
    val writeOut2 = BackupArchive.writeFilesBestEffort(
      writer = writer2,
      entries = listOf(
        "attachments/p1/att1.bin" to att1Path,
        "attachments/p1/att1.txt" to att1TxtPath,
        "attachments/p1/att-bad.bin" to badBinPath,
        "attachments/p1/att-bad.txt" to badTxtPath,
      ),
      readPlainBytes = { sealedA.readPlainBytes(it) },
      onReadError = { rel, _ -> errors += rel },
    )
    writer2.finish()
    assertEquals(BackupFilesWriteOutput(writtenFiles = 2, writtenAttachments = 1, skippedFiles = 2, skippedAttachments = 1), writeOut2)
    assertEquals(listOf("attachments/p1/att-bad.bin", "attachments/p1/att-bad.txt"), errors)

    // Non-attachment read failure must still abort backup.
    fs.delete(memPath)
    val writer3 = BackupArchiveWriter(Buffer())
    writer3.writeManifest(BackupManifestRecord(1, 100L, 9, false, "", emptyMap(), includesAttachments = true))
    assertFailsWith<Exception> {
      BackupArchive.writeFilesBestEffort(
        writer = writer3,
        entries = listOf("memory/daily/2026-12-07.md" to memPath),
        readPlainBytes = { sealedA.readPlainBytes(it) },
      )
    }
  }

  @Test
  fun thaiBackupNoticeFormatsAttachmentAndUnreadableCounts() {
    assertEquals(
      "สำรองข้อมูลแล้ว (12 ไฟล์ · ไฟล์แนบ 4 ไฟล์)",
      BackupNoticeText.thaiBackupResult(fileCount = 12, attachmentFileCount = 4, unreadableCount = 0),
    )
    assertEquals(
      "สำรองข้อมูลแล้ว แต่มี 2 ไฟล์ที่อ่านไม่ได้และไม่อยู่ในไฟล์สำรอง (10 ไฟล์ · ไฟล์แนบ 3 ไฟล์)",
      BackupNoticeText.thaiBackupResult(fileCount = 10, attachmentFileCount = 3, unreadableCount = 2),
    )
  }

  @Test
  fun writeFilesBestEffortRethrowsCancellationPropagatesSinkIoAndSkipsDisallowedPaths() {
    // (a) CancellationException from readPlainBytes on attachments/ is rethrown.
    val cancelWriter = BackupArchiveWriter(Buffer())
    cancelWriter.writeManifest(BackupManifestRecord(1, 100L, 9, false, "", emptyMap(), includesAttachments = true))
    assertFailsWith<CancellationException> {
      BackupArchive.writeFilesBestEffort(
        writer = cancelWriter,
        entries = listOf("attachments/p1/att.bin" to "/att.bin".toPath()),
        readPlainBytes = { throw CancellationException("cancelled") },
      )
    }

    // (b) okio.IOException from destination sink propagates and is not counted as skipped.
    val failingSink = object : Sink {
      override fun write(source: Buffer, byteCount: Long) {
        throw okio.IOException("disk full")
      }
      override fun flush() = Unit
      override fun timeout() = Timeout.NONE
      override fun close() = Unit
    }.buffer()
    val sinkWriter = BackupArchiveWriter(failingSink)
    sinkWriter.writeManifest(BackupManifestRecord(1, 100L, 9, false, "", emptyMap(), includesAttachments = true))
    var readErrorCalls = 0
    assertFailsWith<okio.IOException> {
      BackupArchive.writeFilesBestEffort(
        writer = sinkWriter,
        entries = listOf("attachments/p1/big.bin" to "/big.bin".toPath()),
        readPlainBytes = { ByteArray(16_384) { 1 } }, // exceeds Okio 8 KiB segment buffer so write reaches Sink
        onReadError = { _, _ -> readErrorCalls++ },
      )
    }
    assertEquals(0, readErrorCalls)

    // (c) Disallowed paths are skipped without throwing or changing counters.
    val okWriter = BackupArchiveWriter(Buffer())
    okWriter.writeManifest(BackupManifestRecord(1, 100L, 9, false, "", emptyMap(), includesAttachments = true))
    val out = BackupArchive.writeFilesBestEffort(
      writer = okWriter,
      entries = listOf(
        "attachments/../escape.bin" to "/escape.bin".toPath(),
        "mcp-keys/secret.key" to "/secret.key".toPath(),
      ),
      readPlainBytes = { error("disallowed path should not be read") },
    )
    okWriter.finish()
    assertEquals(BackupFilesWriteOutput(0, 0, 0, 0), out)
  }

  @Test
  fun manifestDecodesIncludesAttachmentsFalseAndRejectsInvalidValue() {
    val base = "manifestVersion=1\ncreatedUtcMs=1000\nappVersionCode=8\nhasDb=false\ndbKeyHex=\n"
    assertFalse(BackupArchive.decodeManifest("${base}includesAttachments=false\n".encodeToByteArray()).includesAttachments)
    assertFailsWith<BackupFormatException> {
      BackupArchive.decodeManifest("${base}includesAttachments=maybe\n".encodeToByteArray())
    }
  }

  @Test
  fun pcConnectFiltersByExplicitKeyAllowlistOnWriteAndDecodeAndHabitNudgesRoundTrips() {
    assertTrue("haku-habit-nudges" in BackupPaths.ALLOWED_PREF_STORES)
    val prefs = linkedMapOf(
      "pc_connect" to linkedMapOf(
        "phone_id" to BackupPrefValue.Str("0123456789abcdef0123456789abcdef"),
        "enabled" to BackupPrefValue.Bool(true),
        "pairing_secret" to BackupPrefValue.Str("super-secret-key"),
        "token" to BackupPrefValue.Str("tok-123"),
      ),
      "haku-habit-nudges" to linkedMapOf(
        "notified-2026-12-25" to BackupPrefValue.StrSet(setOf("m1", "m2")),
        "missed-keys" to BackupPrefValue.StrSet(setOf("m1:2026-12-24")),
        "celebrated-keys" to BackupPrefValue.StrSet(setOf("m1:DAYS:7")),
      ),
    )

    val encoded = BackupArchive.encodePrefs(prefs)
    val decoded = BackupArchive.decodePrefs(encoded)
    assertEquals(
      mapOf("phone_id" to BackupPrefValue.Str("0123456789abcdef0123456789abcdef")),
      decoded["pc_connect"],
    )
    assertEquals(prefs["haku-habit-nudges"], decoded["haku-habit-nudges"])

    // Even a raw crafted pref line for pc_connect with a non-allowlisted key is ignored on decode.
    val secretKeyB64 = "pairing_secret".encodeUtf8().base64()
    val secretValB64 = "leaked".encodeUtf8().base64()
    val phoneKeyB64 = "phone_id".encodeUtf8().base64()
    val phoneValB64 = "fedcba9876543210fedcba9876543210".encodeUtf8().base64()
    val rawPrefs = (
      "pref=pc_connect|$secretKeyB64|S|$secretValB64\n" +
        "pref=pc_connect|$phoneKeyB64|S|$phoneValB64\n"
      ).encodeToByteArray()
    assertEquals(
      mapOf("pc_connect" to mapOf("phone_id" to BackupPrefValue.Str("fedcba9876543210fedcba9876543210"))),
      BackupArchive.decodePrefs(rawPrefs),
    )

    assertFalse(BackupPaths.shouldKeepLocalPhoneId(null, true, setOf("enabled")))
    assertFalse(BackupPaths.shouldKeepLocalPhoneId("local", false, setOf("phone_id", "enabled")))
    assertTrue(BackupPaths.shouldKeepLocalPhoneId("local", true, setOf("phone_id", "enabled")))
    assertTrue(BackupPaths.shouldKeepLocalPhoneId("local", false, setOf("phone_id", "enabled", "pairing_secret")))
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
