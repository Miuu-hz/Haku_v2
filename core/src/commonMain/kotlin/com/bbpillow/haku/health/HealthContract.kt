package com.bbpillow.haku.health

/** Health Connect metric types guarded by per-type PDPA s.26 consent (all off by default). */
enum class HealthDataType {
  SLEEP,
  STEPS,
  RESTING_HR,
}

/** One local day (`yyyy-MM-dd`) of aggregated, non-diagnostic health metrics. */
data class DailyHealthRecord(
  val day: String,
  val sleepMinutes: Int? = null,
  val steps: Long? = null,
  val restingHrBpm: Double? = null,
)

/** Yesterday's contextual load from Haku's own stays and calendar (no Health Connect data). */
data class YesterdayLoadInput(
  val awayFromHomeMinutes: Int = 0,
  val appointmentCount: Int = 0,
)

/** Rule-based 0..100 readiness score with concrete Thai reasons; null when baseline is insufficient. */
data class ReadinessScoreOutput(
  val day: String,
  val score: Int,
  val reasons: List<String>,
  val availableTypes: Set<HealthDataType>,
)

/** Storage boundary for PDPA s.26 health consents and daily aggregated records. */
interface HealthRepository {
  fun consent(): Set<HealthDataType>
  fun setConsent(type: HealthDataType, granted: Boolean)
  fun upsert(record: DailyHealthRecord)
  fun range(fromDay: String, toDay: String): List<DailyHealthRecord>
  /** Retention: drops every day before [day]. */
  fun prune(day: String)
  fun clear()
}
