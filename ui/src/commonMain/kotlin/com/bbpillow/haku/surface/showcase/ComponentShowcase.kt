package com.bbpillow.haku.surface.showcase

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.AccentRow
import com.bbpillow.haku.surface.components.AskHakuFab
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.BarSegment
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.EgressCounter
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.FloatingNav
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.components.ImportanceFlag
import com.bbpillow.haku.surface.components.NavItem
import com.bbpillow.haku.surface.components.Provenance
import com.bbpillow.haku.surface.components.ProvenanceBadge
import com.bbpillow.haku.surface.components.ScreenBackdrop
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StackedBar
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private val NavItems = listOf(
  NavItem(HakuIcons.File, "โน้ต"),
  NavItem(HakuIcons.Sun, "วันนี้"),
  NavItem(HakuIcons.Calendar, "แผน"),
  NavItem(HakuIcons.Board, "ตามงาน"),
)

/** Semantic component kit showcase ("สมุดงานเรียบ สีมีความหมาย"). Debug only. */
@Composable
fun ComponentShowcase(modifier: Modifier = Modifier) {
  ScreenBackdrop(modifier.fillMaxSize()) {
    KitGallery(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp))
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KitGallery(modifier: Modifier = Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    BackTitle(
      title = "Component kit",
      onBack = {},
      eyebrow = "สมุดงานเรียบ สีมีความหมาย",
    )

    SectionLabel("6 สีความหมาย (SemanticTone)")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SemanticTone.entries.forEach { tone ->
        Row(
          Modifier.background(tone.soft, HakuRadius.Chip).padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(Modifier.size(10.dp).background(tone.strong, HakuRadius.Bar))
          Text(tone.name, style = MaterialTheme.typography.labelMedium, color = tone.ink)
        }
      }
    }

    SectionLabel("ปุ่มและสวิตช์ (CapsuleButton · HakuSwitch)")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      CapsuleButton("บันทึก", {})
      CapsuleButton("ยกเลิก", {}, outline = true)
      CapsuleButton("ไม่พร้อมใช้", {}, enabled = false)
    }
    var switchOn by remember { mutableStateOf(true) }
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      HakuSwitch(checked = switchOn, onCheckedChange = { switchOn = it })
      HakuSwitch(checked = false, onCheckedChange = {})
      HakuSwitch(checked = true, onCheckedChange = null, enabled = false)
      HakuSwitch(checked = false, onCheckedChange = null, enabled = false)
    }

    SectionLabel("ตัวกรอง (FilterChip)")
    var filterIdx by remember { mutableIntStateOf(0) }
    val filters = listOf("ทั้งหมด", "กำลังทำ", "รอตอบ", "2K")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      filters.forEachIndexed { idx, label ->
        FilterChip(label, selected = filterIdx == idx, onClick = { filterIdx = idx }, modifier = Modifier.weight(1f))
      }
    }

    SectionLabel("ธงความสำคัญ vs ป้ายสถานะ")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      ImportanceFlag("ด่วน", SemanticTone.RED)
      ImportanceFlag("สำคัญ", SemanticTone.BLUE)
      StatusChip("รอตอบ", SemanticTone.ORANGE)
      StatusChip("กำลังทำ", SemanticTone.GREEN)
      StatusChip("Haku ร่าง", SemanticTone.VIOLET)
      StatusChip("เสร็จ", SemanticTone.GREY, showCheck = true)
    }

    SectionLabel("การ์ดและแถบสีซ้าย 4dp")
    SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Red) {
      Text("นัดด่วน · เลยกำหนด", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      Text("ส่งเอกสารต่ออายุใบอนุญาตก่อน 15:00", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
    SurfaceCard(Modifier.fillMaxWidth()) {
      AccentRow(leftBar = HakuColors.Blue) {
        Text("งานสำคัญของซีซัน", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
        ImportanceFlag("สำคัญ", SemanticTone.BLUE)
      }
      AccentRow(leftBar = HakuColors.Green, divider = false) {
        Text("กำลังดำเนินการ", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
        StatusChip("กำลังทำ", SemanticTone.GREEN)
      }
    }

    SectionLabel("กล่องคำพูด Haku (HakuCallout)")
    HakuCallout(Modifier.fillMaxWidth()) {
      Text("มิ้นท์ วันนี้มีสามนัดนะคะ นัดแรก 09:30", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
    }
    HakuCallout(Modifier.fillMaxWidth(), label = "Haku เสนอ", dashed = true) {
      Text("14:00 โทรยืนยันนัดตรวจสุขภาพ", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
    }

    SectionLabel("แถบสัดส่วน (StackedBar)")
    SurfaceCard(Modifier.fillMaxWidth()) {
      StackedBar(
        segments = listOf(
          BarSegment("กำลังทำ", 3f, "3", HakuColors.Green),
          BarSegment("รอตอบ", 2f, "2", HakuColors.Orange),
          BarSegment("เสร็จ", 4f, "4", HakuColors.Grey, hatched = true),
        ),
        totalLabel = "รวม 9 งาน",
      )
    }

    SectionLabel("ที่มาข้อมูลและการส่งออก")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Provenance.entries.forEach { ProvenanceBadge(it) }
    }
    EgressCounter(0)
    EgressCounter(2)

    SectionLabel("หัวข้อและแถบนำทาง")
    SectionHeader("ไฟล์ในเครื่องบ้าน", trailing = "สื่อ + เอกสาร")
    var tab by remember { mutableIntStateOf(0) }
    FloatingNav(NavItems, tab, { tab = it })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      AskHakuFab(onClick = {})
    }
    Spacer(Modifier.height(16.dp))
  }
}
