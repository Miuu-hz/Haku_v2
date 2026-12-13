package com.bbpillow.haku.network.external

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PcLinkCryptoTest {
  private fun hexToBytes(hex: String): ByteArray {
    require(hex.length % 2 == 0)
    return ByteArray(hex.length / 2) { i ->
      hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
  }

  private fun bytesToHex(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

  private fun p256PrivateKeyFromHex(dHex: String): PrivateKey {
    val params = AlgorithmParameters.getInstance("EC").apply {
      init(ECGenParameterSpec("secp256r1"))
    }.getParameterSpec(ECParameterSpec::class.java)
    val spec = ECPrivateKeySpec(BigInteger(1, hexToBytes(dHex)), params)
    return KeyFactory.getInstance("EC").generatePrivate(spec)
  }

  @Test fun protocolTestVectorsMatchByteForByte() {
    val pcDHex = "1a2b3c4d5e6f708192a3b4c5d6e7f809102132435465768798a9bacbdcedfe0f"
    val phoneDHex = "9f8e7d6c5b4a39281706f5e4d3c2b1a00f1e2d3c4b5a69788796a5b4c3d2e1f0"
    val pairId = "0102030405060708090a0b0c0d0e0f10"
    val desktopId = "desktop-test-01"
    val phoneId = "phone-test-01"
    val saltPc = hexToBytes("1112131415161718191a1b1c1d1e1f20")
    val saltPhone = hexToBytes("2122232425262728292a2b2c2d2e2f30")
    val sessionId = "a0a1a2a3a4a5a6a7a8a9aaabacadaeaf"
    val phoneNonce = hexToBytes("3132333435363738393a3b3c3d3e3f40")
    val pcNonce = hexToBytes("4142434445464748494a4b4c4d4e4f50")
    val reqId = "f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff"
    val plaintextUtf8 = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""
    val httpMethod = "POST"
    val httpPath = "/phone/session"
    val httpTs = "1797120000000"
    val httpNonce = "5152535455565758595a5b5c5d5e5f60"
    val httpBodyUtf8 = """{"v":1,"phoneNonce":"MTIzNDU2Nzg5Ojs8PT4_QA"}"""

    val expectedPcPubB64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEEFf4esRzXsuhgJR3cSxd2h7bwYz6uZ0QY29qTr_S5zWhGRj2vFbzrykGa855O9Aee7-rOUYwhkhIm1XEcXqjvQ"
    val expectedPhonePubB64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEd67ALoYoQhiBb_2d7-eRzjtBQjMztvRKnJkSQs150mxcWwlcVaFWlMuHTvFAZCrjItF1LNUhu-uD6JzPhLqCdA"
    val expectedEcdhHex = "b23ef7338e51716b454b00d411e72dd5673d7feb47dc8fea5e2053a3eff7a19d"
    val expectedCommitB64 = "WVX_U64FknWDzVmktTC0FUIR2J3o3u2dE3eH6mHuPec"
    val expectedTranscriptHex = "0cfa13b638ef3924b866cbcdcdb6eb633e7b782a50e67082d36ca05342da5fd8"
    val expectedSas6 = "715638"
    val expectedRootKeyHex = "3dabb8da998598642bb4bd2541b77e67c440e138c163097b63c652142b7c67f1"
    val expectedAuthKeyHex = "6ddf5e7e742ee281e6b887b307a1ce7305f8ac41e5c6b7b36bd7508a1d50f4e5"
    val expectedConfirmMacB64 = "LknA46kqgPbGQ0qnSS-RWsz9pL1w_7LVeebfUfimeGM"
    val expectedServerMacB64 = "47nINluqjPdd6KoDc_xH8rTmTwKXaLPYhU0t23654RY"
    val expectedKP2mHex = "9fe3c5e9442da6081fbec257cc25fedb2c1e40a2b9eea01145d1bfe54505a1b2"
    val expectedKM2pHex = "9e0bf7eb339ab7e07121955deb413849d1cc1d35d2caa08249ac62303f3af128"
    val expectedSealedSeq1CtB64 = "07y7bxLBMSwlbbGSD4xrVLyQnSsQx_dUWH9TI4qGzn-k51QpRLzhru3RFcGhr6L9ySVcfHRBGcY"
    val expectedHttpSigB64 = "f_29KJuklqIAxKubTrdgs_iqO0UMavBTl-DY0WvwXa8"

    val pcPriv = p256PrivateKeyFromHex(pcDHex)
    val phonePriv = p256PrivateKeyFromHex(phoneDHex)
    val pcPubDer = PcLinkCrypto.decodeBase64Url(expectedPcPubB64)
    val phonePubDer = PcLinkCrypto.decodeBase64Url(expectedPhonePubB64)
    PcLinkCrypto.validateP256SpkiDer(pcPubDer)
    PcLinkCrypto.validateP256SpkiDer(phonePubDer)

    val ecdhPc = PcLinkCrypto.ecdh(pcPriv, phonePubDer)
    val ecdhPhone = PcLinkCrypto.ecdh(phonePriv, pcPubDer)
    assertContentEquals(ecdhPc, ecdhPhone)
    assertEquals(expectedEcdhHex, bytesToHex(ecdhPc))

    val commit = PcLinkCrypto.computeCommit(phonePubDer, saltPhone)
    assertEquals(expectedCommitB64, PcLinkCrypto.encodeBase64Url(commit))
    assertTrue(PcLinkCrypto.verifyCommit(commit, phonePubDer, saltPhone))

    val secrets = PcLinkCrypto.derivePairingSecrets(
      ecdhSecret = ecdhPc,
      pairId = pairId,
      desktopId = desktopId,
      phoneId = phoneId,
      pcPubDer = pcPubDer,
      phonePubDer = phonePubDer,
      saltPc = saltPc,
      saltPhone = saltPhone,
    )
    assertEquals(expectedTranscriptHex, bytesToHex(secrets.transcript))
    assertEquals(expectedSas6, secrets.sas6)
    assertEquals(expectedRootKeyHex, bytesToHex(secrets.rootKey))
    assertEquals(expectedAuthKeyHex, bytesToHex(secrets.authKey))
    assertEquals(expectedConfirmMacB64, secrets.confirmMacB64Url)
    assertEquals(expectedServerMacB64, secrets.serverMacB64Url)

    val sessionKeys = PcLinkCrypto.deriveSessionKeys(secrets.rootKey, sessionId, phoneNonce, pcNonce)
    assertEquals(expectedKP2mHex, bytesToHex(sessionKeys.kP2m))
    assertEquals(expectedKM2pHex, bytesToHex(sessionKeys.kM2p))

    val sealed = PcLinkCrypto.seal(
      key = sessionKeys.kP2m,
      pairId = pairId,
      sessionId = sessionId,
      dir = PcLinkConstants.DIR_P2M,
      seq = 1L,
      reqId = reqId,
      plaintextUtf8 = plaintextUtf8.toByteArray(Charsets.UTF_8),
    )
    assertEquals(expectedSealedSeq1CtB64, sealed.ct)

    val window = PcLinkReplayWindow()
    val opened = PcLinkCrypto.open(
      key = sessionKeys.kP2m,
      envelope = sealed,
      expectedPairId = pairId,
      expectedSessionId = sessionId,
      expectedDir = PcLinkConstants.DIR_P2M,
      expectedReqId = reqId,
      replayWindow = window,
    )
    assertEquals(plaintextUtf8, opened.decodeToString())

    val sig = PcLinkCrypto.signHttpRequest(
      authKey = secrets.authKey,
      method = httpMethod,
      path = httpPath,
      pairId = pairId,
      ts = httpTs,
      nonceHex = httpNonce,
      body = httpBodyUtf8.toByteArray(Charsets.UTF_8),
    )
    assertEquals(expectedHttpSigB64, sig)
  }

  @Test fun hkdfMatchesRfc5869TestCase1() {
    val ikm = hexToBytes("0b".repeat(22))
    val salt = hexToBytes("000102030405060708090a0b0c")
    val info = hexToBytes("f0f1f2f3f4f5f6f7f8f9")
    val expectedOkm = "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"
    val actual = PcLinkCrypto.hkdfSha256(ikm, salt, info, length = 42)
    assertEquals(expectedOkm, bytesToHex(actual))
  }

  @Test fun commitMismatchDetectsSingleByteModification() {
    val phoneKp = PcLinkCrypto.generateP256KeyPair()
    val saltPhone = PcLinkCrypto.randomBytes(16)
    val commit = PcLinkCrypto.computeCommit(phoneKp.publicSpkiDer, saltPhone)

    val badPub = phoneKp.publicSpkiDer.copyOf()
    badPub[badPub.lastIndex] = (badPub[badPub.lastIndex].toInt() xor 0x01).toByte()
    assertFalse(PcLinkCrypto.verifyCommit(commit, badPub, saltPhone))

    val badSalt = saltPhone.copyOf()
    badSalt[0] = (badSalt[0].toInt() xor 0x01).toByte()
    assertFalse(PcLinkCrypto.verifyCommit(commit, phoneKp.publicSpkiDer, badSalt))
  }

  @Test fun mitmKeySubstitutionChangesSasAndFailsMacVerification() {
    val pcKp = PcLinkCrypto.generateP256KeyPair()
    val phoneKp = PcLinkCrypto.generateP256KeyPair()
    val mitmKp = PcLinkCrypto.generateP256KeyPair()
    val pairId = PcLinkCrypto.randomHex(16)
    val saltPc = PcLinkCrypto.randomBytes(16)
    val saltPhone = PcLinkCrypto.randomBytes(16)

    val phoneSecrets = PcLinkCrypto.derivePairingSecrets(
      ecdhSecret = PcLinkCrypto.ecdh(phoneKp.privateKey, mitmKp.publicSpkiDer),
      pairId = pairId,
      desktopId = "pc-1",
      phoneId = "phone-1",
      pcPubDer = mitmKp.publicSpkiDer,
      phonePubDer = phoneKp.publicSpkiDer,
      saltPc = saltPc,
      saltPhone = saltPhone,
    )
    val pcSecrets = PcLinkCrypto.derivePairingSecrets(
      ecdhSecret = PcLinkCrypto.ecdh(pcKp.privateKey, mitmKp.publicSpkiDer),
      pairId = pairId,
      desktopId = "pc-1",
      phoneId = "phone-1",
      pcPubDer = pcKp.publicSpkiDer,
      phonePubDer = mitmKp.publicSpkiDer,
      saltPc = saltPc,
      saltPhone = saltPhone,
    )

    assertNotEquals(phoneSecrets.sas6, pcSecrets.sas6)
    assertFalse(
      PcLinkCrypto.constantTimeEquals(
        PcLinkCrypto.decodeBase64Url(phoneSecrets.confirmMacB64Url),
        PcLinkCrypto.decodeBase64Url(pcSecrets.confirmMacB64Url),
      ),
    )
    assertFalse(
      PcLinkCrypto.constantTimeEquals(
        PcLinkCrypto.decodeBase64Url(phoneSecrets.serverMacB64Url),
        PcLinkCrypto.decodeBase64Url(pcSecrets.serverMacB64Url),
      ),
    )
  }

  @Test fun tamperDetectionRejectsEveryFieldWithoutAdvancingReplayWindow() {
    val key = PcLinkCrypto.randomBytes(32)
    val pairId = PcLinkCrypto.randomHex(16)
    val sessionId = PcLinkCrypto.randomHex(16)
    val reqId = PcLinkCrypto.randomHex(16)
    val env = PcLinkCrypto.seal(
      key = key,
      pairId = pairId,
      sessionId = sessionId,
      dir = PcLinkConstants.DIR_P2M,
      seq = 1L,
      reqId = reqId,
      plaintextUtf8 = "secret-payload".toByteArray(Charsets.UTF_8),
    )
    val window = PcLinkReplayWindow()

    // Flip 1 bit in ciphertext
    val ctBytes = PcLinkCrypto.decodeBase64Url(env.ct)
    val badCt = ctBytes.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
    assertFailsWith<AEADBadTagException> {
      PcLinkCrypto.open(key, env.copy(ct = PcLinkCrypto.encodeBase64Url(badCt)), pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }

    // Flip 1 bit in GCM tag (last 16 bytes)
    val badTag = ctBytes.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 0x01).toByte() }
    assertFailsWith<AEADBadTagException> {
      PcLinkCrypto.open(key, env.copy(ct = PcLinkCrypto.encodeBase64Url(badTag)), pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }

    // Tamper reqId (pre-check and AAD check)
    val badReqId = "0".repeat(32)
    assertFailsWith<IllegalArgumentException> {
      PcLinkCrypto.open(key, env.copy(reqId = badReqId), pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }
    assertFailsWith<AEADBadTagException> {
      PcLinkCrypto.open(key, env.copy(reqId = badReqId), pairId, sessionId, PcLinkConstants.DIR_P2M, null, window)
    }

    // Tamper dir (pre-check and AAD check)
    assertFailsWith<IllegalArgumentException> {
      PcLinkCrypto.open(key, env.copy(dir = PcLinkConstants.DIR_M2P), pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }
    assertFailsWith<AEADBadTagException> {
      PcLinkCrypto.open(key, env.copy(dir = PcLinkConstants.DIR_M2P), pairId, sessionId, PcLinkConstants.DIR_M2P, reqId, window)
    }

    // Tamper seq (wrong nonce + AAD)
    assertFailsWith<AEADBadTagException> {
      PcLinkCrypto.open(key, env.copy(seq = 99L), pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }

    // Tamper sessionId (pre-check and AAD check)
    val badSessionId = "1".repeat(32)
    assertFailsWith<IllegalArgumentException> {
      PcLinkCrypto.open(key, env.copy(sessionId = badSessionId), pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }
    assertFailsWith<AEADBadTagException> {
      PcLinkCrypto.open(key, env.copy(sessionId = badSessionId), pairId, badSessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }

    // Tamper pairId (pre-check and AAD check)
    val badPairId = "2".repeat(32)
    assertFailsWith<IllegalArgumentException> {
      PcLinkCrypto.open(key, env.copy(pairId = badPairId), pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }
    assertFailsWith<AEADBadTagException> {
      PcLinkCrypto.open(key, env.copy(pairId = badPairId), badPairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window)
    }

    // None of the failed opens above advanced the replay window: seq=1 and seq=99 must still be valid.
    assertTrue(window.isAcceptable(1L))
    assertTrue(window.isAcceptable(99L))
    assertEquals(
      "secret-payload",
      PcLinkCrypto.open(key, env, pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window).decodeToString(),
    )
  }

  @Test fun replayWindowHandlesOutOfOrderAndRejectsReplaysAndOldSeq() {
    val key = PcLinkCrypto.randomBytes(32)
    val pairId = PcLinkCrypto.randomHex(16)
    val sessionId = PcLinkCrypto.randomHex(16)
    val reqId = PcLinkCrypto.randomHex(16)
    val window = PcLinkReplayWindow()

    fun sealSeq(seq: Long) =
      PcLinkCrypto.seal(key, pairId, sessionId, PcLinkConstants.DIR_P2M, seq, reqId, "m$seq".toByteArray(Charsets.UTF_8))

    fun openSeq(env: PcLinkEnvelope) =
      PcLinkCrypto.open(key, env, pairId, sessionId, PcLinkConstants.DIR_P2M, reqId, window).decodeToString()

    // Out-of-order 3, 2, 1 succeed; replay of 1 fails
    val e1 = sealSeq(1L)
    val e2 = sealSeq(2L)
    val e3 = sealSeq(3L)
    assertEquals("m3", openSeq(e3))
    assertEquals("m2", openSeq(e2))
    assertEquals("m1", openSeq(e1))
    assertFailsWith<IllegalArgumentException> { openSeq(e1) }
    assertFailsWith<IllegalArgumentException> { openSeq(e2) }
    assertFailsWith<IllegalArgumentException> { openSeq(e3) }

    // Forged seq=999 with bad tag fails without advancing highSeq; valid seq=4 still succeeds
    val e4 = sealSeq(4L)
    val forged999 = e4.copy(seq = 999L)
    assertFailsWith<AEADBadTagException> { openSeq(forged999) }
    assertEquals("m4", openSeq(e4))

    // Advance to seq=70; seq=5 and seq=6 fall outside 64-message window [7..70], seq=7 still acceptable
    assertEquals("m70", openSeq(sealSeq(70L)))
    assertFailsWith<IllegalArgumentException> { openSeq(sealSeq(5L)) }
    assertFailsWith<IllegalArgumentException> { openSeq(sealSeq(6L)) }
    assertEquals("m7", openSeq(sealSeq(7L)))
    assertFailsWith<IllegalArgumentException> { openSeq(sealSeq(7L)) }
  }

  @Test fun invalidSpkiDerAndPaddedBase64UrlRejected() {
    val valid = PcLinkCrypto.generateP256KeyPair().publicSpkiDer

    // Wrong lengths
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.validateP256SpkiDer(valid.copyOf(90)) }
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.validateP256SpkiDer(valid + byteArrayOf(0)) }

    // Wrong prefix byte
    val badPrefix = valid.copyOf().apply { this[0] = 0x31 }
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.validateP256SpkiDer(badPrefix) }

    // Compressed point 0x02 / 0x03 at index 26
    val compressed02 = valid.copyOf().apply { this[26] = 0x02 }
    val compressed03 = valid.copyOf().apply { this[26] = 0x03 }
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.validateP256SpkiDer(compressed02) }
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.validateP256SpkiDer(compressed03) }

    // Off-curve point (valid prefix, corrupted Y)
    val offCurve = valid.copyOf().apply { this[90] = (this[90].toInt() xor 0x01).toByte() }
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.validateP256SpkiDer(offCurve) }

    // Padded base64url or invalid chars
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.decodeBase64Url("YWJj=") }
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.decodeBase64Url("ab+c") }
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.decodeBase64Url("ab/c") }
    assertFailsWith<IllegalArgumentException> { PcLinkCrypto.decodeBase64Url("ab c") }
  }
}
