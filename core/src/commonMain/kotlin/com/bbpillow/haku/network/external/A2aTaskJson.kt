package com.bbpillow.haku.network.external

import okio.ByteString.Companion.toByteString

/**
 * Pure-Kotlin wire JSON codec for A2A phone-to-PC RPC envelopes (`task.start`, `task.status`,
 * `task.result`, `task.stop`, `workspace.info`, `approval.get`, `approval.respond`, `section.sync`,
 * `section.forget`, `file.begin`, `file.chunk`) and strict fail-closed response decoding.
 */
object A2aTaskJson {
  private const val MAX_DEPTH = 32

  fun encodeStartRequest(input: A2aTaskStartInput): String = buildString {
    val cleanProject = input.project.trim().ifEmpty { A2aTaskLimits.DEFAULT_PROJECT }
    val cleanPrompt = input.prompt.trim()
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_TASK_START))
    append(",\"clientTaskId\":").append(ExternalJson.quote(input.clientTaskId))
    append(",\"project\":").append(ExternalJson.quote(cleanProject))
    append(",\"mode\":").append(ExternalJson.quote(input.mode.wire))
    append(",\"prompt\":").append(ExternalJson.quote(cleanPrompt))
    input.continueTaskId?.let { append(",\"continueTaskId\":").append(ExternalJson.quote(it)) }
    input.sectionId?.let { append(",\"sectionId\":").append(ExternalJson.quote(it)) }
    if (input.files.isNotEmpty()) {
      append(",\"files\":[")
      input.files.forEachIndexed { idx, file ->
        if (idx > 0) append(',')
        append("{\"fileId\":").append(ExternalJson.quote(file.fileId))
        append(",\"name\":").append(ExternalJson.quote(file.name)).append('}')
      }
      append(']')
    }
    val att = input.attachment
    if (att != null) {
      append(",\"attachment\":{")
      val cleanTitle = att.title?.trim()?.takeIf { it.isNotEmpty() }
      if (cleanTitle != null) {
        append("\"title\":").append(ExternalJson.quote(cleanTitle)).append(',')
      }
      append("\"text\":").append(ExternalJson.quote(att.text))
      append('}')
    }
    append('}')
  }

  fun encodeStatusRequest(taskId: String? = null): String = buildString {
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_TASK_STATUS))
    if (!taskId.isNullOrBlank()) {
      append(",\"taskId\":").append(ExternalJson.quote(taskId))
    }
    append('}')
  }

  fun encodeResultRequest(taskId: String): String = buildString {
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_TASK_RESULT))
    append(",\"taskId\":").append(ExternalJson.quote(taskId))
    append('}')
  }

  fun encodeStopRequest(taskId: String): String = buildString {
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_TASK_STOP))
    append(",\"taskId\":").append(ExternalJson.quote(taskId))
    append('}')
  }

  fun encodeWorkspaceInfoRequest(): String = buildString {
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_WORKSPACE_INFO))
    append('}')
  }

  fun encodeApprovalGetRequest(taskId: String, approvalId: String): String = buildString {
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_APPROVAL_GET))
    append(",\"taskId\":").append(ExternalJson.quote(taskId))
    append(",\"approvalId\":").append(ExternalJson.quote(approvalId))
    append('}')
  }

  /** [diffSha256] is the lowercase hex SHA-256 of the exact `diffText` the user saw ([A2aTaskRules.sha256Hex]). */
  fun encodeApprovalRespondRequest(
    taskId: String,
    approvalId: String,
    decision: A2aApprovalDecision,
    diffSha256: String,
  ): String = buildString {
    require(A2aTaskRules.isSha256Hex(diffSha256)) { "diffSha256 must be 64 lowercase hex chars" }
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_APPROVAL_RESPOND))
    append(",\"taskId\":").append(ExternalJson.quote(taskId))
    append(",\"approvalId\":").append(ExternalJson.quote(approvalId))
    append(",\"decision\":").append(ExternalJson.quote(decision.wire))
    append(",\"diffSha256\":").append(ExternalJson.quote(diffSha256))
    append('}')
  }

  fun encodeQuestionGetRequest(taskId: String, questionId: String): String = buildString {
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_QUESTION_GET))
    append(",\"taskId\":").append(ExternalJson.quote(taskId))
    append(",\"questionId\":").append(ExternalJson.quote(questionId))
    append('}')
  }

  /** Exactly one of [choiceIndex] (>= 0) or [text] (1..1000 chars) must be given. */
  fun encodeQuestionAnswerRequest(
    taskId: String,
    questionId: String,
    choiceIndex: Int? = null,
    text: String? = null,
  ): String = buildString {
    require((choiceIndex == null) != (text == null)) { "exactly one of choiceIndex or text" }
    require(choiceIndex == null || choiceIndex >= 0) { "choiceIndex must be >= 0" }
    require(text == null || text.length in 1..A2aTaskLimits.MAX_QUESTION_TEXT_CHARS) { "text must be 1..1000 chars" }
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_QUESTION_ANSWER))
    append(",\"taskId\":").append(ExternalJson.quote(taskId))
    append(",\"questionId\":").append(ExternalJson.quote(questionId))
    if (choiceIndex != null) append(",\"choiceIndex\":").append(choiceIndex)
    if (text != null) append(",\"text\":").append(ExternalJson.quote(text))
    append('}')
  }

  fun encodeSectionSyncRequest(sections: List<PcSectionCursor>): String = buildString {
    require(sections.size <= A2aTaskLimits.MAX_SECTIONS) {
      "sections size must be <= ${A2aTaskLimits.MAX_SECTIONS}"
    }
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_SECTION_SYNC))
    append(",\"sections\":[")
    sections.forEachIndexed { idx, section ->
      require(A2aTaskRules.isHex32(section.sectionId)) { "sectionId must be 32 lowercase hex chars" }
      require(section.afterSeq >= 0L) { "afterSeq must be >= 0" }
      if (idx > 0) append(',')
      append("{\"sectionId\":").append(ExternalJson.quote(section.sectionId))
      append(",\"afterSeq\":").append(section.afterSeq).append('}')
    }
    append("]}")
  }

  fun encodeSectionForgetRequest(sectionIds: List<String>): String = buildString {
    require(sectionIds.size in 1..A2aTaskLimits.MAX_SECTIONS) {
      "sectionIds size must be 1..${A2aTaskLimits.MAX_SECTIONS}"
    }
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_SECTION_FORGET))
    append(",\"sectionIds\":[")
    sectionIds.forEachIndexed { idx, id ->
      require(A2aTaskRules.isHex32(id)) { "sectionId must be 32 lowercase hex chars" }
      if (idx > 0) append(',')
      append(ExternalJson.quote(id))
    }
    append("]}")
  }

  fun encodeFileBeginRequest(
    fileId: String,
    sectionId: String,
    kind: PcFileKind,
    gzip: Boolean,
    wireBytes: Int,
  ): String = buildString {
    require(A2aTaskRules.isSha256Hex(fileId)) { "fileId must be 64 lowercase hex chars" }
    require(A2aTaskRules.isHex32(sectionId)) { "sectionId must be 32 lowercase hex chars" }
    require(wireBytes > 0) { "wireBytes must be > 0" }
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_FILE_BEGIN))
    append(",\"fileId\":").append(ExternalJson.quote(fileId))
    append(",\"sectionId\":").append(ExternalJson.quote(sectionId))
    append(",\"kind\":").append(ExternalJson.quote(kind.wire))
    append(",\"encoding\":").append(ExternalJson.quote(if (gzip) "gzip" else "none"))
    append(",\"wireBytes\":").append(wireBytes)
    append('}')
  }

  fun encodeFileBeginRequest(sectionId: String, file: PcFilePayload): String =
    encodeFileBeginRequest(file.fileId, sectionId, file.kind, file.gzip, file.bytes.size)

  fun encodeFileChunkRequest(
    fileId: String,
    offset: Int,
    bytes: ByteArray,
    byteOffset: Int = 0,
    byteCount: Int = bytes.size - byteOffset,
  ): String = buildString {
    require(A2aTaskRules.isSha256Hex(fileId)) { "fileId must be 64 lowercase hex chars" }
    require(offset >= 0) { "offset must be >= 0" }
    require(byteOffset >= 0 && byteCount in 1..A2aTaskLimits.FILE_CHUNK_BYTES && byteOffset + byteCount <= bytes.size) {
      "chunk slice must be 1..${A2aTaskLimits.FILE_CHUNK_BYTES} bytes within array bounds"
    }
    val data = bytes.toByteString(offset = byteOffset, byteCount = byteCount).base64()
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_FILE_CHUNK))
    append(",\"fileId\":").append(ExternalJson.quote(fileId))
    append(",\"offset\":").append(offset)
    append(",\"data\":").append(ExternalJson.quote(data))
    append('}')
  }

  /**
   * Parses a raw JSON object string for testing or wire inspection.
   * Returns null on any syntax error, non-object root, excessive nesting, or trailing content.
   */
  internal fun parseJsonObject(rawJson: String): Map<String, Any?>? {
    if (rawJson.isBlank()) return null
    return try {
      Parser(rawJson).parseRootObject()
    } catch (_: ParseException) {
      null
    }
  }

  /**
   * Strictly decodes an A2A RPC response JSON string.
   * Fails closed (`null`) on malformed JSON, wrong field types, missing required fields,
   * or unknown `state` / `proposalState` values without throwing.
   */
  fun decodeResponse(rawJson: String): A2aTaskRpcOutput? {
    val root = parseJsonObject(rawJson) ?: return null
    val version = root["v"] as? Long ?: return null
    if (version != A2aTaskLimits.PROTOCOL_VERSION.toLong()) return null
    val ok = root["ok"] as? Boolean ?: return null

    if (!ok) {
      @Suppress("UNCHECKED_CAST")
      val errObj = root["error"] as? Map<String, Any?> ?: return null
      val code = (errObj["code"] as? String)?.takeIf { it.isNotBlank() } ?: return null
      val message = errObj["message"] as? String ?: return null
      return A2aTaskRpcOutput.Error(A2aTaskErrorOutput(code = code, message = message))
    }

    val hasTask = root.containsKey("task")
    val hasTasks = root.containsKey("tasks")
    val hasResultText = root.containsKey("resultText")
    val hasWorkspace = root.containsKey("workspace")
    val hasApproval = root.containsKey("approval")
    val hasSections = root.containsKey("sections")
    val hasForgotten = root.containsKey("forgotten")
    val hasFile = root.containsKey("file")

    if (root.containsKey("question")) {
      if (!hasTask || hasTasks || hasResultText || hasWorkspace || hasApproval || hasSections || hasForgotten || hasFile) return null
      @Suppress("UNCHECKED_CAST")
      val taskMap = root["task"] as? Map<String, Any?> ?: return null
      val task = decodeTaskSummary(taskMap) ?: return null
      @Suppress("UNCHECKED_CAST")
      val qMap = root["question"] as? Map<String, Any?> ?: return null
      val question = decodeQuestionDetail(qMap) ?: return null
      if (question.taskId != task.taskId) return null
      return A2aTaskRpcOutput.QuestionDetail(task, question)
    }

    return when {
      hasSections && !hasTask && !hasTasks && !hasResultText && !hasWorkspace && !hasApproval && !hasForgotten && !hasFile -> {
        decodeSectionsResponse(root)
      }
      hasForgotten && !hasTask && !hasTasks && !hasResultText && !hasWorkspace && !hasApproval && !hasSections && !hasFile -> {
        decodeForgottenResponse(root)
      }
      hasFile && !hasTask && !hasTasks && !hasResultText && !hasWorkspace && !hasApproval && !hasSections && !hasForgotten -> {
        decodeFileResponse(root)
      }
      hasWorkspace && !hasTask && !hasTasks && !hasResultText && !hasApproval && !hasSections && !hasForgotten && !hasFile -> {
        @Suppress("UNCHECKED_CAST")
        val wsMap = root["workspace"] as? Map<String, Any?> ?: return null
        val ws = decodeWorkspaceInfo(wsMap) ?: return null
        A2aTaskRpcOutput.WorkspaceInfo(ws)
      }
      hasApproval && !hasTask && !hasTasks && !hasResultText && !hasWorkspace && !hasSections && !hasForgotten && !hasFile -> {
        @Suppress("UNCHECKED_CAST")
        val apprMap = root["approval"] as? Map<String, Any?> ?: return null
        val appr = decodeApprovalDetail(apprMap) ?: return null
        A2aTaskRpcOutput.ApprovalDetail(appr)
      }
      hasTasks && !hasTask && !hasResultText && !hasWorkspace && !hasApproval && !hasSections && !hasForgotten && !hasFile -> {
        val rawList = root["tasks"] as? List<*> ?: return null
        val decoded = ArrayList<A2aTaskSummaryRecord>(rawList.size)
        for (item in rawList) {
          @Suppress("UNCHECKED_CAST")
          val map = item as? Map<String, Any?> ?: return null
          val summary = decodeTaskSummary(map) ?: return null
          decoded += summary
        }
        A2aTaskRpcOutput.TaskList(decoded)
      }
      hasTask && !hasTasks && !hasWorkspace && !hasApproval && !hasSections && !hasForgotten && !hasFile -> {
        @Suppress("UNCHECKED_CAST")
        val taskMap = root["task"] as? Map<String, Any?> ?: return null
        val task = decodeTaskSummary(taskMap) ?: return null
        if (hasResultText) {
          val rawResult = root["resultText"]
          if (rawResult != null && rawResult !is String) return null
          A2aTaskRpcOutput.TaskResult(
            A2aTaskResultOutput(
              task = task,
              resultText = rawResult as String?,
            ),
          )
        } else {
          A2aTaskRpcOutput.Task(task)
        }
      }
      else -> null
    }
  }

  private fun decodeTaskSummary(obj: Map<String, Any?>): A2aTaskSummaryRecord? {
    val taskId = (obj["taskId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val (clientTaskIdOk, clientTaskId) = optionalString(obj, "clientTaskId")
    if (!clientTaskIdOk) return null

    val state = A2aTaskState.fromWire(obj["state"] as? String) ?: return null
    val proposalState = A2aProposalState.fromWire(obj["proposalState"] as? String) ?: return null
    val title = obj["title"] as? String ?: return null

    val createdAtMs = (obj["createdAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null
    val (startedOk, startedAtMs) = optionalNonNegativeLong(obj, "startedAtMs")
    if (!startedOk) return null
    val (finishedOk, finishedAtMs) = optionalNonNegativeLong(obj, "finishedAtMs")
    if (!finishedOk) return null

    val outputChars = (obj["outputChars"] as? Long)?.toIntInRange() ?: return null
    val preview = obj["preview"] as? String ?: return null

    val (errorCodeOk, errorCode) = optionalString(obj, "errorCode")
    if (!errorCodeOk) return null
    val (errorMsgOk, errorMessage) = optionalString(obj, "errorMessage")
    if (!errorMsgOk) return null
    val (propMsgOk, proposalMessage) = optionalString(obj, "proposalMessage")
    if (!propMsgOk) return null

    val queuePosition = (obj["queuePosition"] as? Long)?.toIntInRange() ?: return null

    val mode = if (!obj.containsKey("mode")) {
      A2aTaskMode.THINK
    } else {
      A2aTaskMode.fromWire(obj["mode"] as? String) ?: return null
    }
    val (wsNameOk, workspaceName) = optionalString(obj, "workspaceName")
    if (!wsNameOk) return null

    val pendingApproval = if (!obj.containsKey("pendingApproval") || obj["pendingApproval"] == null) {
      null
    } else {
      @Suppress("UNCHECKED_CAST")
      val apprMap = obj["pendingApproval"] as? Map<String, Any?> ?: return null
      decodeApprovalSummary(apprMap) ?: return null
    }

    val approvalCount = if (!obj.containsKey("approvalCount")) {
      0
    } else {
      (obj["approvalCount"] as? Long)?.toIntInRange() ?: return null
    }

    val pendingQuestion = if (!obj.containsKey("pendingQuestion") || obj["pendingQuestion"] == null) {
      null
    } else {
      @Suppress("UNCHECKED_CAST")
      val qMap = obj["pendingQuestion"] as? Map<String, Any?> ?: return null
      decodeQuestionSummary(qMap) ?: return null
    }
    val questionCount = if (!obj.containsKey("questionCount")) {
      0
    } else {
      (obj["questionCount"] as? Long)?.toIntInRange() ?: return null
    }
    val (sectionIdOk, sectionId) = optionalString(obj, "sectionId")
    if (!sectionIdOk) return null
    if (sectionId != null && !A2aTaskRules.isHex32(sectionId)) return null
    val fromPc = if (!obj.containsKey("origin")) {
      false
    } else {
      decodeOrigin(obj["origin"]) ?: return null
    }

    return A2aTaskSummaryRecord(
      taskId = taskId,
      clientTaskId = clientTaskId,
      state = state,
      proposalState = proposalState,
      title = title,
      createdAtMs = createdAtMs,
      startedAtMs = startedAtMs,
      finishedAtMs = finishedAtMs,
      outputChars = outputChars,
      preview = preview,
      errorCode = errorCode,
      errorMessage = errorMessage,
      proposalMessage = proposalMessage,
      queuePosition = queuePosition,
      mode = mode,
      workspaceName = workspaceName,
      pendingApproval = pendingApproval,
      approvalCount = approvalCount,
      pendingQuestion = pendingQuestion,
      questionCount = questionCount,
      sectionId = sectionId,
      fromPc = fromPc,
    )
  }

  private fun decodeSectionsResponse(root: Map<String, Any?>): A2aTaskRpcOutput.Sections? {
    val rawSections = root["sections"] as? List<*> ?: return null
    val more = root["more"] as? Boolean ?: return null
    val updates = ArrayList<PcSectionUpdate>(rawSections.size)
    for (item in rawSections) {
      @Suppress("UNCHECKED_CAST")
      val map = item as? Map<String, Any?> ?: return null
      updates += decodeSectionUpdate(map) ?: return null
    }
    return A2aTaskRpcOutput.Sections(updates = updates, more = more)
  }

  private fun decodeSectionUpdate(obj: Map<String, Any?>): PcSectionUpdate? {
    val sectionId = (obj["sectionId"] as? String)?.takeIf { A2aTaskRules.isHex32(it) } ?: return null
    val known = obj["known"] as? Boolean ?: return null
    val rawTurns = obj["turns"] as? List<*> ?: return null
    val turns = ArrayList<PcSectionTurn>(rawTurns.size)
    for (item in rawTurns) {
      @Suppress("UNCHECKED_CAST")
      val map = item as? Map<String, Any?> ?: return null
      turns += decodeSectionTurn(map) ?: return null
    }
    val rawActive = obj["active"] as? List<*> ?: return null
    val active = ArrayList<A2aTaskSummaryRecord>(rawActive.size)
    for (item in rawActive) {
      @Suppress("UNCHECKED_CAST")
      val map = item as? Map<String, Any?> ?: return null
      active += decodeTaskSummary(map) ?: return null
    }
    return PcSectionUpdate(sectionId = sectionId, known = known, turns = turns, active = active)
  }

  private fun decodeSectionTurn(obj: Map<String, Any?>): PcSectionTurn? {
    val seq = (obj["seq"] as? Long)?.takeIf { it >= 0L } ?: return null
    val taskId = (obj["taskId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val (clientTaskIdOk, clientTaskId) = optionalString(obj, "clientTaskId")
    if (!clientTaskIdOk) return null
    val fromPc = decodeOrigin(obj["origin"]) ?: return null
    val state = A2aTaskState.fromWire(obj["state"] as? String)?.takeIf { it.isTerminal } ?: return null
    val title = obj["title"] as? String ?: return null
    val prompt = obj["prompt"] as? String ?: return null
    val (resultOk, resultText) = optionalString(obj, "resultText")
    if (!resultOk) return null
    val (errOk, errorMessage) = optionalString(obj, "errorMessage")
    if (!errOk) return null
    val finishedAtMs = (obj["finishedAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null
    return PcSectionTurn(
      seq = seq,
      taskId = taskId,
      clientTaskId = clientTaskId,
      fromPc = fromPc,
      state = state,
      title = title,
      prompt = prompt,
      resultText = resultText,
      errorMessage = errorMessage,
      finishedAtMs = finishedAtMs,
    )
  }

  private fun decodeForgottenResponse(root: Map<String, Any?>): A2aTaskRpcOutput.Forgotten? {
    val rawList = root["forgotten"] as? List<*> ?: return null
    val ids = ArrayList<String>(rawList.size)
    for (item in rawList) {
      val id = (item as? String)?.takeIf { A2aTaskRules.isHex32(it) } ?: return null
      ids += id
    }
    return A2aTaskRpcOutput.Forgotten(ids)
  }

  private fun decodeFileResponse(root: Map<String, Any?>): A2aTaskRpcOutput.File? {
    @Suppress("UNCHECKED_CAST")
    val obj = root["file"] as? Map<String, Any?> ?: return null
    val fileId = (obj["fileId"] as? String)?.takeIf { A2aTaskRules.isSha256Hex(it) } ?: return null
    val receivedBytes = (obj["receivedBytes"] as? Long)?.toIntInRange() ?: return null
    val complete = obj["complete"] as? Boolean ?: return null
    return A2aTaskRpcOutput.File(PcFileState(fileId = fileId, receivedBytes = receivedBytes, complete = complete))
  }

  private fun decodeOrigin(raw: Any?): Boolean? = when (raw) {
    "phone" -> false
    "pc" -> true
    else -> null
  }

  private fun decodeWorkspaceInfo(obj: Map<String, Any?>): A2aWorkspaceInfoRecord? {
    val configured = obj["configured"] as? Boolean ?: return null
    val (nameOk, name) = optionalString(obj, "name")
    if (!nameOk) return null
    val rawCaps = obj["capabilities"] as? List<*> ?: return null
    val capabilities = ArrayList<String>(rawCaps.size)
    for (item in rawCaps) {
      val cap = (item as? String)?.takeIf { it.isNotBlank() } ?: return null
      capabilities += cap
    }
    return A2aWorkspaceInfoRecord(
      configured = configured,
      name = name,
      capabilities = capabilities,
    )
  }

  private fun decodeApprovalSummary(obj: Map<String, Any?>): A2aApprovalSummaryRecord? {
    val approvalId = (obj["approvalId"] as? String)?.takeIf { A2aTaskRules.isHex32(it) } ?: return null
    val kind = decodeApprovalKind(obj["kind"]) ?: return null
    val tool = (obj["tool"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val relativePath = decodeRelativePath(obj["relativePath"]) ?: return null
    val isNewFile = obj["isNewFile"] as? Boolean ?: return null
    val linesAdded = (obj["linesAdded"] as? Long)?.toIntInRange() ?: return null
    val linesRemoved = (obj["linesRemoved"] as? Long)?.toIntInRange() ?: return null
    val createdAtMs = (obj["createdAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null
    val expiresAtMs = (obj["expiresAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null

    return A2aApprovalSummaryRecord(
      approvalId = approvalId,
      kind = kind,
      tool = tool,
      relativePath = relativePath,
      isNewFile = isNewFile,
      linesAdded = linesAdded,
      linesRemoved = linesRemoved,
      createdAtMs = createdAtMs,
      expiresAtMs = expiresAtMs,
    )
  }

  private fun decodeApprovalDetail(obj: Map<String, Any?>): A2aApprovalDetailRecord? {
    val approvalId = (obj["approvalId"] as? String)?.takeIf { A2aTaskRules.isHex32(it) } ?: return null
    val taskId = (obj["taskId"] as? String)?.takeIf { A2aTaskRules.isHex32(it) } ?: return null
    val (wsNameOk, rawWorkspaceName) = optionalString(obj, "workspaceName")
    if (!wsNameOk) return null
    if (rawWorkspaceName != null && rawWorkspaceName.length > A2aTaskLimits.MAX_APPROVAL_WORKSPACE_NAME_CHARS) return null
    val workspaceName = rawWorkspaceName?.let { A2aTaskRules.displaySafe(it) }
    val kind = decodeApprovalKind(obj["kind"]) ?: return null
    val tool = (obj["tool"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val relativePath = decodeRelativePath(obj["relativePath"]) ?: return null
    val isNewFile = obj["isNewFile"] as? Boolean ?: return null
    val replaceAll = obj["replaceAll"] as? Boolean ?: return null
    val diffText = (obj["diffText"] as? String)?.takeIf { it.length <= A2aTaskLimits.MAX_APPROVAL_DIFF_CHARS } ?: return null
    val linesAdded = (obj["linesAdded"] as? Long)?.toIntInRange() ?: return null
    val linesRemoved = (obj["linesRemoved"] as? Long)?.toIntInRange() ?: return null
    val (cmdOk, command) = optionalString(obj, "command")
    if (!cmdOk) return null
    val createdAtMs = (obj["createdAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null
    val expiresAtMs = (obj["expiresAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null

    return A2aApprovalDetailRecord(
      approvalId = approvalId,
      taskId = taskId,
      workspaceName = workspaceName,
      kind = kind,
      tool = tool,
      relativePath = relativePath,
      isNewFile = isNewFile,
      replaceAll = replaceAll,
      diffText = diffText,
      linesAdded = linesAdded,
      linesRemoved = linesRemoved,
      command = command,
      createdAtMs = createdAtMs,
      expiresAtMs = expiresAtMs,
    )
  }

  private fun decodeQuestionSummary(obj: Map<String, Any?>): A2aQuestionSummaryRecord? {
    val questionId = (obj["questionId"] as? String)?.takeIf { A2aTaskRules.isHex32(it) } ?: return null
    val createdAtMs = (obj["createdAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null
    val expiresAtMs = (obj["expiresAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null
    return A2aQuestionSummaryRecord(questionId, createdAtMs, expiresAtMs)
  }

  private fun decodeQuestionDetail(obj: Map<String, Any?>): A2aQuestionDetailRecord? {
    val questionId = (obj["questionId"] as? String)?.takeIf { A2aTaskRules.isHex32(it) } ?: return null
    val taskId = (obj["taskId"] as? String)?.takeIf { A2aTaskRules.isHex32(it) } ?: return null
    val text = (obj["text"] as? String)
      ?.takeIf { it.isNotBlank() && it.length <= A2aTaskLimits.MAX_QUESTION_TEXT_CHARS }
      ?: return null
    val rawOptions = obj["options"] as? List<*> ?: return null
    if (rawOptions.size > A2aTaskLimits.MAX_QUESTION_OPTIONS) return null
    val options = ArrayList<String>(rawOptions.size)
    for (item in rawOptions) {
      val opt = (item as? String)?.takeIf { it.isNotBlank() && it.length <= A2aTaskLimits.MAX_QUESTION_OPTION_CHARS }
        ?: return null
      options += A2aTaskRules.displaySafe(opt)
    }
    val allowFreeText = obj["allowFreeText"] as? Boolean ?: return null
    val createdAtMs = (obj["createdAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null
    val expiresAtMs = (obj["expiresAtMs"] as? Long)?.takeIf { it >= 0L } ?: return null
    return A2aQuestionDetailRecord(
      questionId = questionId,
      taskId = taskId,
      text = A2aTaskRules.displaySafe(text),
      options = options,
      allowFreeText = allowFreeText,
      createdAtMs = createdAtMs,
      expiresAtMs = expiresAtMs,
    )
  }

  /** Reads are never owner-approved, so `file_read` fails closed. */
  private fun decodeApprovalKind(raw: Any?): A2aApprovalKind? =
    A2aApprovalKind.fromWire(raw as? String)?.takeIf { it != A2aApprovalKind.FILE_READ }

  private fun decodeRelativePath(raw: Any?): String? =
    (raw as? String)
      ?.takeIf { it.isNotBlank() && it.length <= A2aTaskLimits.MAX_APPROVAL_PATH_CHARS }
      ?.let { A2aTaskRules.displaySafe(it) }

  private fun optionalString(obj: Map<String, Any?>, key: String): Pair<Boolean, String?> {
    if (!obj.containsKey(key)) return true to null
    val raw = obj[key] ?: return true to null
    return if (raw is String) true to raw else false to null
  }

  private fun optionalNonNegativeLong(obj: Map<String, Any?>, key: String): Pair<Boolean, Long?> {
    if (!obj.containsKey(key)) return true to null
    val raw = obj[key] ?: return true to null
    return if (raw is Long && raw >= 0L) true to raw else false to null
  }

  private fun Long.toIntInRange(): Int? =
    if (this in 0L..Int.MAX_VALUE.toLong()) toInt() else null

  private class ParseException : RuntimeException()

  private class Parser(private val s: String) {
    private var i = 0

    fun parseRootObject(): Map<String, Any?> {
      skipWs()
      if (i >= s.length || s[i] != '{') fail()
      val root = parseObject(depth = 0)
      skipWs()
      if (i != s.length) fail()
      return root
    }

    private fun parseValue(depth: Int): Any? {
      skipWs()
      if (i >= s.length) fail()
      return when (s[i]) {
        '{' -> parseObject(depth + 1)
        '[' -> parseArray(depth + 1)
        '"' -> parseString()
        't' -> parseLiteral("true", true)
        'f' -> parseLiteral("false", false)
        'n' -> parseLiteral("null", null)
        '-', in '0'..'9' -> parseNumber()
        else -> fail()
      }
    }

    private fun parseObject(depth: Int): Map<String, Any?> {
      if (depth > MAX_DEPTH) fail()
      expect('{')
      skipWs()
      if (i < s.length && s[i] == '}') {
        i++
        return emptyMap()
      }
      val out = LinkedHashMap<String, Any?>()
      while (true) {
        skipWs()
        val key = parseString()
        skipWs()
        expect(':')
        out[key] = parseValue(depth)
        skipWs()
        if (i >= s.length) fail()
        when (s[i++]) {
          '}' -> return out
          ',' -> Unit
          else -> fail()
        }
      }
    }

    private fun parseArray(depth: Int): List<Any?> {
      if (depth > MAX_DEPTH) fail()
      expect('[')
      skipWs()
      if (i < s.length && s[i] == ']') {
        i++
        return emptyList()
      }
      val out = ArrayList<Any?>()
      while (true) {
        out += parseValue(depth)
        skipWs()
        if (i >= s.length) fail()
        when (s[i++]) {
          ']' -> return out
          ',' -> Unit
          else -> fail()
        }
      }
    }

    private fun parseString(): String {
      expect('"')
      val sb = StringBuilder()
      while (i < s.length) {
        val c = s[i++]
        if (c == '"') return sb.toString()
        if (c.code < 0x20) fail()
        if (c != '\\') {
          sb.append(c)
          continue
        }
        if (i >= s.length) fail()
        when (s[i++]) {
          '"' -> sb.append('"')
          '\\' -> sb.append('\\')
          '/' -> sb.append('/')
          'b' -> sb.append('\b')
          'f' -> sb.append('\u000C')
          'n' -> sb.append('\n')
          'r' -> sb.append('\r')
          't' -> sb.append('\t')
          'u' -> sb.append(parseUnicodeEscape())
          else -> fail()
        }
      }
      fail()
    }

    private fun parseUnicodeEscape(): Char {
      if (i + 4 > s.length) fail()
      var code = 0
      repeat(4) {
        val d = hexDigit(s[i++])
        if (d < 0) fail()
        code = (code shl 4) or d
      }
      return code.toChar()
    }

    private fun hexDigit(c: Char): Int = when (c) {
      in '0'..'9' -> c.code - '0'.code
      in 'a'..'f' -> c.code - 'a'.code + 10
      in 'A'..'F' -> c.code - 'A'.code + 10
      else -> -1
    }

    private fun parseLiteral(expected: String, value: Any?): Any? {
      if (!s.startsWith(expected, i)) fail()
      i += expected.length
      return value
    }

    private fun parseNumber(): Number {
      val start = i
      if (s[i] == '-') i++
      if (i >= s.length) fail()
      if (s[i] == '0') {
        i++
        if (i < s.length && s[i] in '0'..'9') fail()
      } else if (s[i] in '1'..'9') {
        while (i < s.length && s[i] in '0'..'9') i++
      } else {
        fail()
      }
      var isFloat = false
      if (i < s.length && s[i] == '.') {
        isFloat = true
        i++
        if (i >= s.length || s[i] !in '0'..'9') fail()
        while (i < s.length && s[i] in '0'..'9') i++
      }
      if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
        isFloat = true
        i++
        if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
        if (i >= s.length || s[i] !in '0'..'9') fail()
        while (i < s.length && s[i] in '0'..'9') i++
      }
      val raw = s.substring(start, i)
      if (!isFloat) {
        return raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: fail()
      }
      return raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fail()
    }

    private fun skipWs() {
      while (i < s.length) {
        val c = s[i]
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++ else break
      }
    }

    private fun expect(ch: Char) {
      if (i >= s.length || s[i] != ch) fail()
      i++
    }

    private fun fail(): Nothing = throw ParseException()
  }
}
