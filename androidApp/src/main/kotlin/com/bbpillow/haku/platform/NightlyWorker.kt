package com.bbpillow.haku.platform

import com.bbpillow.haku.platform.signals.ScreenTimeReader
import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bbpillow.haku.BuildConfig
import com.bbpillow.haku.AppGraph
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.classifyPending
import com.bbpillow.haku.capture.CaptureQueryInput
import com.bbpillow.haku.capture.CaptureTypes
import com.bbpillow.haku.capture.PlaceNames
import com.bbpillow.haku.capture.PlaceRecognizer
import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.network.ConnectionPurpose
import com.bbpillow.haku.network.ConnectionRecord
import com.bbpillow.haku.memory.dream.DreamInput
import com.bbpillow.haku.platform.capture.CaptureController
import com.bbpillow.haku.platform.signals.CalendarReader
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.skill.ToolMemory
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.thinking.GenerateEvent
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.ModelConfig
import com.bbpillow.haku.thinking.summary.EveningSummarizer
import com.bbpillow.haku.thinking.summary.EveningSummaryInput
import com.bbpillow.haku.thinking.summary.NightlyPlan
import com.bbpillow.haku.thinking.summary.NightlyPlanInput
import com.bbpillow.haku.page.summary.LayeredSummaries
import com.bbpillow.haku.page.summary.PageSummarizer
import com.bbpillow.haku.page.summary.SummaryProject
import com.bbpillow.haku.page.summary.SummaryRun
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * P2.7 "runs while charging": composes the rule-based diary for yesterday and today, then embeds new diary lines for the
 * semantic tier (ชิ้น ค, only if the EmbeddingGemma file exists), then the evening summary with the downloaded model for
 * the days [NightlyPlan] picks, then Dream (no model) for local yesterday. Idempotent (diary ledger, summary stored once,
 * lines with a vector skipped). Each model is loaded only when needed and released after its step. Embedding comes
 * before the LLM: an EmbeddingEngine created while an LLM engine is open hangs the LLM (see LiteRtTextEmbedder).
 */
class NightlyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  private class Facts(val style: DiaryStyle, val lines: Map<String, List<String>>, val stored: Set<String>, val dreamed: Set<String>)

  override suspend fun doWork(): Result {
    val graph = (applicationContext as HakuApplication).graph
    val now = System.currentTimeMillis()
    val tz = graph.tzOffsetMinutes
    val days = NightlyPlan.candidateDays(now, tz)
    namePlaces(graph, now, tz)
    graph.tidyHealth(now)
    graph.purgeAttachments()
    graph.meetingRecorder.purgeExpiredPending()
    graph.recordSteps()
    val dayStart = (now + tz * 60_000L).floorDiv(86_400_000L) * 86_400_000L - tz * 60_000L
    val screen = ScreenTimeReader.readDayTotals(applicationContext, dayStart - 86_400_000L, dayStart) // empty without usage access
    if (screen.isNotEmpty()) graph.io { screenTime.replaceDay(screen.first().day, screen) }
    val facts = graph.io {
      val profile = profile.load()
      if (!NightlyPlan.shouldCompose(profile.onboarded)) return@io null
      // calendar-only capture has no wake-ups (no activity transitions): this run is when its calendar gets re-read
      if (CaptureController.isEnabled(applicationContext)) {
        runCatching { CaptureController.catchUp(applicationContext, now) }.onFailure { Log.e(TAG, "catch-up failed: ${it::class.simpleName}") }
      }
      days.forEach { compose(it) }
      Facts(profile.style, days.associateWith { d -> diary.readDay(d, tz).map { it.text } }, days.filter { summaries.find(it) != null }.toSet(), memory.listDreamDays().toSet())
    } ?: return Result.success().also { log("not onboarded, skipped") }

    // external storage can be unavailable: treat that as "no model", the diary and Dream still run
    val config = try {
      graph.modelConfig()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "model config unavailable: ${e::class.simpleName}")
      null
    }
    val plan = NightlyPlan.plan(NightlyPlanInput(true, config != null, now, tz, facts.lines.mapValues { it.value.size }, facts.stored, facts.dreamed))
    log("diary composed for $days; model=${config != null} summarize=${plan.summarizeDays}")
    // the notice promises 7 days, so this cannot wait for the chat tab to be opened again
    graph.io {
      chatHistory.purge(System.currentTimeMillis())
      toolMemory.deleteFetchedBefore(System.currentTimeMillis() - ToolMemory.KEEP_RAW_MS)
      pendingOffers.deleteExpired(System.currentTimeMillis())
      tasks.deleteDoneBefore(System.currentTimeMillis() - TaskRules.KEEP_DONE_MS)
      eventMarks.deleteOlderThan(System.currentTimeMillis() - KEEP_EVENT_MARKS_MS)
      notificationCues.purgeExpired(System.currentTimeMillis())
      importantMails.purgeExpired(System.currentTimeMillis())
    }
    embed(graph) // before summarize: the embedder must open before (or after) the LLM, never while it is open
    if (config != null && plan.summarizeDays.isNotEmpty()) summarize(graph, config, plan.summarizeDays, facts)
    summarizePages(graph, config)
    classifyMails(graph, config)
    dream(graph, plan.dreamDay)
    HakuWidget.update(applicationContext) // P3.5: the new diary/summary shows on the widget
    return Result.success()
  }

  /**
   * M3 layered summaries: marks stale/pending summaries (no model needed), then writes at most [MAX_PAGE_SUMMARIES] page
   * summaries with E2B. Own model load, after the diary summary released its model. Each page is re-read right before its
   * summary is written; touched pages are reindexed. Never fails the job.
   */
  private suspend fun summarizePages(graph: AppGraph, config: ModelConfig?) {
    try {
      val layered = graph.io { LayeredSummaries(pages) }
      // M4: agent folders that point at categories are projects; each gets a summary page kept current like a category's
      val projects = graph.io { SummaryProject.of(agents.all(), pages.categories()) }
      val plan = graph.io { layered.plan(projects) }
      if (plan.isEmpty) return
      val model = LiteRtLocalModel()
      try {
        val summarizer = if (plan.summarize.isNotEmpty() && config != null) {
          LocalModelClient(model).also { it.load(config) }.let(::PageSummarizer)
        } else null
        val report = withContext(CaptureController.dispatcher) {
          val run = SummaryRun(layered, summarizer) { projects }.run(MAX_PAGE_SUMMARIES, System::currentTimeMillis) { UUID.randomUUID().toString() }
          run.also { r -> r.touchedPageIds.forEach { graph.onCaptureThread().pageIndexer.reindex(it) } }
        }
        log("page summaries written=${report.written} proposed=${report.proposed} rejected=${report.rejected} changed=${report.changedMeanwhile}")
      } finally {
        model.unload()
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "page summaries failed: ${e::class.simpleName}")
    }
  }

  /** Classifies pending non-NEWS mails with one Gemma load; never fails the nightly job. */
  private suspend fun classifyMails(graph: AppGraph, config: ModelConfig?) {
    if (config == null) return
    try {
      if (graph.io { importantMails.unclassified(1).isEmpty() }) return
      val model = LiteRtLocalModel()
      try {
        val client = LocalModelClient(model)
        client.load(config)
        classifyPending(graph) { prompt ->
          client.generate(GenerateInput(prompt))
            .filterIsInstance<GenerateEvent.Finished>()
            .first()
            .output
            .text
        }
      } finally {
        withContext(NonCancellable) { runCatching { model.unload() } }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "mail classify failed: ${e::class.simpleName}")
    }
  }

  private suspend fun summarize(graph: AppGraph, config: ModelConfig, summarizeDays: List<String>, facts: Facts) {
    val model = LiteRtLocalModel()
    try {
      val client = LocalModelClient(model)
      client.load(config)
      val summarizer = EveningSummarizer(client, graph.io { summaries })
      for (day in summarizeDays) {
        // store reads/writes on the DB thread; the model itself runs on Default and only suspends this one
        val out = withContext(CaptureController.dispatcher) {
          // the model load was slow: re-read now, a delete/forget since the first read must not be summarized
          val data = graph.onCaptureThread()
          val fresh = data.diary.readDay(day, graph.tzOffsetMinutes).map { it.text }
          if (fresh.isEmpty() || fresh != facts.lines[day]) return@withContext null
          summarizer.summarize(EveningSummaryInput(day, fresh, facts.style)).also {
            // lines deleted while the model was generating: drop what was just stored
            if (data.diary.readDay(day, graph.tzOffsetMinutes).map { l -> l.text } != fresh) data.summaries.delete(day)
          }
        }
        if (out == null) log("summary $day skipped: lines changed") else log("summary $day source=${out.source} rejected=${out.rejectedReasons} metrics=${out.metrics}")
      }
    } catch (e: CancellationException) {
      throw e // constraints lost (unplugged): WorkManager runs it again next window
    } catch (e: Exception) {
      // the diary is already written; the summary falls back to the template on Home until a later run succeeds
      Log.e(TAG, "nightly summary failed: ${e::class.simpleName}")
    } finally {
      model.unload()
    }
  }

  /**
   * Haku's own names for places the user has not named: calendar first (overlap with non-all-day events), then reverse
   * geocode, else "สถานที่ A", then re-words the diary lines written while they were anonymous. A place already named
   * by geocoder may be upgraded to a calendar name. Never downgrades calendar -> geocoder.
   * ponytail: at most [MAX_LOOKUPS] geocode lookups a run, [LOOKUP_GAP_MS] apart.
   */
  private suspend fun namePlaces(graph: AppGraph, now: Long, tz: Int) {
    try {
      val initial = graph.io {
        if (!NightlyPlan.shouldCompose(profile.load().onboarded)) null
        else {
          val before = places.list()
          val unconfirmed = before.filter { !it.confirmed }
          val dwellEvents = events.query(CaptureQueryInput(0, now + 86_400_000L, setOf(CaptureTypes.DWELL_START, CaptureTypes.DWELL_END)))
          val dwells = PlaceRecognizer.pairDwells(dwellEvents)
          val stops = PlaceRecognizer.mergeStops(dwells)
          val (_, visits) = PlaceRecognizer.assignPlaces(stops, before)
          Triple(before, unconfirmed, visits)
        }
      } ?: return

      val (before, unconfirmed, visits) = initial
      if (unconfirmed.isEmpty()) return

      // Step 1: Calendar-derived place names (overlap >= 50% or >= 30 min)
      val calendarUpdated = if (visits.isNotEmpty() && CaptureController.isEnabled(applicationContext)) {
        val minStart = maxOf(visits.minOf { it.startUtcMs }, now - 60 * 86_400_000L)
        val maxEnd = visits.maxOf { it.endUtcMs }
        val calendarEvents = CalendarReader.read(applicationContext, minStart, maxEnd + 86_400_000L)
        if (calendarEvents.isEmpty()) 0 else {
          val candidates = buildMap {
            for (p in unconfirmed) {
              val stays = visits.filter { it.placeId == p.id }.map { it.startUtcMs to it.endUtcMs }
              PlaceNames.calendarCandidate(stays, calendarEvents)?.let { put(p.id, it) }
            }
          }
          val unconfirmedIds = unconfirmed.map { it.id }.toSet()
          val hit = calendarEvents.count { e -> visits.any { it.placeId in unconfirmedIds && PlaceNames.overlaps(it.startUtcMs, it.endUtcMs, e) } }
          log("calendar visits=${visits.size} events=${calendarEvents.size} overlapUnconfirmed=$hit candidates=${candidates.size}")
          if (candidates.isEmpty()) 0 else {
            graph.io {
              PlaceNames.assignCalendar(places.list(), candidates).count { (id, name) -> places.setAutoName(id, name, replace = true) }
            }
          }
        }
      } else 0

      // Step 2: Geocoder for remaining places with autoName == null
      val pending = graph.io {
        places.list().filter { !it.confirmed && it.autoName == null }.take(MAX_LOOKUPS)
      }

      val found = LinkedHashMap<String, String?>()
      val tried = mutableListOf<ConnectionRecord>()
      if (pending.isNotEmpty()) {
        val present = PlaceGeocoder.isPresent()
        for (p in pending) {
          if (!present) { found[p.id] = null; continue }
          try {
            found[p.id] = PlaceGeocoder.lookup(applicationContext, p.lat, p.lon)?.let(PlaceNames::label)
            tried += geocodeRecord(now, "สำเร็จ")
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            tried += geocodeRecord(now, "ไม่สำเร็จ")
          }
          delay(LOOKUP_GAP_MS)
        }
      }

      val geocoded = found.values.count { it != null }
      val (geocoderStored, reworded) = graph.io {
        tried.forEach(connections::add)
        val currentPlaces = places.list()
        val assigned = PlaceNames.assign(currentPlaces, found)
        val stored = assigned.count { (id, name) -> places.setAutoName(id, name) }
        val totalChanged = calendarUpdated + stored
        val reworded = if (totalChanged > 0) diary.relabel(before, tz, profile.load().style) else 0
        stored to reworded
      }
      log("places calendar=$calendarUpdated geocoder=$geocoderStored geocoded=$geocoded fallback=${found.size - geocoded} failed=${pending.size - found.size} reworded=$reworded")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "place naming failed: ${e::class.simpleName}")
    }
  }

  private fun geocodeRecord(at: Long, result: String) =
    ConnectionRecord(at, GEOCODER_HOST, "/", ConnectionPurpose.PLACE_NAME, null, null, result)

  /**
   * P1.8 after diary and summary: memory consolidation for [day] (local yesterday, used as the Dream day, see
   * NightlyPlan.plan). Idempotent (engine returns the stored report). Never fails the job: the diary is already safe.
   */
  private suspend fun dream(graph: AppGraph, day: String?) {
    if (day == null) return
    try {
      val out = withContext(CaptureController.dispatcher) { graph.onCaptureThread().dreamEngine().dream(DreamInput(day)) }
      log("dream $day alreadyRan=${out.alreadyRan} tidied=${out.tidied.size} promoted=${out.promoted.size} held=${out.heldBack.size}")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "nightly dream failed: ${e::class.simpleName}")
    }
  }

  /** Vectors for lines and page chunks written since the last run (cap per run); releases the engine unless the chat is warm. */
  private suspend fun embed(graph: AppGraph) {
    try {
      log("vectors ${graph.indexVectors() ?: "skipped: no embedding model"}")
      val chunksOut = graph.indexPageChunkVectors()
      if (chunksOut != null) {
        log("page chunks embedded=${chunksOut.indexed} pruned=${chunksOut.pruned} pending=${chunksOut.pending}")
      } else {
        log("page chunks skipped: no embedding model")
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "nightly embedding failed: ${e::class.simpleName}")
    }
  }

  private fun log(msg: String) {
    if (BuildConfig.DEBUG) Log.i(TAG, msg) // days and summary sources are personal; never in release logs
  }

  companion object {
    const val TAG = "HakuNightly"
    private const val NAME = "haku-nightly"
    private const val REPEAT_HOURS = 3L
    private const val MAX_LOOKUPS = 30
    /** Page summaries E2B writes per night; the rest wait for the next run. */
    private const val MAX_PAGE_SUMMARIES = 20
    private const val LOOKUP_GAP_MS = 300L
    private const val GEOCODER_HOST = "Google (Android Geocoder)"
    /** Calendar "done" ticks older than this are dropped by the nightly purge (matches EventMarkStore's 30-day promise). */
    private const val KEEP_EVENT_MARKS_MS = 30L * 86_400_000L

    /**
     * After onboarding and on every main-screen start. UPDATE keeps the period's timing but swaps in these constraints,
     * so a phone that got the old device-idle request is fixed on its next app start. Survives reboots via WorkManager.
     * No device-idle: a phone kept awake on its charger never goes idle, so the job never ran. Charging stays required:
     * the run loads the LLM and EmbeddingGemma, fine on the charger even with the screen on (the capture thread is shared,
     * so a screen read can wait behind one compose; the model runs off it).
     */
    fun schedule(context: Context) {
      val constraints = Constraints.Builder()
        .setRequiresCharging(true)
        .setRequiresBatteryNotLow(true)
        .build()
      // ponytail: every 3 h so a night of charging gets a run after 21:00; NightlyPlan keeps repeats cheap (no model load)
      val request = PeriodicWorkRequestBuilder<NightlyWorker>(REPEAT_HOURS, TimeUnit.HOURS).setConstraints(constraints).build()
      WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Test hook (debug receiver): one run now, no constraints. */
    fun runNow(context: Context) {
      WorkManager.getInstance(context).enqueueUniqueWork("$NAME-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<NightlyWorker>().build())
    }
  }
}
