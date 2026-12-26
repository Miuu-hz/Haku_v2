package com.bbpillow.haku

import com.bbpillow.haku.page.attachment.isMarkdown
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.page.PageCitationTarget
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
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
import com.bbpillow.haku.page.editor.PageMerge
import com.bbpillow.haku.page.editor.PageSaveDiff
import com.bbpillow.haku.page.editor.SlashMenu
import com.bbpillow.haku.page.editor.ToggleProps
import com.bbpillow.haku.page.editor.UndoStack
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
  var savedRevision: Long = 1L,
  /** Live category/tags/lock, edited by the property rows; saved by [PageSaveDiff] like the title. */
  var props: PageProps? = null,
  /** Set once the page is deleted so a late autosave/flush can never bring it back. */
  @Volatile var deleted: Boolean = false,
)

private data class LoadedPage(
  val page: PageRecord,
  val blocks: List<BlockRecord>,
  val revision: Long,
)

private data class StoredPageState(
  val page: PageRecord,
  val blocks: List<BlockRecord>,
  val revision: Long,
  val linkedTasks: Map<String, TaskRecord>,
  val categories: List<CategoryRecord>,
)

private sealed interface CommitResult {
  data class Ok(val revision: Long) : CommitResult
  data object ConflictOrMissing : CommitResult
}

internal fun mergePageProps(
  basePage: PageRecord,
  curProps: PageProps,
  storedPage: PageRecord,
): PageProps {
  val mergedCategoryId = if (curProps.categoryId != basePage.categoryId) curProps.categoryId else storedPage.categoryId
  val mergedTags = if (curProps.tags != basePage.tags) curProps.tags else storedPage.tags
  // The lock must never be loosened by a merge: if either side says false, the result is false.
  val mergedAiExternal = curProps.aiExternal && storedPage.aiExternal
  // Same fail-closed rule for hideTitle: if either side says true, the result is true.
  val mergedHideTitle = curProps.hideTitle || storedPage.hideTitle
  return curProps.copy(
    categoryId = mergedCategoryId,
    tags = mergedTags,
    aiExternal = mergedAiExternal,
    kind = storedPage.kind,
    hideTitle = mergedHideTitle,
  )
}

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
  onSendToPc: (pageId: String) -> Unit = {},
  onReadFile: (PageCitationTarget.Attachment) -> Unit = {},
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

  suspend fun readStoredPage(): StoredPageState? = graph.safeIo {
    val p = pages.page(pageId) ?: return@safeIo null
    val b = pages.blocks(pageId)
    val r = pages.revision(pageId) ?: return@safeIo null
    val taskIds = (b.mapNotNull { it.taskId } + listOfNotNull(p.taskId)).distinct()
    val t = taskIds.mapNotNull { tasks.find(it) }.associateBy { it.id }
    val cats = pages.categories()
    StoredPageState(p, b, r, t, cats)
  }

  suspend fun mergeStoredOnMain(stored: StoredPageState): Boolean = withContext(Dispatchers.Main) {
    val basePage = ref.savedPage ?: return@withContext false
    val curEditor = ref.editor ?: return@withContext false
    val curProps = ref.props ?: PageProps.of(basePage)
    val allTasks = linkedTasks + stored.linkedTasks
    linkedTasks = allTasks
    categories = stored.categories

    val baseForMerge = TaskPageBridge.withTaskTitles(ref.savedBlocks, allTasks)
    val theirsForMerge = TaskPageBridge.withTaskTitles(stored.blocks, allTasks)
    val mergedBlocks = PageMerge.merge(
      base = baseForMerge,
      mine = curEditor.blocks,
      theirs = theirsForMerge,
      newId = { UUID.randomUUID().toString() },
    )

    val baseTitle = basePage.taskId?.let { allTasks[it]?.title } ?: basePage.title
    val theirsTitle = stored.page.taskId?.let { allTasks[it]?.title } ?: stored.page.title
    val mergedTitle = PageMerge.mergeTitle(baseTitle, curEditor.title, theirsTitle)

    val mergedProps = mergePageProps(basePage, curProps, stored.page)

    val focusedBlock = curEditor.focusedBlockId?.let { id -> mergedBlocks.firstOrNull { it.id == id } }
    val nextCursor = if (focusedBlock != null) curEditor.cursorOffset.coerceIn(0, focusedBlock.text.length) else 0

    ref.savedPage = stored.page
    ref.savedBlocks = stored.blocks
    ref.savedRevision = stored.revision
    updateProps(mergedProps)
    updateState(
      curEditor.copy(
        title = mergedTitle,
        blocks = mergedBlocks,
        focusedBlockId = focusedBlock?.id,
        cursorOffset = nextCursor,
        // Undo restores whole block lists: one from before the merge would wipe what the PC wrote.
        undoStack = if (mergedBlocks == curEditor.blocks) curEditor.undoStack else UndoStack(),
      ),
      bumpSync = true,
    )
    true
  }

  suspend fun flushNow(): Boolean = saveMutex.withLock {
    if (ref.deleted) return@withLock true
    var committedPage: PageRecord? = null
    var committedBlocks: List<BlockRecord>? = null
    var lastTaskId: String? = null
    var lastPageTitle: String? = null

    for (attempt in 1..3) {
      val (current, liveProps) = withContext(Dispatchers.Main) { ref.editor to ref.props }
      if (current == null) return@withLock true
      val lastPage = ref.savedPage ?: return@withLock true
      val lastBlocks = ref.savedBlocks
      val now = System.currentTimeMillis()
      val plan = PageSaveDiff.plan(
        savedPage = lastPage,
        savedBlocks = lastBlocks,
        currentTitle = current.title,
        currentBlocks = current.blocks,
        nowUtcMs = now,
        currentCategoryId = liveProps?.categoryId ?: lastPage.categoryId,
        currentTags = liveProps?.tags ?: lastPage.tags,
        currentAiExternal = liveProps?.aiExternal ?: lastPage.aiExternal,
        currentHideTitle = liveProps?.hideTitle ?: lastPage.hideTitle,
      )
      if (!plan.hasChanges) {
        saveError = null
        return@withLock true
      }
      // A merge can add blocks past the limit; say so, because retrying will not help.
      if (current.blocks.size > PageRules.MAX_BLOCKS_PER_PAGE) {
        saveError = MSG_PAGE_FULL
        return@withLock false
      }
      val pageToWrite = plan.pageToPut ?: lastPage
      val result = graph.safeIo {
        val rev = pages.commit(ref.savedRevision, pageToWrite, plan.blockOps)
        if (rev != null) CommitResult.Ok(rev) else CommitResult.ConflictOrMissing
      }
      when (result) {
        null -> {
          saveError = NOT_SAVED
          return@withLock false
        }
        is CommitResult.Ok -> {
          ref.savedRevision = result.revision
          ref.savedPage = pageToWrite
          ref.savedBlocks = current.blocks
          committedPage = pageToWrite
          committedBlocks = current.blocks
          lastTaskId = lastPage.taskId
          lastPageTitle = lastPage.title
          break
        }
        CommitResult.ConflictOrMissing -> {
          if (attempt == 3) {
            saveError = NOT_SAVED
            return@withLock false
          }
          val stored = readStoredPage()
          if (stored == null || !mergeStoredOnMain(stored)) {
            saveError = NOT_SAVED
            return@withLock false
          }
        }
      }
    }
    saveError = null
    // renaming a TASK page renames its task
    val taskId = lastTaskId
    val newTitle = committedPage?.title
    val taskTitle = taskId?.let { linkedTasks[it] }?.title
    // only a title the user changed: the page caps titles at 120 chars, a task at 200, so a plain save must not cut the task
    if (taskId != null && taskTitle != null && !newTitle.isNullOrBlank() && newTitle != lastPageTitle &&
      newTitle != taskTitle.take(PageRules.MAX_TITLE_CHARS).trim()
    ) {
      graph.safeIo { taskPages.setTitle(taskId, newTitle) }?.let { linkedTasks = linkedTasks + (it.id to it) }
    }
    // editing a linked TODO's text renames its task; "@name" / a date typed in sets the assignee / due
    // ponytail: the raw text stays in the block until the page reopens (withTaskTitles); rewriting it here would fight the cursor
    TaskPageBridge.titleEdits(committedBlocks.orEmpty(), linkedTasks).forEach { (id, text) ->
      graph.safeIo { taskPages.applyText(id, text) }?.let { linkedTasks = linkedTasks + (it.id to it) }
    }
    graph.schedulePageReindex(pageId)
    true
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
        // Under the lock and only at the revision we last saw: the PC may just have written to this empty page.
        saveMutex.withLock {
          val cur = ref.editor
          val untouched = cur != null && cur.title.isBlank() &&
            cur.blocks.all { it.text.isBlank() && it.type == BlockType.TEXT } && cur.blocks.size <= 1
          val seen = ref.savedRevision
          val deleted = untouched && graph.safeIo {
            (pages.revision(pageId) == seen).also { same -> if (same) pages.deletePage(pageId) }
          } == true
          if (deleted) graph.removePageIndex(pageId)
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
              hideTitle = live.hideTitle,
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
  val fileScope = rememberCoroutineScope()
  val context = LocalContext.current
  val currentOnReadFile by rememberUpdatedState(onReadFile)
  var openingFile by remember { mutableStateOf(false) } // a second tap must not wipe the copy being opened
  val rendering = remember(graph, pageId) {
    graph.attachmentRendering { block ->
      val meta = block.attachmentMeta()
      if (meta != null && !openingFile && !closing) {
        openingFile = true
        fileScope.launch {
          try {
            if (!meta.isMarkdown) graph.openInOtherApp(context, pageId, meta)
            else if (flushNow()) currentOnReadFile(PageCitationTarget.Attachment.wholeFile(pageId, meta.attachmentId))
            else Toast.makeText(context, MSG_NOT_SAVED, Toast.LENGTH_SHORT).show()
          } finally {
            openingFile = false
          }
        }
      }
    }
  }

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
        LoadedPage(page, listOf(firstBlock), pages.revision(pageId) ?: 1L)
      } else {
        existing ?: return@safeIo null
        pages.markOpened(pageId, now)
        val touched = existing.copy(openedUtcMs = now)
        val blocks = pages.blocks(pageId)
        val rev = pages.revision(pageId) ?: 1L
        LoadedPage(touched, blocks, rev)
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
    val page = loaded.page
    val blocks = loaded.blocks
    ref.savedPage = page
    ref.savedBlocks = blocks
    ref.savedRevision = loaded.revision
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
    // A PC edit that landed while this was loading found no editor to merge into.
    saveMutex.withLock {
      val stored = readStoredPage()
      if (stored != null && stored.revision != ref.savedRevision) mergeStoredOnMain(stored)
    }
  }

  LaunchedEffect(state?.title, state?.blocks, props) {
    if (state == null) return@LaunchedEffect
    delay(AUTOSAVE_DEBOUNCE_MS)
    flushNow()
  }

  LaunchedEffect(graph, pageId) {
    graph.externalPageEdits.collect { editedId ->
      if (editedId != pageId) return@collect
      saveMutex.withLock {
        if (ref.deleted || ref.editor == null || ref.savedPage == null) return@withLock
        val stored = readStoredPage() ?: return@withLock
        if (stored.revision != ref.savedRevision) {
          mergeStoredOnMain(stored)
        }
      }
    }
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
    onHideTitleChange = { on -> updateProps(liveProps.copy(hideTitle = on)) },
    onDeletePage = deletePage,
    onSendToPc = {
      if (!closing && !ref.deleted) {
        graph.scope.launch {
          val saved = flushNow()
          if (saved) {
            val stillOpen = saveMutex.withLock { !ref.deleted }
            if (stillOpen) {
              withContext(Dispatchers.Main) {
                if (!closing && !ref.deleted) onSendToPc(pageId)
              }
            }
          }
        }
      }
    },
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
