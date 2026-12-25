package com.bbpillow.haku.task

import com.bbpillow.haku.capture.notification.NotificationAppointmentRule
import com.bbpillow.haku.capture.notification.NotificationApps

/** Incoming chat or SMS notification handed to [TaskMessageMatcher.match]. Pure data, no Android imports. */
data class TaskNotificationInput(
  val packageName: String,
  val appName: String,
  val sender: String,
  val body: String,
  val postedUtcMs: Long,
)

/** Outcome of matching an incoming notification against open tasks. */
sealed interface TaskMatchOutput {
  data class ReplyMatched(
    val taskId: String,
    val replyText: String,
    val replyUtcMs: Long,
    val replyApp: String,
  ) : TaskMatchOutput

  data class NewTaskProposal(
    val tag: String,
    val title: String,
    val sender: String,
    val appName: String,
    val createdUtcMs: Long,
  ) : TaskMatchOutput

  data object Ignored : TaskMatchOutput
}

/**
 * Pure matching of incoming chat/SMS notifications to delegated tasks or `#tag` task proposals.
 * Holds personal data in inputs/outputs: never log values.
 */
object TaskMessageMatcher {
  private val MAIL_PACKAGES: Set<String> = NotificationApps.ALL.filter { it.isMail }.mapTo(HashSet()) { it.packageName }
  private val KNOWN_PACKAGES: Set<String> = NotificationApps.ALL.filterNot { it.isMail }.mapTo(HashSet()) { it.packageName }
  private val SMS_PACKAGES: Set<String> = setOf(
    "com.google.android.apps.messaging",
    "com.samsung.android.messaging",
  )
  private val SMS_CHANNELS: Set<String> = setOf("SMS", "RCS", "SMS/RCS")
  private val TAG_REGEX = Regex("""(?:^|\s)#([A-Za-z0-9ก-๙_-]{2,20})(?=\s|$)""")
  private val BRACKET_CODE_REGEX = Regex("""\[([A-Za-z0-9_-]{2,20})\]""")
  private val WHITESPACE = Regex("""\s+""")
  private val GROUP_SUFFIX_DELIMITERS = charArrayOf('(', '[', '·', '-', ':', '/')

  fun match(input: TaskNotificationInput, allTasks: List<TaskRecord>): TaskMatchOutput {
    val isMail = input.packageName in MAIL_PACKAGES
    if (!isMail && input.packageName !in KNOWN_PACKAGES) return TaskMatchOutput.Ignored
    if (NotificationAppointmentRule.LIVE_STREAM.containsMatchIn(input.body)) return TaskMatchOutput.Ignored
    val cleanedReply = TaskRules.cleanReply(input.body) ?: return TaskMatchOutput.Ignored
    val appName = input.appName.trim().ifEmpty {
      NotificationApps.ALL.first { it.packageName == input.packageName }.name
    }

    val normalizedTasks = allTasks.map { it.normalized() }
    if (isMail) {
      val openMail = normalizedTasks.filter {
        it.doneUtcMs == null && it.sentChannel?.trim()?.equals("MAIL", ignoreCase = true) == true
      }
      val searchText = "${input.sender}\n${input.body}"
      val mailTokens = TAG_REGEX.findAll(searchText).map { it.groupValues[1] }.toList() +
        BRACKET_CODE_REGEX.findAll(searchText).map { it.groupValues[1] }.toList()
      return matchByCode(mailTokens, openMail, cleanedReply, input.postedUtcMs, appName) ?: TaskMatchOutput.Ignored
    }

    val openDelegated = normalizedTasks.filter { it.doneUtcMs == null && it.isDelegated }
    val tagsInBody = TAG_REGEX.findAll(input.body).map { it.groupValues[1] }.toList()

    // (a) #code in body matches an open delegated task across any known/enabled chat app.
    matchByCode(tagsInBody, openDelegated, cleanedReply, input.postedUtcMs, appName)?.let { return it }

    // (b) Sender matches assignee on an open delegated task sent via matching channel/app within 14 days.
    val normSender = normalizePerson(input.sender)
    if (normSender.isNotEmpty()) {
      val candidates = openDelegated.filter { task ->
        // Only an unanswered wait: never overwrite a stored reply or a user-set status.
        if (task.status != TaskStatus.WAITING_REPLY || task.replyText != null) return@filter false
        if (task.assigneeName.isNullOrBlank()) return@filter false
        val sentAt = task.sentUtcMs ?: return@filter false
        val age = input.postedUtcMs - sentAt
        val normAssign = normalizePerson(task.assigneeName)
        if (age !in 0L..TaskRules.REPLY_WINDOW_MS || normAssign.isEmpty()) return@filter false
        if (!appMatches(task, input.packageName)) return@filter false
        if (hasKnownAppPackage(task)) {
          personMatches(normAssign, normSender)
        } else {
          normSender == normAssign
        }
      }
      val match = selectUniqueMatch(candidates)
      if (match != null) {
        return TaskMatchOutput.ReplyMatched(
          taskId = match.id,
          replyText = cleanedReply,
          replyUtcMs = input.postedUtcMs,
          replyApp = appName,
        )
      }
    }

    // (c) Unmatched non-numeric #tag in SMS/RCS apps (Google/Samsung Messages only) -> NewTaskProposal.
    if (input.packageName in SMS_PACKAGES && tagsInBody.isNotEmpty()) {
      val allCodesUpper = normalizedTasks.mapNotNull { it.code?.uppercase() }.toSet()
      val proposalTag = tagsInBody.firstOrNull { tag ->
        !tag.all { it in '0'..'9' } && tag.uppercase() !in allCodesUpper
      }
      if (proposalTag != null) {
        val normalizedTag = proposalTag.uppercase()
        val tokenRegex = Regex("""(?:^|\s)#${Regex.escape(proposalTag)}(?=\s|$)""", RegexOption.IGNORE_CASE)
        val stripped = input.body.replace(tokenRegex, " ").replace(WHITESPACE, " ").trim()
        val cleanTitle = TaskRules.cleanTitle(stripped) ?: TaskRules.cleanTitle(proposalTag) ?: normalizedTag
        val cleanSender = TaskRules.cleanAssignee(input.sender)
          ?: input.sender.trim().take(TaskRules.MAX_ASSIGNEE_CHARS).ifEmpty { appName }
        return TaskMatchOutput.NewTaskProposal(
          tag = normalizedTag,
          title = cleanTitle,
          sender = cleanSender,
          appName = appName,
          createdUtcMs = input.postedUtcMs,
        )
      }
    }

    // (d) Everything else is ignored.
    return TaskMatchOutput.Ignored
  }

  private fun matchByCode(
    tokens: List<String>,
    candidates: List<TaskRecord>,
    cleanedReply: String,
    postedUtcMs: Long,
    appName: String,
  ): TaskMatchOutput.ReplyMatched? {
    for (token in tokens) {
      val match = candidates
        .filter {
          it.status == TaskStatus.WAITING_REPLY &&
            it.replyText == null &&
            it.code != null &&
            it.code.equals(token, ignoreCase = true)
        }
        .maxWithOrNull(MATCH_PRIORITY)
      if (match != null) {
        return TaskMatchOutput.ReplyMatched(
          taskId = match.id,
          replyText = cleanedReply,
          replyUtcMs = postedUtcMs,
          replyApp = appName,
        )
      }
    }
    return null
  }

  private fun hasKnownAppPackage(task: TaskRecord): Boolean {
    val pkg = task.sentAppPackage?.trim()?.takeIf { it.isNotEmpty() }
    return pkg != null && pkg != "share"
  }

  private fun selectUniqueMatch(candidates: List<TaskRecord>): TaskRecord? {
    if (candidates.isEmpty()) return null
    if (candidates.any { !hasKnownAppPackage(it) } && candidates.size > 1) return null
    val best = candidates.maxWithOrNull(MATCH_PRIORITY) ?: return null
    if (candidates.count { MATCH_PRIORITY.compare(it, best) == 0 } > 1) return null
    return best
  }

  private fun appMatches(task: TaskRecord, packageName: String): Boolean {
    val channel = task.sentChannel?.trim()?.uppercase()
    val pkg = task.sentAppPackage?.trim()?.takeIf { it.isNotEmpty() }
    return when {
      pkg == "messages" || pkg in SMS_PACKAGES || channel in SMS_CHANNELS -> packageName in SMS_PACKAGES
      pkg == "share" -> packageName in KNOWN_PACKAGES
      pkg != null -> pkg == packageName
      channel != null -> packageName in KNOWN_PACKAGES
      else -> false
    }
  }

  private fun personMatches(normAssignee: String, normSender: String): Boolean {
    if (normAssignee.isEmpty() || normSender.isEmpty()) return false
    if (normSender == normAssignee) return true
    // Group / display suffix e.g. "คุณบี (ร้านป้าย)" or "คุณบี · ฝ่ายขาย", never a plain space ("บี สมชาย").
    if (normSender.startsWith(normAssignee) && normSender.length > normAssignee.length) {
      val rest = normSender.substring(normAssignee.length).trimStart()
      if (rest.isNotEmpty() && rest[0] in GROUP_SUFFIX_DELIMITERS) return true
    }
    return false
  }

  private fun normalizePerson(raw: String): String {
    var s = raw.trim()
    if (s.startsWith("@")) s = s.drop(1).trim()
    if (s.startsWith("คุณ")) s = s.drop(3).trim()
    return s.lowercase()
  }

  private val MATCH_PRIORITY = Comparator<TaskRecord> { a, b ->
    val aWait = if (a.status == TaskStatus.WAITING_REPLY) 1 else 0
    val bWait = if (b.status == TaskStatus.WAITING_REPLY) 1 else 0
    if (aWait != bWait) return@Comparator aWait.compareTo(bWait)
    val aTime = a.sentUtcMs ?: a.createdUtcMs
    val bTime = b.sentUtcMs ?: b.createdUtcMs
    aTime.compareTo(bTime)
  }
}
