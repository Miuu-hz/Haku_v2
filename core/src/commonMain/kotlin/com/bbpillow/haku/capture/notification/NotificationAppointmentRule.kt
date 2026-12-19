package com.bbpillow.haku.capture.notification

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.ActionRequestInput
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.thinking.appointment.AppointmentParser

/**
 * P5.8 level-0 filter: one chat notification (or one piece of selected text) in, at most one `calendar.add` offer out.
 * Pure rules in RAM (no model, no I/O, no Store): the text is parsed and dropped, only the returned [ActionRequestInput]
 * (title + times) goes on to the action gate, and nothing is written until the user taps add.
 *
 * Date anchor is [NotificationTextEvent.postedUtcMs] (when the message was sent), never the wall clock, so "พรุ่งนี้"
 * sent at 23:59 and read the next morning still means the day after it was sent. [nowUtcMs] is used only to drop
 * appointments that are already over.
 *
 * Not thread-safe (the recent-offer guard): call from one thread, as the notification listener does.
 */
// ponytail: the guard is a plain bounded list; no timestamps, the oldest key simply falls out after RECENT_OFFER_MAX offers.
class NotificationAppointmentRule(private val nowUtcMs: () -> Long) {
  private val recentKeys = ArrayDeque<String>()

  /**
   * Notification path. [NotificationTextEvent.text] is `"<title>\n<body>"`; the first line (sender / group name) is
   * dropped so a name never ends up in the appointment title. Null = not an allowlisted chat app, our own app, not an
   * appointment, already past, or the same offer was made recently.
   */
  fun offer(
    event: NotificationTextEvent,
    tzOffsetMinutes: Int,
    origin: ActionOrigin = ActionOrigin.NOTIFICATION_RULE,
  ): ActionRequestInput? {
    if (origin == ActionOrigin.SHARED_TEXT) {
      return build(event.text, event.postedUtcMs, tzOffsetMinutes, ActionOrigin.SHARED_TEXT)
    }
    if (event.sourceApp == OWN_PACKAGE || event.sourceApp !in CHAT_APPS) return null
    val body = event.text.substringAfter('\n', event.text)
    if (LIVE_STREAM.containsMatchIn(body)) return null // "เจอกันในไลฟ์ 2 ทุ่ม" is a broadcast, not the user's appointment
    val request = build(body, event.postedUtcMs, tzOffsetMinutes, origin) ?: return null
    if (request.dedupeKey in recentKeys) return null
    recentKeys.addLast(request.dedupeKey)
    if (recentKeys.size > RECENT_OFFER_MAX) recentKeys.removeFirst()
    return request
  }

  /** Selected / shared text the user chose themselves: any source app, no re-post guard, origin SHARED_TEXT. */
  fun offerSelected(event: NotificationTextEvent, tzOffsetMinutes: Int): ActionRequestInput? =
    offer(event, tzOffsetMinutes, ActionOrigin.SHARED_TEXT)

  private fun build(text: String, anchorUtcMs: Long, tzOffsetMinutes: Int, origin: ActionOrigin): ActionRequestInput? {
    // any app can hand over any length (PROCESS_TEXT is exported): an appointment fits well inside this
    val parsed = AppointmentParser.parse(text.take(MAX_TEXT_CHARS), anchorUtcMs, tzOffsetMinutes) ?: return null
    val draft = parsed.copy(title = shortTitle(parsed.title))
    if (draft.startUtcMs <= nowUtcMs()) return null
    return ActionRequestInput(
      action = CALENDAR_ADD,
      arguments = buildMap {
        put("title", draft.title)
        put("startUtcMs", draft.startUtcMs.toString())
        put("endUtcMs", draft.endUtcMs.toString())
        if (draft.allDay) put("allDay", "true")
      },
      title = draft.title,
      detail = detailOf(draft.startUtcMs, draft.endUtcMs, tzOffsetMinutes, draft.allDay),
      origin = origin,
      dedupeKey = "$CALENDAR_ADD:${titleKey(draft.title)}|${draft.startUtcMs}",
    )
  }

  // Same labels as surface/chat/AppointmentCommand: "<weekday> <date> · <start>–<end>".
  private fun detailOf(startUtcMs: Long, endUtcMs: Long, tzOffsetMinutes: Int, allDay: Boolean = false): String {
    val startLocalMs = startUtcMs + tzOffsetMinutes * 60_000L
    val endLocalMs = endUtcMs + tzOffsetMinutes * 60_000L
    val startDay = MemoryFormat.dayOf(startLocalMs)
    return if (allDay) {
      val lastDay = MemoryFormat.dayOf(endLocalMs - 1L)
      val dayLabel = if (startDay == lastDay) {
        "${ThaiDateFormat.shortWeekday(startDay)} ${ThaiDateFormat.shortDate(startDay)}"
      } else {
        val (sY, sM, sD) = startDay.split('-').map { it.toInt() }
        val (lY, lM, lD) = lastDay.split('-').map { it.toInt() }
        if (sY == lY && sM == lM) {
          "$sD–$lD ${ThaiDateFormat.shortDate(startDay).substringAfter(' ')}"
        } else {
          "${ThaiDateFormat.shortDate(startDay)}–${ThaiDateFormat.shortDate(lastDay)}"
        }
      }
      "$dayLabel · ทั้งวัน"
    } else {
      val dayLabel = "${ThaiDateFormat.shortWeekday(startDay)} ${ThaiDateFormat.shortDate(startDay)}"
      val startHhmm = MemoryFormat.formatUtc(startLocalMs).substring(11, 16)
      val endHhmm = MemoryFormat.formatUtc(endLocalMs).substring(11, 16)
      "$dayLabel · $startHhmm–$endHhmm"
    }
  }

  companion object {
    const val CALENDAR_ADD = "calendar.add"
    const val OWN_PACKAGE = "com.bbpillow.haku"
    const val MAX_TEXT_CHARS = 2_000
    const val MAX_TITLE_CHARS = 60
    private const val MIN_CUT_CHARS = 30
    private const val TITLE_KEY_CHARS = 24
    private val QUOTED = Regex("""“([\s\S]+)”""")
    private val MENTION = Regex("""^\s*มีผู้กล่าวถึงคุณ|@\S+""")
    private val JOINERS = setOf('\uFE0F', '\u200D')

    /** A name that fits a calendar row: a long group post keeps its opening words, not the whole message. */
    fun shortTitle(raw: String): String {
      val clean = raw.replace(MENTION, " ").map { if (it.isSurrogate() || it in JOINERS || it in '\u2600'..'\u27BF') ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim().ifEmpty { raw.trim() }
      if (clean.length <= MAX_TITLE_CHARS) return clean
      val head = clean.take(MAX_TITLE_CHARS - 1)
      return head.take(head.lastIndexOf(' ').takeIf { it >= MIN_CUT_CHARS } ?: head.length).trim() + "…"
    }

    /** A stored line such as ชนกับ “…” 09:00–10:00 with the quoted name cut the same way; the times after it stay. */
    fun shortQuoted(line: String): String = QUOTED.replace(line) { "“${shortTitle(it.groupValues[1])}”" }

    /** The opening letters: a post sent again with an edited list of names is still the same appointment. */
    private fun titleKey(title: String) = title.filter(Char::isLetterOrDigit).take(TITLE_KEY_CHARS)

    fun isSameTitle(a: String, b: String): Boolean = titleKey(shortTitle(a)) == titleKey(shortTitle(b))

    /** Live-stream announcements (shop / page / creator broadcasts): never offered from notifications. */
    // ponytail: keyword list; widen it from real notifications that slip through
    val LIVE_STREAM = Regex("""ไลฟ์|ถ่ายทอดสด|สตรีม|\blive\b""", RegexOption.IGNORE_CASE)

    /** How many recent offer keys the re-post guard remembers. */
    const val RECENT_OFFER_MAX = 20

    /** The only apps whose notifications could ever be read; each still needs the user's own switch ([NotificationAppsRepository]). */
    // ponytail: mail feeds work cues only; add mail here when appointment offers from email are wanted
    val CHAT_APPS: Set<String> = NotificationApps.ALL.filterNot { it.isMail }.map { it.packageName }.toSet()

    /** Social apps that also post likes, follows and posts: only their real messages may become offers. */
    val MESSAGE_ONLY_APPS: Set<String> = NotificationApps.ALL.filter { it.messageOnly }.map { it.packageName }.toSet()
  }
}
