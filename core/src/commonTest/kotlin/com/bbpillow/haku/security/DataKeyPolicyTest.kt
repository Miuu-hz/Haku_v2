package com.bbpillow.haku.security

import kotlin.test.Test
import kotlin.test.assertEquals

class DataKeyPolicyTest {
  private fun input(
    db: Boolean = false, plain: Boolean = false, keyFile: Boolean = false, keystore: Boolean = false, opens: Boolean = false,
  ) = DataKeyInput(db, plain, keyFile, keystore, opens)

  @Test fun freshInstallHasNothing() {
    assertEquals(DataKeyStatus.NOTHING, DataKeyPolicy.status(input()))
    assertEquals(DataKeyStatus.NOTHING, DataKeyPolicy.status(input(keystore = true))) // a leftover Keystore key alone is harmless
  }

  @Test fun normalStartIsOk() {
    assertEquals(DataKeyStatus.OK, DataKeyPolicy.status(input(db = true, keyFile = true, keystore = true, opens = true)))
  }

  @Test fun keystoreKeyGoneIsLost() {
    assertEquals(DataKeyStatus.KEY_LOST, DataKeyPolicy.status(input(db = true, keyFile = true, keystore = false)))
  }

  @Test fun keyFileThatDoesNotOpenIsLost() {
    assertEquals(DataKeyStatus.KEY_LOST, DataKeyPolicy.status(input(db = true, keyFile = true, keystore = true, opens = false)))
  }

  @Test fun keyFileWithoutDatabaseStillCountsAsLost() {
    assertEquals(DataKeyStatus.KEY_LOST, DataKeyPolicy.status(input(keyFile = true, keystore = false)))
  }

  @Test fun encryptedDatabaseWithoutKeyFileIsLost() {
    assertEquals(DataKeyStatus.KEY_LOST, DataKeyPolicy.status(input(db = true, keystore = true)))
  }

  @Test fun preD11PlaintextDatabaseIsOkToMigrate() {
    assertEquals(DataKeyStatus.OK, DataKeyPolicy.status(input(db = true, plain = true)))
  }
}
