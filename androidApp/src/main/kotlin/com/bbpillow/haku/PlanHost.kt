package com.bbpillow.haku

import android.Manifest
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.platform.notify.HabitReminderWorker
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.platform.AttachmentIntake
import com.bbpillow.haku.platform.PickResult
import com.bbpillow.haku.platform.notify.TaskReminderWorker
import com.bbpillow.haku.platform.signals.CalendarReader
import com.bbpillow.haku.platform.signals.CalendarWriter
import com.bbpillow.haku.surface.plan.AddAppointmentDialog
import com.bbpillow.haku.surface.plan.AppointmentImportance
import com.bbpillow.haku.surface.plan.AppointmentInviteUi
import com.bbpillow.haku.surface.plan.AppointmentNotePage
import com.bbpillow.haku.surface.plan.NewAppointment
import com.bbpillow.haku.surface.plan.NewAppointmentDraft
import com.bbpillow.haku.surface.plan.PendingAttachmentUi
import com.bbpillow.haku.surface.plan.PlanCalendarMode
import com.bbpillow.haku.surface.plan.PlanMonthUiState
import com.bbpillow.haku.surface.plan.PlanScreen
import com.bbpillow.haku.surface.plan.PlanView
import com.bbpillow.haku.surface.plan.PlanWeekPresenter
import com.bbpillow.haku.surface.plan.PlanWeekUiState
import com.bbpillow.haku.surface.tasks.TaskDraft
import com.bbpillow.haku.surface.tasks.TasksUiState
import com.bbpillow.haku.task.normalized
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PlanTabLoad(
  val tasks: TasksUiState,
  val week: PlanWeekUiState,
  val month: PlanMonthUiState?,
  val todayHabits: List<HabitOfDay>,
)

private data class PendingAppointmentAttachment(
  val block: BlockRecord,
  val attachmentId: String,
  val isImage: Boolean,
  val fileName: String,
)

private class PendingAppointmentNoteRef(
  var inFlightHeld: Boolean = false,
  var pageId: String? = null,
  var sessionToken: Int = 0,
)

@Composable
internal fun PlanTab(
  graph: AppGraph,
  tasksVersion: Int,
  onOpenTask: (String) -> Unit,
  onAddTask: () -> Unit,
  onTasksChanged: () -> Unit,
  contentPadding: PaddingValues,
  initialView: PlanView = PlanView.TABLE,
  onOpenHabitSetup: () -> Unit = {},
  onEditTask: (String) -> Unit = onOpenTask,
) {
  var calendarModeName by rememberSaveable { mutableStateOf(PlanCalendarMode.WEEK.name) }
  val calendarMode = PlanCalendarMode.entries.firstOrNull { it.name == calendarModeName } ?: PlanCalendarMode.WEEK
  var weekOffset by rememberSaveable { mutableIntStateOf(0) }
  var monthOffset by rememberSaveable { mutableIntStateOf(0) }
  var focusedDay by rememberSaveable { mutableStateOf<String?>(null) }
  var tasksState by remember { mutableStateOf<TasksUiState?>(null) }
  var weekState by remember { mutableStateOf<PlanWeekUiState?>(null) }
  var monthState by remember { mutableStateOf<PlanMonthUiState?>(null) }
  var todayHabits by remember { mutableStateOf<List<HabitOfDay>>(emptyList()) }
  val offersVersion by graph.offersVersion.collectAsState()
  val decisionsHandler = rememberOfferDecisionHandler(graph)
  var snoozeVersion by remember { mutableIntStateOf(0) }
  var habitsVersion by remember { mutableIntStateOf(0) }
  var calendarVersion by remember { mutableIntStateOf(0) }
  var addDraft by remember { mutableStateOf<NewAppointmentDraft?>(null) }
  var addConflict by remember { mutableStateOf<String?>(null) }
  var savingAppointment by remember { mutableStateOf(false) }
  var pendingSaveAfterPermission by remember { mutableStateOf(false) }
  var pendingAttachments by remember { mutableStateOf<List<PendingAppointmentAttachment>>(emptyList()) }
  var attachingCount by remember { mutableIntStateOf(0) }
  val noteRef = remember { PendingAppointmentNoteRef() }
  var resumes by remember { mutableIntStateOf(0) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val appContext = context.applicationContext

  fun releaseDraftAttachments(deleteStored: Boolean) {
    val stalePageId = noteRef.pageId
    val held = noteRef.inFlightHeld
    noteRef.pageId = null
    noteRef.inFlightHeld = false
    noteRef.sessionToken++
    pendingAttachments = emptyList()
    if (held) graph.attachmentsInFlight.decrementAndGet()
    if (deleteStored && stalePageId != null) {
      graph.scope.launch {
        graph.safeIo { pages.attachments?.deleteForPage(stalePageId) }
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      val stalePageId = noteRef.pageId
      val held = noteRef.inFlightHeld
      noteRef.pageId = null
      noteRef.inFlightHeld = false
      noteRef.sessionToken++
      if (held) graph.attachmentsInFlight.decrementAndGet()
      if (stalePageId != null) {
        graph.scope.launch {
          graph.safeIo { pages.attachments?.deleteForPage(stalePageId) }
        }
      }
    }
  }

  fun ensurePendingPageId(): String {
    noteRef.pageId?.let { return it }
    val id = UUID.randomUUID().toString()
    noteRef.pageId = id
    if (!noteRef.inFlightHeld) {
      graph.attachmentsInFlight.incrementAndGet()
      noteRef.inFlightHeld = true
    }
    return id
  }

  fun attachPending(uri: Uri, isImage: Boolean) {
    val token = noteRef.sessionToken
    val pageId = ensurePendingPageId()
    attachingCount++
    scope.launch {
      try {
        val picked = withContext(Dispatchers.IO) {
          runCatching {
            if (isImage) AttachmentIntake.readImage(appContext, uri) else AttachmentIntake.readFile(appContext, uri)
          }.getOrDefault(PickResult.Unreadable)
        }
        val file = when (picked) {
          PickResult.TooLarge -> {
            Toast.makeText(context, MSG_TOO_LARGE, Toast.LENGTH_SHORT).show()
            return@launch
          }
          PickResult.Unreadable -> {
            Toast.makeText(context, MSG_UNREADABLE, Toast.LENGTH_SHORT).show()
            return@launch
          }
          is PickResult.Ok -> picked.file
        }
        if (noteRef.sessionToken != token) return@launch
        when (val outcome = graph.storeAttachment(pageId, file, isImage)) {
          is AttachOutcome.Added -> {
            val attId = outcome.block.attachmentMeta()?.attachmentId
            if (noteRef.sessionToken != token || attId == null) {
              if (attId != null) {
                graph.scope.launch { graph.safeIo { pages.attachments?.delete(pageId, attId) } }
              }
              return@launch
            }
            pendingAttachments = pendingAttachments + PendingAppointmentAttachment(
              block = outcome.block,
              attachmentId = attId,
              isImage = isImage,
              fileName = file.name,
            )
          }
          is AttachOutcome.Message -> Toast.makeText(context, outcome.text, Toast.LENGTH_SHORT).show()
        }
      } finally {
        attachingCount = (attachingCount - 1).coerceAtLeast(0)
      }
    }
  }

  LaunchedEffect(decisionsHandler.message) {
    decisionsHandler.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
  }

  LaunchedEffect(tasksVersion, weekOffset, monthOffset, calendarMode, offersVersion, snoozeVersion, habitsVersion, calendarVersion, resumes) {
    val now = System.currentTimeMillis()
    val today = graph.today(now)
    val loaded = graph.safeIo {
      syncCalendar(now)
      PlanTabLoad(
        tasks = tasksPresenter.load(),
        week = planWeek.load(now, weekOffset),
        month = if (calendarMode == PlanCalendarMode.MONTH || monthState == null) planWeek.loadMonth(now, monthOffset) else monthState,
        todayHabits = HabitDay.habitsOf(goals, today),
      )
    } ?: return@LaunchedEffect
    tasksState = loaded.tasks
    weekState = loaded.week
    monthState = loaded.month
    todayHabits = loaded.todayHabits
  }

  val activeDraft = addDraft
  LaunchedEffect(activeDraft?.day, activeDraft?.allDay, activeDraft?.startMinute, activeDraft?.endMinute) {
    if (activeDraft == null || activeDraft.allDay || activeDraft.endMinute <= activeDraft.startMinute) {
      addConflict = null
      return@LaunchedEffect
    }
    val range = NewAppointment.toUtcRange(activeDraft, graph.tzOffsetMinutes)
    if (range == null) {
      addConflict = null
      return@LaunchedEffect
    }
    addConflict = withContext(Dispatchers.IO) {
      runCatching { CalendarWriter.conflictLine(
        context = appContext,
        startUtcMs = range.startUtcMs,
        endUtcMs = range.endUtcMs,
        tzOffsetMinutes = graph.tzOffsetMinutes,
        allDay = false,
      ) }.getOrNull()
    }
  }

  val performSaveAppointment: (NewAppointmentDraft) -> Unit = { draft ->
    if (!savingAppointment && NewAppointment.canSave(draft)) {
      val range = NewAppointment.toUtcRange(draft, graph.tzOffsetMinutes)
      if (range != null) {
        val cleanTitle = draft.title.trim()
        val cleanLocation = draft.location.trim().takeIf { it.isNotEmpty() }
        val rrule = NewAppointment.rrule(draft, graph.tzOffsetMinutes)
        savingAppointment = true
        scope.launch {
          try {
            val eventId = withContext(Dispatchers.IO) {
              CalendarWriter.insert(
                context = appContext,
                title = cleanTitle,
                startUtcMs = range.startUtcMs,
                endUtcMs = range.endUtcMs,
                allDay = draft.allDay,
                location = cleanLocation,
                rrule = rrule,
                reminderMinutes = draft.reminderMinutes,
              )
            }
            if (eventId == null) {
              releaseDraftAttachments(deleteStored = true)
              Toast.makeText(context, "เพิ่มนัดไม่สำเร็จ ไม่พบปฏิทินที่เขียนได้", Toast.LENGTH_SHORT).show()
            } else {
              val currentPageId = noteRef.pageId
              val currentAttachments = pendingAttachments
              val shouldCreateNote = draft.note.isNotBlank() || currentAttachments.isNotEmpty()
              val saveResult = graph.safeIo {
                if (draft.importance != AppointmentImportance.NORMAL) {
                  appointmentImportance.set(eventId.toString(), draft.importance)
                }
                var count = 0
                if (draft.invitees.isNotEmpty()) {
                  val taskTitle = NewAppointment.inviteTaskTitle(draft)
                  val taskImportant = draft.importance != AppointmentImportance.NORMAL
                  val taskDueMinute = if (draft.allDay) null else draft.startMinute
                  for (invitee in draft.invitees) {
                    val taskDraft = TaskDraft(
                      title = taskTitle,
                      dueDay = draft.day,
                      important = taskImportant,
                      dueMinuteOfDay = taskDueMinute,
                      assigneeName = invitee.name,
                      assigneePhone = invitee.phone,
                    )
                    val saved = tasksPresenter.saveAndGet(null, taskDraft)
                    if (saved != null) {
                      appointmentInvites.add(eventId.toString(), saved.id, invitee.email)
                      count++
                    }
                  }
                }
                var createdPageId: String? = null
                if (shouldCreateNote) {
                  val pageId = currentPageId ?: UUID.randomUUID().toString()
                  val now = System.currentTimeMillis()
                  val built = AppointmentNotePage.build(
                    pageId = pageId,
                    appointmentTitle = cleanTitle,
                    day = draft.day,
                    noteText = draft.note,
                    nowUtcMs = now,
                    attachmentBlocks = currentAttachments.map { it.block },
                    newBlockId = { UUID.randomUUID().toString() },
                  )
                  pages.putPage(built.page)
                  pages.putBlocks(pageId, built.blocks.map { BlockWriteOp.Upsert(it) })
                  appointmentNotes.link(eventId.toString(), pageId)
                  createdPageId = pageId
                } else if (currentPageId != null) {
                  pages.attachments?.deleteForPage(currentPageId)
                }
                count to createdPageId
              }
              val createdInvites = saveResult?.first ?: 0
              val createdPageId = saveResult?.second
              if (createdPageId != null) {
                graph.schedulePageReindex(createdPageId)
                releaseDraftAttachments(deleteStored = false)
              } else {
                releaseDraftAttachments(deleteStored = currentPageId != null)
              }
              if (createdInvites > 0) {
                TaskReminderWorker.sync(context)
                onTasksChanged()
              }
              addDraft = null
              addConflict = null
              calendarVersion++
              val message = if (createdInvites > 0) {
                "เพิ่มนัดแล้ว · สร้างงานชวน $createdInvites คน"
              } else {
                "เพิ่มนัดแล้ว"
              }
              Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
          } finally {
            savingAppointment = false
          }
        }
      }
    }
  }

  val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val uri = result.data?.data ?: return@rememberLauncherForActivityResult
    scope.launch {
      val picked = withContext(Dispatchers.IO) { readPickedContact(context, uri) } ?: return@launch
      addDraft = addDraft?.let { NewAppointment.addInvitee(it, picked.first, phone = picked.second, email = null) }
    }
  }

  val emailPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val uri = result.data?.data ?: return@rememberLauncherForActivityResult
    scope.launch {
      val picked = withContext(Dispatchers.IO) { readPickedEmail(context, uri) } ?: return@launch
      addDraft = addDraft?.let { NewAppointment.addInvitee(it, picked.first, phone = null, email = picked.second) }
    }
  }

  val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    if (uri != null) attachPending(uri, isImage = true)
  }

  val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) attachPending(uri, isImage = false)
  }

  val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
    if (!pendingSaveAfterPermission) return@rememberLauncherForActivityResult
    pendingSaveAfterPermission = false
    val draft = addDraft
    if (CalendarWriter.canWrite(context) && draft != null) {
      performSaveAppointment(draft)
    } else {
      Toast.makeText(context, "ต้องอนุญาตปฏิทินก่อนจึงเพิ่มนัดได้", Toast.LENGTH_SHORT).show()
    }
  }

  val toggleHabit: (String, String) -> Unit = { habitId, day ->
    scope.launch {
      if (graph.safeIo { HabitDay.toggle(goals, habitId, day) } != null) {
        habitsVersion++
        HabitReminderWorker.runNow(graph.app)
      } else {
        context.toastNotSaved()
      }
    }
  }

  val ts = tasksState ?: return
  val ws = weekState ?: return
  val ms = monthState ?: return
  PlanScreen(
    initialView = initialView,
    tasksState = ts,
    weekState = ws,
    monthState = ms,
    onToggleDone = { id ->
      scope.launch {
        if (graph.safeIo { tasksPresenter.toggleDone(id) } != null) onTasksChanged() else context.toastNotSaved()
      }
    },
    onOpenTask = onOpenTask,
    onAddTask = onAddTask,
    onAddAppointment = {
      releaseDraftAttachments(deleteStored = true)
      val now = System.currentTimeMillis()
      val today = graph.today(now)
      val defaultDay = NewAppointment.defaultDay(ws.days.map { it.day }, today)
      addConflict = null
      addDraft = NewAppointment.defaultDraft(defaultDay, today, now, graph.tzOffsetMinutes)
    },
    onChangeWeek = { next ->
      focusedDay = null
      weekOffset = next
    },
    calendarMode = calendarMode,
    focusedDay = focusedDay,
    onChangeCalendarMode = { next ->
      if (next == PlanCalendarMode.MONTH && calendarMode == PlanCalendarMode.WEEK) {
        val midDay = ws.days.getOrNull(3)?.day ?: ws.days.first().day
        monthOffset = PlanWeekPresenter.monthOffsetForDay(System.currentTimeMillis(), graph.tzOffsetMinutes, midDay)
      }
      calendarModeName = next.name
    },
    onChangeMonth = { next -> monthOffset = next },
    onSelectMonthDay = { day ->
      weekOffset = PlanWeekPresenter.weekOffsetForDay(System.currentTimeMillis(), graph.tzOffsetMinutes, day)
      focusedDay = day
      calendarModeName = PlanCalendarMode.WEEK.name
    },
    loadDetail = { eventId -> withContext(Dispatchers.IO) { CalendarReader.readDetail(appContext, eventId) } },
    loadInvites = { eventId ->
      graph.safeIo {
        appointmentInvites.taskIdsFor(eventId.toString()).mapNotNull { taskId ->
          val task = tasks.find(taskId)?.normalized() ?: return@mapNotNull null
          val name = task.assigneeName?.takeIf { it.isNotBlank() }
            ?: task.assigneePhone?.takeIf { it.isNotBlank() }
            ?: "ผู้รับ"
          AppointmentInviteUi(
            taskId = task.id,
            assigneeName = name,
            statusText = NewAppointment.inviteStatusText(task),
          )
        }
      }.orEmpty()
    },
    onOpenInviteTask = onEditTask,
    loadNoteSummary = { eventId ->
      graph.safeIo {
        val key = eventId.toString()
        val pageId = appointmentNotes.pageIdFor(key) ?: return@safeIo null
        if (pages.page(pageId) == null) {
          appointmentNotes.unlink(key)
          return@safeIo null
        }
        AppointmentNotePage.summarize(pageId, pages.blocks(pageId))
      }
    },
    onOpenNotePage = { pageId -> graph.openPageId.value = pageId },
    onCreateNotePage = { eventId, title, day ->
      scope.launch {
        val result = graph.safeIo {
          val key = eventId.toString()
          val existingId = appointmentNotes.pageIdFor(key)
          if (existingId != null && pages.page(existingId) != null) {
            return@safeIo existingId to false
          }
          if (existingId != null) appointmentNotes.unlink(key)
          val pageId = UUID.randomUUID().toString()
          val now = System.currentTimeMillis()
          val built = AppointmentNotePage.build(
            pageId = pageId,
            appointmentTitle = title,
            day = day,
            noteText = null,
            nowUtcMs = now,
            newBlockId = { UUID.randomUUID().toString() },
          )
          pages.putPage(built.page)
          pages.putBlocks(pageId, built.blocks.map { BlockWriteOp.Upsert(it) })
          appointmentNotes.link(key, pageId)
          pageId to true
        }
        if (result == null) {
          context.toastNotSaved()
          return@launch
        }
        val (pageId, created) = result
        if (created) graph.schedulePageReindex(pageId)
        graph.openPageId.value = pageId
      }
    },
    openEvent = { eventId, beginUtcMs, endUtcMs ->
      // Samsung Calendar ignores a bare events/<id> view and lands on the month: the begin/end extras open the event,
      // and CLEAR_TASK is needed when the calendar is already open (it otherwise resumes its old screen).
      val intent = android.content.Intent(
        android.content.Intent.ACTION_VIEW,
        android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, eventId),
      ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
      beginUtcMs?.let { intent.putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
      endUtcMs?.let { intent.putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, it) }
      runCatching { appContext.startActivity(intent) }
    },
    onAcceptSuggestion = { item ->
      scope.launch {
        val scheduled = graph.safeIo {
          planWeek.scheduleSuggestion(item, System.currentTimeMillis(), UUID.randomUUID().toString())
        }
        if (scheduled != null) graph.offersVersion.update { it + 1 } else context.toastNotSaved()
      }
    },
    onSnoozeSuggestion = { item ->
      scope.launch {
        if (graph.safeIo { planWeek.snoozeSuggestion(item, System.currentTimeMillis()) } == true) {
          snoozeVersion++
        } else {
          context.toastNotSaved()
        }
      }
    },
    onAcceptOffer = decisionsHandler.onConfirm,
    onDeclineOffer = decisionsHandler.onDismiss,
    todayHabits = todayHabits,
    onToggleTodayHabit = { id -> toggleHabit(id, graph.today(System.currentTimeMillis())) },
    onToggleCalendarHabit = toggleHabit,
    onOpenHabitSetup = onOpenHabitSetup,
    onSetAppointmentImportance = { eventId, importance ->
      scope.launch {
        if (graph.safeIo { planWeek.setAppointmentImportance(eventId, importance) } == true) {
          snoozeVersion++
        } else {
          context.toastNotSaved()
        }
      }
    },
    contentPadding = contentPadding,
  )

  addDraft?.let { draft ->
    var imageIndex = 0
    val attachmentChips = pendingAttachments.map { att ->
      val label = if (att.isImage) "รูป ${++imageIndex}" else att.fileName
      PendingAttachmentUi(id = att.attachmentId, label = label, isImage = att.isImage)
    }
    AddAppointmentDialog(
      draft = draft,
      onDraftChange = { addDraft = it },
      conflictText = addConflict,
      saving = savingAppointment,
      onSave = {
        if (CalendarWriter.canWrite(context)) {
          performSaveAppointment(draft)
        } else {
          pendingSaveAfterPermission = true
          calendarPermission.launch(
            arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
          )
        }
      },
      onDismiss = {
        releaseDraftAttachments(deleteStored = true)
        addDraft = null
        addConflict = null
      },
      onPickInvitee = {
        runCatching { contactPicker.launch(pickContactIntent()) }
          .onFailure { Toast.makeText(context, "ไม่พบแอปรายชื่อ", Toast.LENGTH_SHORT).show() }
      },
      onPickEmail = {
        runCatching { emailPicker.launch(pickEmailIntent()) }
          .onFailure { Toast.makeText(context, "ไม่พบแอปรายชื่อ", Toast.LENGTH_SHORT).show() }
      },
      attachments = attachmentChips,
      attaching = attachingCount > 0,
      onAttachImage = {
        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
      },
      onAttachFile = {
        filePicker.launch(ATTACH_FILE_TYPES)
      },
      onRemoveAttachment = { attId ->
        val pageId = noteRef.pageId
        pendingAttachments = pendingAttachments.filterNot { it.attachmentId == attId }
        if (pageId != null) {
          graph.scope.launch { graph.safeIo { pages.attachments?.delete(pageId, attId) } }
        }
      },
    )
  }
}
