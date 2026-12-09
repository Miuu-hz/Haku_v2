package com.bbpillow.haku.skill

/** Which of an MCP tool's inputs a 2–4B model is asked to fill. */
object McpToolSlots {
  /** Why a tool cannot be enabled. */
  enum class McpToolRefusal {
    /** More inputs than a small model can be asked for. */
    TOO_MANY,

    /** A required input (a list or group, say) that the model cannot fill: the server would fail every call. */
    UNFILLABLE_REQUIRED,
  }

  /** [refusal] non-null = the tool cannot be enabled. */
  data class Choice(val slots: List<SkillSlot>, val refusal: McpToolRefusal? = null) {
    val tooMany: Boolean get() = refusal == McpToolRefusal.TOO_MANY
    val refused: Boolean get() = refusal != null
  }

  /**
   * A tool within [SkillRecord.MAX_SLOTS] keeps its inputs as they are. Over the limit, a read-only tool can still work
   * from its required inputs plus the first optional ones: leaving an optional filter out only widens the answer. A tool
   * that may change something stays refused, because a left-out option could change what the command does.
   *
   * @param stringSlots the inputs the model can fill, in the server's order.
   * @param inputCount every input the tool declares, of any type.
   * @param requiredCount how many of those are required, of any type.
   */
  fun choose(stringSlots: List<SkillSlot>, inputCount: Int, requiredCount: Int, readOnly: Boolean): Choice {
    val max = SkillRecord.MAX_SLOTS
    val required = stringSlots.filter { it.required }
    // a required input the model cannot fill (an array or object) would fail on the server every time
    if (required.size < requiredCount) return Choice(stringSlots.take(max), McpToolRefusal.UNFILLABLE_REQUIRED)
    if (inputCount <= max && stringSlots.size <= max) return Choice(stringSlots)
    if (readOnly && required.size <= max) {
      return Choice(required + stringSlots.filterNot { it.required }.take(max - required.size))
    }
    return Choice(stringSlots.take(max), McpToolRefusal.TOO_MANY)
  }
}
