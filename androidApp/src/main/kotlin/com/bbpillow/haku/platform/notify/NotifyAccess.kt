package com.bbpillow.haku.platform.notify

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat

/** Whether Haku may post at all, and to one channel (the user can mute either in system settings). */
object NotifyAccess {
  /** POST_NOTIFICATIONS, which only Android 13+ asks for. */
  fun granted(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

  fun canPost(context: Context, channelId: String): Boolean {
    val nm = NotificationManagerCompat.from(context)
    return granted(context) && nm.areNotificationsEnabled() && nm.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE
  }
}
