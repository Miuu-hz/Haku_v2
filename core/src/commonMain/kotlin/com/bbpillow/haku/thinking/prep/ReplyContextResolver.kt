package com.bbpillow.haku.thinking.prep

import com.bbpillow.haku.action.PendingOfferRepository
import com.bbpillow.haku.capture.CaptureEventRepository
import com.bbpillow.haku.capture.appointmentTitle
import com.bbpillow.haku.capture.appointmentsOfDay
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.surface.chat.ChatHistoryStore
import com.bbpillow.haku.surface.chat.TurnSourceRef
import com.bbpillow.haku.task.TaskRepository
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.normalized
import com.bbpillow.haku.thinking.intent.IntentService
import com.bbpillow.haku.thinking.intent.IntentionText

data class ReplyContextItem(
  val ref: TurnSourceRef,
  val text: String,
  val atEpochMs: Long,
  val memoryRef: MemoryRef,
)

/**
 * Resolves [TurnSourceRef]s attached to a proactive brief turn against live stores (falling back to the stored
 * reference summary when a repository is absent or an item has been deleted; cues always resolve from `ref.summary`).
 */
class ReplyContextResolver(
  private val chats: ChatHistoryStore,
  private val tzOffsetMinutes: Int,
  private val tasks: TaskRepository? = null,
  private val intents: IntentService? = null,
  private val offers: PendingOfferRepository? = null,
  private val events: CaptureEventRepository? = null,
) {
  fun resolve(turnId: Long, nowUtcMs: Long): List<ReplyContextItem> =
    chats.refsForTurn(turnId).map { ref -> resolveOne(ref, nowUtcMs) }

  private fun resolveOne(ref: TurnSourceRef, nowUtcMs: Long): ReplyContextItem = when (ref.kind) {
    PrepSourceKind.TASK -> resolveTask(ref, nowUtcMs)
    PrepSourceKind.INTENTION -> resolveIntention(ref, nowUtcMs)
    PrepSourceKind.OFFER -> resolveOffer(ref, nowUtcMs)
    PrepSourceKind.CUE -> resolveCue(ref, nowUtcMs)
    PrepSourceKind.CALENDAR -> resolveCalendar(ref, nowUtcMs)
  }

  private fun resolveTask(ref: TurnSourceRef, nowUtcMs: Long): ReplyContextItem {
    val task = tasks?.find(ref.refId)?.normalized()
    val text = if (task != null) {
      val statusText = if (task.doneUtcMs != null) "เสร็จแล้ว" else task.status.thai
      val dueText = task.dueUtcMs?.let { due ->
        val d = TaskRules.dayOf(due, tzOffsetMinutes)
        val dayStr = "${ThaiDateFormat.shortWeekday(d)} ${ThaiDateFormat.shortDate(d)}"
        if (task.hasDueTime) "$dayStr ${hhmm(due)}" else dayStr
      }
      buildList {
        add("งาน “${task.title}”")
        add(statusText)
        if (dueText != null) add("กำหนด $dueText")
        if (!task.assigneeName.isNullOrBlank()) add("ผู้รับ: ${task.assigneeName}")
      }.joinToString(" · ")
    } else {
      ref.summary
    }
    return ReplyContextItem(
      ref = ref,
      text = text,
      atEpochMs = task?.dueUtcMs ?: task?.createdUtcMs ?: fallbackTime(ref.day, nowUtcMs),
      memoryRef = MemoryRef(MemoryLevel.CORE, "task", ref.refId),
    )
  }

  private fun resolveIntention(ref: TurnSourceRef, nowUtcMs: Long): ReplyContextItem {
    val intention = intents?.all()?.mapNotNull { it.second }?.firstOrNull { it.id == ref.refId }
    val text = if (intention != null) {
      "${IntentionText.whenText(intention)}: “${intention.reminder}”"
    } else {
      ref.summary
    }
    return ReplyContextItem(
      ref = ref,
      text = text,
      atEpochMs = intention?.createdAtMs ?: fallbackTime(ref.day, nowUtcMs),
      memoryRef = MemoryRef(MemoryLevel.INTENTION, "", ref.refId),
    )
  }

  private fun resolveOffer(ref: TurnSourceRef, nowUtcMs: Long): ReplyContextItem {
    val offer = offers?.find(ref.refId)
    val text = if (offer != null) {
      "${offer.detail} “${offer.title}”" + (offer.appName?.let { " (จาก $it)" } ?: "")
    } else {
      ref.summary
    }
    return ReplyContextItem(
      ref = ref,
      text = text,
      atEpochMs = offer?.startUtcMs ?: fallbackTime(ref.day, nowUtcMs),
      memoryRef = MemoryRef(MemoryLevel.CORE, "offer", ref.refId),
    )
  }

  private fun resolveCue(ref: TurnSourceRef, nowUtcMs: Long): ReplyContextItem =
    ReplyContextItem(
      ref = ref,
      text = ref.summary,
      atEpochMs = fallbackTime(ref.day, nowUtcMs),
      memoryRef = MemoryRef(MemoryLevel.CORE, "cue", ref.refId),
    )

  private fun resolveCalendar(ref: TurnSourceRef, nowUtcMs: Long): ReplyContextItem {
    val event = if (events != null && ref.day != null) {
      runCatching { dayStartUtc(ref.day) }.getOrNull()?.let { start ->
        events.appointmentsOfDay(start).firstOrNull { it.id == ref.refId }
      }
    } else {
      null
    }
    val text = if (event != null && ref.day != null) {
      val startHhmm = hhmm(event.timeUtcMs)
      val timeSpan = event.endUtcMs?.let { "$startHhmm–${hhmm(it)}" } ?: startHhmm
      "${ThaiDateFormat.shortWeekday(ref.day)} ${ThaiDateFormat.shortDate(ref.day)} $timeSpan “${event.appointmentTitle()}”"
    } else {
      ref.summary
    }
    val localDay = ref.day ?: MemoryFormat.dayOf(nowUtcMs + tzOffsetMinutes * MIN_MS)
    return ReplyContextItem(
      ref = ref,
      text = text,
      atEpochMs = event?.timeUtcMs ?: fallbackTime(ref.day, nowUtcMs),
      memoryRef = MemoryRef(MemoryLevel.DAILY, localDay, ref.refId),
    )
  }

  private fun hhmm(utcMs: Long): String =
    MemoryFormat.formatUtc(utcMs + tzOffsetMinutes * MIN_MS).substring(11, 16)

  private fun dayStartUtc(day: String): Long =
    requireNotNull(MemoryFormat.parseUtc("${day}T00:00:00.000Z")) { "bad day: $day" } - tzOffsetMinutes * MIN_MS

  private fun fallbackTime(day: String?, nowUtcMs: Long): Long =
    day?.let { runCatching { dayStartUtc(it) }.getOrNull() } ?: nowUtcMs

  private companion object {
    const val MIN_MS = 60_000L
  }
}
