package com.bbpillow.haku.platform.backup

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.work.WorkManager
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.BuildConfig
import com.bbpillow.haku.platform.DataKeys
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.security.backup.BackupArchive
import com.bbpillow.haku.security.backup.BackupArchiveReader
import com.bbpillow.haku.security.backup.BackupArchiveSink
import com.bbpillow.haku.security.backup.BackupArchiveWriter
import com.bbpillow.haku.security.backup.BackupAuthException
import com.bbpillow.haku.security.backup.BackupContainer
import com.bbpillow.haku.security.backup.BackupCrypto
import com.bbpillow.haku.security.backup.BackupErrorMessages
import com.bbpillow.haku.security.backup.BackupFilesWriteOutput
import com.bbpillow.haku.security.backup.BackupFormatException
import com.bbpillow.haku.security.backup.BackupIoException
import com.bbpillow.haku.security.backup.BackupManifestRecord
import com.bbpillow.haku.security.backup.BackupPaths
import com.bbpillow.haku.security.backup.BackupPrefValue
import com.bbpillow.haku.security.backup.PrefsApplier
import com.bbpillow.haku.security.backup.RecoveryCode
import com.bbpillow.haku.security.backup.RecoveryCodeKind
import com.bbpillow.haku.security.backup.RecoveryCodeRecord
import com.bbpillow.haku.security.backup.RecoveryCodeStore
import com.bbpillow.haku.security.backup.RestoreApplyResult
import com.bbpillow.haku.security.backup.RestoreApplier
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.source

data class BackupWriteOutput(
  val fileCount: Int,
  val hasDb: Boolean,
  val attachmentFileCount: Int = 0,
  val unreadableFileCount: Int = 0,
)

sealed interface BackupRestoreStageOutput {
  data object Staged : BackupRestoreStageOutput
  data class Failed(val thaiMessage: String) : BackupRestoreStageOutput
}

/**
 * Orchestrates encrypted `.hakubak` backups and crash-safe staged restores on Android.
 * Plaintext database or personal files never touch disk at any point.
 */
class BackupManager(private val graph: AppGraph) {

  suspend fun createBackup(destinationUri: Uri, passphrase: String): BackupWriteOutput {
    val app = graph.app
    val uuid = UUID.randomUUID().toString()
    val snapDbFile = File(app.cacheDir, "$SNAP_DB_PREFIX$uuid.db")
    val snapFilesDir = File(app.cacheDir, "$SNAP_FILES_PREFIX$uuid")
    val kDb = BackupCrypto.randomBytes(BackupContainer.DEK_LEN)
    graph.attachmentsInFlight.incrementAndGet()

    try {
      val snapshot = withContext(CaptureController.dispatcher) {
        graph.onCaptureThread()
        val conn = CaptureController.connection(app)
        DataKeys.exportEncryptedSnapshot(conn, snapDbFile, kDb)
        if (!DataKeys.verifyEncryptedDatabase(snapDbFile, kDb)) throw BackupFormatException("snapshot did not verify")
        val snapFiles = copySealedFilesSnapshot(app.filesDir, snapFilesDir)
        val prefs = readAllowedPrefs(app)
        val dbKeyHex = kDb.joinToString("") { "%02x".format(it) }
        val manifest = BackupManifestRecord(
          manifestVersion = BackupManifestRecord.CURRENT_VERSION,
          createdUtcMs = System.currentTimeMillis(),
          appVersionCode = BuildConfig.VERSION_CODE,
          hasDb = true,
          dbKeyHex = dbKeyHex,
          prefs = prefs,
          includesAttachments = true,
        )
        SnapshotData(manifest = manifest, files = snapFiles)
      }

      lateinit var writeOut: BackupFilesWriteOutput
      withContext(Dispatchers.IO) {
        val rawOut = app.contentResolver.openOutputStream(destinationUri, "wt")
          ?: throw BackupIoException("เปิดไฟล์ปลายทางไม่ได้")
        rawOut.use { stream ->
          BufferedOutputStream(stream).use { bufferedOut ->
            BackupContainer.encrypt(passphrase, bufferedOut) { sink ->
              val writer = BackupArchiveWriter(sink)
              writer.writeManifest(snapshot.manifest)
              FileSystem.SYSTEM.source(snapDbFile.path.toPath()).use { dbSource ->
                writer.writeDb(snapDbFile.length(), dbSource)
              }
              writeOut = BackupArchive.writeFilesBestEffort(
                writer = writer,
                entries = snapshot.files.map { (r, f) -> r to f.path.toPath() },
                readPlainBytes = { DataKeys.files.readPlainBytes(it) },
                sourceOf = { ByteArrayInputStream(it).source() },
                onReadError = { _, e -> Log.w("HakuBackup", "skipped unreadable file: ${e::class.simpleName}") },
              )
              writer.finish()
            }
          }
        }
      }

      // Read the finished file back with the same code: a backup that can't be opened is worse than none.
      withContext(Dispatchers.IO) { verifyWrittenBackup(destinationUri, passphrase) }
      return BackupWriteOutput(
        fileCount = writeOut.writtenFiles,
        hasDb = true,
        attachmentFileCount = writeOut.writtenAttachments,
        unreadableFileCount = writeOut.skippedFiles,
      )
    } catch (e: Throwable) {
      // "wt" already truncated the target: don't leave a half file that looks like a backup.
      runCatching { DocumentsContract.deleteDocument(app.contentResolver, destinationUri) }
      throw e
    } finally {
      graph.attachmentsInFlight.decrementAndGet()
      kDb.fill(0)
      deleteSnapshotArtifacts(snapDbFile, snapFilesDir)
    }
  }

  private fun verifyWrittenBackup(uri: Uri, passphrase: String) {
    val input = graph.app.contentResolver.openInputStream(uri) ?: throw BackupIoException("cannot reopen backup")
    BufferedInputStream(input).use { stream ->
      BackupContainer.decrypt(passphrase, stream) { source ->
        BackupArchiveReader.read(
          source,
          object : BackupArchiveSink {
            override fun onManifest(manifest: BackupManifestRecord) = Unit
            override fun onDb(sizeBytes: Long, source: BufferedSource) = source.skip(sizeBytes)
            override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) = source.skip(sizeBytes)
          },
        )
      }
    }
  }

  suspend fun stageRestore(sourceUri: Uri, passphrase: String): BackupRestoreStageOutput {
    val app = graph.app
    graph.warmth.stop()

    return withContext(Dispatchers.IO) {
      val stageDir = File(app.noBackupFilesDir, RestoreApplier.STAGE_DIR_NAME)
      stageDir.deleteRecursively()
      if (!stageDir.mkdirs() && !stageDir.isDirectory) {
        return@withContext BackupRestoreStageOutput.Failed("สร้างพื้นที่พักไฟล์ไม่สำเร็จ")
      }

      var kDb: ByteArray? = null
      try {
        val rawIn = app.contentResolver.openInputStream(sourceUri)
          ?: run {
            stageDir.deleteRecursively()
            return@withContext BackupRestoreStageOutput.Failed("เปิดไฟล์สำรองไม่ได้")
          }

        var manifest: BackupManifestRecord? = null
        var dbWritten = false
        val stagedDb = File(stageDir, RestoreApplier.FILE_DB)

        rawIn.use { stream ->
          BufferedInputStream(stream).use { bufferedIn ->
            BackupContainer.decrypt(passphrase, bufferedIn) { decryptedSource ->
              BackupArchiveReader.read(
                decryptedSource,
                object : BackupArchiveSink {
                  override fun onManifest(manifestRecord: BackupManifestRecord) {
                    if (manifestRecord.appVersionCode > BuildConfig.VERSION_CODE) {
                      throw NewerBackupVersionException()
                    }
                    manifest = manifestRecord
                    if (manifestRecord.hasDb) {
                      kDb = hexToBytes(manifestRecord.dbKeyHex)
                    }
                  }

                  override fun onDb(sizeBytes: Long, source: BufferedSource) {
                    FileSystem.SYSTEM.sink(stagedDb.path.toPath()).buffer().use { out ->
                      out.writeAll(source)
                    }
                    dbWritten = true
                  }

                  override fun onFile(relPath: String, sizeBytes: Long, source: BufferedSource) {
                    if (!BackupPaths.isAllowedRestoreFile(relPath)) {
                      throw BackupFormatException("Disallowed path in archive")
                    }
                    val dst = File(stageDir, "${RestoreApplier.DIR_FILES}/$relPath")
                    dst.parentFile?.mkdirs()
                    val plain = source.readByteArray(sizeBytes)
                    DataKeys.files.writePlainBytes(dst.path.toPath(), plain)
                  }
                },
              )
            }
          }
        }

        val m = manifest ?: throw BackupFormatException("Missing manifest")
        if (m.appVersionCode > BuildConfig.VERSION_CODE) {
          stageDir.deleteRecursively()
          return@withContext BackupRestoreStageOutput.Failed("ไฟล์นี้มาจาก Haku รุ่นใหม่กว่า อัปเดตแอปก่อน")
        }
        if (!m.hasDb) throw BackupFormatException("backup without a database") // Haku never writes one; it would erase the DB
        if (m.hasDb) {
          val rawKey = kDb ?: throw BackupAuthException()
          if (!dbWritten || rawKey.size != BackupContainer.DEK_LEN || !DataKeys.verifyEncryptedDatabase(stagedDb, rawKey)) {
            throw BackupAuthException()
          }
          val sealedKey = DataKeys.cipher.seal(rawKey)
          writeSyncedFile(File(stageDir, RestoreApplier.FILE_DB_KEY), sealedKey)
        } else {
          writeSyncedFile(File(stageDir, RestoreApplier.FILE_NO_DB), "1\n".encodeToByteArray())
        }

        if (m.includesAttachments) {
          writeSyncedFile(File(stageDir, RestoreApplier.FILE_REPLACE_ATTACHMENTS), "1\n".encodeToByteArray())
        }

        val prefsBytes = BackupArchive.encodePrefs(m.prefs)
        DataKeys.files.write(File(stageDir, RestoreApplier.FILE_PREFS).path.toPath()) {
          write(prefsBytes)
        }

        val normalizedCode = RecoveryCode.normalize(passphrase)
        val kind = if (RecoveryCode.isValidWordCode(normalizedCode)) {
          RecoveryCodeKind.GENERATED_WORDS
        } else {
          RecoveryCodeKind.CUSTOM_PASSPHRASE
        }
        RecoveryCodeStore(
          DataKeys.files,
          File(stageDir, RestoreApplier.FILE_BACKUP_CODE).path.toPath(),
        ).save(
          RecoveryCodeRecord(
            code = normalizedCode,
            kind = kind,
            createdUtcMs = System.currentTimeMillis(),
          ),
        )

        // Everything staged must be on disk before READY is: after a power cut, READY must never outlive its files.
        stageDir.walkTopDown().filter { it.isFile }.forEach { f -> FileOutputStream(f, true).use { it.fd.sync() } }
        val readyTmp = File(stageDir, "${RestoreApplier.FILE_READY}.tmp")
        val readyFile = File(stageDir, RestoreApplier.FILE_READY)
        writeSyncedFile(readyTmp, "1\n".encodeToByteArray())
        if (!readyTmp.renameTo(readyFile)) {
          throw BackupIoException("Failed to commit READY marker")
        }

        WorkManager.getInstance(app).cancelAllWork()
        CaptureController.stop(app)
        NotificationManagerCompat.from(app).cancelAll()
        BackupRestoreStageOutput.Staged
      } catch (_: NewerBackupVersionException) {
        stageDir.deleteRecursively()
        BackupRestoreStageOutput.Failed("ไฟล์นี้มาจาก Haku รุ่นใหม่กว่า อัปเดตแอปก่อน")
      } catch (e: CancellationException) {
        stageDir.deleteRecursively()
        throw e
      } catch (_: BackupIoException) {
        stageDir.deleteRecursively()
        BackupRestoreStageOutput.Failed("อ่านหรือเขียนไฟล์สำรองไม่สำเร็จ")
      } catch (_: java.io.IOException) {
        stageDir.deleteRecursively()
        BackupRestoreStageOutput.Failed("อ่านหรือเขียนไฟล์สำรองไม่สำเร็จ")
      } catch (_: Throwable) {
        stageDir.deleteRecursively()
        BackupRestoreStageOutput.Failed(BackupErrorMessages.AUTH_ERROR_THAI)
      } finally {
        kDb?.fill(0)
      }
    }
  }

  private fun copySealedFilesSnapshot(filesDir: File, snapFilesDir: File): List<Pair<String, File>> {
    val result = ArrayList<Pair<String, File>>()
    for (root in BackupPaths.INCLUDED_FILE_ROOTS) {
      if (root == BackupPaths.ATTACHMENTS_ROOT) continue
      val srcRoot = File(filesDir, root)
      if (!srcRoot.exists()) continue
      if (srcRoot.isFile) {
        if (isTransientTemp(srcRoot.name) || !BackupPaths.isAllowedRestoreFile(root)) continue
        val dst = File(snapFilesDir, root)
        copyRawFile(srcRoot, dst)
        result += root to dst
      } else if (srcRoot.isDirectory) {
        collectAndCopyDir(srcRoot, root, snapFilesDir, result)
      }
    }
    val attachmentsDir = File(filesDir, BackupPaths.ATTACHMENTS_ROOT)
    if (attachmentsDir.isDirectory) {
      collectLiveFilesDir(attachmentsDir, BackupPaths.ATTACHMENTS_ROOT, result)
    }
    return result
  }

  private fun collectLiveFilesDir(
    dir: File,
    relPrefix: String,
    out: MutableList<Pair<String, File>>,
  ) {
    collectAllowedFiles(dir, relPrefix, out) { _, child -> child }
  }

  private fun collectAndCopyDir(
    dir: File,
    relPrefix: String,
    snapFilesDir: File,
    out: MutableList<Pair<String, File>>,
  ) {
    collectAllowedFiles(dir, relPrefix, out) { relPath, child ->
      File(snapFilesDir, relPath).also { copyRawFile(child, it) }
    }
  }

  private fun collectAllowedFiles(
    dir: File,
    relPrefix: String,
    out: MutableList<Pair<String, File>>,
    resolveFile: (relPath: String, file: File) -> File,
  ) {
    val children = dir.listFiles()?.sortedBy { it.name } ?: return
    for (child in children) {
      val relPath = "$relPrefix/${child.name}"
      if (child.isDirectory) {
        collectAllowedFiles(child, relPath, out, resolveFile)
      } else if (child.isFile) {
        if (isTransientTemp(child.name) || !BackupPaths.isAllowedRestoreFile(relPath)) continue
        out += relPath to resolveFile(relPath, child)
      }
    }
  }

  private fun copyRawFile(src: File, dst: File) {
    dst.parentFile?.mkdirs()
    src.inputStream().use { input ->
      FileOutputStream(dst).use { output ->
        input.copyTo(output)
      }
    }
  }

  private fun readAllowedPrefs(context: Context): Map<String, Map<String, BackupPrefValue>> {
    val out = LinkedHashMap<String, Map<String, BackupPrefValue>>()
    for (storeName in BackupPaths.ALL_BACKUP_PREF_STORES) {
      val entries = context.getSharedPreferences(storeName, Context.MODE_PRIVATE).all
      if (entries.isEmpty()) continue
      val mapped = LinkedHashMap<String, BackupPrefValue>()
      for ((key, rawVal) in entries) {
        if (!BackupPaths.isAllowedPrefEntry(storeName, key)) continue
        if (storeName == BackupPaths.PC_CONNECT_STORE && (rawVal as? String).isNullOrBlank()) continue
        val converted = when (rawVal) {
          is Boolean -> BackupPrefValue.Bool(rawVal)
          is Int -> BackupPrefValue.IntVal(rawVal)
          is Long -> BackupPrefValue.LongVal(rawVal)
          is Float -> BackupPrefValue.FloatVal(rawVal)
          is String -> BackupPrefValue.Str(rawVal)
          is Set<*> -> BackupPrefValue.StrSet(rawVal.filterIsInstance<String>().toSet())
          else -> null
        }
        if (converted != null) mapped[key] = converted
      }
      if (mapped.isNotEmpty()) out[storeName] = mapped
    }
    return out
  }

  private fun deleteSnapshotArtifacts(snapDbFile: File, snapFilesDir: File) {
    listOf("", "-wal", "-shm", "-journal").forEach { s -> File(snapDbFile.path + s).delete() }
    snapFilesDir.deleteRecursively()
  }

  private fun writeSyncedFile(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    FileOutputStream(file).use { out ->
      out.write(bytes)
      out.fd.sync()
    }
  }

  private fun isTransientTemp(name: String): Boolean =
    name.endsWith(".tmp") || name.endsWith(".sealtmp")

  private fun hexToBytes(hex: String): ByteArray {
    if (hex.length % 2 != 0) throw BackupFormatException("Invalid hex length")
    return ByteArray(hex.length / 2) { i ->
      hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
  }

  private class NewerBackupVersionException : Exception()

  private class SnapshotData(
    val manifest: BackupManifestRecord,
    val files: List<Pair<String, File>>,
  )

  private class AndroidPrefsApplier(private val context: Context) : PrefsApplier {
    @SuppressLint("ApplySharedPref")
    override fun replaceAll(storeName: String, values: Map<String, BackupPrefValue>) {
      val editor = context.getSharedPreferences(storeName, Context.MODE_PRIVATE).edit().clear()
      for ((key, value) in values) {
        when (value) {
          is BackupPrefValue.Bool -> editor.putBoolean(key, value.value)
          is BackupPrefValue.IntVal -> editor.putInt(key, value.value)
          is BackupPrefValue.LongVal -> editor.putLong(key, value.value)
          is BackupPrefValue.FloatVal -> editor.putFloat(key, value.value)
          is BackupPrefValue.Str -> editor.putString(key, value.value)
          is BackupPrefValue.StrSet -> editor.putStringSet(key, value.value)
        }
      }
      check(editor.commit()) { "Failed to commit restored prefs for $storeName" }
    }

    @SuppressLint("ApplySharedPref")
    override fun setPhoneIdIfUnpaired(phoneId: String) {
      val prefs = context.getSharedPreferences(BackupPaths.PC_CONNECT_STORE, Context.MODE_PRIVATE)
      val all = prefs.all
      val localId = all[BackupPaths.PC_CONNECT_PHONE_ID_KEY] as? String
      val enabled = all["enabled"] as? Boolean
      if (BackupPaths.shouldKeepLocalPhoneId(localId, enabled, all.keys)) return
      check(prefs.edit().putString(BackupPaths.PC_CONNECT_PHONE_ID_KEY, phoneId).commit()) {
        "Failed to commit restored phone_id for ${BackupPaths.PC_CONNECT_STORE}"
      }
    }
  }

  companion object {
    const val MIME_TYPE = "application/octet-stream"
    private const val SNAP_DB_PREFIX = "backup-snap-"
    private const val SNAP_FILES_PREFIX = "backup-files-"
    private const val MAX_APPLY_ATTEMPTS = 3

    fun defaultFileName(todayDay: String): String = "haku-backup-$todayDay.hakubak"

    /**
     * Runs before AppGraph. A failure is retried on the next launches (steps are replayable); after [MAX_APPLY_ATTEMPTS]
     * the stage is dropped so the app opens instead of crash-looping.
     * ponytail: a dropped stage after a partial apply leaves a mix of old and restored data; surface it in the UI if it ever happens.
     */
    fun applyPendingRestore(context: Context): RestoreApplyResult {
      val stageDir = File(context.noBackupFilesDir, RestoreApplier.STAGE_DIR_NAME)
      val attemptsFile = File(stageDir, "ATTEMPTS")
      if (File(stageDir, RestoreApplier.FILE_READY).exists()) {
        val attempts = (attemptsFile.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: 0) + 1
        if (attempts > MAX_APPLY_ATTEMPTS) {
          Log.e("HakuBackup", "restore apply gave up after ${attempts - 1} attempts")
          stageDir.deleteRecursively()
          return RestoreApplyResult.CLEANED_INCOMPLETE
        }
        attemptsFile.writeText("$attempts")
      }
      return try {
        RestoreApplier.applyPendingIfAny(
          rawFs = FileSystem.SYSTEM,
          sealedFs = DataKeys.files,
          noBackupDir = context.noBackupFilesDir.path.toPath(),
          filesDir = context.filesDir.path.toPath(),
          prefsApplier = AndroidPrefsApplier(context),
        )
      } catch (e: Exception) {
        Log.e("HakuBackup", "restore apply failed: ${e::class.simpleName}")
        RestoreApplyResult.CLEANED_INCOMPLETE // stage kept; the next launch retries
      }
    }

    fun cleanupOrphanSnapshots(context: Context) {
      context.cacheDir.listFiles()?.forEach { entry ->
        if (entry.name.startsWith(SNAP_DB_PREFIX) || entry.name.startsWith(SNAP_FILES_PREFIX)) {
          entry.deleteRecursively()
        }
      }
    }
  }
}
