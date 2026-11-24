package com.bbpillow.haku.surface.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BarSegment
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StackedBar
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.tasks.taskQuadrantColor
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone
import com.bbpillow.haku.task.TaskCounts
import com.bbpillow.haku.task.TaskQuadrant
import com.bbpillow.haku.task.TaskRules

@Composable
fun HomeBriefScreen(
  state: HomeBriefUiState,
  isCapturing: Boolean,
  onOpenDay: (String) -> Unit,
  onReadLearning: (LearningCard) -> Unit,
  onDismissLearning: (LearningCard) -> Unit,
  modifier: Modifier = Modifier,
  /** The header's Haku Plus chip (P9.4). */
  onOpenPlus: () -> Unit = {},
  /** The stats row opens the stats screen (P2.8: week/month/year + comparison). */
  onOpenStats: () -> Unit = {},
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  /** e.g. "Gemma E2B พร้อม · ย่อยความจำตอนชาร์จ"; null = line hidden. */
  modelLine: String? = null,
  onOpenTasks: () -> Unit = {},
  onConfirmDecision: (String) -> Unit = {},
  onDismissDecision: (String) -> Unit = {},
  /** Result of the last tap on a decision, e.g. a calendar permission problem; null = nothing to say. */
  decisionMessage: String? = null,
) {
  LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    if (state.isDayOne) {
      item { DayOne(state, isCapturing) }
      return@LazyColumn
    }
    item { HomeHeader(state.greeting, state.headline, onOpenPlus) }
    item { StoryCard(state, onOpenDay) }
    if (state.decisions.isNotEmpty()) {
      item { DecisionsCard(state.decisions, decisionMessage, onConfirmDecision, onDismissDecision) }
    }
    item { HomeTasksCard(state.taskCounts, onOpenTasks) }
    item { AppointmentsCard(state.appointments) }
    item { StatsRow(state.stats ?: HomeStats(placeCount = 0), onOpenStats) }
    state.learning?.let { card -> item { LearningBoard(card, onReadLearning, onDismissLearning) } }
    modelLine?.let { line -> item { ModelLineStatus(line) } }
    // the design has no capture line; it stays only for the case the user must act on
    if (!isCapturing) item { CaptureStatus(isCapturing = false) }
  }
}

@Composable
private fun HomeHeader(greeting: String, headline: String, onOpenPlus: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(greeting, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      Text(headline, style = MaterialTheme.typography.headlineMedium, color = HakuColors.Ink)
    }
    CapsuleButton("Haku Plus", onOpenPlus, outline = true)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoryCard(state: HomeBriefUiState, onOpenDay: (String) -> Unit) {
  val clickModifier = Modifier
    .fillMaxWidth()
    .clip(HakuRadius.Card)
    .clickable(role = Role.Button) { onOpenDay(state.storyDay) }

  val body: @Composable () -> Unit = {
    Text(state.storyTitle, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
    Text(state.storyHeader, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    Spacer(Modifier.height(6.dp))
    val summary = state.storySummary
    when {
      summary != null -> Text(summary, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
      // the title above already names the day; after midnight the period alone would name the wrong one
      state.storyLines.isEmpty() -> Text("ยังไม่มีสรุป", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body)
      else -> state.storyLines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body) }
    }
    if (state.storyLineCount > 0) {
      FlowRow(
        modifier = Modifier.padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        StatusChip("จากบันทึก ${state.storyLineCount} รายการ", SemanticTone.GREY)
        StatusChip("ดูทั้งหมด", SemanticTone.GREY)
      }
    }
  }

  if (state.storySummary != null) {
    HakuCallout(modifier = clickModifier, label = "Haku") { body() }
  } else {
    SurfaceCard(modifier = clickModifier) { body() }
  }
}

@Composable
private fun DecisionsCard(
  decisions: List<HomeDecisionRow>,
  decisionMessage: String?,
  onConfirm: (String) -> Unit,
  onDismiss: (String) -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text("รอคุณตัดสิน", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink, modifier = Modifier.weight(1f))
      StatusChip("${decisions.size}", SemanticTone.ORANGE)
    }
    Spacer(Modifier.height(10.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      decisions.forEach { row ->
        DecisionRowItem(row, onConfirm = { onConfirm(row.id) }, onDismiss = { onDismiss(row.id) })
      }
    }
    decisionMessage?.let { msg ->
      Text(
        text = msg,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(top = 8.dp),
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DecisionRowItem(
  row: HomeDecisionRow,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  HakuCallout(modifier = Modifier.fillMaxWidth(), label = "Haku เสนอ", dashed = true) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        HakuIcons.Calendar,
        contentDescription = null,
        tint = HakuColors.VioletInk,
        modifier = Modifier.padding(top = 2.dp).size(20.dp),
      )
      DecisionText(row, Modifier.weight(1f))
    }
    FlowRow(
      modifier = Modifier.padding(start = 32.dp, top = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      CapsuleButton("เพิ่ม", onConfirm)
      CapsuleButton("ไม่ใช่", onDismiss, outline = true)
    }
  }
}

@Composable
private fun DecisionText(row: HomeDecisionRow, modifier: Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(row.heading, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = HakuColors.Ink)
    Text(row.detail, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    row.warning?.let { StatusChip(it, SemanticTone.ORANGE, Modifier.padding(top = 4.dp)) }
  }
}

@Composable
private fun HomeTasksCard(taskCounts: TaskCounts, onOpenTasks: () -> Unit) {
  val total = taskCounts.importantUrgent + taskCounts.important + taskCounts.urgent + taskCounts.someday
  val urgentTotal = taskCounts.importantUrgent + taskCounts.urgent

  SurfaceCard(
    modifier = Modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .clickable(role = Role.Button, onClick = onOpenTasks),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("งานวันนี้", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      Spacer(Modifier.weight(1f))
      Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(16.dp))
    }
    Spacer(Modifier.height(8.dp))
    if (total > 0) {
      StackedBar(
        segments = listOf(
          BarSegment("ด่วน", urgentTotal.toFloat(), "$urgentTotal", HakuColors.Red),
          BarSegment("สำคัญ", taskCounts.important.toFloat(), "${taskCounts.important}", HakuColors.Blue),
          BarSegment("ปกติ", taskCounts.someday.toFloat(), "${taskCounts.someday}", HakuColors.Grey),
        ),
        totalLabel = "งานค้าง $total",
      )
    } else {
      Text("ไม่มีงานค้าง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
    Spacer(Modifier.height(10.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val boxes = listOf(
        TaskQuadrant.IMPORTANT_URGENT to taskCounts.importantUrgent,
        TaskQuadrant.IMPORTANT to taskCounts.important,
        TaskQuadrant.URGENT to taskCounts.urgent,
        TaskQuadrant.SOMEDAY to taskCounts.someday,
      )
      boxes.forEach { (quadrant, count) ->
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "$count",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = taskQuadrantColor(quadrant),
          )
          Text(
            text = TaskRules.label(quadrant),
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
        }
      }
    }
  }
}

/** Today's calendar: past rows muted, the next one in bold Ink with a grey chip, the rest as "อีก N นัด". */
@Composable
private fun AppointmentsCard(today: TodayAppointments?) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    if (today == null) {
      Text("วันนี้ไม่มีนัด", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      return@SurfaceCard
    }
    Text("วันนี้มีนัด", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
    Spacer(Modifier.height(6.dp))
    today.rows.forEach { row ->
      val color = if (row.isPast) HakuColors.Muted else HakuColors.Ink
      Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(row.timeText, style = MaterialTheme.typography.bodySmall, color = color)
        Text(
          text = row.title,
          style = if (row.isNext) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
          fontWeight = if (row.isNext) FontWeight.Bold else null,
          color = color,
          modifier = Modifier.weight(1f),
        )
        if (row.isNext) StatusChip("ถัดไป", SemanticTone.GREY)
      }
    }
    if (today.moreCount > 0) StatusChip("อีก ${today.moreCount} นัด", SemanticTone.GREY, Modifier.padding(top = 8.dp))
  }
}

/**
 * Number tiles, always all three (the user's call: only "รอคุณตัดสิน" may hide). A number not measured reads 0.
 * ponytail: steps stay 0 until a step source exists. Whole row is tappable to open stats.
 */
@Composable
private fun StatsRow(stats: HomeStats, onOpenStats: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(IntrinsicSize.Min) // Thai and digits have different line heights: keep the tiles level
      .clip(HakuRadius.Card)
      .clickable(role = Role.Button, onClick = onOpenStats),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    StatNumberTile(
      value = durationText(stats.outOfHomeMinutes ?: 0),
      label = "เวลานอกบ้าน",
      modifier = Modifier.weight(1f).fillMaxHeight(),
    )
    StatNumberTile(
      value = "${stats.placeCount}",
      label = "สถานที่",
      modifier = Modifier.weight(1f).fillMaxHeight(),
    )
    StatNumberTile(
      value = formatThousands(stats.steps ?: 0),
      label = "ก้าว",
      modifier = Modifier.weight(1f).fillMaxHeight(),
    )
  }
}

@Composable
private fun StatNumberTile(
  value: String,
  label: String,
  modifier: Modifier = Modifier,
) {
  SurfaceCard(
    modifier = modifier,
    padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
  ) {
    Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = HakuColors.Ink)
    Spacer(Modifier.height(4.dp))
    Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  }
}

/** A4: Haku learning callout, read or "not interested". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LearningBoard(card: LearningCard, onRead: (LearningCard) -> Unit, onDismiss: (LearningCard) -> Unit) {
  HakuCallout(modifier = Modifier.fillMaxWidth(), label = "Haku") {
    Text("เรื่องน่ารู้วันนี้", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
    Text(card.title, style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink, modifier = Modifier.padding(top = 6.dp))
    Text(card.summary, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 2.dp))
    StatusChip("จากเรื่องที่คุณสนใจ: ${card.topic}", SemanticTone.GREY, Modifier.padding(top = 8.dp))
    FlowRow(
      modifier = Modifier.padding(top = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      CapsuleButton("อ่าน", { onRead(card) })
      CapsuleButton("ไม่สนใจเรื่องนี้", { onDismiss(card) }, outline = true)
    }
    Text("ที่มา: ${card.source}", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 6.dp))
  }
}

@Composable
private fun ModelLineStatus(line: String) {
  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(HakuIcons.Box, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(18.dp))
      Text(line, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body, modifier = Modifier.weight(1f))
    }
  }
}

/** A6: day one, nothing recorded yet. */
@Composable
private fun DayOne(state: HomeBriefUiState, isCapturing: Boolean) {
  Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(HakuIcons.Box, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(40.dp))
    Text(state.greeting, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted, modifier = Modifier.padding(top = 32.dp))
    Text(state.headline, style = MaterialTheme.typography.headlineMedium, color = HakuColors.Ink, textAlign = TextAlign.Center)
    Text(
      "ใช้ชีวิตตามปกติ แล้วเย็นนี้กลับมาดูเรื่องราวของวันนี้",
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Muted,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
    )
    CaptureStatus(isCapturing)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptureStatus(isCapturing: Boolean) {
  SurfaceCard(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
    FlowRow(
      verticalArrangement = Arrangement.spacedBy(6.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      StatusChip(
        text = if (isCapturing) "กำลังบันทึก" else "ปิดอยู่",
        tone = if (isCapturing) SemanticTone.GREEN else SemanticTone.ORANGE,
      )
      Text(
        text = if (isCapturing) "กำลังบันทึกการเดินทาง" else "ยังไม่ได้เปิดการบันทึกการเดินทาง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Body,
        modifier = Modifier.align(Alignment.CenterVertically),
      )
    }
  }
}

private fun durationText(minutes: Int): String {
  val h = minutes / 60
  val m = minutes % 60
  return when {
    h == 0 -> "$m นาที"
    m == 0 -> "$h ชม."
    else -> "$h ชม. $m นาที"
  }
}

private fun formatThousands(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()
