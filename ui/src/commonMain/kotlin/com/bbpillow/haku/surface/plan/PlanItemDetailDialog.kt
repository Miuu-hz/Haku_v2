package com.bbpillow.haku.surface.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.language.ThaiDateFormat
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

@Composable
internal fun PlanItemDetailDialog(
  day: PlanDayUi,
  item: PlanCalendarItem,
  onDismiss: () -> Unit,
) {
  val dateLabel = runCatching { ThaiDateFormat.dayHeader(day.day) }
    .getOrElse { "${day.weekday} ${day.dayOfMonth}" }
  val timeLabel = if (item.startMinuteOfDay == null) {
    "ทั้งวัน"
  } else {
    item.timeText.orEmpty().ifBlank { "ทั้งวัน" }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = item.title,
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = dateLabel,
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Ink,
        )
        Text(
          text = timeLabel,
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Body,
        )
        when (item.kind) {
          PlanItemKind.APPOINTMENT -> {
            val colors = itemColors(item, toneOf(item.tone))
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(10.dp)
                  .background(colors.strong, RoundedCornerShape(3.dp)),
              )
              Text(
                text = "นัดในปฏิทินเครื่อง",
                style = MaterialTheme.typography.bodySmall,
                color = HakuColors.Muted,
              )
            }
          }
          PlanItemKind.OFFER -> {
            Text(
              text = "Haku เสนอ · ยืนยันหรือปฏิเสธได้ที่หน้า วันนี้ หรือ ตามงาน",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.VioletInk,
            )
          }
          PlanItemKind.TASK -> {
            Text(
              text = "งาน",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
            )
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(
          text = "ปิด",
          style = MaterialTheme.typography.labelLarge,
          color = HakuColors.Ink,
        )
      }
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}
