package com.bbpillow.haku.security.backup

import com.bbpillow.haku.page.attachment.AttachmentStore
import com.bbpillow.haku.page.attachment.ExtractResult
import com.bbpillow.haku.page.attachment.SaveResult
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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.BufferedSource
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class RestoreApplierTest {
  private class FakePrefsApplier : PrefsApplier {
    val stores = LinkedHashMap<String, Map<String, BackupPrefValue>>()

    override fun replaceAll(storeName: String, values: Map<String, BackupPrefValue>) {
      stores[storeName] = values.toMap()
    }

    override fun setPhoneIdIfUnpaired(phoneId: String) {
      val current = stores[BackupPaths.PC_CONNECT_STORE].orEmpty()
      val localId = (current[BackupPaths.PC_CONNECT_PHONE_ID_KEY] as? BackupPrefValue.Str)?.value
      val enabled = (current["enabled"] as? BackupPrefValue.Bool)?.value
      if (BackupPaths.shouldKeepLocalPhoneId(localId, enabled, current.keys)) return
      stores[BackupPaths.PC_CONNECT_STORE] = current + (BackupPaths.PC_CONNECT_PHONE_ID_KEY to BackupPrefValue.Str(phoneId))
    }
  }

  private class SimulatedCrashException(step: RestoreStep) : RuntimeException("Simulated crash at $step")

  private data class TestEnv(
    val rawFs: FakeFileSystem,
    val sealedFs: SealedFileSystem,
    val noBackupDir: okio.Path = "/nobackup".toPath(),
    val filesDir: okio.Path = "/files".toPath(),
    val prefsApplier: FakePrefsApplier = FakePrefsApplier(),
  ) {
    val stageDir = noBackupDir / RestoreApplier.STAGE_DIR_NAME
  }

  private fun createEnvWithLiveData(): TestEnv {
    val rawFs = FakeFileSystem()
    val sealedFs = SealedFileSystem(rawFs, JvmGcmCipher())
    val env = TestEnv(rawFs, sealedFs)
    rawFs.createDirectories(env.noBackupDir)
    rawFs.createDirectories(env.filesDir)

    rawFs.write(env.noBackupDir / "haku.db") { writeUtf8("old-db-bytes") }
    rawFs.write(env.noBackupDir / "haku.db-wal") { writeUtf8("old-wal") }
    rawFs.write(env.noBackupDir / "haku.db-shm") { writeUtf8("old-shm") }
    rawFs.write(env.noBackupDir / "haku.db-journal") { writeUtf8("old-journal") }
    rawFs.write(env.noBackupDir / "haku.dbkey") { writeUtf8("old-key") }
    sealedFs.write(env.noBackupDir / "backup.code") { writeUtf8("old-code") }

    sealedFs.write(env.filesDir / "profile.txt") { writeUtf8("old-profile") }
    rawFs.createDirectories(env.filesDir / "memory")
    sealedFs.write(env.filesDir / "memory/old-only.md") { writeUtf8("stale-memory") }
    rawFs.createDirectories(env.filesDir / "mcp-keys")
    sealedFs.write(env.filesDir / "mcp-keys/s1.key") { writeUtf8("secret-api-key") }
    rawFs.createDirectories(env.filesDir / "external-ai")
    sealedFs.write(env.filesDir / "external-ai/key") { writeUtf8("secret-ext-key") }
    sealedFs.write(env.filesDir / "entitlement.txt") { writeUtf8("plan=PLUS") }
    rawFs.write(env.filesDir / "profileInstalled") { writeUtf8("prof-bin") }

    env.prefsApplier.stores["capture"] = mapOf(
      "enabled" to BackupPrefValue.Bool(true),
      "turned-off" to BackupPrefValue.Bool(false),
    )
    return env
  }

  private fun populateFullStage(env: TestEnv) {
    val rawFs = env.rawFs
    val sealedFs = env.sealedFs
    val stage = env.stageDir
    rawFs.createDirectories(stage / RestoreApplier.DIR_FILES)

    rawFs.write(stage / RestoreApplier.FILE_DB) { writeUtf8("new-encrypted-db") }
    rawFs.write(stage / RestoreApplier.FILE_DB_KEY) { writeUtf8("new-sealed-dbkey") }
    RecoveryCodeStore(sealedFs, stage / RestoreApplier.FILE_BACKUP_CODE).save(
      RecoveryCodeRecord("abandon ability able about above absent", RecoveryCodeKind.GENERATED_WORDS, 999L),
    )

    sealedFs.write(stage / RestoreApplier.DIR_FILES / "profile.txt") { writeUtf8("restored-profile") }
    rawFs.createDirectories(stage / RestoreApplier.DIR_FILES / "memory/daily")
    sealedFs.write(stage / RestoreApplier.DIR_FILES / "memory/daily/2026-12-07.md") { writeUtf8("restored-day") }
    rawFs.createDirectories(stage / RestoreApplier.DIR_FILES / "skills")
    sealedFs.write(stage / RestoreApplier.DIR_FILES / "skills/s1.md") { writeUtf8("restored-skill") }
    rawFs.createDirectories(stage / RestoreApplier.DIR_FILES / "external-ai")
    sealedFs.write(stage / RestoreApplier.DIR_FILES / "external-ai/config") { writeUtf8("url=https://local") }

    val stagedPrefs = mapOf(
      "capture" to mapOf(
        "enabled" to BackupPrefValue.Bool(true),
        "turned-off" to BackupPrefValue.Bool(true),
      ),
      "llm_settings" to mapOf(
        "context_tokens" to BackupPrefValue.IntVal(8192),
      ),
      "actions" to mapOf(
        "stopped" to BackupPrefValue.Bool(true),
      ),
    )
    sealedFs.write(stage / RestoreApplier.FILE_PREFS) {
      write(BackupArchive.encodePrefs(stagedPrefs))
    }
    rawFs.write(stage / RestoreApplier.FILE_READY) { writeUtf8("1\n") }
  }

  private fun assertFullyRestored(env: TestEnv) {
    val rawFs = env.rawFs
    val sealedFs = env.sealedFs

    assertFalse(rawFs.exists(env.stageDir))
    assertEquals("new-encrypted-db", rawFs.read(env.noBackupDir / "haku.db") { readUtf8() })
    assertEquals("new-sealed-dbkey", rawFs.read(env.noBackupDir / "haku.dbkey") { readUtf8() })
    assertFalse(rawFs.exists(env.noBackupDir / "haku.db-wal"))
    assertFalse(rawFs.exists(env.noBackupDir / "haku.db-shm"))
    assertFalse(rawFs.exists(env.noBackupDir / "haku.db-journal"))

    val restoredCode = RecoveryCodeStore(sealedFs, env.noBackupDir / "backup.code").load()
    assertEquals("abandon ability able about above absent", restoredCode?.code)

    assertFalse(rawFs.exists(env.filesDir / "memory/old-only.md"))
    assertTrue(SealedFileSystem.isSealed(rawFs.read(env.filesDir / "profile.txt") { readByteArray() }))
    assertEquals("restored-profile", sealedFs.read(env.filesDir / "profile.txt") { readUtf8() })
    assertEquals("restored-day", sealedFs.read(env.filesDir / "memory/daily/2026-12-07.md") { readUtf8() })
    assertEquals("restored-skill", sealedFs.read(env.filesDir / "skills/s1.md") { readUtf8() })
    assertEquals("url=https://local", sealedFs.read(env.filesDir / "external-ai/config") { readUtf8() })

    assertEquals("plan=PLUS", sealedFs.read(env.filesDir / "entitlement.txt") { readUtf8() })
    assertContentEquals("prof-bin".encodeToByteArray(), rawFs.read(env.filesDir / "profileInstalled") { readByteArray() })
    assertEquals("secret-api-key", sealedFs.read(env.filesDir / "mcp-keys/s1.key") { readUtf8() })
    assertEquals("secret-ext-key", sealedFs.read(env.filesDir / "external-ai/key") { readUtf8() })

    val capturePrefs = env.prefsApplier.stores["capture"]
    assertEquals(BackupPrefValue.Bool(false), capturePrefs?.get("enabled"))
    assertEquals(BackupPrefValue.Bool(true), capturePrefs?.get("turned-off"))
    assertEquals(BackupPrefValue.IntVal(8192), env.prefsApplier.stores["llm_settings"]?.get("context_tokens"))
    assertEquals(BackupPrefValue.Bool(true), env.prefsApplier.stores["actions"]?.get("stopped"))
  }

  @Test
  fun incompleteStagingWithoutReadyDeletesStageAndKeepsLiveData() {
    val env = createEnvWithLiveData()
    assertEquals(
      RestoreApplyResult.NOTHING_PENDING,
      RestoreApplier.applyPendingIfAny(env.rawFs, env.sealedFs, env.noBackupDir, env.filesDir, env.prefsApplier),
    )

    env.rawFs.createDirectories(env.stageDir)
    env.rawFs.write(env.stageDir / RestoreApplier.FILE_DB) { writeUtf8("partial-db") }
    val result = RestoreApplier.applyPendingIfAny(
      env.rawFs,
      env.sealedFs,
      env.noBackupDir,
      env.filesDir,
      env.prefsApplier,
    )

    assertEquals(RestoreApplyResult.CLEANED_INCOMPLETE, result)
    assertFalse(env.rawFs.exists(env.stageDir))
    assertEquals("old-db-bytes", env.rawFs.read(env.noBackupDir / "haku.db") { readUtf8() })
    assertEquals("old-key", env.rawFs.read(env.noBackupDir / "haku.dbkey") { readUtf8() })
    assertEquals("old-profile", env.sealedFs.read(env.filesDir / "profile.txt") { readUtf8() })
    assertEquals("old-code", env.sealedFs.read(env.noBackupDir / "backup.code") { readUtf8() })
    assertEquals(BackupPrefValue.Bool(true), env.prefsApplier.stores["capture"]?.get("enabled"))
  }

  @Test
  fun stagedRestoreReplacesManagedFilesKeepsEntitlementWipesSecretKeysAndForcesCaptureDisabled() {
    val env = createEnvWithLiveData()
    populateFullStage(env)

    val result = RestoreApplier.applyPendingIfAny(
      env.rawFs,
      env.sealedFs,
      env.noBackupDir,
      env.filesDir,
      env.prefsApplier,
    )

    assertEquals(RestoreApplyResult.APPLIED, result)
    assertFullyRestored(env)
  }

  @Test
  fun crashRecoveryAtEveryStepResumesCleanly() {
    for (crashStep in RestoreStep.entries) {
      val env = createEnvWithLiveData()
      populateFullStage(env)

      assertFailsWith<SimulatedCrashException>("Expected crash at $crashStep") {
        RestoreApplier.applyPendingIfAny(
          env.rawFs,
          env.sealedFs,
          env.noBackupDir,
          env.filesDir,
          env.prefsApplier,
        ) { step ->
          if (step == crashStep) throw SimulatedCrashException(step)
        }
      }

      RestoreApplier.applyPendingIfAny(
        env.rawFs,
        env.sealedFs,
        env.noBackupDir,
        env.filesDir,
        env.prefsApplier,
      )

      assertFullyRestored(env)
    }
  }

  @Test
  fun stagedKeyWithoutItsDbDropsTheStageAndKeepsLiveData() {
    val env = createEnvWithLiveData()
    populateFullStage(env)
    env.rawFs.write(env.stageDir / RestoreApplier.FILE_DB) {} // lost to a power cut: zero length

    val result = RestoreApplier.applyPendingIfAny(env.rawFs, env.sealedFs, env.noBackupDir, env.filesDir, env.prefsApplier)

    assertEquals(RestoreApplyResult.CLEANED_INCOMPLETE, result)
    assertFalse(env.rawFs.exists(env.stageDir))
    assertEquals("old-db-bytes", env.rawFs.read(env.noBackupDir / "haku.db") { readUtf8() })
    assertEquals("old-key", env.rawFs.read(env.noBackupDir / "haku.dbkey") { readUtf8() })
    assertEquals("old-profile", env.sealedFs.read(env.filesDir / "profile.txt") { readUtf8() })
  }

  @Test
  fun crossPhoneKeyReEncryptionRoundTripRestoresLargeAttachmentAndText() {
    val fastParams = BackupKdfParams(memoryKiB = 1024, iterations = 1, parallelism = 1)
    val passphrase = "abandon ability able about above absent"
    val pageId = "page-1"
    val attId = "att-1"
    val bigBytes = Random(99).nextBytes(1_572_864) // 1.5 MiB
    val extractedText = "สวัสดีจากเครื่องเก่า"

    // Phone A saves a sealed attachment + extracted text under Phone A's cipher.
    val rawFsA = FakeFileSystem()
    val cipherA = JvmGcmCipher()
    val sealedFsA = SealedFileSystem(rawFsA, cipherA)
    val filesDirA = "/phoneA/files".toPath()
    val storeA = AttachmentStore(sealedFsA, filesDirA / BackupPaths.ATTACHMENTS_ROOT, newId = { attId }) { _, _, _ ->
      ExtractResult.Text(extractedText)
    }
    val saveRes = storeA.save(pageId, "doc.pdf", "application/pdf", bigBytes)
    assertTrue(saveRes is SaveResult.Saved)

    val encrypted = ByteArrayOutputStream()
    BackupContainer.encrypt(passphrase, encrypted, params = fastParams) { sink ->
      val writer = BackupArchiveWriter(sink)
      writer.writeManifest(BackupManifestRecord(1, 1_765_000_000L, 9, false, "", emptyMap(), includesAttachments = true))
      BackupArchive.writeFilesBestEffort(
        writer = writer,
        entries = listOf(
          "attachments/$pageId/$attId.bin" to (filesDirA / "attachments/$pageId/$attId.bin"),
          "attachments/$pageId/$attId.txt" to (filesDirA / "attachments/$pageId/$attId.txt"),
        ),
        readPlainBytes = { sealedFsA.readPlainBytes(it) },
      )
      writer.finish()
    }

    // Phone B has a different Keystore cipher and stages + applies the restore.
    val rawFsB = FakeFileSystem()
    val cipherB = JvmGcmCipher()
    val sealedFsB = SealedFileSystem(rawFsB, cipherB)
    val noBackupB = "/phoneB/nobackup".toPath()
    val filesDirB = "/phoneB/files".toPath()
    rawFsB.createDirectories(noBackupB)
    rawFsB.createDirectories(filesDirB)
    val stageB = noBackupB / RestoreApplier.STAGE_DIR_NAME
    rawFsB.createDirectories(stageB)

    BackupContainer.decrypt(passphrase, ByteArrayInputStream(encrypted.toByteArray())) { source ->
      BackupArchiveReader.read(
        source,
        object : BackupArchiveSink {
          override fun onManifest(manifest: BackupManifestRecord) {
            if (manifest.includesAttachments) {
              rawFsB.write(stageB / RestoreApplier.FILE_REPLACE_ATTACHMENTS) { writeUtf8("1\n") }
            }
          }
          override fun onDb(sizeBytes: Long, source: BufferedSource) { source.readByteArray() }
          override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) {
            val dst = stageB / RestoreApplier.DIR_FILES / relPath
            dst.parent?.let { rawFsB.createDirectories(it) }
            sealedFsB.writePlainBytes(dst, source.readByteArray(sizeBytes))
          }
        },
      )
    }
    rawFsB.write(stageB / RestoreApplier.FILE_NO_DB) { writeUtf8("1\n") }
    rawFsB.write(stageB / RestoreApplier.FILE_READY) { writeUtf8("1\n") }

    val result = RestoreApplier.applyPendingIfAny(rawFsB, sealedFsB, noBackupB, filesDirB, FakePrefsApplier())
    assertEquals(RestoreApplyResult.APPLIED, result)

    val storeB = AttachmentStore(sealedFsB, filesDirB / BackupPaths.ATTACHMENTS_ROOT, newId = { "unused" })
    assertContentEquals(bigBytes, storeB.read(pageId, attId))
    assertEquals(extractedText, storeB.text(pageId, attId))

    // Phone A's key cannot decrypt Phone B's re-encrypted files.
    val wrongKeyFsOnB = SealedFileSystem(rawFsB, cipherA)
    assertFailsWith<Exception> { wrongKeyFsOnB.readPlainBytes(filesDirB / "attachments/$pageId/$attId.bin") }
    assertNull(AttachmentStore(wrongKeyFsOnB, filesDirB / BackupPaths.ATTACHMENTS_ROOT, newId = { "unused" }).read(pageId, attId))
  }

  @Test
  fun oldBackupWithoutReplaceAttachmentsPreservesExistingPhoneAttachments() {
    val env = createEnvWithLiveData()
    env.rawFs.createDirectories(env.filesDir / "attachments/p1")
    val keepBytes = byteArrayOf(10, 20, 30, 40)
    env.sealedFs.writePlainBytes(env.filesDir / "attachments/p1/keep.bin", keepBytes)

    // Old backup stage has no FILE_REPLACE_ATTACHMENTS and no attachments/ entries.
    populateFullStage(env)

    val result = RestoreApplier.applyPendingIfAny(env.rawFs, env.sealedFs, env.noBackupDir, env.filesDir, env.prefsApplier)
    assertEquals(RestoreApplyResult.APPLIED, result)
    assertFullyRestored(env)
    assertTrue(env.rawFs.exists(env.filesDir / "attachments/p1/keep.bin"))
    assertContentEquals(keepBytes, env.sealedFs.readPlainBytes(env.filesDir / "attachments/p1/keep.bin"))
  }

  @Test
  fun newBackupReplacesAttachmentsAndSurvivesCrashAtEveryStep() {
    for (crashStep in RestoreStep.entries) {
      val env = createEnvWithLiveData()
      env.rawFs.createDirectories(env.filesDir / "attachments/p1")
      env.sealedFs.writePlainBytes(env.filesDir / "attachments/p1/stale.bin", byteArrayOf(1, 2, 3))

      populateFullStage(env)
      env.rawFs.write(env.stageDir / RestoreApplier.FILE_REPLACE_ATTACHMENTS) { writeUtf8("1\n") }
      env.rawFs.createDirectories(env.stageDir / RestoreApplier.DIR_FILES / "attachments/p2")
      val newBytes = byteArrayOf(7, 8, 9, 10)
      env.sealedFs.writePlainBytes(env.stageDir / RestoreApplier.DIR_FILES / "attachments/p2/new.bin", newBytes)

      assertFailsWith<SimulatedCrashException>("Expected crash at $crashStep") {
        RestoreApplier.applyPendingIfAny(env.rawFs, env.sealedFs, env.noBackupDir, env.filesDir, env.prefsApplier) { step ->
          if (step == crashStep) throw SimulatedCrashException(step)
        }
      }

      val replay = RestoreApplier.applyPendingIfAny(env.rawFs, env.sealedFs, env.noBackupDir, env.filesDir, env.prefsApplier)
      // READY is gone only after everything was applied: the replay just sweeps the stage.
      val expected = if (crashStep == RestoreStep.AFTER_READY_DELETE) RestoreApplyResult.CLEANED_INCOMPLETE else RestoreApplyResult.APPLIED
      assertEquals(expected, replay)
      assertFullyRestored(env)
      assertFalse(env.rawFs.exists(env.filesDir / "attachments/p1/stale.bin"))
      assertContentEquals(newBytes, env.sealedFs.readPlainBytes(env.filesDir / "attachments/p2/new.bin"))
    }

    // FILE_REPLACE_ATTACHMENTS with 0 staged attachments clears stale attachments.
    val emptyEnv = createEnvWithLiveData()
    emptyEnv.rawFs.createDirectories(emptyEnv.filesDir / "attachments/p1")
    emptyEnv.sealedFs.writePlainBytes(emptyEnv.filesDir / "attachments/p1/stale.bin", byteArrayOf(1, 2, 3))
    populateFullStage(emptyEnv)
    emptyEnv.rawFs.write(emptyEnv.stageDir / RestoreApplier.FILE_REPLACE_ATTACHMENTS) { writeUtf8("1\n") }

    val result = RestoreApplier.applyPendingIfAny(emptyEnv.rawFs, emptyEnv.sealedFs, emptyEnv.noBackupDir, emptyEnv.filesDir, emptyEnv.prefsApplier)
    assertEquals(RestoreApplyResult.APPLIED, result)
    assertFullyRestored(emptyEnv)
    assertFalse(emptyEnv.rawFs.exists(emptyEnv.filesDir / "attachments/p1/stale.bin"))
  }

  @Test
  fun replayWithFilesClearedAndHalfMovedDoesNotDeleteMovedFiles() {
    val env = createEnvWithLiveData()
    populateFullStage(env)
    env.rawFs.write(env.stageDir / RestoreApplier.FILE_REPLACE_ATTACHMENTS) { writeUtf8("1\n") }

    // Simulate state right after DB phase + FILES_CLEARED + half of files already moved out of stage/files into filesDir.
    env.rawFs.write(env.stageDir / RestoreApplier.FILE_DB_DONE) { writeUtf8("1\n") }
    env.rawFs.write(env.stageDir / RestoreApplier.FILE_FILES_CLEARED) { writeUtf8("1\n") }

    // Live roots were already cleared and the first half (attachments/p2/moved.bin + profile.txt) already moved to filesDir.
    env.rawFs.deleteRecursively(env.filesDir / "memory", mustExist = false)
    env.rawFs.createDirectories(env.filesDir / "attachments/p2")
    val movedBytes = byteArrayOf(11, 22, 33)
    val remainingBytes = byteArrayOf(44, 55, 66)
    env.sealedFs.writePlainBytes(env.filesDir / "attachments/p2/moved.bin", movedBytes)
    env.rawFs.atomicMove(env.stageDir / RestoreApplier.DIR_FILES / "profile.txt", env.filesDir / "profile.txt")

    // Only the remaining attachment (plus memory/skills/external-ai) remains in stage/files.
    env.rawFs.createDirectories(env.stageDir / RestoreApplier.DIR_FILES / "attachments/p2")
    env.sealedFs.writePlainBytes(env.stageDir / RestoreApplier.DIR_FILES / "attachments/p2/remaining.bin", remainingBytes)

    val result = RestoreApplier.applyPendingIfAny(env.rawFs, env.sealedFs, env.noBackupDir, env.filesDir, env.prefsApplier)
    assertEquals(RestoreApplyResult.APPLIED, result)
    assertFalse(env.rawFs.exists(env.stageDir))

    // Already-moved files must still exist and decrypt cleanly alongside the newly moved files.
    assertContentEquals(movedBytes, env.sealedFs.readPlainBytes(env.filesDir / "attachments/p2/moved.bin"))
    assertContentEquals(remainingBytes, env.sealedFs.readPlainBytes(env.filesDir / "attachments/p2/remaining.bin"))
    assertEquals("restored-profile", env.sealedFs.read(env.filesDir / "profile.txt") { readUtf8() })
    assertEquals("restored-day", env.sealedFs.read(env.filesDir / "memory/daily/2026-12-07.md") { readUtf8() })
  }

  @Test
  fun crossDeviceAtomicMoveFallsBackToCopyAndDelete() {
    val env = createEnvWithLiveData()
    populateFullStage(env)
    env.rawFs.write(env.stageDir / RestoreApplier.FILE_REPLACE_ATTACHMENTS) { writeUtf8("1\n") }
    env.rawFs.createDirectories(env.stageDir / RestoreApplier.DIR_FILES / "attachments/p2")
    val attBytes = byteArrayOf(31, 32, 33, 34)
    env.sealedFs.writePlainBytes(env.stageDir / RestoreApplier.DIR_FILES / "attachments/p2/att.bin", attBytes)

    val stagedFilesPrefix = "${env.stageDir / RestoreApplier.DIR_FILES}/"
    val exdevFs = object : ForwardingFileSystem(env.rawFs) {
      override fun atomicMove(source: Path, target: Path) {
        if (source.toString().startsWith(stagedFilesPrefix)) throw okio.IOException("EXDEV")
        super.atomicMove(source, target)
      }
    }

    val result = RestoreApplier.applyPendingIfAny(exdevFs, env.sealedFs, env.noBackupDir, env.filesDir, env.prefsApplier)
    assertEquals(RestoreApplyResult.APPLIED, result)
    assertFullyRestored(env)
    assertContentEquals(attBytes, env.sealedFs.readPlainBytes(env.filesDir / "attachments/p2/att.bin"))
  }

  @Test
  fun oldBackupWithoutPhoneIdLeavesPcConnectUntouched() {
    val env = createEnvWithLiveData()
    populateFullStage(env)
    val localPcConnect = mapOf(
      "phone_id" to BackupPrefValue.Str("local-id"),
      "enabled" to BackupPrefValue.Bool(true),
      "pairing_secret" to BackupPrefValue.Str("keep-secret"),
    )
    env.prefsApplier.stores["pc_connect"] = localPcConnect

    val result = RestoreApplier.applyPendingIfAny(env.rawFs, env.sealedFs, env.noBackupDir, env.filesDir, env.prefsApplier)
    assertEquals(RestoreApplyResult.APPLIED, result)
    assertEquals(localPcConnect, env.prefsApplier.stores["pc_connect"])
  }

  @Test
  fun backupWithPhoneIdSetsOnlyIdWhenUnpairedAndKeepsLocalIdWhenPaired() {
    // 1) Unpaired phone with enabled=false: sets phone_id without wiping other keys, and restores haku-habit-nudges
    val unpairedEnv = createEnvWithLiveData()
    populateFullStage(unpairedEnv)
    unpairedEnv.prefsApplier.stores["pc_connect"] = mapOf("enabled" to BackupPrefValue.Bool(false))
    unpairedEnv.sealedFs.write(unpairedEnv.stageDir / RestoreApplier.FILE_PREFS) {
      write(
        BackupArchive.encodePrefs(
          mapOf(
            "pc_connect" to mapOf("phone_id" to BackupPrefValue.Str("restored-id-1")),
            "haku-habit-nudges" to mapOf("missed-keys" to BackupPrefValue.StrSet(setOf("m1:2026-12-24"))),
          ),
        ),
      )
    }
    assertEquals(
      RestoreApplyResult.APPLIED,
      RestoreApplier.applyPendingIfAny(unpairedEnv.rawFs, unpairedEnv.sealedFs, unpairedEnv.noBackupDir, unpairedEnv.filesDir, unpairedEnv.prefsApplier),
    )
    assertEquals(
      mapOf(
        "enabled" to BackupPrefValue.Bool(false),
        "phone_id" to BackupPrefValue.Str("restored-id-1"),
      ),
      unpairedEnv.prefsApplier.stores["pc_connect"],
    )
    assertEquals(
      mapOf("missed-keys" to BackupPrefValue.StrSet(setOf("m1:2026-12-24"))),
      unpairedEnv.prefsApplier.stores["haku-habit-nudges"],
    )

    // 2) Already paired phone (enabled=true or pairing secret present): keeps local phone_id and all other keys
    val pairedEnv = createEnvWithLiveData()
    populateFullStage(pairedEnv)
    val pairedStore = mapOf(
      "phone_id" to BackupPrefValue.Str("local-paired-id"),
      "enabled" to BackupPrefValue.Bool(true),
      "pairing_secret" to BackupPrefValue.Str("secret"),
    )
    pairedEnv.prefsApplier.stores["pc_connect"] = pairedStore
    pairedEnv.sealedFs.write(pairedEnv.stageDir / RestoreApplier.FILE_PREFS) {
      write(
        BackupArchive.encodePrefs(
          mapOf("pc_connect" to mapOf("phone_id" to BackupPrefValue.Str("other-phone-id"))),
        ),
      )
    }
    assertEquals(
      RestoreApplyResult.APPLIED,
      RestoreApplier.applyPendingIfAny(pairedEnv.rawFs, pairedEnv.sealedFs, pairedEnv.noBackupDir, pairedEnv.filesDir, pairedEnv.prefsApplier),
    )
    assertEquals(pairedStore, pairedEnv.prefsApplier.stores["pc_connect"])
  }
}
