package com.bbpillow.haku.surface.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.mail.ImportantMailRecord
import com.bbpillow.haku.mail.MailCategory
import com.bbpillow.haku.mail.MailDay
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/**
 * Full day-by-day mail screen grouped by [MailDay.groups] with [MailCategory.NEWS] collapsed by default.
 * Navigates one day at a time up to 7 days back.
 */
@Composable
fun MailDayScreen(
  selectedDay: String,
  todayDay: String,
  tomorrowDay: String,
  canGoPrev: Boolean,
  canGoNext: Boolean,
  onPrevDay: () -> Unit,
  onNextDay: () -> Unit,
  mails: List<ImportantMailRecord>,
  isClassifying: Boolean,
  addedTaskIds: Set<String>,
  onOpenMail: (ImportantMailRecord) -> Unit,
  onAddTask: (ImportantMailRecord) -> Unit,
  onDelegate: (ImportantMailRecord) -> Unit,
  onDraftReply: (ImportantMailRecord) -> Unit,
  onDraftWork: (ImportantMailRecord) -> Unit,
  onDismiss: (ImportantMailRecord) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  val groups = remember(mails) { MailDay.groups(mails) }
  var newsExpanded by remember(selectedDay) { mutableStateOf(false) }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = contentPadding,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      BackTitle(
        title = "เมลแต่ละวัน",
        onBack = onBack,
        eyebrow = ThaiDateFormat.dayHeader(selectedDay),
      )
    }

    item {
      DayNavigator(
        selectedDay = selectedDay,
        todayDay = todayDay,
        canGoPrev = canGoPrev,
        canGoNext = canGoNext,
        onPrevDay = onPrevDay,
        onNextDay = onNextDay,
      )
    }

    if (isClassifying) {
      item {
        Text(
          text = "กำลังจัดหมวดเมล…",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          modifier = Modifier.padding(horizontal = 4.dp),
        )
      }
    }

    if (groups.isEmpty()) {
      item {
        SurfaceCard(Modifier.fillMaxWidth()) {
          Text(
            text = if (selectedDay == todayDay) "วันนี้ยังไม่มีเมลจากแจ้งเตือน" else "วันนั้นไม่มีเมลจากแจ้งเตือน",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
          )
        }
      }
    } else {
      groups.forEach { group ->
        if (group.category == MailCategory.NEWS) {
          item(key = "group_${group.category.name}") {
            NewsGroupSection(
              group = group,
              expanded = newsExpanded,
              onToggle = { newsExpanded = !newsExpanded },
              todayDay = todayDay,
              tomorrowDay = tomorrowDay,
              addedTaskIds = addedTaskIds,
              onOpenMail = onOpenMail,
              onAddTask = onAddTask,
              onDelegate = onDelegate,
              onDraftReply = onDraftReply,
              onDraftWork = onDraftWork,
              onDismiss = onDismiss,
            )
          }
        } else {
          item(key = "group_${group.category.name}") {
            MailGroupSection(
              group = group,
              todayDay = todayDay,
              tomorrowDay = tomorrowDay,
              addedTaskIds = addedTaskIds,
              onOpenMail = onOpenMail,
              onAddTask = onAddTask,
              onDelegate = onDelegate,
              onDraftReply = onDraftReply,
              onDraftWork = onDraftWork,
              onDismiss = onDismiss,
            )
          }
        }
      }
    }

    item {
      Text(
        text = "อ่านจากแจ้งเตือนในเครื่อง ไม่ได้เข้าถึงกล่องเมล",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
      )
    }
  }
}

@Composable
private fun DayNavigator(
  selectedDay: String,
  todayDay: String,
  canGoPrev: Boolean,
  canGoNext: Boolean,
  onPrevDay: () -> Unit,
  onNextDay: () -> Unit,
) {
  val dayTitle = if (selectedDay == todayDay) {
    "วันนี้ · ${ThaiDateFormat.weekdayShortDate(selectedDay)}"
  } else {
    ThaiDateFormat.weekdayShortDate(selectedDay)
  }
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    DayArrowButton(
      icon = HakuIcons.Back,
      label = "วันก่อนหน้า",
      enabled = canGoPrev,
      onClick = onPrevDay,
    )
    Text(
      text = dayTitle,
      style = MaterialTheme.typography.titleSmall,
      color = HakuColors.Ink,
      textAlign = TextAlign.Center,
      modifier = Modifier.weight(1f),
    )
    DayArrowButton(
      icon = HakuIcons.Chevron,
      label = "วันถัดไป",
      enabled = canGoNext,
      onClick = onNextDay,
    )
  }
}

@Composable
private fun DayArrowButton(
  icon: ImageVector,
  label: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(44.dp)
      .clip(HakuRadius.Button)
      .background(if (enabled) HakuColors.Surface else HakuColors.Track, HakuRadius.Button)
      .border(1.dp, if (enabled) HakuColors.LineStrong else HakuColors.Line, HakuRadius.Button)
      .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = if (enabled) HakuColors.Ink else HakuColors.Muted,
      modifier = Modifier.size(18.dp),
    )
  }
}

@Composable
private fun MailGroupSection(
  group: MailDay.Group,
  todayDay: String,
  tomorrowDay: String,
  addedTaskIds: Set<String>,
  onOpenMail: (ImportantMailRecord) -> Unit,
  onAddTask: (ImportantMailRecord) -> Unit,
  onDelegate: (ImportantMailRecord) -> Unit,
  onDraftReply: (ImportantMailRecord) -> Unit,
  onDraftWork: (ImportantMailRecord) -> Unit,
  onDismiss: (ImportantMailRecord) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = "${group.category.label} · ${group.mails.size}",
      style = MaterialTheme.typography.titleMedium,
      color = HakuColors.Ink,
      modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
    )
    SurfaceCard(
      modifier = Modifier.fillMaxWidth(),
      padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
      group.mails.forEachIndexed { index, mail ->
        if (index > 0) {
          HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(vertical = 10.dp))
        }
        MailItemRow(
          mail = mail,
          dueLabel = mail.dueDay?.let { formatMailDueLabel(it, todayDay, tomorrowDay) },
          addedAsTask = mail.id in addedTaskIds,
          showCategory = false,
          onOpenMail = { onOpenMail(mail) },
          onAddTask = { onAddTask(mail) },
          onDelegate = { onDelegate(mail) },
          onDraftReply = { onDraftReply(mail) },
          onDraftWork = { onDraftWork(mail) },
          onDismiss = { onDismiss(mail) },
        )
      }
    }
  }
}

@Composable
private fun NewsGroupSection(
  group: MailDay.Group,
  expanded: Boolean,
  onToggle: () -> Unit,
  todayDay: String,
  tomorrowDay: String,
  addedTaskIds: Set<String>,
  onOpenMail: (ImportantMailRecord) -> Unit,
  onAddTask: (ImportantMailRecord) -> Unit,
  onDelegate: (ImportantMailRecord) -> Unit,
  onDraftReply: (ImportantMailRecord) -> Unit,
  onDraftWork: (ImportantMailRecord) -> Unit,
  onDismiss: (ImportantMailRecord) -> Unit,
) {
  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onToggle),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "${group.category.label} · ${group.mails.size}",
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
        modifier = Modifier.weight(1f).semantics { heading() },
      )
      Text(
        text = if (expanded) "ซ่อน" else "แสดง",
        style = MaterialTheme.typography.labelLarge,
        color = HakuColors.Muted,
      )
    }
    if (expanded) {
      group.mails.forEach { mail ->
        HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(vertical = 10.dp))
        MailItemRow(
          mail = mail,
          dueLabel = mail.dueDay?.let { formatMailDueLabel(it, todayDay, tomorrowDay) },
          addedAsTask = mail.id in addedTaskIds,
          showCategory = false,
          onOpenMail = { onOpenMail(mail) },
          onAddTask = { onAddTask(mail) },
          onDelegate = { onDelegate(mail) },
          onDraftReply = { onDraftReply(mail) },
          onDraftWork = { onDraftWork(mail) },
          onDismiss = { onDismiss(mail) },
        )
      }
    }
  }
}
