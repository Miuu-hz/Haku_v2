package com.bbpillow.haku.surface.a2a

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.network.external.A2aProposalState
import com.bbpillow.haku.network.external.A2aTaskAttachmentInput
import com.bbpillow.haku.network.external.A2aTaskLimits
import com.bbpillow.haku.network.external.A2aTaskRules
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.settings.PcLinkConnStatus
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

data class A2aDraftAttachmentUi(
  val pageId: String,
  val title: String?,
  val text: String,
  val truncated: Boolean = false,
)

data class A2aTasksUiState(
  val draftPrompt: String = "",
  val draftAttachment: A2aDraftAttachmentUi? = null,
  val tasks: List<A2aTaskSummaryRecord> = emptyList(),
  val results: Map<String, String> = emptyMap(),
  val starting: Boolean = false,
  val refreshing: Boolean = false,
  val stoppingTaskIds: Set<String> = emptySet(),
  val loadingResultTaskIds: Set<String> = emptySet(),
  val failedResultTaskIds: Set<String> = emptySet(),
  val error: String? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun A2aTaskScreen(
  state: A2aTasksUiState,
  connStatus: PcLinkConnStatus,
  pairedDesktopName: String?,
  pendingProposalsCount: Int = 0,
  onBack: () -> Unit,
  onEnablePcConnect: () -> Unit,
  onPromptChange: (String) -> Unit,
  onRemoveAttachment: () -> Unit,
  onConfirmSend: (prompt: String, attachment: A2aDraftAttachmentUi?) -> Unit,
  onRefreshTasks: () -> Unit,
  onStopTask: (taskId: String) -> Unit,
  onViewResult: (taskId: String) -> Unit,
  onOpenProposals: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var showPreviewModal by remember { mutableStateOf(false) }
  var viewingResultTaskId by remember { mutableStateOf<String?>(null) }

  val trimmedPrompt = state.draftPrompt.trim()
  val attachmentChars = state.draftAttachment?.text?.length ?: 0
  val totalChars = state.draftPrompt.length + attachmentChars

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle(
      title = "ส่งงานให้คอม",
      onBack = onBack,
      eyebrow = pairedDesktopName?.let { "Haku Desktop · $it" } ?: "A2A",
    )

    ConnectionStatusCard(
      status = connStatus,
      onEnablePcConnect = onEnablePcConnect,
    )

    state.error?.let { err ->
      SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Red) {
        Text(err, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
      }
    }

    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        state.draftAttachment?.let { att ->
          AttachedPageChip(
            attachment = att,
            onRemove = onRemoveAttachment,
          )
        }

        OutlinedTextField(
          value = state.draftPrompt,
          onValueChange = { raw ->
            onPromptChange(raw.take(A2aTaskLimits.MAX_PROMPT_CHARS))
          },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("คำสั่งให้คอม") },
          placeholder = { Text("เช่น ช่วยสรุปประเด็นสำคัญและร่างแผนงาน") },
          enabled = !state.starting,
          minLines = 3,
          maxLines = 6,
          supportingText = {
            val counter = if (state.draftAttachment != null) {
              "${state.draftPrompt.length}/${A2aTaskLimits.MAX_PROMPT_CHARS} · รวม $totalChars/${A2aTaskLimits.MAX_COMBINED_CHARS} ตัวอักษร"
            } else {
              "${state.draftPrompt.length}/${A2aTaskLimits.MAX_PROMPT_CHARS} ตัวอักษร"
            }
            Text(counter)
          },
          textStyle = MaterialTheme.typography.bodyMedium,
        )

        CapsuleButton(
          text = if (state.starting) "กำลังส่ง…" else "ตรวจสอบก่อนส่ง",
          enabled = !state.starting &&
            trimmedPrompt.isNotEmpty() &&
            totalChars <= A2aTaskLimits.MAX_COMBINED_CHARS &&
            connStatus == PcLinkConnStatus.CONNECTED,
          onClick = { showPreviewModal = true },
          modifier = Modifier.fillMaxWidth(),
        )

        if (connStatus != PcLinkConnStatus.CONNECTED) {
          Text(
            text = "ต้องเชื่อมคอมสำเร็จก่อนจึงจะส่งงานได้",
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      CapsuleButton(
        text = "เปิดข้อเสนอที่รอรับ",
        onClick = onOpenProposals,
        outline = true,
        modifier = Modifier.weight(1f),
      )
      if (pendingProposalsCount > 0) {
        StatusChip(text = "รอรับ $pendingProposalsCount", tone = SemanticTone.VIOLET)
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      SectionLabel("งานบนคอม")
      if (connStatus == PcLinkConnStatus.CONNECTED) {
        Text(
          text = if (state.refreshing) "กำลังรีเฟรช…" else "รีเฟรช",
          style = MaterialTheme.typography.labelMedium,
          color = if (state.refreshing) HakuColors.Muted else HakuColors.BlueInk,
          modifier = Modifier
            .clickable(enabled = !state.refreshing, role = Role.Button) { onRefreshTasks() }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        )
      }
    }

    if (state.tasks.isEmpty()) {
      SurfaceCard(Modifier.fillMaxWidth()) {
        Text(
          text = "ยังไม่มีงานที่ส่งให้คอม",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    } else {
      state.tasks.forEach { task ->
        A2aTaskCard(
          task = task,
          stopping = task.taskId in state.stoppingTaskIds,
          loadingResult = task.taskId in state.loadingResultTaskIds,
          hasCachedResult = state.results.containsKey(task.taskId),
          onStop = { onStopTask(task.taskId) },
          onViewResult = {
            viewingResultTaskId = task.taskId
            onViewResult(task.taskId)
          },
        )
      }
    }
  }

  if (showPreviewModal) {
    val preview = remember(state.draftPrompt, state.draftAttachment) {
      A2aTaskRules.buildPreview(
        A2aTaskStartInput(
          clientTaskId = "preview",
          prompt = state.draftPrompt,
          attachment = state.draftAttachment?.let {
            A2aTaskAttachmentInput(title = it.title, text = it.text)
          },
        ),
      )
    }
    AlertDialog(
      onDismissRequest = { showPreviewModal = false },
      title = { Text("ตรวจสอบก่อนส่ง", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            StatusChip(text = "คิดและเขียนเท่านั้น", tone = SemanticTone.BLUE)
            Text(
              text = "${preview.totalChars} ตัวอักษร",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
            )
          }
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 320.dp)
              .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
              .border(1.dp, HakuColors.Line, HakuRadius.Small)
              .verticalScroll(rememberScrollState())
              .padding(12.dp),
          ) {
            Text(
              text = preview.outboundText,
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Ink,
            )
          }
        }
      },
      confirmButton = {
        CapsuleButton(
          text = "ยืนยันส่งให้คอม",
          enabled = !state.starting && preview.prompt.isNotEmpty(),
          onClick = {
            showPreviewModal = false
            onConfirmSend(preview.prompt, state.draftAttachment)
          },
        )
      },
      dismissButton = {
        CapsuleButton(
          text = "ยกเลิก",
          onClick = { showPreviewModal = false },
          outline = true,
        )
      },
      containerColor = HakuColors.Surface,
      shape = HakuRadius.Card,
    )
  }

  viewingResultTaskId?.let { taskId ->
    val task = state.tasks.firstOrNull { it.taskId == taskId }
    val cached = state.results[taskId]
    val loading = taskId in state.loadingResultTaskIds
    val failed = taskId in state.failedResultTaskIds && cached == null
    val bodyText = when {
      cached != null -> cached
      loading -> "กำลังโหลดผลลัพธ์…"
      else -> task?.preview?.ifBlank { null } ?: "ยังไม่มีผลลัพธ์"
    }
    AlertDialog(
      onDismissRequest = { viewingResultTaskId = null },
      title = {
        Text(
          text = task?.title?.ifBlank { "ผลลัพธ์จากคอม" } ?: "ผลลัพธ์จากคอม",
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (failed) {
            Text(
              text = "โหลดผลเต็มไม่สำเร็จ แสดงตัวอย่างแทน",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.OrangeInk,
            )
          }
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 360.dp)
              .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
              .border(1.dp, HakuColors.Line, HakuRadius.Small)
              .verticalScroll(rememberScrollState())
              .padding(12.dp),
          ) {
            Text(
              text = bodyText,
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Ink,
            )
          }
        }
      },
      confirmButton = {
        CapsuleButton(
          text = "ปิด",
          onClick = { viewingResultTaskId = null },
        )
      },
      containerColor = HakuColors.Surface,
      shape = HakuRadius.Card,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectionStatusCard(
  status: PcLinkConnStatus,
  onEnablePcConnect: () -> Unit,
) {
  val (chipText, chipTone, showCheck) = when (status) {
    PcLinkConnStatus.CONNECTED -> Triple("เชื่อมอยู่", SemanticTone.GREEN, true)
    PcLinkConnStatus.CONNECTING -> Triple("กำลังเชื่อมต่อ…", SemanticTone.ORANGE, false)
    PcLinkConnStatus.WAITING_NETWORK -> Triple("รออินเทอร์เน็ต", SemanticTone.GREY, false)
    PcLinkConnStatus.PC_OFFLINE -> Triple("คอมออฟไลน์ · กำลังลองใหม่", SemanticTone.ORANGE, false)
    PcLinkConnStatus.OFF -> Triple("ปิดอยู่", SemanticTone.GREY, false)
  }

  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = "สถานะเชื่อมคอม",
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
        )
        StatusChip(text = chipText, tone = chipTone, showCheck = showCheck)
      }
      if (status == PcLinkConnStatus.OFF) {
        Text(
          text = "เชื่อมคอมปิดอยู่ เปิดเพื่อส่งงานให้คอมทำต่อ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        CapsuleButton(
          text = "เปิดเชื่อมคอม",
          onClick = onEnablePcConnect,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
  }
}

@Composable
private fun AttachedPageChip(
  attachment: A2aDraftAttachmentUi,
  onRemove: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
      .border(1.dp, HakuColors.Line, HakuRadius.Small)
      .padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = HakuIcons.File,
      contentDescription = null,
      tint = HakuColors.Body,
      modifier = Modifier.size(18.dp),
    )
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = attachment.title?.takeIf { it.isNotBlank() } ?: "โน้ตที่แนบ",
        style = MaterialTheme.typography.labelLarge,
        color = HakuColors.Ink,
      )
      val meta = buildString {
        append("${attachment.text.length} ตัวอักษร")
        if (attachment.truncated) append(" · ตัดทอนบางส่วน")
      }
      Text(
        text = meta,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
    Box(
      modifier = Modifier
        .defaultMinSize(minHeight = 36.dp)
        .clickable(role = Role.Button, onClickLabel = "เอาโน้ตแนบออก", onClick = onRemove)
        .padding(horizontal = 8.dp, vertical = 6.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = "เอาออก",
        style = MaterialTheme.typography.labelMedium,
        color = HakuColors.RedInk,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun A2aTaskCard(
  task: A2aTaskSummaryRecord,
  stopping: Boolean,
  loadingResult: Boolean,
  hasCachedResult: Boolean,
  onStop: () -> Unit,
  onViewResult: () -> Unit,
) {
  val (stateLabel, stateTone, stateCheck) = when (task.state) {
    A2aTaskState.QUEUED -> {
      val label = if (task.queuePosition > 0) "รอคิว #${task.queuePosition}" else "รอคิว"
      Triple(label, SemanticTone.GREY, false)
    }
    A2aTaskState.RUNNING -> Triple("กำลังทำ…", SemanticTone.BLUE, false)
    A2aTaskState.DONE -> Triple("เสร็จแล้ว", SemanticTone.GREEN, true)
    A2aTaskState.FAILED -> Triple("ไม่สำเร็จ", SemanticTone.RED, false)
    A2aTaskState.STOPPED -> Triple("หยุดแล้ว", SemanticTone.ORANGE, false)
  }

  val proposalBadge: Pair<String, SemanticTone>? = when (task.proposalState) {
    A2aProposalState.NONE -> null
    A2aProposalState.SENDING -> "กำลังส่งโน้ต…" to SemanticTone.VIOLET
    A2aProposalState.NEEDS_CONSENT -> "รออนุญาตส่งโน้ต" to SemanticTone.ORANGE
    A2aProposalState.DELIVERED -> "ส่งข้อเสนอโน้ตแล้ว" to SemanticTone.VIOLET
    A2aProposalState.PENDING_DELIVERY -> "รอส่งข้อเสนอโน้ต" to SemanticTone.ORANGE
    A2aProposalState.FAILED -> "ส่งข้อเสนอไม่สำเร็จ" to SemanticTone.RED
  }

  val canStop = task.state == A2aTaskState.QUEUED || task.state == A2aTaskState.RUNNING
  val canViewResult = task.outputChars > 0 ||
    task.state == A2aTaskState.DONE ||
    task.state == A2aTaskState.STOPPED ||
    hasCachedResult

  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = task.title.ifBlank { "งาน A2A" },
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
      )

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        StatusChip(text = stateLabel, tone = stateTone, showCheck = stateCheck)
        if (proposalBadge != null) {
          StatusChip(text = proposalBadge.first, tone = proposalBadge.second)
        }
        if (task.outputChars > 0) {
          Text(
            text = "${task.outputChars} ตัวอักษร",
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
            modifier = Modifier.align(Alignment.CenterVertically),
          )
        }
      }

      if (task.preview.isNotBlank()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
            .border(1.dp, HakuColors.Line, HakuRadius.Small)
            .padding(10.dp),
        ) {
          Text(
            text = task.preview,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Body,
          )
        }
      }

      task.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
        Text(text = err, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
      }

      task.proposalMessage?.takeIf { it.isNotBlank() }?.let { msg ->
        Text(text = msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }

      if (canStop || canViewResult) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (canStop) {
            CapsuleButton(
              text = if (stopping) "กำลังหยุด…" else "หยุด",
              enabled = !stopping,
              onClick = onStop,
              outline = true,
              modifier = Modifier.weight(1f),
            )
          }
          if (canViewResult) {
            CapsuleButton(
              text = if (loadingResult) "กำลังโหลด…" else "ดูผลลัพธ์",
              enabled = !loadingResult,
              onClick = onViewResult,
              outline = true,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }
}
