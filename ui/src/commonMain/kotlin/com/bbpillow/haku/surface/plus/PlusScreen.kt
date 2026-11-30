package com.bbpillow.haku.surface.plus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ScreenTitle
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

/** Only what exists in each tier; [soon] = not built yet, said plainly. */
private val FreeItems = listOf("ไดอารีและไทม์ไลน์", "ถาม AI ในเครื่อง", "ปฏิทินและเตือนความจำ", "สถิติสัปดาห์นี้")
private val PlusItems = listOf(
  "สถิติรายเดือนและรายปี" to false,
  "เทียบกับช่วงก่อน" to false,
  "สรุปประชุมจากเสียง" to true,
  "เครื่องที่บ้าน (Home Node)" to true,
)

/**
 * P9.4 Haku Plus. State-hoisted: [state] comes from PlayBilling; every price string is Play's own. The promise that
 * free memory is never locked or deleted sits above the prices on purpose.
 */
@Composable
fun PlusScreen(
  state: PlusUiState,
  onBuy: (productId: String) -> Unit,
  onRestore: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
    item { ScreenTitle("Haku Plus", eyebrow = "สนับสนุนให้ Haku ไปต่อ") }
    item {
      SurfaceCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
          Text("ความจำของคุณฟรีตลอด ไม่ถูกล็อกหรือลบ", style = MaterialTheme.typography.titleSmall)
        }
        Text(
          "ไดอารี ความจำ และสถิติสัปดาห์นี้ใช้ได้ตลอดโดยไม่ต้องจ่าย ถ้าเลิกสมัคร Plus จะเหลือแค่มุมมองแบบฟรี ข้อมูลไม่หายไปไหน",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          modifier = Modifier.padding(top = 10.dp),
        )
      }
    }
    item {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SurfaceCard(Modifier.weight(1f)) {
          Text("ฟรี", style = MaterialTheme.typography.titleSmall)
          FreeItems.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
        }
        SurfaceCard(Modifier.weight(1f)) {
          Text("Plus", style = MaterialTheme.typography.titleSmall)
          PlusItems.forEach { (text, soon) ->
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text("• $text", style = MaterialTheme.typography.bodyMedium)
              if (soon) StatusChip("เร็ว ๆ นี้", SemanticTone.GREY)
            }
          }
        }
      }
    }
    if (state.isPlus) {
      item {
        SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Green) {
          StatusChip("สมาชิก Plus", SemanticTone.GREEN, showCheck = true)
          Text("คุณเป็นสมาชิก Haku Plus แล้ว", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
          Text("ขอบคุณที่สนับสนุน เปลี่ยนหรือยกเลิกได้ที่การสมัครใช้บริการใน Google Play", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }
    } else if (state.prices.isEmpty()) {
      item { Text("กำลังโหลดราคาจาก Google Play (ต้องต่ออินเทอร์เน็ต)", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted) }
    } else {
      items(state.prices, key = { it.productId }) { p ->
        SurfaceCard(Modifier.fillMaxWidth()) {
          Text("Plus · ${p.price} · จ่าย${p.label}", style = MaterialTheme.typography.titleSmall)
          p.founderNote?.let { StatusChip(it, SemanticTone.GREY, Modifier.padding(top = 6.dp)) }
          CapsuleButton("สมัครผ่าน Google Play", { onBuy(p.productId) }, Modifier.padding(top = 12.dp))
        }
      }
    }
    state.message?.let { m -> item { Text(m, style = MaterialTheme.typography.bodyMedium) } }
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("สิทธิ์ใช้ได้แม้ออฟไลน์", style = MaterialTheme.typography.bodySmall, color = HakuColors.Body)
        CapsuleButton("กู้คืนการซื้อ", onRestore, outline = true)
        CapsuleButton("กลับ", onBack, outline = true)
        Text(
          "ชำระเงินผ่าน Google Play การซื้อผูกกับบัญชี Google ของคุณ Haku ไม่เห็นข้อมูลบัตรหรือการชำระเงิน",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    }
  }
}
