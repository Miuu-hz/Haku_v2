package com.bbpillow.haku.surface.goal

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DevelopingNotice
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private data class SetupArea(
  val name: String,
  val note: String,
  val defaultRating: Int,
)

private data class SetupGoalOption(
  val name: String,
  val note: String,
)

private data class SetupMilestone(
  val title: String,
  val roleTag: String,
)

private data class SetupMinimum(
  val area: String,
  val rule: String,
  val defaultCount: Int,
)

private val SampleSetupAreas = listOf(
  SetupArea("งานร้าน", "จากนัด 9 ครั้งและร้านสาขาสยาม", 0),
  SetupArea("เปิดสาขาใหม่", "จากโน้ต 3 หน้า", 2),
  SetupArea("ครอบครัว", "จากนัดทุกวันเสาร์", 0),
  SetupArea("การเงิน", "จากนัดบัญชี", 1),
  SetupArea("สุขภาพ", "คุณเพิ่มเอง", 2),
  SetupArea("เพื่อน", "คุณเพิ่มเอง", 2),
)

private val RatingOptions = listOf("ไปได้ดี", "พอไหว", "ต้องดู")

private val SampleWorkOptions = listOf(
  SetupGoalOption("เปิดสาขาใหม่ให้ขายได้ก่อนปีใหม่", "เกี่ยวกับงาน 5 รายการที่ค้าง"),
  SetupGoalOption("เพิ่มยอดช่วงเย็นของสาขาสยาม", "อยู่ในแผนโปรโมชันธันวา"),
  SetupGoalOption("จัดระบบเวรพนักงาน", "มอบคนอื่นได้ทั้งเรื่อง"),
)

private val SampleLifeOptions = listOf(
  SetupGoalOption("ออกกำลังกายให้ได้ทุกสัปดาห์", "คุณเขียนถึงเมื่อวาน"),
  SetupGoalOption("กลับบ้านทันข้าวเย็น", "ตั้งเป็นขั้นต่ำแทนได้"),
)

private val SampleMilestones = listOf(
  SetupMilestone("เลือกทำเล", "ทำเอง"),
  SetupMilestone("อ่านและเซ็นสัญญาเช่า", "ทำเอง"),
  SetupMilestone("หาผู้จัดการสาขา", "มอบได้"),
  SetupMilestone("ทดลองเปิด 2 สัปดาห์", "ทำเอง"),
)

private const val SampleWhyImportant = "สาขาเดียวพึ่งลูกค้าช่วงเช้าอย่างเดียว"

private val SampleSetupMinimums = listOf(
  SetupMinimum("ครอบครัว", "กินข้าวเย็นด้วยกัน", 2),
  SetupMinimum("การเงิน", "ดูบัญชีร้าน", 1),
  SetupMinimum("เพื่อน", "โทรหา", 1),
  SetupMinimum("สุขภาพ", "ออกกำลังกาย", 3),
)

private const val TotalSteps = 5
private const val MinPerWeek = 0
private const val MaxPerWeek = 7
private const val NOT_READY_MESSAGE = "ยังใช้ไม่ได้ กำลังพัฒนา"

/**
 * UI-only 5-step seasonal goal setup wizard (NGoalSetup) marked as in development.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalSetupScreen(
  onBack: () -> Unit,
  onDone: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var step by rememberSaveable { mutableIntStateOf(1) }
  var disabledAreas by remember { mutableStateOf(emptySet<Int>()) }
  var step1Message by remember { mutableStateOf<String?>(null) }
  val areaRatings = remember {
    mutableStateMapOf<Int, Int>().apply {
      SampleSetupAreas.forEachIndexed { index, area -> put(index, area.defaultRating) }
    }
  }
  var selectedWork by remember { mutableIntStateOf(0) }
  var selectedLife by remember { mutableIntStateOf(0) }
  val milestoneTexts = remember {
    mutableStateListOf<String>().apply { addAll(SampleMilestones.map { it.title }) }
  }
  var whyImportant by remember { mutableStateOf(SampleWhyImportant) }
  val minimumCounts = remember {
    mutableStateMapOf<Int, Int>().apply {
      SampleSetupMinimums.forEachIndexed { index, item -> put(index, item.defaultCount) }
    }
  }

  val handleBack: () -> Unit = {
    if (step > 1) step -= 1 else onBack()
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle(
      title = "ตั้งเป้าฤดูนี้",
      onBack = handleBack,
      eyebrow = "ขั้น $step จาก $TotalSteps",
      trailing = { StatusChip("ในเครื่อง", SemanticTone.GREY, icon = HakuIcons.Lock) },
    )
    DevelopingNotice("หน้าตั้งเป้าฤดูนี้ 5 ขั้น")
    StepProgressBars(currentStep = step)

    when (step) {
      1 -> Step1Areas(
        disabledAreas = disabledAreas,
        onToggleArea = { index ->
          disabledAreas = if (index in disabledAreas) disabledAreas - index else disabledAreas + index
        },
        message = step1Message,
        onTapAdd = { step1Message = NOT_READY_MESSAGE },
      )
      2 -> Step2Ratings(
        disabledAreas = disabledAreas,
        areaRatings = areaRatings,
        onSelectRating = { areaIndex, ratingIndex -> areaRatings[areaIndex] = ratingIndex },
      )
      3 -> Step3SelectGoals(
        selectedWork = selectedWork,
        onSelectWork = { selectedWork = it },
        selectedLife = selectedLife,
        onSelectLife = { selectedLife = it },
      )
      4 -> Step4Milestones(
        milestoneTexts = milestoneTexts,
        onMilestoneChange = { index, value -> milestoneTexts[index] = value },
        whyImportant = whyImportant,
        onWhyChange = { whyImportant = it },
      )
      5 -> Step5Minimums(
        minimumCounts = minimumCounts,
        onChangeCount = { index, delta ->
          val current = minimumCounts[index] ?: 0
          minimumCounts[index] = (current + delta).coerceIn(MinPerWeek, MaxPerWeek)
        },
      )
    }

    HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(top = 6.dp))

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FlowRow(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
      ) {
        if (step > 1) {
          CapsuleButton("ย้อนกลับ", onClick = { step -= 1 }, outline = true)
        }
        Box(
          modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button, onClick = onBack)
            .padding(horizontal = 10.dp, vertical = 10.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text("ไว้ทีหลัง", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
        }
      }
      if (step < TotalSteps) {
        CapsuleButton("ต่อไป", onClick = { step += 1 })
      } else {
        CapsuleButton("เสร็จ ดูเป้า", onClick = onDone)
      }
    }
  }
}

@Composable
private fun StepProgressBars(currentStep: Int) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    for (n in 1..TotalSteps) {
      Box(
        modifier = Modifier
          .weight(1f)
          .height(4.dp)
          .clip(HakuRadius.Bar)
          .background(if (n <= currentStep) HakuColors.Ink else HakuColors.Line),
      )
    }
  }
}

@Composable
private fun StepHeader(title: String, subtitle: String) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(
      title,
      style = MaterialTheme.typography.titleLarge,
      color = HakuColors.Ink,
      modifier = Modifier.semantics { heading() },
    )
    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Step1Areas(
  disabledAreas: Set<Int>,
  onToggleArea: (Int) -> Unit,
  message: String?,
  onTapAdd: () -> Unit,
) {
  StepHeader(
    title = "ตอนนี้ชีวิตคุณมีด้านไหนบ้าง",
    subtitle = "Haku ร่างจากนัดและสถานที่ 7 วันที่ผ่านมา แตะเพื่อเอาออกหรือใส่กลับ",
  )
  SectionLabel("ด้านของคุณ")
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SampleSetupAreas.forEachIndexed { index, area ->
      SelectableOptionCard(
        title = area.name,
        note = area.note,
        selected = index !in disabledAreas,
        role = Role.Checkbox,
        onClick = { onToggleArea(index) },
      )
    }
  }
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    OutlineIconButton("พูดเพิ่ม", HakuIcons.Mic, onClick = onTapAdd)
    OutlineIconButton("พิมพ์เพิ่ม", HakuIcons.Plus, onClick = onTapAdd)
  }
  message?.let { msg ->
    Text(msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Step2Ratings(
  disabledAreas: Set<Int>,
  areaRatings: Map<Int, Int>,
  onSelectRating: (Int, Int) -> Unit,
) {
  StepHeader(
    title = "แต่ละด้านไปได้แค่ไหน",
    subtitle = "ตอบตามที่รู้สึก Haku ไม่ให้คะแนนแทนคุณ",
  )
  val activeAreas = SampleSetupAreas.mapIndexedNotNull { index, area ->
    if (index in disabledAreas) null else index to area
  }
  Column {
    activeAreas.forEachIndexed { listIndex, (areaIndex, area) ->
      Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(area.name, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          RatingOptions.forEachIndexed { ratingIndex, label ->
            FilterChip(
              text = label,
              selected = (areaRatings[areaIndex] ?: 0) == ratingIndex,
              onClick = { onSelectRating(areaIndex, ratingIndex) },
              role = Role.RadioButton,
            )
          }
        }
      }
      if (listIndex < activeAreas.lastIndex) {
        HorizontalDivider(color = HakuColors.Line)
      }
    }
  }
}

@Composable
private fun Step3SelectGoals(
  selectedWork: Int,
  onSelectWork: (Int) -> Unit,
  selectedLife: Int,
  onSelectLife: (Int) -> Unit,
) {
  StepHeader(
    title = "เลือกเป้า 90 วัน อย่างละหนึ่ง",
    subtitle = "ข้อไหนทำแล้วเรื่องอื่นง่ายขึ้น · ข้อที่ไม่เลือกเก็บไว้รอบหน้า",
  )
  SectionLabel("เป้างาน")
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SampleWorkOptions.forEachIndexed { index, option ->
      SelectableOptionCard(
        title = option.name,
        note = option.note,
        selected = selectedWork == index,
        role = Role.RadioButton,
        onClick = { onSelectWork(index) },
      )
    }
  }
  SectionLabel("เป้าชีวิต")
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SampleLifeOptions.forEachIndexed { index, option ->
      SelectableOptionCard(
        title = option.name,
        note = option.note,
        selected = selectedLife == index,
        role = Role.RadioButton,
        onClick = { onSelectLife(index) },
      )
    }
  }
}

@Composable
private fun Step4Milestones(
  milestoneTexts: List<String>,
  onMilestoneChange: (Int, String) -> Unit,
  whyImportant: String,
  onWhyChange: (String) -> Unit,
) {
  StepHeader(
    title = "ตาเดินของเป้างาน",
    subtitle = "3 ถึง 5 ข้อ ข้อที่มอบคนอื่นได้ Haku ช่วยร่างข้อความและตามให้",
  )
  Column {
    SampleMilestones.forEachIndexed { index, milestone ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          "${index + 1}",
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Muted,
        )
        OutlinedTextField(
          value = milestoneTexts.getOrElse(index) { milestone.title },
          onValueChange = { onMilestoneChange(index, it) },
          modifier = Modifier.weight(1f),
          singleLine = true,
          textStyle = MaterialTheme.typography.bodyLarge,
          colors = setupFieldColors(),
        )
        StatusChip(milestone.roleTag, SemanticTone.GREY)
      }
      HorizontalDivider(color = HakuColors.Line)
    }
  }
  Column(
    modifier = Modifier.padding(top = 4.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    SectionLabel("ทำไมเรื่องนี้สำคัญ")
    OutlinedTextField(
      value = whyImportant,
      onValueChange = onWhyChange,
      modifier = Modifier.fillMaxWidth(),
      singleLine = true,
      textStyle = MaterialTheme.typography.bodyLarge,
      colors = setupFieldColors(),
    )
  }
}

@Composable
private fun Step5Minimums(
  minimumCounts: Map<Int, Int>,
  onChangeCount: (Int, Int) -> Unit,
) {
  StepHeader(
    title = "ดูแลขั้นต่ำต่อสัปดาห์",
    subtitle = "ด้านอื่นไม่ต้องเป็นเป้า แค่ไม่ให้พัง",
  )
  Column {
    SampleSetupMinimums.forEachIndexed { index, item ->
      val count = minimumCounts[index] ?: item.defaultCount
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 60.dp)
          .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(item.area, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
          Text(item.rule, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          CountStepButton(
            symbol = "−",
            description = "ลด ${item.area}",
            enabled = count > MinPerWeek,
            onClick = { onChangeCount(index, -1) },
          )
          Text(
            "$count ครั้ง",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Ink,
            modifier = Modifier.padding(horizontal = 4.dp),
          )
          CountStepButton(
            symbol = "+",
            description = "เพิ่ม ${item.area}",
            enabled = count < MaxPerWeek,
            onClick = { onChangeCount(index, 1) },
          )
        }
      }
      HorizontalDivider(color = HakuColors.Line)
    }
  }
  Text(
    "ด้านสุขภาพ: Haku จะขออนุญาตแยกก่อนนับเวลาจากสถานที่",
    style = MaterialTheme.typography.bodySmall,
    color = HakuColors.Body,
    modifier = Modifier.padding(top = 4.dp),
  )
}

@Composable
private fun SelectableOptionCard(
  title: String,
  note: String,
  selected: Boolean,
  role: Role,
  onClick: () -> Unit,
) {
  val bg = if (selected) HakuColors.SurfaceSelected else HakuColors.Surface
  val border = if (selected) HakuColors.Ink else HakuColors.Line
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 52.dp)
      .clip(HakuRadius.Card)
      .background(bg, HakuRadius.Card)
      .border(1.dp, border, HakuRadius.Card)
      .clickable(role = role, onClick = onClick)
      .semantics { stateDescription = if (selected) "เลือกอยู่" else "ไม่ได้เลือก" }
      .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier
        .size(20.dp)
        .clip(CircleShape)
        .background(if (selected) HakuColors.Ink else HakuColors.Surface, CircleShape)
        .border(1.6.dp, if (selected) HakuColors.Ink else HakuColors.Grey, CircleShape),
    )
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      Text(note, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
  }
}

@Composable
private fun OutlineIconButton(
  text: String,
  icon: ImageVector,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Button)
      .background(HakuColors.Surface, HakuRadius.Button)
      .border(1.dp, HakuColors.LineStrong, HakuRadius.Button)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(icon, contentDescription = null, tint = HakuColors.Ink, modifier = Modifier.size(16.dp))
    Text(text, style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
  }
}

@Composable
private fun CountStepButton(
  symbol: String,
  description: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(44.dp)
      .clip(HakuRadius.Button)
      .background(if (enabled) HakuColors.SurfaceSubtle else HakuColors.Track, HakuRadius.Button)
      .border(1.dp, if (enabled) HakuColors.LineStrong else HakuColors.Line, HakuRadius.Button)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
      .semantics { contentDescription = description },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      symbol,
      style = MaterialTheme.typography.titleSmall,
      color = if (enabled) HakuColors.Ink else HakuColors.Muted,
    )
  }
}

@Composable
private fun setupFieldColors() = OutlinedTextFieldDefaults.colors(
  focusedBorderColor = HakuColors.Ink,
  unfocusedBorderColor = HakuColors.LineStrong,
  focusedLabelColor = HakuColors.Ink,
)
