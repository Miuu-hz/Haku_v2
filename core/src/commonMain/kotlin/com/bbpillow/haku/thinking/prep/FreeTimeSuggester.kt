package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.normalized
import com.bbpillow.haku.thinking.intent.Intention
import com.bbpillow.haku.thinking.intent.IntentionText

/** Source category for a free-time work suggestion. */
enum class SuggestionSource {
  TASK_DUE_SOON,
  TASK_IMPORTANT,
  WAITING_REPLY,
  TASK_OLD,
  INTENTION,
  CUE,
}

/** One suggested work block placed inside a [FreeSlot]. */
data class FreeTimeSuggestion(
  val key: String,
  val title: String,
  val reason: String,
  val slot: FreeSlot,
  val startUtcMs: Long,
  val endUtcMs: Long,
  val source: SuggestionSource,
)

/**
 * Deterministic ranker that fills free-day slots with open tasks (and optional live cues/intentions).
 * Ranking order: due within [DUE_SOON_DAYS] days > important > waiting reply follow-up > oldest > cue > intention.
 */
object FreeTimeSuggester {
  const val DEFAULT_MAX_SUGGESTIONS = 3
  const val DEFAULT_BLOCK_MINUTES = 60
  const val DUE_SOON_DAYS = 7

  private const val RANK_DUE_SOON = 0
  private const val RANK_IMPORTANT = 1
  private const val RANK_WAITING_REPLY = 2
  private const val RANK_OLD = 3
  private const val RANK_CUE = 4
  private const val RANK_INTENTION = 5

  fun suggest(
    freeDay: FreeDay,
    tasks: List<TaskRecord>,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
    snoozedKeys: Set<String> = emptySet(),
    max: Int = DEFAULT_MAX_SUGGESTIONS,
    blockMinutes: Int = DEFAULT_BLOCK_MINUTES,
    intentions: List<Intention> = emptyList(),
    cues: List<NotificationCueRecord> = emptyList(),
  ): List<FreeTimeSuggestion> {
    if (freeDay.slots.isEmpty() || max <= 0 || blockMinutes <= 0) return emptyList()

    val targetEpochDay = FreeSlotFinder.parseEpochDay(freeDay.day)
    val targetAnchorMs = TaskRules.dueOfDay(freeDay.day, tzOffsetMinutes)
    val dayStartUtcMs = FreeSlotFinder.dayStartUtc(freeDay.day, tzOffsetMinutes)

    val taskCandidates = tasks
      .map { it.normalized() }
      .filter { it.doneUtcMs == null && "task:${it.id}" !in snoozedKeys }
      // a delegated task not sent yet (e.g. an appointment invite) is someone else's job, not a work block for the user
      .filterNot { it.isDelegated && it.sentUtcMs == null }
      .map { toTaskCandidate(it, nowUtcMs, tzOffsetMinutes, targetEpochDay, targetAnchorMs) }
    val cueCandidates = toCueCandidates(cues, nowUtcMs, snoozedKeys)
    val intentionCandidates = toIntentionCandidates(intentions, nowUtcMs, snoozedKeys)

    val ranked = (taskCandidates + cueCandidates + intentionCandidates).sortedWith(
      compareBy<RankedCandidate>(
        { it.rankGroup },
        { it.sortPrimary },
        { it.sortSecondary },
        { it.sortTertiary },
        { it.tieId },
      ),
    )

    return fillSlots(freeDay.slots, ranked, dayStartUtcMs, max, blockMinutes)
  }

  private fun toTaskCandidate(
    task: TaskRecord,
    nowUtcMs: Long,
    tzOffsetMinutes: Int,
    targetEpochDay: Long,
    targetAnchorMs: Long,
  ): RankedCandidate {
    val key = "task:${task.id}"
    if (isWaitingReply(task)) {
      val assignee = task.assigneeName!!.trim()
      val title = if (task.title.startsWith("ตามงาน")) task.title else "ตามงาน ${task.title}"
      return RankedCandidate(
        key = key,
        title = title,
        reason = "ส่งให้ $assignee แล้วยังไม่ตอบ",
        source = SuggestionSource.WAITING_REPLY,
        rankGroup = RANK_WAITING_REPLY,
        sortPrimary = task.sentUtcMs!!,
        sortSecondary = task.createdUtcMs,
        sortTertiary = 0L,
        tieId = task.id,
      )
    }

    val dueUtcMs = task.dueUtcMs
    if (dueUtcMs != null) {
      val dueDay = TaskRules.dayOf(dueUtcMs, tzOffsetMinutes)
      val dueEpochDay = FreeSlotFinder.parseEpochDay(dueDay)
      if (dueEpochDay <= targetEpochDay + DUE_SOON_DAYS) {
        val prefix = if (dueEpochDay < targetEpochDay) "เลยกำหนด" else "ครบกำหนด"
        return RankedCandidate(
          key = key,
          title = task.title,
          reason = "$prefix ${formatShortDay(dueDay)}",
          source = SuggestionSource.TASK_DUE_SOON,
          rankGroup = RANK_DUE_SOON,
          sortPrimary = dueUtcMs,
          sortSecondary = quadrantOrder(TaskRules.quadrantOf(task, targetAnchorMs)).toLong(),
          sortTertiary = task.createdUtcMs,
          tieId = task.id,
        )
      }
    }

    if (task.important) {
      val reason = dueUtcMs?.let {
        "สำคัญ · กำหนด ${formatShortDay(TaskRules.dayOf(it, tzOffsetMinutes))}"
      } ?: "สำคัญ ยังไม่มีกำหนด"
      return RankedCandidate(
        key = key,
        title = task.title,
        reason = reason,
        source = SuggestionSource.TASK_IMPORTANT,
        rankGroup = RANK_IMPORTANT,
        sortPrimary = dueUtcMs ?: Long.MAX_VALUE,
        sortSecondary = task.createdUtcMs,
        sortTertiary = 0L,
        tieId = task.id,
      )
    }

    val ageDays = ((nowUtcMs - task.createdUtcMs).coerceAtLeast(0L) / FreeSlotFinder.DAY_MS).toInt()
    val reason = if (ageDays >= 1) "ค้างมา $ageDays วัน" else "ยังไม่ได้เริ่ม"
    return RankedCandidate(
      key = key,
      title = task.title,
      reason = reason,
      source = SuggestionSource.TASK_OLD,
      rankGroup = RANK_OLD,
      sortPrimary = task.createdUtcMs,
      sortSecondary = 0L,
      sortTertiary = 0L,
      tieId = task.id,
    )
  }

  private fun toCueCandidates(
    cues: List<NotificationCueRecord>,
    nowUtcMs: Long,
    snoozedKeys: Set<String>,
  ): List<RankedCandidate> = cues
    .filter { it.expiresUtcMs > nowUtcMs && "cue:${it.id}" !in snoozedKeys && it.actionSummary.isNotBlank() }
    .map { cue ->
      val reason = cue.dueDay?.let { "จาก ${cue.senderLabel} · ${formatShortDay(it)}" } ?: "จาก ${cue.senderLabel}"
      RankedCandidate(
        key = "cue:${cue.id}",
        title = cue.actionSummary,
        reason = reason,
        source = SuggestionSource.CUE,
        rankGroup = RANK_CUE,
        sortPrimary = cue.dueDay?.let { FreeSlotFinder.parseEpochDay(it) } ?: Long.MAX_VALUE,
        sortSecondary = -cue.capturedUtcMs,
        sortTertiary = 0L,
        tieId = cue.id,
      )
    }

  private fun toIntentionCandidates(
    intentions: List<Intention>,
    nowUtcMs: Long,
    snoozedKeys: Set<String>,
  ): List<RankedCandidate> = intentions
    .filter { it.isLive(nowUtcMs) && "intention:${it.id}" !in snoozedKeys && it.reminder.isNotBlank() }
    .map { intention ->
      RankedCandidate(
        key = "intention:${intention.id}",
        title = intention.reminder,
        reason = IntentionText.whenText(intention),
        source = SuggestionSource.INTENTION,
        rankGroup = RANK_INTENTION,
        sortPrimary = intention.expiresAtMs,
        sortSecondary = intention.createdAtMs,
        sortTertiary = 0L,
        tieId = intention.id,
      )
    }

  private fun fillSlots(
    slots: List<FreeSlot>,
    ranked: List<RankedCandidate>,
    dayStartUtcMs: Long,
    max: Int,
    blockMinutes: Int,
  ): List<FreeTimeSuggestion> {
    val out = mutableListOf<FreeTimeSuggestion>()
    var candidateIdx = 0
    for (parentSlot in slots.sortedBy { it.startMinute }) {
      var cursor = parentSlot.startMinute
      while (out.size < max && candidateIdx < ranked.size && cursor + blockMinutes <= parentSlot.endMinute) {
        val candidate = ranked[candidateIdx++]
        val blockEnd = cursor + blockMinutes
        val blockSlot = FreeSlot(day = parentSlot.day, startMinute = cursor, endMinute = blockEnd)
        out += FreeTimeSuggestion(
          key = candidate.key,
          title = candidate.title,
          reason = candidate.reason,
          slot = blockSlot,
          startUtcMs = dayStartUtcMs + cursor * FreeSlotFinder.MIN_MS,
          endUtcMs = dayStartUtcMs + blockEnd * FreeSlotFinder.MIN_MS,
          source = candidate.source,
        )
        cursor = blockEnd
      }
      if (out.size >= max || candidateIdx >= ranked.size) break
    }
    return out
  }

  private fun isWaitingReply(task: TaskRecord): Boolean =
    !task.assigneeName.isNullOrBlank() && task.sentUtcMs != null && task.replyUtcMs == null

  private fun quadrantOrder(q: TaskQuadrant): Int = when (q) {
    TaskQuadrant.IMPORTANT_URGENT -> 0
    TaskQuadrant.URGENT -> 1
    TaskQuadrant.IMPORTANT -> 2
    TaskQuadrant.SOMEDAY -> 3
  }

  private fun formatShortDay(day: String): String =
    "${ThaiDateFormat.shortWeekday(day)} ${ThaiDateFormat.shortDate(day)}"

  private data class RankedCandidate(
    val key: String,
    val title: String,
    val reason: String,
    val source: SuggestionSource,
    val rankGroup: Int,
    val sortPrimary: Long,
    val sortSecondary: Long,
    val sortTertiary: Long,
    val tieId: String,
  )
}
