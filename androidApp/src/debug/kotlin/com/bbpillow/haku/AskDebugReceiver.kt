package com.bbpillow.haku

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.util.Log
import com.bbpillow.haku.agent.AgentFormat
import com.bbpillow.haku.agent.AgentMemory
import com.bbpillow.haku.page.NotesFallback
import com.bbpillow.haku.platform.LiteRtLocalModel
import com.bbpillow.haku.surface.chat.ChatAnswerOutput
import com.bbpillow.haku.surface.chat.ChatAnswerSource
import com.bbpillow.haku.surface.chat.ChatMode
import com.bbpillow.haku.surface.chat.ChatPresenter
import com.bbpillow.haku.surface.chat.ChatQuestionInput
import com.bbpillow.haku.surface.chat.ChatSessionState
import com.bbpillow.haku.thinking.GenerateEvent
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.GenerateMetrics
import com.bbpillow.haku.thinking.LocalModel
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.ModelBackend
import com.bbpillow.haku.thinking.ModelConfig
import com.bbpillow.haku.thinking.context.RetrievalTier
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Debug-only receiver that exercises the Chat tab's exact `askHaku` pipeline over adb and logs one JSON line per
 * question to logcat tag `HakuAsk`:
 * `adb shell am broadcast -n com.bbpillow.haku/.AskDebugReceiver -a com.bbpillow.haku.debug.ASK --es q "<question>" [--es id "<tag>"] [--ez warm true]`
 * `adb shell am broadcast -n com.bbpillow.haku/.AskDebugReceiver -a com.bbpillow.haku.debug.ASK_UNLOAD`
 * ASK_FULL `--es scope "ธุรกิจ/บริหาร;ชีวิต"` asks as the "ถามจากหมวด" chips do (category paths from the top, `;` between).
 * ASK_FULL `--es instructions "ตอบเป็นข้อ ๆ"` = an agent folder's standing prompt (P3.9), as the folder switcher passes it.
 * ASK_FULL `--ez no_diary true` = a folder without diary:read ("งานของคุณ").
 * `-a com.bbpillow.haku.debug.WARM` warms the chat's models as opening the chat tab does (AppGraph.warmth, 60 s idle).
 */
class AskDebugReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val app = context.applicationContext as HakuApplication
    // No goAsync: model loads and indexing outlive the 60 s broadcast limit (ANR kill); a DebugJob keeps the process unfrozen.
    when (intent.action) {
      ACTION_UNLOAD -> DebugJob.start(context) {
        try {
          mutex.withLock { unloadWarm() }
        } catch (t: Throwable) {
          Log.e(TAG, "unload failed", t)
      }
      }
      ACTION_ASK -> {
        val question = intent.getStringExtra("q").orEmpty()
        val id = intent.getStringExtra("id") ?: System.currentTimeMillis().toString()
        val warm = intent.getBooleanExtra("warm", false)
        val semantic = intent.getBooleanExtra("semantic", false)
        DebugJob.start(context) {
          try {
            mutex.withLock { runAsk(app, id, question, warm, semantic) }
          } catch (t: Throwable) {
            Log.e(TAG, "ask failed", t)
          }
        }
      }
      // the Chat tab's own askHaku (mentions, picker, skill turns); logs the answer and any gate card it raised
      ACTION_ASK_FULL -> {
        val question = intent.getStringExtra("q").orEmpty()
        DebugJob.start(context) {
          try {
            val t0 = System.currentTimeMillis()
            // --ez chat true continues one chat across broadcasts, in GENERAL as a tester would; --ez new_chat true starts it over
            val chat = intent.getBooleanExtra("chat", false)
            if (intent.getBooleanExtra("new_chat", false)) chatSession = null
            // --ei stop_ms N presses stop that long after the first text
            val stopMs = intent.getIntExtra("stop_ms", 0).toLong()
            val stop = ChatStop()
            var streamedPieces = 0
            var dumpMs = 0L
            val instructions = intent.getStringExtra("instructions").orEmpty()
            val allowDiary = !intent.getBooleanExtra("no_diary", false) // a folder without diary:read
            val scopePaths = intent.getStringExtra("scope")?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val a = mutex.withLock {
              if (scopePaths.isNotEmpty()) {
                val cats = app.graph.safeIo { pages.categories() }.orEmpty()
                val (ids, missing) = AgentFormat.resolveCategories(scopePaths.map { AgentMemory.Category(it.split('/').map(String::trim)) }, cats)
                if (missing.isNotEmpty()) Log.w(TAG, "scope: no category for $missing")
                // debug build only: the exact page text the chips would send, to judge the answer against
                if (intent.getBooleanExtra("show_context", false)) Log.i(TAG, "scope context: " + app.graph.safeIo { categoryAsk.context(ids, question) }?.text)
                // R2 eval: --ei ctx N asks as if the context were N tokens (budget = 3/5); --es dump NAME writes what was sent to files/rag-eval/NAME.txt
                val ctxTokens = intent.getIntExtra("ctx", app.graph.llmSettings.load().contextTokens)
                intent.getStringExtra("dump")?.let { val d0 = System.currentTimeMillis(); dumpContext(context, app.graph, it, question, ids, ctxTokens); dumpMs = System.currentTimeMillis() - d0 }
                return@withLock askCategories(app.graph, question, ids, ctxTokens, stop, instructions) { streamedPieces++ }
              }
              // as the Chat tab with no chip (MainShell onAsk): a question the notes clearly hold goes to all note pages
              if (app.graph.safeIo { categoryAsk.notesFirst(question) } == true) {
                Log.i(TAG, "notes-first: asking all note pages")
                return@withLock askCategories(app.graph, question, setOf(com.bbpillow.haku.page.CategoryAsk.ALL_PAGES), app.graph.llmSettings.load().contextTokens, stop, instructions) { streamedPieces++ }
              }
              if (!chat) return@withLock askHaku(app.graph, question, instructions = instructions, allowDiary = allowDiary)
              val ctxTokens = app.graph.llmSettings.load().contextTokens
              val fitted = compactChat(app.graph, chatSession ?: ChatSessionState(System.currentTimeMillis()), ctxTokens)
              val first = askHaku(app.graph, question, ChatMode.GENERAL, fitted, stop, instructions = instructions) {
                if (streamedPieces++ == 0 && stopMs > 0) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(stop::stop, stopMs)
              }
              val tried = first != null && NotesFallback.shouldTry(question, first) && !stop.discarded
              val notes = if (tried) askCategories(app.graph, question, setOf(com.bbpillow.haku.page.CategoryAsk.ALL_PAGES), ctxTokens, stop, instructions) { streamedPieces++ } else null
              val answer = if (first != null && tried) NotesFallback.pick(first, notes) else first
              val used = tried && notes != null && answer === notes
              Log.i(TAG, "notes-fallback: tried=$tried used=$used")
              answer.also {
                chatSession = it?.let(fitted::after) ?: fitted
                Log.i(TAG, "chat history: ${chatSession?.general?.map { it.user.take(24) to it.model.length }} turns=${chatSession?.turns} compactions=${chatSession?.compactions}")
              }
            }
            val p = a?.actionId?.let { id -> app.graph.actionGate.proposals.value.firstOrNull { it.id == id } }
            Log.i(TAG, org.json.JSONObject().put("q", question).put("ms", System.currentTimeMillis() - t0 - dumpMs)
              .put("first", app.graph.llmMetrics.value.firstTokenMillis).put("pieces", streamedPieces).put("stopped", a?.stopped).put("text", a?.text)
              .put("source", a?.source?.name).put("citations", a?.citations?.size).put("cited", a?.citations?.joinToString(" | ") { "${it.label} ${it.text}" }).put("appointment", a?.appointment?.let { "${it.title} ${it.dayLabel} ${it.timeLabel}" })
              .put("card", p?.let { "${it.request.action} | ${it.request.title} | ${it.request.detail} | ${it.request.origin} | ${it.status}" })
              .put("fromMemory", a?.toolSource?.fromMemory)
              .toString())
          } catch (t: Throwable) {
            Log.e(TAG, "ask full failed", t)
          }
        }
      }
      ACTION_WARM -> DebugJob.start(context) { app.graph.warmth.use { } } // as opening the chat tab, but awake until warm
      // M1 test data under its own "ZZ-M1" categories, so a scoped ask never needs the user's pages; UNSEED removes all of it
      ACTION_SEED_M1 -> DebugJob.start(context) { app.graph.safeIo { seedM1(this) }; Log.i(TAG, "seeded M1 test pages") }
      ACTION_UNSEED_M1 -> DebugJob.start(context) { app.graph.safeIo { unseedM1(this) }; Log.i(TAG, "removed M1 test pages") }
      // B3 on-device check: PAGE-index search for --es q, forExternal and export, naming only ZZ test pages (others are counted)
      ACTION_PAGE_CHECK -> {
        val q = intent.getStringExtra("q").orEmpty()
        DebugJob.start(context) {
          val line = app.graph.safeIo { pageCheck(this, q) }
          Log.i(TAG, "page check: $line")
        }
      }
      // RAG on-device check: every file pushed to files/rag-import/ becomes a page in "ZZ-RAG" through the real category import
      ACTION_IMPORT_RAG -> DebugJob.start(context) {
        val files = context.getExternalFilesDir("rag-import")?.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
        app.graph.safeIo {
          if (pages.categories().none { it.id == RAG_CATEGORY }) pages.putCategory(com.bbpillow.haku.page.CategoryRecord(RAG_CATEGORY, parentId = null, name = "ZZ-RAG", sort = 9_100.0, createdUtcMs = System.currentTimeMillis()))
        }
        val out = app.graph.importFilesToCategory(RAG_CATEGORY, files.map(android.net.Uri::fromFile))
        Log.i(TAG, "rag import: ${files.size} files -> $out")
      }
      ACTION_UNSEED_RAG -> DebugJob.start(context) {
        val n = app.graph.safeIo {
          val ids = pages.pages(RAG_CATEGORY).map { it.id }
          for (id in ids) { pageIndexer.remove(id); pages.attachments?.deleteForPage(id); pages.deletePage(id) }
          pages.deleteCategory(RAG_CATEGORY)
          ids.size
        }
        Log.i(TAG, "rag unseed: removed $n pages")
      }
      else -> Unit
    }
  }

  private suspend fun runAsk(app: HakuApplication, id: String, question: String, warm: Boolean, forceSemantic: Boolean) {
    val graph = app.graph
    var loadMs: Long? = null
    var metrics: GenerateMetrics? = null
    var fallbackTtftMs: Long? = null
    var fallbackTotalMs: Long? = null
    var backend: String? = null
    var error: String? = null
    var semanticOn = false
    var semanticLines = 0
    var routeName: String? = null
    var routeLayerName: String? = null
    var routeMargin: Float? = null

    // P5.3 as MainShell.askHaku: "ถ้า … ให้เตือน …" is stored and confirmed, not retrieved
    val intent = runCatching { graph.io { intentCommand.tryHandle(question, System.currentTimeMillis()) } }.getOrNull()
    val answer: ChatAnswerOutput = intent ?: try {
      // as MainShell.askHaku, but waits for a cold embedder so every adb run uses the semantic tier when it can
      val now = System.currentTimeMillis()
      val semantic = graph.questionSemantic(question, waitForLoad = true, force = forceSemantic)
      // after questionSemantic: routeQuestion only uses an embedder that is already loaded
      val embedRoute = if (ChatPresenter.shouldRunEmbedRoute(question, now, graph.tzOffsetMinutes, null)) graph.routeQuestion(question) else null
      val categories = graph.questionCategories(question)
      val (presenter, retrieval) = graph.io {
        chat to chat.retrieve(ChatQuestionInput(question, now, profile.load().style), semantic, categories, embedVerdict = embedRoute)
      }
      routeName = retrieval.route.name
      routeLayerName = retrieval.routeLayer.name
      routeMargin = retrieval.routeMargin
      semanticLines = retrieval.context.items.count { RetrievalTier.SEMANTIC in it.tiers && it.tiers.size == 1 }
      semanticOn = semantic != null
      val config = try {
        graph.modelConfig()
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        error = "${t::class.simpleName}: ${t.message}"
        null
      }
      if (config == null) {
        retrieval.fallback
      } else {
        val reuse = warm && warmModel != null && warmConfig == config
        if (!reuse && warmModel != null) unloadWarm()
        val model = if (reuse) warmModel!! else LiteRtLocalModel()
        var loaded = reuse
        try {
          val inner = LocalModelClient(model)
          if (!reuse) {
            loadMs = inner.load(config).loadMillis
            loaded = true
            if (warm) {
              warmModel = model
              warmConfig = config
            }
          } else {
            loadMs = 0L
          }
          var genError: Throwable? = null
          // ponytail: tap LocalModelClient's own GenerateMetrics without changing ChatPresenter.answer
          val tap = object : LocalModel {
            override suspend fun load(config: ModelConfig) = model.load(config)
            override fun generate(input: GenerateInput): Flow<String> = flow {
              val mark = TimeSource.Monotonic.markNow()
              try {
                inner.generate(input).collect { e ->
                  when (e) {
                    is GenerateEvent.Token -> {
                      if (fallbackTtftMs == null) fallbackTtftMs = mark.elapsedNow().inWholeMilliseconds
                      emit(e.text)
                    }
                    is GenerateEvent.Finished -> metrics = e.output.metrics
                  }
                }
              } catch (t: Throwable) {
                if (t !is CancellationException) genError = t
                throw t
              } finally {
                fallbackTotalMs = mark.elapsedNow().inWholeMilliseconds
              }
            }
            override fun cancel() = inner.cancel()
            override suspend fun unload() = model.unload()
          }
          val out = presenter.answer(retrieval, LocalModelClient(tap))
          backend = usedBackend(model, config)
          if (genError != null) {
            error = "${genError!!::class.simpleName}: ${genError!!.message}"
            if (warm) unloadWarm()
          }
          out
        } catch (e: CancellationException) {
          throw e
        } catch (t: Throwable) {
          error = "${t::class.simpleName}: ${t.message}"
          backend = usedBackend(model, config)
          if (warm || !loaded) unloadWarm()
          retrieval.fallback
        } finally {
          if (!warm) withContext(NonCancellable) { runCatching { model.unload() } }
        }
      }
    } catch (t: Throwable) {
      error = "${t::class.simpleName}: ${t.message}"
      ChatAnswerOutput(question, "ค้นบันทึกไม่สำเร็จ ลองใหม่อีกครั้ง", emptyList(), ChatAnswerSource.RETRIEVAL)
    }

    val rt = Runtime.getRuntime()
    val javaHeapMb = round1((rt.totalMemory() - rt.freeMemory()) / MIB)
    val nativeHeapMb = round1(Debug.getNativeHeapAllocatedSize() / MIB)
    val sticky = runCatching { app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
    val tempTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
    val batteryTempC = if (tempTenths > 0) tempTenths / 10.0 else null

    val json = JSONObject()
      .put("id", id)
      .put("question", question)
      .put("answer", answer.text)
      .put("source", answer.source.name)
      .put("citations", JSONArray(answer.citations.map { "${it.label}: ${it.text}" }))
      .put("rejectedReasons", JSONArray(answer.rejectedReasons))
      .put("rejectedText", answer.rejectedText ?: JSONObject.NULL)
      .put("backend", backend ?: JSONObject.NULL)
      .put("loadMs", loadMs ?: JSONObject.NULL)
      .put("ttftMs", (metrics?.timeToFirstTokenMillis ?: fallbackTtftMs) ?: JSONObject.NULL)
      .put("totalMs", (metrics?.totalMillis ?: fallbackTotalMs) ?: JSONObject.NULL)
      .put("tokensPerSec", metrics?.tokensPerSecond?.let { (it * 100.0).roundToInt() / 100.0 } ?: JSONObject.NULL)
      .put("javaHeapMb", javaHeapMb)
      .put("nativeHeapMb", nativeHeapMb)
      .put("batteryTempC", batteryTempC ?: JSONObject.NULL)
      .put("semantic", semanticOn)
      .put("semanticLines", semanticLines)
      .put("route", routeName ?: JSONObject.NULL)
      .put("routeLayer", routeLayerName ?: JSONObject.NULL)
      .put("routeMargin", routeMargin ?: JSONObject.NULL)
      .put("error", error ?: JSONObject.NULL)
    Log.i(TAG, json.toString())
  }

  private companion object {
    @Volatile var chatSession: ChatSessionState? = null

    const val ACTION_SEED_M1 = "com.bbpillow.haku.debug.SEED_M1"
    const val ACTION_UNSEED_M1 = "com.bbpillow.haku.debug.UNSEED_M1"
    const val ACTION_PAGE_CHECK = "com.bbpillow.haku.debug.PAGE_CHECK"
    const val ACTION_IMPORT_RAG = "com.bbpillow.haku.debug.IMPORT_RAG"
    const val ACTION_UNSEED_RAG = "com.bbpillow.haku.debug.UNSEED_RAG"
    const val RAG_CATEGORY = "zz-rag"
    private val M1_CATEGORIES = listOf(Triple("zz-m1", null, "ZZ-M1"), Triple("zz-m1-mkt", "zz-m1", "การตลาด"), Triple("zz-other", null, "ZZ-อื่น"))
    private val M1_PAGES = listOf(
      Triple("zz-p-cost", "zz-m1", "ต้นทุนร้านกาแฟ" to listOf("ต้นทุนลาเต้แก้วละ 32 บาท ขายแก้วละ 65 บาท", "ค่าเช่าร้านเดือนละ 18,000 บาท")),
      Triple("zz-p-mkt", "zz-m1-mkt", "แผนการตลาดธันวาคม" to listOf("ลูกค้าหลักคือนักศึกษาและพนักงานออฟฟิศแถวสยาม", "งบโฆษณา Facebook เดือนนี้ 5,000 บาท")),
      Triple("zz-p-other", "zz-other", "ร้านคู่แข่ง" to listOf("ร้านคู่แข่งขายลาเต้แก้วละ 40 บาท ต้นทุนไม่รู้")),
    )

    fun seedM1(g: AppGraph.Data) {
      val now = System.currentTimeMillis()
      M1_CATEGORIES.forEachIndexed { i, (id, parent, name) -> g.pages.putCategory(com.bbpillow.haku.page.CategoryRecord(id, parentId = parent, name = name, sort = 9_000.0 + i, createdUtcMs = now)) }
      for ((id, cat, content) in M1_PAGES) {
        g.pages.putPage(com.bbpillow.haku.page.PageRecord(id, categoryId = cat, title = content.first, createdUtcMs = now, updatedUtcMs = now))
        g.pages.putBlocks(id, content.second.mapIndexed { i, text ->
          com.bbpillow.haku.page.BlockWriteOp.Upsert(com.bbpillow.haku.page.BlockRecord("$id-$i", id, sort = 1024.0 * (i + 1), type = com.bbpillow.haku.page.BlockType.TEXT, text = text, updatedUtcMs = now))
        })
        g.pageIndexer.reindex(id)
      }
    }

    fun pageCheck(g: AppGraph.Data, q: String): String {
      val hitPages = if (q.isBlank()) emptyList() else g.searchIndex.search(
        com.bbpillow.haku.memory.index.SearchQueryInput(text = q, limit = 50, levels = setOf(com.bbpillow.haku.memory.MemoryLevel.PAGE)),
      ).mapNotNull { it.memory?.ref?.group }.distinct()
      val zzIds = g.pages.pages(null).map { it.id }.filter { it.startsWith("zz-") }
      val external = g.pageContext.forExternal(zzIds)
      val export = g.transparency.exportMarkdown()
      return JSONObject().put("q", q)
        .put("zzHits", JSONArray(hitPages.filter { it.startsWith("zz-") }))
        .put("otherHits", hitPages.count { !it.startsWith("zz-") })
        .put("zzPages", JSONArray(zzIds))
        .put("zzExternal", JSONArray(external.pages.map { it.pageId }))
        .put("zzLocked", external.lockedExcludedCount)
        .put("zzInExport", JSONArray(M1_PAGES.filter { export.contains(it.third.first) }.map { it.first }))
        .toString()
    }

    // same retrieval as askCategories (budget, query vector, routing), test categories only; the answer is not timed with it
    suspend fun dumpContext(context: Context, graph: AppGraph, name: String, question: String, ids: Set<String>, ctxTokens: Int) {
      val budget = (ctxTokens * 3 / 5).coerceAtLeast(com.bbpillow.haku.page.CategoryAsk.MIN_BUDGET_TOKENS)
      val qVec = runCatching { graph.embedCategoryQuery(question) }.getOrNull()
      val r = graph.safeIo {
        routedAsk.context(question = question, categoryIds = ids, projectId = null, budgetTokens = budget, tzOffsetMinutes = graph.tzOffsetMinutes, queryVector = qVec, embedModel = AppGraph.EMBED_MODEL_ID)
      } ?: return
      val ask = r.context.ask
      val head = "level=${r.level} summaries=${r.withSummaries} budget=$budget vector=${qVec != null}\n" +
        ask.sources.joinToString("\n") { "[${it.n}] ${it.attachmentName ?: it.title} ${it.chunkOrdinal ?: "-"}/${it.totalChunks ?: "-"}" }
      java.io.File(context.getExternalFilesDir("rag-eval"), "$name.txt").writeText("$head\n----\n${ask.text}")
    }

    fun unseedM1(g: AppGraph.Data) {
      for ((id, _, _) in M1_PAGES) { g.pageIndexer.remove(id); g.pages.deletePage(id) }
      M1_CATEGORIES.reversed().forEach { g.pages.deleteCategory(it.first) }
    }

    const val TAG = "HakuAsk"
    const val ACTION_ASK = "com.bbpillow.haku.debug.ASK"
    const val ACTION_UNLOAD = "com.bbpillow.haku.debug.ASK_UNLOAD"
    const val ACTION_ASK_FULL = "com.bbpillow.haku.debug.ASK_FULL"
    const val ACTION_WARM = "com.bbpillow.haku.debug.WARM"
    const val MIB = 1024.0 * 1024.0

    val mutex = Mutex()
    var warmModel: LiteRtLocalModel? = null
    var warmConfig: ModelConfig? = null

    suspend fun unloadWarm() {
      val m = warmModel
      warmModel = null
      warmConfig = null
      if (m != null) withContext(NonCancellable) { runCatching { m.unload() } }
    }

    fun round1(v: Double): Double = (v * 10.0).roundToInt() / 10.0

    // ponytail: reflect backend if LiteRtLocalModel exposes one, else report config.backend
    fun usedBackend(model: LiteRtLocalModel?, config: ModelConfig?): String? {
      if (model == null) return null
      val getter = runCatching {
        model.javaClass.methods.firstOrNull {
          it.parameterCount == 0 && (it.returnType == ModelBackend::class.java || it.name.contains("Backend", ignoreCase = true))
        }?.invoke(model)?.toString()
      }.getOrNull()
      val field = getter ?: runCatching {
        model.javaClass.declaredFields.firstOrNull {
          it.type == ModelBackend::class.java || it.name.contains("backend", ignoreCase = true)
        }?.apply { isAccessible = true }?.get(model)?.toString()
      }.getOrNull()
      return field ?: config?.backend?.name
    }
  }
}
