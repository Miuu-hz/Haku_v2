package com.bbpillow.haku.surface.soon

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.DevelopingChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

enum class SoonPage {
  GOALS,
  WEEK_REVIEW,
  TALK,
  SHARE_NOTE,
  VOICE_DIARY,
  SECRET,
  KEEP,
}

private data class SoonPageItem(
  val page: SoonPage,
  val title: String,
  val description: String,
  val icon: ImageVector,
)

private val soonPageItems = listOf(
  SoonPageItem(
    page = SoonPage.GOALS,
    title = "เป้าฤดูนี้",
    description = "ตั้งเป้าสำคัญ 1–3 เรื่องในฤดูนี้ แล้วให้ Haku ช่วยจัดเวลาลงตาราง",
    icon = HakuIcons.Target,
  ),
  SoonPageItem(
    page = SoonPage.WEEK_REVIEW,
    title = "เวลาตรงเป้า",
    description = "ดูสัดส่วนเวลาจริงของสัปดาห์เทียบกับสิ่งที่ตั้งเป้าไว้",
    icon = HakuIcons.Chart,
  ),
  SoonPageItem(
    page = SoonPage.TALK,
    title = "คุยกับ AI ของคนอื่น",
    description = "ให้ Haku คุยหาเวลานัดกับ AI ของอีกฝ่าย โดยบอกเฉพาะเวลาว่าง",
    icon = HakuIcons.Chat,
  ),
  SoonPageItem(
    page = SoonPage.SHARE_NOTE,
    title = "แชร์โน้ตด้วย Haku ID",
    description = "แชร์โน้ตหนึ่งหน้าให้คนที่หาเจอด้วย Haku ID พร้อมกำหนดสิทธิ์",
    icon = HakuIcons.Send,
  ),
  SoonPageItem(
    page = SoonPage.VOICE_DIARY,
    title = "เสียงส่วนตัวในไดอารี",
    description = "เลือกเก็บไฟล์เสียงต้นฉบับไว้ฟังย้อนหลังในเครื่องของคุณ",
    icon = HakuIcons.Mic,
  ),
  SoonPageItem(
    page = SoonPage.SECRET,
    title = "ส่วนลับและไม่ลับ",
    description = "แยกบันทึกที่เข้ารหัสเข้มงวดออกจากบันทึกที่เปิดอ่านทั่วไป",
    icon = HakuIcons.Lock,
  ),
  SoonPageItem(
    page = SoonPage.KEEP,
    title = "เก็บบันทึกให้คุณ",
    description = "เก็บสำเนาเข้ารหัสไว้บนเซิร์ฟเวอร์ของ Haku สำหรับแผนในอนาคต",
    icon = HakuIcons.Box,
  ),
)

/** Directory of preview screens for features that are still in development. */
@Composable
fun SoonScreen(
  onBack: () -> Unit,
  onOpen: (SoonPage) -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("ฟีเจอร์ที่กำลังพัฒนา", onBack)
    Text(
      "เปิดดูหน้าตาได้ก่อน ยังใช้งานจริงไม่ได้",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(horizontal = 4.dp),
    )

    soonPageItems.forEach { item ->
      SoonPageCard(item = item, onClick = { onOpen(item.page) })
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SoonPageCard(
  item: SoonPageItem,
  onClick: () -> Unit,
) {
  SurfaceCard(
    modifier = Modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .clickable(role = Role.Button, onClick = onClick),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier = Modifier
          .size(40.dp)
          .clip(HakuRadius.Small)
          .background(HakuColors.SurfaceSubtle, HakuRadius.Small),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = item.icon,
          contentDescription = null,
          tint = HakuColors.Ink,
          modifier = Modifier.size(20.dp),
        )
      }
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
          itemVerticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            item.title,
            style = MaterialTheme.typography.titleSmall,
            color = HakuColors.Ink,
          )
          DevelopingChip()
        }
        Text(
          item.description,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
      Icon(
        imageVector = HakuIcons.Chevron,
        contentDescription = null,
        tint = HakuColors.Muted,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}
