package com.bbpillow.haku

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.platform.LiteRtLocalModel
import com.bbpillow.haku.platform.NanoFallbackLocalModel
import com.bbpillow.haku.platform.notify.HabitReminderWorker
import com.bbpillow.haku.surface.habit.AddMinimumInput
import com.bbpillow.haku.surface.habit.HabitSetupPresenter
import com.bbpillow.haku.surface.habit.HabitSetupUiState
import com.bbpillow.haku.surface.habit.HabitSetupScreen
import com.bbpillow.haku.thinking.ChatBackendKind
import com.bbpillow.haku.thinking.GenerateEvent
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModel
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.ModelConfig
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android host for [HabitSetupScreen]. All [com.bbpillow.haku.goal.GoalStore] access runs off the main thread
 * through [AppGraph.safeIo]; on-device shortening uses the active chat backend when available.
 */
@Composable
internal fun HabitHost(
  graph: AppGraph,
  onBack: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  var state by remember { mutableStateOf(HabitSetupUiState()) }
  var modelAvailable by remember { mutableStateOf(false) }
  var confirmedPlaces by remember { mutableStateOf(emptyList<PlaceRecord>()) }

  LaunchedEffect(Unit) {
    graph.safeIo { places.list().filter { it.confirmed } }?.let { confirmedPlaces = it }
    graph.safeIo { HabitSetupPresenter(goals, ::newHabitId).load() }?.let { state = it }
    val plan = try {
      graph.chatBackend()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }
    modelAvailable = plan != null && plan.decision.kind != ChatBackendKind.NONE
  }

  fun runMutation(block: HabitSetupPresenter.() -> HabitSetupUiState) {
    scope.launch {
      graph.safeIo { HabitSetupPresenter(goals, ::newHabitId).block() }?.let {
        state = it
        HabitReminderWorker.sync(graph.app) // a saved time must wake us today, not after the next app start
      }
    }
  }

  val shorten: (suspend (String) -> String?)? = if (modelAvailable) {
    { text -> shortenWithLocalModel(graph, text, state.editor?.anchor) }
  } else {
    null
  }

  HabitSetupScreen(
    state = state,
    onBack = onBack,
    onToggleExpand = { id -> state = HabitSetupPresenter.toggleExpand(state, id) },
    onChangePerWeek = { id, delta ->
      val snapshot = state
      runMutation { updatePerWeek(snapshot, id, delta) }
    },
    onAnchorChange = { text -> state = HabitSetupPresenter.updateAnchor(state, text) },
    onTinyChange = { text, fromHaku -> state = HabitSetupPresenter.updateTiny(state, text, fromHaku) },
    onSelectCue = { cue -> state = HabitSetupPresenter.selectCue(state, cue) },
    onTimeChange = { value -> state = HabitSetupPresenter.updateTimeValue(state, value) },
    onPlaceChange = { value -> state = HabitSetupPresenter.updatePlaceValue(state, value) },
    onSaveEditor = {
      val snapshot = state
      val today = graph.today(System.currentTimeMillis())
      runMutation { saveEditor(snapshot, today) }
    },
    onClearHabit = { id ->
      val snapshot = state
      runMutation { clearHabit(snapshot, id) }
    },
    onAddMinimum = { input: AddMinimumInput ->
      val snapshot = state
      runMutation { addMinimum(snapshot, input) }
    },
    onShortenTiny = shorten,
    confirmedPlaces = confirmedPlaces,
    contentPadding = FullScreenPadding,
  )
}

private fun newHabitId(): String = UUID.randomUUID().toString()

private suspend fun shortenWithLocalModel(
  graph: AppGraph,
  ruleOrTiny: String,
  anchor: String?,
): String? {
  val plan = try {
    graph.chatBackend()
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    return null
  }
  val prompt = HabitSetupPresenter.tinyPrompt(ruleOrTiny, anchor)
  return when (plan.decision.kind) {
    ChatBackendKind.NONE -> null
    ChatBackendKind.LITERT -> {
      val config = plan.gemmaConfig ?: return null
      graph.warmth.use { generateOnce(LiteRtLocalModel(), config, prompt) }
    }
    ChatBackendKind.GEMINI_NANO -> {
      val config = plan.gemmaConfig ?: graph.llmSettings.load().toModelConfig("", graph.app.cacheDir.path)
      val nano = NanoFallbackLocalModel(
        gemmaConfig = plan.gemmaConfig,
        onNotice = {},
        onNanoSuccess = {},
        onNanoUnavailable = { graph.nanoAvailability.markUnavailable() },
      )
      generateOnce(nano, config, prompt)
    }
  }
}

private suspend fun generateOnce(
  model: LocalModel,
  config: ModelConfig,
  prompt: String,
): String? = try {
  val client = LocalModelClient(model)
  client.load(config)
  val raw = client.generate(GenerateInput(prompt))
    .filterIsInstance<GenerateEvent.Finished>()
    .first()
    .output
    .text
  HabitSetupPresenter.cleanShortenedTiny(raw)
} catch (e: CancellationException) {
  throw e
} catch (e: Exception) {
  logFailure("HakuHabit", "shorten tiny failed", e)
  null
} finally {
  withContext(NonCancellable) { runCatching { model.unload() } }
}
