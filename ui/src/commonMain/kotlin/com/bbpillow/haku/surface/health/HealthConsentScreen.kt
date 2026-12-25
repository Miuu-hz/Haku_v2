package com.bbpillow.haku.surface.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.health.HealthDataType
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * PDPA s.26 explicit per-type consent screen for Health Connect metrics.
 * All types start OFF; revoking any toggle deletes stored data for that type immediately.
 */
@Composable
fun HealthConsentScreen(
  consented: Set<HealthDataType>,
  available: Boolean,
  onToggle: (HealthDataType, Boolean) -> Unit,
  onBack: () -> Unit,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  Column(
    Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle(
      title = "ความพร้อม (Health Connect)",
      onBack = onBack,
      eyebrow = "ข้อมูลสุขภาพอ่อนไหว · เลือกเปิดทีละประเภท",
    )

    if (!available) {
      SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Orange) {
        StatusChip("ยังใช้งานไม่ได้", SemanticTone.ORANGE)
        Text(
          "เครื่องนี้ยังไม่มี Health Connect หรือต้องอัปเดตก่อนจึงจะอ่านข้อมูลได้",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Ink,
          modifier = Modifier.padding(top = 6.dp),
        )
      }
    }

    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("การใช้ข้อมูลสุขภาพตาม พ.ร.บ. คุ้มครองข้อมูลส่วนบุคคล", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
        Text(
          "• อ่านเฉพาะค่าสรุปรายวันของประเภทที่คุณเปิดสวิตช์ (เริ่มต้นปิดทุกประเภท)\n" +
            "• ใช้คำนวณคะแนนความพร้อมเทียบกับค่าเฉลี่ย 14 วันของตัวคุณเอง ไม่ใช่การวินิจฉัยทางการแพทย์ และแสดงหนึ่งบรรทัดในสรุปเช้าถ้าคุณเปิดไว้ (ไม่แสดงบนหน้าจอล็อก)\n" +
            "• เก็บแบบเข้ารหัสในเครื่องนี้เท่านั้น ไม่สำรองขึ้นคลาวด์ และไม่ส่งออกนอกเครื่องเอง\n" +
            "• ปิดสวิตช์เมื่อไร ข้อมูลประเภทนั้นที่เก็บไว้จะถูกลบออกจากเครื่องทันที (ถอนใน Health Connect ก็นับเป็นการปิด)\n" +
            "• เก็บย้อนหลัง 30 วันแล้วลบเอง",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    }

    SectionLabel("เลือกประเภทข้อมูลที่อนุญาต", Modifier.padding(top = 4.dp))
    SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
      HealthDataType.entries.forEachIndexed { index, type ->
        val granted = type in consented
        val (title, detail) = copyFor(type)
        Column(Modifier.fillMaxWidth()) {
          Row(
            Modifier
              .fillMaxWidth()
              .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
                StatusChip(
                  text = if (granted) "เปิดอยู่" else "ปิดอยู่",
                  tone = if (granted) SemanticTone.GREEN else SemanticTone.GREY,
                )
              }
              Text(detail, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
            }
            HakuSwitch(
              checked = granted,
              onCheckedChange = { onToggle(type, it) },
              enabled = available || granted, // withdrawing must work even without Health Connect
            )
          }
          if (index < HealthDataType.entries.lastIndex) {
            HorizontalDivider(color = HakuColors.Line)
          }
        }
      }
    }
  }
}

private fun copyFor(type: HealthDataType): Pair<String, String> = when (type) {
  HealthDataType.SLEEP -> "การนอน" to "ระยะเวลานอนในแต่ละคืน เทียบกับค่าเฉลี่ย 14 วันของตัวคุณ"
  HealthDataType.STEPS -> "ก้าวเดิน" to "จำนวนก้าวรวมรายวัน จาก Health Connect และตัวนับก้าวของเครื่อง ใช้ดูระดับการเคลื่อนไหวเทียบปกติ"
  HealthDataType.RESTING_HR -> "ชีพจรขณะพัก" to "ค่าเฉลี่ยชีพจรขณะพักรายวัน เทียบกับค่าเฉลี่ย 14 วันของตัวคุณ"
}
