package com.bbpillow.haku.platform.backup

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Process
import com.bbpillow.haku.MainActivity
import kotlin.system.exitProcess

/**
 * ProcessPhoenix-style safe restart across a separate `:phoenix` process so the main process exits
 * completely and relaunches cleanly before `HakuApplication.onCreate()` applies any pending restore.
 */
object AppRestarter {
  internal const val EXTRA_MAIN_PID = "haku_restart_main_pid"

  fun restart(activity: Activity) {
    val intent = Intent(activity, RestartActivity::class.java).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
      putExtra(EXTRA_MAIN_PID, Process.myPid())
    }
    activity.startActivity(intent)
  }
}

class RestartActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val mainPid = intent.getIntExtra(AppRestarter.EXTRA_MAIN_PID, -1)
    if (mainPid > 0 && mainPid != Process.myPid()) {
      Process.killProcess(mainPid)
    }
    startActivity(Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java)))
    finish()
    exitProcess(0)
  }
}
