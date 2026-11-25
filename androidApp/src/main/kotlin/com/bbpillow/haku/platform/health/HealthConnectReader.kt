package com.bbpillow.haku.platform.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.bbpillow.haku.health.DailyHealthRecord
import com.bbpillow.haku.health.HealthDataType
import com.bbpillow.haku.health.SleepSpan
import com.bbpillow.haku.health.SleepSpans
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException

/**
 * Read-only Health Connect adapter. Reads only explicitly consented and system-granted types,
 * aggregated per local day. Never logs health values.
 */
class HealthConnectReader(context: Context) {
  private val appContext = context.applicationContext

  fun isAvailable(): Boolean = runCatching {
    HealthConnectClient.getSdkStatus(appContext) == HealthConnectClient.SDK_AVAILABLE
  }.getOrDefault(false)

  fun permissionsFor(types: Set<HealthDataType>): Set<String> = types.mapTo(linkedSetOf(), ::permissionFor)

  /** Types the system still allows, or null when that cannot be read now. */
  suspend fun grantedTypes(): Set<HealthDataType>? = try {
    if (!isAvailable()) null
    else HealthConnectClient.getOrCreate(appContext).permissionController.getGrantedPermissions().let { g -> HealthDataType.entries.filterTo(linkedSetOf()) { permissionFor(it) in g } }
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    null
  }

  suspend fun readDays(
    types: Set<HealthDataType>,
    fromDay: String,
    toDay: String,
    tzOffsetMinutes: Int,
  ): List<DailyHealthRecord> {
    if (types.isEmpty() || !isAvailable()) return emptyList()
    val fromDate = runCatching { LocalDate.parse(fromDay) }.getOrNull() ?: return emptyList()
    val toDate = runCatching { LocalDate.parse(toDay) }.getOrNull() ?: return emptyList()
    if (fromDate.isAfter(toDate)) return emptyList()

    val client = runCatching { HealthConnectClient.getOrCreate(appContext) }.getOrNull() ?: return emptyList()
    val granted = try {
      client.permissionController.getGrantedPermissions()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      return emptyList()
    }

    val activeTypes = types.filterTo(linkedSetOf()) { permissionFor(it) in granted }
    if (activeTypes.isEmpty()) return emptyList()

    val offset = ZoneOffset.ofTotalSeconds(tzOffsetMinutes * 60)
    val sleepByDay = if (HealthDataType.SLEEP in activeTypes) {
      readSleepByDay(client, fromDate, toDate, offset)
    } else {
      emptyMap()
    }
    val stepsByDay = if (HealthDataType.STEPS in activeTypes) {
      readStepsByDay(client, fromDate, toDate, offset)
    } else {
      emptyMap()
    }
    val hrByDay = if (HealthDataType.RESTING_HR in activeTypes) {
      readRestingHrByDay(client, fromDate, toDate, offset)
    } else {
      emptyMap()
    }

    return buildList {
      var date = fromDate
      while (!date.isAfter(toDate)) {
        val sleep = sleepByDay[date]
        val steps = stepsByDay[date]
        val hr = hrByDay[date]
        if (sleep != null || steps != null || hr != null) {
          add(
            DailyHealthRecord(
              day = date.toString(),
              sleepMinutes = sleep,
              steps = steps,
              restingHrBpm = hr,
            ),
          )
        }
        date = date.plusDays(1)
      }
    }
  }

  private suspend fun readSleepByDay(
    client: HealthConnectClient,
    fromDate: LocalDate,
    toDate: LocalDate,
    offset: ZoneOffset,
  ): Map<LocalDate, Int> {
    // Include sessions that began the evening before `fromDate` and woke up on `fromDate`.
    val start = fromDate.minusDays(1).atStartOfDay(offset).toInstant()
    val end = toDate.plusDays(1).atStartOfDay(offset).toInstant()
    val spans = linkedMapOf<LocalDate, MutableList<SleepSpan>>()
    var pageToken: String? = null
    do {
      val response = try {
        client.readRecords(
          ReadRecordsRequest(
            recordType = SleepSessionRecord::class,
            timeRangeFilter = TimeRangeFilter.between(start, end),
            pageToken = pageToken,
          ),
        )
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        return emptyMap()
      }
      for (session in response.records) {
        val wakeDay = session.endTime.atOffset(offset).toLocalDate()
        if (wakeDay.isBefore(fromDate) || wakeDay.isAfter(toDate)) continue
        spans.getOrPut(wakeDay) { mutableListOf() } += sleepSpans(session)
      }
      pageToken = response.pageToken
    } while (pageToken != null)

    // two sources may hold the same night: their overlap counts once
    return spans.mapValues { SleepSpans.minutes(it.value) }.filterValues { it > 0 }
  }

  private fun sleepSpans(session: SleepSessionRecord): List<SleepSpan> =
    if (session.stages.isEmpty()) {
      listOf(SleepSpan(session.startTime.toEpochMilli(), session.endTime.toEpochMilli()))
    } else {
      session.stages.filterNot { it.stage in NOT_ASLEEP }.map { SleepSpan(it.startTime.toEpochMilli(), it.endTime.toEpochMilli()) }
    }

  private suspend fun readStepsByDay(
    client: HealthConnectClient,
    fromDate: LocalDate,
    toDate: LocalDate,
    offset: ZoneOffset,
  ): Map<LocalDate, Long> {
    val result = linkedMapOf<LocalDate, Long>()
    var date = fromDate
    while (!date.isAfter(toDate)) {
      val dayStart = date.atStartOfDay(offset).toInstant()
      val dayEnd = date.plusDays(1).atStartOfDay(offset).toInstant()
      val count = try {
        client.aggregate(
          AggregateRequest(
            metrics = setOf(StepsRecord.COUNT_TOTAL),
            timeRangeFilter = TimeRangeFilter.between(dayStart, dayEnd),
          ),
        )[StepsRecord.COUNT_TOTAL]
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
      if (count != null) result[date] = count
      date = date.plusDays(1)
    }
    return result
  }

  private suspend fun readRestingHrByDay(
    client: HealthConnectClient,
    fromDate: LocalDate,
    toDate: LocalDate,
    offset: ZoneOffset,
  ): Map<LocalDate, Double> {
    val start = fromDate.atStartOfDay(offset).toInstant()
    val end = toDate.plusDays(1).atStartOfDay(offset).toInstant()
    val samples = linkedMapOf<LocalDate, MutableList<Long>>()
    var pageToken: String? = null
    do {
      val response = try {
        client.readRecords(
          ReadRecordsRequest(
            recordType = RestingHeartRateRecord::class,
            timeRangeFilter = TimeRangeFilter.between(start, end),
            pageToken = pageToken,
          ),
        )
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        return emptyMap()
      }
      for (record in response.records) {
        val day = record.time.atOffset(offset).toLocalDate()
        if (!day.isBefore(fromDate) && !day.isAfter(toDate)) {
          samples.getOrPut(day) { mutableListOf() }.add(record.beatsPerMinute)
        }
      }
      pageToken = response.pageToken
    } while (pageToken != null)

    return samples.mapValues { (_, bpms) -> bpms.average() }
  }

  private fun permissionFor(type: HealthDataType): String = when (type) {
    HealthDataType.SLEEP -> HealthPermission.getReadPermission(SleepSessionRecord::class)
    HealthDataType.STEPS -> HealthPermission.getReadPermission(StepsRecord::class)
    HealthDataType.RESTING_HR -> HealthPermission.getReadPermission(RestingHeartRateRecord::class)
  }

  private companion object {
    val NOT_ASLEEP = setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED)
  }
}
