package com.bbpillow.haku.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.bbpillow.haku.security.DataKeyInput
import com.bbpillow.haku.security.DataKeyPolicy
import com.bbpillow.haku.security.DataKeyStatus
import com.bbpillow.haku.security.FileCipher
import com.bbpillow.haku.security.SealedFileSystem
import com.bbpillow.haku.security.backup.BackupPaths
import com.bbpillow.haku.security.backup.RestoreApplier
import java.io.File
import java.io.FileOutputStream
import android.security.keystore.KeyPermanentlyInvalidatedException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * D11 at-rest encryption. One AES-256-GCM key lives in the Android Keystore (never leaves it, not in backups) and
 * seals both the app's files ([files]) and the random SQLCipher key of `haku.db` ([openDatabase]).
 *
 * The key needs no user auth on purpose: capture, the evening summary and brief workers open the DB in the
 * background with the phone locked. The app lock ([BiometricLock]) stays a UI gate.
 * ponytail: no StrongBox (slow per call, many files); add for the DB key wrap only if a threat model needs it.
 */
/** The database key cannot be unwrapped (Keystore key gone). No message on purpose: nothing about the data goes to a log. */
class DataKeyLostException : IllegalStateException("data key lost")

object DataKeys {
  private const val ALIAS = "haku-d11"
  internal const val DB_KEY_FILE = "haku.dbkey"
  private const val TAG = "HakuD11"
  private val PAIRING_TABLES = listOf("ext_pc_link", "ext_chat_link")

  private val key: SecretKey by lazy {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (ks.getKey(ALIAS, null) as SecretKey?) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
      init(
        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256)
          .build(),
      )
      generateKey()
    }
  }

  /** IV (12 bytes, chosen by the Keystore) + ciphertext + 16-byte tag. */
  val cipher = object : FileCipher {
    override fun seal(plain: ByteArray): ByteArray {
      val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
      val out = ByteArray(12 + c.getOutputSize(plain.size))
      c.iv.copyInto(out)
      val n = c.doFinal(plain, 0, plain.size, out, 12)
      return if (12 + n == out.size) out else out.copyOf(12 + n)
    }

    override fun open(sealed: ByteArray): ByteArray = open(sealed, 0, sealed.size)

    override fun open(sealed: ByteArray, offset: Int, length: Int): ByteArray {
      if (length < 28) throw AEADBadTagException("sealed blob too short")
      val c = Cipher.getInstance("AES/GCM/NoPadding")
        .apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, offset, 12)) }
      return c.doFinal(sealed, offset + 12, length - 12)
    }
  }

  /** The file system every personal-data store must use. */
  val files: SealedFileSystem by lazy { SealedFileSystem(FileSystem.SYSTEM, cipher) }

  /**
   * Opens `noBackupFilesDir/haku.db` with SQLCipher. A pre-D11 plaintext DB is converted first, so a dev install
   * keeps its data. Conversion is crash-safe: export to `.enc`, move the plaintext aside to `.plain`, move `.enc` in,
   * and drop `.plain` only after the encrypted DB opened. A crash at any step is finished on the next launch.
   * A lost Keystore key throws [DataKeyLostException] before anything is created or opened (never a silent new key);
   * the UI asks [inspect] first and shows the key-lost screen.
   */
  fun openDatabase(context: Context, db: File = File(context.noBackupFilesDir, "haku.db")): SQLiteConnection {
    if (inspect(context, db) == DataKeyStatus.KEY_LOST) throw DataKeyLostException()
    System.loadLibrary("sqlcipher")
    val passphrase = dbPassphrase(context)
    val enc = File(db.path + ".enc")
    val plain = File(db.path + ".plain")
    if (!db.exists() && enc.exists() && plain.exists()) check(enc.renameTo(db)) { "could not finish the database swap" }
    if (isPlaintextSqlite(db)) encryptInPlace(db, enc, plain, passphrase)
    return driver(passphrase).open(db.path).also {
      if (plain.exists()) listOf("", "-wal", "-shm", "-journal").forEach { s -> File(plain.path + s).delete() }
    }
  }

  /**
   * Looks without writing: never creates the Keystore key or the key file. Only a definite loss is KEY_LOST (key alias
   * gone, [UnrecoverableKeyException], [KeyPermanentlyInvalidatedException], [AEADBadTagException], a key file too short
   * to be one). Any other failure (Keystore busy, I/O) is rethrown: that may pass, so it must not offer a reset.
   */
  fun inspect(context: Context, db: File = File(context.noBackupFilesDir, "haku.db")): DataKeyStatus {
    val keyFile = File(context.noBackupFilesDir, DB_KEY_FILE)
    val keystorePresent = existingKey() != null
    val opens = keyFile.exists() && keystorePresent && keyFileOpens(keyFile)
    return DataKeyPolicy.status(DataKeyInput(db.exists(), isPlaintextSqlite(db), keyFile.exists(), keystorePresent, opens))
  }

  private fun existingKey(): SecretKey? = try {
    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as SecretKey?
  } catch (e: UnrecoverableKeyException) {
    null
  }

  private fun keyFileOpens(f: File): Boolean {
    val bytes = f.readBytes()
    if (bytes.size < DataKeyPolicy.MIN_SEALED_KEY_BYTES) return false
    return try {
      cipher.open(bytes)
      true
    } catch (e: Exception) {
      if (isKeyLost(e)) false else throw e
    }
  }

  private fun isKeyLost(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(5).any {
    it is KeyPermanentlyInvalidatedException || it is UnrecoverableKeyException || it is AEADBadTagException
  }

  /**
   * The user's "start over" after a lost key: deletes the database, its key file, the sealed files (unreadable too) and
   * the Keystore alias (see [deleteUserFiles] for what stays). Callers must have asked twice; nothing here asks.
   */
  fun wipeAfterKeyLoss(context: Context) {
    deleteUserFiles(context.filesDir, context.noBackupFilesDir)
    runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
  }

  // SQLCipher's default handler deletes the file on "corruption", which is also what a wrong key looks like.
  // Never delete the user's data on our own: fail loudly and keep the file.
  private val keepFile = DatabaseErrorHandler { _, e -> Log.e(TAG, "haku.db reported corrupt, file kept", e) }

  private fun driver(passphrase: ByteArray) = SQLCipherDriver(passphrase, null, keepFile)

  /** Raw-key form `x'<64 hex>'` skips SQLCipher's PBKDF2, so opening stays instant; the key is already random. */
  internal fun formatRawKeyPassphrase(rawKey: ByteArray): ByteArray {
    require(rawKey.size == 32) { "Expected 32-byte raw SQLCipher key, got ${rawKey.size}" }
    return "x'${rawKey.joinToString("") { "%02x".format(it) }}'".encodeToByteArray()
  }

  /** Verifies that [dbFile] opens with [rawKey], can query `sqlite_master`, and passes `PRAGMA quick_check(1)`. */
  internal fun verifyEncryptedDatabase(dbFile: File, rawKey: ByteArray): Boolean {
    if (!dbFile.isFile) return false
    System.loadLibrary("sqlcipher")
    val passphrase = formatRawKeyPassphrase(rawKey)
    return try {
      driver(passphrase).open(dbFile.path).use { conn ->
        // An empty file opens as a new empty DB and passes quick_check, so also require the capture table every install has.
        conn.prepare("SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = 'events'").use { st ->
          check(st.step() && st.getLong(0) == 1L)
        }
        conn.prepare("PRAGMA quick_check(1)").use { st ->
          check(st.step())
          check(st.getText(0).equals("ok", ignoreCase = true))
        }
      }
      true
    } catch (_: Throwable) {
      false
    } finally {
      passphrase.fill(0)
      listOf("-wal", "-shm", "-journal").forEach { s -> File(dbFile.path + s).delete() }
    }
  }

  /** Exports the live encrypted [conn] into a fresh SQLCipher database at [destFile] keyed with [rawKey]. */
  internal fun exportEncryptedSnapshot(conn: SQLiteConnection, destFile: File, rawKey: ByteArray) {
    listOf("", "-wal", "-shm", "-journal").forEach { s -> File(destFile.path + s).delete() }
    val passphrase = formatRawKeyPassphrase(rawKey)
    val alias = "backup_enc_${System.nanoTime()}" // unique: a failed DETACH must not block the next backup's ATTACH
    var attached = false
    try {
      val userVersion = conn.prepare("PRAGMA user_version").use { st ->
        if (st.step()) st.getLong(0) else 0L
      }
      conn.execSQL("ATTACH DATABASE '${destFile.path.replace("'", "''")}' AS $alias KEY \"${passphrase.decodeToString()}\"")
      attached = true
      conn.prepare("SELECT sqlcipher_export('$alias')").use { it.step() }
      // Pairing keys stay on this phone: a restored copy must be paired again. secure_delete zeroes the freed pages.
      conn.prepare("PRAGMA $alias.secure_delete = ON").use { it.step() }
      for (table in PAIRING_TABLES) {
        val exists = conn.prepare("SELECT 1 FROM $alias.sqlite_master WHERE type = 'table' AND name = '$table'").use { it.step() }
        if (exists) conn.execSQL("DELETE FROM $alias.$table")
      }
      if (userVersion != 0L) {
        conn.execSQL("PRAGMA $alias.user_version = $userVersion")
      }
    } finally {
      if (attached) {
        runCatching { conn.execSQL("DETACH DATABASE $alias") }
          .onFailure { android.util.Log.w("HakuBackup", "detach failed: ${it::class.simpleName}") }
      }
      passphrase.fill(0)
    }
  }

  private fun dbPassphrase(context: Context): ByteArray {
    val f = File(context.noBackupFilesDir, DB_KEY_FILE)
    val raw = if (f.exists()) cipher.open(f.readBytes()) else ByteArray(32).also {
      SecureRandom().nextBytes(it)
      val tmp = File(f.path + ".tmp")
      FileOutputStream(tmp).use { out -> out.write(cipher.seal(it)); out.fd.sync() } // durable before any DB uses it
      check(tmp.renameTo(f)) { "could not store the database key" }
    }
    return try {
      formatRawKeyPassphrase(raw)
    } finally {
      raw.fill(0)
    }
  }

  private fun isPlaintextSqlite(db: File): Boolean = db.exists() && db.length() >= 16 &&
    ByteArray(16).also { b -> db.inputStream().use { it.read(b) } }.contentEquals("SQLite format 3\u0000".encodeToByteArray())

  private fun encryptInPlace(db: File, enc: File, plain: File, passphrase: ByteArray) {
    enc.delete() // a half-written export from an earlier crash
    driver(ByteArray(0)).open(db.path).use { c ->
      c.execSQL("ATTACH DATABASE '${enc.path.replace("'", "''")}' AS enc KEY \"${passphrase.decodeToString()}\"")
      c.prepare("SELECT sqlcipher_export('enc')").use { it.step() }
      c.execSQL("DETACH DATABASE enc")
    } // closing checkpoints the plaintext WAL, so haku.db alone holds everything
    listOf("-wal", "-shm", "-journal").forEach { s -> File(db.path + s).renameTo(File(plain.path + s)) }
    check(db.renameTo(plain)) { "could not move the plaintext database aside" }
    check(enc.renameTo(db)) { "could not swap in the encrypted database" }
    Log.i(TAG, "haku.db converted to SQLCipher")
  }

  /** One-time sweep: seals the pre-D11 plaintext files under the app's file dirs; a marker skips it afterwards. */
  fun sealLegacyFiles(context: Context): Int {
    val done = File(context.noBackupFilesDir, "d11.sealed")
    if (done.exists()) return 0
    val failed = mutableListOf<Path>()
    val sealed = listOf("memory", "summaries", "profile.txt", "entitlement.txt")
      .sumOf { files.sealAll(context.filesDir.resolve(it).path.toPath(), failed) }
    if (failed.isEmpty()) done.createNewFile() else Log.w(TAG, "${failed.size} files left unsealed, retry next launch")
    return sealed
  }
}

/**
 * The file half of [DataKeys.wipeAfterKeyLoss]. Kept on purpose (owner, 2026-12-23): `meetings/`, since a recording waiting
 * to be transcribed is not sealed and still usable, as KeyLostScreen says; and everything outside these two dirs (models).
 */
internal fun deleteUserFiles(filesDir: File, noBackupDir: File) {
  noBackupDir.listFiles()?.filter { it.name.startsWith("haku.db") || it.name.startsWith(DataKeys.DB_KEY_FILE) || it.name == "d11.sealed" }
    ?.forEach { it.delete() }
  noBackupDir.resolve(RestoreApplier.FILE_BACKUP_CODE).delete()
  noBackupDir.resolve(RestoreApplier.STAGE_DIR_NAME).deleteRecursively()
  listOf(
    "memory", "summaries", "profile.txt", "entitlement.txt", "mcp", "mcp-keys", "skills", "external-ai", "agents",
    BackupPaths.ATTACHMENTS_ROOT,
  ).forEach { filesDir.resolve(it).deleteRecursively() }
}
