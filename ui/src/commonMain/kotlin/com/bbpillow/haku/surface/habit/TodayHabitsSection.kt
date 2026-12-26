package com.bbpillow.haku.surface.habit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.goal.HabitOfDay
import com.bbpillow.haku.goal.StreakUnit
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/**
 * Stateless composable listing today's small habits. With nothing to show it keeps the header: this is the only way in to habit setup.
 * No red tones or blame copy.
 */
@Composable
fun TodayHabitsSection(
  habits: List<HabitOfDay>,
  onToggle: (String) -> Unit,
  onOpenSetup: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val visible = habits.filter { it.show }
  if (visible.isEmpty()) {
    TodayHabitsHeader(
      title = "สร้างนิสัยที่ดี",
      note = if (habits.isEmpty()) "เริ่มข้อเดียว ทำวันละนิด 21 วัน" else "วันนี้ไม่มีข้อที่ต้องทำ",
      onOpenSetup = onOpenSetup,
      modifier = modifier,
    )
    return
  }
  val doneCount = visible.count { it.doneToday }

  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    TodayHabitsHeader(title = "นิสัยวันนี้", note = "ทำแล้ว $doneCount จาก ${visible.size}", onOpenSetup = onOpenSetup)
    HorizontalDivider(color = HakuColors.Line)
    visible.forEachIndexed { index, habit ->
      TodayHabitRow(habit = habit, onToggle = { onToggle(habit.minimumId) })
      if (index < visible.lastIndex) HorizontalDivider(color = HakuColors.Line)
    }
    Text(
      "ไม่สร้างงานใหม่ทุกวัน · ติ๊กที่นี่ ในปฏิทิน หรือในแจ้งเตือน นับที่เดียว",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
    )
  }
}

@Composable
private fun TodayHabitsHeader(
  title: String,
  note: String,
  onOpenSetup: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      title,
      style = MaterialTheme.typography.titleSmall,
      color = HakuColors.Ink,
      modifier = Modifier.semantics { heading() },
    )
    Text(
      note,
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.weight(1f),
    )
    Box(
      modifier = Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClick = onOpenSetup)
        .padding(horizontal = 8.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text("ตั้งนิสัย", style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted)
    }
  }
}

@Composable
private fun TodayHabitRow(
  habit: HabitOfDay,
  onToggle: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 48.dp)
      .padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    HabitRoundCheckbox(
      checked = habit.doneToday,
      title = habit.title,
      onToggle = onToggle,
    )
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = habit.title,
        style = MaterialTheme.typography.bodyLarge,
        color = if (habit.doneToday) HakuColors.Muted else HakuColors.Ink,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = habitSubLine(habit),
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (habit.daily) HabitBar(filled = habit.barFilled, goal = habit.barGoal)
    }
    if (!habit.daily) StreakLabel(habit = habit)
  }
}

/** Days in a row: one cell a day up to 21, then one smooth bar to the next goal. An empty bar = starting over. */
@Composable
private fun HabitBar(filled: Int, goal: Int) {
  val modifier = Modifier
    .fillMaxWidth()
    .padding(top = 4.dp, end = 4.dp, bottom = 4.dp)
    .height(8.dp)
    .semantics {
      contentDescription = "ติดกัน $filled จาก $goal วัน"
      progressBarRangeInfo = ProgressBarRangeInfo(filled.toFloat(), 0f..goal.toFloat())
    }
  if (goal == HabitDay.TRAINING_DAYS) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
      repeat(goal) { day ->
        Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(if (day < filled) HakuColors.Green else HakuColors.Track))
      }
    }
  } else {
    Box(modifier.clip(CircleShape).background(HakuColors.Track)) {
      Box(Modifier.fillMaxWidth(filled.toFloat() / goal).fillMaxHeight().clip(CircleShape).background(HakuColors.Green))
    }
  }
}

@Composable
private fun HabitRoundCheckbox(
  checked: Boolean,
  title: String,
  onToggle: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(44.dp)
      .clip(CircleShape)
      .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
      .semantics { contentDescription = "ติ๊ก $title" },
    contentAlignment = Alignment.Center,
  ) {
    val bg = if (checked) HakuColors.Grey else HakuColors.Surface
    val borderColor = if (checked) HakuColors.Grey else HakuColors.LineStrong
    Box(
      modifier = Modifier
        .size(24.dp)
        .clip(CircleShape)
        .background(bg, CircleShape)
        .border(1.5.dp, borderColor, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      if (checked) {
        Icon(HakuIcons.Check, contentDescription = null, tint = HakuColors.Surface, modifier = Modifier.size(14.dp))
      }
    }
  }
}

@Composable
private fun StreakLabel(habit: HabitOfDay) {
  val (text, color) = when {
    habit.streak <= 0 -> "เริ่มสัปดาห์นี้" to HakuColors.Muted
    habit.streakUnit == StreakUnit.DAYS -> "ติดกัน ${habit.streak} วัน" to HakuColors.GreenInk
    else -> "ครบ ${habit.streak} สัปดาห์" to HakuColors.GreenInk
  }
  Text(
    text = text,
    style = MaterialTheme.typography.bodySmall,
    color = color,
    modifier = Modifier.padding(start = 4.dp, end = 4.dp),
  )
}

private fun habitSubLine(habit: HabitOfDay): String {
  val parts = buildList {
    if (habit.resting) add("วันนี้พัก")
    habit.areaName.trim().takeIf { it.isNotEmpty() }?.let(::add)
    habit.anchor?.trim()?.takeIf { it.isNotEmpty() }?.let { add("หลัง$it") }
    if (habit.cue == HabitCue.TIME) {
      habit.startMinuteOfDay?.let { add("${(it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}") }
    }
    add(habit.progressText)
  }
  return parts.joinToString(" · ")
}
