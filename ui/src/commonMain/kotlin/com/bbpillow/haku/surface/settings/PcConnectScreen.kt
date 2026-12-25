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
import com.bbpillow.haku.network.external.AiChatService
import com.bbpillow.haku.network.external.AiChatSetupStage
import com.bbpillow.haku.network.external.CloudMemoryOptions
import com.bbpillow.haku.network.external.ExternalMemoryGateway
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalOutcome
import com.bbpillow.haku.network.external.ExternalProposalViewOutput
import com.bbpillow.haku.network.external.ExternalTool
import com.bbpillow.haku.network.external.PcLinkSlot
import com.bbpillow.haku.network.external.externalSourceLabel
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.ConfirmDialog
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
  /** AI chat clients (one connection each). Revoked ones stay in the list, marked "ถอนสิทธิ์แล้ว". */
  val aiChatClients: List<AiChatClientUi> = emptyList(),
  /** This phone's Haku ID (a UUID); empty when unknown. */
  val hakuId: String = "",
  /** Connection id -> label, so a log row or proposal names its client; unknown ids show "ไม่ทราบที่มา". */
  val sourceLabels: Map<String, String> = emptyMap(),
  /** The "เพิ่มแชท AI" sheet (AI-chat state only). Holds the connect code, in memory. */
  val aiChatSetup: AiChatSetupStage = AiChatSetupStage.Closed,
  /** Personal memory the AI chat may see once the user allows a request. Off unless the user turns it on. */
  val aiChatMemory: CloudMemoryOptions = CloudMemoryOptions.OFF,
)

data class AiChatClientUi(
  val connectionId: String,
  val label: String,
  val shortId: String,
  val lastRequestEpochMs: Long?,
  val requestCount: Int,
  val revoked: Boolean,
)

/** The five user actions of one Phone Link (Haku Desktop or the AI chat). */
data class PcLinkActions(
  val onToggle: (Boolean) -> Unit,
  val onStartPairing: (pairingCode: String) -> Unit,
  val onConfirmPairing: () -> Unit,
  val onCancelPairing: () -> Unit,
  val onUnpair: () -> Unit,
)

/** What the "เพิ่มแชท AI" button and its sheet can do. */
data class AiChatSetupActions(
  val onAdd: () -> Unit,
  val onSubmit: (AiChatService, name: String) -> Unit,
  val onClose: () -> Unit,
  /** [sensitive] marks the clipboard entry so keyboards and previews hide it. */
  val onCopy: (text: String, sensitive: Boolean) -> Unit,
  val nowMs: () -> Long,
  val onMemoryOptions: (CloudMemoryOptions) -> Unit,
)

/** The wording of one link's cards, so the same composables serve Haku Desktop and the AI chat. */
private data class PcLinkTexts(
  val switchTitle: String,
  val switchBody: String,
  val switchNote: String,
  val offlineChip: String,
  val pairTitle: String,
  val pairHint: String,
  val sasHint: String,
  /** AI chat: the switch pairs by itself, so there is no code field and no digits. */
  val selfEnroll: Boolean = false,
  val pairedTitle: String? = null,
  /** Asked before unpairing; null = no question. */
  val unpairWarning: String? = null,
  val unpairText: String = "ยกเลิกการจับคู่",
)

private val DESKTOP_TEXTS = PcLinkTexts(
  switchTitle = "เปิดให้คอมเชื่อม",
  switchBody = "ค้นและอ่านทุกความจำที่ไม่ได้ล็อก (รวมบันทึกรายวัน) · เสนอโน้ตและแก้หน้าโน้ตกับประชุมได้เมื่อคุณอนุญาต · ไม่เห็นหน้าที่ล็อกและไฟล์เสียง",
  switchNote = "เชื่อมต่อผ่าน relay.phopy.net แบบเข้ารหัสสองทาง · ค้างไว้จนกว่าจะไม่มีเน็ตหรือปิดเอง",
  offlineChip = "คอมออฟไลน์ · กำลังลองใหม่",
  pairTitle = "จับคู่กับคอมพิวเตอร์",
  pairHint = "เปิด Haku Desktop → ตั้งค่า → เริ่มจับคู่มือถือ แล้วพิมพ์รหัส 8 ตัวที่นี่",
  sasHint = "ตรวจสอบว่ารหัส 6 หลักตรงกับหน้าจอคอม แล้วกดยืนยันบนมือถือภายใน 5 นาที",
)

// No end-to-end claim here: the AI chat passes through Haku's server and the AI provider.
private val AI_CHAT_TEXTS = PcLinkTexts(
  switchTitle = "เปิดให้แชท AI เชื่อม",
  switchBody = "ปิดเป็นค่าเริ่มต้น · ข้อมูลที่คุณอนุญาตจะผ่านเซิร์ฟเวอร์ของ Haku และส่งให้ผู้ให้บริการ AI เราไม่เก็บเนื้อหา · หน้าที่ล็อกไม่ถูกส่ง · AI แก้หน้าบันทึกไม่ได้ เสนอโน้ตได้เท่านั้น",
  switchNote = "ทุกคำขอต้องให้คุณกดอนุญาตก่อน และปลดล็อกมือถือเมื่อกดอนุญาตจากการแจ้งเตือน · ปิดสวิตช์แล้วแชทที่เชื่อมไว้ยังอยู่ แต่ขอข้อมูลไม่ได้จนกว่าจะเปิดใหม่",
  offlineChip = "Haku MCP ยังไม่พร้อม · กำลังลองใหม่",
  pairTitle = "",
  pairHint = "",
  sasHint = "",
  selfEnroll = true,
  pairedTitle = "เชื่อมกับเซิร์ฟเวอร์ Haku MCP แล้ว",
  unpairWarning = "แชท AI ทุกตัวที่เชื่อมไว้จะถูกตัดการเชื่อมทั้งหมด และต้องเพิ่มใหม่ถ้าจะใช้อีก",
  unpairText = "ยกเลิกการเชื่อม",
)

/**
 * Settings screen ("เชื่อมคอมและแชท AI") for pairing Haku Desktop over the encrypted HTTPS relay (Phone Link v1),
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
  onAllowToday: (String) -> Unit = {},
  onAllowUnlock: (String) -> Unit = {},
  onAcceptProposal: (String) -> Unit = {},
  onRejectProposal: (String) -> Unit = {},
  onBack: () -> Unit,
  aiChatState: PcConnectUiState? = null,
  aiChatActions: PcLinkActions? = null,
  onRevokeClient: (connectionId: String) -> Unit = {},
  onCopyHakuId: () -> Unit = {},
  aiChatSetupActions: AiChatSetupActions? = null,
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
    BackTitle(
      "เชื่อมคอมและแชท AI",
      onBack,
      eyebrow = "Haku Desktop เข้ารหัสสองทาง · แชท AI (ทดลอง) ผ่านเซิร์ฟเวอร์ Haku MCP",
    )

    if (state.hakuId.isNotEmpty()) HakuIdCard(state.hakuId, onCopyHakuId)

    PcLinkSection(
      state = state,
      actions = PcLinkActions(onToggle, onStartPairing, onConfirmPairing, onCancelPairing, onUnpair),
      texts = DESKTOP_TEXTS,
    )

    if (aiChatState != null && aiChatActions != null) {
      SectionLabel("แชท AI (ทดลอง)", Modifier.padding(top = 4.dp))
      PcLinkSection(state = aiChatState, actions = aiChatActions, texts = AI_CHAT_TEXTS, onAddAiChat = aiChatSetupActions?.onAdd)
      aiChatSetupActions?.let {
        AiChatSeeCard(aiChatState.aiChatMemory, it.onMemoryOptions)
        AiChatSetupDialog(aiChatState.aiChatSetup, it, aiChatState.aiChatMemory)
      }
      AiChatClientsCard(aiChatState.aiChatClients, tzOffsetMinutes, onRevokeClient)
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
          onAllowToday = { onAllowToday(req.id) },
          onAllowUnlock = { onAllowUnlock(req.id) },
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
          source = sourceLabel(proposal.note.connectionId, state.sourceLabels),
          busy = proposal.note.id in state.busyProposalIds,
          tzOffsetMinutes = tzOffsetMinutes,
          onAccept = { onAcceptProposal(proposal.note.id) },
          onReject = { onRejectProposal(proposal.note.id) },
        )
      }
    }

    SectionLabel("ประวัติการเข้าถึงล่าสุด", Modifier.padding(top = 4.dp))
    AccessLogCard(logs = state.accessLogs, tzOffsetMinutes = tzOffsetMinutes, labels = state.sourceLabels)
  }
}

@Composable
private fun HakuIdCard(hakuId: String, onCopy: () -> Unit) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("Haku ID ของเครื่องนี้", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      Text(
        hakuId,
        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        color = HakuColors.Ink,
      )
      Text(
        "ใช้บอกว่าเป็นเครื่องของคุณ ไม่ใช่รหัสผ่าน และไม่ถูกส่งให้ผู้ให้บริการ AI",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
      CapsuleButton(text = "คัดลอก", onClick = onCopy, outline = true, modifier = Modifier.fillMaxWidth())
    }
  }
}

/** What the AI chat may see. Unlocked notes follow each request's consent; the two personal kinds are off until turned on. */
@Composable
private fun AiChatSeeCard(options: CloudMemoryOptions, onChange: (CloudMemoryOptions) -> Unit) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text("แชท AI เห็นอะไรได้บ้าง", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      Text("บันทึกที่ไม่ได้ล็อก: เห็นได้เมื่อคุณอนุญาต", style = MaterialTheme.typography.bodySmall, color = HakuColors.Ink)
      SeeRow(
        "ความจำเกี่ยวกับตัวคุณ",
        "สิ่งที่ Haku จดจำเกี่ยวกับคุณ เช่น ความสนใจและโครงการ เมื่ออนุญาต เนื้อหาจะถูกส่งให้บริษัทเจ้าของแชทนั้น",
        options.core,
      ) { onChange(options.copy(core = it)) }
      SeeRow(
        "ไดอารีรายวัน",
        "สิ่งที่ Haku จดให้เองในแต่ละวัน เมื่ออนุญาต เนื้อหาจะถูกส่งให้บริษัทเจ้าของแชทนั้น · หน้าบันทึกประจำวันที่คุณเขียนเองเป็นไปตามการล็อกของหน้านั้น",
        options.daily,
      ) { onChange(options.copy(daily = it)) }
      SeeRow(
        "ชื่อหน้าที่ล็อก",
        "AI เห็นแค่ชื่อ ไม่เห็นเนื้อหา และขอเปิดได้ทีละหน้า 30 นาที · ใช้กับ AI บนคอมที่เชื่อมไว้ด้วย",
        options.lockedTitles,
      ) { onChange(options.copy(lockedTitles = it)) }
      if (options.lockedTitles) {
        SeeRow(
          "สรุปสั้นของหน้าที่ล็อก",
          "ส่งสรุป 1-3 ประโยคที่ Haku เขียนในเครื่องไปพร้อมชื่อ ตัวเลขถูกปิดไว้ · หน้าที่สั้นมากหรือซ่อนหัวข้อไว้จะไม่ส่งสรุป",
          options.lockedSummaries,
        ) { onChange(options.copy(lockedSummaries = it)) }
      }
    }
  }
}

@Composable
internal fun SeeRow(title: String, line: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
      Text(line, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
    HakuSwitch(checked = checked, onCheckedChange = onChange)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiChatClientsCard(clients: List<AiChatClientUi>, tzOffsetMinutes: Int, onRevoke: (String) -> Unit) {
  var revoking by rememberSaveable { mutableStateOf<String?>(null) }
  SectionLabel("แชท AI ที่เคยขอข้อมูล", Modifier.padding(top = 4.dp))
  if (clients.isEmpty()) {
    SurfaceCard(Modifier.fillMaxWidth()) {
      Text(
        "ยังไม่มีแชท AI ที่เชื่อมไว้ กดเพิ่มแชท AI ด้านบนเพื่อเริ่ม",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
  clients.forEach { c ->
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(c.label, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
          if (c.revoked) StatusChip(text = "ถอนสิทธิ์แล้ว", tone = SemanticTone.RED)
        }
        val last = c.lastRequestEpochMs?.let { "ขอล่าสุด ${formatLocalTimestamp(it, tzOffsetMinutes)}" } ?: "ยังไม่มีคำขอ"
        Text(
          "รหัส ${c.shortId} · $last · ${c.requestCount} ครั้งในประวัติล่าสุด",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        if (!c.revoked) {
          CapsuleButton(text = "ถอนสิทธิ์", onClick = { revoking = c.connectionId }, outline = true, modifier = Modifier.fillMaxWidth())
        }
      }
    }
  }
  clients.firstOrNull { it.connectionId == revoking }?.let { c ->
    ConfirmDialog(
      title = "ถอนสิทธิ์ ${c.label}?",
      message = "แชทนี้จะขอข้อมูลจาก Haku ไม่ได้อีก คำขอที่รออยู่และการอนุญาตที่ให้ไว้จะหายทันที",
      confirmText = "ถอนสิทธิ์",
      onConfirm = { onRevoke(c.connectionId); revoking = null },
      onDismiss = { revoking = null },
    )
  }
}

/** Switch card, error, and the pairing / SAS / paired card of one link. */
@Composable
private fun PcLinkSection(
  state: PcConnectUiState,
  actions: PcLinkActions,
  texts: PcLinkTexts,
  onAddAiChat: (() -> Unit)? = null,
) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    PcConnectSwitchCard(
      enabled = state.enabled,
      status = state.status,
      canToggle = texts.selfEnroll || state.pairedDesktopName != null || state.enabled,
      onToggle = actions.onToggle,
      texts = texts,
    )

    state.error?.let { err ->
      SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Red) {
        Text(err, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
      }
    }

    if (texts.selfEnroll && onAddAiChat != null) {
      CapsuleButton(text = "เพิ่มแชท AI", onClick = onAddAiChat, modifier = Modifier.fillMaxWidth())
    }

    val pending = state.pendingPairing
    val pairedName = state.pairedDesktopName
    when {
      texts.selfEnroll && pairedName == null -> Unit
      texts.selfEnroll -> PairedDesktopCard(texts.pairedTitle.orEmpty(), texts.unpairText, texts.unpairWarning, actions.onUnpair)
      pending != null -> PendingSasCard(
        pending = pending,
        inProgress = state.pairingInProgress,
        onConfirm = actions.onConfirmPairing,
        onCancel = actions.onCancelPairing,
        hint = texts.sasHint,
      )
      pairedName != null -> PairedDesktopCard("จับคู่แล้ว: $pairedName", texts.unpairText, texts.unpairWarning, actions.onUnpair)
      else -> PairingStartCard(
        inProgress = state.pairingInProgress,
        onStartPairing = actions.onStartPairing,
        title = texts.pairTitle,
        hint = texts.pairHint,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PcConnectSwitchCard(
  enabled: Boolean,
  status: PcLinkConnStatus,
  canToggle: Boolean,
  onToggle: (Boolean) -> Unit,
  texts: PcLinkTexts,
) {
  val (chipText, chipTone, showCheck) = when (status) {
    PcLinkConnStatus.CONNECTED -> Triple("เชื่อมอยู่", SemanticTone.GREEN, true)
    PcLinkConnStatus.CONNECTING -> Triple("กำลังเชื่อมต่อ…", SemanticTone.ORANGE, false)
    PcLinkConnStatus.WAITING_NETWORK -> Triple("รออินเทอร์เน็ต", SemanticTone.GREY, false)
    PcLinkConnStatus.PC_OFFLINE -> Triple(texts.offlineChip, SemanticTone.ORANGE, false)
    PcLinkConnStatus.OFF -> Triple(if (canToggle) "ปิดอยู่" else "ยังไม่ได้จับคู่", SemanticTone.GREY, false)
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
              texts.switchTitle,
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
      if (!canToggle) {
        Text(
          "ต้องจับคู่ในการ์ดด้านล่างให้เสร็จก่อน จึงจะเปิดสวิตช์นี้ได้",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Ink,
        )
      }
      Text(
        texts.switchBody,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Ink,
      )
      Text(
        texts.switchNote,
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
  title: String,
  hint: String,
) {
  var codeInput by rememberSaveable { mutableStateOf("") }

  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
      )
      OutlinedTextField(
        value = codeInput,
        onValueChange = { codeInput = it.take(MAX_CODE_INPUT_CHARS) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("รหัสจับคู่") },
        placeholder = { Text("XXXX-XXXX") },
        supportingText = { Text(hint) },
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
  hint: String,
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
        hint,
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
  title: String,
  unpairText: String,
  warning: String?,
  onUnpair: () -> Unit,
) {
  var asking by rememberSaveable { mutableStateOf(false) }
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        title,
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Ink,
      )
      CapsuleButton(
        text = unpairText,
        onClick = { if (warning == null) onUnpair() else asking = true },
        outline = true,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
  if (asking && warning != null) {
    ConfirmDialog(
      title = "$unpairText?",
      message = warning,
      confirmText = unpairText,
      onConfirm = { asking = false; onUnpair() },
      onDismiss = { asking = false },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingRequestCard(
  req: ExternalConsentRequestRecord,
  tzOffsetMinutes: Int,
  onAllowOnce: () -> Unit,
  onAllowHour: () -> Unit,
  onAllowToday: () -> Unit,
  onAllowUnlock: () -> Unit,
  onDeny: () -> Unit,
) {
  val isUnlock = req.pageId != null
  val chatRead = ExternalMemoryGateway.isChatRead(req.connectionId, req.tool)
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
        if (isUnlock) {
          CapsuleButton(text = "อนุญาต 30 นาที", onClick = onAllowUnlock)
        } else if (chatRead) {
          CapsuleButton(text = "อนุญาต 1 ชม.", onClick = onAllowHour)
          CapsuleButton(text = "อนุญาตวันนี้", onClick = onAllowToday)
        } else {
          CapsuleButton(text = "อนุญาตครั้งเดียว", onClick = onAllowOnce)
          CapsuleButton(text = "อนุญาต 1 ชม.", onClick = onAllowHour)
        }
        CapsuleButton(text = "ไม่อนุญาต", onClick = onDeny, outline = true)
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingProposalCard(
  proposal: ExternalProposalViewOutput,
  source: String,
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
            text = "$source · ${formatLocalTimestamp(proposal.note.atEpochMs, tzOffsetMinutes)}",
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
private fun AccessLogCard(logs: List<ExternalAccessLogRecord>, tzOffsetMinutes: Int, labels: Map<String, String>) {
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
            add(sourceLabel(row.connectionId, labels))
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

private fun sourceLabel(connectionId: String, labels: Map<String, String>): String = externalSourceLabel(connectionId, labels)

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
  ExternalTool.LIST_LOCKED_TITLES.toolName -> "ดูชื่อหน้าที่ล็อก"
  ExternalTool.REQUEST_UNLOCK.toolName -> "ขอเปิดหน้าที่ล็อก"
  ExternalTool.CHECK_ITEMS.toolName -> "ตรวจว่าหน้ายังเปิดอยู่"
  ExternalTool.LIST_JOBS.toolName -> "ดูงานที่จองไว้"
  ExternalTool.TAKE_JOB.toolName -> "รับงานที่จองไว้"
  ExternalTool.FINISH_JOB.toolName -> "ส่งผลงานที่จองไว้"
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
