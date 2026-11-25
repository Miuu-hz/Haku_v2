package com.bbpillow.haku.platform.action

import android.annotation.SuppressLint
import android.content.Context

/**
 * Durable emergency-stop flag backed by SharedPreferences with synchronous [commit] so abrupt process death cannot
 * lose [com.bbpillow.haku.action.ActionGate.stopAll].
 */
class ActionStopPrefs(context: Context) {
  private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun isStopped(): Boolean = prefs.getBoolean(KEY_STOPPED, false)

  @SuppressLint("ApplySharedPref")
  fun setStopped(stopped: Boolean) {
    prefs.edit().putBoolean(KEY_STOPPED, stopped).commit()
  }

  private companion object {
    const val PREFS_NAME = "actions"
    const val KEY_STOPPED = "stopped"
  }
}
