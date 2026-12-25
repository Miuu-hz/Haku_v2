package com.bbpillow.haku.surface.soon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DevelopingNotice
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

/** Preview screen for encrypted server-side backup ("เก็บบันทึกให้คุณ"). */
@Composable
fun KeepScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var actionNotice by remember { mutableStateOf<String?>(null) }

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("เก็บบันทึกให้คุณ", onBack)
    DevelopingNotice("บริการเก็บสำเนาเข้ารหัสไว้บนเซิร์ฟเวอร์ของ Haku")

    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusChip("ทุกฟีเจอร์ใช้งานฟรีในตอนนี้", SemanticTone.GREEN, showCheck = true)
        Text(
          "สำเนาเข้ารหัสสำหรับผู้ที่ต้องการเก็บไว้นอกเครื่อง",
          style = MaterialTheme.typography.titleMedium,
          color = HakuColors.Ink,
          modifier = Modifier.semantics { heading() },
        )
        Text(
          "เป็นทางเลือกเสริมสำหรับคนที่อยากฝากสำเนาไว้บนเซิร์ฟเวอร์ของ Haku ในอนาคต ตอนนี้ราคาและวันเริ่มเก็บเงินยังไม่กำหนด",
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Body,
        )
      }
    }

    SectionLabel("ความเป็นส่วนตัวของข้อมูล", Modifier.padding(top = 4.dp))
    SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Blue) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Blue, modifier = Modifier.size(18.dp))
          Text(
            "เซิร์ฟเวอร์อ่านข้อมูลของคุณไม่ได้",
            style = MaterialTheme.typography.titleSmall,
            color = HakuColors.Ink,
          )
        }
        Text(
          "ข้อมูลถูกเข้ารหัสก่อนส่งออก และมีเพียงคุณคนเดียวที่ถือกุญแจถอดรหัส",
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Body,
        )
      }
    }

    SectionLabel("หากหยุดจ่ายในอนาคต", Modifier.padding(top = 4.dp))
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(HakuIcons.Box, contentDescription = null, tint = HakuColors.Ink, modifier = Modifier.size(18.dp))
          Text(
            "ดาวน์โหลดข้อมูลกลับได้ 12 เดือน",
            style = MaterialTheme.typography.titleSmall,
            color = HakuColors.Ink,
          )
        }
        Text(
          "หากหยุดจ่ายภายหลัง คุณยังเปิดเข้ามาดาวน์โหลดสำเนาของตัวเองกลับไปได้นาน 12 เดือน",
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Body,
        )
      }
    }

    SectionLabel("สิ่งที่ใช้ได้วันนี้", Modifier.padding(top = 4.dp))
    SurfaceCard(Modifier.fillMaxWidth(), color = HakuColors.SurfaceSubtle) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(HakuIcons.File, contentDescription = null, tint = HakuColors.Ink, modifier = Modifier.size(18.dp))
          Text(
            "ใช้ \"สำรองและกู้คืน\" แทนได้ทันที",
            style = MaterialTheme.typography.titleSmall,
            color = HakuColors.Ink,
          )
        }
        Text(
          "สร้างไฟล์สำรองที่เข้ารหัสเก็บไว้ในเครื่องหรือที่เก็บไฟล์ของคุณเองได้จากเมนู ตั้งค่า > สำรองและกู้คืน",
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Body,
        )
        CapsuleButton(
          text = "สำรองและกู้คืน",
          onClick = { actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา" },
          outline = true,
          modifier = Modifier.fillMaxWidth(),
        )
        actionNotice?.let { note ->
          Text(
            note,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.OrangeInk,
          )
        }
      }
    }
  }
}
