package com.bbpillow.haku.surface.chat

import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.action.ActionProposalRecord
import com.bbpillow.haku.action.CalendarAddArgs
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.page.PageCitationRef
import com.bbpillow.haku.page.PageCitationTarget
import com.bbpillow.haku.skill.MentionOption
import com.bbpillow.haku.skill.MentionParser
import com.bbpillow.haku.skill.SkillRecord
import com.bbpillow.haku.skill.ToolSource
import com.bbpillow.haku.surface.action.ActionCard
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.components.hakuShadow
import com.bbpillow.haku.surface.settings.ModelManagerPresenter
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone
import kotlinx.coroutines.delay

/** One question and its answer; [answer] = null while Haku is still looking, [partial] is the text so far while [answer] == null. */
data class ChatTurn(val question: String, val answer: ChatAnswerOutput?, val partial: String = "", val progress: String = "")

/** Offered on an empty chat: what the chat can do, then questions the diary alone can answer. */
val ChatSuggestions = listOf("/help วิธีใช้", "ครั้งล่าสุดที่ไปร้านกาแฟคือเมื่อไร", "เมื่อวานไปไหนมา", "อาทิตย์ที่แล้วไปไหนบ้าง")

/** "ลองถาม" for a chat pinned to one page: questions about the page, not the diary. */
val PageChatSuggestions = listOf("สรุปหน้านี้", "มีงานอะไรค้างบ้าง", "ใครต้องทำอะไร")

/**
 * Screen 3 of haku-mockup.html: black question bubbles, white answer cards whose source lines carry a date chip
 * (tap = open that day's timeline), and a pill input. [engineLabel] shows the active model's short name or
 * "ยังไม่มีโมเดล" when none is ready; tapping it opens the LLM settings page. State-hoisted: the caller runs ChatPresenter.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
  turns: List<ChatTurn>,
  engineLabel: String,
  onAsk: (String) -> Unit,
  onSwitchRoute: (String, ChatRoute) -> Unit = { _, _ -> },
  onStop: () -> Unit = {},
  onNewTopic: () -> Unit = {},
  resumeTitle: String? = null,
  onResume: () -> Unit = {},
  hasHistory: Boolean = false,
  onOpenHistory: () -> Unit = {},
  onOpenDay: (String) -> Unit,
  /** "ส่งถึง": the main chat only. A page-pinned sheet and another agent folder talk to Haku alone. */
  showTargets: Boolean = false,
  onOpenPcTasks: () -> Unit = {},
  /** Files picked for the PC and not sent yet; the button shows while "คอมของฉัน" is picked. */
  pcFiles: List<ChatFileChip> = emptyList(),
  readingFile: Boolean = false,
  onPickFile: () -> Unit = {},
  onRemoveFile: (Int) -> Unit = {},
  /** The reference number this topic shares with the PC, once it has one. */
  pcSectionLabel: String? = null,
  onOpenTalk: () -> Unit = {},
  topics: List<ChatTopicSummary> = emptyList(),
  openTopicId: Long? = null,
  topicDateLabel: (Long) -> String = { "" },
  onOpenTopic: (Long) -> Unit = {},
  onDeleteTopic: (Long) -> Unit = {},
  runningTasks: List<RunningPcTask> = emptyList(),
  onStopTask: (String) -> Unit = {},
  readOnly: Boolean = false,
  onBackToMain: (() -> Unit)? = null,
  onOpenLlmSettings: () -> Unit = {},
  onAddAppointment: (Int) -> Unit = {},
  onDismissAppointment: (Int) -> Unit = {},
  /** Week 2: gate proposals by id (cards under skill answers) and the skills the `/` `@` popup can offer. */
  actions: Map<String, ActionProposalRecord> = emptyMap(),
  onConfirmAction: (String) -> Unit = {},
  onDismissAction: (String) -> Unit = {},
  mentionSkills: List<SkillRecord> = emptyList(),
  /** MCP server host -> display name, for the `@` popup rows. */
  mentionServiceNames: Map<String, String> = emptyMap(),
  onRefreshTool: (ChatTurn) -> Unit = {},
  tzOffsetMinutes: Int = 0,
  nowUtcMs: () -> Long = { 0L },
  /** Name of the tab the sheet floats over ("โน้ต", "วันนี้"…); shown as "หน้านี้: …". */
  contextLabel: String? = null,
  suggestions: List<String> = ChatSuggestions,
  /** "ถามจากหมวด" chips (plan M1); empty hides the row. Picked ones answer from those categories' pages only. */
  scopeOptions: List<ChatScopeOption> = emptyList(),
  scope: Set<String> = emptySet(),
  onToggleScope: (String) -> Unit = {},
  /** A page cited as `[n]` was tapped. */
  onOpenPage: (String) -> Unit = {},
  /** An attachment cited as `[n]` was tapped; null falls back to [onOpenPage]. */
  onOpenAttachment: ((PageCitationTarget.Attachment) -> Unit)? = null,
  /** Agent folders (P3.9) for the header switcher; empty hides it. */
  folders: List<ChatScopeOption> = emptyList(),
  folderId: String? = null,
  onSelectFolder: (String) -> Unit = {},
  /** "นำเข้าไฟล์ AGENT.md" in the switcher; null hides it. */
  onImportFolder: (() -> Unit)? = null,
  /** "ส่งออกไฟล์ AGENT.md" for the active folder in the switcher; null hides it. */
  onExportFolder: (() -> Unit)? = null,
  /** Folders the user added (built-ins cannot be deleted); the switcher offers "ลบแฟ้มนี้" on the current one. */
  deletableFolders: Set<String> = emptySet(),
  onDeleteFolder: (String) -> Unit = {},
  /** "งานที่จองให้ AI": after the last turn, or above the suggestions of a new chat; null hides it. */
  jobCard: (@Composable () -> Unit)? = null,
  /** The PC's question or approval request: at the end of the conversation, above the suggestions of a new chat; null hides it. */
  pcPrompt: (@Composable () -> Unit)? = null,
  replyingToPreview: String? = null,
  onReplyToTurn: (ChatTurn) -> Unit = {},
  onCancelReply: () -> Unit = {},
  /** A tutorial page id picked on the /help card. */
  onTutorial: (String) -> Unit = {},
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  onBack: () -> Unit,
) {
  val clipboard = LocalClipboardManager.current
  // TextFieldValue, not String: a picked mention must leave the cursor after it
  var draft by remember { mutableStateOf(TextFieldValue("")) }
  val busy = turns.lastOrNull()?.answer == null && turns.isNotEmpty()
  val keyboard = LocalSoftwareKeyboardController.current
  // keyboard closes on send: with it open the turn list is squeezed to nothing and the answer would stay hidden
  var target by rememberSaveable { mutableStateOf(ChatTarget.HAKU) }
  val sendTo = if (showTargets) target else ChatTarget.HAKU
  val send = {
    val text = draft.text.trim().ifEmpty { if (sendTo == ChatTarget.PC && pcFiles.isNotEmpty()) FILES_ONLY_PROMPT else "" }
    if (text.isNotEmpty() && !busy && !readingFile) {
      keyboard?.hide()
      onAsk(ChatTargets.message(sendTo, text))
      draft = TextFieldValue("")
      if (target == ChatTarget.JOB) target = ChatTarget.HAKU // one booking at a time; the PC stays picked for follow-ups
    }
  }
  val mentions = remember(draft.text, mentionSkills, mentionServiceNames) { MentionParser.options(draft.text, mentionSkills, mentionServiceNames) }
  val list = rememberLazyListState()
  // Follow the answer until the user scrolls away; reaching the end again, or asking again, resumes it. A long answer is
  // one list item, so "the last item is visible" stays true while reading it and cannot tell the two apart.
  var following by remember { mutableStateOf(true) }
  LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) following = false } }
  LaunchedEffect(list) { snapshotFlow { list.canScrollForward }.collect { if (!it) following = true } }

  // Typing an answer on the prompt card: the chat's own input makes room, or the keyboard squeezes the card to nothing.
  var promptFocused by remember { mutableStateOf(false) }
  val answeringPrompt = pcPrompt != null && promptFocused && WindowInsets.ime.getBottom(LocalDensity.current) > 0
  val foldedTopics = remember(topics, openTopicId) {
    if (openTopicId == null) emptyList() else topics.filter { it.id != openTopicId }
  }
  var showAllTopics by rememberSaveable { mutableStateOf(false) }
  val showNewTopic = !readOnly && onBackToMain == null && turns.isNotEmpty() && !busy
  val showHeaderRow = folders.size > 1 || engineLabel == ModelManagerPresenter.NO_MODEL_LABEL

  // Keyboard open: lift the input above it; the nav padding counts as already-consumed space so there is no double gap.
  Column(modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding).imePadding()) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      AskSheetHeader(
        contextLabel = contextLabel,
        onClose = onBack,
        engineLabel = engineLabel,
        hasHistory = hasHistory,
        busy = busy,
        showTargets = showTargets,
        showNewTopic = showNewTopic,
        newTopicLabel = if (openTopicId != null) "＋ เรื่องใหม่" else "เรื่องใหม่",
        onNewTopic = onNewTopic,
        backToMainLabel = if (onBackToMain != null && !readOnly) "กลับแชทหลัก" else null,
        onBackToMain = onBackToMain,
        onOpenHistory = onOpenHistory,
        onOpenLlmSettings = onOpenLlmSettings,
        onOpenPcTasks = onOpenPcTasks,
        onImportFolder = onImportFolder,
      )
      if (showHeaderRow) {
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (folders.size > 1) {
            FolderPicker(
              folders,
              folderId,
              enabled = !busy,
              onSelect = onSelectFolder,
              onExport = onExportFolder,
              canDelete = { it in deletableFolders },
              onDelete = onDeleteFolder,
            )
          }
          if (engineLabel == ModelManagerPresenter.NO_MODEL_LABEL) {
            CapsuleButton(
              text = engineLabel,
              onClick = onOpenLlmSettings,
              outline = true,
              onClickLabel = "AI ในเครื่อง",
            )
          }
        }
      }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
      val isWide = maxWidth >= 600.dp
      val visibleFolded = if (foldedTopics.size > FOLDED_SHOWN && !showAllTopics) foldedTopics.takeLast(FOLDED_SHOWN) else foldedTopics
      val hasOlderButton = foldedTopics.size > FOLDED_SHOWN && !showAllTopics
      val hasOpenTopicRow = openTopicId != null && turns.isNotEmpty()
      val turnOffset = if (!isWide && openTopicId != null) {
        (if (hasOlderButton) 1 else 0) + visibleFolded.size + (if (hasOpenTopicRow) 1 else 0)
      } else {
        0
      }
      // the topic rows above the turns can arrive after the turns, and come and go when the phone is folded
      LaunchedEffect(turnOffset) {
        if (turns.isNotEmpty() && following) list.scrollToItem(turnOffset + turns.lastIndex, Int.MAX_VALUE)
      }
      LaunchedEffect(turns.size) {
        if (turns.isNotEmpty()) {
          following = true
          list.animateScrollToItem(turnOffset + turns.lastIndex)
        }
      }
      LaunchedEffect(turns.lastOrNull()?.partial, turns.lastOrNull()?.answer) {
        if (turns.isNotEmpty() && following) {
          // /help is a tall card read from its first topic: show its top, not the end like a streaming answer
          val offset = if (ChatHelp.query(turns.last().question) != null) 0 else Int.MAX_VALUE
          list.scrollToItem(turnOffset + turns.lastIndex, offset)
        }
      }
      // To the top of the prompt, not its end: a tall card would hide the question itself. It sits after the turns and the job card.
      LaunchedEffect(pcPrompt != null, turns.size) {
        if (pcPrompt != null && turns.isNotEmpty() && following) {
          list.scrollToItem(turnOffset + turns.size + if (jobCard != null) 1 else 0)
        }
      }

      Row(Modifier.fillMaxSize()) {
        if (isWide && openTopicId != null) {
          TopicSidebar(
            topics = topics.asReversed(), // the newest on top: this column starts at its top
            openId = openTopicId,
            running = runningTasks,
            dateLabel = topicDateLabel,
            onOpen = onOpenTopic,
            onDelete = if (busy) null else onDeleteTopic,
          )
          Box(Modifier.fillMaxHeight().width(1.dp).background(HakuColors.Line))
        }
        Column(
          Modifier
            .weight(1f)
            .fillMaxHeight()
            .then(if (isWide && openTopicId != null) Modifier.padding(start = 16.dp) else Modifier),
        ) {
          Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
              if (!isWide && openTopicId != null) {
                if (hasOlderButton) {
                  item(key = "older_topics") {
                    OlderTopicsButton(foldedTopics.size - FOLDED_SHOWN) { following = false; showAllTopics = true }
                  }
                }
                items(visibleFolded, key = { "topic_${it.id}" }) { topic ->
                  TopicRow(
                    title = topic.title,
                    meta = topicDateLabel(topic.lastAtMs),
                    open = false,
                    badge = topicBadge(topic.id, topic.lastSource, openTopicId, runningTasks),
                    onClick = { onOpenTopic(topic.id) },
                    onDelete = if (busy) null else { { onDeleteTopic(topic.id) } },
                  )
                }
                if (hasOpenTopicRow) {
                  val openTitle = topics.firstOrNull { it.id == openTopicId }?.title
                    ?: turns.firstOrNull { it.question.isNotBlank() }?.let { ChatTargets.read(it.question).second }
                    ?: turns.firstOrNull()?.answer?.text?.lineSequence()?.firstOrNull().orEmpty()
                  val canDeleteOpen = !busy && topics.any { it.id == openTopicId }
                  item(key = "open_topic") {
                    TopicRow(
                      title = openTitle,
                      meta = "ตอนนี้",
                      open = true,
                      badge = topicBadge(openTopicId, null, openTopicId, runningTasks),
                      onClick = { onOpenTopic(openTopicId) },
                      onDelete = if (canDeleteOpen) { { onDeleteTopic(openTopicId) } } else null,
                    )
                  }
                }
              }
              if (turns.isEmpty()) {
                if (resumeTitle != null && openTopicId == null && !readOnly) {
                  item {
                    SurfaceCard(
                      Modifier.fillMaxWidth().clip(HakuRadius.Card).clickable(role = Role.Button, onClick = onResume),
                      padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("ต่อเรื่องเมื่อกี้", style = MaterialTheme.typography.labelSmall, color = HakuColors.Muted)
                        Text(
                          text = resumeTitle,
                          style = MaterialTheme.typography.bodyMedium,
                          color = HakuColors.Ink,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                      }
                    }
                  }
                }
                // before the job card: a new chat opens at the top, and the prompt is on a countdown
                if (pcPrompt != null) item(key = PC_PROMPT_KEY) { Box(Modifier.onFocusChanged { promptFocused = it.hasFocus }) { pcPrompt() } }
                if (jobCard != null) item { jobCard() }
                if (suggestions.isNotEmpty() && !readOnly) item { Suggestions(suggestions) { if (!busy) onAsk(it) } }
                if (hasHistory && openTopicId == null && !readOnly) {
                  item {
                    Box(
                      modifier = Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(HakuRadius.Button)
                        .clickable(role = Role.Button, onClick = onOpenHistory)
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                      contentAlignment = Alignment.CenterStart,
                    ) {
                      Text(
                        text = "ดูแชทก่อนหน้า",
                        style = MaterialTheme.typography.labelLarge,
                        color = HakuColors.Muted,
                      )
                    }
                  }
                }
              }
              items(turns.size) { i ->
                val turn = turns[i]
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                  if (turn.question.isNotBlank()) {
                    val (sentTo, asked) = remember(turn.question) { ChatTargets.read(turn.question) }
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                      if (sentTo != ChatTarget.HAKU) Text("คุณ → ${sentTo.label}", style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted)
                      Text(
                        asked,
                        style = MaterialTheme.typography.bodyMedium,
                        color = HakuColors.Ink,
                        modifier = Modifier
                          .widthIn(max = 300.dp)
                          .clip(HakuRadius.Card)
                          .background(HakuColors.SurfaceSubtle, HakuRadius.Card)
                          .border(1.dp, HakuColors.Line, HakuRadius.Card)
                          .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                            onLongClick = { clipboard.setText(AnnotatedString(turn.question)) },
                            onLongClickLabel = "คัดลอก",
                          )
                          .padding(horizontal = 16.dp, vertical = 11.dp),
                      )
                    }
                  }
                  if (turn.answer == null && turn.progress.isNotBlank()) {
                    Row(
                      modifier = Modifier
                        .padding(start = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                      Text(
                        text = turn.progress,
                        style = MaterialTheme.typography.bodySmall,
                        color = HakuColors.Muted,
                      )
                    }
                  }
                  val appointment = turn.answer?.appointment
                  val replyAction: (() -> Unit)? = if (!readOnly && turn.answer?.turnId != null && turn.answer.hasRefs) { { onReplyToTurn(turn) } } else null
                  val help = ChatHelp.query(turn.question)
                  if (help != null && turn.answer != null) {
                    HelpCard(ChatHelp.find(help), onPick = { draft = TextFieldValue(it, TextRange(it.length)) }, onTutorial = onTutorial)
                  } else if (appointment != null) {
                    if (turn.answer?.text?.isNotBlank() == true) {
                      AnswerCard(turn.answer, "", onOpenDay, onOpenPage, onOpenAttachment, onReply = replyAction)
                    }
                    AppointmentCard(
                      proposal = appointment,
                      onAdd = { onAddAppointment(i) },
                      onDismiss = { onDismissAppointment(i) },
                    )
                  } else {
                    AnswerCard(turn.answer, turn.partial, onOpenDay, onOpenPage, onOpenAttachment, onReply = replyAction)
                    turn.answer?.actionId?.let(actions::get)?.let { p ->
                      ActionCard(p, onConfirm = { onConfirmAction(p.id) }, onDismiss = { onDismissAction(p.id) })
                    }
                  }
                  turn.answer?.chart?.let { ScriptChart(it) }
                  turn.answer?.toolSource?.let { toolSource ->
                    ToolSourceRow(
                      source = toolSource,
                      onRefresh = { onRefreshTool(turn) },
                      showRefresh = !busy && !readOnly,
                      tzOffsetMinutes = tzOffsetMinutes,
                      nowUtcMs = nowUtcMs,
                    )
                  }
                  if (!readOnly && !busy && help == null && turn.answer != null &&
                    (turn.answer.toolSource != null || turn.question.trimStart().startsWith("@"))
                  ) {
                    CapsuleButton(
                      text = "แก้แล้วถามอีก",
                      onClick = { draft = TextFieldValue(turn.question, TextRange(turn.question.length)) },
                      outline = true,
                    )
                  }
                  if (!readOnly && i == turns.lastIndex && help == null && turn.question.isNotBlank() && turn.answer != null && turn.answer.appointment == null && turn.answer.actionId == null) {
                    TurnActionsRow(turn.question, turn.answer.alternateRoute, onAsk, onSwitchRoute)
                  }
                }
              }
              if (turns.isNotEmpty() && jobCard != null) item { jobCard() }
              if (turns.isNotEmpty() && pcPrompt != null) item(key = PC_PROMPT_KEY) { Box(Modifier.onFocusChanged { promptFocused = it.hasFocus }) { pcPrompt() } }
            }
            MentionPopup(mentions, Modifier.align(Alignment.BottomStart)) { option ->
              val trigger = if (draft.text.trimStart().startsWith(MentionParser.SKILL)) MentionParser.SKILL else MentionParser.SERVICE
              val filled = "$trigger${option.key} "
              draft = TextFieldValue(filled, TextRange(filled.length))
            }
          }
          if (!answeringPrompt) {
            if (runningTasks.isNotEmpty()) {
              RunningTasksStrip(runningTasks, onStopTask, onOpenPcTasks, Modifier.padding(top = 10.dp))
            }
            if (readOnly) {
              ReadOnlyFooter(onBackToMain, Modifier.padding(top = 12.dp))
            } else {
              when (sendTo) {
                ChatTarget.HAKU -> if (scopeOptions.isNotEmpty()) {
                  val dimmed = draft.text.trimStart().startsWith("@")
                  ScopeRow(
                    scopeOptions,
                    scope,
                    onToggleScope,
                    Modifier.padding(top = 10.dp).alpha(if (dimmed) 0.4f else 1f),
                  )
                }
                ChatTarget.PC, ChatTarget.JOB -> TargetHintRow(sendTo, pcSectionLabel, onOpenPcTasks, Modifier.padding(top = 10.dp))
              }
              if (sendTo == ChatTarget.PC && (pcFiles.isNotEmpty() || readingFile)) FileChips(pcFiles, readingFile, onRemoveFile, Modifier.padding(top = 10.dp))
              if (replyingToPreview != null) {
                ReplyQuoteBar(
                  preview = replyingToPreview,
                  onCancel = onCancelReply,
                  modifier = Modifier.padding(top = 10.dp),
                )
              }
              InputPill(
                text = draft,
                onText = { draft = it },
                onSend = send,
                busy = busy,
                onStop = onStop,
                placeholder = if (showTargets) sendTo.placeholder else "ถามเกี่ยวกับหน้านี้หรือทั้งพื้นที่…",
                showTargets = showTargets,
                target = target,
                onPickTarget = { target = it },
                onOpenTalk = onOpenTalk,
                onPickFile = onPickFile.takeIf { sendTo == ChatTarget.PC },
                modifier = Modifier.padding(top = if (replyingToPreview != null) 6.dp else 12.dp),
              )
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnActionsRow(
  question: String,
  alternateRoute: ChatRoute?,
  onAsk: (String) -> Unit,
  onSwitchRoute: (String, ChatRoute) -> Unit,
) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (alternateRoute != null) {
      val label = if (alternateRoute == ChatRoute.DIARY) "ค้นในบันทึกแทน" else "ตอบแบบความรู้ทั่วไปแทน"
      CapsuleButton(text = label, onClick = { onSwitchRoute(question, alternateRoute) }, outline = true, onClickLabel = label)
    }
    Box(
      modifier = Modifier
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = "ถามใหม่") { onAsk(question) }
        .padding(horizontal = 4.dp, vertical = 10.dp),
      contentAlignment = Alignment.CenterStart,
    ) {
      Text(text = "ถามใหม่", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
    }
  }
}

/** Gemini-style app list floating above the input: one row per local skill or outside service; a tap fills the mention. */
@Composable
private fun MentionPopup(options: List<MentionOption>, modifier: Modifier = Modifier, onPick: (MentionOption) -> Unit) {
  if (options.isEmpty()) return
  LazyColumn(
    modifier
      .widthIn(max = 340.dp)
      .fillMaxWidth()
      .heightIn(max = MENTION_POPUP_MAX)
      .hakuShadow(HakuRadius.Card)
      .background(HakuColors.Surface, HakuRadius.Card)
      .border(1.dp, HakuColors.Line, HakuRadius.Card)
      .clip(HakuRadius.Card),
    contentPadding = PaddingValues(vertical = 6.dp),
  ) {
    items(options) { o ->
      val local = o.kind == MentionOption.Kind.LOCAL
      Row(
        Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 44.dp)
          .clickable(role = Role.Button, onClickLabel = "ใช้ ${o.label}") { onPick(o) }
          .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        val icon = when {
          !local -> HakuIcons.Lock
          o.skills.any { it.action == CalendarAddArgs.ACTION } -> HakuIcons.Calendar
          else -> HakuIcons.Grid
        }
        Icon(icon, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
        Column {
          Text(o.label, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
          if (!local) Text("บริการภายนอก · ส่งข้อมูลออกจากเครื่อง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }
    }
  }
}

/** Sent when the user attaches a file and types nothing. */
private const val FILES_ONLY_PROMPT = "สรุปไฟล์นี้ให้หน่อย"

private const val PC_PROMPT_KEY = "pcPrompt"

// ponytail: ~6.5 rows of 60dp so the half row hints at scrolling
private val MENTION_POPUP_MAX = 400.dp

/** Colors a leading `@word` / `/word` so the picked app stands out; style only, so offsets map 1:1. */
private fun mentionHighlight(color: Color) = VisualTransformation { t ->
  val end = LEADING_MENTION.find(t.text)?.range?.last?.plus(1) ?: 0
  if (end == 0) TransformedText(t, OffsetMapping.Identity)
  else TransformedText(buildAnnotatedString { append(t); addStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold), 0, end) }, OffsetMapping.Identity)
}

private val LEADING_MENTION = Regex("""^\s*[@/]\S+""")

@Composable
private fun Suggestions(items: List<String>, onAsk: (String) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
    Text("ลองถาม", style = MaterialTheme.typography.labelSmall, color = HakuColors.Muted, modifier = Modifier.padding(start = 4.dp))
    items.forEach { q ->
      SurfaceCard(
        Modifier.fillMaxWidth().clip(HakuRadius.Card).clickable(role = Role.Button) { onAsk(q) },
        padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
      ) {
        Text(q, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
      }
    }
  }
}

/** Haku speaks in the violet callout; a result from the user's PC or AI chat is a plain card, so the two are never mixed up. */
@Composable
private fun AnswerFrame(answer: ChatAnswerOutput?, content: @Composable ColumnScope.() -> Unit) {
  val speaker = ChatTargets.speaker(answer)
  if (!ChatTargets.isOutside(answer)) return HakuCallout(Modifier.fillMaxWidth(), label = speaker, content = content)
  SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.LineStrong) {
    Text(speaker, style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted, modifier = Modifier.padding(bottom = 4.dp))
    content()
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AnswerCard(
  answer: ChatAnswerOutput?,
  partial: String,
  onOpenDay: (String) -> Unit,
  onOpenPage: (String) -> Unit,
  onOpenAttachment: ((PageCitationTarget.Attachment) -> Unit)? = null,
  onReply: (() -> Unit)? = null,
) {
  val clipboard = LocalClipboardManager.current
  var copied by remember { mutableStateOf(false) }
  var menuOpen by remember { mutableStateOf(false) }
  if (copied) {
    LaunchedEffect(copied) {
      delay(2000L)
      copied = false
    }
  }

  AnswerFrame(answer) {
    if (answer == null) {
      if (partial.isBlank()) {
        Text("กำลังหาคำตอบ…", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
      } else {
        MarkdownText(
          text = partial,
          streaming = true,
          modifier = Modifier.combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {},
            onLongClick = {
              clipboard.setText(AnnotatedString(partial.replace("**", "")))
              copied = true
            },
            onLongClickLabel = "คัดลอก",
          ),
        )
      }
      if (copied) {
        Text("คัดลอกแล้ว", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 8.dp))
      }
      return@AnswerFrame
    }
    Box {
      MarkdownText(
        text = answer.text,
        modifier = Modifier.combinedClickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = {},
          onLongClick = {
            if (onReply != null) {
              menuOpen = true
            } else {
              clipboard.setText(AnnotatedString(answer.text.replace("**", "")))
              copied = true
            }
          },
          onLongClickLabel = if (onReply != null) "ตัวเลือก" else "คัดลอก",
        ),
      )
      if (onReply != null) {
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
          DropdownMenuItem(
            text = { Text("คัดลอก") },
            onClick = {
              menuOpen = false
              clipboard.setText(AnnotatedString(answer.text.replace("**", "")))
              copied = true
            },
          )
          DropdownMenuItem(
            text = { Text("ตอบกลับ") },
            onClick = {
              menuOpen = false
              onReply()
            },
          )
        }
      }
    }
    if (answer.stopped) {
      Text(ChatPresenter.STOPPED_LABEL, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 8.dp))
    }
    if (answer.source == ChatAnswerSource.GENERAL) {
      Text(ChatPresenter.GENERAL_LABEL, style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk, modifier = Modifier.padding(top = 8.dp))
    }
    if (copied) {
      Text("คัดลอกแล้ว", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 8.dp))
    }
    answer.citations.forEachIndexed { i, c ->
      if (i == 0) {
        HorizontalDivider(Modifier.padding(top = 10.dp), color = HakuColors.Line)
        Text(
          text = "ที่มา · ${answer.citations.size} รายการ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          modifier = Modifier.padding(top = 8.dp),
        )
      }
      Row(
        Modifier.fillMaxWidth()
          .defaultMinSize(minHeight = 44.dp)
          .then(
            when {
              c.day != null -> Modifier.clickable(role = Role.Button, onClickLabel = "เปิดวันนี้ในไทม์ไลน์") { onOpenDay(c.day!!) }
              c.source.level == MemoryLevel.PAGE -> {
                val target = PageCitationRef.decode(c.source)
                if (target is PageCitationTarget.Attachment && onOpenAttachment != null) {
                  Modifier.clickable(role = Role.Button, onClickLabel = "อ่านเอกสารเต็ม") { onOpenAttachment(target) }
                } else {
                  Modifier.clickable(role = Role.Button, onClickLabel = "เปิดหน้านี้") { onOpenPage(c.source.group) }
                }
              }
              else -> Modifier
            },
          )
          .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(c.text, style = MaterialTheme.typography.bodySmall, color = HakuColors.Ink, modifier = Modifier.weight(1f))
        StatusChip(c.label, SemanticTone.GREY)
      }
      if (i < answer.citations.lastIndex) HorizontalDivider(color = HakuColors.Line)
    }
  }
}

@Composable
private fun MarkdownText(text: String, modifier: Modifier = Modifier, streaming: Boolean = false) {
  val blocks = remember(text, streaming) { ChatMarkdown.parse(text, partial = streaming) }
  val codeBg = HakuColors.Line
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    blocks.forEach { block ->
      when (block) {
        is MdBlock.Paragraph -> {
          Text(
            text = buildSpansAnnotatedString(block.spans, codeBg),
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Ink,
          )
        }
        is MdBlock.Heading -> {
          Text(
            text = buildSpansAnnotatedString(block.spans, codeBg),
            style = MaterialTheme.typography.titleMedium,
            color = HakuColors.Ink,
          )
        }
        is MdBlock.ListItem -> {
          Row(
            modifier = Modifier.padding(start = (block.depth * 16).dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(block.marker, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
            Text(
              text = buildSpansAnnotatedString(block.spans, codeBg),
              style = MaterialTheme.typography.bodyMedium,
              color = HakuColors.Ink,
              modifier = Modifier.weight(1f),
            )
          }
        }
        is MdBlock.Code -> {
          Text(
            text = block.text,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = HakuColors.Ink,
            modifier = Modifier
              .fillMaxWidth()
              .background(HakuColors.Line, RoundedCornerShape(8.dp))
              .padding(10.dp),
          )
        }
        is MdBlock.Divider -> {
          HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = HakuColors.Line,
          )
        }
        is MdBlock.Table -> MarkdownTable(block, codeBg)
      }
    }
  }
}

/** Up to 3 columns share the width and wrap; wider tables keep fixed columns and scroll sideways. */
@Composable
private fun MarkdownTable(table: MdBlock.Table, codeBg: Color) {
  val columns = table.header.size
  val width = if (columns > 3) Modifier.horizontalScroll(rememberScrollState()).width(TABLE_COLUMN_WIDTH * columns) else Modifier.fillMaxWidth()
  Column(width) {
    (listOf(table.header) + table.rows).forEachIndexed { r, cells ->
      if (r > 0) HorizontalDivider(color = HakuColors.Line)
      // merged: a screen reader reads one row at a time
      Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        cells.forEach { spans ->
          Text(
            text = buildSpansAnnotatedString(spans, codeBg),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (r == 0) FontWeight.SemiBold else null,
            color = HakuColors.Ink,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp),
          )
        }
      }
    }
  }
}

private val TABLE_COLUMN_WIDTH = 120.dp

private fun buildSpansAnnotatedString(spans: List<MdSpan>, codeBg: Color): AnnotatedString = buildAnnotatedString {
  spans.forEach { span ->
    if (span.bold || span.italic || span.code) {
      val style = SpanStyle(
        fontWeight = if (span.bold) FontWeight.SemiBold else null,
        fontStyle = if (span.italic) FontStyle.Italic else null,
        fontFamily = if (span.code) FontFamily.Monospace else null,
        background = if (span.code) codeBg else Color.Unspecified,
      )
      withStyle(style) {
        append(span.text)
      }
    } else {
      append(span.text)
    }
  }
}

@Composable
private fun ReplyQuoteBar(
  preview: String,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .background(HakuColors.SurfaceSubtle, HakuRadius.Card)
      .border(1.dp, HakuColors.Line, HakuRadius.Card)
      .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = "ตอบกลับ: $preview",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Body,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Box(
      modifier = Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = "ยกเลิกการตอบกลับ", onClick = onCancel),
      contentAlignment = Alignment.Center,
    ) {
      Text("✕", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
    }
  }
}

/** Flat input box with grey placeholder and 44dp Ink send/stop button. */
@Composable
private fun InputPill(
  text: TextFieldValue,
  onText: (TextFieldValue) -> Unit,
  onSend: () -> Unit,
  busy: Boolean,
  onStop: () -> Unit,
  placeholder: String,
  showTargets: Boolean,
  target: ChatTarget,
  onPickTarget: (ChatTarget) -> Unit,
  onOpenTalk: () -> Unit,
  onPickFile: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val ink = HakuColors.Ink
  val mentionTransformation = remember(ink) { mentionHighlight(ink) }
  Row(
    modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .background(HakuColors.SurfaceSubtle, HakuRadius.Card)
      .border(1.dp, HakuColors.Line, HakuRadius.Card)
      .padding(start = if (showTargets) 6.dp else 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (showTargets) {
      TargetPickerButton(target, onPickTarget, onOpenTalk)
      Box(Modifier.padding(end = 8.dp).width(1.dp).height(20.dp).background(HakuColors.Line))
    }
    if (onPickFile != null) {
      Box(
        Modifier.size(44.dp).clip(HakuRadius.Button).clickable(role = Role.Button, onClickLabel = "แนบไฟล์", onClick = onPickFile),
        contentAlignment = Alignment.Center,
      ) {
        Icon(HakuIcons.Attach, "แนบไฟล์", tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
      }
    }
    Box(Modifier.weight(1f)) {
      if (text.text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
      BasicTextField(
        text,
        onText,
        Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = HakuColors.Ink),
        cursorBrush = SolidColor(HakuColors.Ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onSend() }),
        maxLines = 3,
        visualTransformation = mentionTransformation,
      )
    }
    Box(
      Modifier
        .padding(start = 8.dp)
        .size(44.dp)
        .clip(HakuRadius.Button)
        .background(HakuColors.Ink, HakuRadius.Button)
        .clickable(
          role = Role.Button,
          onClickLabel = if (busy) "หยุด" else "ส่ง",
          onClick = if (busy) onStop else onSend,
        ),
      contentAlignment = Alignment.Center,
    ) {
      if (busy) {
        Box(
          Modifier
            .size(14.dp)
            .background(HakuColors.Surface, RoundedCornerShape(3.dp))
            .semantics { contentDescription = "หยุด" },
        )
      } else {
        Icon(HakuIcons.Send, "ส่ง", tint = HakuColors.Surface, modifier = Modifier.size(20.dp))
      }
    }
  }
}

/** One "ถามจากหมวด" chip: [label] is the category path ("ธุรกิจ › การตลาด"). */
data class ChatScopeOption(val id: String, val label: String)

/** Older topics above the open one on a narrow screen; more hide behind a button. */
private const val FOLDED_SHOWN = 3

private const val DELETE_FOLDER_CONFIRM = "แฟ้ม คำสั่งประจำ และประวัติแชทในแฟ้มนี้จะถูกลบ หน้าโน้ตและบันทึกในไดอารีไม่ถูกลบ"

@Composable
private fun FolderPicker(
  folders: List<ChatScopeOption>,
  selected: String?,
  enabled: Boolean,
  onSelect: (String) -> Unit,
  onExport: (() -> Unit)?,
  canDelete: (String) -> Boolean,
  onDelete: (String) -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  var confirmDelete by remember { mutableStateOf(false) }
  val current = folders.firstOrNull { it.id == selected } ?: folders.first()
  Box {
    CapsuleButton(text = "${current.label} ▾", onClick = { open = true }, outline = true, enabled = enabled, onClickLabel = "สลับแฟ้ม")
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      folders.forEach { f ->
        DropdownMenuItem(
          text = { Text(if (f.id == current.id) "✓ ${f.label}" else f.label) },
          onClick = { open = false; if (f.id != current.id) onSelect(f.id) },
          modifier = Modifier.semantics { this.selected = f.id == current.id },
        )
      }
      if (onExport != null || canDelete(current.id)) {
        HorizontalDivider()
      }
      if (onExport != null) {
        DropdownMenuItem(text = { Text("ส่งออกไฟล์ AGENT.md") }, onClick = { open = false; onExport() })
      }
      if (canDelete(current.id)) {
        DropdownMenuItem(text = { Text("ลบแฟ้ม \"${current.label}\"", color = HakuColors.Red) }, onClick = { open = false; confirmDelete = true })
      }
    }
    if (confirmDelete) {
      AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("ลบแฟ้ม \"${current.label}\"", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
        text = { Text(DELETE_FOLDER_CONFIRM, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body) },
        confirmButton = { CapsuleButton(text = "ลบแฟ้ม", onClick = { confirmDelete = false; onDelete(current.id) }) },
        dismissButton = { CapsuleButton(text = "ไม่ลบ", onClick = { confirmDelete = false }, outline = true) },
        containerColor = HakuColors.Surface,
        shape = HakuRadius.Card,
      )
    }
  }
}

@Composable
private fun ScopeRow(options: List<ChatScopeOption>, scope: Set<String>, onToggle: (String) -> Unit, modifier: Modifier = Modifier) {
  Row(
    modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("ถามจากหมวด", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    options.forEach { o -> FilterChip(text = o.label, selected = o.id in scope, onClick = { onToggle(o.id) }, role = Role.Checkbox) }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolSourceRow(
  source: ToolSource,
  onRefresh: () -> Unit,
  showRefresh: Boolean,
  tzOffsetMinutes: Int,
  nowUtcMs: () -> Long,
  modifier: Modifier = Modifier,
) {
  val isFresh = nowUtcMs() < source.freshUntilUtcMs
  val timeMs = source.fetchedUtcMs + tzOffsetMinutes * 60_000L
  val hhmm = MemoryFormat.formatUtc(timeMs).substring(11, 16)
  val text = if (source.fromMemory) {
    "จากความจำ · ดึงจาก ${source.service} เมื่อ $hhmm" + if (isFresh) " · สดถึงคืนนี้" else ""
  } else {
    "ดึงจาก ${source.service} เมื่อ $hhmm"
  }

  FlowRow(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Box(
      modifier = Modifier.defaultMinSize(minHeight = 44.dp),
      contentAlignment = Alignment.CenterStart,
    ) {
      if (source.fromMemory) {
        StatusChip(text, SemanticTone.GREY)
      } else {
        Row(
          modifier = Modifier
            .background(HakuColors.GreySoft, HakuRadius.Chip)
            .padding(horizontal = 8.dp, vertical = 3.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.GreyInk, modifier = Modifier.size(12.dp))
          Text(text, style = MaterialTheme.typography.labelMedium, color = HakuColors.GreyInk)
        }
      }
    }
    if (showRefresh) {
      CapsuleButton(text = "ดึงใหม่", onClick = onRefresh, outline = true, onClickLabel = "ดึงใหม่")
    }
  }
}
