package com.bbpillow.haku.security.backup

import okio.Buffer
import okio.FileSystem
import okio.Path

interface PrefsApplier {
  fun replaceAll(storeName: String, values: Map<String, BackupPrefValue>)

  /**
   * Restores only `phone_id` into `pc_connect` without wiping other keys, and keeps the local ID if this phone
   * already has a pairing in that store.
   */
  fun setPhoneIdIfUnpaired(phoneId: String) {}
}

enum class RestoreStep {
  BEFORE_DB_KEY_MOVE,
  AFTER_DB_KEY_MOVE,
  AFTER_DB_MOVE,
  BEFORE_FILES_COPY,
  MID_FILES_COPY,
  BEFORE_CODE_COPY,
  BEFORE_PREFS_APPLY,
  BEFORE_READY_DELETE,
  AFTER_READY_DELETE,
}

enum class RestoreApplyResult {
  NOTHING_PENDING,
  CLEANED_INCOMPLETE,
  APPLIED,
}

object RestoreApplier {
  const val STAGE_DIR_NAME = "restore-stage"
  const val FILE_READY = "READY"
  const val FILE_DB_DONE = "DB_DONE"
  const val FILE_FILES_CLEARED = "FILES_CLEARED"
  const val FILE_FILES_DONE = "FILES_DONE"
  const val FILE_CODE_DONE = "CODE_DONE"
  const val FILE_PREFS_DONE = "PREFS_DONE"
  const val FILE_NO_DB = "NO_DB"
  const val FILE_REPLACE_ATTACHMENTS = "REPLACE_ATTACHMENTS"
  const val FILE_DB = "haku.db"
  const val FILE_DB_KEY = "haku.dbkey"
  const val FILE_BACKUP_CODE = "backup.code"
  const val FILE_PREFS = "prefs.dat"
  const val DIR_FILES = "files"

  private val DB_SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

  fun applyPendingIfAny(
    rawFs: FileSystem,
    sealedFs: FileSystem,
    noBackupDir: Path,
    filesDir: Path,
    prefsApplier: PrefsApplier,
    onStep: (RestoreStep) -> Unit = {},
  ): RestoreApplyResult {
    val stageDir = noBackupDir / STAGE_DIR_NAME
    if (!rawFs.exists(stageDir)) return RestoreApplyResult.NOTHING_PENDING

    val readyFile = stageDir / FILE_READY
    if (!rawFs.exists(readyFile)) {
      rawFs.deleteRecursively(stageDir, mustExist = false)
      return RestoreApplyResult.CLEANED_INCOMPLETE
    }

    // A staged key without its DB (lost after a power cut) would swap in a key the old DB can't open: drop the stage,
    // live data untouched. Once the key has moved, the DB is the only thing left to move, so this can't misfire on replay.
    val stagedDb = stageDir / FILE_DB
    val dbMissing = !rawFs.exists(stagedDb) || (rawFs.metadata(stagedDb).size ?: 0L) == 0L
    if (!rawFs.exists(stageDir / FILE_DB_DONE) && rawFs.exists(stageDir / FILE_DB_KEY) && dbMissing) {
      rawFs.deleteRecursively(stageDir, mustExist = false)
      return RestoreApplyResult.CLEANED_INCOMPLETE
    }

    applyDbPhase(rawFs, stageDir, noBackupDir, onStep)
    applyFilesPhase(rawFs, stageDir, filesDir, onStep)
    applyCodePhase(rawFs, stageDir, noBackupDir, onStep)
    applyPrefsPhase(rawFs, sealedFs, stageDir, prefsApplier, onStep)

    onStep(RestoreStep.BEFORE_READY_DELETE)
    rawFs.delete(readyFile, mustExist = false)
    onStep(RestoreStep.AFTER_READY_DELETE)
    rawFs.deleteRecursively(stageDir, mustExist = false)
    return RestoreApplyResult.APPLIED
  }

  private fun applyDbPhase(
    rawFs: FileSystem,
    stageDir: Path,
    noBackupDir: Path,
    onStep: (RestoreStep) -> Unit,
  ) {
    if (rawFs.exists(stageDir / FILE_DB_DONE)) return

    deleteDbSidecars(rawFs, noBackupDir)
    if (rawFs.exists(stageDir / FILE_NO_DB)) {
      rawFs.delete(noBackupDir / FILE_DB, mustExist = false)
      rawFs.delete(noBackupDir / FILE_DB_KEY, mustExist = false)
    } else {
      onStep(RestoreStep.BEFORE_DB_KEY_MOVE)
      val stagedKey = stageDir / FILE_DB_KEY
      if (rawFs.exists(stagedKey)) {
        rawFs.atomicMove(stagedKey, noBackupDir / FILE_DB_KEY)
      }
      onStep(RestoreStep.AFTER_DB_KEY_MOVE)

      val stagedDb = stageDir / FILE_DB
      if (rawFs.exists(stagedDb)) {
        rawFs.atomicMove(stagedDb, noBackupDir / FILE_DB)
      }
      onStep(RestoreStep.AFTER_DB_MOVE)
    }
    writeMarker(rawFs, stageDir, FILE_DB_DONE)
  }

  private fun applyFilesPhase(
    rawFs: FileSystem,
    stageDir: Path,
    filesDir: Path,
    onStep: (RestoreStep) -> Unit,
  ) {
    if (rawFs.exists(stageDir / FILE_FILES_DONE)) return

    onStep(RestoreStep.BEFORE_FILES_COPY)
    val replaceAttachments = rawFs.exists(stageDir / FILE_REPLACE_ATTACHMENTS)
    if (!rawFs.exists(stageDir / FILE_FILES_CLEARED)) {
      for (root in BackupPaths.INCLUDED_FILE_ROOTS) {
        if (root == BackupPaths.ATTACHMENTS_ROOT && !replaceAttachments) continue
        rawFs.deleteRecursively(filesDir / root, mustExist = false)
      }
      // mcp-keys/ and external-ai/key are not in backups and stay as they are: a same-phone restore keeps the user's keys.
      writeMarker(rawFs, stageDir, FILE_FILES_CLEARED)
    }

    val stagedFilesDir = stageDir / DIR_FILES
    if (rawFs.exists(stagedFilesDir)) {
      val files = ArrayList<Pair<String, Path>>()
      collectRegularFiles(rawFs, stagedFilesDir, prefix = "", out = files)
      var midSignaled = false
      for ((relPath, srcPath) in files) {
        if (!BackupPaths.isAllowedRestoreFile(relPath)) continue
        moveFile(rawFs, srcPath, filesDir / relPath)
        if (!midSignaled) {
          midSignaled = true
          onStep(RestoreStep.MID_FILES_COPY)
        }
      }
    }
    writeMarker(rawFs, stageDir, FILE_FILES_DONE)
  }

  private fun applyCodePhase(
    rawFs: FileSystem,
    stageDir: Path,
    noBackupDir: Path,
    onStep: (RestoreStep) -> Unit,
  ) {
    if (rawFs.exists(stageDir / FILE_CODE_DONE)) return

    onStep(RestoreStep.BEFORE_CODE_COPY)
    val stagedCode = stageDir / FILE_BACKUP_CODE
    val liveCode = noBackupDir / FILE_BACKUP_CODE
    if (rawFs.exists(stagedCode)) {
      copyFile(rawFs, stagedCode, liveCode)
    } else {
      rawFs.delete(liveCode, mustExist = false)
    }
    writeMarker(rawFs, stageDir, FILE_CODE_DONE)
  }

  private fun applyPrefsPhase(
    rawFs: FileSystem,
    sealedFs: FileSystem,
    stageDir: Path,
    prefsApplier: PrefsApplier,
    onStep: (RestoreStep) -> Unit,
  ) {
    if (rawFs.exists(stageDir / FILE_PREFS_DONE)) return

    onStep(RestoreStep.BEFORE_PREFS_APPLY)
    val stagedPrefs = stageDir / FILE_PREFS
    val decoded = if (rawFs.exists(stagedPrefs)) {
      BackupArchive.decodePrefs(sealedFs.read(stagedPrefs) { readByteArray() })
    } else {
      emptyMap()
    }

    for (storeName in BackupPaths.ALLOWED_PREF_STORES) {
      val values = decoded[storeName].orEmpty()
      val effective = if (storeName == "capture") {
        values.toMutableMap().apply { put("enabled", BackupPrefValue.Bool(false)) }
      } else {
        values
      }
      prefsApplier.replaceAll(storeName, effective)
    }
    val phoneId = (decoded[BackupPaths.PC_CONNECT_STORE]?.get(BackupPaths.PC_CONNECT_PHONE_ID_KEY) as? BackupPrefValue.Str)
      ?.value
      ?.takeIf { it.isNotBlank() }
    if (phoneId != null) {
      prefsApplier.setPhoneIdIfUnpaired(phoneId)
    }
    writeMarker(rawFs, stageDir, FILE_PREFS_DONE)
  }

  private fun deleteDbSidecars(rawFs: FileSystem, noBackupDir: Path) {
    for (suffix in DB_SIDECAR_SUFFIXES) {
      rawFs.delete(noBackupDir / "$FILE_DB$suffix", mustExist = false)
    }
  }

  private fun collectRegularFiles(
    rawFs: FileSystem,
    dir: Path,
    prefix: String,
    out: MutableList<Pair<String, Path>>,
  ) {
    for (entry in rawFs.list(dir).sortedBy { it.name }) {
      val rel = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
      val meta = rawFs.metadata(entry)
      if (meta.isDirectory) {
        collectRegularFiles(rawFs, entry, rel, out)
      } else if (meta.isRegularFile) {
        out += rel to entry
      }
    }
  }

  private fun moveFile(rawFs: FileSystem, src: Path, dst: Path) {
    // Already moved before a crash: replay treats a missing staged source as success.
    if (!rawFs.exists(src)) return
    dst.parent?.let { rawFs.createDirectories(it) }
    try {
      rawFs.atomicMove(src, dst)
    } catch (_: okio.IOException) {
      if (!rawFs.exists(src)) return
      copyFile(rawFs, src, dst)
      rawFs.delete(src, mustExist = false)
    }
  }

  private fun copyFile(rawFs: FileSystem, src: Path, dst: Path) {
    dst.parent?.let { rawFs.createDirectories(it) }
    val tmp = dst.parent!! / "${dst.name}.tmp"
    rawFs.source(src).use { input ->
      rawFs.sink(tmp).use { output ->
        val buf = Buffer()
        while (input.read(buf, 8192L) != -1L) {
          output.write(buf, buf.size)
        }
      }
    }
    rawFs.atomicMove(tmp, dst)
  }

  private fun writeMarker(rawFs: FileSystem, stageDir: Path, name: String) {
    val tmp = stageDir / "$name.tmp"
    rawFs.write(tmp) { writeUtf8("1\n") }
    rawFs.atomicMove(tmp, stageDir / name)
  }
}
