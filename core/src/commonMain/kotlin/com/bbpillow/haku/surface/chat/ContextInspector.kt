package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.thinking.context.AssembledContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Holds the most recent [AssembledContext] sent to the model so the E5 inspector can show it. */
class LastContextHolder {
  private val _last = MutableStateFlow<AssembledContext?>(null)
  val last: StateFlow<AssembledContext?> = _last.asStateFlow()

  fun record(ctx: AssembledContext) {
    _last.value = ctx
  }

  fun clear() {
    _last.value = null
  }
}
