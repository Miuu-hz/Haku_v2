package com.bbpillow.haku.network.external

/**
 * Pure-Kotlin wire JSON codec for A2A phone-to-PC RPC envelopes (`task.start`, `task.status`,
 * `task.result`, `task.stop`, `workspace.info`, `approval.get`, `approval.respond`) and strict
 * fail-closed response decoding.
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

  fun encodeApprovalRespondRequest(
    taskId: String,
    approvalId: String,
    decision: A2aApprovalDecision,
  ): String = buildString {
    append("{\"v\":").append(A2aTaskLimits.PROTOCOL_VERSION)
    append(",\"op\":").append(ExternalJson.quote(A2aTaskLimits.OP_APPROVAL_RESPOND))
    append(",\"taskId\":").append(ExternalJson.quote(taskId))
    append(",\"approvalId\":").append(ExternalJson.quote(approvalId))
    append(",\"decision\":").append(ExternalJson.quote(decision.wire))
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

    return when {
      hasWorkspace && !hasTask && !hasTasks && !hasResultText && !hasApproval -> {
        @Suppress("UNCHECKED_CAST")
        val wsMap = root["workspace"] as? Map<String, Any?> ?: return null
        val ws = decodeWorkspaceInfo(wsMap) ?: return null
        A2aTaskRpcOutput.WorkspaceInfo(ws)
      }
      hasApproval && !hasTask && !hasTasks && !hasResultText && !hasWorkspace -> {
        @Suppress("UNCHECKED_CAST")
        val apprMap = root["approval"] as? Map<String, Any?> ?: return null
        val appr = decodeApprovalDetail(apprMap) ?: return null
        A2aTaskRpcOutput.ApprovalDetail(appr)
      }
      hasTasks && !hasTask && !hasResultText && !hasWorkspace && !hasApproval -> {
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
      hasTask && !hasTasks && !hasWorkspace && !hasApproval -> {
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
    )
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
    val approvalId = (obj["approvalId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val kind = A2aApprovalKind.fromWire(obj["kind"] as? String) ?: return null
    val tool = (obj["tool"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val relativePath = (obj["relativePath"] as? String)?.takeIf { it.isNotBlank() } ?: return null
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
    val approvalId = (obj["approvalId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val taskId = (obj["taskId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val (wsNameOk, workspaceName) = optionalString(obj, "workspaceName")
    if (!wsNameOk) return null
    val kind = A2aApprovalKind.fromWire(obj["kind"] as? String) ?: return null
    val tool = (obj["tool"] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val relativePath = (obj["relativePath"] as? String)?.takeIf { it.isNotBlank() } ?: return null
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
