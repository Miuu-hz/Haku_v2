package com.bbpillow.haku.surface.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.network.external.ExternalAccessLogRecord
import com.bbpillow.haku.network.external.ExternalConsentRequestRecord
import com.bbpillow.haku.network.external.ExternalOutcome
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

data class PcConnectUiState(
  val running: Boolean = false,
  val url: String? = null,
  val token: String? = null,
  val error: String? = null,
  val pendingRequests: List<ExternalConsentRequestRecord> = emptyList(),
  val accessLogs: List<ExternalAccessLogRecord> = emptyList(),
)

/**
 * Settings screen ("เชื่อมคอม") for pairing Haku Desktop over local Wi-Fi,
 * approving pending memory access requests, and inspecting the recent access log.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PcConnectScreen(
  state: PcConnectUiState,
  onToggle: (Boolean) -> Unit,
  onRotateToken: () -> Unit,
  onCopyUrl: (String) -> Unit,
  onCopyToken: (String) -> Unit,
  onAllowOnce: (String) -> Unit,
  onAllowHour: (String) -> Unit,
  onDeny: (String) -> Unit,
  onBack: () -> Unit,
  tzOffsetMinutes: Int = DEFAULT_TZ_OFFSET_MINUTES,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  val serverUrl = state.url
  val serverToken = state.token

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("เชื่อมคอม", onBack, eyebrow = "เชื่อมต่อ Haku Desktop ผ่าน Wi-Fi ในบ้าน")

    PcConnectSwitchCard(running = state.running, onToggle = onToggle)

    state.error?.let { err ->
      SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Red) {
        Text(err, style = MaterialTheme.typography.bodySmall, color = HakuColors.RedInk)
      }
    }

    if (state.running && serverUrl != null && serverToken != null) {
      SectionLabel("ข้อมูลสำหรับวางใน Haku Desktop", Modifier.padding(top = 4.dp))
      PairingCredentialsCard(
        url = serverUrl,
        token = serverToken,
        onCopyUrl = onCopyUrl,
        onCopyToken = onCopyToken,
        onRotateToken = onRotateToken,
      )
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

    SectionLabel("ประวัติการเข้าถึงล่าสุด", Modifier.padding(top = 4.dp))
    AccessLogCard(logs = state.accessLogs, tzOffsetMinutes = tzOffsetMinutes)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PcConnectSwitchCard(running: Boolean, onToggle: (Boolean) -> Unit) {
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
              text = if (running) "เปิดอยู่" else "ปิดอยู่",
              tone = if (running) SemanticTone.GREEN else SemanticTone.GREY,
              showCheck = running,
            )
          }
        }
        HakuSwitch(checked = running, onCheckedChange = onToggle)
      }
      Text(
        "ค้นและอ่านทุกความจำที่ไม่ได้ล็อก (รวมบันทึกรายวัน) · เสนอโน้ตได้ · ไม่เห็นหน้าที่ล็อกและไฟล์เสียง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Ink,
      )
      Text(
        "ใช้เฉพาะ Wi-Fi ส่วนตัวในบ้าน/ออฟฟิศ · ปิดอัตโนมัติเมื่อไม่ใช้งาน 2 ชม.",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
}

@Composable
private fun PairingCredentialsCard(
  url: String,
  token: String,
  onCopyUrl: (String) -> Unit,
  onCopyToken: (String) -> Unit,
  onRotateToken: () -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      CopyableSecretField(
        label = "ที่อยู่เซิร์ฟเวอร์",
        value = url,
        buttonText = "คัดลอกที่อยู่",
        onCopy = { onCopyUrl(url) },
      )
      CopyableSecretField(
        label = "รหัสเชื่อมต่อ",
        value = token,
        buttonText = "คัดลอกรหัส",
        onCopy = { onCopyToken(token) },
      )
      CapsuleButton(
        text = "สร้างรหัสใหม่",
        onClick = onRotateToken,
        outline = true,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun CopyableSecretField(
  label: String,
  value: String,
  buttonText: String,
  onCopy: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted)
    Row(
      Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SelectionContainer(
        Modifier
          .weight(1f)
          .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
          .border(1.dp, HakuColors.Line, HakuRadius.Small)
          .padding(horizontal = 12.dp, vertical = 10.dp),
      ) {
        Text(
          text = value,
          style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
          color = HakuColors.Ink,
        )
      }
      CapsuleButton(
        text = buttonText,
        onClick = onCopy,
        outline = true,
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
  else -> this
}

private fun ExternalOutcome.thaiLabel(): String = when (this) {
  ExternalOutcome.OK -> "สำเร็จ"
  ExternalOutcome.NEEDS_CONSENT -> "รออนุญาต"
  ExternalOutcome.DENIED -> "ไม่อนุญาต"
  ExternalOutcome.NOT_FOUND -> "ไม่พบข้อมูล"
  ExternalOutcome.BAD_REQUEST -> "คำขอไม่ถูกต้อง"
  ExternalOutcome.REVOKED -> "ถูกเพิกถอน"
}

private fun ExternalOutcome.semanticTone(): SemanticTone = when (this) {
  ExternalOutcome.OK -> SemanticTone.GREEN
  ExternalOutcome.NEEDS_CONSENT, ExternalOutcome.BAD_REQUEST -> SemanticTone.ORANGE
  ExternalOutcome.DENIED, ExternalOutcome.REVOKED -> SemanticTone.RED
  ExternalOutcome.NOT_FOUND -> SemanticTone.GREY
}
