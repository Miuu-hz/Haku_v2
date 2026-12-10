package com.bbpillow.haku.action

import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.expense.ExpenseKind
import com.bbpillow.haku.expense.ExpenseParser
import com.bbpillow.haku.expense.ExpenseRecord
import com.bbpillow.haku.expense.ExpenseRepository
import com.bbpillow.haku.language.Normalizer
import com.bbpillow.haku.language.TextInput
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.memory.MemoryRecord
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.normalized
import com.bbpillow.haku.thinking.context.TimeRange
import com.bbpillow.haku.thinking.context.TimeWords
import com.bbpillow.haku.thinking.intent.IntentionText
import com.bbpillow.haku.thinking.summary.SummaryCheckInput
import com.bbpillow.haku.thinking.summary.SummaryChecker
import kotlin.coroutines.cancellation.CancellationException

/**
 * Result of an external Wikipedia summary lookup.
 * Strictly tagged [Provenance.EXTERNAL] so it can never be promoted into permanent memory (P1.7).
 */
data class ExternalLookupOutput(
  val title: String,
  val summary: String,
  val sourceUrl: String,
  val provenance: Provenance = Provenance.EXTERNAL,
) {
  init {
    require(provenance == Provenance.EXTERNAL) { "external lookup output must carry EXTERNAL provenance" }
  }
}

/** Platform client for fetching official Wikipedia page summaries. */
interface WikipediaClient {
  suspend fun summary(query: String, lang: String = "th"): ExternalLookupOutput?
}

/**
 * `expense.add`: [PermissionLevel.CONFIRM] so financial writes always show a confirmation card first.
 * Writes exact satang to [ExpenseRepository] and appends a [Provenance.USER_TYPED] line to today's daily log.
 */
class ExpenseAddActionHandler(
  private val expenses: ExpenseRepository,
  private val memory: MemoryRepository,
  private val clock: () -> Long,
  private val newId: () -> String,
  private val tzOffsetMinutes: Int = DEFAULT_TZ_OFFSET_MINUTES,
) : ActionHandler {
  override val action: String = ACTION
  override val level: PermissionLevel = PermissionLevel.CONFIRM

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val amountRaw = arguments["amount"]?.trim().orEmpty()
    val label = arguments["label"]?.trim().orEmpty()
    if (amountRaw.isEmpty()) return ActionResultOutput(ok = false, message = "กรุณาระบุจำนวนเงิน")
    if (label.isEmpty()) return ActionResultOutput(ok = false, message = "กรุณาระบุชื่อรายการ")

    val (amountKind, satang) = ExpenseParser.parse(amountRaw)
      ?: return ActionResultOutput(ok = false, message = "จำนวนเงินไม่ถูกต้อง ต้องมากกว่า 0")

    val kindRaw = arguments["kind"]?.trim().orEmpty()
    val kind = when {
      kindRaw.equals(ExpenseKind.INCOME.name, ignoreCase = true) || kindRaw == "รายรับ" -> ExpenseKind.INCOME
      kindRaw.equals(ExpenseKind.EXPENSE.name, ignoreCase = true) || kindRaw == "รายจ่าย" -> ExpenseKind.EXPENSE
      kindRaw.isNotEmpty() -> ExpenseParser.parseKind(kindRaw)
      amountKind == ExpenseKind.INCOME -> amountKind // "+500", "รายรับ 500"
      else -> ExpenseParser.parseKind(label)
    }

    val now = arguments["atUtcMs"]?.toLongOrNull() ?: clock()
    expenses.add(ExpenseRecord(id = newId(), kind = kind, amountSatang = satang, label = label, atUtcMs = now))

    val kindThai = if (kind == ExpenseKind.INCOME) "รายรับ" else "รายจ่าย"
    val line = "$kindThai ${ExpenseParser.formatBaht(satang)} บาท · $label"
    memory.appendDaily(DailyEventInput(text = line, provenance = Provenance.USER_TYPED, atEpochMs = now))
    return ActionResultOutput(ok = true, message = "บันทึกแล้ว: $line")
  }

  companion object {
    const val ACTION = "expense.add"
    private const val DEFAULT_TZ_OFFSET_MINUTES = 7 * 60
  }
}

/**
 * `notes.search`: read-only search over past notes by `query` + optional `period` ([TimeWords.find]) + optional `category`.
 * Output is capped at [MAX_LINES] lines.
 */
class NotesSearchActionHandler(
  private val memory: MemoryRepository,
  private val search: SearchRepository,
  private val clock: () -> Long,
  private val tzOffsetMinutes: Int = DEFAULT_TZ_OFFSET_MINUTES,
  /** Single lock rule for page hits (PageContextSource.filterExternalHits); null = page hits dropped (fail-closed). */
  private val pageContext: PageContextSource? = null,
) : ActionHandler {
  override val action: String = ACTION
  override val level: PermissionLevel = PermissionLevel.AUTO

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val query = arguments["query"]?.trim().orEmpty()
    val periodText = arguments["period"]?.trim()?.takeIf { it.isNotEmpty() }
    val categoryText = arguments["category"]?.trim()?.takeIf { it.isNotEmpty() }
    if (query.isEmpty() && periodText == null && categoryText == null) {
      return ActionResultOutput(ok = false, message = "กรุณาระบุคำค้นหา")
    }

    val now = arguments["nowUtcMs"]?.toLongOrNull() ?: clock()
    val tz = arguments["tzOffsetMinutes"]?.toIntOrNull() ?: tzOffsetMinutes
    val range = periodText?.let {
      val normalized = Normalizer.normalize(TextInput(it, "th")).normalized
      TimeWords.find(normalized, now, tz)
    }
    val filter = parseCategoryFilter(categoryText)

    val lines = findMatchingLines(query, range, filter, tz)
    if (lines.isEmpty()) {
      return ActionResultOutput(ok = true, message = "ไม่พบบันทึกที่ตรงเงื่อนไข")
    }
    return ActionResultOutput(ok = true, message = lines.take(MAX_LINES).joinToString("\n"))
  }

  private fun findMatchingLines(
    query: String,
    range: TimeRange?,
    filter: CategoryFilter,
    tz: Int,
  ): List<String> {
    if (query.isNotEmpty()) {
      val hits = search.search(
        SearchQueryInput(
          text = query,
          limit = MAX_LINES * 3,
          levels = filter.levels,
          fromEpochMs = range?.fromEpochMs,
          toEpochMs = range?.toEpochMs,
        ),
      )
      val allowed = pageContext?.filterExternalHits(hits) ?: hits.filter { it.memory?.ref?.level != MemoryLevel.PAGE }
      val filtered = allowed.filter { hit ->
        val mem = hit.memory
        val groupOk = filter.coreSlug == null ||
          (mem != null && mem.ref.level == MemoryLevel.CORE && mem.ref.group.equals(filter.coreSlug, ignoreCase = true))
        val windowOk = range == null || mem == null || range.inWindow(mem.atEpochMs)
        groupOk && windowOk
      }
      if (filtered.isNotEmpty()) {
        return filtered.take(MAX_LINES).map { hit ->
          val rec = hit.memory?.let { memory.find(it.ref) }
          val text = rec?.text ?: hit.text
          val atMs = rec?.atEpochMs ?: hit.memory?.atEpochMs
          formatLine(text, atMs, tz)
        }
      }
    }

    // Fallback for period-only, category-only, or unindexed MemoryRepository records.
    return scanMemory(query, range, filter, tz).take(MAX_LINES)
  }

  private fun scanMemory(
    query: String,
    range: TimeRange?,
    filter: CategoryFilter,
    tz: Int,
  ): List<String> {
    val normQuery = if (query.isEmpty()) "" else Normalizer.normalize(TextInput(query, "th")).normalized.lowercase()
    fun matches(rec: MemoryRecord): Boolean {
      if (range != null && (rec.atEpochMs < range.fromEpochMs || rec.atEpochMs >= range.toEpochMs || !range.inWindow(rec.atEpochMs))) {
        return false
      }
      if (normQuery.isEmpty()) return true
      val normText = Normalizer.normalize(TextInput(rec.text, "th")).normalized.lowercase()
      return normQuery in normText
    }

    val results = mutableListOf<Pair<Long, String>>()
    val levels = filter.levels ?: MemoryLevel.entries.toSet()

    if (MemoryLevel.DAILY in levels) {
      val days = if (range != null) TimeWords.utcDays(range) else memory.listDays().asReversed()
      for (day in days) {
        for (rec in memory.readDay(day)) {
          if (matches(rec)) results += rec.atEpochMs to formatLine(rec.text, rec.atEpochMs, tz)
        }
      }
    }
    if (MemoryLevel.CORE in levels) {
      val slugs = filter.coreSlug?.let(::listOf) ?: memory.listCategories().map { it.slug }
      for (slug in slugs) {
        for (rec in memory.readCategory(slug)) {
          if (matches(rec)) results += rec.atEpochMs to formatLine(rec.text, rec.atEpochMs, tz)
        }
      }
    }
    if (MemoryLevel.STANDING in levels) {
      for (rec in memory.readStanding()) {
        if (matches(rec)) results += rec.atEpochMs to formatLine(rec.text, rec.atEpochMs, tz)
      }
    }
    if (MemoryLevel.INTENTION in levels) {
      for (rec in memory.readIntentions()) {
        if (matches(rec)) results += rec.atEpochMs to formatLine(rec.text, rec.atEpochMs, tz)
      }
    }

    return results.sortedByDescending { it.first }.take(MAX_LINES).map { it.second }
  }

  private fun formatLine(text: String, atEpochMs: Long?, tz: Int): String {
    val oneLine = text.replace(LINE_BREAKS, " ").trim()
    if (atEpochMs == null) return "- $oneLine"
    val day = MemoryFormat.dayOf(atEpochMs + tz * 60_000L)
    return "- [${ThaiDateFormat.shortDate(day)}] $oneLine"
  }

  private fun parseCategoryFilter(raw: String?): CategoryFilter {
    // reminders are stored as rules, not sentences: they have their own list
    if (raw == null) return CategoryFilter(setOf(MemoryLevel.DAILY, MemoryLevel.CORE, MemoryLevel.STANDING), null)
    return when (raw.lowercase()) {
      "daily", "รายวัน" -> CategoryFilter(setOf(MemoryLevel.DAILY), null)
      "core", "ความจำหลัก" -> CategoryFilter(setOf(MemoryLevel.CORE), null)
      "standing", "คำสั่งประจำ" -> CategoryFilter(setOf(MemoryLevel.STANDING), null)
      "intention", "intentions", "ความตั้งใจ" -> CategoryFilter(setOf(MemoryLevel.INTENTION), null)
      else -> CategoryFilter(setOf(MemoryLevel.CORE), raw.lowercase())
    }
  }

  private data class CategoryFilter(val levels: Set<MemoryLevel>?, val coreSlug: String?)

  companion object {
    const val ACTION = "notes.search"
    const val MAX_LINES = 10
    private const val DEFAULT_TZ_OFFSET_MINUTES = 7 * 60
    private val LINE_BREAKS = Regex("""[\r\n]+""")
  }
}

/**
 * `text.summarize`: accepts shared/pasted text up to [MAX_INPUT_CHARS] chars.
 * Uses [summarizer] when provided and passes fact-invention checks; otherwise falls back to
 * an extractive 3–5 Thai bullet summary that never invents facts.
 */
class SummarizeTextActionHandler(
  private val summarizer: (suspend (String) -> String?)? = null,
) : ActionHandler {
  override val action: String = ACTION
  override val level: PermissionLevel = PermissionLevel.AUTO

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val raw = arguments["text"]?.trim().orEmpty()
    if (raw.isEmpty()) return ActionResultOutput(ok = false, message = "ไม่มีข้อความให้สรุป")

    val bounded = raw.take(MAX_INPUT_CHARS).let {
      if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it
    }

    val modelSummary = if (summarizer != null) {
      try {
        summarizer.invoke(bounded)?.trim()?.takeIf { it.isNotEmpty() }?.takeIf { candidate ->
          val check = SummaryChecker.check(
            SummaryCheckInput(candidate, listOf(bounded), DiaryStyle()),
            minChars = 1,
            maxChars = MAX_SUMMARY_CHARS,
          )
          check.reasons.none { it.startsWith("invented-") }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
    } else {
      null
    }

    val summary = modelSummary ?: extractiveBullets(bounded)
    return ActionResultOutput(ok = true, message = summary)
  }

  private fun extractiveBullets(text: String): String {
    val lines = text.lines()
      .flatMap { line ->
        val trimmed = line.trim()
        when {
          trimmed.isEmpty() -> emptyList()
          trimmed.length > LONG_LINE_SPLIT_CHARS -> trimmed.split(SENTENCE_SPLIT)
          else -> listOf(trimmed)
        }
      }
      .map { cleanCandidate(it) }
      .filter { it.isNotEmpty() }
      .distinct()

    if (lines.isEmpty()) return "- ${text.replace(WHITESPACE, " ").trim().take(MAX_BULLET_CHARS)}"
    if (lines.size <= MAX_BULLETS) {
      return lines.joinToString("\n") { "- ${it.take(MAX_BULLET_CHARS)}" }
    }

    // Score each candidate purely by term frequency + lead position; never adds external words.
    val tokenCounts = mutableMapOf<String, Int>()
    val lineTokens = lines.map { line ->
      tokenize(line).also { tokens ->
        tokens.forEach { t -> tokenCounts[t] = (tokenCounts[t] ?: 0) + 1 }
      }
    }
    val selectedIndices = lines.indices
      .sortedByDescending { idx ->
        val tfScore = lineTokens[idx].sumOf { tokenCounts[it] ?: 0 }
        val leadBonus = if (idx == 0) 2 else 0
        tfScore + leadBonus
      }
      .take(MAX_BULLETS)
      .sorted()

    return selectedIndices.joinToString("\n") { idx ->
      "- ${lines[idx].take(MAX_BULLET_CHARS)}"
    }
  }

  private fun cleanCandidate(raw: String): String =
    raw.trim()
      .replace(BULLET_PREFIX, "")
      .replace(WHITESPACE, " ")
      .trim()

  private fun tokenize(text: String): List<String> =
    text.lowercase()
      .split(NON_WORD_SPLIT)
      .filter { it.length >= 2 }

  companion object {
    const val ACTION = "text.summarize"
    const val MAX_INPUT_CHARS = 10_000
    const val MIN_BULLETS = 3
    const val MAX_BULLETS = 5
    private const val MAX_BULLET_CHARS = 220
    private const val MAX_SUMMARY_CHARS = 1_500
    private const val LONG_LINE_SPLIT_CHARS = 140
    private val SENTENCE_SPLIT = Regex("""(?<=[.!?。])\s+|\s{2,}""")
    private val BULLET_PREFIX = Regex("""^[-*•]+\s*""")
    private val WHITESPACE = Regex("""\s+""")
    private val NON_WORD_SPLIT = Regex("""[\s,.;:!?()\[\]"'“”]+""")
  }
}

/**
 * `followup.list`: read-only aggregation of open tasks, active pending appointment offers, and standing intentions.
 */
class FollowUpListActionHandler(
  private val tasks: TaskRepository,
  private val offers: PendingOfferRepository,
  private val memory: MemoryRepository,
  private val clock: () -> Long,
  private val tzOffsetMinutes: Int = DEFAULT_TZ_OFFSET_MINUTES,
) : ActionHandler {
  override val action: String = ACTION
  override val level: PermissionLevel = PermissionLevel.AUTO

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val now = arguments["nowUtcMs"]?.toLongOrNull() ?: clock()
    val tz = arguments["tzOffsetMinutes"]?.toIntOrNull() ?: tzOffsetMinutes

    val openTasks = tasks.all()
      .map { it.normalized() }
      .filter { it.doneUtcMs == null }
      .sortedWith(compareBy<TaskRecord> { it.dueUtcMs ?: Long.MAX_VALUE }.thenBy { it.createdUtcMs })

    val activeOffers = offers.active(now)

    val intentions = memory.readIntentions().mapNotNull { rec ->
      val parsed = IntentionText.decode(rec.id, rec.text, rec.atEpochMs)
      when {
        parsed == null -> rec.text.lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        parsed.isLive(now) -> "เตือน “${parsed.reminder}” (${IntentionText.whenText(parsed)})"
        else -> null
      }
    }

    if (openTasks.isEmpty() && activeOffers.isEmpty() && intentions.isEmpty()) {
      return ActionResultOutput(ok = true, message = "ไม่มีรายการที่ต้องติดตาม")
    }

    val text = buildString {
      if (openTasks.isNotEmpty()) {
        appendLine("งานค้าง (${openTasks.size}):")
        openTasks.forEach { t ->
          val assignee = (t.assigneeName ?: t.assigneePhone)?.let { " · @$it" }.orEmpty()
          val due = t.dueUtcMs?.let { " · ${ThaiDateFormat.shortDate(TaskRules.dayOf(it, tz))}" }.orEmpty()
          val imp = if (t.important) " [สำคัญ]" else ""
          appendLine("- ${t.title} [${t.status.thai}]$assignee$due$imp")
        }
      }
      if (activeOffers.isNotEmpty()) {
        appendLine("นัดรอยืนยัน (${activeOffers.size}):")
        activeOffers.forEach { o ->
          appendLine("- ${o.title.take(MAX_TITLE_CHARS)} · ${o.detail}")
        }
      }
      if (intentions.isNotEmpty()) {
        appendLine("ความตั้งใจ (${intentions.size}):")
        intentions.forEach { line ->
          appendLine("- $line")
        }
      }
    }.trimEnd()

    return ActionResultOutput(ok = true, message = text)
  }

  companion object {
    const val ACTION = "followup.list"
    private const val MAX_TITLE_CHARS = 60
    private const val DEFAULT_TZ_OFFSET_MINUTES = 7 * 60
  }
}

/**
 * `wiki.lookup`: always [PermissionLevel.CONFIRM] so the user approves leaving the phone before any query goes out.
 * Results strictly carry [Provenance.EXTERNAL].
 */
class WikipediaActionHandler(
  private val client: WikipediaClient,
) : ActionHandler {
  override val action: String = ACTION
  override val level: PermissionLevel = PermissionLevel.CONFIRM

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val query = arguments["query"]?.trim()?.takeIf { it.isNotEmpty() }
      ?: return ActionResultOutput(ok = false, message = "กรุณาระบุหัวข้อที่ต้องการค้นหา")
    val lang = arguments["lang"]?.trim()?.lowercase()?.takeIf { LANG_RULE.matches(it) } ?: "th"

    val result = try {
      client.summary(query, lang)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      return ActionResultOutput(ok = false, message = "ค้นหา Wikipedia ไม่สำเร็จ")
    } ?: return ActionResultOutput(ok = false, message = "ไม่พบข้อมูล Wikipedia สำหรับ \"$query\"")

    require(result.provenance == Provenance.EXTERNAL) { "wikipedia result must carry EXTERNAL provenance" }
    val body = buildString {
      appendLine(result.title)
      appendLine(result.summary)
      append("ที่มา: ${result.sourceUrl} [${result.provenance.key}]")
    }
    return ActionResultOutput(ok = true, message = body)
  }

  companion object {
    const val ACTION = "wiki.lookup"
    private val LANG_RULE = Regex("[a-z]{2,3}")
  }
}
