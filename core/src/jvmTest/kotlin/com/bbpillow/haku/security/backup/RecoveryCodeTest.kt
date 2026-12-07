package com.bbpillow.haku.security.backup

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryLedgerStore
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.DictionarySegmenter
import com.bbpillow.haku.memory.index.IndexedMemoryRepository
import com.bbpillow.haku.memory.index.SearchIndexStore
import com.bbpillow.haku.network.ConnectionStore
import com.bbpillow.haku.security.JvmGcmCipher
import com.bbpillow.haku.security.SealedFileSystem
import com.bbpillow.haku.surface.memory.ForgetEverything
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.thinking.summary.EveningSummaryStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class RecoveryCodeTest {
  private val fastParams = BackupKdfParams(memoryKiB = 1024, iterations = 1, parallelism = 1)

  @Test
  fun bip39WordlistMatchesOfficialSha256AndUniquePrefixes() {
    val words = Bip39Words.WORDS
    assertEquals(2048, words.size)
    assertEquals(words.sorted(), words)
    assertTrue(words.all { word -> word.isNotEmpty() && word.all { it in 'a'..'z' } })
    assertEquals(2048, words.map { it.take(Bip39Words.PREFIX_LEN) }.toSet().size)

    val canonical = words.joinToString("\n", postfix = "\n").encodeToByteArray()
    val shaHex = MessageDigest.getInstance("SHA-256").digest(canonical).joinToString("") { "%02x".format(it) }
    assertEquals(Bip39Words.EXPECTED_SHA256_HEX, shaHex)
  }

  @Test
  fun generatedCodeHasSixValidBip39WordsAndVaries() {
    val first = BackupCrypto.generateRecoveryCode()
    val second = BackupCrypto.generateRecoveryCode()

    val firstTokens = first.split(' ')
    assertEquals(RecoveryCode.WORD_COUNT, firstTokens.size)
    assertTrue(firstTokens.all { it in Bip39Words.WORDS })
    assertTrue(RecoveryCode.isValidWordCode(first))
    assertTrue(RecoveryCode.isValidWordCode(second))
    assertNotEquals(first, second)
  }

  @Test
  fun prefixWordsAndWhitespaceNormalizeToCanonicalWords() {
    val full = "abandon ability able about above absent"
    assertEquals(full, RecoveryCode.normalize("aban abil able abou abov abse"))
    assertEquals(full, RecoveryCode.normalize("  ABAN\tabil\n  ABLE   abou\r\nabov  abse  "))
    assertEquals(full, RecoveryCode.normalize("abandon abil able abou above abse"))

    val shortWords = "act add art able acid age"
    assertEquals(shortWords, RecoveryCode.normalize("  ACT\tadd  ART able acid age "))
    assertTrue(RecoveryCode.isValidWordCode(shortWords))

    val out = ByteArrayOutputStream()
    BackupContainer.encrypt(full, out, params = fastParams, chunkSize = 4096) { sink ->
      sink.writeUtf8("haku-secret")
    }
    val decrypted = BackupContainer.decrypt("ABAN abil\tABLE\n abou abov abse", ByteArrayInputStream(out.toByteArray())) {
      it.readUtf8()
    }
    assertEquals("haku-secret", decrypted)
  }

  @Test
  fun customPassphraseStrengthRule() {
    val tooShort = listOf("", "short", "1234567890a", "   abc   ", "a          b")
    for (p in tooShort) {
      val res = assertIs<PassphraseValidation.Invalid>(RecoveryCode.validateCustomPassphrase(p))
      assertEquals(PassphraseValidation.Reason.TOO_SHORT, res.reason, "Failed for '$p'")
    }

    val tooLong = assertIs<PassphraseValidation.Invalid>(RecoveryCode.validateCustomPassphrase("a".repeat(257)))
    assertEquals(PassphraseValidation.Reason.TOO_LONG, tooLong.reason)

    val digitsOnly = listOf("123456789012", "๑๒๓๔๕๖๗๘๙๐๑๒", "1234 5678 9012", "๑๒๓๔ ๕๖๗๘ ๙๐๑๒")
    for (p in digitsOnly) {
      val res = assertIs<PassphraseValidation.Invalid>(RecoveryCode.validateCustomPassphrase(p))
      assertEquals(PassphraseValidation.Reason.DIGITS_ONLY, res.reason, "Failed for '$p'")
    }

    val repeated = listOf("aaaaaaaaaaaa", "ก".repeat(12), "aaaa aaaa aaaa")
    for (p in repeated) {
      val res = assertIs<PassphraseValidation.Invalid>(RecoveryCode.validateCustomPassphrase(p))
      assertEquals(PassphraseValidation.Reason.REPEATED_CHAR, res.reason, "Failed for '$p'")
    }

    val valid = listOf("correct horse", "แมวกินปลาทูบนหลังคา", "Haku2026ไทย!")
    for (p in valid) {
      assertEquals(PassphraseValidation.Valid, RecoveryCode.validateCustomPassphrase(p), "Expected valid for '$p'")
    }
  }

  @Test
  fun recoveryCodeStoreRoundTripAndClear() {
    val rawFs = FakeFileSystem()
    val sealedFs = SealedFileSystem(rawFs, JvmGcmCipher())
    val path = "/nobackup/backup.code".toPath()
    val store = RecoveryCodeStore(sealedFs, path)

    assertNull(store.load())

    val wordsRecord = RecoveryCodeRecord("abandon ability able about above absent", RecoveryCodeKind.GENERATED_WORDS, 1_765_000_000_000L)
    store.save(wordsRecord)
    assertEquals(wordsRecord, store.load())
    assertTrue(SealedFileSystem.isSealed(rawFs.read(path) { readByteArray() }))
    assertFalse(rawFs.read(path) { readByteArray() }.decodeToString().contains("abandon"))

    val customRecord = RecoveryCodeRecord("แมวกินปลาทูบนหลังคา", RecoveryCodeKind.CUSTOM_PASSPHRASE, 1_765_000_000_999L)
    store.save(customRecord)
    assertEquals(customRecord, store.load())

    store.clear()
    assertNull(store.load())
    assertFalse(rawFs.exists(path))
  }

  @Test
  fun forgetEverythingDeletesRecoveryCode() {
    val dbFile = File.createTempFile("haku-forget-code", ".db").also { it.deleteOnExit() }
    val db = BundledSQLiteDriver().open(dbFile.path)
    try {
      val rawFs = FakeFileSystem()
      val sealedFs = SealedFileSystem(rawFs, JvmGcmCipher())
      var n = 0
      val memory = IndexedMemoryRepository(
        MemoryStore(sealedFs, "/mem".toPath()) { "r${++n}" },
        SearchIndexStore(db, TextPipeline(DictionarySegmenter(emptySet()))),
      )
      val codeStore = RecoveryCodeStore(sealedFs, "/nobackup/backup.code".toPath())
      codeStore.save(RecoveryCodeRecord("abandon ability able about above absent", RecoveryCodeKind.GENERATED_WORDS, 100L))

      ForgetEverything(
        events = CaptureEventStore(db),
        places = PlaceStore(db),
        ledger = DiaryLedgerStore(db),
        summaries = EveningSummaryStore(sealedFs, "/s".toPath()),
        memory = memory,
        profile = ProfileStore(sealedFs, "/p.txt".toPath()),
        connections = ConnectionStore(db),
        recoveryCode = codeStore,
      ).run()

      assertNull(codeStore.load())
      assertFalse(rawFs.exists("/nobackup/backup.code".toPath()))
    } finally {
      db.close()
    }
  }
}
