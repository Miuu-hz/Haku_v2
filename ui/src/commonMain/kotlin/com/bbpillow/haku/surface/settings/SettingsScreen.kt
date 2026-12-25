package com.bbpillow.haku.surface.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.diary.AddressForm
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.capture.stats.PLUS_FOR_SALE
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/**
 * Settings screen ("ตั้งค่า"): short summary rows grouped as in Settings.dc.html. Forms live in one-level sub-screens
 * ([StyleSettingsScreen], [BriefSettingsScreen]); the two switches (capture, app lock) stay inline. State-hoisted.
 */
@Composable
fun SettingsScreen(
  state: SettingsUiState,
  onBack: () -> Unit,
  onOpenLlmSettings: () -> Unit,
  onOpenStyle: () -> Unit,
  onOpenBrief: () -> Unit,
  onToggleLock: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  onOpenHabits: () -> Unit = {},
  onOpenExtensions: () -> Unit = {},
  notificationAccessOn: Boolean = false,
  onOpenNotificationAccess: () -> Unit = {},
  onOpenAudit: () -> Unit = {},
  onOpenInspector: () -> Unit = {},
  onOpenExternalAi: () -> Unit = {},
  onOpenHealth: () -> Unit = {},
  onOpenPrivacyNotice: () -> Unit = {},
  onOpenLicenses: () -> Unit = {},
  onOpenMyData: () -> Unit = {},
  onOpenBackup: () -> Unit = {},
  onOpenPlus: () -> Unit = {},
  planLabel: String = "ระดับฟรี",
  captureOn: Boolean = false,
  onToggleCapture: (Boolean) -> Unit = {},
  pcConnectOn: Boolean = false,
  onOpenPcConnect: () -> Unit = {},
  onOpenSoon: () -> Unit = {},
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("ตั้งค่า", onBack)

    SectionLabel("AI และการเชื่อมต่อ")
    NavRow(HakuIcons.Box, "AI ในเครื่อง", state.activeModelLabel, onOpenLlmSettings)
    NavRow(HakuIcons.Spark, "ความสามารถเสริม", "ทักษะในเครื่องและบริการภายนอก (MCP)", onOpenExtensions)
    NavRow(HakuIcons.Spark, "AI ภายนอก (กุญแจของคุณเอง)", "ส่งเฉพาะข้อความที่คุณกดยืนยันทีละครั้ง", onOpenExternalAi)
    NavRow(
      HakuIcons.Route,
      "เชื่อมคอมและแชท AI",
      if (pcConnectOn) "เปิดอยู่ · จัดการ Haku Desktop และแชท AI" else "ปิดอยู่ · ค้นและอ่านความจำจาก Haku Desktop หรือแชท AI",
      onOpenPcConnect,
    )
    NavRow(HakuIcons.Grid, "ประวัติการทำงาน", "ทุกคำสั่งที่ Haku ทำแทนคุณ และปุ่มหยุดทั้งหมด", onOpenAudit)
    NavRow(HakuIcons.Spark, "ตรวจบริบทล่าสุด", "สิ่งที่ส่งให้โมเดลในคำถามล่าสุด", onOpenInspector)

    SectionLabel("การจับข้อมูล", Modifier.padding(top = 4.dp))
    SwitchRow(
      HakuIcons.Route, "บันทึกการเดินทางและนัดอัตโนมัติ",
      if (captureOn) "เปิดอยู่ · ปิดแล้วจะหยุดจดตำแหน่งและนัดทันที บันทึกเดิมยังอยู่" else "ปิดอยู่ · Haku ไม่จดตำแหน่งและนัดเอง",
      captureOn, onToggleCapture,
    )
    // P5.8: the reason is on screen before the system page opens (Play prominent disclosure, PDPA s.23)
    NavRow(
      HakuIcons.File, "อ่านนัดและเมลจากแจ้งเตือน",
      (if (notificationAccessOn) "สิทธิ์ระบบเปิดอยู่ · " else "สิทธิ์ระบบปิดอยู่ · ") +
        "เลือกได้ทีละแอป อ่านเฉพาะข้อความที่ดูเหมือนนัด กรองในเครื่อง ไม่เก็บข้อความแชท · เมลเก็บหัวเรื่องและช่วงต้นไม่เกิน 7 วัน · งานที่มอบหมายเก็บเฉพาะคำตอบที่มี #งาน หรือชื่อผู้รับ",
      onOpenNotificationAccess,
    )
    NavRow(HakuIcons.Spark, "ความพร้อม (Health Connect)", "ปิดไว้ทั้งหมดจนกว่าคุณจะเปิดทีละชนิด", onOpenHealth)

    SectionLabel("งานและการทัก", Modifier.padding(top = 4.dp))
    NavRow(HakuIcons.Sun, "การทักและสรุป", "เช้า ${state.morningBriefTime} · บ่าย ${state.afternoonBriefTime} · เย็น ${state.eveningBriefTime}", onOpenBrief)
    NavRow(HakuIcons.Target, "นิสัยเล็ก", "ผูกเรื่องที่อยากรักษาไว้กับสิ่งที่ทำอยู่แล้ว", onOpenHabits)

    SectionLabel("Haku กับคุณ", Modifier.padding(top = 4.dp))
    NavRow(HakuIcons.Chat, "คำลงท้ายและชื่อเรียก", styleSummary(state), onOpenStyle)

    SectionLabel("ล็อกแอป", Modifier.padding(top = 4.dp))
    SwitchRow(
      HakuIcons.Lock, "ล็อกแอป",
      (if (state.lockEnabled) "เปิดอยู่" else "ปิดอยู่") + " · ต้องสแกนนิ้วก่อนเปิดแอป",
      state.lockEnabled, onToggleLock,
    )

    SectionLabel("ข้อมูลของฉัน", Modifier.padding(top = 4.dp))
    NavRow(HakuIcons.File, "ข้อมูลของฉัน", "ส่งออกและลืมทุกอย่าง", onOpenMyData)
    NavRow(HakuIcons.Lock, "สำรองและกู้คืน", "ไฟล์สำรองเข้ารหัสด้วยรหัสกู้คืน", onOpenBackup)

    if (PLUS_FOR_SALE) {
      SectionLabel("Haku Plus", Modifier.padding(top = 4.dp))
      NavRow(HakuIcons.Spark, "Haku Plus", planLabel, onOpenPlus)
    }

    SectionLabel("เกี่ยวกับ", Modifier.padding(top = 4.dp))
    NavRow(HakuIcons.Spark, "ฟีเจอร์ที่กำลังพัฒนา", "ดูหน้าตาก่อนได้ ยังใช้งานจริงไม่ได้", onOpenSoon)
    NavRow(HakuIcons.Lock, "ประกาศความเป็นส่วนตัว", "เก็บอะไร ไว้ที่ไหน นานเท่าไร และสิทธิ์ของคุณ", onOpenPrivacyNotice)
    NavRow(HakuIcons.Grid, "สัญญาอนุญาต", "ไลบรารีและข้อมูลแผนที่ที่ Haku ใช้", onOpenLicenses)

    state.message?.let { msg ->
      Text(msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk, modifier = Modifier.padding(horizontal = 4.dp))
    }
  }
}

/** "ค่ะ · เรียกชื่อเล่น": the saved particle and address form, in the words of the form itself. */
private fun styleSummary(state: SettingsUiState): String {
  val particle = when (state.style.particle) {
    EndingParticle.KRAP -> "ครับ"
    EndingParticle.KA -> "ค่ะ"
    EndingParticle.NONE -> "ไม่ใช้คำลงท้าย"
  }
  val address = when (state.style.address) {
    AddressForm.KHUN -> "เรียกคุณ"
    AddressForm.NICKNAME -> "เรียกชื่อเล่น"
    AddressForm.NONE -> "ไม่เรียกชื่อ"
  }
  return "$particle · $address"
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, detail: String, on: Boolean, onToggle: (Boolean) -> Unit) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Icon(icon, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
      HakuSwitch(checked = on, onCheckedChange = onToggle)
    }
  }
}

@Composable
private fun NavRow(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
  SurfaceCard(
    Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 52.dp)
      .clip(HakuRadius.Card)
      .clickable(role = Role.Button, onClickLabel = title, onClick = onClick),
  ) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Icon(icon, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
      Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(18.dp))
    }
  }
}

@Composable
internal fun <T> StyleSegmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
  Row(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    options.forEach { (value, label) ->
      FilterChip(
        text = label,
        selected = value == selected,
        onClick = { onSelect(value) },
        modifier = Modifier.weight(1f),
        role = Role.RadioButton,
      )
    }
  }
}
