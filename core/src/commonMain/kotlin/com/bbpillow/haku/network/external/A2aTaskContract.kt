package com.bbpillow.haku.network.external

import com.bbpillow.haku.page.PageContextSource
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.editor.GraphemeBoundary
import com.bbpillow.haku.page.editor.PageEditorState
import okio.ByteString.Companion.encodeUtf8

/** Execution mode of a PC-side A2A task on the shared wire protocol. */
enum class A2aTaskMode(val wire: String) {
  THINK("think"),
  WORKSPACE("workspace"),

  /** The PC folder, but the PC only lists, reads and searches it. Booked jobs use it. */
  READ("read"),
  ;

  companion object {
    fun fromWire(value: String?): A2aTaskMode? =
      if (value == null) null else entries.firstOrNull { it.wire == value }
  }
}

/** Lifecycle state of a PC-side A2A task on the shared wire protocol. */
enum class A2aTaskState(val wire: String) {
  QUEUED("queued"),
  RUNNING("running"),
  WAITING_APPROVAL("waiting_approval"),
  WAITING_ANSWER("waiting_answer"),
  DONE("done"),
  FAILED("failed"),
  STOPPED("stopped"),
  ;

  val isTerminal: Boolean
    get() = this == DONE || this == FAILED || this == STOPPED

  val isActive: Boolean
    get() = this == QUEUED || this == RUNNING || this == WAITING_APPROVAL || this == WAITING_ANSWER

  companion object {
    fun fromWire(value: String?): A2aTaskState? =
      if (value == null) null else entries.firstOrNull { it.wire == value }
  }
}

/** Type of workspace action awaiting user approval on the phone. */
enum class A2aApprovalKind(val wire: String) {
  FILE_EDIT("file_edit"),
  FILE_WRITE("file_write"),
  /** Known wire value only; reads are never owner-approved, so the decoder rejects it (fail closed). */
  FILE_READ("file_read"),
  ;

  companion object {
    fun fromWire(value: String?): A2aApprovalKind? =
      if (value == null) null else entries.firstOrNull { it.wire == value }
  }
}

/** User decision returned from the phone for a pending workspace approval request. */
enum class A2aApprovalDecision(val wire: String) {
  ALLOW("allow"),
  DENY("deny"),
  ;

  companion object {
    fun fromWire(value: String?): A2aApprovalDecision? =
      if (value == null) null else entries.firstOrNull { it.wire == value }
  }
}

/** Delivery state of the resulting PC-to-phone note proposal for a finished task. */
enum class A2aProposalState(val wire: String) {
  NONE("none"),
  SENDING("sending"),
  NEEDS_CONSENT("needs_consent"),
  DELIVERED("delivered"),
  PENDING_DELIVERY("pending_delivery"),
  FAILED("failed"),
  ;

  val isInFlight: Boolean
    get() = this == SENDING || this == NEEDS_CONSENT

  companion object {
    fun fromWire(value: String?): A2aProposalState? =
      if (value == null) null else entries.firstOrNull { it.wire == value }
  }
}

/** Optional page or text attachment bundled into an outbound `task.start` request. */
data class A2aTaskAttachmentInput(
  val title: String? = null,
  val text: String,
)

/** One file attached to an outbound `task.start` within a section. */
data class A2aFileRef(
  val fileId: String,
  val name: String,
)

/** Input payload for initiating a PC-side A2A task (`task.start`). */
data class A2aTaskStartInput(
  val clientTaskId: String,
  val prompt: String,
  val project: String = A2aTaskLimits.DEFAULT_PROJECT,
  val attachment: A2aTaskAttachmentInput? = null,
  val mode: A2aTaskMode = A2aTaskMode.THINK,
  /** A finished task the PC should carry on from; the PC keeps these in RAM only. */
  val continueTaskId: String? = null,
  val sectionId: String? = null,
  val files: List<A2aFileRef> = emptyList(),
)

/** Compact approval metadata embedded in [A2aTaskSummaryRecord] while `state == WAITING_APPROVAL`. */
data class A2aApprovalSummaryRecord(
  val approvalId: String,
  val kind: A2aApprovalKind,
  val tool: String,
  val relativePath: String,
  val isNewFile: Boolean = false,
  val linesAdded: Int = 0,
  val linesRemoved: Int = 0,
  val createdAtMs: Long,
  val expiresAtMs: Long,
)

/** Full approval payload fetched via `approval.get` before prompting biometric consent. */
data class A2aApprovalDetailRecord(
  val approvalId: String,
  val taskId: String,
  val workspaceName: String? = null,
  val kind: A2aApprovalKind,
  val tool: String,
  val relativePath: String,
  val isNewFile: Boolean = false,
  val replaceAll: Boolean = false,
  val diffText: String,
  val linesAdded: Int = 0,
  val linesRemoved: Int = 0,
  val command: String? = null,
  val createdAtMs: Long,
  val expiresAtMs: Long,
)

/** Compact pending-question metadata embedded in [A2aTaskSummaryRecord] while `state == WAITING_ANSWER`. */
data class A2aQuestionSummaryRecord(
  val questionId: String,
  val createdAtMs: Long,
  val expiresAtMs: Long,
)

/** Full question payload fetched via `question.get`. [text] and [options] are already [A2aTaskRules.displaySafe]. */
data class A2aQuestionDetailRecord(
  val questionId: String,
  val taskId: String,
  val text: String,
  val options: List<String> = emptyList(),
  val allowFreeText: Boolean = true,
  val createdAtMs: Long,
  val expiresAtMs: Long,
)

/** Configured PC workspace status returned by `workspace.info`. */
data class A2aWorkspaceInfoRecord(
  val configured: Boolean,
  val name: String? = null,
  val capabilities: List<String> = emptyList(),
)

/** Shared wire summary record for one A2A task (`TaskSummary`). */
data class A2aTaskSummaryRecord(
  val taskId: String,
  val clientTaskId: String? = null,
  val state: A2aTaskState,
  val proposalState: A2aProposalState = A2aProposalState.NONE,
  val title: String,
  val createdAtMs: Long,
  val startedAtMs: Long? = null,
  val finishedAtMs: Long? = null,
  val outputChars: Int = 0,
  val preview: String = "",
  val errorCode: String? = null,
  val errorMessage: String? = null,
  val proposalMessage: String? = null,
  val queuePosition: Int = 0,
  val mode: A2aTaskMode = A2aTaskMode.THINK,
  val workspaceName: String? = null,
  val pendingApproval: A2aApprovalSummaryRecord? = null,
  val approvalCount: Int = 0,
  val pendingQuestion: A2aQuestionSummaryRecord? = null,
  val questionCount: Int = 0,
  val sectionId: String? = null,
  val fromPc: Boolean = false,
)

/** Phone sync cursor for one section sent in `section.sync`. */
data class PcSectionCursor(
  val sectionId: String,
  val afterSeq: Long,
)

/** One finished task turn buffered on the PC for a section. */
data class PcSectionTurn(
  val seq: Long,
  val taskId: String,
  val clientTaskId: String? = null,
  val fromPc: Boolean = false,
  val state: A2aTaskState,
  val title: String,
  val prompt: String,
  val resultText: String? = null,
  val errorMessage: String? = null,
  val finishedAtMs: Long,
)

/** Per-section delta and active tasks returned by `section.sync`. */
data class PcSectionUpdate(
  val sectionId: String,
  val known: Boolean,
  val turns: List<PcSectionTurn> = emptyList(),
  val active: List<A2aTaskSummaryRecord> = emptyList(),
)

/** Wire kind for files uploaded into a section. */
enum class PcFileKind(val wire: String) {
  TEXT("text"),
  IMAGE("image"),
  ;

  companion object {
    fun fromWire(value: String?): PcFileKind? =
      if (value == null) null else entries.firstOrNull { it.wire == value }
  }
}

/** Prepared wire file ready for `file.begin` / `file.chunk` upload. */
class PcFilePayload(
  val fileId: String,
  val name: String,
  val kind: PcFileKind,
  val gzip: Boolean,
  val bytes: ByteArray,
)

/** Upload progress returned by `file.begin` and `file.chunk`. */
data class PcFileState(
  val fileId: String,
  val receivedBytes: Int,
  val complete: Boolean,
)

/** Full or partial task result returned by `task.result`. */
data class A2aTaskResultOutput(
  val task: A2aTaskSummaryRecord,
  val resultText: String?,
)

/** Structured RPC error returned when `ok == false`. */
data class A2aTaskErrorOutput(
  val code: String,
  val message: String,
)

/** Decoded RPC response envelope from PC hub `/phone/task/<sessionId>`. */
sealed interface A2aTaskRpcOutput {
  data class Task(val task: A2aTaskSummaryRecord) : A2aTaskRpcOutput
  data class TaskList(val tasks: List<A2aTaskSummaryRecord>) : A2aTaskRpcOutput
  data class TaskResult(val result: A2aTaskResultOutput) : A2aTaskRpcOutput
  data class WorkspaceInfo(val workspace: A2aWorkspaceInfoRecord) : A2aTaskRpcOutput
  data class ApprovalDetail(val approval: A2aApprovalDetailRecord) : A2aTaskRpcOutput
  data class QuestionDetail(val task: A2aTaskSummaryRecord, val question: A2aQuestionDetailRecord) : A2aTaskRpcOutput
  data class Sections(val updates: List<PcSectionUpdate>, val more: Boolean) : A2aTaskRpcOutput
  data class Forgotten(val sectionIds: List<String>) : A2aTaskRpcOutput
  data class File(val file: PcFileState) : A2aTaskRpcOutput
  data class Error(val error: A2aTaskErrorOutput) : A2aTaskRpcOutput
}

/** Fail-closed result of preparing a Haku page as an outbound A2A task attachment. */
sealed interface A2aPageAttachmentOutput {
  data class Ready(
    val pageId: String,
    val attachment: A2aTaskAttachmentInput,
    val truncated: Boolean = false,
  ) : A2aPageAttachmentOutput

  data class Locked(val pageId: String) : A2aPageAttachmentOutput
  data class NotFound(val pageId: String) : A2aPageAttachmentOutput
  data class Empty(val pageId: String) : A2aPageAttachmentOutput
}

/** Exact outbound preview shown to the user before sending a task to the PC. */
data class A2aTaskPreviewOutput(
  val prompt: String,
  val attachmentTitle: String?,
  val attachmentText: String?,
  val outboundText: String,
  val totalChars: Int,
)

/** Shared wire protocol constants and size ceilings for A2A tasks. */
object A2aTaskLimits {
  const val PROTOCOL_VERSION = 1

  const val OP_TASK_START = "task.start"
  const val OP_TASK_STATUS = "task.status"
  const val OP_TASK_RESULT = "task.result"
  const val OP_TASK_STOP = "task.stop"
  const val OP_WORKSPACE_INFO = "workspace.info"
  const val OP_APPROVAL_GET = "approval.get"
  const val OP_APPROVAL_RESPOND = "approval.respond"
  const val OP_QUESTION_GET = "question.get"
  const val OP_QUESTION_ANSWER = "question.answer"
  const val OP_SECTION_SYNC = "section.sync"
  const val OP_SECTION_FORGET = "section.forget"
  const val OP_FILE_BEGIN = "file.begin"
  const val OP_FILE_CHUNK = "file.chunk"

  const val ERROR_QUESTION_EXPIRED = "question_expired"
  /** The PC no longer remembers [A2aTaskStartInput.continueTaskId]. */
  const val ERROR_CONTINUE_NOT_FOUND = "continue_not_found"
  const val ERROR_FILE_NOT_FOUND = "file_not_found"
  const val ERROR_FILE_TOO_LARGE = "file_too_large"
  const val ERROR_FILE_REJECTED = "file_rejected"

  const val DEFAULT_PROJECT = "all"

  const val MAX_PROMPT_CHARS = 12_000
  const val MAX_ATTACHMENT_CHARS = 36_000
  const val MAX_COMBINED_CHARS = 48_000
  const val PREVIEW_CHARS = 600

  const val MAX_CLIENT_TASK_ID_CHARS = 64
  const val MAX_ATTACHMENT_TITLE_CHARS = 120
  const val MAX_TITLE_CHARS = 80
  const val MAX_RECENT_TASKS = 20
  const val MAX_ACTIVE_TASKS = 5

  const val MAX_FILES = 8
  const val MAX_FILE_NAME_CHARS = 120
  const val MAX_SECTIONS = 50
  const val MAX_SYNC_REPLY_BYTES = 120_000
  const val FILE_CHUNK_BYTES = 131_072
  const val MAX_TEXT_WIRE_BYTES = 1_048_576
  const val MAX_TEXT_UNZIPPED_BYTES = 1_048_576
  const val MAX_IMAGE_WIRE_BYTES = 3_145_728
  const val SECTION_TRUNCATION_SUFFIX = "\n\n…(ตัดทอนบางส่วน ดูฉบับเต็มได้บนคอม)"

  const val MAX_APPROVAL_DIFF_CHARS = 32_000
  const val MAX_APPROVALS_PER_TASK = 20
  const val APPROVAL_TIMEOUT_MS = 90_000L
  const val MAX_APPROVAL_PATH_CHARS = 512
  const val MAX_APPROVAL_WORKSPACE_NAME_CHARS = 120

  const val MAX_QUESTION_TEXT_CHARS = 1_000
  const val MAX_QUESTION_OPTIONS = 4
  const val MAX_QUESTION_OPTION_CHARS = 80
  const val MAX_QUESTIONS_PER_TASK = 5
  const val QUESTION_TIMEOUT_MS = 300_000L
}

/** Pure-Kotlin validation, outbound preview assembly, and fail-closed page attachment preparation. */
object A2aTaskRules {
  private val CLIENT_TASK_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")

  private val HEX32_REGEX = Regex("^[0-9a-f]{32}$")
  private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
  private const val REPLACEMENT = '\uFFFD'

  /** True for exactly 32 lowercase hex characters (task / approval / question / section ids). */
  fun isHex32(value: String): Boolean = HEX32_REGEX.matches(value)

  /** True for exactly 64 lowercase hex characters (SHA-256 hex digest). */
  fun isSha256Hex(value: String): Boolean = SHA256_HEX_REGEX.matches(value)

  /** Short display tag derived from [sectionId], e.g. `#A3F91C`. */
  fun sectionLabel(sectionId: String): String = "#" + sectionId.take(6).uppercase()

  /** Lowercase hex SHA-256 of [text] encoded as UTF-8 (the exact `diffText` received). */
  fun sha256Hex(text: String): String = text.encodeUtf8().sha256().hex()

  /**
   * Replaces control characters (except `\n` and `\t`) and bidi / zero-width characters with a visible
   * U+FFFD so remote text (file names, questions) cannot spoof other text on screen.
   */
  fun displaySafe(text: String): String {
    if (text.none { isUnsafeDisplayChar(it) }) return text
    return buildString(text.length) {
      for (c in text) append(if (isUnsafeDisplayChar(c)) REPLACEMENT else c)
    }
  }

  private fun isUnsafeDisplayChar(c: Char): Boolean = when {
    c == '\n' || c == '\t' -> false
    c.isISOControl() -> true
    c in '\u200B'..'\u200F' -> true
    c in '\u202A'..'\u202E' -> true
    c in '\u2066'..'\u2069' -> true
    c == '\uFEFF' -> true
    else -> false
  }

  /** Returns null when [input] satisfies all wire constraints, or a descriptive reason otherwise. */
  fun validateInput(input: A2aTaskStartInput): String? {
    if (!CLIENT_TASK_ID_REGEX.matches(input.clientTaskId)) {
      return "Invalid clientTaskId format."
    }
    if (input.continueTaskId != null && !isHex32(input.continueTaskId)) {
      return "Invalid continueTaskId format."
    }
    if (input.sectionId != null && !isHex32(input.sectionId)) {
      return "Invalid sectionId format."
    }
    if (input.files.isNotEmpty()) {
      if (input.sectionId == null) {
        return "Files require a sectionId."
      }
      if (input.files.size > A2aTaskLimits.MAX_FILES) {
        return "Files exceed ${A2aTaskLimits.MAX_FILES}."
      }
      val seen = HashSet<String>(input.files.size)
      for (file in input.files) {
        if (!isSha256Hex(file.fileId)) {
          return "Invalid fileId format."
        }
        if (file.name.isBlank() || file.name.length > A2aTaskLimits.MAX_FILE_NAME_CHARS) {
          return "File name must be 1..${A2aTaskLimits.MAX_FILE_NAME_CHARS} characters."
        }
        if (!seen.add(file.fileId)) {
          return "Duplicate fileId."
        }
      }
    }
    if (input.project.isBlank()) {
      return "Project must not be blank."
    }
    val trimmedPrompt = input.prompt.trim()
    if (trimmedPrompt.isEmpty()) {
      return "Prompt must not be blank."
    }
    if (trimmedPrompt.length > A2aTaskLimits.MAX_PROMPT_CHARS) {
      return "Prompt exceeds ${A2aTaskLimits.MAX_PROMPT_CHARS} characters."
    }
    val att = input.attachment
    if (att != null) {
      val cleanTitle = att.title?.trim()
      if (cleanTitle != null && cleanTitle.length > A2aTaskLimits.MAX_ATTACHMENT_TITLE_CHARS) {
        return "Attachment title exceeds ${A2aTaskLimits.MAX_ATTACHMENT_TITLE_CHARS} characters."
      }
      if (att.text.isBlank()) {
        return "Attachment text must not be blank."
      }
      if (att.text.length > A2aTaskLimits.MAX_ATTACHMENT_CHARS) {
        return "Attachment text exceeds ${A2aTaskLimits.MAX_ATTACHMENT_CHARS} characters."
      }
      if (trimmedPrompt.length + att.text.length > A2aTaskLimits.MAX_COMBINED_CHARS) {
        return "Combined prompt and attachment exceed ${A2aTaskLimits.MAX_COMBINED_CHARS} characters."
      }
    }
    return null
  }

  /** Builds the exact outbound text preview and character count shown to the user before sending. */
  fun buildPreview(input: A2aTaskStartInput): A2aTaskPreviewOutput {
    val cleanPrompt = input.prompt.trim()
    val att = input.attachment
    val cleanTitle = att?.title?.trim()?.takeIf { it.isNotEmpty() }
    val outboundText = buildString {
      append(cleanPrompt)
      if (att != null) {
        append("\n\n")
        if (cleanTitle != null && !att.text.startsWith("# $cleanTitle")) {
          append("# ").append(cleanTitle).append("\n\n")
        }
        append(att.text)
      }
    }
    return A2aTaskPreviewOutput(
      prompt = cleanPrompt,
      attachmentTitle = cleanTitle,
      attachmentText = att?.text,
      outboundText = outboundText,
      totalChars = outboundText.length,
    )
  }

  /**
   * Renders [pageId] to markdown for an A2A attachment if and only if [PageContextSource.mayLeave] allows it.
   * Fail-closed: locked pages and SUMMARY pages with any locked/missing source return [A2aPageAttachmentOutput.Locked].
   */
  fun preparePageAttachment(
    pages: PageRepository,
    pageId: String,
    maxChars: Int = A2aTaskLimits.MAX_ATTACHMENT_CHARS,
  ): A2aPageAttachmentOutput {
    if (pageId.isBlank()) return A2aPageAttachmentOutput.NotFound(pageId)
    val page = pages.page(pageId) ?: return A2aPageAttachmentOutput.NotFound(pageId)
    if (!PageContextSource(pages).mayLeave(page)) {
      return A2aPageAttachmentOutput.Locked(page.id)
    }
    val blocks = pages.blocks(page.id)
    val markdown = PageEditorState(pageId = page.id, title = page.title, blocks = blocks)
      .toMarkdown(includeTitle = true)
      .trim()
    if (markdown.isBlank()) {
      return A2aPageAttachmentOutput.Empty(page.id)
    }
    val effectiveMax = maxChars.coerceAtLeast(0)
    val clipped = truncateGraphemeSafe(markdown, effectiveMax)
    if (clipped.isBlank()) {
      return A2aPageAttachmentOutput.Empty(page.id)
    }
    val cleanTitle = page.title.trim()
      .takeIf { it.isNotEmpty() }
      ?.let { truncateGraphemeSafe(it, A2aTaskLimits.MAX_ATTACHMENT_TITLE_CHARS) }
      ?.takeIf { it.isNotEmpty() }
    return A2aPageAttachmentOutput.Ready(
      pageId = page.id,
      attachment = A2aTaskAttachmentInput(title = cleanTitle, text = clipped),
      truncated = clipped.length < markdown.length,
    )
  }

  /** Truncates [text] to at most [maxChars] UTF-16 code units without splitting any grapheme cluster. */
  fun truncateGraphemeSafe(text: String, maxChars: Int): String {
    if (maxChars <= 0) return ""
    if (text.length <= maxChars) return text
    var pos = 0
    while (pos < maxChars) {
      val next = GraphemeBoundary.nextGraphemeEnd(text, pos)
      if (next > maxChars) break
      pos = next
    }
    return text.substring(0, pos)
  }
}
