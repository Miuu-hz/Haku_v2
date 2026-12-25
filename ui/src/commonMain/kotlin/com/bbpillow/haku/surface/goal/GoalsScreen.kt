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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DevelopingNotice
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private data class SampleGoalStep(
  val id: String,
  val title: String,
  val initiallyDone: Boolean = false,
  val badge: String? = null,
  val badgeTone: SemanticTone = SemanticTone.GREY,
  val hasCalendarIcon: Boolean = false,
)

private data class SampleGoal(
  val id: String,
  val category: String,
  val title: String,
  val reason: String,
  val steps: List<SampleGoalStep>,
)

private data class SampleMinimumCare(
  val area: String,
  val rule: String,
  val progress: String,
  val status: String,
  val tone: SemanticTone,
)

private val SampleGoals = listOf(
  SampleGoal(
    id = "work",
    category = "เป้างาน",
    title = "เปิดสาขาใหม่ให้ขายได้ก่อนปีใหม่",
    reason = "เพราะ สาขาเดียวพึ่งลูกค้าช่วงเช้าอย่างเดียว",
    steps = listOf(
      SampleGoalStep(id = "w1", title = "เลือกทำเล", initiallyDone = true),
      SampleGoalStep(id = "w2", title = "อ่านและเซ็นสัญญาเช่า", badge = "25 พ.ย.", hasCalendarIcon = true),
      SampleGoalStep(id = "w3", title = "หาผู้จัดการสาขา", badge = "ยังไม่มีคนรับ", badgeTone = SemanticTone.ORANGE),
      SampleGoalStep(id = "w4", title = "ทดลองเปิด 2 สัปดาห์", badge = "ธ.ค."),
    ),
  ),
  SampleGoal(
    id = "life",
    category = "เป้าชีวิต",
    title = "ออกกำลังกายให้ได้ทุกสัปดาห์",
    reason = "เพราะ อยากมีแรงช่วงเปิดร้าน",
    steps = listOf(
      SampleGoalStep(id = "l1", title = "สมัครฟิตเนสใกล้บ้าน", initiallyDone = true),
      SampleGoalStep(id = "l2", title = "ไปให้ครบ 3 ครั้งต่อสัปดาห์", badge = "สัปดาห์นี้ 0"),
      SampleGoalStep(id = "l3", title = "ตรวจสุขภาพประจำปี", badge = "ธ.ค."),
    ),
  ),
)

private val SampleMinimums = listOf(
  SampleMinimumCare("ครอบครัว", "กินข้าวเย็นด้วยกัน", "1 จาก 2", "ไปได้ดี", SemanticTone.GREEN),
  SampleMinimumCare("การเงิน", "ดูบัญชีร้าน", "0 จาก 1", "พอไหว", SemanticTone.GREY),
  SampleMinimumCare("เพื่อน", "โทรหา 1 คน", "0 จาก 1", "ต้องดู", SemanticTone.ORANGE),
)

private const val NOT_READY_MESSAGE = "ยังใช้ไม่ได้ กำลังพัฒนา"

/**
 * UI-only preview of the seasonal goals screen (NGoals) marked as in development.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalsScreen(
  onBack: () -> Unit,
  onOpenSetup: () -> Unit,
  onOpenWeekReview: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var doneIds by remember {
    mutableStateOf(
      SampleGoals.flatMap { goal -> goal.steps.filter { it.initiallyDone }.map { it.id } }.toSet(),
    )
  }
  var calloutDismissed by remember { mutableStateOf(false) }
  var calloutMessage by remember { mutableStateOf<String?>(null) }

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle(
      title = "เป้าฤดูนี้",
      onBack = onBack,
      eyebrow = "พื้นที่ของฉัน",
      trailing = { StatusChip("ในเครื่อง", SemanticTone.GREY, icon = HakuIcons.Lock) },
    )
    DevelopingNotice("หน้าเป้าฤดูนี้")
    Text(
      "5 ต.ค. – 2 ม.ค. · วันที่ 45 จาก 90 · คุณตั้งเอง แก้ได้ทุกบรรทัด",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(horizontal = 4.dp),
    )

    SampleGoals.forEach { goal ->
      GoalCard(
        goal = goal,
        doneIds = doneIds,
        onToggleStep = { stepId ->
          doneIds = if (stepId in doneIds) doneIds - stepId else doneIds + stepId
        },
      )
    }

    if (!calloutDismissed) {
      HakuCallout(modifier = Modifier.fillMaxWidth(), label = "Haku") {
        Text(
          text = buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("หาผู้จัดการสาขา") }
            append(" มอบคนอื่นช่วยได้ ให้ร่างข้อความถึงพี่เอไหม")
          },
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Ink,
        )
        FlowRow(
          modifier = Modifier.padding(top = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CapsuleButton("มอบงาน", onClick = { calloutMessage = NOT_READY_MESSAGE })
          CapsuleButton(
            "ทำเอง",
            onClick = {
              calloutDismissed = true
              calloutMessage = null
            },
            outline = true,
          )
        }
        calloutMessage?.let { msg ->
          Text(msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }
    }

    SectionHeader(
      title = "ดูแลขั้นต่ำ",
      trailing = "ด้านอื่นที่ไม่ให้พัง · สถานะคุณตั้งเอง",
      modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )

    SurfaceCard(Modifier.fillMaxWidth()) {
      SampleMinimums.forEachIndexed { index, item ->
        MinimumCareRow(item)
        if (index < SampleMinimums.lastIndex) {
          HorizontalDivider(color = HakuColors.Line)
        }
      }
    }

    FlowRow(
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      CapsuleButton("ดูเวลาตรงเป้า", onClick = onOpenWeekReview)
      CapsuleButton("แก้เป้า", onClick = onOpenSetup, outline = true)
    }

    Row(
      modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(14.dp))
      Text(
        "AI ภายนอกเข้าไม่ได้ · ชื่อเป้าไม่ขึ้นบนหน้าล็อก",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
}

@Composable
private fun GoalCard(
  goal: SampleGoal,
  doneIds: Set<String>,
  onToggleStep: (String) -> Unit,
) {
  val doneCount = goal.steps.count { it.id in doneIds }
  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      ImportanceFlag(goal.category, SemanticTone.BLUE)
      Spacer(Modifier.weight(1f))
      Text(
        "ตาเดินเสร็จ $doneCount จาก ${goal.steps.size}",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
    Text(
      goal.title,
      style = MaterialTheme.typography.titleMedium,
      color = HakuColors.Ink,
      modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
    Text(
      goal.reason,
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Body,
      modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
    )
    goal.steps.forEach { step ->
      GoalStepRow(
        step = step,
        done = step.id in doneIds,
        onToggle = { onToggleStep(step.id) },
      )
    }
  }
}

@Composable
private fun GoalStepRow(
  step: SampleGoalStep,
  done: Boolean,
  onToggle: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Small)
      .clickable(role = Role.Checkbox, onClick = onToggle)
      .semantics { stateDescription = if (done) "เสร็จแล้ว" else "ยังไม่เสร็จ" }
      .padding(vertical = 6.dp, horizontal = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier
        .size(18.dp)
        .clip(HakuRadius.Bar)
        .then(
          if (done) {
            Modifier.background(HakuColors.Ink, HakuRadius.Bar)
          } else {
            Modifier.border(1.6.dp, HakuColors.Grey, HakuRadius.Bar)
          },
        ),
      contentAlignment = Alignment.Center,
    ) {
      if (done) {
        Icon(HakuIcons.Check, contentDescription = null, tint = HakuColors.Surface, modifier = Modifier.size(13.dp))
      }
    }
    Text(
      text = step.title,
      style = MaterialTheme.typography.bodyLarge,
      color = if (done) HakuColors.Muted else HakuColors.Ink,
      textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
      modifier = Modifier.weight(1f),
    )
    step.badge?.let { badge ->
      StatusChip(
        text = badge,
        tone = step.badgeTone,
        icon = if (step.hasCalendarIcon) HakuIcons.Calendar else null,
      )
    }
  }
}

@Composable
private fun MinimumCareRow(item: SampleMinimumCare) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 48.dp)
      .padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(item.area, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      Text(item.rule, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
    }
    Text(item.progress, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
    StatusChip(item.status, item.tone)
  }
}
