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
    val activeStarts = HashMap<String, Long>()
    val totals = HashMap<ScreenTimeCategory, Long>()
    val event = UsageEvents.Event()
    val windowEnd = minOf(System.currentTimeMillis(), dayEndUtcMs)

    fun categoryFor(pkg: String): ScreenTimeCategory =
      categoryCache.getOrPut(pkg) {
        runCatching { mapCategory(pm.getApplicationInfo(pkg, 0).category) }.getOrDefault(ScreenTimeCategory.OTHER)
      }

    fun closeSession(pkg: String, endMs: Long) {
      val startMs = activeStarts.remove(pkg) ?: dayStartUtcMs
      val clampedEnd = endMs.coerceIn(dayStartUtcMs, windowEnd)
      val clampedStart = startMs.coerceAtLeast(dayStartUtcMs)
      val duration = clampedEnd - clampedStart
      if (duration > 0L) {
        val category = categoryFor(pkg)
        totals[category] = (totals[category] ?: 0L) + duration
      }
    }

    while (usageEvents.hasNextEvent()) {
      usageEvents.getNextEvent(event)
      val pkg = event.packageName
      when (event.eventType) {
        UsageEvents.Event.ACTIVITY_RESUMED -> {
          if (!pkg.isNullOrEmpty() && pkg !in activeStarts) {
            activeStarts[pkg] = event.timeStamp.coerceAtLeast(dayStartUtcMs)
          }
        }
        UsageEvents.Event.ACTIVITY_PAUSED,
        UsageEvents.Event.ACTIVITY_STOPPED,
        -> {
          if (!pkg.isNullOrEmpty()) closeSession(pkg, event.timeStamp)
        }
        UsageEvents.Event.SCREEN_NON_INTERACTIVE,
        UsageEvents.Event.DEVICE_SHUTDOWN,
        -> {
          activeStarts.keys.toList().forEach { openPkg -> closeSession(openPkg, event.timeStamp) }
        }
      }
    }
    activeStarts.keys.toList().forEach { openPkg -> closeSession(openPkg, windowEnd) }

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
