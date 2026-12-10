package com.bbpillow.haku.security.backup

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.Sink
import okio.Source
import okio.Timeout
import okio.buffer
import okio.source

data class ParsedContainerHeader(
  val formatVersion: Int,
  val chunkSize: Int,
  val noncePrefix: ByteArray,
  val kdfParams: BackupKdfParams,
  val slotCount: Int,
)

object BackupContainer {
  val MAGIC = byteArrayOf(0x48, 0x4B, 0x42, 0x4B) // "HKBK"
  const val FORMAT_VERSION = 1
  const val DEFAULT_CHUNK_SIZE = 65_536
  const val MIN_CHUNK_SIZE = 4_096
  const val MAX_CHUNK_SIZE = 1_048_576
  const val MAX_HEADER_BYTES = 16_384
  const val MAX_SLOTS = 16
  const val MAX_PASSPHRASE_SLOTS = 4
  const val MAX_SLOT_BODY_BYTES = 1_024
  const val SLOT_TYPE_PASSPHRASE: Byte = 0x01
  const val PASSPHRASE_SLOT_BODY_LEN = 90
  const val ARGON2_TYPE_ID: Byte = 0x02
  const val ARGON2_VERSION_13: Byte = 0x13
  const val NONCE_PREFIX_LEN = 8
  const val SALT_LEN = 16
  const val GCM_IV_LEN = 12
  const val GCM_TAG_BITS = 128
  const val GCM_TAG_BYTES = 16
  const val DEK_LEN = 32
  const val FLAG_MORE: Byte = 0x00
  const val FLAG_FINAL: Byte = 0x01

  private const val HEADER_PREFIX_LEN = 18
  private const val PASSPHRASE_SLOT_PREFIX_LEN = 42
  private const val MAX_CHUNK_INDEX = 0xFFFF_FFFFL

  fun encrypt(
    passphrase: String,
    output: OutputStream,
    params: BackupKdfParams = BackupKdfParams.DEFAULT,
    chunkSize: Int = DEFAULT_CHUNK_SIZE,
    extraSlots: List<Pair<Byte, ByteArray>> = emptyList(),
    writeBody: (BufferedSink) -> Unit,
  ) {
    require(chunkSize in MIN_CHUNK_SIZE..MAX_CHUNK_SIZE) { "chunkSize out of bounds: $chunkSize" }
    val slotCount = 1 + extraSlots.size
    require(slotCount in 1..MAX_SLOTS) { "slotCount out of bounds: $slotCount" }
    extraSlots.forEach { (_, body) ->
      require(body.size <= MAX_SLOT_BODY_BYTES) { "Extra slot body exceeds $MAX_SLOT_BODY_BYTES bytes" }
    }

    val normalized = RecoveryCode.normalize(passphrase)
    val noncePrefix = BackupCrypto.randomBytes(NONCE_PREFIX_LEN)
    val dek = BackupCrypto.randomBytes(DEK_LEN)
    val salt = BackupCrypto.randomBytes(SALT_LEN)
    val wrapIv = BackupCrypto.randomBytes(GCM_IV_LEN)
    var kek: ByteArray? = null
    var chunkSink: ChunkEncryptingSink? = null

    try {
      val headerPrefix = Buffer().apply {
        write(MAGIC)
        writeShort(FORMAT_VERSION)
        writeInt(chunkSize)
        write(noncePrefix)
      }.readByteArray()

      val slotPrefix = Buffer().apply {
        writeByte(ARGON2_TYPE_ID.toInt())
        writeByte(ARGON2_VERSION_13.toInt())
        writeInt(params.memoryKiB)
        writeInt(params.iterations)
        writeInt(params.parallelism)
        write(salt)
        write(wrapIv)
      }.readByteArray()

      val slotAad = buildSlotAad(headerPrefix, slotPrefix)
      kek = BackupCrypto.deriveKey(normalized, salt, params)
      val wrappedDek = BackupCrypto.aesGcm(Cipher.ENCRYPT_MODE, kek, wrapIv, slotAad, dek)
      kek.fill(0)
      kek = null

      val headerBytes = Buffer().apply {
        write(headerPrefix)
        writeByte(slotCount)
        writeByte(SLOT_TYPE_PASSPHRASE.toInt())
        writeShort(PASSPHRASE_SLOT_BODY_LEN)
        write(slotPrefix)
        write(wrappedDek)
        for ((slotType, body) in extraSlots) {
          writeByte(slotType.toInt())
          writeShort(body.size)
          write(body)
        }
      }.readByteArray()

      require(headerBytes.size <= MAX_HEADER_BYTES) { "Header exceeds $MAX_HEADER_BYTES bytes" }
      val headerHash = BackupCrypto.sha256(headerBytes)

      output.write(headerBytes)
      val sink = ChunkEncryptingSink(output, dek, noncePrefix, headerHash, chunkSize)
      chunkSink = sink
      val buffered = sink.buffer()
      writeBody(buffered)
      buffered.close()
    } finally {
      kek?.fill(0)
      dek.fill(0)
      chunkSink?.zeroBuffers()
    }
  }

  fun <T> decrypt(
    passphrase: String,
    input: InputStream,
    onHeader: (ParsedContainerHeader) -> Unit = {},
    readBody: (BufferedSource) -> T,
  ): T {
    val rawSource = input.source().buffer()
    val parsed = parseHeader(rawSource)
    val normalized = RecoveryCode.normalize(passphrase)

    var dek: ByteArray? = null
    var matchedSlot: PassphraseSlot? = null
    var chunkSource: ChunkDecryptingSource? = null

    try {
      for (slot in parsed.passphraseSlots) {
        var kek: ByteArray? = null
        try {
          kek = BackupCrypto.deriveKey(normalized, slot.salt, slot.kdfParams)
          val candidate = BackupCrypto.aesGcm(Cipher.DECRYPT_MODE, kek, slot.wrapIv, slot.slotAad, slot.wrappedDek)
          if (candidate.size == DEK_LEN) {
            dek = candidate
            matchedSlot = slot
            break
          }
          candidate.fill(0)
        } catch (_: GeneralSecurityException) {
          // Wrong passphrase for this slot; try next slot if any.
        } finally {
          kek?.fill(0)
        }
      }

      val activeDek = dek ?: throw BackupAuthException()
      val activeSlot = matchedSlot ?: throw BackupAuthException()

      onHeader(
        ParsedContainerHeader(
          formatVersion = parsed.formatVersion,
          chunkSize = parsed.chunkSize,
          noncePrefix = parsed.noncePrefix.copyOf(),
          kdfParams = activeSlot.kdfParams,
          slotCount = parsed.slotCount,
        ),
      )

      val decryptSource = ChunkDecryptingSource(rawSource, activeDek, parsed.noncePrefix, parsed.headerHash, parsed.chunkSize)
      chunkSource = decryptSource
      val result = readBody(decryptSource.buffer())
      decryptSource.verifyFinishedAndEof()
      return result
    } finally {
      dek?.fill(0)
      chunkSource?.zeroBuffers()
    }
  }

  private fun parseHeader(rawSource: BufferedSource): ParsedHeader {
    val headerBuf = Buffer()
    try {
      val magic = rawSource.readByteArray(MAGIC.size.toLong()).also(headerBuf::write)
      if (!magic.contentEquals(MAGIC)) throw BackupAuthException()

      val formatVersion = (rawSource.readShort().also { headerBuf.writeShort(it.toInt()) }).toInt() and 0xFFFF
      if (formatVersion != FORMAT_VERSION) throw BackupAuthException()

      val chunkSize = rawSource.readInt().also { headerBuf.writeInt(it) }
      if (chunkSize !in MIN_CHUNK_SIZE..MAX_CHUNK_SIZE) throw BackupAuthException()

      val noncePrefix = rawSource.readByteArray(NONCE_PREFIX_LEN.toLong()).also(headerBuf::write)
      val headerPrefix = headerBuf.clone().readByteArray()

      val slotCount = (rawSource.readByte().also { headerBuf.writeByte(it.toInt()) }).toInt() and 0xFF
      if (slotCount !in 1..MAX_SLOTS) throw BackupAuthException()

      val passphraseSlots = ArrayList<PassphraseSlot>()
      repeat(slotCount) {
        if (headerBuf.size + 3 > MAX_HEADER_BYTES) throw BackupAuthException()
        val slotType = rawSource.readByte().also { headerBuf.writeByte(it.toInt()) }
        val bodyLen = (rawSource.readShort().also { headerBuf.writeShort(it.toInt()) }).toInt() and 0xFFFF
        if (bodyLen !in 0..MAX_SLOT_BODY_BYTES || headerBuf.size + bodyLen > MAX_HEADER_BYTES) {
          throw BackupAuthException()
        }
        val slotBody = rawSource.readByteArray(bodyLen.toLong()).also(headerBuf::write)
        if (slotType == SLOT_TYPE_PASSPHRASE) {
          passphraseSlots += parsePassphraseSlot(headerPrefix, slotBody)
        }
      }

      // Each passphrase slot costs one Argon2 run before anything is authenticated.
      if (passphraseSlots.isEmpty() || passphraseSlots.size > MAX_PASSPHRASE_SLOTS) throw BackupAuthException()
      val headerHash = BackupCrypto.sha256(headerBuf.readByteArray())
      return ParsedHeader(formatVersion, chunkSize, noncePrefix, slotCount, headerHash, passphraseSlots)
    } catch (e: EOFException) {
      throw BackupAuthException(e)
    } catch (e: IOException) {
      throw BackupIoException("Failed reading backup header", e)
    }
  }

  private fun parsePassphraseSlot(headerPrefix: ByteArray, body: ByteArray): PassphraseSlot {
    if (body.size != PASSPHRASE_SLOT_BODY_LEN) throw BackupAuthException()
    val buf = Buffer().write(body)
    if (buf.readByte() != ARGON2_TYPE_ID || buf.readByte() != ARGON2_VERSION_13) throw BackupAuthException()
    val memoryKiB = buf.readInt()
    val iterations = buf.readInt()
    val parallelism = buf.readInt()
    if (
      memoryKiB !in BackupKdfParams.MIN_MEMORY_KIB..BackupKdfParams.MAX_MEMORY_KIB ||
      iterations !in BackupKdfParams.MIN_ITERATIONS..BackupKdfParams.MAX_ITERATIONS ||
      parallelism !in BackupKdfParams.MIN_PARALLELISM..BackupKdfParams.MAX_PARALLELISM
    ) {
      throw BackupAuthException()
    }
    val salt = buf.readByteArray(SALT_LEN.toLong())
    val wrapIv = buf.readByteArray(GCM_IV_LEN.toLong())
    val wrappedDek = buf.readByteArray()
    val slotAad = buildSlotAad(headerPrefix, body)
    return PassphraseSlot(BackupKdfParams(memoryKiB, iterations, parallelism), salt, wrapIv, wrappedDek, slotAad)
  }

  private fun buildSlotAad(headerPrefix: ByteArray, slotPrefixOrBody: ByteArray): ByteArray =
    ByteArray(HEADER_PREFIX_LEN + 1 + PASSPHRASE_SLOT_PREFIX_LEN).apply {
      headerPrefix.copyInto(this, 0)
      this[HEADER_PREFIX_LEN] = SLOT_TYPE_PASSPHRASE
      slotPrefixOrBody.copyInto(this, HEADER_PREFIX_LEN + 1, startIndex = 0, endIndex = PASSPHRASE_SLOT_PREFIX_LEN)
    }

  private fun makeChunkNonce(noncePrefix: ByteArray, chunkIndex: Long): ByteArray =
    ByteArray(GCM_IV_LEN).apply {
      noncePrefix.copyInto(this, 0)
      this[8] = (chunkIndex ushr 24).toByte()
      this[9] = (chunkIndex ushr 16).toByte()
      this[10] = (chunkIndex ushr 8).toByte()
      this[11] = chunkIndex.toByte()
    }

  private fun makeChunkAad(headerHash: ByteArray, chunkIndex: Long, flags: Byte): ByteArray =
    ByteArray(41).apply {
      headerHash.copyInto(this, 0)
      for (shift in 0..7) this[32 + shift] = (chunkIndex ushr ((7 - shift) * 8)).toByte()
      this[40] = flags
    }

  private class PassphraseSlot(
    val kdfParams: BackupKdfParams,
    val salt: ByteArray,
    val wrapIv: ByteArray,
    val wrappedDek: ByteArray,
    val slotAad: ByteArray,
  )

  private class ParsedHeader(
    val formatVersion: Int,
    val chunkSize: Int,
    val noncePrefix: ByteArray,
    val slotCount: Int,
    val headerHash: ByteArray,
    val passphraseSlots: List<PassphraseSlot>,
  )

  private class ChunkEncryptingSink(
    private val output: OutputStream,
    dek: ByteArray,
    private val noncePrefix: ByteArray,
    private val headerHash: ByteArray,
    private val chunkSize: Int,
  ) : Sink {
    private val key = SecretKeySpec(dek, "AES")
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val plainBuf = ByteArray(chunkSize)
    private val headerScratch = ByteArray(5)
    private val cipherScratch = ByteArray(chunkSize + GCM_TAG_BYTES)
    private var plainLen = 0
    private var chunkIndex = 0L
    private var closed = false

    override fun write(source: Buffer, byteCount: Long) {
      require(!closed) { "Sink is closed" }
      require(byteCount >= 0L) { "byteCount < 0: $byteCount" }
      var remaining = byteCount
      while (remaining > 0L) {
        if (plainLen == chunkSize) {
          emitChunk(FLAG_MORE, chunkSize)
          plainLen = 0
        }
        val toRead = minOf(remaining, (chunkSize - plainLen).toLong()).toInt()
        val read = source.read(plainBuf, plainLen, toRead)
        if (read == -1) throw EOFException("Unexpected end of source")
        plainLen += read
        remaining -= read
      }
    }

    override fun flush() = output.flush()
    override fun timeout(): Timeout = Timeout.NONE

    override fun close() {
      if (closed) return
      closed = true
      emitChunk(FLAG_FINAL, plainLen)
      output.flush()
      zeroBuffers()
    }

    fun zeroBuffers() {
      plainBuf.fill(0)
      cipherScratch.fill(0)
    }

    private fun emitChunk(flags: Byte, len: Int) {
      if (chunkIndex > MAX_CHUNK_INDEX) throw BackupFormatException("Backup exceeds max chunk count")
      cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, makeChunkNonce(noncePrefix, chunkIndex)))
      cipher.updateAAD(makeChunkAad(headerHash, chunkIndex, flags))
      val ctLen = cipher.doFinal(plainBuf, 0, len, cipherScratch, 0)

      headerScratch[0] = flags
      headerScratch[1] = (len ushr 24).toByte()
      headerScratch[2] = (len ushr 16).toByte()
      headerScratch[3] = (len ushr 8).toByte()
      headerScratch[4] = len.toByte()
      output.write(headerScratch)
      output.write(cipherScratch, 0, ctLen)
      chunkIndex++
    }
  }

  private class ChunkDecryptingSource(
    private val rawSource: BufferedSource,
    dek: ByteArray,
    private val noncePrefix: ByteArray,
    private val headerHash: ByteArray,
    private val chunkSize: Int,
  ) : Source {
    private val key = SecretKeySpec(dek, "AES")
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val cipherBuf = ByteArray(chunkSize + GCM_TAG_BYTES)
    private val plainBuf = ByteArray(chunkSize)
    private var plainPos = 0
    private var plainLen = 0
    private var chunkIndex = 0L
    private var finalSeen = false

    override fun read(sink: Buffer, byteCount: Long): Long {
      require(byteCount >= 0L) { "byteCount < 0: $byteCount" }
      if (byteCount == 0L) return 0L
      while (plainPos >= plainLen) {
        if (finalSeen) {
          ensureUnderlyingExhausted()
          return -1L
        }
        readNextChunk()
      }
      val toCopy = minOf(byteCount, (plainLen - plainPos).toLong()).toInt()
      sink.write(plainBuf, plainPos, toCopy)
      plainPos += toCopy
      return toCopy.toLong()
    }

    fun verifyFinishedAndEof() {
      while (!finalSeen) readNextChunk()
      ensureUnderlyingExhausted()
    }

    fun zeroBuffers() {
      plainBuf.fill(0)
      cipherBuf.fill(0)
    }

    private fun ensureUnderlyingExhausted() {
      val exhausted = try {
        rawSource.exhausted()
      } catch (e: IOException) {
        throw BackupIoException("Failed checking end of backup stream", e)
      }
      if (!exhausted) throw BackupAuthException()
    }

    private fun readNextChunk() {
      if (chunkIndex > MAX_CHUNK_INDEX) throw BackupAuthException()
      val flags: Byte
      val len: Int
      val ctLen: Int
      try {
        flags = rawSource.readByte()
        if (flags != FLAG_MORE && flags != FLAG_FINAL) throw BackupAuthException()
        len = rawSource.readInt()
        if (len < 0 || len > chunkSize || (flags == FLAG_MORE && len == 0)) throw BackupAuthException()
        ctLen = len + GCM_TAG_BYTES
        BackupCrypto.readExact(rawSource, cipherBuf, ctLen)
      } catch (e: EOFException) {
        throw BackupAuthException(e)
      } catch (e: BackupAuthException) {
        throw e
      } catch (e: IOException) {
        throw BackupIoException("Failed reading backup chunk", e)
      }

      try {
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, makeChunkNonce(noncePrefix, chunkIndex)))
        cipher.updateAAD(makeChunkAad(headerHash, chunkIndex, flags))
        val outLen = cipher.doFinal(cipherBuf, 0, ctLen, plainBuf, 0)
        if (outLen != len) throw BackupAuthException()
      } catch (e: GeneralSecurityException) {
        throw BackupAuthException(e)
      }

      plainPos = 0
      plainLen = len
      chunkIndex++
      if (flags == FLAG_FINAL) {
        finalSeen = true
        ensureUnderlyingExhausted()
      }
    }

    override fun timeout(): Timeout = rawSource.timeout()
    override fun close() = zeroBuffers()
  }
}
