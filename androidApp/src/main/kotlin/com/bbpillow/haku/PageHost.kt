package com.bbpillow.haku

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.DeletedPageHolder
import com.bbpillow.haku.page.DeletedPageSnapshot
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.summary.SummaryBlocks
import com.bbpillow.haku.page.PageProps
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.page.HakuBlocks
import com.bbpillow.haku.page.TaskPageBridge
import com.bbpillow.haku.page.editor.BlockOp
import com.bbpillow.haku.page.editor.BlockTreeRules
import com.bbpillow.haku.page.editor.PageEditorState
import com.bbpillow.haku.page.editor.PageSaveDiff
import com.bbpillow.haku.page.editor.SlashMenu
import com.bbpillow.haku.page.editor.ToggleProps
import com.bbpillow.haku.page.editor.applySlashPick
import com.bbpillow.haku.platform.AttachmentIntake
import com.bbpillow.haku.platform.PickResult
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.note.page.PageScreen
import com.bbpillow.haku.surface.note.page.JournalHeaderRows
import com.bbpillow.haku.surface.note.page.TaskPropertyRows
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.surface.theme.HakuColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

private const val AUTOSAVE_DEBOUNCE_MS = 500L

private class PagePersistenceRef(
  var editor: PageEditorState? = null,
  var savedPage: PageRecord? = null,
  var savedBlocks: List<BlockRecord> = emptyList(),
  /** Live category/tags/lock, edited by the property rows; saved by [PageSaveDiff] like the title. */
  var props: PageProps? = null,
  /** Set once the page is deleted so a late autosave/flush can never bring it back. */
  var deleted: Boolean = false,
)

/**
 * Presenter/host glue for [PageScreen]: loads or creates a page on the DB dispatcher,
 * drives [PageEditorState], debounces incremental block saves, and flushes on Back / ON_STOP.
 */
@Composable
internal fun PageHost(
  graph: AppGraph,
  pageId: String,
  isNew: Boolean,
  onBack: () -> Unit,
  onOpenTaskEditor: (taskId: String) -> Unit = {},
  onAskAboutPage: (pageId: String) -> Unit = {},
) {
  // tasks behind linked TODO blocks and this TASK page; the single source for checked/due/assignee/status
  var linkedTasks by remember(pageId) { mutableStateOf<Map<String, TaskRecord>>(emptyMap()) }
  var pageTaskId by remember(pageId) { mutableStateOf<String?>(null) }
  // JOURNAL only: the diary lines of its day, read once and never written back
  var hakuLines by remember(pageId) { mutableStateOf<List<String>?>(null) }
  var state by remember(pageId) { mutableStateOf<PageEditorState?>(null) }
  var props by remember(pageId) { mutableStateOf<PageProps?>(null) }
  var categories by remember(pageId) { mutableStateOf<List<CategoryRecord>>(emptyList()) }
  var syncRevision by remember(pageId) { mutableIntStateOf(0) }
  var saveError by remember(pageId) { mutableStateOf<String?>(null) }
  var loadFailed by remember(pageId) { mutableStateOf(false) }
  var closing by remember(pageId) { mutableStateOf(false) }

  val ref = remember(pageId) { PagePersistenceRef() }
  val saveMutex = remember(pageId) { Mutex() }

  fun updateState(next: PageEditorState, bumpSync: Boolean) {
    ref.editor = next
    state = next
    if (bumpSync) syncRevision++
  }

  fun updateProps(next: PageProps) {
    ref.props = next
    props = next
  }

  /** Writes a change to the linked task (never to the page) and shows the result. */
  fun editTask(change: TaskPageBridge.() -> TaskRecord?) {
    graph.scope.launch {
      val updated = graph.safeIo { taskPages.change() }
      if (updated != null) linkedTasks = linkedTasks + (updated.id to updated) else saveError = NOT_SAVED
    }
  }

  suspend fun flushNow(): Boolean = saveMutex.withLock {
    if (ref.deleted) return@withLock true
    val current = ref.editor ?: return@withLock true
    val lastPage = ref.savedPage ?: return@withLock true
    val lastBlocks = ref.savedBlocks
    val now = System.currentTimeMillis()
    val plan = PageSaveDiff.plan(
      savedPage = lastPage,
      savedBlocks = lastBlocks,
      currentTitle = current.title,
      currentBlocks = current.blocks,
      nowUtcMs = now,
      currentCategoryId = ref.props?.categoryId ?: lastPage.categoryId,
      currentTags = ref.props?.tags ?: lastPage.tags,
      currentAiExternal = ref.props?.aiExternal ?: lastPage.aiExternal,
    )
    if (!plan.hasChanges) return@withLock true
    val ok = graph.safeIo {
      if (plan.blockOps.isNotEmpty()) pages.putBlocks(pageId, plan.blockOps)
      plan.pageToPut?.let { pages.putPage(it) }
      true
    } == true
    if (ok) {
      if (plan.pageToPut != null) {
        ref.savedPage = plan.pageToPut
      }
      ref.savedBlocks = current.blocks
      saveError = null
      // renaming a TASK page renames its task
      val taskId = lastPage.taskId
      val newTitle = plan.pageToPut?.title
      val taskTitle = taskId?.let { linkedTasks[it] }?.title
      // only a title the user changed: the page caps titles at 120 chars, a task at 200, so a plain save must not cut the task
      if (taskId != null && taskTitle != null && !newTitle.isNullOrBlank() && newTitle != lastPage.title &&
        newTitle != taskTitle.take(PageRules.MAX_TITLE_CHARS).trim()
      ) {
        graph.safeIo { taskPages.setTitle(taskId, newTitle) }?.let { linkedTasks = linkedTasks + (it.id to it) }
      }
      // editing a linked TODO's text renames its task; "@name" / a date typed in sets the assignee / due
      // ponytail: the raw text stays in the block until the page reopens (withTaskTitles); rewriting it here would fight the cursor
      TaskPageBridge.titleEdits(current.blocks, linkedTasks).forEach { (id, text) ->
        graph.safeIo { taskPages.applyText(id, text) }?.let { linkedTasks = linkedTasks + (it.id to it) }
      }
      graph.schedulePageReindex(pageId)
    } else {
      saveError = NOT_SAVED
    }
    ok
  }

  val closePage = {
    if (!closing) {
      closing = true
      graph.scope.launch {
        val saved = flushNow()
        if (!saved) {
          // keep the page open with "not saved" visible instead of losing the edits
          withContext(Dispatchers.Main) { closing = false }
          return@launch
        }
        val cur = ref.editor
        val untouched = cur != null && cur.title.isBlank() &&
          cur.blocks.all { it.text.isBlank() && it.type == BlockType.TEXT } && cur.blocks.size <= 1
        if (untouched) {
          graph.safeIo { pages.deletePage(pageId) }
          graph.removePageIndex(pageId)
        }
        withContext(Dispatchers.Main) { onBack() }
      }
    }
  }

  // Delete: copy page + blocks to RAM (10 s undo, never on disk), delete, drop the index, close.
  val deletePage = {
    if (!closing) {
      closing = true
      graph.scope.launch {
        val deleted = saveMutex.withLock {
          val page = ref.savedPage
          val cur = ref.editor
          if (page == null || cur == null) return@withLock false
          val now = System.currentTimeMillis()
          val live = ref.props ?: PageProps.of(page)
          val snapshot = DeletedPageSnapshot(
            page = page.copy(
              title = PageSaveDiff.cleanTitle(cur.title),
              categoryId = live.categoryId,
              tags = live.tags,
              aiExternal = live.aiExternal,
              updatedUtcMs = now,
            ),
            blocks = cur.blocks,
            deletedAtUtcMs = now,
          )
          // hold in the same DB-thread turn as the delete, so an attachment purge never sees "deleted but not undoable yet"
          val ok = graph.safeIo { pages.deletePage(pageId); graph.deletedPages.hold(snapshot); true } == true
          if (ok) {
            ref.deleted = true
            graph.scope.launch {
              delay(DeletedPageHolder.WINDOW_MS)
              graph.deletedPages.expire(pageId)
              graph.purgeAttachments() // the undo window is over: the page's files go now
            }
          }
          ok
        }
        if (!deleted) {
          saveError = "ลบหน้าไม่สำเร็จ ลองอีกครั้ง"
          withContext(Dispatchers.Main) { closing = false }
          return@launch
        }
        graph.removePageIndex(pageId)
        withContext(Dispatchers.Main) { onBack() }
      }
    }
  }

  // M2 attachments: system pickers (photo picker for pictures, document picker for files), then save + index off the main thread
  val rendering = remember(graph) { graph.attachmentRendering() }

  /** Reads, stores and inserts one picked uri; returns a Thai message when it did not work, null on success. */
  suspend fun addAttachment(uri: Uri, isImage: Boolean): String? {
    if (ref.editor?.hasRoomForAttachment() != true) return if (ref.editor == null) MSG_NOT_SAVED else MSG_PAGE_FULL
    val picked = withContext(Dispatchers.IO) {
      runCatching { if (isImage) AttachmentIntake.readImage(graph.app, uri) else AttachmentIntake.readFile(graph.app, uri) }
        .getOrDefault(PickResult.Unreadable)
    }
    val file = when (picked) {
      PickResult.TooLarge -> return MSG_TOO_LARGE
      PickResult.Unreadable -> return MSG_UNREADABLE
      is PickResult.Ok -> picked.file
    }
    val block = when (val stored = graph.storeAttachment(pageId, file, isImage)) {
      is AttachOutcome.Added -> stored.block
      is AttachOutcome.Message -> return stored.text
    }
    val latest = ref.editor ?: return MSG_NOT_SAVED
    updateState(latest.withAttachment(block, System.currentTimeMillis()), bumpSync = true)
    return if (flushNow()) null else MSG_NOT_SAVED // flushNow also schedules the reindex that makes the text searchable
  }

  fun attach(uri: Uri, isImage: Boolean) {
    graph.attachmentsInFlight.incrementAndGet() // keeps the orphan purge away until the block is saved
    graph.scope.launch {
      try {
        val message = addAttachment(uri, isImage)
        if (message != null) withContext(Dispatchers.Main) { Toast.makeText(graph.app, message, Toast.LENGTH_SHORT).show() }
      } finally {
        graph.attachmentsInFlight.decrementAndGet()
      }
    }
  }

  val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) attach(uri, true) }
  val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) attach(uri, false) }

  /** The "/รูป" or "/ไฟล์" text that opened the menu is not content: clear it, then open the picker. */
  fun beforeAttach(blockId: String?) {
    val cur = ref.editor ?: return
    val block = cur.blocks.firstOrNull { it.id == blockId }
    if (block != null && block.text.startsWith("/")) {
      updateState(cur.apply(BlockOp.SetText(blockId!!, "", 0), System.currentTimeMillis()), bumpSync = true)
    }
  }

  BackHandler(enabled = !closing) { closePage() }

  LaunchedEffect(pageId, isNew) {
    loadFailed = false
    val now = System.currentTimeMillis()
    val loaded = graph.safeIo {
      val existing = pages.page(pageId)
      if (existing == null && isNew) {
        val page = PageRecord(
          id = pageId,
          kind = PageKind.NOTE,
          title = "",
          createdUtcMs = now,
          updatedUtcMs = now,
          openedUtcMs = now,
        )
        val firstBlock = BlockRecord(
          id = UUID.randomUUID().toString(),
          pageId = pageId,
          sort = FractionalIndex.STEP,
          type = BlockType.TEXT,
          text = "",
          updatedUtcMs = now,
        )
        pages.putPage(page)
        pages.putBlocks(pageId, listOf(BlockWriteOp.Upsert(firstBlock)))
        page to listOf(firstBlock)
      } else {
        existing ?: return@safeIo null
        val touched = existing.copy(openedUtcMs = now)
        pages.putPage(touched)
        val blocks = pages.blocks(pageId)
        touched to blocks
      }
    }
    if (loaded == null) {
      if (!isNew) {
        onBack()
      } else {
        loadFailed = true
      }
      return@LaunchedEffect
    }
    val (page, blocks) = loaded
    ref.savedPage = page
    ref.savedBlocks = blocks
    pageTaskId = page.taskId
    hakuLines = page.day?.takeIf { page.kind == PageKind.JOURNAL }?.let { day -> graph.safeIo { diary.readDay(day, graph.tzOffsetMinutes).map { it.text } }.orEmpty() }
    val taskIds = (blocks.mapNotNull { it.taskId } + listOfNotNull(page.taskId)).distinct()
    linkedTasks = graph.safeIo { taskIds.mapNotNull { tasks.find(it) }.associateBy { it.id } }.orEmpty()
    updateProps(PageProps.of(page))
    categories = graph.safeIo { pages.categories() }.orEmpty()
    val initial = PageEditorState(
      pageId = pageId,
      title = page.taskId?.let { linkedTasks[it]?.title } ?: page.title,
      blocks = TaskPageBridge.withTaskTitles(blocks, linkedTasks),
      focusedBlockId = null,
      cursorOffset = 0,
    )
    ref.editor = initial
    state = initial
  }

  LaunchedEffect(state?.title, state?.blocks, props) {
    if (state == null) return@LaunchedEffect
    delay(AUTOSAVE_DEBOUNCE_MS)
    flushNow()
  }

  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle, pageId) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_STOP) {
        graph.scope.launch { flushNow() }
      }
    }
    lifecycle.addObserver(observer)
    onDispose {
      lifecycle.removeObserver(observer)
      graph.scope.launch { flushNow() }
    }
  }

  if (loadFailed) {
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("เปิดหน้าไม่สำเร็จ", style = MaterialTheme.typography.bodyLarge, color = HakuColors.Ink)
        CapsuleButton("กลับ", onBack)
      }
    }
    return
  }

  val editorState = state ?: return
  val liveProps = props ?: return

  val journalRows: (@Composable () -> Unit)? = hakuLines?.let { lines -> @Composable { JournalHeaderRows(lines) } }

  PageScreen(
    state = editorState,
    props = liveProps,
    categories = categories,
    syncRevision = syncRevision,
    focusTitleOnStart = isNew,
    saveError = saveError,
    onBack = closePage,
    onTitleChange = { newTitle ->
      val cur = ref.editor ?: return@PageScreen
      updateState(cur.copy(title = newTitle), bumpSync = false)
    },
    onFocusTitle = {
      val cur = ref.editor ?: return@PageScreen
      if (cur.focusedBlockId != null) {
        updateState(cur.copy(focusedBlockId = null), bumpSync = false)
      }
    },
    onTitleNext = {
      val cur = ref.editor ?: return@PageScreen
      val now = System.currentTimeMillis()
      val next = if (cur.blocks.isEmpty()) {
        val firstBlock = BlockRecord(
          id = UUID.randomUUID().toString(),
          pageId = pageId,
          sort = FractionalIndex.STEP,
          type = BlockType.TEXT,
          text = "",
          updatedUtcMs = now,
        )
        cur.copy(blocks = listOf(firstBlock), focusedBlockId = firstBlock.id, cursorOffset = 0)
      } else {
        cur.copy(focusedBlockId = cur.blocks.first().id, cursorOffset = 0)
      }
      updateState(next, bumpSync = true)
    },
    onFocusBlock = { blockId, cursor ->
      val cur = ref.editor ?: return@PageScreen
      // tap focus: the field already holds the tapped cursor, so no field rewrite
      updateState(cur.copy(focusedBlockId = blockId, cursorOffset = cursor), bumpSync = false)
    },
    onSetBlockText = { blockId, text, cursor ->
      val cur = ref.editor ?: return@PageScreen
      val next = cur.apply(BlockOp.SetText(blockId, text, cursor), System.currentTimeMillis())
      updateState(next, bumpSync = false)
    },
    onSplitBlock = { blockId, textBeforeSplit, at ->
      val cur = ref.editor ?: return@PageScreen
      if (cur.blocks.size >= PageRules.MAX_BLOCKS_PER_PAGE) return@PageScreen
      val now = System.currentTimeMillis()
      val block = cur.blocks.firstOrNull { it.id == blockId } ?: return@PageScreen
      val synced = if (block.text != textBeforeSplit) {
        cur.apply(BlockOp.SetText(blockId, textBeforeSplit, at), now)
      } else {
        cur
      }
      val split = synced.apply(BlockOp.Split(blockId, at, UUID.randomUUID().toString()), now)
      updateState(split, bumpSync = true)
    },
    onMergeBlockWithPrevious = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      if (!BlockTreeRules.canMergeWithPrevious(cur.blocks, blockId)) return@PageScreen
      updateState(cur.apply(BlockOp.MergeWithPrevious(blockId), System.currentTimeMillis()), bumpSync = true)
    },
    onChangeBlockType = { blockId, type ->
      val cur = ref.editor ?: return@PageScreen
      updateState(cur.apply(BlockOp.ChangeType(blockId, type), System.currentTimeMillis()), bumpSync = true)
    },
    onToggleChecked = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      val taskId = cur.blocks.firstOrNull { it.id == blockId }?.taskId
      val linked = taskId?.let { linkedTasks[it] }
      if (taskId != null && linked != null) {
        editTask { setDone(taskId, linked.doneUtcMs == null) }
      } else {
        updateState(cur.apply(BlockOp.ToggleChecked(blockId), System.currentTimeMillis()), bumpSync = true)
      }
    },
    linkedTasks = linkedTasks,
    chipsOf = { TaskPageBridge.chips(it, graph.tzOffsetMinutes) },
    chipsOfDraft = { TaskPageBridge.chips(it, graph.tzOffsetMinutes) },
    onLinkTask = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      val block = cur.blocks.firstOrNull { it.id == blockId } ?: return@PageScreen
      val toLink = block.copy(text = SlashMenu.textAfterPick(block.text))
      graph.scope.launch {
        val linked = graph.safeIo { taskPages.linkTodo(toLink) }
        val latest = ref.editor
        if (linked == null || latest == null) {
          saveError = "สร้างงานไม่ได้ ลองพิมพ์ข้อความของรายการก่อน"
          return@launch
        }
        linkedTasks = linkedTasks + (linked.task.id to linked.task)
        updateState(latest.copy(blocks = latest.blocks.map { if (it.id == blockId) linked.block else it }), bumpSync = true)
      }
    },
    onProposeTask = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      val block = cur.blocks.firstOrNull { it.id == blockId } ?: return@PageScreen
      val text = SlashMenu.textAfterPick(block.text)
      graph.scope.launch {
        val draft = graph.safeIo { taskPages.parseDraft(text) }
        val latest = ref.editor
        if (draft == null || latest == null) {
          saveError = "พิมพ์งานที่จะมอบก่อน เช่น ส่งใบเสนอราคา @น้องซี พรุ่งนี้"
          return@launch
        }
        val card = HakuBlocks.proposalBlock(block, draft, System.currentTimeMillis())
        updateState(latest.copy(blocks = latest.blocks.map { if (it.id == blockId) card else it }, focusedBlockId = null), bumpSync = true)
      }
    },
    onAcceptProposal = { blockId ->
      val block = ref.editor?.blocks?.firstOrNull { it.id == blockId } ?: return@PageScreen
      if (SummaryBlocks.isSummaryDraft(block)) { // M3: a new summary text for a summary the user edited, not a task
        val cur = ref.editor ?: return@PageScreen
        SummaryBlocks.accept(cur.blocks, blockId, System.currentTimeMillis())?.let { updateState(cur.copy(blocks = it), bumpSync = true) }
        return@PageScreen
      }
      graph.scope.launch {
        val linked = graph.safeIo { taskPages.acceptProposal(block) }
        val latest = ref.editor
        if (linked == null || latest == null) {
          saveError = NOT_SAVED
          return@launch
        }
        linkedTasks = linkedTasks + (linked.task.id to linked.task)
        updateState(latest.copy(blocks = latest.blocks.map { if (it.id == blockId) linked.block else it }), bumpSync = true)
      }
    },
    onRejectProposal = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      if (cur.blocks.firstOrNull { it.id == blockId }?.let(SummaryBlocks::isSummaryDraft) == true) {
        SummaryBlocks.dismiss(cur.blocks, blockId, System.currentTimeMillis())?.let { updateState(cur.copy(blocks = it), bumpSync = true) }
        return@PageScreen
      }
      updateState(cur.apply(BlockOp.Delete(blockId), System.currentTimeMillis()), bumpSync = true)
    },
    onAskPage = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      val block = cur.blocks.firstOrNull { it.id == blockId }
      // a "/ถาม" typed to open the menu is not page content
      if (block != null && block.text.startsWith("/")) {
        updateState(cur.apply(BlockOp.SetText(blockId, "", 0), System.currentTimeMillis()), bumpSync = true)
      }
      graph.scope.launch {
        flushNow()
        withContext(Dispatchers.Main) { onAskAboutPage(pageId) }
      }
    },
    extraRows = journalRows ?: pageTaskId?.let { taskId ->
      linkedTasks[taskId]?.let { task ->
        {
          TaskPropertyRows(
            dueDay = task.dueUtcMs?.let { TaskRules.dayOf(it, graph.tzOffsetMinutes) },
            dueLabel = TaskPageBridge.dueLabel(task, graph.tzOffsetMinutes),
            assignee = task.assigneeName,
            status = task.status,
            onDueDayChange = { day ->
              editTask { setDue(taskId, day?.let { TaskRules.dueOfDay(it, graph.tzOffsetMinutes) }, hasDueTime = false) }
            },
            onAssigneeChange = { name -> editTask { setAssignee(taskId, name) } },
            onStatusChange = { status -> editTask { setStatus(taskId, status) } },
            onOpenFullEditor = { onOpenTaskEditor(taskId) },
          )
        }
      }
    },
    onToggleExpanded = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      val now = System.currentTimeMillis()
      val idx = cur.blocks.indexOfFirst { it.id == blockId }.takeIf { it >= 0 } ?: return@PageScreen
      val toggle = cur.blocks[idx]
      if (toggle.type != BlockType.TOGGLE) return@PageScreen
      val nextExpanded = !ToggleProps.isExpanded(toggle.props)
      val updatedToggle = toggle.copy(
        props = ToggleProps.withExpanded(toggle.props, nextExpanded),
        updatedUtcMs = now,
      )
      val nextBlocks = cur.blocks.toMutableList().apply { set(idx, updatedToggle) }
      val focusedHidden = !nextExpanded &&
        cur.focusedBlockId != null &&
        cur.blocks.any { it.id == cur.focusedBlockId && it.parentId == toggle.id }
      val next = cur.copy(
        blocks = nextBlocks,
        focusedBlockId = if (focusedHidden) toggle.id else cur.focusedBlockId,
        cursorOffset = if (focusedHidden) updatedToggle.text.length else cur.cursorOffset,
      )
      updateState(next, bumpSync = focusedHidden)
    },
    onIndentBlock = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      val now = System.currentTimeMillis()
      val targetToggleId = BlockTreeRules.indentTargetToggleId(cur.blocks, blockId) ?: return@PageScreen
      val toggleIdx = cur.blocks.indexOfFirst { it.id == targetToggleId }
      val prepared = if (toggleIdx >= 0 && !ToggleProps.isExpanded(cur.blocks[toggleIdx].props)) {
        val expandedToggle = cur.blocks[toggleIdx].copy(
          props = ToggleProps.withExpanded(cur.blocks[toggleIdx].props, true),
          updatedUtcMs = now,
        )
        cur.copy(blocks = cur.blocks.toMutableList().apply { set(toggleIdx, expandedToggle) })
      } else {
        cur
      }
      updateState(prepared.apply(BlockOp.Indent(blockId), now), bumpSync = true)
    },
    onOutdentBlock = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      updateState(cur.apply(BlockOp.Outdent(blockId), System.currentTimeMillis()), bumpSync = true)
    },
    onDeleteBlock = { blockId ->
      val cur = ref.editor ?: return@PageScreen
      updateState(cur.apply(BlockOp.Delete(blockId), System.currentTimeMillis()), bumpSync = true)
    },
    onUndo = {
      val cur = ref.editor ?: return@PageScreen
      updateState(cur.undo(), bumpSync = true)
    },
    onRedo = {
      val cur = ref.editor ?: return@PageScreen
      updateState(cur.redo(), bumpSync = true)
    },
    onSlashPick = { blockId, type ->
      val cur = ref.editor ?: return@PageScreen
      val block = cur.blocks.firstOrNull { it.id == blockId } ?: return@PageScreen
      val next = cur.applySlashPick(blockId, type, SlashMenu.textAfterPick(block.text), System.currentTimeMillis())
      updateState(next, bumpSync = true)
    },
    onCategoryChange = { id -> updateProps(liveProps.copy(categoryId = id)) },
    onTagsChange = { tags -> updateProps(liveProps.copy(tags = tags)) },
    onAiExternalChange = { on -> updateProps(liveProps.copy(aiExternal = on)) },
    onDeletePage = deletePage,
    attachments = rendering,
    onAttachImage = { blockId ->
      beforeAttach(blockId)
      pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    },
    onAttachFile = { blockId ->
      beforeAttach(blockId)
      pickFile.launch(ATTACH_FILE_TYPES)
    },
    onTapEmptyArea = {
      val cur = ref.editor ?: return@PageScreen
      val now = System.currentTimeMillis()
      val visible = BlockTreeRules.visibleBlocks(cur.blocks)
      if (visible.isNotEmpty()) {
        val last = visible.last()
        updateState(cur.copy(focusedBlockId = last.id, cursorOffset = last.text.length), bumpSync = true)
      } else if (cur.blocks.size < PageRules.MAX_BLOCKS_PER_PAGE) {
        val sort = FractionalIndex.after(cur.blocks.lastOrNull()?.sort)
        val newBlock = BlockRecord(
          id = UUID.randomUUID().toString(),
          pageId = pageId,
          sort = sort,
          type = BlockType.TEXT,
          text = "",
          updatedUtcMs = now,
        )
        updateState(
          cur.copy(blocks = cur.blocks + newBlock, focusedBlockId = newBlock.id, cursorOffset = 0),
          bumpSync = true,
        )
      }
    },
  )
}
