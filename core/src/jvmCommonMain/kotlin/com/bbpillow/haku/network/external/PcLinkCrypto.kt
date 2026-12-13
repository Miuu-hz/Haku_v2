package com.bbpillow.haku.network.external

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class EcKeyPair(
  val privateKey: PrivateKey,
  val publicSpkiDer: ByteArray,
  val publicSpkiB64Url: String,
)

data class PairingSecrets(
  val transcript: ByteArray,
  val sas6: String,
  val rootKey: ByteArray,
  val authKey: ByteArray,
  val confirmMacB64Url: String,
  val serverMacB64Url: String,
)

data class SessionKeys(
  val kP2m: ByteArray,
  val kM2p: ByteArray,
)

/**
 * Phone Link v1 cryptographic primitives, pairing key derivation, HTTP request signing,
 * and AES-256-GCM envelope sealing/opening using JDK standard library APIs only.
 */
object PcLinkCrypto {
  private const val MAX_SAFE_SEQ = 9_007_199_254_740_991L
  private const val GCM_TAG_BITS = 128
  private const val GCM_TAG_BYTES = 16
  private const val AES_KEY_BYTES = 32
  private const val P256_SPKI_LEN = 91

  // Exact 27-byte X.509 SPKI DER header + uncompressed SEC1 0x04 prefix for NIST P-256.
  private val P256_SPKI_PREFIX = byteArrayOf(
    0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86.toByte(),
    0x48, 0xce.toByte(), 0x3d, 0x02, 0x01, 0x06, 0x08, 0x2a,
    0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x03, 0x01, 0x07, 0x03,
    0x42, 0x00, 0x04,
  )

  private val P256_P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
  private val P256_A = BigInteger("ffffffff00000001000000000000000000000000fffffffffffffffffffffffc", 16)
  private val P256_B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)

  private val HEX_CHARS = "0123456789abcdef".toCharArray()
  private val secureRandom = SecureRandom()

  fun generateP256KeyPair(): EcKeyPair {
    val kpg = KeyPairGenerator.getInstance("EC")
    kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
    val kp = kpg.generateKeyPair()
    val spki = kp.public.encoded
    validateP256SpkiDer(spki)
    return EcKeyPair(kp.private, spki, encodeBase64Url(spki))
  }

  fun randomBytes(size: Int): ByteArray {
    require(size >= 0) { "Size must be non-negative" }
    return ByteArray(size).also { secureRandom.nextBytes(it) }
  }

  fun randomHex(byteCount: Int): String = toHexLower(randomBytes(byteCount))

  fun encodeBase64Url(bytes: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

  fun decodeBase64Url(s: String): ByteArray {
    for (ch in s) {
      val valid = ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_'
      if (!valid) {
        throw IllegalArgumentException("Invalid base64url character")
      }
    }
    if (s.length % 4 == 1) {
      throw IllegalArgumentException("Invalid base64url length")
    }
    return Base64.getUrlDecoder().decode(s)
  }

  fun validateP256SpkiDer(der: ByteArray): PublicKey {
    require(der.size == P256_SPKI_LEN) { "Invalid P-256 SPKI DER length: ${der.size}" }
    for (i in P256_SPKI_PREFIX.indices) {
      require(der[i] == P256_SPKI_PREFIX[i]) { "Invalid P-256 SPKI DER prefix" }
    }
    val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
    val ecPub = pub as? ECPublicKey ?: throw IllegalArgumentException("Not an EC public key")
    val point = ecPub.w
    require(point != ECPoint.POINT_INFINITY) { "Point at infinity is invalid" }
    val x = point.affineX
    val y = point.affineY
    require(x >= BigInteger.ZERO && x < P256_P && y >= BigInteger.ZERO && y < P256_P) {
      "EC point coordinates out of range"
    }
    val lhs = y.multiply(y).mod(P256_P)
    val rhs = x.pow(3).add(P256_A.multiply(x)).add(P256_B).mod(P256_P)
    require(lhs == rhs) { "EC point is not on NIST P-256 curve" }
    return ecPub
  }

  fun computeCommit(phonePubDer: ByteArray, saltPhone: ByteArray): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    md.update("haku-commit-v1".toByteArray(Charsets.UTF_8))
    md.update(phonePubDer)
    md.update(saltPhone)
    return md.digest()
  }

  fun verifyCommit(expectedCommit: ByteArray, phonePubDer: ByteArray, saltPhone: ByteArray): Boolean {
    if (expectedCommit.size != 32) return false
    return constantTimeEquals(expectedCommit, computeCommit(phonePubDer, saltPhone))
  }

  fun ecdh(privateKey: PrivateKey, peerPublicSpkiDer: ByteArray): ByteArray {
    val peerPub = validateP256SpkiDer(peerPublicSpkiDer)
    val ka = KeyAgreement.getInstance("ECDH")
    ka.init(privateKey)
    ka.doPhase(peerPub, true)
    val secret = ka.generateSecret()
    require(secret.size == 32) { "Unexpected ECDH secret length: ${secret.size}" }
    return secret
  }

  fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
    require(length in 1..(255 * 32)) { "Invalid HKDF length: $length" }
    val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
    val prk = hmacSha256(actualSalt, ikm)
    if (length == 32) {
      val input = ByteArray(info.size + 1)
      info.copyInto(input)
      input[info.size] = 0x01
      return hmacSha256(prk, input)
    }
    val blocks = (length + 31) / 32
    val okm = ByteArray(length)
    var prev = ByteArray(0)
    var offset = 0
    for (counter in 1..blocks) {
      val mac = Mac.getInstance("HmacSHA256")
      mac.init(SecretKeySpec(prk, "HmacSHA256"))
      mac.update(prev)
      mac.update(info)
      mac.update(counter.toByte())
      prev = mac.doFinal()
      val copyLen = minOf(32, length - offset)
      prev.copyInto(okm, destinationOffset = offset, startIndex = 0, endIndex = copyLen)
      offset += copyLen
    }
    return okm
  }

  fun derivePairingSecrets(
    ecdhSecret: ByteArray,
    pairId: String,
    desktopId: String,
    phoneId: String,
    pcPubDer: ByteArray,
    phonePubDer: ByteArray,
    saltPc: ByteArray,
    saltPhone: ByteArray,
  ): PairingSecrets {
    require(ecdhSecret.size == 32) { "ECDH secret must be 32 bytes" }
    require(pcPubDer.size == P256_SPKI_LEN) { "pcPubDer must be 91 bytes" }
    require(phonePubDer.size == P256_SPKI_LEN) { "phonePubDer must be 91 bytes" }
    require(saltPc.size == 16) { "saltPc must be 16 bytes" }
    require(saltPhone.size == 16) { "saltPhone must be 16 bytes" }

    val md = MessageDigest.getInstance("SHA-256")
    md.update("haku-pair-v1".toByteArray(Charsets.UTF_8))
    updateLp(md, pairId.toByteArray(Charsets.UTF_8))
    updateLp(md, desktopId.toByteArray(Charsets.UTF_8))
    updateLp(md, phoneId.toByteArray(Charsets.UTF_8))
    updateLp(md, pcPubDer)
    updateLp(md, phonePubDer)
    md.update(saltPc)
    md.update(saltPhone)
    val transcript = md.digest()

    val rawU32 =
      ((transcript[0].toInt() and 0x7F) shl 24) or
        ((transcript[1].toInt() and 0xFF) shl 16) or
        ((transcript[2].toInt() and 0xFF) shl 8) or
        (transcript[3].toInt() and 0xFF)
    val sas6 = (rawU32 % 1_000_000).toString().padStart(6, '0')

    val combinedSalt = ByteArray(32)
    saltPc.copyInto(combinedSalt, destinationOffset = 0)
    saltPhone.copyInto(combinedSalt, destinationOffset = 16)
    val rootKey = hkdfSha256(
      ikm = ecdhSecret,
      salt = combinedSalt,
      info = "haku-root-v1:$pairId".toByteArray(Charsets.UTF_8),
      length = 32,
    )
    val authKey = deriveAuthKey(rootKey, pairId)

    val confirmMac = hmacSha256(rootKey, "confirm-phone:".toByteArray(Charsets.UTF_8) + transcript)
    val serverMac = hmacSha256(rootKey, "confirm-pc:".toByteArray(Charsets.UTF_8) + transcript)

    return PairingSecrets(
      transcript = transcript,
      sas6 = sas6,
      rootKey = rootKey,
      authKey = authKey,
      confirmMacB64Url = encodeBase64Url(confirmMac),
      serverMacB64Url = encodeBase64Url(serverMac),
    )
  }

  fun deriveAuthKey(rootKey: ByteArray, pairId: String): ByteArray {
    require(rootKey.size == 32) { "rootKey must be 32 bytes" }
    return hkdfSha256(
      ikm = rootKey,
      salt = pairId.toByteArray(Charsets.UTF_8),
      info = "haku-auth-v1".toByteArray(Charsets.UTF_8),
      length = 32,
    )
  }

  fun deriveSessionKeys(
    rootKey: ByteArray,
    sessionId: String,
    phoneNonce: ByteArray,
    pcNonce: ByteArray,
  ): SessionKeys {
    require(rootKey.size == 32) { "rootKey must be 32 bytes" }
    require(phoneNonce.size == 16) { "phoneNonce must be 16 bytes" }
    require(pcNonce.size == 16) { "pcNonce must be 16 bytes" }
    val salt = ByteArray(32)
    phoneNonce.copyInto(salt, destinationOffset = 0)
    pcNonce.copyInto(salt, destinationOffset = 16)
    val kP2m = hkdfSha256(rootKey, salt, "haku-s-p2m-v1:$sessionId".toByteArray(Charsets.UTF_8), 32)
    val kM2p = hkdfSha256(rootKey, salt, "haku-s-m2p-v1:$sessionId".toByteArray(Charsets.UTF_8), 32)
    return SessionKeys(kP2m = kP2m, kM2p = kM2p)
  }

  fun signHttpRequest(
    authKey: ByteArray,
    method: String,
    path: String,
    pairId: String,
    ts: String,
    nonceHex: String,
    body: ByteArray,
  ): String {
    require(authKey.size == 32) { "authKey must be 32 bytes" }
    val bodyHashHex = toHexLower(sha256(body))
    val sigInput = "${method.uppercase(Locale.ROOT)}\n$path\n$pairId\n$ts\n$nonceHex\n$bodyHashHex"
    return encodeBase64Url(hmacSha256(authKey, sigInput.toByteArray(Charsets.UTF_8)))
  }

  fun seal(
    key: ByteArray,
    pairId: String,
    sessionId: String,
    dir: String,
    seq: Long,
    reqId: String,
    plaintextUtf8: ByteArray,
  ): PcLinkEnvelope {
    require(key.size == AES_KEY_BYTES) { "AES-256 key must be 32 bytes" }
    require(dir == PcLinkConstants.DIR_P2M || dir == PcLinkConstants.DIR_M2P) { "Invalid direction: $dir" }
    require(seq in 1L..MAX_SAFE_SEQ) { "Invalid sequence number: $seq" }

    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, gcmNonce(seq)))
    cipher.updateAAD(envelopeAad(pairId, sessionId, dir, seq, reqId))
    val ctAndTag = cipher.doFinal(plaintextUtf8)
    return PcLinkEnvelope(
      v = 1,
      pairId = pairId,
      sessionId = sessionId,
      dir = dir,
      seq = seq,
      reqId = reqId,
      ct = encodeBase64Url(ctAndTag),
    )
  }

  fun open(
    key: ByteArray,
    envelope: PcLinkEnvelope,
    expectedPairId: String,
    expectedSessionId: String,
    expectedDir: String,
    expectedReqId: String?,
    replayWindow: PcLinkReplayWindow,
  ): ByteArray {
    require(key.size == AES_KEY_BYTES) { "AES-256 key must be 32 bytes" }
    require(envelope.v == 1) { "Unsupported envelope version: ${envelope.v}" }
    require(envelope.pairId == expectedPairId) { "pairId mismatch" }
    require(envelope.sessionId == expectedSessionId) { "sessionId mismatch" }
    require(envelope.dir == expectedDir) { "dir mismatch" }
    if (expectedReqId != null) {
      require(envelope.reqId == expectedReqId) { "reqId mismatch" }
    }
    require(envelope.seq in 1L..MAX_SAFE_SEQ) { "Invalid sequence number: ${envelope.seq}" }
    require(replayWindow.isAcceptable(envelope.seq)) { "Replayed or out-of-window sequence: ${envelope.seq}" }

    val ctAndTag = decodeBase64Url(envelope.ct)
    require(ctAndTag.size >= GCM_TAG_BYTES) { "Ciphertext too short" }

    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, gcmNonce(envelope.seq)))
    cipher.updateAAD(envelopeAad(envelope.pairId, envelope.sessionId, envelope.dir, envelope.seq, envelope.reqId))
    val plaintext = cipher.doFinal(ctAndTag)
    replayWindow.commit(envelope.seq)
    return plaintext
  }

  fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

  private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    return mac.doFinal(data)
  }

  private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

  private fun updateLp(md: MessageDigest, bytes: ByteArray) {
    val len = bytes.size
    md.update(
      byteArrayOf(
        ((len ushr 24) and 0xFF).toByte(),
        ((len ushr 16) and 0xFF).toByte(),
        ((len ushr 8) and 0xFF).toByte(),
        (len and 0xFF).toByte(),
      ),
    )
    md.update(bytes)
  }

  private fun gcmNonce(seq: Long): ByteArray = byteArrayOf(
    0, 0, 0, 0,
    ((seq ushr 56) and 0xFF).toByte(),
    ((seq ushr 48) and 0xFF).toByte(),
    ((seq ushr 40) and 0xFF).toByte(),
    ((seq ushr 32) and 0xFF).toByte(),
    ((seq ushr 24) and 0xFF).toByte(),
    ((seq ushr 16) and 0xFF).toByte(),
    ((seq ushr 8) and 0xFF).toByte(),
    (seq and 0xFF).toByte(),
  )

  private fun envelopeAad(pairId: String, sessionId: String, dir: String, seq: Long, reqId: String): ByteArray =
    "haku-msg-v1|$pairId|$sessionId|$dir|$seq|$reqId".toByteArray(Charsets.UTF_8)

  private fun toHexLower(bytes: ByteArray): String {
    val out = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
      val v = bytes[i].toInt() and 0xFF
      out[i * 2] = HEX_CHARS[v ushr 4]
      out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
    }
    return String(out)
  }
}
