package com.bbpillow.haku.security.backup

import com.bbpillow.haku.security.JvmGcmCipher
import com.bbpillow.haku.security.SealedFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class RestoreApplierTest {
  private class FakePrefsApplier : PrefsApplier {
    val stores = LinkedHashMap<String, Map<String, BackupPrefValue>>()

    override fun replaceAll(storeName: String, values: Map<String, BackupPrefValue>) {
      stores[storeName] = values.toMap()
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
}
