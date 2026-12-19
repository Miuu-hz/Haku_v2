package com.bbpillow.haku.surface.settings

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/** One-level sub-screen of Settings: "การทักและสรุป" (the morning/evening brief switches and times). State-hoisted. */
@Composable
fun BriefSettingsScreen(
  state: SettingsUiState,
  onBack: () -> Unit,
  onToggleBrief: (BriefKind, Boolean) -> Unit,
  onPickBriefTime: (BriefKind) -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("การทักและสรุป", onBack)
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BriefRow("สรุปเช้า", "เมื่อวานเป็นยังไง และนัดของวันนี้", state.morningBriefOn, state.morningBriefTime,
          { onToggleBrief(BriefKind.MORNING, it) }, { onPickBriefTime(BriefKind.MORNING) })
        BriefRow("เตรียมงานพรุ่งนี้", "ทักตอนบ่ายสรุปนัด งาน และเรื่องที่ต้องเตรียมล่วงหน้า", state.afternoonBriefOn, state.afternoonBriefTime,
          { onToggleBrief(BriefKind.AFTERNOON, it) }, { onPickBriefTime(BriefKind.AFTERNOON) })
        BriefRow("สรุปเย็น", "วันนี้เป็นยังไง ชวนเล่าเพิ่มถ้าอยาก", state.eveningBriefOn, state.eveningBriefTime,
          { onToggleBrief(BriefKind.EVENING, it) }, { onPickBriefTime(BriefKind.EVENING) })
        Text(
          "แจ้งเตือนวันละไม่เกินหนึ่งครั้งต่อแบบ ไม่มีอะไรจะเล่าก็ไม่แจ้ง หน้าจอล็อกไม่แสดงเนื้อหา สร้างในเครื่องนี้ทั้งหมด",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    }
  }
}

@Composable
private fun BriefRow(
  title: String,
  detail: String,
  on: Boolean,
  time: String,
  onToggle: (Boolean) -> Unit,
  onPickTime: () -> Unit,
) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      Text(detail, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
    Box(
      modifier = Modifier
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .background(HakuColors.Surface, HakuRadius.Button)
        .border(1.dp, HakuColors.LineStrong, HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = "เปลี่ยนเวลา$title", onClick = onPickTime)
        .padding(horizontal = 12.dp, vertical = 8.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(time, style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
    }
    HakuSwitch(checked = on, onCheckedChange = onToggle)
  }
}
