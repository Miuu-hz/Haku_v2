package com.bbpillow.haku.surface.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.bbpillow.haku.network.external.AI_CHAT_LABEL_MAX
import com.bbpillow.haku.network.external.AiChatService
import com.bbpillow.haku.network.external.AiChatSetupStage
import com.bbpillow.haku.network.external.CloudMemoryOptions
import com.bbpillow.haku.network.external.ConnectCodeView
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import kotlinx.coroutines.delay

private const val TICK_MS = 1_000L

/** The "เพิ่มแชท AI" sheet. Secure window: no screenshots or recents while a connect code may be on screen. */
@Composable
internal fun AiChatSetupDialog(stage: AiChatSetupStage, actions: AiChatSetupActions, memory: CloudMemoryOptions) {
  if (stage is AiChatSetupStage.Closed) return
  Dialog(
    onDismissRequest = actions.onClose,
    properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
      shape = HakuRadius.Card,
      color = HakuColors.Surface,
    ) {
      Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text("เพิ่มแชท AI", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink)
        when (stage) {
          AiChatSetupStage.Closed -> Unit
          AiChatSetupStage.Choosing -> ChoosePart(actions, memory)
          AiChatSetupStage.Working -> WorkingPart(actions.onClose)
          is AiChatSetupStage.Showing -> ResultPart(stage, actions)
          is AiChatSetupStage.Joined -> {
            Text("${stage.label} เชื่อมแล้ว", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
            CapsuleButton("เสร็จสิ้น", actions.onClose, Modifier.fillMaxWidth())
          }
          is AiChatSetupStage.Failed -> {
            Text(stage.message, style = MaterialTheme.typography.bodyMedium, color = HakuColors.RedInk)
            CapsuleButton("ปิด", actions.onClose, Modifier.fillMaxWidth(), outline = true)
          }
        }
      }
    }
  }
}

private fun AiChatService.title() = when (this) {
  AiChatService.CLAUDE -> "Claude"
  AiChatService.GEMINI -> "Gemini"
  AiChatService.OTHER -> "อื่น ๆ"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoosePart(actions: AiChatSetupActions, memory: CloudMemoryOptions) {
  var picked by rememberSaveable { mutableStateOf(AiChatService.CLAUDE) }
  var name by rememberSaveable { mutableStateOf("") }
  Text("เลือกแชท AI ที่จะเชื่อมกับ Haku", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    AiChatService.entries.forEach { svc ->
      CapsuleButton(svc.title(), { picked = svc }, outline = picked != svc)
    }
  }
  if (picked == AiChatService.OTHER) {
    OutlinedTextField(
      value = name,
      onValueChange = { name = it.take(AI_CHAT_LABEL_MAX) },
      modifier = Modifier.fillMaxWidth(),
      label = { Text("ชื่อแชท AI") },
      singleLine = true,
      textStyle = MaterialTheme.typography.bodyMedium,
    )
  }
  Text("ให้แชท AI เห็นอะไรเพิ่ม (ใช้กับแชท AI ทุกตัว เนื้อหาที่เปิดจะถูกส่งให้บริษัทเจ้าของแชท เปลี่ยนได้ภายหลัง)", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  SeeRow("ความจำเกี่ยวกับตัวคุณ", "สิ่งที่ Haku จดจำเกี่ยวกับคุณ เช่น ความสนใจและโครงการ", memory.core) {
    actions.onMemoryOptions(memory.copy(core = it))
  }
  SeeRow("ไดอารีรายวัน", "สิ่งที่ Haku จดให้เองในแต่ละวัน", memory.daily) {
    actions.onMemoryOptions(memory.copy(daily = it))
  }
  Text(
    "ต่อไปมือถือจะให้ปลดล็อกเครื่องก่อน แล้วจึงขอรหัสเชื่อมต่อ",
    style = MaterialTheme.typography.bodySmall,
    color = HakuColors.Muted,
  )
  FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    CapsuleButton("ยกเลิก", actions.onClose, outline = true)
    CapsuleButton(
      "ต่อไป",
      { actions.onSubmit(picked, name) },
      enabled = picked != AiChatService.OTHER || name.isNotBlank(),
    )
  }
}

@Composable
private fun WorkingPart(onCancel: () -> Unit) {
  Text("กำลังเตรียมรหัสเชื่อมต่อ…", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
  CapsuleButton("ยกเลิก", onCancel, Modifier.fillMaxWidth(), outline = true)
}

private fun stepsFor(service: AiChatService): List<String> {
  val first = when (service) {
    AiChatService.CLAUDE -> "เปิด Claude แล้วไปที่ Settings > Connectors แล้วกด Add custom connector"
    AiChatService.GEMINI -> "เปิด Gemini แล้วไปที่ เครื่องมือเชื่อมต่อ > กำหนดเอง"
    AiChatService.OTHER -> "เปิดหน้าตั้งค่าตัวเชื่อมต่อ (MCP) ของแชท AI แล้วเลือกเพิ่มแบบกำหนดเอง"
  }
  return listOf(first, "วางที่อยู่ด้านบนในช่องที่อยู่หรือ URL ของเซิร์ฟเวอร์", "เมื่อหน้าเว็บขอรหัส ให้วางรหัสเชื่อมต่อด้านบนแล้วกดอนุญาต")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultPart(stage: AiChatSetupStage.Showing, actions: AiChatSetupActions) {
  val view: ConnectCodeView = stage.view
  var now by androidx.compose.runtime.remember { mutableLongStateOf(actions.nowMs()) }
  LaunchedEffect(view.code.expiresAtMs) {
    while (true) {
      now = actions.nowMs()
      if (view.isExpired(now)) break
      delay(TICK_MS)
    }
  }
  val expired = view.isExpired(now)

  Text("1. ที่อยู่", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
  Text(
    view.code.url,
    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
    color = HakuColors.Ink,
  )
  CapsuleButton("คัดลอกที่อยู่", { actions.onCopy(view.code.url, false) }, Modifier.fillMaxWidth(), outline = true)

  Text("2. รหัสเชื่อมต่อ", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
  Box(
    Modifier
      .fillMaxWidth()
      .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
      .border(1.dp, HakuColors.Line, HakuRadius.Small)
      .padding(16.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      view.code.code,
      style = MaterialTheme.typography.headlineMedium.copy(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
      ),
      color = if (expired) HakuColors.Muted else HakuColors.Ink,
      textAlign = TextAlign.Center,
    )
  }
  CapsuleButton("คัดลอกรหัส", { actions.onCopy(view.code.code, true) }, Modifier.fillMaxWidth(), outline = true, enabled = !expired)

  Text(
    if (expired) "3. รหัสหมดอายุแล้ว" else "3. รหัสหมดอายุใน ${view.countdownText(now)}",
    style = MaterialTheme.typography.titleSmall,
    color = if (expired) HakuColors.RedInk else HakuColors.Ink,
  )
  stepsFor(stage.service).forEachIndexed { i, step ->
    Text("${i + 1}) $step", style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
  }
  Text(
    "อย่าส่งรหัสนี้ให้ใคร คนที่มีรหัสจะเชื่อมแชทของเขาเข้ากับ Haku ของคุณได้",
    style = MaterialTheme.typography.bodySmall,
    color = HakuColors.RedInk,
  )
  FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (expired) CapsuleButton("ขอรหัสใหม่", { actions.onSubmit(stage.service, stage.label) })
    CapsuleButton("ปิด", actions.onClose, outline = true)
  }
}
