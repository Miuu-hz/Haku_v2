package com.bbpillow.haku.surface.widget

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WidgetLockRuleTest {
  @Test
  fun promptRequiredOnlyWhenLockEnabledAndBiometricAvailable() {
    assertFalse(WidgetLockRule.needsPromptToEnable(lockEnabled = false, biometricAvailable = true))
    assertFalse(WidgetLockRule.needsPromptToEnable(lockEnabled = false, biometricAvailable = false))
    assertFalse(WidgetLockRule.needsPromptToEnable(lockEnabled = true, biometricAvailable = false))
    assertTrue(WidgetLockRule.needsPromptToEnable(lockEnabled = true, biometricAvailable = true))
  }

  @Test
  fun saveRejectsFalseToTrueWithoutPromptWhenLockedAndBiometricAvailable() {
    assertFalse(
      WidgetLockRule.resolveShowWhenLockedOnSave(
        initialShowWhenLocked = false,
        requestedShowWhenLocked = true,
        lockEnabled = true,
        biometricAvailable = true,
        promptPassed = false,
      ),
    )
    assertTrue(
      WidgetLockRule.resolveShowWhenLockedOnSave(
        initialShowWhenLocked = false,
        requestedShowWhenLocked = true,
        lockEnabled = true,
        biometricAvailable = true,
        promptPassed = true,
      ),
    )
  }

  @Test
  fun saveAllowsFalseToTrueWhenLockOffOrBiometricUnavailable() {
    assertTrue(
      WidgetLockRule.resolveShowWhenLockedOnSave(
        initialShowWhenLocked = false,
        requestedShowWhenLocked = true,
        lockEnabled = false,
        biometricAvailable = true,
        promptPassed = false,
      ),
    )
    assertTrue(
      WidgetLockRule.resolveShowWhenLockedOnSave(
        initialShowWhenLocked = false,
        requestedShowWhenLocked = true,
        lockEnabled = true,
        biometricAvailable = false,
        promptPassed = false,
      ),
    )
  }

  @Test
  fun saveKeepsFalseWhenUnrequestedAndPreservesExistingTrue() {
    assertFalse(
      WidgetLockRule.resolveShowWhenLockedOnSave(
        initialShowWhenLocked = false,
        requestedShowWhenLocked = false,
        lockEnabled = true,
        biometricAvailable = true,
        promptPassed = false,
      ),
    )
    assertTrue(
      WidgetLockRule.resolveShowWhenLockedOnSave(
        initialShowWhenLocked = true,
        requestedShowWhenLocked = true,
        lockEnabled = true,
        biometricAvailable = true,
        promptPassed = false,
      ),
    )
  }
}
