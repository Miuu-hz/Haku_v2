package com.bbpillow.haku.surface.goal

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.BarSegment
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DevelopingNotice
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StackedBar
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private data class SampleGoalProgressBar(
  val title: String,
  val category: String,
  val actualHours: Float,
  val targetHours: Float,
  val actualText: String,
  val targetText: String,
)

private data class SampleGapItem(
  val title: String,
  val badge: String,
  val tone: SemanticTone,
  val detail: String,
  val primaryAction: String,
  val secondaryActions: List<String>,
)

private val SampleTargetBars = listOf(
  SampleGoalProgressBar(
    title = "เปิดสาขาใหม่",
    category = "เป้างาน",
    actualHours = 4f,
    targetHours = 10f,
    actualText = "4 ชม.",
    targetText = " / 10",
  ),
  SampleGoalProgressBar(
    title = "ออกกำลังกาย",
    category = "เป้าชีวิต",
    actualHours = 1.5f,
    targetHours = 3f,
    actualText = "1.5 ชม.",
    targetText = " / 3",
  ),
)

private const val MaxScaleHours = 10f

private val SampleGaps = listOf(
  SampleGapItem(
    title = "เปิดสาขาใหม่",
    badge = "ขาด 6 ชม.",
    tone = SemanticTone.RED,
    detail = "อ.–พฤ. ช่วงบ่ายไปกับงานร้านประจำ 12 ชม. · ตาเดินหาผู้จัดการสาขามอบคนอื่นได้",
    primaryAction = "ใส่ช่องสัปดาห์นี้",
    secondaryActions = listOf("มอบคนอื่น", "แก้เป้า"),
  ),
  SampleGapItem(
    title = "ออกกำลังกาย",
    badge = "1 จาก 3 ครั้ง",
    tone = SemanticTone.ORANGE,
    detail = "เช้าวันศุกร์ว่าง 4 สัปดาห์ติดกัน",
    primaryAction = "ใส่ช่อง ศ 07:00",
    secondaryActions = listOf("ลดขั้นต่ำ"),
  ),
)

private val UnknownHourTags = listOf("ครอบครัว", "พัก", "เปิดสาขาใหม่", "ข้าม")
private const val NOT_READY_MESSAGE = "ยังใช้ไม่ได้ กำลังพัฒนา"

/**
 * UI-only preview of the weekly goal review screen (NWeekReview) marked as in development.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeekReviewScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var weekMessage by remember { mutableStateOf<String?>(null) }
  var gapMessage by remember { mutableStateOf<String?>(null) }
  var selectedUnknownTag by remember { mutableStateOf<String?>(null) }
  var minimumMessage by remember { mutableStateOf<String?>(null) }

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle(
      title = "เวลาตรงเป้า",
      onBack = onBack,
      eyebrow = "ทบทวนสัปดาห์ 9–15 พ.ย. · คิดในเครื่อง",
    )
    DevelopingNotice("หน้าทบทวนเวลาตรงเป้า")

    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        "เวลาไปถึงเป้า 5.5 จาก 13 ชม. ที่ตั้งใจ",
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
        modifier = Modifier.weight(1f).semantics { heading() },
      )
      WeekNavButton(
        icon = HakuIcons.Back,
        label = "สัปดาห์ก่อน",
        onClick = { weekMessage = NOT_READY_MESSAGE },
      )
      WeekNavButton(
        icon = HakuIcons.Chevron,
        label = "สัปดาห์ถัดไป",
        onClick = { weekMessage = NOT_READY_MESSAGE },
      )
    }

    Text(
      "จับได้ 78 ชม. · ไม่รู้ 34",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
    weekMessage?.let { msg ->
      Text(msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(horizontal = 4.dp))
    }

    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SampleTargetBars.forEach { bar ->
          TargetBarRow(bar)
        }
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(14.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(Modifier.width(2.dp).height(14.dp).background(HakuColors.Ink))
            Text("ที่ตั้งใจไว้", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
          }
          Text("แถบ = ชั่วโมงที่ใช้จริง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }
    }

    SurfaceCard(Modifier.fillMaxWidth()) {
      Text(
        "112 ชม. ที่ตื่น ไปอยู่ไหน",
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
        modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
      )
      val segments = listOf(
        BarSegment("เป้าฤดูนี้", 5.5f, "5.5", HakuColors.Blue),
        BarSegment("ครอบครัว", 14f, "14", HakuColors.Blue.copy(alpha = 0.38f)),
        BarSegment("งานร้านประจำ", 45.5f, "45.5", HakuColors.Grey),
        BarSegment("เดินทาง · อื่น ๆ", 13f, "13", HakuColors.LineStrong),
        BarSegment("ไม่รู้", 34f, "34", HakuColors.Track, hatched = true),
      )
      StackedBar(segments = segments, barHeight = 26.dp)
    }

    SectionHeader(
      title = "จุดที่ไม่ตรง 2 ข้อ",
      modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )

    SampleGaps.forEach { gap ->
      SurfaceCard(Modifier.fillMaxWidth()) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
          itemVerticalAlignment = Alignment.CenterVertically,
        ) {
          Text(gap.title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
          StatusChip(gap.badge, gap.tone)
        }
        Text(
          gap.detail,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Body,
          modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CapsuleButton(gap.primaryAction, onClick = { gapMessage = NOT_READY_MESSAGE })
          gap.secondaryActions.forEach { label ->
            CapsuleButton(label, onClick = { gapMessage = NOT_READY_MESSAGE }, outline = true)
          }
        }
      }
    }
    gapMessage?.let { msg ->
      Text(msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(horizontal = 4.dp))
    }

    SectionHeader(
      title = "ไม่รู้ 34 ชม.",
      trailing = "เติมเท่าที่อยาก",
      modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )

    SurfaceCard(Modifier.fillMaxWidth()) {
      Text(
        "พ 11 พ.ย. 19:00–22:00 · อยู่บ้าน",
        style = MaterialTheme.typography.bodyLarge,
        color = HakuColors.Ink,
        modifier = Modifier.padding(bottom = 10.dp),
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        UnknownHourTags.forEach { tag ->
          FilterChip(
            text = tag,
            selected = selectedUnknownTag == tag,
            onClick = {
              selectedUnknownTag = if (selectedUnknownTag == tag) null else tag
            },
            role = Role.RadioButton,
          )
        }
      }
      if (selectedUnknownTag != null) {
        Text(
          NOT_READY_MESSAGE,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          modifier = Modifier.padding(top = 8.dp),
        )
      }
    }

    SurfaceCard(
      modifier = Modifier
        .fillMaxWidth()
        .clip(HakuRadius.Card)
        .clickable(role = Role.Button, onClick = { minimumMessage = NOT_READY_MESSAGE }),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          "ดูแลขั้นต่ำ ครบ 2 จาก 3 ด้าน · เหลือเพื่อน",
          style = MaterialTheme.typography.bodyLarge,
          color = HakuColors.Ink,
          modifier = Modifier.weight(1f),
        )
        Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(16.dp))
      }
    }
    minimumMessage?.let { msg ->
      Text(msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(horizontal = 4.dp))
    }

    Text(
      "นับจากสถานที่ นัด และงานที่คุณกด · เวลาซ้อนกันนับครั้งเดียว",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
    )
  }
}

@Composable
private fun WeekNavButton(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(44.dp)
      .clip(HakuRadius.Button)
      .background(HakuColors.Surface, HakuRadius.Button)
      .border(1.dp, HakuColors.Line, HakuRadius.Button)
      .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(icon, contentDescription = label, tint = HakuColors.Ink, modifier = Modifier.size(18.dp))
  }
}

@Composable
private fun TargetBarRow(item: SampleGoalProgressBar) {
  val blue = HakuColors.Blue
  val track = HakuColors.Track
  val ink = HakuColors.Ink

  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(Modifier.weight(1f)) {
        Text(item.title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        Text(item.category, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
      Text(
        text = buildAnnotatedString {
          withStyle(SpanStyle(color = HakuColors.Ink)) { append(item.actualText) }
          withStyle(SpanStyle(color = HakuColors.Muted)) { append(item.targetText) }
        },
        style = MaterialTheme.typography.bodyMedium,
      )
    }
    Canvas(
      modifier = Modifier
        .fillMaxWidth()
        .height(22.dp)
        .semantics {
          val targetClean = item.targetText.removePrefix(" / ").trim()
          contentDescription = "${item.title} ${item.actualText} จาก $targetClean ชม."
        },
    ) {
      val tickWidth = 2.dp.toPx()
      val barHeight = 14.dp.toPx()
      val barTop = (size.height - barHeight) / 2f
      val usableWidth = (size.width - tickWidth).coerceAtLeast(0f)
      val actualWidth = (item.actualHours / MaxScaleHours).coerceIn(0f, 1f) * usableWidth
      val targetX = (item.targetHours / MaxScaleHours).coerceIn(0f, 1f) * usableWidth

      drawRoundRect(
        color = track,
        topLeft = Offset(0f, barTop),
        size = Size(usableWidth, barHeight),
        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
      )
      drawRoundRect(
        color = blue,
        topLeft = Offset(0f, barTop),
        size = Size(actualWidth, barHeight),
        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
      )
      drawRect(
        color = ink,
        topLeft = Offset(targetX, 0f),
        size = Size(tickWidth, size.height),
      )
    }
  }
}
