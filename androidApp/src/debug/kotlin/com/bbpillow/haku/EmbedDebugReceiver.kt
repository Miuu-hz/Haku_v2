package com.bbpillow.haku

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Debug
import android.util.Log
import com.bbpillow.haku.memory.CoreCategories
import com.bbpillow.haku.thinking.context.EmbeddingCategoryPicker
import com.bbpillow.haku.platform.LiteRtTextEmbedder
import com.bbpillow.haku.surface.onboarding.ModelChoice
import com.bbpillow.haku.thinking.cosine
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * ชิ้น ค spike: embeds the newest [n] diary lines from the memory store with EmbeddingGemma-2 and logs one JSON line
 * to logcat tag `HakuEmbed` (load ms, per-text ms p50/p95, dims, 3 Thai similarity checks):
 * `adb shell am broadcast -n com.bbpillow.haku/.EmbedDebugReceiver -a com.bbpillow.haku.debug.EMBED [--ei n 50] [--es path /data/local/tmp/x.litertlm] [--ez cpu true]`
 * Default path = the model manager's download of [ModelChoice.EMBEDDING_GEMMA_2].
 *
 * `-a com.bbpillow.haku.debug.EMBED_INDEX [--ei n 500]` runs the semantic-tier indexing job now (AppGraph.indexVectors,
 * same as NightlyWorker) and logs `{"indexed":…,"ms":…}`.
 */
class EmbedDebugReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    // No goAsync: model loads and indexing outlive the 60 s broadcast limit (ANR kill); a DebugJob keeps the process unfrozen.
    val app = context.applicationContext as HakuApplication
    if (intent.action == ACTION_INDEX) {
      val cap = intent.getIntExtra("n", 500).coerceIn(1, 5000)
      DebugJob.start(context) {
        try {
          mutex.withLock { index(app, cap) }
        } catch (t: Throwable) {
          Log.e(TAG, "index failed", t)
        }
      }
      return
    }
    if (intent.action == ACTION_SLIP) {
      val file = File(requireNotNull(intent.getStringExtra("path")))
      DebugJob.start(context) {
        try {
          mutex.withLock {
            val mark = TimeSource.Monotonic.markNow()
            val jpeg = requireNotNull(com.bbpillow.haku.platform.SlipReader.load(context, android.net.Uri.fromFile(file))) { "not a picture" }
            val reading = com.bbpillow.haku.platform.SlipReader.read(app.graph, jpeg) { Log.i(TAG, "SLIP raw ${it.replace('\n', '|')}") }
            Log.i(TAG, "SLIP done $reading ms=${mark.elapsedNow().inWholeMilliseconds}")
          }
        } catch (t: Throwable) {
          Log.e(TAG, "SLIP failed", t)
        }
      }
      return
    }
    if (intent.action == ACTION_CATEGORY) {
      DebugJob.start(context) {
        try {
          mutex.withLock { categories(app) }
        } catch (t: Throwable) {
          Log.e(TAG, "category failed", t)
        }
      }
      return
    }
    if (intent.action == ACTION_ROUTE) {
      val exemplars = File(requireNotNull(intent.getStringExtra("exemplars")))
      val tests = File(requireNotNull(intent.getStringExtra("tests")))
      DebugJob.start(context) {
        try {
          mutex.withLock { route(app, exemplars, tests) }
        } catch (t: Throwable) {
          Log.e(TAG, "route failed", t)
        }
      }
      return
    }
    if (intent.action != ACTION_EMBED) {
      return
    }
    val n = intent.getIntExtra("n", 50).coerceIn(1, 1000)
    val path = intent.getStringExtra("path") ?: app.graph.downloader.file(ModelChoice.EMBEDDING_GEMMA_2).path
    val cpu = intent.getBooleanExtra("cpu", false)
    DebugJob.start(context) {
      try {
        mutex.withLock { run(app, n, path, cpu) }
      } catch (t: Throwable) {
        Log.e(TAG, "embed failed", t)
      }
    }
  }

  private suspend fun index(app: HakuApplication, cap: Int) {
    val json = JSONObject().put("model", app.graph.embeddingModelPath() ?: JSONObject.NULL)
    val mark = TimeSource.Monotonic.markNow()
    try {
      val out = app.graph.indexVectors(cap)
      json.put("indexed", out?.indexed ?: 0).put("pruned", out?.pruned ?: 0).put("pending", out?.pending ?: 0)
        .put("vectors", app.graph.io { vectors.count() })
        .put("error", if (out == null) "no embedding model" else JSONObject.NULL)
    } catch (t: Throwable) {
      json.put("indexed", 0).put("error", "${t::class.simpleName}: ${t.message}")
    }
    json.put("ms", mark.elapsedNow().inWholeMilliseconds)
    Log.i(TAG, json.toString())
  }

  /** P1.9 measurement: made-up questions against the default category descriptions, one line of cosines per question. */
  private suspend fun categories(app: HakuApplication) {
    val embedder = LiteRtTextEmbedder(requireNotNull(app.graph.embeddingModelPath()) { "no embedding model" }, cacheDir = app.cacheDir.path, gpu = false)
    try {
      embedder.load()
      for ((set, docs) in mapOf("en" to CoreCategories.defaults, "th" to EmbeddingCategoryPicker.THAI)) {
        val vectors = docs.mapValues { (slug, d) -> embedder.embed(listOf("title: none | text: " + (if (set == "en") "$slug · $d" else d))).single() }
        for ((want, question) in CATEGORY_QUESTIONS) {
          val q = embedder.embed(listOf("task: search result | query: $question")).single()
          Log.i(TAG, "CAT $set|$want|$question|" + vectors.entries.joinToString(",") { "${it.key}=${round3(cosine(q, it.value))}" })
        }
      }
      Log.i(TAG, "CAT done")
    } finally {
      embedder.close()
    }
  }

  /**
   * Router experiment: each test question against labelled example questions (not against the diary), one line per
   * question and prompt: `ROUTE prompt|label|question|LIFE=top3 mean,GENERAL=top3 mean`. Files hold `LABEL<TAB>question`.
   * Only these made-up questions are embedded and logged, no diary text.
   */
  private suspend fun route(app: HakuApplication, exemplarFile: File, testFile: File) {
    fun read(f: File) = f.readLines().mapNotNull { l -> l.split('\t', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1].trim() } }
    val exemplars = read(exemplarFile)
    val tests = read(testFile)
    val embedder = LiteRtTextEmbedder(requireNotNull(app.graph.embeddingModelPath()) { "no embedding model" }, cacheDir = app.cacheDir.path, gpu = false)
    try {
      embedder.load()
      for (prompt in ROUTE_PROMPTS) {
        val byLabel = exemplars.groupBy({ it.first }) { embedder.embed(listOf(prompt + it.second)).single() }
        for ((label, q) in tests) {
          val v = embedder.embed(listOf(prompt + q)).single()
          val scores = byLabel.entries.joinToString(",") { (l, vs) -> "$l=${round3(vs.map { cosine(v, it) }.sortedDescending().take(3).average().toFloat())}" }
          Log.i(TAG, "ROUTE ${prompt.substringBefore(" |")}|$label|$q|$scores")
        }
      }
      Log.i(TAG, "ROUTE done exemplars=${exemplars.size} tests=${tests.size}")
    } finally {
      embedder.close()
    }
  }

  private suspend fun run(app: HakuApplication, n: Int, path: String, cpu: Boolean) {
    val json = JSONObject().put("model", path)
    val embedder = LiteRtTextEmbedder(path, cacheDir = app.cacheDir.path, gpu = !cpu)
    try {
      check(File(path).length() > 0L) { "model file missing: $path" }
      val lines = app.graph.io {
        memory.listDays().sortedDescending().asSequence().flatMap { memory.readDay(it).asReversed() }
          .map { it.text }.filter { it.isNotBlank() }.take(n).toList()
      }
      val loadMark = TimeSource.Monotonic.markNow()
      embedder.load()
      json.put("loadMs", loadMark.elapsedNow().inWholeMilliseconds).put("backend", embedder.backend)

      // one text per call so each latency is a single on-device embed, the shape the semantic hook will use
      val perText = lines.map { line ->
        val mark = TimeSource.Monotonic.markNow()
        embedder.embed(listOf(line))
        mark.elapsedNow().inWholeMilliseconds
      }.sorted()
      json.put("n", lines.size)
        .put("p50Ms", percentile(perText, 0.50) ?: JSONObject.NULL)
        .put("p95Ms", percentile(perText, 0.95) ?: JSONObject.NULL)
        .put("avgChars", if (lines.isEmpty()) 0 else lines.sumOf { it.length } / lines.size)

      val pairs = JSONArray()
      for ((anchor, near, far) in SANITY) {
        val (a, b, c) = embedder.embed(listOf(anchor, near, far))
        val simNear = cosine(a, b)
        val simFar = cosine(a, c)
        pairs.put(
          JSONObject().put("anchor", anchor).put("near", near).put("far", far)
            .put("simNear", round3(simNear)).put("simFar", round3(simFar)).put("ok", simNear > simFar),
        )
      }
      json.put("dims", embedder.dims).put("pairs", pairs).put("error", JSONObject.NULL)
    } catch (t: Throwable) {
      json.put("error", "${t::class.simpleName}: ${t.message}")
    } finally {
      embedder.close()
    }
    json.put("nativeHeapMb", (Debug.getNativeHeapAllocatedSize() / MIB * 10).roundToInt() / 10.0)
    Log.i(TAG, json.toString())
  }

  private companion object {
    const val TAG = "HakuEmbed"
    const val ACTION_EMBED = "com.bbpillow.haku.debug.EMBED"
    const val ACTION_INDEX = "com.bbpillow.haku.debug.EMBED_INDEX"
    const val ACTION_SLIP = "com.bbpillow.haku.debug.SLIP"
    const val ACTION_CATEGORY = "com.bbpillow.haku.debug.EMBED_CATEGORY"
    const val ACTION_ROUTE = "com.bbpillow.haku.debug.EMBED_ROUTE"
    /** EmbeddingGemma task prompts to compare for the router experiment. */
    val ROUTE_PROMPTS = listOf("task: classification | query: ", "task: search result | query: ", "task: question answering | query: ")
    /** wanted category ("-" = none) to a made-up question. */
    val CATEGORY_QUESTIONS = listOf(
      "you" to "ฉันแพ้อะไรบ้าง", "you" to "ฉันชอบกินอะไร", "you" to "วันเกิดฉันวันไหน", "you" to "ฉันเป็นคนแบบไหน", "you" to "กาแฟที่ฉันสั่งประจำคือแบบไหน",
      "topics" to "ช่วงนี้ฉันสนใจเรื่องอะไร", "topics" to "หนังสือที่ฉันอยากอ่านมีอะไรบ้าง", "topics" to "ฉันกำลังเรียนภาษาอะไรอยู่", "topics" to "ฉันตามทีมฟุตบอลทีมไหน", "topics" to "แนวเพลงที่ฉันฟัง",
      "areas" to "หมอสั่งให้ฉันกินยาอะไร", "areas" to "ฉันทำงานตำแหน่งอะไร", "areas" to "ลูกฉันเรียนโรงเรียนไหน", "areas" to "ฉันผ่อนบ้านเดือนละเท่าไร", "areas" to "แม่ฉันป่วยเป็นโรคอะไร",
      "projects" to "โปรเจกต์เว็บร้านถึงไหนแล้ว", "projects" to "งานรีโนเวตบ้านต้องเสร็จเมื่อไร", "projects" to "ใครอยู่ในทีมเปิดสาขาใหม่", "projects" to "เป้าหมายของโครงการปีนี้คืออะไร", "projects" to "แอปที่ฉันทำอยู่ติดปัญหาอะไร",
      // held out: written after the floor and margin were chosen on the others
      "you" to "ฉันไม่ชอบอาหารแบบไหน", "you" to "ฉันสูงเท่าไร", "you" to "สีที่ฉันชอบ", "you" to "ฉันนอนดึกไหม", "you" to "ฉันใส่รองเท้าเบอร์อะไร",
      "topics" to "ฉันสนใจหุ้นตัวไหน", "topics" to "ซีรีส์ที่ฉันติดตามอยู่", "topics" to "งานอดิเรกของฉันคืออะไร", "topics" to "ฉันอยากรู้เรื่องดาราศาสตร์แค่ไหน", "topics" to "กีฬาที่ฉันเล่น",
      "areas" to "ความดันของฉันเป็นยังไง", "areas" to "หัวหน้าฉันชื่ออะไร", "areas" to "พ่อฉันอายุเท่าไร", "areas" to "ฉันมีหนี้อะไรบ้าง", "areas" to "บ้านฉันอยู่แถวไหน",
      "projects" to "แผนเปิดร้านใหม่ไปถึงขั้นไหน", "projects" to "โครงการวิจัยส่งเมื่อไร", "projects" to "งานออกบูธมีใครช่วยบ้าง", "projects" to "ระบบบัญชีที่ทำอยู่เหลืออะไร", "projects" to "กำหนดส่งหนังสือเล่มใหม่",
      "-" to "ต้มไข่กี่นาที", "-" to "ใครแต่งพระอภัยมณี", "-" to "ช่วยคิดคำอวยพรปีใหม่", "-" to "สัปดาห์ก่อนฉันไปที่ไหนบ้าง", "-" to "25 คูณ 14 เท่ากับเท่าไร",
      "-" to "สวัสดีตอนเช้า", "-" to "เมื่อเช้าออกจากบ้านกี่โมง", "-" to "วิธีทำต้มยำกุ้ง", "-" to "ราคาทองวันนี้", "-" to "นัดต่อไปคืออะไร",
      "-" to "พรุ่งนี้ฝนตกไหม", "-" to "แปลคำว่า apple", "-" to "1 ไมล์เท่ากับกี่กิโลเมตร", "-" to "เมืองหลวงของฝรั่งเศสคืออะไร", "-" to "เล่าเรื่องตลกหน่อย",
      "-" to "เมื่อวานฉันไปไหน", "-" to "ตอนนี้กี่โมง", "-" to "ขอบคุณนะ", "-" to "แบตเหลือเท่าไร", "-" to "วันนี้มีนัดอะไร",
    )
    const val MIB = 1024.0 * 1024.0
    val mutex = Mutex()

    /** anchor, should-be-near, should-be-far */
    val SANITY = listOf(
      Triple("ไปร้านกาแฟ", "แวะคาเฟ่", "ประชุมทีมขาย"),
      Triple("ออกกำลังกายที่ฟิตเนส", "ไปยิมเล่นเวท", "ซื้อผักที่ตลาด"),
      Triple("กินข้าวเย็นกับครอบครัว", "ทานมื้อค่ำกับพ่อแม่", "นั่งรถไฟฟ้าไปทำงาน"),
    )

    /** Nearest-rank percentile of an already sorted list. */
    fun percentile(sorted: List<Long>, p: Double): Long? =
      if (sorted.isEmpty()) null else sorted[(ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)]

    fun round3(v: Float): Double = (v * 1000.0).roundToInt() / 1000.0
  }
}
