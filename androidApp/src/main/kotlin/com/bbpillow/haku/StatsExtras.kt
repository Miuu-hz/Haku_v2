package com.bbpillow.haku

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.CaptureTypes
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.capture.ScreenTimeCategory
import com.bbpillow.haku.capture.TripAnalyzer
import com.bbpillow.haku.capture.appointmentsOfDay
import com.bbpillow.haku.capture.PlaceRecognitionInput
import com.bbpillow.haku.capture.PlaceRecognizer
import com.bbpillow.haku.capture.diary.DiaryTemplates
import com.bbpillow.haku.health.DailyHealthRecord
import com.bbpillow.haku.health.HealthDataType
import com.bbpillow.haku.health.ReadinessCalculator
import com.bbpillow.haku.health.ReadinessScoreOutput
import com.bbpillow.haku.health.YesterdayLoadInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.health.HealthConsentScreen
import com.bbpillow.haku.surface.health.ReadinessCard
import com.bbpillow.haku.surface.theme.HakuColors
import kotlinx.coroutines.launch

private const val DAY_MS = 86_400_000L
private const val MIN_MS = 60_000L
private const val ROUTE_DAYS = 28
private const val MAX_ROUTES = 3

internal class StatsExtrasState(val readiness: ReadinessScoreOutput?, val week: List<Pair<String, Int?>>, val lines: List<String>)

/** P2.4/P2.5/P2.9 beside the period statistics: steps, usual routes, screen time by category, readiness. DB thread. */
internal suspend fun loadStatsExtras(graph: AppGraph): StatsExtrasState? {
  graph.recordSteps()
  graph.syncHealth()
  val now = System.currentTimeMillis()
  return graph.safeIo {
    val today = graph.today(now)
    val days = (6 downTo 0).map { graph.today(now - it * DAY_MS) }
    val scores = days.map { it to readinessOf(graph, it) }
    val lines = buildList {
      dailySteps.forDay(today).takeIf { it > 0 }?.let { add("ก้าววันนี้ราว $it ก้าว (นับเมื่อ Haku ตื่น)") }
      addAll(routeLines(graph, now))
      screenTime.forDay(graph.today(now - DAY_MS)).takeIf { l -> l.any { it.durationMs >= MIN_MS } }?.let { totals ->
        add("หน้าจอเมื่อวาน: " + totals.filter { it.durationMs >= MIN_MS }.joinToString(" · ") { "${it.category.thai()} ${it.durationMs / MIN_MS} นาที" })
      }
    }
    StatsExtrasState(scores.last().second, scores.map { (d, s) -> d to s?.score }, lines)
  }
}

private fun AppGraph.Data.routeLines(graph: AppGraph, now: Long): List<String> {
  val events = events.query(CaptureQueryInput(now - ROUTE_DAYS * DAY_MS, now + 1))
  val known = places.list()
  val seen = PlaceRecognizer.recognize(PlaceRecognitionInput(PlaceRecognizer.pairDwells(events), known, graph.tzOffsetMinutes))
  val trips = TripAnalyzer.trips(seen.visits, seen.places, events.filter { it.source.let { s -> s is com.bbpillow.haku.capture.CaptureSource.ActivityTransition } })
  val byId = seen.places.associateBy { it.id }
  return TripAnalyzer.repeatedRoutes(trips).take(MAX_ROUTES).map { r ->
    val km = (r.distanceMeters / 100).toLong() / 10.0
    "เส้นทางประจำ: ${byId[r.fromPlaceId].shown()} → ${byId[r.toPlaceId].shown()} ${r.count} ครั้งใน $ROUTE_DAYS วัน ราว ${r.medianDurationMs / MIN_MS} นาที · $km กม. (เส้นตรง)"
  }
}

/** Same rule as the diary: the confirmed name, else Haku's own name, else unknown. */
private fun PlaceRecord?.shown(): String = this?.label ?: this?.autoName ?: DiaryTemplates.UNKNOWN_PLACE

/**
 * The day's steps are still being walked in the morning, so yesterday's count stands in for them. The load is left out
 * unless a home is confirmed: without one Haku cannot say the user was away.
 */
private fun AppGraph.Data.readinessOf(graph: AppGraph, day: String): ReadinessScoreOutput? {
  if (health.consent().isEmpty()) return null
  val start = requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z"))
  fun dayBefore(n: Int) = MemoryFormat.dayOf(start - n * DAY_MS)
  val history = health.range(dayBefore(15), dayBefore(1))
  val yesterday = dayBefore(1)
  val today = health.range(day, day).firstOrNull() ?: DailyHealthRecord(day)
  val record = today.copy(steps = history.firstOrNull { it.day == yesterday }?.steps)
  if (record.sleepMinutes == null && record.steps == null && record.restingHrBpm == null) return null
  // steps compare yesterday with the days before it; sleep and pulse compare today with all of them
  val baseline = history.map { if (it.day == yesterday) it.copy(steps = null) else it }
  return ReadinessCalculator.compute(record, baseline, loadOf(graph, yesterday, start - DAY_MS - graph.tzOffsetMinutes * MIN_MS))
}

private fun AppGraph.Data.loadOf(graph: AppGraph, day: String, startUtcMs: Long): YesterdayLoadInput? {
  val homes = places.list().filter { it.confirmed && it.category == PlaceCategory.HOME }.map { it.id }.toSet()
  if (homes.isEmpty()) return null
  val seen = diary.placesOfDay(day, graph.tzOffsetMinutes)
  if (seen.visits.isEmpty()) return null // nothing captured is not a day at home
  val away = seen.visits.filter { it.placeId !in homes }
    .sumOf { (minOf(it.endUtcMs, startUtcMs + DAY_MS) - maxOf(it.startUtcMs, startUtcMs)).coerceAtLeast(0) }
  return YesterdayLoadInput((away / MIN_MS).toInt(), events.appointmentsOfDay(startUtcMs).size)
}

private fun ScreenTimeCategory.thai(): String = when (this) {
  ScreenTimeCategory.SOCIAL -> "โซเชียล"
  ScreenTimeCategory.WORK -> "งาน"
  ScreenTimeCategory.MEDIA -> "สื่อ"
  ScreenTimeCategory.GAMES -> "เกม"
  ScreenTimeCategory.NEWS -> "ข่าว"
  ScreenTimeCategory.MAPS -> "แผนที่"
  ScreenTimeCategory.OTHER -> "อื่น ๆ"
}

@Composable
internal fun StatsExtras(state: StatsExtrasState, onOpenConsent: () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    ReadinessCard(state.readiness, state.week, onOpenConsent)
    if (state.lines.isNotEmpty()) {
      SurfaceCard(Modifier.fillMaxWidth()) {
        SectionHeader("การเดินทางและการใช้เครื่อง")
        state.lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body) }
      }
    }
  }
}

/** PDPA s.26: one switch per type, all off; Health Connect then asks for that one type. Switching off deletes what was read. */
@Composable
internal fun HealthHost(graph: AppGraph, contentPadding: PaddingValues, onBack: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var consented by remember { mutableStateOf<Set<HealthDataType>>(emptySet()) }
  var asking by remember { mutableStateOf<HealthDataType?>(null) }
  suspend fun set(type: HealthDataType, on: Boolean) {
    graph.safeIo {
      setHealthConsent(type, on)
      health.consent()
    }?.let { consented = it }
  }
  LaunchedEffect(Unit) { graph.safeIo { health.consent() }?.let { consented = it } }
  val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
    val type = asking ?: return@rememberLauncherForActivityResult
    asking = null
    if (granted.containsAll(graph.healthReader.permissionsFor(setOf(type)))) {
      scope.launch { set(type, true); graph.syncHealth() }
    } else {
      Toast.makeText(context, "ยังไม่ได้อนุญาตใน Health Connect", Toast.LENGTH_SHORT).show()
    }
  }
  HealthConsentScreen(
    consented = consented,
    available = graph.healthReader.isAvailable(),
    onToggle = { type, on ->
      if (on) {
        asking = type
        ask.launch(graph.healthReader.permissionsFor(setOf(type)))
      } else {
        scope.launch { set(type, false) }
      }
    },
    onBack = onBack,
    contentPadding = contentPadding,
  )
}
