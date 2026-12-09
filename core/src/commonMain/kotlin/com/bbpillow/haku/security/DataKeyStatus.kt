package com.bbpillow.haku.security

/** What the on-device data key looks like at app start (D11). */
enum class DataKeyStatus {
  /** No database and no key file: a fresh install, the key is created as usual. */
  NOTHING,

  /** The database key can be unwrapped, or a pre-D11 plaintext database is waiting to be encrypted. */
  OK,

  /** Data exists but the Keystore key that wraps its key is gone or cannot open it. Unrecoverable: Haku keeps no copy. */
  KEY_LOST,
}

/** What the platform saw on disk and in the Keystore; plain facts, no secrets. */
data class DataKeyInput(
  val dbFileExists: Boolean,
  val dbIsPlaintext: Boolean,
  val dbKeyFileExists: Boolean,
  val keystoreKeyPresent: Boolean,
  /** Whether the key file opens with the Keystore key; only read when both are present. */
  val keyFileOpens: Boolean,
)

object DataKeyPolicy {
  /** Never "KEY_LOST" for a fresh install, and never "OK" when data exists that nothing can open. */
  fun status(input: DataKeyInput): DataKeyStatus = when {
    input.dbKeyFileExists -> if (input.keystoreKeyPresent && input.keyFileOpens) DataKeyStatus.OK else DataKeyStatus.KEY_LOST
    !input.dbFileExists -> DataKeyStatus.NOTHING
    input.dbIsPlaintext -> DataKeyStatus.OK // dev install from before D11: encrypted on open
    else -> DataKeyStatus.KEY_LOST // an encrypted database whose key file is gone
  }

  /** Smallest possible sealed key file: 12-byte IV + 16-byte GCM tag + 32-byte key. Anything shorter cannot be opened. */
  const val MIN_SEALED_KEY_BYTES = 12 + 16 + 32
}
