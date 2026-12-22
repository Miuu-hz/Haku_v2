package com.bbpillow.haku.mail

import com.bbpillow.haku.capture.notification.NotificationApps
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.thinking.prep.NotificationWorkRule
import okio.ByteString.Companion.encodeUtf8

/** Raw fields from a mail notification before filtering or truncation. Untrusted input. */
data class ImportantMailInput(
  val packageName: String,
  val appName: String,
  val sender: String,
  val subject: String,
  val preview: String?,
  val postedUtcMs: Long,
  val tzOffsetMinutes: Int,
)

/** Filtered, length-capped important mail ready for local persistence and display. */
data class ImportantMailDraft(
  val id: String,
  val packageName: String,
  val appName: String,
  val sender: String,
  val subject: String,
  val preview: String,
  val dueDay: String?,
  val urgent: Boolean,
  val capturedUtcMs: Long,
  val expiresUtcMs: Long,
  val category: MailCategory = MailCategory.GENERAL,
) {
  fun toRecord(): ImportantMailRecord = ImportantMailRecord(
    id = id,
    packageName = packageName,
    appName = appName,
    sender = sender,
    subject = subject,
    preview = preview,
    dueDay = dueDay,
    urgent = urgent,
    capturedUtcMs = capturedUtcMs,
    expiresUtcMs = expiresUtcMs,
    category = category,
  )
}

/**
 * Pure RAM-only filter for mail notifications (Gmail, Outlook, Samsung Email).
 * Captures all non-OTP/bank mails, drops summary notifications, keeps promos as [MailCategory.NEWS]
 * without preview, and delegates work-cue and due-day checks to [NotificationWorkRule].
 * Mail text is untrusted data: never logged, never executed, and never sent to a model here.
 */
object ImportantMailRule {
  const val MAX_SENDER_CHARS = NotificationWorkRule.MAX_SENDER_CHARS
  const val MAX_SUBJECT_CHARS = 80
  const val MAX_PREVIEW_CHARS = 200
  private const val MIN_MS = 60_000L
  private const val DAY_MS = 86_400_000L

  val MAIL_APPS: Set<String> = NotificationApps.ALL.filter { it.isMail }.map { it.packageName }.toSet()

  private val CONTROL_CHARS = Regex("[\\u0000-\\u001F\\u007F\\u200B-\\u200F\\u2028-\\u202E\\u2060\\uFEFF]")
  private val WHITESPACE = Regex("\\s+")
  private val PREFIX_SEPARATORS = setOf(':', '-', '–', '—', '·', '|', '/')
  private val SUMMARY_SUBJECT_PATTERN = Regex(
    """^(?:\d+\+?\s+(?:new|unread)\s+messages?|(?:มี)?ข้อความใหม่\s*\d+\+?\s*(?:รายการ|ฉบับ)|\d+\+?\s*ข้อความใหม่)$""",
    RegexOption.IGNORE_CASE,
  )
  private val URGENCY_PATTERN = Regex(
    """(?<!ทาง)ด่วน|\burgent\b|\basap\b|\bimmediately\b|\bcritical\b|\baction\s+required\b|\btime[- ]sensitive\b""",
    RegexOption.IGNORE_CASE,
  )

  fun extract(input: ImportantMailInput): ImportantMailDraft? {
    if (input.packageName !in MAIL_APPS) return null
    val cleanSubject = cleanText(input.subject)
    if (cleanSubject.isBlank() || SUMMARY_SUBJECT_PATTERN.matches(cleanSubject)) return null

    val rawPreview = input.preview?.let(::cleanText).orEmpty()
    val strippedPreview = stripSubjectPrefix(rawPreview, cleanSubject)
    // Combine subject + preview so NotificationWorkRule checks noise and work cues across both.
    val combined = if (strippedPreview.isBlank()) cleanSubject else "$cleanSubject\n$strippedPreview"
    val cleanedCombined = if (strippedPreview.isBlank()) cleanSubject else "$cleanSubject $strippedPreview"

    if (NotificationWorkRule.isOtpOrBankAlert(cleanedCombined)) return null

    val id = mailId(input.packageName, input.sender, input.subject, input.postedUtcMs)
    val cleanAppName = cleanText(input.appName).ifBlank { input.packageName }
    val senderLabel = cleanText(input.sender).ifBlank { cleanAppName }.ifBlank { "ไม่ระบุผู้ส่ง" }.truncateSafe(MAX_SENDER_CHARS)
    val cappedSubject = cleanSubject.truncateSafe(MAX_SUBJECT_CHARS)

    if (NotificationWorkRule.isPromoOrNewsletter(cleanedCombined)) {
      return ImportantMailDraft(
        id = id,
        packageName = input.packageName,
        appName = cleanAppName,
        sender = senderLabel,
        subject = cappedSubject,
        preview = "",
        dueDay = null,
        urgent = false,
        capturedUtcMs = input.postedUtcMs,
        expiresUtcMs = input.postedUtcMs + DAY_MS,
        category = MailCategory.NEWS,
      )
    }

    val cue = NotificationWorkRule.extract(
      packageName = input.packageName,
      appName = input.appName,
      sender = input.sender,
      body = combined,
      postedUtcMs = input.postedUtcMs,
      tzOffsetMinutes = input.tzOffsetMinutes,
    )

    val dueDay = cue?.dueDay ?: NotificationWorkRule.extractDueDay(cleanedCombined, input.postedUtcMs, input.tzOffsetMinutes)
    val postedLocalDay = MemoryFormat.dayOf(input.postedUtcMs + input.tzOffsetMinutes * MIN_MS)
    val tomorrowLocalDay = MemoryFormat.dayOf(
      requireNotNull(MemoryFormat.parseUtc("${postedLocalDay}T00:00:00.000Z")) + DAY_MS,
    )
    val dueSoon = dueDay != null && (dueDay == postedLocalDay || dueDay == tomorrowLocalDay)
    val urgent = dueSoon || URGENCY_PATTERN.containsMatchIn(cleanedCombined)
    val category = MailClassifier.byRule(cleanSubject, strippedPreview, isWork = cue != null)

    return ImportantMailDraft(
      id = id,
      packageName = cue?.packageName ?: input.packageName,
      appName = cue?.appName ?: cleanAppName,
      sender = cue?.senderLabel?.truncateSafe(MAX_SENDER_CHARS) ?: senderLabel,
      subject = cappedSubject,
      preview = strippedPreview.truncateSafe(MAX_PREVIEW_CHARS),
      dueDay = dueDay,
      urgent = urgent,
      capturedUtcMs = cue?.capturedUtcMs ?: input.postedUtcMs,
      expiresUtcMs = input.postedUtcMs + ImportantMailStore.MAX_AGE_MS, // the day view looks back 7 days
      category = category,
    )
  }

  /** Deterministic id from package + sender + subject + posted time so a re-post does not duplicate. */
  fun mailId(packageName: String, sender: String, subject: String, postedUtcMs: Long): String {
    val key = "${packageName.trim()}\u0000${cleanText(sender)}\u0000${cleanText(subject)}\u0000$postedUtcMs"
    return key.encodeUtf8().sha256().hex()
  }

  private fun stripSubjectPrefix(preview: String, subject: String): String {
    if (preview.isEmpty() || subject.isEmpty()) return preview
    if (!preview.startsWith(subject, ignoreCase = true)) return preview
    if (preview.length == subject.length) return ""
    val next = preview[subject.length]
    if (!next.isWhitespace() && next !in PREFIX_SEPARATORS) return preview
    return preview.substring(subject.length).trimStart { it.isWhitespace() || it in PREFIX_SEPARATORS }
  }

  private fun cleanText(raw: String): String =
    raw.replace(CONTROL_CHARS, " ").replace(WHITESPACE, " ").trim()

  private fun String.truncateSafe(maxChars: Int): String {
    if (length <= maxChars) return this
    val cut = take(maxChars - 1).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }.trimEnd()
    return "$cut…"
  }
}
