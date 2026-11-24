package com.bbpillow.haku.surface.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.diary.AddressForm
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.HighlightCard
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.settings.PrivacyNoticeSections
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * Callbacks of the onboarding pager. Everything that touches the OS (permission dialogs, model download, biometric
 * prompt) is a callback: the host runs it and reports back through OnboardingPresenter.
 */
class OnboardingActions(
  val onNext: () -> Unit,
  val onBack: () -> Unit,
  val onSkip: () -> Unit,
  val onTogglePermission: (PermissionKind) -> Unit,
  val onRequestPermissions: () -> Unit,
  val onParticle: (EndingParticle) -> Unit,
  val onAddress: (AddressForm) -> Unit,
  val onNickname: (String) -> Unit,
  val onChooseModel: (ModelChoice) -> Unit,
  val onStartDownload: () -> Unit,
  val onPauseDownload: (Boolean) -> Unit,
  val onEnableLock: () -> Unit,
  val onConfirmPlace: (String) -> Unit,
  val onRejectPlace: () -> Unit,
)

/** Asset B1-B7 as one pager: step dots, the step's content, then the primary pill and an optional skip link. */
@Composable
fun OnboardingScreen(
  state: OnboardingUiState,
  actions: OnboardingActions,
  modifier: Modifier = Modifier,
  /** The app icon (Android: the launcher foreground) for the welcome step; null = the violet box tile. */
  logo: Painter? = null,
) {
  Column(modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.width(72.dp)) { if (state.canGoBack) TextLink("ย้อนกลับ", actions.onBack) }
      StepDots(state, Modifier.weight(1f))
      Box(Modifier.width(72.dp))
    }
    Column(
      Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      if (state.complete) Done() else when (state.step) {
        OnboardingStep.WELCOME -> Welcome(logo)
        OnboardingStep.PRIVACY -> Privacy()
        OnboardingStep.PERMISSIONS -> Permissions(state, actions)
        OnboardingStep.STYLE -> Style(state, actions)
        OnboardingStep.MODEL -> Model(state, actions)
        OnboardingStep.LOCK -> Lock(state)
        OnboardingStep.FIRST_PLACE -> FirstPlace(state, actions)
      }
    }
    if (!state.complete) BottomBar(state, actions)
  }
}

@Composable
private fun BottomBar(state: OnboardingUiState, actions: OnboardingActions) {
  val (label, action) = when (state.step) {
    OnboardingStep.WELCOME -> "เริ่มต้น" to actions.onNext
    OnboardingStep.PERMISSIONS ->
      if (state.chosenPermissions.all { it in state.grantedPermissions }) "ต่อไป" to actions.onNext
      else "อนุญาต" to actions.onRequestPermissions
    OnboardingStep.STYLE -> "ใช้แบบนี้" to actions.onNext
    OnboardingStep.MODEL -> if (state.downloadProgress == null) "ดาวน์โหลด" to actions.onStartDownload else "ต่อไป" to actions.onNext
    OnboardingStep.LOCK -> if (state.lockEnabled) "ต่อไป" to actions.onNext else "ตั้งค่าเลย" to actions.onEnableLock
    OnboardingStep.FIRST_PLACE -> null to actions.onNext // answered by the sheet's own buttons
    else -> "ต่อไป" to actions.onNext
  }
  Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    if (label != null) CapsuleButton(label, action, Modifier.fillMaxWidth())
    if (state.canSkip) TextLink("ข้ามไปก่อน", actions.onSkip, Modifier.padding(top = 4.dp))
  }
}

@Composable
private fun StepDots(state: OnboardingUiState, modifier: Modifier = Modifier) {
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
    state.steps.forEachIndexed { i, _ ->
      val current = i == state.index
      val doneOrCurrent = i <= state.index
      Box(
        Modifier
          .width(if (current) 30.dp else 18.dp)
          .height(4.dp)
          .background(if (doneOrCurrent) HakuColors.Ink else HakuColors.Line, HakuRadius.Bar),
      )
    }
  }
}

@Composable
private fun Hero(icon: ImageVector, title: String, subtitle: String? = null) {
  Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(icon, contentDescription = null, tint = HakuColors.Ink, modifier = Modifier.size(36.dp))
    Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 24.dp))
    if (subtitle != null) {
      Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    }
  }
}

@Composable
private fun Welcome(logo: Painter?) {
  if (logo == null) return Hero(HakuIcons.Box, "Haku", "บันทึกชีวิตให้เอง จำได้ตลอดไป")
  Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    // the launcher foreground has the adaptive-icon safe margin built in, so it sits on a white squircle like the home screen
    val frameShape = RoundedCornerShape(24.dp)
    Image(
      logo,
      contentDescription = "Haku",
      modifier = Modifier
        .size(120.dp)
        .clip(frameShape)
        .background(HakuColors.Surface, frameShape)
        .border(1.dp, HakuColors.Line, frameShape),
    )
    Text("Haku", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 24.dp))
    Text(
      "บันทึกชีวิตให้เอง จำได้ตลอดไป",
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Muted,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(top = 6.dp),
    )
  }
}

@Composable
private fun Privacy() {
  Hero(HakuIcons.Lock, "ข้อมูลของคุณอยู่ในเครื่องนี้เท่านั้น")
  PromiseRow(HakuIcons.Box, "AI ทำงานในเครื่อง ไม่ส่งขึ้น cloud")
  PromiseRow(HakuIcons.Grid, "เปิดดูได้ว่าระบบจำอะไร")
  PromiseRow(HakuIcons.File, "ลบได้ทุกบรรทัด ลบแล้วไม่กลับมา")
  // PDPA s.23: the full notice is one tap away before any data is collected (also in Settings)
  var full by remember { mutableStateOf(false) }
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Button)
      .clickable(role = Role.Button) { full = !full }
      .padding(vertical = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      if (full) "ซ่อนประกาศฉบับเต็ม" else "อ่านประกาศความเป็นส่วนตัวฉบับเต็ม",
      style = MaterialTheme.typography.labelLarge,
      color = HakuColors.Ink,
      textAlign = TextAlign.Center,
    )
  }
  if (full) PrivacyNoticeSections.forEach { (title, lines) ->
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        lines.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted) }
      }
    }
  }
}

@Composable
private fun PromiseRow(icon: ImageVector, text: String) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
      Icon(icon, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
      Text(text, style = MaterialTheme.typography.bodyMedium)
    }
  }
}

private val PermissionIcons = mapOf(
  PermissionKind.LOCATION to HakuIcons.Route,
  PermissionKind.ACTIVITY to HakuIcons.Walk,
  PermissionKind.CALENDAR to HakuIcons.File,
  PermissionKind.BACKGROUND_LOCATION to HakuIcons.Home,
)

/** B3 + the Play "prominent disclosure": the reason and the consequence are on screen before any system dialog. */
@Composable
private fun Permissions(state: OnboardingUiState, actions: OnboardingActions) {
  Title("ขออนุญาต ${state.permissions.size} อย่าง พร้อมเหตุผล", "เลือกเฉพาะที่ต้องการ เปลี่ยนใจได้ภายหลังในตั้งค่า")
  state.permissions.forEach { item ->
    val chosen = item.kind in state.chosenPermissions
    val granted = item.kind in state.grantedPermissions
    val icon = PermissionIcons.getValue(item.kind)
    SurfaceCard(Modifier.fillMaxWidth()) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
        Text(item.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (granted) {
          StatusChip("อนุญาตแล้ว", SemanticTone.GREEN, showCheck = true)
        } else {
          Switch(
            chosen,
            { actions.onTogglePermission(item.kind) },
            colors = SwitchDefaults.colors(checkedTrackColor = HakuColors.Ink, checkedThumbColor = HakuColors.Surface),
          )
        }
      }
      Text(item.reason, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 8.dp))
      Text(item.ifDenied, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 4.dp))
    }
  }
  Note("ไม่เปิด GPS ตลอดเวลา · ข้อมูลไม่ออกจากเครื่อง · ดูและลบได้ทุกรายการ")
}

/** B4 (D15). The language-level row of the mockup is left out until something uses it. */
@Composable
private fun Style(state: OnboardingUiState, actions: OnboardingActions) {
  Title("อยากให้ Haku พูดกับคุณแบบไหน")
  Question("คำลงท้าย")
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    listOf(EndingParticle.KRAP to "ครับ", EndingParticle.KA to "ค่ะ", EndingParticle.NONE to "ไม่ใช้").forEach { (value, label) ->
      FilterChip(
        text = label,
        selected = value == state.style.particle,
        onClick = { actions.onParticle(value) },
        modifier = Modifier.weight(1f),
        role = Role.RadioButton,
      )
    }
  }
  Question("เรียกคุณว่า")
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    listOf(AddressForm.KHUN to "คุณ", AddressForm.NICKNAME to "ชื่อเล่น", AddressForm.NONE to "ไม่เรียก").forEach { (value, label) ->
      FilterChip(
        text = label,
        selected = value == state.style.address,
        onClick = { actions.onAddress(value) },
        modifier = Modifier.weight(1f),
        role = Role.RadioButton,
      )
    }
  }
  if (state.style.address == AddressForm.NICKNAME) {
    OutlinedTextField(
      state.style.nickname,
      actions.onNickname,
      Modifier.fillMaxWidth(),
      label = { Text("ชื่อเล่นของคุณ") },
      singleLine = true,
      textStyle = MaterialTheme.typography.bodyMedium,
    )
  }
  HakuCallout(Modifier.fillMaxWidth(), label = "Haku") {
    Text("ตัวอย่าง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    Text(OnboardingPresenter.preview(state.style), style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
  }
}

/** B5 (D7). The download runs in the host; this only shows its progress and the pause switch. */
@Composable
private fun Model(state: OnboardingUiState, actions: OnboardingActions) {
  Title("เลือกสมองให้ Haku")
  StatusChip("เครื่องของคุณ: RAM ${state.ramGb} GB", SemanticTone.GREY)
  state.models.forEach { model ->
    val selected = model == state.model
    val card: @Composable ColumnScope.() -> Unit = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(HakuIcons.Box, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
          Text("${model.title} · ${model.sizeGb} GB", style = MaterialTheme.typography.titleSmall)
          Text(model.note, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
        if (selected) {
          StatusChip("เลือกอยู่", SemanticTone.GREY, showCheck = true)
        }
      }
    }
    val pick = Modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .semantics { this.selected = selected }
      .clickable(role = Role.RadioButton) { actions.onChooseModel(model) }
    if (selected) HighlightCard(pick, card) else SurfaceCard(pick, content = card)
  }
  state.downloadProgress?.let { p ->
    LinearProgressIndicator(
      progress = { p },
      modifier = Modifier.fillMaxWidth().height(10.dp).clip(HakuRadius.Pill),
      color = HakuColors.Ink,
      trackColor = HakuColors.Track,
      strokeCap = StrokeCap.Round,
      drawStopIndicator = {},
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      val text = when {
        p >= 1f -> "ดาวน์โหลดเสร็จแล้ว"
        state.downloadPaused -> "หยุดไว้ที่ ${(p * 100).toInt()}%"
        else -> "ดาวน์โหลด ${(p * 100).toInt()}%"
      }
      Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
      if (p < 1f) TextLink(if (state.downloadPaused) "ดาวน์โหลดต่อ" else "หยุดชั่วคราว", { actions.onPauseDownload(!state.downloadPaused) })
    }
  }
  Note("ดาวน์โหลดครั้งเดียว ใช้ได้แม้ไม่มีเน็ต · ไปขั้นต่อไปได้ระหว่างดาวน์โหลด")
}

/** B6 (D11): the system prompt decides; the app only learns pass/fail. */
@Composable
private fun ColumnScope.Lock(state: OnboardingUiState) {
  Hero(HakuIcons.Lock, "ล็อกความจำของคุณ", "ต้องสแกนนิ้วก่อนเปิดแอป")
  if (state.lockEnabled) {
    StatusChip("เปิดล็อกแล้ว", SemanticTone.GREEN, modifier = Modifier.align(Alignment.CenterHorizontally), showCheck = true)
  }
}

/** B7: yes (the guessed label), no, or a different name. The map card waits for a map source. */
@Composable
private fun ColumnScope.FirstPlace(state: OnboardingUiState, actions: OnboardingActions) {
  val guess = state.placeGuess ?: return
  var renaming by remember { mutableStateOf(false) }
  var name by remember { mutableStateOf("") }
  val label = OnboardingPresenter.placeLabel(guess.category)
  Hero(HakuIcons.Home, OnboardingPresenter.placeQuestion(guess.category))
  val window = if (guess.category == PlaceCategory.WORK) "ช่วงเวลาทำงาน" else "ตอนกลางคืน"
  Note("คุณอยู่ที่นี่$window ${guess.evidenceDays} วันที่ผ่านมา")
  if (renaming) {
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("ชื่อที่นี่") }, singleLine = true)
    CapsuleButton("บันทึก", { actions.onConfirmPlace(name) }, Modifier.fillMaxWidth())
  } else {
    CapsuleButton("ใช่ $label", { actions.onConfirmPlace(label) }, Modifier.fillMaxWidth())
    CapsuleButton("ไม่ใช่", actions.onRejectPlace, Modifier.fillMaxWidth(), outline = true)
    TextLink("ตั้งชื่ออื่น", { renaming = true }, Modifier.align(Alignment.CenterHorizontally))
  }
}

@Composable
private fun Done() = Hero(HakuIcons.Home, "พร้อมแล้ว", "ใช้ชีวิตตามปกติ แล้วเย็นนี้กลับมาดูเรื่องราวของวันนี้")

@Composable
private fun Title(text: String, subtitle: String? = null) {
  Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
    Text(text, style = MaterialTheme.typography.headlineMedium)
    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  }
}

@Composable
private fun Question(text: String) =
  Text(text, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(start = 4.dp))

@Composable
private fun Note(text: String) =
  Text(text, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())

@Composable
private fun TextLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Button)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 10.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text,
      style = MaterialTheme.typography.labelLarge,
      color = HakuColors.Muted,
    )
  }
}
