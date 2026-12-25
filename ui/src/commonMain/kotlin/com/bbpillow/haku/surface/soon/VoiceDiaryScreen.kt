package com.bbpillow.haku.surface.soon

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DevelopingNotice
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.components.HighlightCard
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private data class SampleVoiceEntry(
  val title: String,
  val duration: String,
  val transcript: String,
)

private val sampleVoiceEntries = listOf(
  SampleVoiceEntry(
    title = "เช้านี้ 08:15",
    duration = "0:42",
    transcript = "วันนี้ลองเดินอ้อมทางสวน อากาศเย็นกว่าเมื่อวานเยอะ",
  ),
  SampleVoiceEntry(
    title = "เมื่อวาน 21:30",
    duration = "1:18",
    transcript = "สรุปสิ่งที่ต้องเตรียมก่อนนัดคุยพรุ่งนี้สามข้อ",
  ),
  SampleVoiceEntry(
    title = "วันจันทร์ 13:05",
    duration = "0:26",
    transcript = "นึกชื่อร้านกาแฟที่คุยกับคุณต้นไว้ออกแล้ว",
  ),
)

/** Preview screen for private voice recording mode inside the diary. */
@Composable
fun VoiceDiaryScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var keepOriginalAudio by remember { mutableStateOf(false) }
  var drawnRecording by remember { mutableStateOf(false) }
  var actionNotice by remember { mutableStateOf<String?>(null) }

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("เสียงส่วนตัวในไดอารี", onBack)
    DevelopingNotice("โหมดบันทึกเสียงส่วนตัวในไดอารี")

    SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Green) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          "เสียงอยู่ในเครื่อง · Haku ไม่เอาเสียงไปฝึก AI · คุณส่งออกไฟล์เสียงของตัวเองได้",
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Ink,
        )
        HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(vertical = 2.dp))
        Text(
          "ต่างจากการอัดประชุม: เสียงประชุมจะถูกลบอัตโนมัติหลังถอดความเสร็จเสมอ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    }

    SurfaceCard(Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text("เก็บเสียงต้นฉบับ", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
          Text(
            if (keepOriginalAudio) {
              "เก็บไฟล์เสียงไว้ในเครื่องเพื่อฟังย้อนหลัง"
            } else {
              "ปิดอยู่: เก็บเฉพาะข้อความหลังถอดความ"
            },
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
        }
        HakuSwitch(
          checked = keepOriginalAudio,
          onCheckedChange = { keepOriginalAudio = it },
        )
      }
    }

    val recordCardContent: @Composable ColumnScope.() -> Unit = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          HakuIcons.Mic,
          contentDescription = null,
          tint = if (drawnRecording) HakuColors.Red else HakuColors.Ink,
          modifier = Modifier.size(20.dp),
        )
        Text(
          if (drawnRecording) "สถานะจำลอง: กำลังบันทึก" else "บันทึกเสียงลงไดอารี",
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
          modifier = Modifier.weight(1f),
        )
        if (drawnRecording) {
          StatusChip("00:08 (ตัวอย่าง)", SemanticTone.RED)
        }
      }
      Text(
        "ปุ่มนี้สลับหน้าตาตัวอย่างเท่านั้น ไม่ได้เปิดไมโครโฟนจริง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
      )
      CapsuleButton(
        text = if (drawnRecording) "หยุดจำลองการอัด" else "ทดลองกดบันทึกเสียง",
        onClick = {
          drawnRecording = !drawnRecording
          actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา"
        },
        outline = drawnRecording,
        modifier = Modifier.fillMaxWidth(),
      )
      actionNotice?.let { note ->
        Text(
          note,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.OrangeInk,
          modifier = Modifier.padding(top = 8.dp),
        )
      }
    }

    if (drawnRecording) {
      HighlightCard(Modifier.fillMaxWidth(), content = recordCardContent)
    } else {
      SurfaceCard(Modifier.fillMaxWidth(), content = recordCardContent)
    }

    SectionHeader(
      "ตัวอย่างเสียงที่บันทึกไว้",
      trailing = "${sampleVoiceEntries.size} รายการ",
      modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )

    SurfaceCard(Modifier.fillMaxWidth()) {
      Column {
        sampleVoiceEntries.forEachIndexed { index, entry ->
          VoiceEntryRow(
            entry = entry,
            onExportClick = { actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา" },
          )
          if (index < sampleVoiceEntries.lastIndex) {
            HorizontalDivider(color = HakuColors.Line)
          }
        }
      }
    }
  }
}

@Composable
private fun VoiceEntryRow(
  entry: SampleVoiceEntry,
  onExportClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(entry.title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        StatusChip(entry.duration, SemanticTone.GREY)
      }
      Text(
        entry.transcript,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Body,
      )
    }
    Box(
      modifier = Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClick = onExportClick)
        .padding(horizontal = 10.dp, vertical = 6.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text("ส่งออก", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
    }
  }
}
