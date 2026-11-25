package com.bbpillow.haku.health

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure rule-based daily readiness calculator against the user's own 14-day baseline.
 * Never guesses without sufficient baseline data and never emits medical/diagnosis language.
 */
object ReadinessCalculator {
  val FORBIDDEN_WORDS: Set<String> = setOf(
    "โรค",
    "ป่วย",
    "วินิจฉัย",
    "ผิดปกติ",
    "หัวใจเต้นผิดจังหวะ",
    "ซึมเศร้า",
  )

  private const val MIN_BASELINE_DAYS = 3
  private const val BASELINE_WINDOW_DAYS = 14
  private const val NEUTRAL_SCORE = 75.0

  private const val WEIGHT_SLEEP = 50.0
  private const val WEIGHT_RESTING_HR = 30.0
  private const val WEIGHT_STEPS = 5.0
  private const val WEIGHT_LOAD = 15.0

  private data class Component(
    val score: Double,
    val weight: Double,
    val priority: Double,
    val reason: String,
  )

  fun compute(
    today: DailyHealthRecord?,
    history14d: List<DailyHealthRecord>,
    load: YesterdayLoadInput?,
  ): ReadinessScoreOutput? {
    if (today == null) return null

    val prior14 = history14d
      .filter { it.day < today.day }
      .sortedBy { it.day }
      .takeLast(BASELINE_WINDOW_DAYS)

    val availableTypes = linkedSetOf<HealthDataType>()
    val components = mutableListOf<Component>()

    sleepComponent(today.sleepMinutes, prior14)?.let {
      availableTypes += HealthDataType.SLEEP
      components += it
    }
    restingHrComponent(today.restingHrBpm, prior14)?.let {
      availableTypes += HealthDataType.RESTING_HR
      components += it
    }
    stepsComponent(today.steps, prior14)?.let {
      availableTypes += HealthDataType.STEPS
      components += it
    }

    if (availableTypes.isEmpty()) return null

    load?.let { components += loadComponent(it) } // unknown (no confirmed home) is left out, never guessed

    val totalWeight = components.sumOf { it.weight }
    val score = (components.sumOf { it.score * it.weight } / totalWeight)
      .roundToInt()
      .coerceIn(0, 100)

    val reasons = components
      .sortedByDescending { it.priority }
      .map { it.reason }
      .filter { it.isNotBlank() }
      .ifEmpty { listOf("ความพร้อมคำนวณจากข้อมูลสุขภาพเทียบค่าเฉลี่ย 14 วัน") }

    return ReadinessScoreOutput(
      day = today.day,
      score = score,
      reasons = reasons,
      availableTypes = availableTypes,
    )
  }

  private fun sleepComponent(todayMinutes: Int?, prior14: List<DailyHealthRecord>): Component? {
    if (todayMinutes == null) return null
    val baseline = prior14.mapNotNull { it.sleepMinutes }
    if (baseline.size < MIN_BASELINE_DAYS) return null

    val meanMinutes = baseline.average()
    val diffMinutes = todayMinutes - meanMinutes
    val diffHours = diffMinutes / 60.0
    val subScore = if (diffHours < 0) {
      NEUTRAL_SCORE + diffHours * 20.0
    } else {
      NEUTRAL_SCORE + diffHours * 12.0
    }.coerceIn(0.0, 100.0)

    val absDiff = abs(diffMinutes).roundToInt()
    val reason = when {
      diffMinutes <= -20.0 -> "นอน ${formatHours(todayMinutes)} น้อยกว่าปกติ ${formatHours(absDiff)}"
      diffMinutes >= 20.0 -> "นอน ${formatHours(todayMinutes)} มากกว่าปกติ ${formatHours(absDiff)}"
      else -> "นอน ${formatHours(todayMinutes)} ใกล้เคียงปกติ (เฉลี่ย ${formatHours(meanMinutes.roundToInt())})"
    }

    return Component(
      score = subScore,
      weight = WEIGHT_SLEEP,
      priority = abs(diffHours) * 2.0 + 1.0,
      reason = reason,
    )
  }

  private fun restingHrComponent(todayBpm: Double?, prior14: List<DailyHealthRecord>): Component? {
    if (todayBpm == null) return null
    val baseline = prior14.mapNotNull { it.restingHrBpm }
    if (baseline.size < MIN_BASELINE_DAYS) return null

    val meanBpm = baseline.average()
    val diff = todayBpm - meanBpm
    val subScore = if (diff > 0) {
      NEUTRAL_SCORE - diff * 5.0
    } else {
      NEUTRAL_SCORE - diff * 3.0
    }.coerceIn(0.0, 100.0)

    val absDiff = abs(diff).roundToInt()
    val reason = when {
      diff >= 2.0 -> "ชีพจรขณะพัก ${todayBpm.roundToInt()} ครั้ง/นาที สูงกว่าปกติ $absDiff ครั้ง/นาที"
      diff <= -2.0 -> "ชีพจรขณะพัก ${todayBpm.roundToInt()} ครั้ง/นาที ต่ำกว่าปกติ $absDiff ครั้ง/นาที"
      else -> "ชีพจรขณะพัก ${todayBpm.roundToInt()} ครั้ง/นาที ใกล้เคียงค่าเฉลี่ย 14 วัน"
    }

    return Component(
      score = subScore,
      weight = WEIGHT_RESTING_HR,
      priority = abs(diff) * 0.4 + 0.5,
      reason = reason,
    )
  }

  private fun stepsComponent(todaySteps: Long?, prior14: List<DailyHealthRecord>): Component? {
    if (todaySteps == null) return null
    val baseline = prior14.mapNotNull { it.steps }
    if (baseline.size < MIN_BASELINE_DAYS) return null

    val meanSteps = baseline.average()
    val diff = todaySteps - meanSteps
    val ratio = if (meanSteps > 0.0) todaySteps / meanSteps else 1.0
    val subScore = when {
      ratio > 1.5 -> 60.0
      ratio < 0.4 -> 65.0
      else -> 78.0
    }

    val absDiff = abs(diff).roundToInt()
    val reason = when {
      ratio >= 1.35 && absDiff >= 1500 -> "เมื่อวานเดิน $todaySteps ก้าว มากกว่าปกติ $absDiff ก้าว"
      ratio <= 0.6 && absDiff >= 1500 -> "เมื่อวานเดิน $todaySteps ก้าว น้อยกว่าปกติ $absDiff ก้าว"
      else -> "เมื่อวานเดิน $todaySteps ก้าว ใกล้เคียงปกติ"
    }

    return Component(
      score = subScore,
      weight = WEIGHT_STEPS,
      priority = if (ratio >= 1.35 || ratio <= 0.6) 1.2 else 0.2,
      reason = reason,
    )
  }

  private fun loadComponent(load: YesterdayLoadInput): Component {
    val awayHours = load.awayFromHomeMinutes.coerceAtLeast(0) / 60.0
    val appts = load.appointmentCount.coerceAtLeast(0)
    val penalty = (awayHours * 4.5 + appts * 5.0).coerceAtLeast(0.0)
    val subScore = (82.0 - penalty).coerceIn(0.0, 100.0)

    val heavyAway = load.awayFromHomeMinutes >= 360
    val heavyAppts = appts >= 3
    val reason = when {
      heavyAway && appts > 0 ->
        "เมื่อวานอยู่นอกบ้าน ${formatHours(load.awayFromHomeMinutes)} และมีนัด $appts รายการ"
      heavyAway ->
        "เมื่อวานอยู่นอกบ้าน ${formatHours(load.awayFromHomeMinutes)}"
      heavyAppts ->
        "เมื่อวานมีนัด $appts รายการ"
      load.awayFromHomeMinutes == 0 && appts > 0 ->
        "เมื่อวานมีนัด $appts รายการ"
      load.awayFromHomeMinutes > 0 ->
        "เมื่อวานมีกิจกรรมนอกบ้าน ${formatHours(load.awayFromHomeMinutes)}"
      else ->
        "เมื่อวานพักอยู่บ้าน ไม่มีนัด"
    }

    return Component(
      score = subScore,
      weight = WEIGHT_LOAD,
      priority = if (heavyAway || heavyAppts) 1.8 else 0.1,
      reason = reason,
    )
  }

  private fun formatHours(minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    if (safe < 60) return "$safe นาที"
    val h = safe / 60
    val rem = safe % 60
    return when {
      rem == 0 -> "$h ชม."
      rem == 30 -> "$h.5 ชม."
      else -> "$h ชม. $rem นาที"
    }
  }
}
