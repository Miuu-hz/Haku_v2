package com.bbpillow.haku.surface.tasks

/**
 * The reply part of a task page. It changes while the page is open (a reply arrives, is cleared or rejected)
 * and must not reset what the user is typing, so it travels apart from the form's initial [TaskDraft].
 * Holds a third person's message: never log it.
 */
data class TaskReplyState(
  val text: String? = null,
  val utcMs: Long? = null,
  val app: String? = null,
  val proposedDueDay: String? = null,
  val nextReminderDayText: String? = null,
) {
  companion object {
    fun of(draft: TaskDraft?): TaskReplyState = TaskReplyState(
      text = draft?.replyText,
      utcMs = draft?.replyUtcMs,
      app = draft?.replyApp,
      proposedDueDay = draft?.proposedDueDay,
      nextReminderDayText = draft?.nextReminderDayText,
    )
  }
}
