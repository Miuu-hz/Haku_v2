package com.bbpillow.haku.security.backup

import java.io.EOFException
import java.security.MessageDigest
import java.text.Normalizer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import okio.BufferedSource
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

data class BackupKdfParams(
  val memoryKiB: Int = DEFAULT_MEMORY_KIB,
  val iterations: Int = DEFAULT_ITERATIONS,
  val parallelism: Int = DEFAULT_PARALLELISM,
) {
  companion object {
    val DEFAULT = BackupKdfParams()
    const val DEFAULT_MEMORY_KIB = 65_536 // 64 MiB
    const val DEFAULT_ITERATIONS = 3
    const val DEFAULT_PARALLELISM = 1
    const val MIN_MEMORY_KIB = 8
    // Header values are read before any authentication, so the caps keep a hostile file from exhausting RAM or time.
    const val MAX_MEMORY_KIB = 131_072 // 128 MiB
    const val MIN_ITERATIONS = 1
    const val MAX_ITERATIONS = 10
    const val MIN_PARALLELISM = 1
    const val MAX_PARALLELISM = 4
  }
}

object BackupCrypto {
  private val secureRandom = SecureRandom()

  fun generateRecoveryCode(): String {
    val indices = IntArray(RecoveryCode.WORD_COUNT) { secureRandom.nextInt(Bip39Words.WORD_COUNT) }
    return RecoveryCode.fromWordIndices(indices)
  }

  fun randomBytes(count: Int): ByteArray {
    require(count >= 0) { "count must be non-negative: $count" }
    return ByteArray(count).also { secureRandom.nextBytes(it) }
  }

  fun deriveKey(normalizedPassphrase: String, salt: ByteArray, params: BackupKdfParams): ByteArray {
    require(params.memoryKiB in BackupKdfParams.MIN_MEMORY_KIB..BackupKdfParams.MAX_MEMORY_KIB) {
      "memoryKiB out of bounds: ${params.memoryKiB}"
    }
    require(params.iterations in BackupKdfParams.MIN_ITERATIONS..BackupKdfParams.MAX_ITERATIONS) {
      "iterations out of bounds: ${params.iterations}"
    }
    require(params.parallelism in BackupKdfParams.MIN_PARALLELISM..BackupKdfParams.MAX_PARALLELISM) {
      "parallelism out of bounds: ${params.parallelism}"
    }

    // NFKC: Thai text that looks identical (e.g. sara am U+0E33 vs U+0E4D U+0E32) must derive the same key.
    val pwBytes = Normalizer.normalize(normalizedPassphrase, Normalizer.Form.NFKC).encodeToByteArray()
    try {
      val argon2Params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
        .withVersion(Argon2Parameters.ARGON2_VERSION_13)
        .withSalt(salt)
        .withMemoryAsKB(params.memoryKiB)
        .withIterations(params.iterations)
        .withParallelism(params.parallelism)
        .build()
      val out = ByteArray(BackupContainer.DEK_LEN)
      val generator = Argon2BytesGenerator()
      generator.init(argon2Params)
      generator.generateBytes(pwBytes, out)
      return out
    } finally {
      pwBytes.fill(0)
    }
  }

  internal fun sha256(bytes: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(bytes)

  internal fun aesGcm(
    mode: Int,
    keyBytes: ByteArray,
    iv: ByteArray,
    aad: ByteArray,
    input: ByteArray,
  ): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(mode, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(BackupContainer.GCM_TAG_BITS, iv))
    cipher.updateAAD(aad)
    return cipher.doFinal(input)
  }

  internal fun readExact(src: BufferedSource, dst: ByteArray, length: Int) {
    var offset = 0
    while (offset < length) {
      val read = src.read(dst, offset, length - offset)
      if (read == -1) throw EOFException("Unexpected EOF")
      offset += read
    }
  }
}
