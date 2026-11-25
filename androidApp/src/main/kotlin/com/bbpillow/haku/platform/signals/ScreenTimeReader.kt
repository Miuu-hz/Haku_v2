package com.bbpillow.haku.platform.signals

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import com.bbpillow.haku.capture.ScreenTimeCategory
import com.bbpillow.haku.capture.ScreenTimeTotalRecord
import java.time.Instant
import java.time.ZoneId

/**
 * Reads category-only screen time from `UsageStatsManager` when special usage access is granted. Package names exist
 * only transiently in local RAM maps to look up `ApplicationInfo.category` and are never stored or logged.
 */
object ScreenTimeReader {
  fun hasAccess(context: Context): Boolean = runCatching {
    val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
    val mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    when (mode) {
      AppOpsManager.MODE_ALLOWED -> true
      AppOpsManager.MODE_DEFAULT ->
        context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
      else -> false
    }
  }.getOrDefault(false)

  fun readDayTotals(context: Context, dayStartUtcMs: Long, dayEndUtcMs: Long): List<ScreenTimeTotalRecord> {
    if (!hasAccess(context) || dayEndUtcMs <= dayStartUtcMs) return emptyList()
    val usm = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
    val usageEvents = usm.queryEvents(dayStartUtcMs, dayEndUtcMs) ?: return emptyList()

    val pm = context.packageManager
    val categoryCache = HashMap<String, ScreenTimeCategory>()
    val totals = HashMap<ScreenTimeCategory, Long>()
    val event = UsageEvents.Event()
    val windowEnd = minOf(System.currentTimeMillis(), dayEndUtcMs)

    fun categoryFor(pkg: String): ScreenTimeCategory =
      categoryCache.getOrPut(pkg) {
        runCatching { mapCategory(pm.getApplicationInfo(pkg, 0).category) }.getOrDefault(ScreenTimeCategory.OTHER)
      }

    // One app in front at a time, so split screen never counts a minute twice. A pause or stop of anything else is ignored:
    // Android sends STOPPED after PAUSED, and the next app's RESUMED in between.
    // ponytail: an app already in front at midnight counts from its next resume; that time is left out, never invented.
    var front: String? = null
    var since = dayStartUtcMs
    var lastActivity: String? = null
    fun close(endMs: Long) {
      val pkg = front ?: return
      front = null
      val duration = endMs.coerceIn(dayStartUtcMs, windowEnd) - since
      if (duration > 0L) categoryFor(pkg).let { totals[it] = (totals[it] ?: 0L) + duration }
    }

    while (usageEvents.hasNextEvent()) {
      usageEvents.getNextEvent(event)
      val pkg = event.packageName
      when (event.eventType) {
        UsageEvents.Event.ACTIVITY_RESUMED -> {
          if (!pkg.isNullOrEmpty() && pkg != front) {
            close(event.timeStamp)
            front = pkg
            since = event.timeStamp.coerceIn(dayStartUtcMs, windowEnd)
          }
          lastActivity = event.className
        }
        // a pause of an older screen of the same app must not close the one that just came to the front
        UsageEvents.Event.ACTIVITY_PAUSED -> if (pkg == front && event.className == lastActivity) close(event.timeStamp)
        UsageEvents.Event.SCREEN_NON_INTERACTIVE,
        UsageEvents.Event.DEVICE_SHUTDOWN,
        -> close(event.timeStamp)
      }
    }
    close(windowEnd)

    val day = Instant.ofEpochMilli(dayStartUtcMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    return totals.entries
      .filter { it.value > 0L }
      .map { ScreenTimeTotalRecord(day, it.key, it.value) }
      .sortedByDescending { it.durationMs }
  }

  private fun mapCategory(category: Int): ScreenTimeCategory = when (category) {
    ApplicationInfo.CATEGORY_SOCIAL -> ScreenTimeCategory.SOCIAL
    ApplicationInfo.CATEGORY_PRODUCTIVITY -> ScreenTimeCategory.WORK
    ApplicationInfo.CATEGORY_AUDIO,
    ApplicationInfo.CATEGORY_VIDEO,
    ApplicationInfo.CATEGORY_IMAGE,
    -> ScreenTimeCategory.MEDIA
    ApplicationInfo.CATEGORY_GAME -> ScreenTimeCategory.GAMES
    ApplicationInfo.CATEGORY_NEWS -> ScreenTimeCategory.NEWS
    ApplicationInfo.CATEGORY_MAPS -> ScreenTimeCategory.MAPS
    else -> ScreenTimeCategory.OTHER
  }
}
