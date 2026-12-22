package com.bbpillow.haku.surface.mail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.mail.ImportantMailRecord
import com.bbpillow.haku.mail.MailCategory
import com.bbpillow.haku.mail.MailDay
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private const val COLLAPSED_ROWS = 3

/**
 * Home card summarizing today's mails with at most 3 actionable rows and a "ดูทั้งหมด" link to [MailDayScreen].
 * With nothing to act on today it stays as one line, so earlier days can still be opened.
 */
@Composable
fun ImportantMailCard(
  mails: List<ImportantMailRecord>,
  todayDay: String,
  tomorrowDay: String,
  onOpenAll: () -> Unit,
  onOpenMail: (ImportantMailRecord) -> Unit,
  onAddTask: (ImportantMailRecord) -> Unit,
  onDelegate: (ImportantMailRecord) -> Unit,
  onDraftReply: (ImportantMailRecord) -> Unit,
  onDraftWork: (ImportantMailRecord) -> Unit,
  onDismiss: (ImportantMailRecord) -> Unit,
  modifier: Modifier = Modifier,
  addedTaskIds: Set<String> = emptySet(),
) {
  val briefLine = remember(mails) { MailDay.briefLine(mails) }
  val visible = remember(mails) {
    MailDay.groups(mails)
      .filter { it.category != MailCategory.GENERAL && it.category != MailCategory.NEWS }
      .flatMap { it.mails }
      .take(COLLAPSED_ROWS)
  }

  Column(
    modifier = modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "เมลวันนี้",
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
        modifier = Modifier.weight(1f).semantics { heading() },
      )
      Box(
        modifier = Modifier
          .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClick = onOpenAll)
          .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "ดูทั้งหมด",
          style = MaterialTheme.typography.labelLarge,
          color = HakuColors.Muted,
        )
      }
    }

    SurfaceCard(
      modifier = Modifier.fillMaxWidth(),
      padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
      Text(
        text = briefLine ?: "วันนี้ยังไม่มีเมลที่ต้องดู",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
      if (visible.isNotEmpty()) {
        HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(vertical = 10.dp))
      }
      visible.forEachIndexed { index, mail ->
        if (index > 0) {
          HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(vertical = 10.dp))
        }
        MailItemRow(
          mail = mail,
          dueLabel = mail.dueDay?.let { formatMailDueLabel(it, todayDay, tomorrowDay) },
          addedAsTask = mail.id in addedTaskIds,
          showCategory = true,
          onOpenMail = { onOpenMail(mail) },
          onAddTask = { onAddTask(mail) },
          onDelegate = { onDelegate(mail) },
          onDraftReply = { onDraftReply(mail) },
          onDraftWork = { onDraftWork(mail) },
          onDismiss = { onDismiss(mail) },
        )
      }
      HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
      Text(
        text = "อ่านจากแจ้งเตือนในเครื่อง ไม่ได้เข้าถึงกล่องเมล",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MailItemRow(
  mail: ImportantMailRecord,
  dueLabel: String?,
  addedAsTask: Boolean,
  showCategory: Boolean,
  onOpenMail: () -> Unit,
  onAddTask: () -> Unit,
  onDelegate: () -> Unit,
  onDraftReply: () -> Unit,
  onDraftWork: () -> Unit,
  onDismiss: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "${mail.sender} · ${mail.appName}",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      MailBadge(urgent = mail.urgent, dueLabel = dueLabel)
    }

    if (showCategory) {
      StatusChip(text = mail.category.label, tone = SemanticTone.GREY)
    }

    Text(
      text = mail.subject,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.SemiBold,
      color = HakuColors.Ink,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )

    if (mail.preview.isNotBlank()) {
      Text(
        text = mail.preview,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Body,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    FlowRow(
      modifier = Modifier.padding(top = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val taskLabel = if (addedAsTask) "เพิ่มแล้ว" else "เพิ่มเป็นงาน"
      val buttonMod = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
      when (mail.category) {
        MailCategory.REPLY -> {
          CapsuleButton(text = "ร่างคำตอบ", onClick = onDraftReply, modifier = buttonMod)
          CapsuleButton(text = "เปิดเมล", onClick = onOpenMail, outline = true, modifier = buttonMod)
          CapsuleButton(text = taskLabel, onClick = onAddTask, outline = true, enabled = !addedAsTask, modifier = buttonMod)
        }
        MailCategory.WORK -> {
          CapsuleButton(text = "ให้ Haku ช่วยเริ่ม", onClick = onDraftWork, modifier = buttonMod)
          CapsuleButton(text = "เปิดเมล", onClick = onOpenMail, outline = true, modifier = buttonMod)
          CapsuleButton(text = taskLabel, onClick = onAddTask, outline = true, enabled = !addedAsTask, modifier = buttonMod)
        }
        MailCategory.DELEGATE -> {
          CapsuleButton(text = "มอบหมาย", onClick = onDelegate, enabled = !addedAsTask, modifier = buttonMod)
          CapsuleButton(text = "เปิดเมล", onClick = onOpenMail, outline = true, modifier = buttonMod)
          CapsuleButton(text = taskLabel, onClick = onAddTask, outline = true, enabled = !addedAsTask, modifier = buttonMod)
        }
        MailCategory.MEETING, MailCategory.DOCUMENT -> {
          CapsuleButton(text = taskLabel, onClick = onAddTask, enabled = !addedAsTask, modifier = buttonMod)
          CapsuleButton(text = "เปิดเมล", onClick = onOpenMail, outline = true, modifier = buttonMod)
        }
        MailCategory.GENERAL, MailCategory.NEWS -> {
          CapsuleButton(text = "เปิดเมล", onClick = onOpenMail, modifier = buttonMod)
          CapsuleButton(text = taskLabel, onClick = onAddTask, outline = true, enabled = !addedAsTask, modifier = buttonMod)
        }
      }
      CapsuleButton(text = "ซ่อน", onClick = onDismiss, outline = true, modifier = buttonMod)
    }
  }
}

@Composable
private fun MailBadge(urgent: Boolean, dueLabel: String?) {
  when {
    urgent -> ImportanceFlag(
      text = if (dueLabel != null) "ด่วน · $dueLabel" else "ด่วน",
      tone = SemanticTone.RED,
    )
    dueLabel != null -> StatusChip(
      text = "กำหนด $dueLabel",
      tone = SemanticTone.ORANGE,
    )
  }
}

internal fun formatMailDueLabel(dueDay: String, todayDay: String, tomorrowDay: String): String = when (dueDay) {
  todayDay -> "วันนี้"
  tomorrowDay -> "พรุ่งนี้"
  else -> ThaiDateFormat.shortDate(dueDay)
}
