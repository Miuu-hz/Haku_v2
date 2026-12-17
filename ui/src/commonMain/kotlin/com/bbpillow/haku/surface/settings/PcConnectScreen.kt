package com.bbpillow.haku.surface.settings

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalProposalViewOutput
import com.bbpillow.haku.network.external.ExternalTool
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private const val DEFAULT_TZ_OFFSET_MINUTES = 7 * 60

enum class PcLinkConnStatus {
  OFF,
  CONNECTING,
  CONNECTED,
  WAITING_NETWORK,
  PC_OFFLINE,
}

data class PendingPairingUi(
  val desktopName: String,
  val sas6: String,
)

data class PcConnectUiState(
  val enabled: Boolean = false,
  val status: PcLinkConnStatus = PcLinkConnStatus.OFF,
  val pairedDesktopName: String? = null,
  val pendingPairing: PendingPairingUi? = null,
  val pairingInProgress: Boolean = false,
  val error: String? = null,
  val pendingRequests: List<ExternalConsentRequestRecord> = emptyList(),
  val pendingProposals: List<ExternalProposalViewOutput> = emptyList(),
  val busyProposalIds: Set<String> = emptySet(),
  val accessLogs: List<ExternalAccessLogRecord> = emptyList(),
)

/**
 * Settings screen ("เชื่อมคอม") for pairing Haku Desktop over the encrypted HTTPS relay (Phone Link v1),
 * approving pending memory access requests, and inspecting the recent access log.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PcConnectScreen(
  state: PcConnectUiState,
  onToggle: (Boolean) -> Unit,
  onStartPairing: (pairingCode: String) -> Unit,
  onConfirmPairing: () -> Unit,
  onCancelPairing: () -> Unit,
  onUnpair: () -> Unit,
  onAllowOnce: (String) -> Unit,
  onAllowHour: (String) -> Unit,
  onDeny: (String) -> Unit,
  onAcceptProposal: (String) -> Unit = {},
  onRejectProposal: (String) -> Unit = {},
  onBack: () -> Unit,
  tzOffsetMinutes: Int = DEFAULT_TZ_OFFSET_MINUTES,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("เชื่อมคอม", onBack, eyebrow = "เชื่อมต่อ Haku Desktop ผ่านอินเทอร์เน็ตแบบเข้ารหัส")

    PcConnectSwitchCard(
      enabled = state.enabled,
      status = state.status,
      canToggle = state.pairedDesktopName != null || state.enabled,
      onToggle = onToggle,
    )

    state.error?.let { err ->
      SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Red) {
        Text(err, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
      }
    }

    val pending = state.pendingPairing
    val pairedName = state.pairedDesktopName
    when {
      pending != null -> {
        PendingSasCard(
          pending = pending,
          inProgress = state.pairingInProgress,
          onConfirm = onConfirmPairing,
          onCancel = onCancelPairing,
        )
      }
      pairedName != null -> {
        PairedDesktopCard(
          desktopName = pairedName,
          onUnpair = onUnpair,
        )
      }
      else -> {
        PairingStartCard(
          inProgress = state.pairingInProgress,
          onStartPairing = onStartPairing,
        )
      }
    }

    SectionLabel("คำขอที่รออนุญาต", Modifier.padding(top = 4.dp))
    if (state.pendingRequests.isEmpty()) {
      SurfaceCard(Modifier.fillMaxWidth()) {
        Text(
          "ไม่มีคำขอที่รออนุญาต",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    } else {
      state.pendingRequests.forEach { req ->
        PendingRequestCard(
          req = req,
          tzOffsetMinutes = tzOffsetMinutes,
          onAllowOnce = { onAllowOnce(req.id) },
          onAllowHour = { onAllowHour(req.id) },
          onDeny = { onDeny(req.id) },
        )
      }
    }

    SectionLabel("ข้อเสนอที่รอรับ", Modifier.padding(top = 4.dp))
    if (state.pendingProposals.isEmpty()) {
      SurfaceCard(Modifier.fillMaxWidth()) {
        Text(
          "ไม่มีข้อเสนอที่รอรับ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    } else {
      state.pendingProposals.forEach { proposal ->
        PendingProposalCard(
          proposal = proposal,
          busy = proposal.note.id in state.busyProposalIds,
          tzOffsetMinutes = tzOffsetMinutes,
          onAccept = { onAcceptProposal(proposal.note.id) },
          onReject = { onRejectProposal(proposal.note.id) },
        )
      }
    }

    SectionLabel("ประวัติการเข้าถึงล่าสุด", Modifier.padding(top = 4.dp))
    AccessLogCard(logs = state.accessLogs, tzOffsetMinutes = tzOffsetMinutes)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PcConnectSwitchCard(
  enabled: Boolean,
  status: PcLinkConnStatus,
  canToggle: Boolean,
  onToggle: (Boolean) -> Unit,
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
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              "เปิดให้คอมเชื่อม",
              style = MaterialTheme.typography.titleSmall,
              color = HakuColors.Ink,
            )
            StatusChip(
              text = chipText,
              tone = chipTone,
              showCheck = showCheck,
            )
          }
        }
        HakuSwitch(checked = enabled, enabled = canToggle, onCheckedChange = onToggle)
      }
      Text(
        "ค้นและอ่านทุกความจำที่ไม่ได้ล็อก (รวมบันทึกรายวัน) · เสนอโน้ตและแก้หน้าโน้ตกับประชุมได้เมื่อคุณอนุญาต · ไม่เห็นหน้าที่ล็อกและไฟล์เสียง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Ink,
      )
      Text(
        "เชื่อมต่อผ่าน relay.phopy.net แบบเข้ารหัสสองทาง · ค้างไว้จนกว่าจะไม่มีเน็ตหรือปิดเอง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
}

@Composable
private fun PairingStartCard(
  inProgress: Boolean,
  onStartPairing: (pairingCode: String) -> Unit,
) {
  var codeInput by rememberSaveable { mutableStateOf("") }

  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        "จับคู่กับคอมพิวเตอร์",
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
      )
      OutlinedTextField(
        value = codeInput,
        onValueChange = { codeInput = it.take(MAX_CODE_INPUT_CHARS) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("รหัสจับคู่") },
        placeholder = { Text("XXXX-XXXX") },
        supportingText = { Text("เปิด Haku Desktop → ตั้งค่า → เริ่มจับคู่มือถือ แล้วพิมพ์รหัส 8 ตัวที่นี่") },
        singleLine = true,
        enabled = !inProgress,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
        textStyle = MaterialTheme.typography.bodyMedium,
      )
      CapsuleButton(
        text = "เริ่มจับคู่",
        enabled = !inProgress && codeInput.filterNot { it.isWhitespace() || it == '-' }.length == 8,
        onClick = { onStartPairing(codeInput.trim()) },
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

private const val MAX_CODE_INPUT_CHARS = 12

@Composable
private fun PendingSasCard(
  pending: PendingPairingUi,
  inProgress: Boolean,
  onConfirm: () -> Unit,
  onCancel: () -> Unit,
) {
  val formattedSas = if (pending.sas6.length == 6) {
    "${pending.sas6.substring(0, 3)} ${pending.sas6.substring(3, 6)}"
  } else {
    pending.sas6
  }

  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        pending.desktopName,
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
      )
      Box(
        Modifier
          .fillMaxWidth()
          .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
          .border(1.dp, HakuColors.Line, HakuRadius.Small)
          .padding(horizontal = 16.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = formattedSas,
          style = MaterialTheme.typography.headlineMedium.copy(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 32.sp,
            letterSpacing = 2.sp,
          ),
          color = HakuColors.Ink,
          textAlign = TextAlign.Center,
        )
      }
      Text(
        "ตรวจสอบว่ารหัส 6 หลักตรงกับหน้าจอคอม แล้วกดยืนยันบนมือถือ",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CapsuleButton(
          text = "ไม่ตรง",
          onClick = onCancel,
          outline = true,
          enabled = !inProgress,
          modifier = Modifier.weight(1f),
        )
        CapsuleButton(
          text = "ตรงกัน จับคู่",
          onClick = onConfirm,
          enabled = !inProgress,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun PairedDesktopCard(
  desktopName: String,
  onUnpair: () -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        "จับคู่แล้ว: $desktopName",
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Ink,
      )
      CapsuleButton(
        text = "ยกเลิกการจับคู่",
        onClick = onUnpair,
        outline = true,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingRequestCard(
  req: ExternalConsentRequestRecord,
  tzOffsetMinutes: Int,
  onAllowOnce: () -> Unit,
  onAllowHour: () -> Unit,
  onDeny: () -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Orange) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(req.summary, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
        Text(
          formatLocalTimestamp(req.atEpochMs, tzOffsetMinutes),
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
      FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CapsuleButton(text = "อนุญาตครั้งเดียว", onClick = onAllowOnce)
        CapsuleButton(text = "อนุญาต 1 ชม.", onClick = onAllowHour)
        CapsuleButton(text = "ไม่อนุญาต", onClick = onDeny, outline = true)
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingProposalCard(
  proposal: ExternalProposalViewOutput,
  busy: Boolean,
  tzOffsetMinutes: Int,
  onAccept: () -> Unit,
  onReject: () -> Unit,
) {
  var expanded by rememberSaveable(proposal.note.id) { mutableStateOf(false) }
  val isTargeted = proposal.note.targetPageId != null
  val targetSummary = if (isTargeted) {
    "หน้าปลายทาง: ${proposal.targetPageTitle ?: "ไม่พบหน้าปลายทาง"}"
  } else {
    "สร้างเป็นโน้ตใหม่"
  }
  val isLongPreview = proposal.note.text.length > 180 || proposal.note.text.count { it == '\n' } >= 4

  SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Violet) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          StatusChip(text = "AI เขียน · รอรับ", tone = SemanticTone.VIOLET)
          Text(
            text = formatLocalTimestamp(proposal.note.atEpochMs, tzOffsetMinutes),
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
        }
        Text(
          text = targetSummary,
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
        )
      }

      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = proposal.note.text,
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Body,
          maxLines = if (expanded) Int.MAX_VALUE else 4,
          overflow = TextOverflow.Ellipsis,
        )
        if (isLongPreview) {
          Text(
            text = if (expanded) "ย่อ" else "ดูทั้งหมด",
            style = MaterialTheme.typography.labelMedium,
            color = HakuColors.VioletInk,
            modifier = Modifier.clickable { expanded = !expanded },
          )
        }
      }

      if (!proposal.targetAvailable) {
        val warning = if (isTargeted) {
          "หน้าปลายทางถูกล็อก ถูกลบ หรือไม่มีสิทธิ์เพิ่มบล็อกในขณะนี้"
        } else {
          "โปรเจกต์นี้ไม่อนุญาตให้สร้างโน้ตใหม่แล้ว"
        }
        Text(
          text = warning,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.RedInk,
        )
      }

      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CapsuleButton(
          text = "รับ",
          enabled = proposal.targetAvailable && !busy,
          onClick = onAccept,
          modifier = Modifier.weight(1f),
        )
        CapsuleButton(
          text = "ไม่รับ",
          enabled = !busy,
          outline = true,
          onClick = onReject,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccessLogCard(logs: List<ExternalAccessLogRecord>, tzOffsetMinutes: Int) {
  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
    if (logs.isEmpty()) {
      Text(
        text = "ยังไม่มีประวัติการเข้าถึง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(vertical = 12.dp),
      )
    } else {
      logs.forEachIndexed { index, row ->
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
          FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              text = row.tool.thaiToolLabel(),
              style = MaterialTheme.typography.bodyMedium,
              color = HakuColors.Ink,
              modifier = Modifier.weight(1f, fill = false),
            )
            StatusChip(
              text = row.outcome.thaiLabel(),
              tone = row.outcome.semanticTone(),
              showCheck = row.outcome == ExternalOutcome.OK,
            )
          }
          val metaParts = buildList {
            add(formatLocalTimestamp(row.atEpochMs, tzOffsetMinutes))
            row.projectId?.takeIf { it.isNotBlank() }?.let(::add)
            if (row.outcome == ExternalOutcome.OK) {
              add("${row.charsSent} ตัวอักษร")
            }
          }
          Text(
            text = metaParts.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
            modifier = Modifier.padding(top = 4.dp),
          )
        }
        if (index < logs.lastIndex) HorizontalDivider(color = HakuColors.Line)
      }
    }
  }
}

private fun formatLocalTimestamp(atEpochMs: Long, tzOffsetMinutes: Int): String {
  val localIso = MemoryFormat.formatUtc(atEpochMs + tzOffsetMinutes * 60_000L)
  val day = localIso.substring(0, 10)
  val hhmm = localIso.substring(11, 16)
  return "${ThaiDateFormat.dayHeader(day)} $hhmm"
}

private fun String.thaiToolLabel(): String = when (this) {
  ExternalTool.LIST_PROJECTS.toolName -> "ดูรายการโปรเจกต์"
  ExternalTool.LIST_ITEMS.toolName -> "ดูรายการบันทึก"
  ExternalTool.SEARCH.toolName -> "ค้นหาความจำ"
  ExternalTool.READ_ITEM.toolName -> "อ่านความจำ"
  ExternalTool.PROPOSE_NOTE.toolName -> "เสนอโน้ต"
  ExternalTool.LIST_ATTACHMENTS.toolName -> "ดูรายชื่อไฟล์แนบ"
  ExternalTool.READ_ATTACHMENT_TEXT.toolName -> "อ่านข้อความไฟล์แนบ"
  ExternalTool.RETRIEVE_CONTEXT.toolName -> "ค้นบริบทคำถาม"
  ExternalTool.READ_PAGE_BLOCKS.toolName -> "อ่านบล็อกหน้าบันทึก"
  ExternalTool.EDIT_PAGE.toolName -> "แก้ไขหน้าบันทึก"
  else -> this
}

private fun ExternalOutcome.thaiLabel(): String = when (this) {
  ExternalOutcome.OK -> "สำเร็จ"
  ExternalOutcome.NEEDS_CONSENT -> "รออนุญาต"
  ExternalOutcome.DENIED -> "ไม่อนุญาต"
  ExternalOutcome.NOT_FOUND -> "ไม่พบข้อมูล"
  ExternalOutcome.BAD_REQUEST -> "คำขอไม่ถูกต้อง"
  ExternalOutcome.CONFLICT -> "ข้อมูลชนกัน"
  ExternalOutcome.REVOKED -> "ถูกเพิกถอน"
}

private fun ExternalOutcome.semanticTone(): SemanticTone = when (this) {
  ExternalOutcome.OK -> SemanticTone.GREEN
  ExternalOutcome.NEEDS_CONSENT, ExternalOutcome.BAD_REQUEST, ExternalOutcome.CONFLICT -> SemanticTone.ORANGE
  ExternalOutcome.DENIED, ExternalOutcome.REVOKED -> SemanticTone.RED
  ExternalOutcome.NOT_FOUND -> SemanticTone.GREY
}
