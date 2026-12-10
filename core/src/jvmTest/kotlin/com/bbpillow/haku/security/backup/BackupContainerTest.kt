package com.bbpillow.haku.security.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class BackupContainerTest {
  private val fastParams = BackupKdfParams(memoryKiB = 1024, iterations = 1, parallelism = 1)
  private val passphrase = "abandon ability able about above absent"

  private fun encryptBytes(
    payload: ByteArray,
    code: String = passphrase,
    params: BackupKdfParams = fastParams,
    chunkSize: Int = BackupContainer.MIN_CHUNK_SIZE,
    extraSlots: List<Pair<Byte, ByteArray>> = emptyList(),
  ): ByteArray {
    val out = ByteArrayOutputStream()
    BackupContainer.encrypt(code, out, params = params, chunkSize = chunkSize, extraSlots = extraSlots) { sink ->
      sink.write(payload)
    }
    return out.toByteArray()
  }

  private fun decryptBytes(
    cipherBytes: ByteArray,
    code: String = passphrase,
    onHeader: (ParsedContainerHeader) -> Unit = {},
  ): ByteArray = BackupContainer.decrypt(code, ByteArrayInputStream(cipherBytes), onHeader = onHeader) {
    it.readByteArray()
  }

  @Test
  fun roundTripEmptySmallExactBoundaryAndMultiChunk() {
    val chunkSize = BackupContainer.MIN_CHUNK_SIZE // 4096
    val thai17 = "ฮากุ12345".encodeToByteArray()
    assertEquals(17, thai17.size)

    val payloads = listOf(
      ByteArray(0),
      thai17,
      Random(1).nextBytes(chunkSize),
      Random(2).nextBytes(2 * chunkSize),
      Random(3).nextBytes(3 * chunkSize + 137),
    )

    for (plain in payloads) {
      val encrypted = encryptBytes(plain, chunkSize = chunkSize)
      val decrypted = decryptBytes(encrypted)
      assertContentEquals(plain, decrypted, "Round-trip failed for size ${plain.size}")
    }
  }

  @Test
  fun defaultKdfParamsRoundTrip() {
    val payload = "บันทึกส่วนตัวของฮากุ".encodeToByteArray()
    val encrypted = encryptBytes(payload, params = BackupKdfParams.DEFAULT)
    var seenHeader: ParsedContainerHeader? = null
    val decrypted = decryptBytes(encrypted) { seenHeader = it }
    assertContentEquals(payload, decrypted)
    assertEquals(BackupKdfParams.DEFAULT, seenHeader?.kdfParams)
  }

  @Test
  fun kdfParamsAreReadFromHeader() {
    val p1 = BackupKdfParams(memoryKiB = 1024, iterations = 2, parallelism = 1)
    val p2 = BackupKdfParams(memoryKiB = 2048, iterations = 4, parallelism = 2)
    val payload = "hello".encodeToByteArray()

    for (params in listOf(p1, p2)) {
      val encrypted = encryptBytes(payload, params = params)
      var header: ParsedContainerHeader? = null
      val decrypted = decryptBytes(encrypted) { header = it }
      assertContentEquals(payload, decrypted)
      assertNotNull(header)
      assertEquals(params, header!!.kdfParams)
    }
  }

  @Test
  fun outOfBoundsKdfParamsRejected() {
    val valid = encryptBytes("abc".encodeToByteArray())

    // Slot 0 starts at byte 19; body starts at byte 22:
    // +0 argon2Type, +1 argon2Version, +2..5 memoryKiB, +6..9 iterations, +10..13 parallelism
    val cases = listOf(
      24 to 0,       // memoryKiB = 0
      24 to 600_000, // memoryKiB = 600_000
      28 to 0,       // iterations = 0
      32 to 0,       // parallelism = 0
    )

    for ((offset, badValue) in cases) {
      val mutated = valid.copyOf()
      mutated[offset] = (badValue ushr 24).toByte()
      mutated[offset + 1] = (badValue ushr 16).toByte()
      mutated[offset + 2] = (badValue ushr 8).toByte()
      mutated[offset + 3] = badValue.toByte()
      val ex = assertFailsWith<BackupAuthException>("Expected rejection for offset $offset value $badValue") {
        decryptBytes(mutated)
      }
      assertEquals(BackupErrorMessages.AUTH_ERROR_THAI, ex.message)
    }
  }

  @Test
  fun wrongPassphraseFailsWithThaiMessage() {
    val encrypted = encryptBytes("secret".encodeToByteArray())
    val wrongCodes = listOf(
      "zoo ability able about above absent",
      "totally wrong custom passphrase",
      "abandon ability able about above absenx",
    )
    for (wrong in wrongCodes) {
      val ex = assertFailsWith<BackupAuthException> {
        decryptBytes(encrypted, code = wrong)
      }
      assertEquals(BackupErrorMessages.AUTH_ERROR_THAI, ex.message)
    }
  }

  @Test
  fun singleFlippedBitInHeaderOrSlotFails() {
    val extraSlotBody = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)
    val encrypted = encryptBytes(
      "header integrity check".encodeToByteArray(),
      extraSlots = listOf(0x02.toByte() to extraSlotBody),
    )

    // Header layout:
    // 0..3 magic, 4..5 version, 6..9 chunkSize, 10..17 noncePrefix, 18 slotCount
    // Slot 0: 19 slotType, 20..21 bodyLen, 22 argon2Type, 23 argon2Version,
    //         24..27 memoryKiB, 28..31 iterations, 32..35 parallelism,
    //         36..51 salt, 52..63 wrapIv, 64..95 wrappedDek, 96..111 tag
    // Slot 1 (extra 0x02): 112 slotType, 113..114 bodyLen, 115..120 body
    val offsetsToFlip = listOf(
      0, 3,       // magic
      4, 5,       // version
      6, 9,       // chunkSize
      10, 17,     // noncePrefix
      18,         // slotCount
      19,         // slotType
      20, 21,     // bodyLen
      22,         // argon2Type
      23,         // argon2Version
      24, 27,     // memoryKiB
      28, 31,     // iterations
      32, 35,     // parallelism
      36, 51,     // salt
      52, 63,     // wrapIv
      64, 95,     // wrappedDek
      96, 111,    // GCM tag of wrappedDek
      112,        // extra slotType
      113, 114,   // extra bodyLen
      115, 120,   // extra slot body
    )

    for (offset in offsetsToFlip) {
      val tampered = encrypted.copyOf()
      tampered[offset] = (tampered[offset].toInt() xor 0x01).toByte()
      assertFailsWith<BackupAuthException>("Bit flip at offset $offset should fail") {
        decryptBytes(tampered)
      }
    }
  }

  @Test
  fun singleFlippedBitInAnyChunkFails() {
    val chunkSize = BackupContainer.MIN_CHUNK_SIZE // 4096
    val encrypted = encryptBytes(Random(42).nextBytes(2 * chunkSize + 100), chunkSize = chunkSize)
    val headerLen = 19 + 3 + BackupContainer.PASSPHRASE_SLOT_BODY_LEN // 112
    val chunk0Start = headerLen
    val chunk1Start = chunk0Start + 5 + chunkSize + BackupContainer.GCM_TAG_BYTES
    val chunk2Start = chunk1Start + 5 + chunkSize + BackupContainer.GCM_TAG_BYTES

    val chunks = listOf(
      chunk0Start to chunkSize,
      chunk1Start to chunkSize,
      chunk2Start to 100,
    )

    for ((start, ptLen) in chunks) {
      val offsets = listOf(
        start,                // flags
        start + 1,            // plaintextLen MSB
        start + 4,            // plaintextLen LSB
        start + 5,            // ciphertext byte 0
        start + 5 + ptLen,    // GCM tag byte 0
        start + 5 + ptLen + 15, // GCM tag last byte
      )
      for (offset in offsets) {
        val tampered = encrypted.copyOf()
        tampered[offset] = (tampered[offset].toInt() xor 0x01).toByte()
        assertFailsWith<BackupAuthException>("Bit flip at chunk offset $offset should fail") {
          decryptBytes(tampered)
        }
      }
    }
  }

  @Test
  fun truncatedLastChunkOrDroppedFinalChunkOrTrailingByteFails() {
    val chunkSize = BackupContainer.MIN_CHUNK_SIZE // 4096
    val encrypted = encryptBytes(Random(7).nextBytes(chunkSize + 100), chunkSize = chunkSize)
    val headerLen = 112
    val chunk0Len = 5 + chunkSize + BackupContainer.GCM_TAG_BYTES

    val mutatedStreams = listOf(
      encrypted.copyOf(encrypted.size - 1),          // 1 byte truncated from end
      encrypted.copyOf(headerLen + chunk0Len + 10),  // truncated mid-last-chunk
      encrypted.copyOf(headerLen + chunk0Len),       // dropped entire final chunk
      encrypted + byteArrayOf(0x00),                 // trailing byte after final chunk
    )

    for (stream in mutatedStreams) {
      assertFailsWith<BackupAuthException> {
        decryptBytes(stream)
      }
    }
  }

  @Test
  fun reorderedOrDuplicatedChunksFail() {
    val chunkSize = BackupContainer.MIN_CHUNK_SIZE // 4096
    val encrypted = encryptBytes(Random(99).nextBytes(2 * chunkSize + 100), chunkSize = chunkSize)
    val headerLen = 112
    val fullChunkFrameLen = 5 + chunkSize + BackupContainer.GCM_TAG_BYTES
    val chunk0Start = headerLen
    val chunk1Start = chunk0Start + fullChunkFrameLen
    val chunk2Start = chunk1Start + fullChunkFrameLen

    val header = encrypted.copyOfRange(0, headerLen)
    val chunk0 = encrypted.copyOfRange(chunk0Start, chunk1Start)
    val chunk1 = encrypted.copyOfRange(chunk1Start, chunk2Start)
    val chunk2 = encrypted.copyOfRange(chunk2Start, encrypted.size)

    val swapped = header + chunk1 + chunk0 + chunk2
    assertFailsWith<BackupAuthException> { decryptBytes(swapped) }

    val duplicated = header + chunk0 + chunk0 + chunk2
    assertFailsWith<BackupAuthException> { decryptBytes(duplicated) }
  }
}
