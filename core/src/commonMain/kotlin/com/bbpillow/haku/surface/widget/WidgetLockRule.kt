package com.bbpillow.haku.surface.widget

/**
 * Pure app-lock enforcement rules for widget configuration:
 * follows MainActivity's gate (profile lock flag AND device biometric/credential available).
 */
object WidgetLockRule {
  /** True when turning "แสดงเนื้อหาตอนล็อกแอป" from off to on must first pass a biometric/credential prompt. */
  fun needsPromptToEnable(lockEnabled: Boolean, biometricAvailable: Boolean): Boolean =
    lockEnabled && biometricAvailable

  /**
   * Re-enforces the lock check at save time: changing `showWhenLocked` from false to true requires a passed prompt
   * when [needsPromptToEnable] is true; otherwise false is saved.
   */
  fun resolveShowWhenLockedOnSave(
    initialShowWhenLocked: Boolean,
    requestedShowWhenLocked: Boolean,
    lockEnabled: Boolean,
    biometricAvailable: Boolean,
    promptPassed: Boolean,
  ): Boolean {
    if (!requestedShowWhenLocked) return false
    if (initialShowWhenLocked) return true
    if (!needsPromptToEnable(lockEnabled, biometricAvailable)) return true
    return promptPassed
  }
}
